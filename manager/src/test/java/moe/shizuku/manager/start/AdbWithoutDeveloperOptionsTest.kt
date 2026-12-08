package moe.shizuku.manager.start

import moe.shizuku.manager.ShizukuSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which settings are written when "Disable Developer options" is applied.
 *
 * A Root start needs no ADB toggle, so writing one would switch debugging on for no reason. The
 * wireless write was the one that made Android ask to trust the network after every reboot.
 */
class AdbWithoutDeveloperOptionsTest {

    @Test
    fun `root start only turns off developer options`() {
        assertEquals(
            listOf("development_settings_enabled" to 0),
            writesFor(ShizukuSettings.StartMethod.ROOT)
        )
    }

    @Test
    fun `wireless start keeps wireless debugging on`() {
        assertEquals(
            listOf(
                "development_settings_enabled" to 0,
                "adb_wifi_enabled" to 1
            ),
            writesFor(ShizukuSettings.StartMethod.WIRELESS)
        )
    }

    @Test
    fun `usb start keeps usb debugging on`() {
        assertEquals(
            listOf(
                "development_settings_enabled" to 0,
                "adb_enabled" to 1
            ),
            writesFor(ShizukuSettings.StartMethod.USB)
        )
    }

    private fun writesFor(method: Int): List<Pair<String, Int>> {
        val writes = mutableListOf<Pair<String, Int>>()
        assertTrue(
            applyAdbWithoutDeveloperOptions(method) { key, value ->
                writes += key to value
                true
            }
        )
        return writes
    }
}
