package moe.shizuku.manager.authorization

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the permission history keeps, drops and refuses; see [PermissionHistoryCodec]. */
class PermissionHistoryTest {

    private fun event(time: Long, name: String = "com.example.app", action: PermissionAction = PermissionAction.GRANTED) =
        PermissionEvent(time, 10123, name, action)

    private fun tempFile(): File =
        File.createTempFile("permission_history", ".log").also { it.delete(); it.deleteOnExit() }

    // renameTo replaces an existing file on Android and Linux. The Windows JVM needs NIO move.
    private fun replaceInTest(from: File, to: File): Boolean = runCatching {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }.isSuccess

    @Test
    fun `events survive an encode and decode`() {
        val events = PermissionAction.entries.mapIndexed { i, a -> event(1_000L + i, "com.example.a$i", a) }
        assertEquals(events, PermissionHistoryCodec.decode(PermissionHistoryCodec.encode(events)))
    }

    @Test
    fun `an empty history encodes to nothing and decodes to nothing`() {
        assertEquals("", PermissionHistoryCodec.encode(emptyList()))
        assertEquals(emptyList<PermissionEvent>(), PermissionHistoryCodec.decode(""))
    }

    @Test
    fun `a line that does not parse is dropped and the rest is kept`() {
        val text = listOf(
            "1000\t10123\tG\tcom.good.one",
            "not a line",
            "abc\t10123\tG\tcom.bad.time",
            "1001\t-5\tG\tcom.bad.uid",
            "1002\t10123\tX\tcom.bad.action",
            "1003\t10123\tG\tcom.bad name",
            "1004\t10123\tG\tcom.too\tmany\tfields",
            "1005\t10123\tR\tcom.good.two"
        ).joinToString("\n")
        assertEquals(
            listOf(
                event(1000, "com.good.one", PermissionAction.GRANTED),
                event(1005, "com.good.two", PermissionAction.REVOKED)
            ),
            PermissionHistoryCodec.decode(text)
        )
    }

    @Test
    fun `only the characters of a package name are accepted`() {
        assertTrue(PermissionHistoryCodec.isValidPackageName("com.example.App_2"))
        assertFalse(PermissionHistoryCodec.isValidPackageName(""))
        assertFalse(PermissionHistoryCodec.isValidPackageName("com.example\nforged"))
        assertFalse(PermissionHistoryCodec.isValidPackageName("com.example\tforged"))
        assertFalse(PermissionHistoryCodec.isValidPackageName("com.example/../x"))
        assertFalse(PermissionHistoryCodec.isValidPackageName("a".repeat(256)))
    }

    @Test
    fun `a name that could forge a line is never written`() {
        val forged = event(1, "com.example\n9999\t1\tG\tcom.evil")
        assertEquals("", PermissionHistoryCodec.encode(listOf(forged)))
        assertEquals(emptyList<PermissionEvent>(), PermissionHistoryCodec.append(emptyList(), forged))
    }

    @Test
    fun `the oldest events go first past the limit`() {
        var events = emptyList<PermissionEvent>()
        for (i in 1..5) events = PermissionHistoryCodec.append(events, event(i.toLong()), max = 3)
        assertEquals(listOf(3L, 4L, 5L), events.map { it.timeMillis })
    }

    @Test
    fun `a file longer than the limit is cut to the newest events`() {
        val text = (1..(PermissionHistoryCodec.MAX_EVENTS + 50))
            .joinToString("\n") { "$it\t1\tG\tcom.example.app" }
        val decoded = PermissionHistoryCodec.decode(text)
        assertEquals(PermissionHistoryCodec.MAX_EVENTS, decoded.size)
        assertEquals(51L, decoded.first().timeMillis)
    }

    @Test
    fun `the store reads back newest first`() {
        val file = tempFile()
        var now = 100L
        val store = PermissionHistoryStore(file, clock = { now++ }, replace = ::replaceInTest)
        store.record(10123, "com.example.first", PermissionAction.GRANTED)
        store.record(10124, "com.example.second", PermissionAction.DENIED)
        assertEquals(
            listOf("com.example.second", "com.example.first"),
            store.read().map { it.packageName }
        )
        file.delete()
    }

    @Test
    fun `the store keeps no more than its limit`() {
        val file = tempFile()
        var now = 0L
        val store = PermissionHistoryStore(file, clock = { now++ }, max = 3, replace = ::replaceInTest)
        repeat(10) { store.record(1, "com.example.app", PermissionAction.REVOKED) }
        assertEquals(listOf(9L, 8L, 7L), store.read().map { it.timeMillis })
        file.delete()
    }

    @Test
    fun `a damaged file reads as what can be read and a new event still lands`() {
        val file = tempFile()
        file.writeText("garbage\n1000\t1\tG\tcom.example.kept\n\u0000\u0000\n")
        val store = PermissionHistoryStore(file, clock = { 2000L }, replace = ::replaceInTest)
        store.record(2, "com.example.new", PermissionAction.GRANTED_ONCE)
        assertEquals(listOf("com.example.new", "com.example.kept"), store.read().map { it.packageName })
        file.delete()
    }

    @Test
    fun `a failed replacement leaves the earlier history whole`() {
        val file = tempFile()
        val before = PermissionHistoryStore(file, clock = { 1000L })
        before.record(1, "com.example.kept", PermissionAction.GRANTED)
        val kept = file.readText()

        val failing = PermissionHistoryStore(file, clock = { 2000L }, replace = { _, _ -> false })
        failing.record(2, "com.example.lost", PermissionAction.REVOKED)

        assertEquals(kept, file.readText())
        assertEquals(listOf("com.example.kept"), failing.read().map { it.packageName })
        assertFalse(File(file.parentFile, file.name + ".tmp").exists())
        file.delete()
    }

    @Test
    fun `a replacement that throws also leaves the earlier history whole`() {
        val file = tempFile()
        PermissionHistoryStore(file, clock = { 1000L }).record(1, "com.example.kept", PermissionAction.GRANTED)
        val kept = file.readText()

        val failing = PermissionHistoryStore(file, replace = { _, _ -> throw java.io.IOException("disk") })
        failing.record(2, "com.example.lost", PermissionAction.REVOKED)

        assertEquals(kept, file.readText())
        assertFalse(File(file.parentFile, file.name + ".tmp").exists())
        file.delete()
    }

    @Test
    fun `clearing removes the file and an unreadable path never throws`() {
        val file = tempFile()
        val store = PermissionHistoryStore(file)
        store.record(1, "com.example.app", PermissionAction.GRANTED)
        store.clear()
        assertFalse(file.exists())
        assertEquals(emptyList<PermissionEvent>(), store.read())

        val broken = PermissionHistoryStore(File("/nonexistent-dir/permission_history.log"))
        broken.record(1, "com.example.app", PermissionAction.GRANTED)
        assertEquals(emptyList<PermissionEvent>(), broken.read())
    }

    private fun asyncHistory(file: File): AsyncPermissionHistory {
        var now = 0L
        return AsyncPermissionHistory(
            lazyOf(PermissionHistoryStore(file, clock = { now++ }, replace = ::replaceInTest)),
            daemonDispatcher()
        )
    }

    // One thread that does not keep the test JVM alive, standing in for Dispatchers.IO.limitedParallelism(1).
    private fun daemonDispatcher() =
        Executors.newSingleThreadExecutor { r -> Thread(r).apply { isDaemon = true } }.asCoroutineDispatcher()

    @Test
    fun `records are written in the order they were made and a read waits for them`() {
        runBlocking {
            val file = tempFile()
            val history = asyncHistory(file)
            repeat(50) { history.record(it, "com.example.app$it", PermissionAction.GRANTED) }
            // No waiting between the calls above and this read: it must still see all fifty.
            assertEquals((49 downTo 0).map { "com.example.app$it" }, history.read().map { it.packageName })
            file.delete()
        }
    }

    @Test
    fun `clear finishes before a later read and a record made after it survives`() {
        runBlocking {
            val file = tempFile()
            val history = asyncHistory(file)
            repeat(5) { history.record(it, "com.example.before", PermissionAction.REVOKED) }
            history.clear()
            assertEquals(emptyList<PermissionEvent>(), history.read())
            history.record(1, "com.example.after", PermissionAction.DENIED)
            assertEquals(listOf("com.example.after"), history.read().map { it.packageName })
            file.delete()
        }
    }

    @Test
    fun `a store that cannot be opened makes every call do nothing`() {
        runBlocking {
            val history = AsyncPermissionHistory(lazyOf(null), daemonDispatcher())
            history.record(1, "com.example.app", PermissionAction.GRANTED)
            history.clear()
            assertEquals(emptyList<PermissionEvent>(), history.read())
        }
    }
}
