package moe.shizuku.manager.install

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import moe.shizuku.manager.utils.ExternalApkInstaller.format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppInstallTest {
    @Test
    fun `unnamed bundles can still be unpacked without a central directory`() = runBlocking {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("base.apk"))
            zip.write(byteArrayOf(1, 2, 3))
            zip.closeEntry()
            // The central directory is only written by finish/close.
            assertTrue(AppInstall.probeSplit(bytes.toByteArray().inputStream()))
        }
    }

    @Test
    fun `the last probe entry needs only its header`() = runBlocking {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            repeat(AppInstall.MAX_PROBE_ENTRIES) { zip.putNextEntry(ZipEntry("asset$it")) }
            assertFalse(AppInstall.probeSplit(bytes.toByteArray().inputStream()))
        }
    }

    @Test
    fun `a large OBB before base works with both the directory and streaming probes`() = runBlocking {
        inspect("main.obb", "base.apk", firstSize = 8 * 1024 * 1024) {
            assertEquals("bundle", format(it, "bin"))
            assertNull(format(it, "apks", freeSpace = 8L * 1024 * 1024))
            assertEquals("apks", format(it, "apks", freeSpace = 9L * 1024 * 1024))
            assertTrue(AppInstall.probeSplit(java.io.File(it.name).inputStream()))
        }
    }

    private inline fun inspect(vararg entries: String, firstSize: Int = 0, check: (ZipFile) -> Unit) {
        val file = Files.createTempFile("install-", ".zip").toFile()
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                entries.forEachIndexed { index, name ->
                    zip.putNextEntry(ZipEntry(name))
                    if (index == 0) zip.write(ByteArray(firstSize))
                }
            }
            ZipFile(file).use(check)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `an embedded apk cannot hide the outer manifest after the old probe limit`() = runBlocking {
        inspect("assets/base.apk", *Array(255) { "asset$it" }, "AndroidManifest.xml") {
            assertEquals("apk", format(it, "apks"))
            assertEquals("apk", format(it, "apks", freeSpace = 0L))
        }
        inspect(*Array(256) { "asset$it" }, "base.apk") {
            assertNull(format(it, "bin"))
        }
    }

    @Test
    fun `only a recognized split format qualifies for a split handler`() = runBlocking {
        inspect("AndroidManifest.xml/", "base.apk") { zip ->
            for (suffix in listOf("apks", "apkm", "xapk")) assertEquals(suffix, format(zip, suffix))
            assertEquals("bundle", format(zip, "bin"))
            assertNull(format(zip, "apk"))
        }
        inspect("toc.pb", "splits/base-master.apk") {
            assertEquals("apks", format(it, "bin"))
            assertNull(format(it, "apk"))
        }
        inspect("readme.txt") {
            assertNull(format(it, "apk"))
            assertNull(format(it, "apks"))
        }
    }
}
