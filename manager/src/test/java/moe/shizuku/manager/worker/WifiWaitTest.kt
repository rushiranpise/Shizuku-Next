package moe.shizuku.manager.worker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiWaitTest {

    @Test
    fun `no active work clears the wait`() {
        assertEquals(
            WifiArrivalAction.DISARM,
            wifiArrivalAction(
                wifiConnected = true,
                hasActiveWork = false,
                workRunning = false,
                runAttemptCount = 0,
                defaultSatisfiesWait = false
            )
        )
    }

    @Test
    fun `a running attempt is left alone`() {
        assertEquals(
            WifiArrivalAction.IGNORE,
            wifiArrivalAction(
                wifiConnected = true,
                hasActiveWork = true,
                workRunning = true,
                runAttemptCount = 0,
                defaultSatisfiesWait = false
            )
        )
    }

    @Test
    fun `local-only wifi starts the wait on the first try`() {
        assertEquals(
            WifiArrivalAction.REQUEUE,
            wifiArrivalAction(
                wifiConnected = true,
                hasActiveWork = true,
                workRunning = false,
                runAttemptCount = 0,
                defaultSatisfiesWait = false
            )
        )
    }

    @Test
    fun `default wifi on the first try is left to WorkManager`() {
        assertEquals(
            WifiArrivalAction.IGNORE,
            wifiArrivalAction(
                wifiConnected = true,
                hasActiveWork = true,
                workRunning = false,
                runAttemptCount = 0,
                defaultSatisfiesWait = true
            )
        )
    }

    @Test
    fun `default wifi after a retry is put back to reset the backoff`() {
        assertEquals(
            WifiArrivalAction.REQUEUE,
            wifiArrivalAction(
                wifiConnected = true,
                hasActiveWork = true,
                workRunning = false,
                runAttemptCount = 2,
                defaultSatisfiesWait = true
            )
        )
    }

    @Test
    fun `no wifi changes nothing`() {
        assertEquals(
            WifiArrivalAction.IGNORE,
            wifiArrivalAction(
                wifiConnected = false,
                hasActiveWork = true,
                workRunning = false,
                runAttemptCount = 0,
                defaultSatisfiesWait = false
            )
        )
    }

    @Test
    fun `any wifi default satisfies the request from android 9`() {
        assertTrue(defaultSatisfiesWifiWait(sdkInt = 28, hasWifiTransport = true, hasValidated = false))
        assertFalse(defaultSatisfiesWifiWait(sdkInt = 28, hasWifiTransport = false, hasValidated = true))
    }

    @Test
    fun `android 8 needs a validated wifi default`() {
        assertTrue(defaultSatisfiesWifiWait(sdkInt = 27, hasWifiTransport = true, hasValidated = true))
        assertFalse(defaultSatisfiesWifiWait(sdkInt = 27, hasWifiTransport = true, hasValidated = false))
    }

    @Test
    fun `android 7 only needs a connected wifi default`() {
        assertTrue(defaultSatisfiesWifiWait(sdkInt = 25, hasWifiTransport = true, hasValidated = false))
        assertFalse(defaultSatisfiesWifiWait(sdkInt = 25, hasWifiTransport = false, hasValidated = true))
    }
}
