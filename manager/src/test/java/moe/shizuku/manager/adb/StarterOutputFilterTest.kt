package moe.shizuku.manager.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StarterOutputFilterTest {

    @Test
    fun `only an exact native busy response allows joining`() {
        val seen = mutableListOf<String>()
        val buffer = StarterLineBuffer { seen += it }
        buffer.append("warn: $STARTER_BUSY\n")
        assertFalse(buffer.busy)
        buffer.append("info: another ADB star")
        assertFalse(buffer.busy)
        buffer.append("ter is in progress\r\n")
        assertTrue(buffer.busy)
        assertEquals(STARTER_BUSY, seen.last())
    }

    @Test
    fun `the lines that say what the starter did are kept`() {
        listOf(
            "info: found active server process 1234",
            "info: killed process 1234",
            "info: shizuku_server pid is 99",
            "warn: the server was killed by signal 9, 120 ms after it started",
            "warn: the server exited with 1, 40 ms after it started",
            "info: the server is still running",
            "fatal: can't fork",
            "warn: can't switch cgroup: every path refused"
        ).forEach { assertTrue(it, isStarterLineWorthLogging(it)) }
    }

    @Test
    fun `progress chatter and blank lines are dropped`() {
        assertFalse(isStarterLineWorthLogging("info: checking for existing server processes..."))
        assertFalse(isStarterLineWorthLogging("info: use apk path from argv"))
        assertFalse(isStarterLineWorthLogging("   "))
    }

    @Test
    fun `the starter pid is read when its line is complete`() {
        var pid = 0
        val buffer = StarterLineBuffer({ pid = it }) {}
        buffer.append("info: shizuku_server pi")
        assertEquals(0, pid)
        buffer.append("d is 99\ninfo: the server is still running")
        assertEquals(99, pid)
    }

    @Test
    fun `a line split across chunks is passed on whole, once`() {
        val seen = mutableListOf<String>()
        val buffer = StarterLineBuffer { seen += it }

        buffer.append("info: checking\nwarn: the server was ki")
        assertEquals(emptyList<String>(), seen)
        buffer.append("lled by signal 9\ninfo: killed pro")
        assertEquals(listOf("warn: the server was killed by signal 9"), seen)
        buffer.append("cess 5")
        buffer.flush()
        assertEquals(
            listOf("warn: the server was killed by signal 9", "info: killed process 5"),
            seen
        )
    }
}
