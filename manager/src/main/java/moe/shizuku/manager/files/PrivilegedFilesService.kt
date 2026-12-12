package moe.shizuku.manager.files

import android.content.Context
import android.os.Binder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.annotation.Keep
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The other side of [IPrivilegedFiles], running in a process Shizuku started for this app.
 *
 * Nothing here is an Android component: Shizuku loads this class into an `app_process` of its own
 * and calls it by name, which is why it must stay public with a constructor it can find, and why
 * the supplied [Context] is not kept - it is a stub of one rather than a real application context,
 * and framework calls made through it do not behave.
 *
 * What the class is for is the uid it runs under. That process is the adb shell, so `File(path)`
 * here sees the directories the app cannot: `Android/data` and `Android/obb` (the shell has the
 * supplementary group they are opened to), `/system`, `/proc`, `/storage`. `/data/data` stays
 * closed even here - the shell's SELinux domain is denied on it - and nothing in this class
 * pretends otherwise; a refusal comes back as the platform's own exception.
 *
 * Read and write are both offered because an fd is an fd: the transport decides what may be
 * opened, and the screens that offer it decide what a person can reach. Milestone one only reads.
 */
@Keep
class PrivilegedFilesService() : IPrivilegedFiles.Stub() {

    private var expectedCallerUid: Int? = null

    /** Shizuku may construct a user service either way, so both are accepted. */
    constructor(context: Context) : this() {
        expectedCallerUid = context.applicationInfo?.uid
    }

    private fun enforceCaller() {
        val expected = expectedCallerUid ?: return
        if (Binder.getCallingUid() != expected) {
            throw SecurityException("Caller UID ${Binder.getCallingUid()} is not authorized")
        }
    }

    private fun isSymlink(path: String): Boolean =
        runCatching { OsConstants.S_ISLNK(Os.lstat(path).st_mode) }.getOrDefault(false)

    override fun open(path: String, mode: Int): ParcelFileDescriptor {
        enforceCaller()
        return ParcelFileDescriptor.open(File(path), mode)
    }

    /**
     * `sh -c`, with the two streams merged.
     *
     * Merged on purpose: the caller gets one string either way, and leaving stderr as a second
     * stream it never reads is how a command that writes more than a pipe's worth of errors
     * deadlocks the service it is running in. A command that fails says so by throwing, with its
     * own output as the message, so the app does not show a failure as an empty success.
     */
    override fun exec(command: String): String {
        enforceCaller()
        val process = ProcessBuilder("sh", "-c", command)
            .redirectErrorStream(true)
            .start()

        val outputBuffer = ByteArrayOutputStream()
        var truncated = false
        process.inputStream.use { stream ->
            val buf = ByteArray(8192)
            while (true) {
                val read = stream.read(buf)
                if (read <= 0) break
                val remaining = MAX_EXEC_OUTPUT - outputBuffer.size()
                if (remaining > 0) {
                    outputBuffer.write(buf, 0, minOf(read, remaining))
                } else {
                    truncated = true
                }
            }
        }
        val finished = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            process.waitFor(EXEC_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } else {
            process.waitFor()
            true
        }
        if (!finished) {
            process.destroy()
            throw IllegalStateException("the command timed out after ${EXEC_TIMEOUT_SECONDS}s")
        }
        val output = outputBuffer.toString(Charsets.UTF_8.name()) +
            if (truncated) "\n...[truncated]" else ""
        val code = process.exitValue()
        if (code != 0) {
            throw IllegalStateException(
                output.trim().ifEmpty { "the command exited with $code" }.take(MAX_MESSAGE)
            )
        }
        return output
    }

    /**
     * A directory, as records rather than as a shell listing.
     *
     * Parsing `ls` would be shorter and wrong: a name may contain anything including the spaces
     * and newlines the columns are separated by. Reading the directory in-process gives the names
     * the filesystem actually holds, and the escaping in [escape] keeps a name from forging a
     * record of its own.
     */
    override fun list(path: String): String {
        enforceCaller()
        val entries = File(path).listFiles() ?: return ""

        val classified = entries.map { entry ->
            val symlink = isSymlink(entry.path)
            val isDir = !symlink && entry.isDirectory
            Triple(entry, symlink, isDir)
        }

        // Directories first, then by name, so the screen and the service agree on the order and
        // the app is not sorting several hundred records it just paid a binder call for.
        val sorted = classified.sortedWith(
            compareByDescending<Triple<File, Boolean, Boolean>> { it.third }
                .thenBy { it.first.name.lowercase() }
        )

        return sorted.joinToString("\n") { (entry, symlink, isDir) ->
            val size = if (isDir || symlink) 0L else runCatching { entry.length() }.getOrDefault(0L)
            val kind = when {
                symlink -> 'l'
                isDir -> 'd'
                else -> 'f'
            }
            escape(entry.name) + '\t' +
                kind + '\t' +
                size + '\t' +
                entry.lastModified()
        }
    }

    override fun exists(path: String): Boolean {
        enforceCaller()
        return File(path).exists()
    }

    override fun mkdir(path: String): Boolean {
        enforceCaller()
        val file = File(path)
        return (!isSymlink(path) && file.isDirectory) || file.mkdirs()
    }

    override fun rename(from: String, to: String): Boolean {
        enforceCaller()
        return File(from).renameTo(File(to))
    }

    override fun isInside(parent: String, child: String, allowEqual: Boolean): Boolean {
        enforceCaller()
        val parentCanonical = runCatching { File(parent).canonicalFile }.getOrNull() ?: return false
        val childCanonical = runCatching { File(child).canonicalFile }.getOrNull() ?: return false

        val parentPath = parentCanonical.path
        val childPath = childCanonical.path
        val prefix = if (parentPath == "/") "/" else "$parentPath/"

        val contained = if (allowEqual) {
            childPath == parentPath || childPath.startsWith(prefix)
        } else {
            childPath.startsWith(prefix)
        }
        if (!contained) return false

        // Reject if any existing intermediate component between parent and child is a symlink.
        var cursor: File? = childCanonical
        while (cursor != null && cursor != parentCanonical) {
            if (isSymlink(cursor.path)) return false
            cursor = cursor.parentFile
        }
        return true
    }

    /**
     * Deletes, deepest first, without following symlinks.
     *
     * A directory only goes when it is empty, so the children have to be taken before it - and
     * each one's own answer matters, because a tree that could not be finished has to say so
     * rather than report success over the part that went.
     */
    override fun delete(path: String, recursive: Boolean): Boolean {
        enforceCaller()
        return deleteInternal(path, recursive)
    }

    private fun deleteInternal(path: String, recursive: Boolean): Boolean {
        val file = File(path)
        val stat = runCatching { Os.lstat(path) }.getOrNull()
        if (stat == null && !file.exists()) return false

        val isSymlink = stat != null && OsConstants.S_ISLNK(stat.st_mode)
        if (isSymlink) {
            return file.delete()
        }

        val isDir = if (stat != null) OsConstants.S_ISDIR(stat.st_mode) else file.isDirectory
        if (isDir) {
            if (!recursive) return file.delete()
            file.listFiles()?.forEach { child ->
                if (!deleteInternal(child.path, true)) return false
            }
        }
        return file.delete()
    }

    /**
     * Leaves the process.
     *
     * Unbinding the service only drops the connection to it; the process keeps running until it
     * is told to stop, which is what this is for.
     */
    override fun destroy() {
        enforceCaller()
        System.exit(0)
    }

    private companion object {
        /** Well under the binder's reply limit, so a long error cannot fail the call itself. */
        const val MAX_MESSAGE = 16 * 1024
        const val MAX_EXEC_OUTPUT = 512 * 1024
        const val EXEC_TIMEOUT_SECONDS = 60L

        /**
         * Backslash first, or the escapes added for tab and newline would be escaped again.
         */
        fun escape(name: String): String = name
            .replace("\\", "\\\\")
            .replace("\t", "\\t")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
    }
}
