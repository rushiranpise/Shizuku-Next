package moe.shizuku.manager.starter

import java.io.File

internal object StarterLog {
    private const val DIVIDER = "---- start ----"
    private val attempt = Regex("""^\[(\d+)-\d+\] """)

    private class Log(val file: File, val text: String) {
        val modified = file.lastModified()
        val lastLine = text.substringAfterLast('\n')
        val tag = attempt.find(lastLine)
        val started = tag?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    }

    private fun read(file: File) = runCatching {
        if (file.isFile) file.readText().trimEnd('\r', '\n').takeIf { it.isNotBlank() } else null
    }.getOrNull()

    fun latest(files: List<File>): Pair<File, String>? {
        // A previous start may have used the other directory. Prefer the last
        // write, breaking coarse filesystem timestamp ties with the start time.
        val logs = files.mapNotNull { file -> read(file)?.let { Log(file, it) } }
            .sortedWith(compareBy(Log::modified, Log::started))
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
        return latest.file to transcript.ifEmpty { latest.lastLine.removePrefix(prefix) }
    }
}
