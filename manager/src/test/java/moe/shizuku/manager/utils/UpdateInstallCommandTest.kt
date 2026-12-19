package moe.shizuku.manager.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/** The install command the server runs for an update. */
class UpdateInstallCommandTest {

    @Test
    fun `the update installs only for the current user`() {
        assertEquals(
            "pm install --user 0 -r -d -S 1234",
            updateInstallCommand(apkSize = 1234L, userId = 0)
        )
    }

    @Test
    fun `a copy in another profile updates that profile only`() {
        assertEquals(
            "pm install --user 95 -r -d -S 42",
            updateInstallCommand(apkSize = 42L, userId = 95)
        )
    }
}
