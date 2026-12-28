package moe.shizuku.manager.manage

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How package records from several Android users become one list.
 *
 * A query with `MATCH_UNINSTALLED_PACKAGES` returns a record for a user even when the package is
 * not installed for that user. Those records must not become extra rows when another user has the
 * package, while a package installed for nobody must still show once.
 */
class InstalledPackagesTest {

    private fun record(
        name: String,
        userId: Int,
        appId: Int = 1000,
        installed: Boolean = true
    ): PackageInfo = PackageInfo().apply {
        packageName = name
        applicationInfo = ApplicationInfo().apply {
            uid = userId * 100000 + appId
            flags = if (installed) ApplicationInfo.FLAG_INSTALLED else 0
        }
    }

    @Test
    fun `a package installed for one user is listed once`() {
        val owner = record("com.example.app", userId = 0)
        val secondUser = record("com.example.app", userId = 10, installed = false)

        val result = InstalledPackages.mergeUserPackages(
            listOf(0 to listOf(owner), 10 to listOf(secondUser))
        )

        assertEquals(1, result.size)
        assertSame(owner, result.single())
    }

    @Test
    fun `a package installed for two users has one row for each installed copy`() {
        val owner = record("com.example.app", userId = 0)
        val secondUser = record("com.example.app", userId = 10, installed = false)
        val workProfile = record("com.example.app", userId = 11)

        val result = InstalledPackages.mergeUserPackages(
            listOf(
                0 to listOf(owner),
                10 to listOf(secondUser),
                11 to listOf(workProfile)
            )
        )

        assertEquals(listOf(owner, workProfile), result)
    }

    @Test
    fun `a package installed for no user still gets one row`() {
        val secondUser = record("com.example.gone", userId = 10, installed = false)
        val workProfile = record("com.example.gone", userId = 11, installed = false)

        val result = InstalledPackages.mergeUserPackages(
            listOf(10 to listOf(secondUser), 11 to listOf(workProfile))
        )

        assertEquals(1, result.size)
        assertSame(secondUser, result.single())
    }

    @Test
    fun `a removed package keeps its user tag beside installed rows`() {
        val owner = record("com.example.removed", userId = 0)
        val removed = PackageInfo().apply {
            packageName = "com.example.removed"
            versionName = "1.0"
        }

        val result = InstalledPackages.mergeUserPackages(
            listOf(0 to listOf(owner), 10 to listOf(removed))
        )

        assertEquals(2, result.size)
        assertSame(owner, result[0])
        assertTrue(result[1] is RemovedPackageInfo)
        assertEquals(10, (result[1] as RemovedPackageInfo).removedUser)
    }
}
