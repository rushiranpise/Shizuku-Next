package moe.shizuku.manager.start

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule behind the end of the no-network retry loop (issue #302).
 *
 * Without it every attempt spent its full forced window - two minutes of settings writes, a hotspot
 * and a discovery search - and WorkManager queued another one behind it, indefinitely.
 */
class StartRetryRuleTest {

    @Test
    fun `an unforced start keeps retrying`() {
        assertTrue(StartRetryRule.shouldRetry(forced = false, attemptsMade = 1))
        assertTrue(StartRetryRule.shouldRetry(forced = false, attemptsMade = 20))
    }

    @Test
    fun `a forced start gets three attempts and then stops`() {
        assertTrue(StartRetryRule.shouldRetry(forced = true, attemptsMade = 1))
        assertTrue(StartRetryRule.shouldRetry(forced = true, attemptsMade = 2))
        assertFalse(StartRetryRule.shouldRetry(forced = true, attemptsMade = 3))
        assertFalse(StartRetryRule.shouldRetry(forced = true, attemptsMade = 4))
    }

    @Test
    fun `the carried count wins when a retry starts from zero`() {
        assertEquals(1, StartRetryRule.attemptsMade(runAttemptCount = 0, carriedAttempts = 0))
        assertEquals(2, StartRetryRule.attemptsMade(runAttemptCount = 0, carriedAttempts = 1))
        assertEquals(3, StartRetryRule.attemptsMade(runAttemptCount = 0, carriedAttempts = 2))
    }

    @Test
    fun `WorkManager's own count is used when it is further along`() {
        assertEquals(3, StartRetryRule.attemptsMade(runAttemptCount = 2, carriedAttempts = 0))
        assertEquals(3, StartRetryRule.attemptsMade(runAttemptCount = 2, carriedAttempts = 1))
    }
}
