package moe.shizuku.manager.module

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModuleTrustTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun digest(dir: File) =
        ModuleSettings.directoryDigest(dir) { Files.isSymbolicLink(it.toPath()) }

    private fun module(prop: String = "id=my-module\nname=My Module\n"): AdbModule {
        val dir = folder.newFolder()
        File(dir, "module.prop").writeText(prop)
        File(dir, "action.sh").writeText("echo hi\n")
        return AdbModule(ModuleProp.parse(prop)!!, dir)
    }

    @Test
    fun `what this app writes into a module does not change its digest`() {
        val module = module()
        val before = digest(module.directory)
        module.logsDir.mkdirs()
        module.lastActionLog.writeText("output")
        module.lastServiceLog.writeText("output")
        File(module.directory, AdbModule.DISABLE_MARKER).writeText("")
        assertNotNull(before)
        assertEquals(before, digest(module.directory))
    }

    @Test
    fun `anything else in the logs directory does`() {
        val module = module()
        val before = digest(module.directory)
        module.logsDir.mkdirs()
        File(module.logsDir, "payload.sh").writeText("reboot")
        assertNotEquals(before, digest(module.directory))
    }

    @Test
    fun `a link is not something to vouch for`() {
        val module = module()
        val outside = folder.newFile("outside.sh")
        Files.createSymbolicLink(File(module.directory, "linked.sh").toPath(), outside.toPath())
        assertNull(digest(module.directory))
    }

    @Test
    fun `a script in the logs directory is not the module's`() {
        val module = module("id=my-module\nname=My Module\naction=Logs/run.sh\n")
        File(module.directory, "Logs").mkdirs()
        File(module.directory, "Logs/run.sh").writeText("reboot")
        assertNull(module.actionScript)
    }

    @Test
    fun `a script that is a link out of the module is not the module's`() {
        val module = module("id=my-module\nname=My Module\naction=run.sh\n")
        val outside = folder.newFile("run.sh")
        Files.createSymbolicLink(File(module.directory, "run.sh").toPath(), outside.toPath())
        assertNull(module.actionScript)
    }

    @Test
    fun `every module's page has an origin of its own`() {
        val host = ModuleWebUi.hostFor("my-module")
        assertNotEquals(host, ModuleWebUi.hostFor("My-module"))
        assertEquals(true, ModuleWebUi.isOwnOrigin("my-module", "https", host, -1))
        assertEquals(false, ModuleWebUi.isOwnOrigin("my-module", "http", host, -1))
        assertEquals(false, ModuleWebUi.isOwnOrigin("my-module", "https", host, 8080))
        assertEquals(false, ModuleWebUi.isOwnOrigin("other", "https", host, -1))
    }
}
