package moe.shizuku.manager.starter

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StarterLogTest {
    @get:Rule val folder = TemporaryFolder()
    private fun log(dir: String, text: String) =
        File(folder.newFolder(dir), "starter.log").apply { writeText(text) }

    @Test fun serverBeforeDividerAndReusedPid() {
        val data = log("data", """
            [100-42] info: ---- start ----
            [100-42] server(7): stale
            [200-42] server(7): startup failed
            [200-42] stack frame
            [200-42] info: ---- start ----
            [200-42] info: shizuku_server pid is 7
            [200-42] server(7): last
        """.trimIndent())
        assertEquals("server(7): startup failed\nstack frame\ninfo: shizuku_server pid is 7\nserver(7): last",
            StarterLog.latest(listOf(data))?.second)
    }

    @Test fun currentMediaLogWinsEvenWhenDataIsNonempty() {
        val data = log("data", "[100-1] stale\n[200-2] early\n")
        val media = log("media", "[200-2] info: ---- start ----\n[200-2] latest\n")
        assertTrue(data.setLastModified(media.lastModified() - 5000))
        assertEquals(media to "early\nlatest", StarterLog.latest(listOf(data, media)))
    }

    @Test fun preservesEarlyLinesAcrossRotation() {
        val data = log("data", "[200-7] info: ---- start ----\n[200-7] native\n")
        File(data.parentFile, "starter.log.1").writeText("[100-7] stale\n[200-7] early\n")
        assertEquals(data to "early\nnative", StarterLog.latest(listOf(data)))
    }

    @Test fun newestAttemptWinsWithEqualFileTimes() {
        val data = log("data", "[300-5] current\n")
        val media = log("media", "[200-7] old\n")
        assertTrue(media.setLastModified(data.lastModified()))
        assertEquals(data to "current", StarterLog.latest(listOf(data, media)))
    }

    @Test fun replacedParentExitingLastDoesNotHideNewAttempt() {
        val data = log("data", """
            [100-1] info: ---- start ----
            [200-2] server(7): startup failed
            [200-2] info: ---- start ----
            [200-2] info: shizuku_server pid is 7
            [100-1] warn: the server was killed by signal 9
            [100-1] info: shizuku_starter exit with 0
        """.trimIndent())
        val media = log("media", "[100-1] older server")
        assertTrue(media.setLastModified(data.lastModified() + 5000))
        assertEquals(data to "server(7): startup failed\ninfo: shizuku_server pid is 7",
            StarterLog.latest(listOf(data, media)))
    }

    @Test fun lateDeferredDividerFromOlderParentDoesNotHideNewerAttempt() {
        val data = log("data", """
            [100-1] info: starter begin
            [200-2] info: ---- start ----
            [200-2] server(7): startup failed
            [100-1] info: ---- start ----
            [100-1] info: shizuku_server pid is 9
            [100-1] info: shizuku_starter exit with 0
        """.trimIndent())
        val latest = StarterLog.latest(listOf(data))
        assertEquals(data, latest?.first)
        assertEquals("server(7): startup failed", latest?.second)
    }

    @Test fun noDividerOrLegacyLog() {
        val data = log("data", "   ")
        assertNull(StarterLog.latest(listOf(data)))
        data.writeText("old\ninfo: ---- start ----\nlegacy")
        assertEquals(data to "legacy", StarterLog.latest(listOf(data)))
        data.appendText("\n[300-1] server only\n[300-1] \n")
        assertEquals(data to "server only", StarterLog.latest(listOf(data)))
    }
}
