package moe.shizuku.manager.start

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What a `dumpsys usb` report says about the default USB function, and which modes can be put
 * back with `svc usb`.
 *
 * Worth a test because the value decides when the fix row shows a tick and what the way back
 * writes: a dump without the function line means the feature is off, while text that is not a
 * USB dump must not be mistaken for "No data transfer".
 */
class UsbDefaultModeTest {

    @Test
    fun `a named data mode is read from the dump`() {
        val dump = """
            USB MANAGER STATE (dumpsys usb):
              device_manager={
                  current_functions=MTP
                  current_functions_applied=true
                  screen_unlocked_functions=MTP
              }
        """.trimIndent()
        assertEquals("MTP", UsbDefaultMode.parseMode(dump))
    }

    @Test
    fun `a list takes its first mode and a numeric bit has a name`() {
        val list = "device_manager=\n  screen_unlocked_functions=[\n        MTP\n        PTP\n      ]\n"
        assertEquals("MTP", UsbDefaultMode.parseMode(list))
        assertEquals("NCM", UsbDefaultMode.parseMode("device_manager=\n  screen_unlocked_functions=0x400\n"))
    }

    @Test
    fun `no function line means no data transfer`() {
        assertEquals(UsbDefaultMode.NONE, UsbDefaultMode.parseMode("device_manager={\n}\n"))
        assertEquals(UsbDefaultMode.NONE, UsbDefaultMode.parseMode("device_manager=\n  screen_unlocked_functions=0\n"))
    }

    @Test
    fun `output that is not a USB dump is unknown`() {
        assertNull(UsbDefaultMode.parseMode(null))
        assertNull(UsbDefaultMode.parseMode(""))
        assertNull(UsbDefaultMode.parseMode("cmd: Can't find service: usb"))
    }

    @Test
    fun `only data modes have a command to restore them`() {
        assertEquals("mtp", UsbDefaultMode.functionName("MTP"))
        assertEquals("ptp", UsbDefaultMode.functionName("PTP"))
        assertEquals("rndis", UsbDefaultMode.functionName("RNDIS"))
        assertEquals("midi", UsbDefaultMode.functionName("MIDI"))
        assertEquals("ncm", UsbDefaultMode.functionName("NCM"))
        assertNull(UsbDefaultMode.functionName(UsbDefaultMode.NONE))
        assertNull(UsbDefaultMode.functionName(null))
        assertNull(UsbDefaultMode.functionName("UNKNOWN"))
    }
}
