package moe.shizuku.manager.files

import android.content.Context
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.Keep
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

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
class PrivilegedFilesService(context: Context) : IPrivilegedFiles.Stub() {

    /**
     * The app this was started for. With no context to say which that is, there is nobody to answer:
     * this is a shell for whoever holds the binder.
     */
    private val expectedCallerUid: Int? = context.applicationInfo?.uid

    private fun enforceCaller() {
        if (Binder.getCallingUid() != expectedCallerUid) {
            throw SecurityException("Caller UID ${Binder.getCallingUid()} is not authorized")
        }
    }

    private fun isSymlink(path: String): Boolean =
        runCatching { OsConstants.S_ISLNK(Os.lstat(path).st_mode) }.getOrDefault(false)

    override fun open(path: String, mode: Int): ParcelFileDescriptor {
        enforceCaller()
        return answering { ParcelFileDescriptor.open(File(path), mode) }
    }

    /**
     * Runs [block], saying why it failed in a way the caller can be told.
     *
     * A binder carries a few kinds of exception and drops the rest, so a refusal from the platform
     * would arrive at the app as a service that had stopped answering.
     */
    private fun <T> answering(block: () -> T): T = try {
        block()
    } catch (e: ErrnoException) {
        throw IllegalStateException(e.message, e)
    } catch (e: IOException) {
        throw IllegalStateException(e.message, e)
    }

    override fun openInside(parent: String, path: String): ParcelFileDescriptor {
        enforceCaller()
        return answering { createInside(parent, path) }
    }

    private fun createInside(parent: String, path: String): ParcelFileDescriptor {
        if (!inside(parent, path, allowEqual = false)) {
            throw IllegalStateException("$path is not inside $parent")
        }

        // The last name is not followed if it is a link, and the file is not emptied until what was
        // opened is known to be where it should be: a directory above it can still have been
        // swapped for a link since the check, and the descriptor is what says where that led.
        val fd = Os.open(
            path,
            OsConstants.O_WRONLY or OsConstants.O_CREAT or OsConstants.O_NOFOLLOW,
            OsConstants.S_IRWXU or OsConstants.S_IRWXG
        )
        return try {
            ParcelFileDescriptor.dup(fd).also { opened ->
                try {
                    val actual = Os.readlink("/proc/self/fd/${opened.fd}")
                    if (!contains(File(parent).canonicalPath, actual)) {
                        throw IllegalStateException("$path led outside $parent")
                    }
                    Os.ftruncate(fd, 0)
                } catch (e: Throwable) {
                    opened.close()
                    throw e
                }
            }
        } finally {
            runCatching { Os.close(fd) }
        }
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
        var failure: Throwable? = null
        // Read on a thread of its own, so that the limit covers the reading too: a command that
        // stalls keeps its output open, and the read of it would otherwise never come back.
        val reader = thread(name = "shizuku-exec", isDaemon = true) {
            try {
                process.inputStream.use { stream ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        val kept = minOf(read, MAX_EXEC_OUTPUT - outputBuffer.size())
                        outputBuffer.write(buf, 0, kept)
                        if (kept < read) truncated = true
                    }
                }
                process.waitFor()
            } catch (e: Throwable) {
                failure = e
            }
        }
        reader.join(TimeUnit.MINUTES.toMillis(EXEC_TIMEOUT_MINUTES))
        if (reader.isAlive) {
            process.destroy()
            // Something the command started can hold the output open after it, which closing ends.
            runCatching { process.inputStream.close() }
            throw IllegalStateException("the command timed out after $EXEC_TIMEOUT_MINUTES minutes")
        }
        failure?.let {
            process.destroy()
            throw IllegalStateException(it.message ?: "the command could not be read", it)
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
        return inside(parent, child, allowEqual)
    }

    private fun inside(parent: String, child: String, allowEqual: Boolean): Boolean {
        val parentPath = runCatching { File(parent).canonicalPath }.getOrNull() ?: return false
        val childPath = runCatching { File(child).canonicalPath }.getOrNull() ?: return false
        if (!contains(parentPath, childPath) && !(allowEqual && childPath == parentPath)) return false

        // Where it leads is settled above; this is about how. Every name between the two is looked
        // at as it was given, because in the resolved path the links are already gone.
        val names = linkedNames(parent, child) ?: return false
        var cursor = File(parent)
        for (name in names) {
            cursor = File(cursor, name)
            if (isSymlink(cursor.path)) return false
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
        // The server asks for this too, when the app it was started for has gone, and the server
        // runs as the same user this does. Refusing it would leave the process behind for good.
        if (Binder.getCallingUid() != Process.myUid()) enforceCaller()
        System.exit(0)
    }

    internal companion object {
        /** Whether [path] is under [parent], both of them resolved already. */
        fun contains(parent: String, path: String): Boolean =
            path != parent && path.startsWith(if (parent == "/") "/" else "$parent/")

        /**
         * The names that lead from [parent] down to [child] as they are written, or null when
         * [child] is not written as a path under it or steps back up on the way.
         */
        fun linkedNames(parent: String, child: String): List<String>? {
            fun names(path: String) = path.split('/').filter { it.isNotEmpty() && it != "." }
            val from = names(parent)
            val to = names(child)
            if (to.size < from.size || to.subList(0, from.size) != from) return null
            return to.drop(from.size).takeIf { ".." !in it }
        }

        /** Well under the binder's reply limit, so a long error cannot fail the call itself. */
        const val MAX_MESSAGE = 16 * 1024
        const val MAX_EXEC_OUTPUT = 512 * 1024

        /** Long, because installing a package of a few gigabytes is one of these commands. */
        const val EXEC_TIMEOUT_MINUTES = 15L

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
