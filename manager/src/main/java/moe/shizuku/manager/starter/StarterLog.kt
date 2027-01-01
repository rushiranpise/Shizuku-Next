package moe.shizuku.manager.starter

import java.io.File

internal object StarterLog {
    private const val DIVIDER = "---- start ----"
    private val attempt = Regex("""^\[(\d+)-\d+\] """)

    private class Log(val file: File, val text: String) {
        val modified = file.lastModified()
        // A superseded parent can report its child's exit after the next divider, and an
        // older parent can flush its deferred divider after a newer attempt started. The
        // newest attempt is the highest attempt tag on any line, not the last line.
        val tag = text.lineSequence()
            .mapNotNull { attempt.find(it) }
            .maxByOrNull { it.groupValues[1].toLongOrNull() ?: 0L }
        val started = tag?.groupValues?.get(1)?.toLongOrNull() ?: modified
    }

    private fun read(file: File) = runCatching {
        if (file.isFile) file.readText().trimEnd('\r', '\n').takeIf { it.isNotBlank() } else null
    }.getOrNull()

    fun latest(files: List<File>): Pair<File, String>? {
        // An older parent can also finish last in the other directory.
        // Legacy logs have only their modification time to go by.
        val logs = files.mapNotNull { file -> read(file)?.let { Log(file, it) } }
            .sortedWith(compareBy(Log::started, Log::modified))
        val latest = logs.lastOrNull() ?: return null
        val prefix = latest.tag?.value
            ?: return latest.file to latest.text.substringAfterLast(DIVIDER).trim().ifEmpty { latest.text }

        // ADB defers the divider until after fork. Include matching early lines
        // even if the starter rotated the file or storage access changed meanwhile.
        val transcript = logs.asSequence()
            .flatMap { log ->
                val rotated = File(log.file.parentFile, log.file.name + ".1")
                sequenceOf(read(rotated), log.text)
            }
            .filterNotNull()
            .flatMap { it.lineSequence() }
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix) }
            .filterNot { it == "info: $DIVIDER" }
            .joinToString("\n").trim()
        return latest.file to transcript.ifEmpty { "info: $DIVIDER" }
    }
}
