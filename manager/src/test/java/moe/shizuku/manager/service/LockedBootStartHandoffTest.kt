package moe.shizuku.manager.service

import moe.shizuku.manager.service.LockedBootStartHandoff.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedBootStartHandoffTest {
    private val handoff = LockedBootStartHandoff()

    @Test
    fun `boot can check the binder after a preferred attempt completes`() {
        val attempt = handoff.begin(method = 1, preferred = true)
        assertTrue(handoff.handleUnlock(true) { _, _ -> error("Attempt is active") })
        assertTrue(handoff.finish(attempt.id, Outcome.COMPLETE))
        assertFalse(handoff.handleUnlock(true) { _, _ -> error("Completion has no retry") })
    }

    @Test
    fun `preferred retry waits for unlock and is handed off once`() {
        val attempt = handoff.begin(method = 1, preferred = true)
        assertTrue(handoff.finish(attempt.id, Outcome.RETRY))
        assertTrue(handoff.handleUnlock(false) { _, _ -> error("Credential storage is locked") })
        var dispatches = 0
        val dispatch: (LockedBootStartHandoff.Request, Outcome) -> Boolean = { request, outcome ->
            dispatches++
            assertEquals(attempt, request)
            assertEquals(Outcome.RETRY, outcome)
            true
        }
        assertTrue(handoff.handleUnlock(true, dispatch))
        assertEquals(1, dispatches)
        assertTrue(handoff.handleUnlock(true, dispatch))
        assertEquals(1, dispatches)
    }

    @Test
    fun `terminal failure keeps its result across the boot signals`() {
        val attempt = handoff.begin(method = 1, preferred = true)
        assertTrue(handoff.finish(attempt.id, Outcome.TERMINAL))
        repeat(2) {
            assertTrue(handoff.handleUnlock(true) { _, _ -> error("Terminal result must not retry") })
        }
    }

    @Test
    fun `cancel removes a fallback that was waiting for unlock`() {
        val attempt = handoff.begin(method = 1, preferred = true)
        assertTrue(handoff.finish(attempt.id, Outcome.WIRELESS_FALLBACK))
        handoff.cancel()
        assertFalse(handoff.handleUnlock(true) { _, _ -> error("Fallback was cancelled") })
    }

    @Test
    fun `an old attempt cannot publish its result after replacement`() {
        val old = handoff.begin(method = 1, preferred = true)
        val cancellation = handoff.cancel()
        val replacement = handoff.begin(method = 2, preferred = true)
        assertFalse(handoff.isCurrent(cancellation))
        assertFalse(handoff.finish(old.id, Outcome.WIRELESS_FALLBACK))
        assertEquals(replacement, handoff.running())
        assertTrue(handoff.handleUnlock(true) { _, _ -> error("Replacement is active") })
    }

    @Test
    fun `an already running server releases a continuation that did not enqueue`() {
        val attempt = handoff.begin(method = 1, preferred = true)
        assertTrue(handoff.finish(attempt.id, Outcome.WIRELESS_FALLBACK))
        assertFalse(handoff.handleUnlock(true) { _, _ -> false })
        assertFalse(handoff.handleUnlock(true) { _, _ -> error("Continuation already considered") })
    }

    @Test
    fun `replacement can identify an already dispatched handoff`() {
        val attempt = handoff.begin(method = 1, preferred = true)
        handoff.finish(attempt.id, Outcome.WIRELESS_FALLBACK)
        assertFalse(handoff.wasDispatched())
        assertTrue(handoff.handleUnlock(true) { _, outcome ->
            assertEquals(Outcome.WIRELESS_FALLBACK, outcome)
            true
        })
        assertTrue(handoff.wasDispatched())
        handoff.cancel()
        assertFalse(handoff.wasDispatched())
    }
}
