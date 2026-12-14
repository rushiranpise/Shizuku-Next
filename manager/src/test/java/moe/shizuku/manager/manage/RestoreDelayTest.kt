package moe.shizuku.manager.manage

import moe.shizuku.manager.manage.RestoreDelay.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoreDelayTest {
    private val delay = RestoreDelay()
    private val applied = setOf(Signal.PRIVATE_DNS)

    private fun poll(
        now: Long,
        foreground: String? = "launcher",
        seconds: Int = RestoreDelay.DEFAULT_SECONDS,
        listed: Boolean = foreground == "target",
        valid: Boolean = true
    ) = delay.advance(foreground, listed, seconds, now) { valid }

    @Test
    fun `the default is ten seconds and both limits are inclusive`() {
        assertEquals(10, RestoreDelay.seconds())
        assertEquals(0, RestoreDelay.seconds(-1))
        assertEquals(0, RestoreDelay.seconds(0))
        assertEquals(123, RestoreDelay.seconds(123))
        assertEquals(3600, RestoreDelay.seconds(3600))
        assertEquals(3600, RestoreDelay.seconds(Int.MAX_VALUE))
    }

    @Test
    fun `a short return cancels the wait without another restart`() {
        assertTrue(poll(0, "target").allowsRestart)
        delay.record("target", applied)
        assertEquals(Action.WAIT, poll(1000))
        assertNull(Hiding.restartMarkerAfter("target", "launcher", "manager"))
        assertFalse(poll(10999, "target").allowsRestart)
        assertFalse(delay.waiting)
        assertEquals(Action.CONTINUE, poll(12000, "target"))
        assertEquals(Action.WAIT, poll(15000))
        assertEquals(Action.WAIT, poll(24999))
        assertEquals(Action.RESTORE, poll(25000))
    }

    @Test
    fun `polls and other unlisted apps do not extend the deadline`() {
        delay.record("target", applied)
        assertEquals(Action.WAIT, poll(500))
        assertEquals(Action.WAIT, poll(6000, "other"))
        assertEquals(Action.WAIT, poll(10499))
        assertEquals(Action.RESTORE, poll(10500))
        assertNull(delay.key)
        assertTrue(poll(10501, "target").allowsRestart)
    }

    @Test
    fun `a return on the deadline restores before a fresh entry`() {
        delay.record("target", applied)
        assertEquals(Action.WAIT, poll(0, seconds = 3600))
        val action = poll(3600000, "target", seconds = 3600)
        assertEquals(Action.RESTORE, action)
        assertTrue(action.allowsRestart)
    }

    @Test
    fun `zero restores immediately including when chosen during a wait`() {
        delay.record("target", applied)
        assertEquals(Action.RESTORE, poll(100, seconds = 0))
        delay.record("target", applied)
        assertEquals(Action.WAIT, poll(200))
        assertEquals(Action.RESTORE, poll(300, seconds = 0))
    }

    @Test
    fun `a listed work copy or another listed app needs its own rules`() {
        for (key in listOf("10:target", "other")) {
            delay.record("target", applied)
            assertEquals(Action.WAIT, poll(100))
            assertEquals(Action.RESTORE, poll(200, key, listed = true))
            assertNull(delay.key)
            assertTrue(poll(300, key, listed = true).allowsRestart)
        }
    }

    @Test
    fun `an unlisted personal copy cannot cancel the work copy's wait`() {
        delay.record("10:target", applied)
        assertEquals(Action.WAIT, poll(0, "target", listed = false))
        assertEquals("10:target", delay.key)
        assertEquals(Action.CONTINUE, poll(100, "10:target", listed = true))
    }

    @Test
    fun `nothing waits without a recorded change or a foreground observation`() {
        delay.record("target")
        assertEquals(Action.RESTORE, poll(0))
        delay.record("target", applied)
        assertEquals(Action.WAIT, poll(100))
        assertEquals(Action.RESTORE, poll(200, null))
    }

    @Test
    fun `losing any applied rule ends a wait immediately`() {
        delay.record("target", applied + Signal.USB_DEBUGGING)
        assertEquals(Action.WAIT, poll(0))
        assertEquals(Action.RESTORE, delay.advance("launcher", false, 10, 100) { it in applied })
        assertFalse(delay.waiting)
        assertNull(delay.key)
    }

    @Test
    fun `a user close or manual restore cancels the timer`() {
        delay.record("target", applied)
        assertEquals(Action.WAIT, poll(0))
        assertEquals(Action.RESTORE, poll(100, valid = false))
        delay.record("target", applied)
        assertEquals(Action.WAIT, poll(200))
        delay.record(null)
        assertFalse(delay.waiting)
        assertEquals(Action.ENTER, poll(300, "target"))
    }

    @Test
    fun `stopping the watch restores only a pending wait and only once`() {
        val restored = mutableListOf<Pair<String, Set<Signal>>>()
        fun stop() = delay.finish(opening = false) { key, signals -> restored.add(key to signals) }

        delay.record("target", applied)
        stop()
        assertTrue(restored.isEmpty())
        delay.record("10:target", applied)
        assertEquals(Action.WAIT, poll(0))
        stop()
        stop()
        assertEquals(listOf("10:target" to applied), restored)
        assertFalse(delay.waiting)
        assertNull(delay.key)
    }

    @Test
    fun `stopping cannot undo a newer launch or replay a zero delay exit`() {
        delay.record("target", applied)
        assertEquals(Action.WAIT, poll(0))
        delay.finish(opening = true) { _, _ -> error("A new launch owns the settings") }
        assertFalse(delay.waiting)
        delay.record("target", applied)
        assertEquals(Action.RESTORE, poll(100, seconds = 0))
        delay.finish(opening = false) { _, _ -> error("Already restored") }
    }

    @Test
    fun `a close and a manager stop belong only to the matching profile`() {
        val personal = FirewallKey.fromUid(12345, "target")
        val work = FirewallKey.fromUid(1012345, "target")
        assertFalse(personal == work)
        val stops = Hiding.ManagerStops()
        stops.record(personal, 1000)
        assertNull(stops.latestUserExit(personal, listOf(1100L), 500))
        assertEquals(1100L, stops.latestUserExit(work, listOf(1100L), 500))
        assertTrue(Hiding.openedAgainSinceClose(work, personal to 1100L, 900L))
        assertFalse(Hiding.openedAgainSinceClose(personal, personal to 1100L, 900L))
    }
}
