package moe.shizuku.manager.service

import moe.shizuku.manager.service.HidingChannel.HIDING
import moe.shizuku.manager.service.HidingChannel.IDLE
import moe.shizuku.manager.service.HidingNotification.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HidingNotificationTest {

    private fun notice(
        sdk: Int = 26,
        hidingFor: String? = null,
        paused: Boolean = false,
        unavailable: Boolean = false,
        hiding: Boolean = true,
        rotatingFor: String? = null,
        rotationWaiting: Boolean = false,
        forcingDark: Boolean = false,
        darkWaiting: Boolean = false
    ) = HidingNotification(
        sdk, hidingFor, paused, unavailable, hiding, rotatingFor, rotationWaiting, forcingDark, darkWaiting
    )

    @Test
    fun `Android 7 keeps one identity and the original message order`() {
        for (sdk in 24..25) {
            val waiting = notice(sdk)
            assertEquals(HIDING, waiting.channel)
            assertEquals(Change.UPDATE, waiting.changeFrom(HIDING))
            assertEquals(Change.UPDATE, notice(sdk, unavailable = true).changeFrom(HIDING))
            assertTrue(notice(sdk, rotatingFor = "app").showHidingWatch)
        }
    }

    @Test
    fun `only startup and a change of identity need foreground promotion`() {
        val idle = notice()
        val active = notice(hidingFor = "app")
        assertEquals("hiding_idle", idle.channel.id)
        assertEquals(1456, idle.channel.notificationId)
        assertEquals("hiding", active.channel.id)
        assertEquals(1452, active.channel.notificationId)
        assertEquals(Change.FOREGROUND, idle.changeFrom(null))
        assertEquals(Change.UPDATE, idle.changeFrom(IDLE))
        assertEquals(Change.FOREGROUND, active.changeFrom(IDLE))
        assertEquals(Change.UPDATE, active.changeFrom(HIDING))
        assertEquals(Change.FOREGROUND, idle.changeFrom(HIDING))
    }

    @Test
    fun `resume and start again stay on the original channel when leaving idle`() {
        val paused = notice(paused = true)
        assertEquals(HIDING, paused.channel)
        assertEquals(Change.FOREGROUND, paused.changeFrom(IDLE))
        val stopped = notice(unavailable = true)
        assertEquals(HIDING, stopped.channel)
        assertEquals(Change.REMOVE, stopped.changeFrom(IDLE))
        assertEquals(Change.DETACH, stopped.changeFrom(HIDING))
    }

    @Test
    fun `a waiting list cannot mask another feature in effect`() {
        assertEquals(IDLE, notice(hiding = false, rotationWaiting = true).channel)
        assertEquals(IDLE, notice(hiding = false, darkWaiting = true).channel)
        assertEquals(HIDING, notice(hiding = false).channel)
        val rotation = notice(rotatingFor = "app", rotationWaiting = true)
        assertEquals(HIDING, rotation.channel)
        assertFalse(rotation.showHidingWatch)
        val dark = notice(sdk = 36, rotationWaiting = true, forcingDark = true)
        assertEquals(HIDING, dark.channel)
        assertFalse(dark.showHidingWatch)
        assertFalse(dark.showRotationWatch)
    }
}
