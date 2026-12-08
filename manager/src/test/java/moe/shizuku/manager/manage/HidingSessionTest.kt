package moe.shizuku.manager.manage

import moe.shizuku.manager.ShizukuSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which debugging toggle a running Shizuku really depends on.
 *
 * The guard is a refusal, so getting this wrong is silent: the app lets a list hide the toggle
 * that carries the server, and the server dies while hiding it.
 */
class HidingSessionTest {

    private fun carries(signal: Signal, method: Int, transport: Int) =
        Hiding.carriesSignal(signal, method, transport)

    @Test
    fun `wireless over the TLS port keeps wireless debugging`() {
        assertTrue(carries(Signal.WIRELESS_DEBUGGING, WIRELESS, TLS))
        assertFalse(carries(Signal.USB_DEBUGGING, WIRELESS, TLS))
    }

    @Test
    fun `wireless over the classic port keeps USB debugging`() {
        assertTrue(carries(Signal.USB_DEBUGGING, WIRELESS, TCP))
        assertFalse(carries(Signal.WIRELESS_DEBUGGING, WIRELESS, TCP))
    }

    @Test
    fun `usb keeps USB debugging`() {
        assertTrue(carries(Signal.USB_DEBUGGING, USB, TCP))
        assertFalse(carries(Signal.WIRELESS_DEBUGGING, USB, TCP))
    }

    @Test
    fun `a start without Wi-Fi over the classic port keeps only USB debugging`() {
        assertTrue(carries(Signal.USB_DEBUGGING, WIRELESS_NO_NETWORK, TCP))
        assertFalse(carries(Signal.WIRELESS_DEBUGGING, WIRELESS_NO_NETWORK, TCP))
    }

    @Test
    fun `a start without Wi-Fi over the wireless port keeps only wireless debugging`() {
        assertTrue(carries(Signal.WIRELESS_DEBUGGING, WIRELESS_NO_NETWORK, TLS))
        assertFalse(carries(Signal.USB_DEBUGGING, WIRELESS_NO_NETWORK, TLS))
    }

    @Test
    fun `an unknown transport keeps both toggles for a start without Wi-Fi`() {
        assertTrue(carries(Signal.USB_DEBUGGING, WIRELESS_NO_NETWORK, UNKNOWN))
        assertTrue(carries(Signal.WIRELESS_DEBUGGING, WIRELESS_NO_NETWORK, UNKNOWN))
    }

    @Test
    fun `a start that did not use adb keeps neither`() {
        assertFalse(carries(Signal.USB_DEBUGGING, ROOT, TCP))
        assertFalse(carries(Signal.WIRELESS_DEBUGGING, SYSTEM, TLS))
    }

    @Test
    fun `an unknown transport falls back to the method`() {
        assertTrue(carries(Signal.WIRELESS_DEBUGGING, WIRELESS, UNKNOWN))
        assertTrue(carries(Signal.USB_DEBUGGING, USB, UNKNOWN))
    }

    @Test
    fun `settings other than the two debugging toggles are never refused`() {
        assertFalse(carries(Signal.ACCESSIBILITY, WIRELESS_NO_NETWORK, TCP))
    }

    private companion object {
        private const val WIRELESS = ShizukuSettings.StartMethod.WIRELESS
        private const val USB = ShizukuSettings.StartMethod.USB
        private const val WIRELESS_NO_NETWORK = ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
        private const val ROOT = ShizukuSettings.StartMethod.ROOT
        private const val SYSTEM = ShizukuSettings.StartMethod.SYSTEM
        private const val UNKNOWN = ShizukuSettings.ADB_TRANSPORT_UNKNOWN
        private const val TCP = ShizukuSettings.ADB_TRANSPORT_TCP
        private const val TLS = ShizukuSettings.ADB_TRANSPORT_TLS
    }
}
