package moe.shizuku.manager.manage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Filtering stale firewall entries for apps that have been uninstalled.
 */
class FirewallBlockedTest {

    @Test
    fun `uninstalled apps are dropped from the recorded firewall set when the shell is running`() {
        val active = PackageTools.installedFirewallBlocked(
            recorded = setOf("com.example.installed", "com.example.uninstalled", "10:com.example.work"),
            installed = setOf("com.example.installed", "10:com.example.work", "com.example.other"),
            shellRunning = true
        )

        assertEquals(setOf("com.example.installed", "10:com.example.work"), active)
    }

    @Test
    fun `recorded firewall entries are kept when the shell is not running`() {
        val recorded = setOf("com.example.hidden", "10:com.example.work")
        val active = PackageTools.installedFirewallBlocked(
            recorded = recorded,
            installed = setOf("com.example.other"),
            shellRunning = false
        )

        assertEquals(recorded, active)
    }

    @Test
    fun `recorded firewall entries are kept when installed enumeration is empty`() {
        val recorded = setOf("com.example.blocked")
        val active = PackageTools.installedFirewallBlocked(
            recorded = recorded,
            installed = emptySet(),
            shellRunning = true
        )

        assertEquals(recorded, active)
    }

    @Test
    fun `unblocking a missing uid succeeds only when unblocking with the shell running`() {
        assertTrue(PackageTools.unblockMissingUidApplied(blocked = false, shellRunning = true))
        assertFalse(PackageTools.unblockMissingUidApplied(blocked = true, shellRunning = true))
        assertFalse(PackageTools.unblockMissingUidApplied(blocked = false, shellRunning = false))
        assertFalse(PackageTools.unblockMissingUidApplied(blocked = true, shellRunning = false))
    }
}
