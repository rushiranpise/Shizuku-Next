package moe.shizuku.manager.receiver

import moe.shizuku.manager.receiver.AuthenticatedReceiver.Companion.NOTICE_INTERVAL_MS
import moe.shizuku.manager.receiver.AuthenticatedReceiver.Companion.noticeDue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthNoticeTest {

    @Test
    fun `a notice is held back only within the interval of the last one`() {
        val last = 1_000_000_000L
        assertTrue(noticeDue(0L, last))
        assertFalse(noticeDue(last, last + 1))
        assertTrue(noticeDue(last, last + NOTICE_INTERVAL_MS))
    }

    @Test
    fun `a clock set back does not silence the notices`() {
        assertTrue(noticeDue(1_000_000_000L, 999_999_999L))
    }
}
