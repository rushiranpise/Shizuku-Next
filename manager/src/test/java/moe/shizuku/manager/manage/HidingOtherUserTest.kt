package moe.shizuku.manager.manage

import moe.shizuku.manager.utils.amReportedError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidingOtherUserTest {

    @Test
    fun `a read the shell did not answer is not a key that was never set`() {
        assertTrue(Hiding.parseShellRead(null).isFailure)

        val unset = Hiding.parseShellRead("__NULL__")
        assertTrue(unset.isSuccess)
        assertNull(unset.getOrNull())
        assertEquals("", Hiding.parseShellRead("__EMPTY__").getOrNull())
        assertEquals("pkg/.One", Hiding.parseShellRead("pkg/.One").getOrNull())
    }

    @Test
    fun `a device-wide setting is kept under this user for every copy of an app`() {
        for (signal in listOf(
            Signal.DEVELOPER_OPTIONS, Signal.USB_DEBUGGING,
            Signal.WIRELESS_DEBUGGING, Signal.PRIVATE_DNS
        )) {
            assertEquals(signal.name, 0, Hiding.settingsUser(signal, 10, myUserId = 0))
        }
        assertEquals(10, Hiding.settingsUser(Signal.ACCESSIBILITY, 10, myUserId = 0))
    }

    @Test
    fun `an activity named after an error is not a failed start`() {
        assertFalse(amReportedError("Starting: Intent { cmp=pkg/.ErrorActivity }\nstarted"))
        assertTrue(amReportedError("Starting: Intent { cmp=pkg/.Main }\nError type 3\nError: gone"))
    }
}
