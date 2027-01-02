package moe.shizuku.manager.utils

import com.reandroid.apk.AndroidFrameworks
import com.reandroid.apk.ApkModule
import com.reandroid.apk.FrameworkApk
import com.reandroid.apk.framework.FrameworkManager
import com.reandroid.archive.ByteInputSource
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * What a hidden copy is called after it is built or updated, read back off the APK the platform
 * would install.
 *
 * The name is the old one with a suffix on the end - the only shape a hidden name has - and a
 * rename that writes the new name into the manifest before rewriting what carries the old one puts
 * the suffix on twice. The copy then installs under a package of its own while its providers still
 * answer for the running one, which the platform refuses as INSTALL_FAILED_CONFLICTING_PROVIDER:
 * issue #94, where an update could be neither installed nor made. None of that shows up in a test of
 * the rewrite rule alone, because the rule is right and the order was wrong, which is why this one
 * goes through the artifact.
 */
class RenamePackageTest {

    private val original = "moe.shizuku.privileged.api"

    /** What appending a suffix makes: a letter and four more characters, on the end of the old name. */
    private val suffixed = "$original.v19r8"

    /** The other shape a hidden name can have, which does not begin with the old name at all. */
    private val reprefixed = "moe.morphe.shizuku.privileged.api"

    private val attrName = 0x01010003
    private val attrAuthorities = 0x01010018

    /** The app's manifest in miniature: the name itself, a provider authority and an action. */
    private fun module(): ApkModule {
        val tableBlock = TableBlock()
        val manifest = AndroidManifestBlock()

        val module =
            ApkModule().apply {
                setTableBlock(tableBlock)
                setManifest(manifest)
                add(ByteInputSource(ByteArray(0), "classes.dex"))
            }

        tableBlock.newPackage(0x7f, original)

        manifest.setPackageName(original)
        manifest.setVersionCode(1)
        manifest.setVersionName("1.0")
        manifest.setTargetSdkVersion(36)
        manifest.setMinSdkVersion(24)

        val application = manifest.getOrCreateApplicationElement()

        val provider = application.newElement("provider")
        provider.getOrCreateAndroidAttribute("name", attrName)
            .setValueAsString("androidx.core.content.FileProvider")
        provider.getOrCreateAndroidAttribute("authorities", attrAuthorities)
            .setValueAsString("$original.fileprovider")

        val receiver = application.newElement("receiver")
        receiver.getOrCreateAndroidAttribute("name", attrName)
            .setValueAsString("com.example.Receiver")
        receiver.newElement("intent-filter").newElement("action")
            .getOrCreateAndroidAttribute("name", attrName)
            .setValueAsString("$original.START")

        val stopReceiver = application.newElement("receiver")
        stopReceiver.getOrCreateAndroidAttribute("name", attrName)
            .setValueAsString("com.example.StopReceiver")
        stopReceiver.newElement("intent-filter").newElement("action")
            .getOrCreateAndroidAttribute("name", attrName)
            .setValueAsString("$original.STOP")

        return module
    }

    /** [module] written out, renamed, written again and read back as a device reads it. */
    private fun renamedTo(newName: String): ApkModule {
        val built = File.createTempFile("rename", ".apk")
        val renamed = File.createTempFile("renamed", ".apk")
        try {
            module().writeApk(built)
            val loaded = ApkModule.loadApkFile(built)
            loaded.androidManifest.renamePackage(original, newName)
            loaded.tableBlock?.renameResourcePackage(original, newName)
            loaded.writeApk(renamed)
            return ApkModule.loadApkFile(renamed)
        } finally {
            built.delete()
            renamed.delete()
        }
    }

    /** The package names its resource table holds: the name launchers read besides the manifest's. */
    private fun resourcePackages(module: ApkModule): List<String> =
        module.tableBlock.listPackages().map { it.name }

    private fun authorities(manifest: AndroidManifestBlock): List<String> =
        manifest.recursiveElements()
            .asSequence()
            .flatMap { element ->
                element.getAttributes().asSequence().filter { it.name == "authorities" }
            }
            .map { it.valueAsString }
            .toList()

    private fun actions(manifest: AndroidManifestBlock, suffix: String): List<String> =
        manifest.recursiveElements()
            .asSequence()
            .flatMap { element ->
                element.getAttributes().asSequence().filter { it.name == "name" }
            }
            .map { it.valueAsString }
            .filter { it.endsWith(suffix) }
            .toList()

    @Test
    fun `a name made by appending a suffix keeps the suffix once`() {
        val module = renamedTo(suffixed)
        val manifest = module.androidManifest

        assertEquals(suffixed, manifest.packageName)
        assertEquals(listOf("$suffixed.fileprovider"), authorities(manifest))
        assertEquals(listOf("$suffixed.START", "$original.START"), actions(manifest, ".START"))
        assertEquals(listOf("$suffixed.STOP", "$original.STOP"), actions(manifest, ".STOP"))
    }

    @Test
    fun `a name with a different front is rewritten all the same`() {
        val module = renamedTo(reprefixed)
        val manifest = module.androidManifest

        assertEquals(reprefixed, manifest.packageName)
        assertEquals(listOf("$reprefixed.fileprovider"), authorities(manifest))
        assertEquals(listOf("$reprefixed.START", "$original.START"), actions(manifest, ".START"))
        assertEquals(listOf("$reprefixed.STOP", "$original.STOP"), actions(manifest, ".STOP"))
    }

    @Test
    fun `the resource table names the same package as the manifest`() {
        // Launchers such as HONOR's read the resource table's name too, and skip adaptive icon
        // masking when it still holds the old one (issue #444).
        assertEquals(listOf(suffixed), resourcePackages(renamedTo(suffixed)))
        assertEquals(listOf(reprefixed), resourcePackages(renamedTo(reprefixed)))
    }

    @Test
    fun `a table package that is not the app is left alone`() {
        val shared = "com.example.shared"
        val table = TableBlock()
        table.newPackage(0x7f, original)
        table.newPackage(0x80, shared)

        assertEquals(1, table.renameResourcePackage(original, suffixed))
        assertEquals(listOf(suffixed, shared), table.listPackages().map { it.name })

        assertEquals(0, table.renameResourcePackage(original, reprefixed))
        assertEquals(listOf(suffixed, shared), table.listPackages().map { it.name })
    }

    /** Stands in for the device, where the manager APK carries none of ARSCLib's framework files. */
    private class RefusingFrameworks : FrameworkManager() {
        override fun get(version: Int): FrameworkApk? = null

        override fun getBestMatch(version: Int): FrameworkApk =
            throw AssertionError("asked for framework $version")

        override fun getNearestVersion(version: Int): Int =
            throw AssertionError("asked for the nearest framework to $version")

        override fun getLatestVersion(): Int = throw AssertionError("asked for the latest framework")

        override fun getLatest(): FrameworkApk = throw AssertionError("asked for the latest framework")
    }

    @Test
    fun `renaming does not ask for framework resources the apk does not carry`() {
        // The packaged manager excludes all Java resources, so the framework files ARSCLib can
        // load are not on a device. Opening the table used to ask for them and fail with
        // "No resource found for version: 0" (issue #459), which this refusal reproduces.
        val built = File.createTempFile("rename", ".apk")
        val renamed = File.createTempFile("renamed", ".apk")
        val previous = AndroidFrameworks.getFrameworkManager()
        AndroidFrameworks.setFrameworkManager(RefusingFrameworks())
        try {
            module().writeApk(built)
            val loaded = loadApkForRename(built)
            loaded.androidManifest.renamePackage(original, suffixed)
            loaded.tableBlock?.renameResourcePackage(original, suffixed)
            loaded.writeApk(renamed)

            val readBack = loadApkForRename(renamed)
            assertEquals(suffixed, readBack.androidManifest.packageName)
            assertEquals(listOf(suffixed), resourcePackages(readBack))
        } finally {
            AndroidFrameworks.setFrameworkManager(previous)
            built.delete()
            renamed.delete()
        }
    }
}
