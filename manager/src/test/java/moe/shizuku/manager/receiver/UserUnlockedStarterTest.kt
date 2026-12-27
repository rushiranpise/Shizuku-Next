package moe.shizuku.manager.receiver

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserUnlockedStarterTest {

    @Test
    fun `registers for unlock when only module auto-start is enabled`() {
        assertTrue(
            UserUnlockedStarter.shouldRegisterForUnlock(
                startOnBoot = false,
                watchdog = false,
                hidingArmed = false,
                ringerLockWork = false,
                moduleAutoStart = true,
            )
        )
    }

    @Test
    fun `skips unlock registration when all deferred features are disabled`() {
        assertFalse(
            UserUnlockedStarter.shouldRegisterForUnlock(
                startOnBoot = false,
                watchdog = false,
                hidingArmed = false,
                ringerLockWork = false,
                moduleAutoStart = false,
            )
        )
    }
}
