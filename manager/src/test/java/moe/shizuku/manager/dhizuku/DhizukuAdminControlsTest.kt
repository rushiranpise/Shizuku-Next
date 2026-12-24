package moe.shizuku.manager.dhizuku

import moe.shizuku.manager.manage.BootCriticalPackages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Boot-critical packages must never be suspended by the Device Owner control. */
class DhizukuAdminControlsTest {
    @Test
    fun systemPackagesAreBootCritical() {
        assertTrue(BootCriticalPackages.isBootCritical("android", false))
        assertTrue(BootCriticalPackages.isBootCritical("com.android.systemui", false))
        assertTrue(BootCriticalPackages.isBootCritical("com.android.settings", false))
        assertTrue(BootCriticalPackages.isBootCritical("com.android.phone", false))
        assertTrue(BootCriticalPackages.isBootCritical("com.google.android.permissioncontroller", false))
        assertFalse(BootCriticalPackages.isBootCritical("com.example.app", false))
    }

    @Test
    fun persistentAppsAreBootCritical() {
        assertTrue(BootCriticalPackages.isBootCritical("com.example.daemon", true))
    }

    @Test
    fun planSkipsBootCriticalAndMissingPackages() {
        val plan =
            DhizukuAdminControls.planSuspension(
                installed = setOf("com.android.systemui", "com.example.app"),
                currentlySuspended = emptySet(),
                desired = setOf("com.android.systemui", "com.example.app", "com.example.missing"),
                bootCritical = setOf("com.android.systemui")
            )
        assertEquals(listOf("com.example.app"), plan.toSuspend)
        assertEquals(emptyList<String>(), plan.toUnsuspend)
    }

    @Test
    fun planUnsuspendsWhatWasRemovedFromTheSelection() {
        val plan =
            DhizukuAdminControls.planSuspension(
                installed = setOf("com.example.one", "com.example.two", "com.android.systemui"),
                currentlySuspended = setOf("com.example.one", "com.example.two", "com.android.systemui"),
                desired = setOf("com.example.one"),
                bootCritical = setOf("com.android.systemui")
            )
        assertEquals(emptyList<String>(), plan.toSuspend)
        assertEquals(listOf("com.android.systemui", "com.example.two"), plan.toUnsuspend)
    }
}
