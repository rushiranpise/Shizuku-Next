package moe.shizuku.manager.install

import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.files.FileOperations
import moe.shizuku.manager.files.PrivilegedFiles
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.newShellProcess

/**
 * Installing an app, as a command line.
 *
 * The whole feature is this: `pm` is already a program that installs packages, the shell is
 * already allowed to run it, and this app already has a shell. So nothing here is a package
 * installer - there is no session to babysit, no intent the system asks the user about, and no
 * claim to be the thing Android routes installs through. A screen collects the flags and a button
 * runs the command.
 *
 * What that buys is the part `pm` is ordinarily used for and a person on a phone cannot reach: the
 * flags. Replacing an older build, allowing a downgrade, granting every permission on the way in,
 * naming a different installer so an app believes it came from somewhere it did not, installing
 * for every user at once. Without the shell those are a cable and a terminal.
 *
 * Split packages are where the one command becomes several, and they are still shell commands:
 * `pm install-create`, one `install-write` per split, `install-commit`. The four are run as one
 * script so the session id never has to travel through this process.
 */
object AppInstall {

    private const val TAG = "AppInstall"

    /** Where the shell unpacks an APKS, and where a picked file is put for it to read. */
    private const val ShellWorkspace = "/data/local/tmp"

    /** The marker the archive probe answers with, so its exit code survives being printed. */
    private const val CODE = "code="

    /** How many zip entries are read before an unnamed file is treated as a plain apk. */
    internal const val MAX_PROBE_ENTRIES = 256

    /**
     * The flags `pm install` takes, as the screen's switches.
     *
     * The defaults are the ones a person wants every time: replacing what is there, because
     * updating an app is the ordinary case, and nothing else, because everything else is a
     * decision about a package somebody specifically means to make.
     */
    data class Options(
        val replace: Boolean = true,
        val downgrade: Boolean = false,
        val grantAll: Boolean = false,
        val allowTest: Boolean = false,
        val keepRunning: Boolean = false,
        val skipVerification: Boolean = false,
        val bypassLowTargetSdk: Boolean = false,
        /** `current`, `all`, or a user id. */
        val user: String = "current",
        /** 0 auto, 1 internal, 2 the shared storage. */
        val location: Int = 0,
        /** What the installed app is told installed it, or null for the truth. */
        val installerPackage: String? = null,
        /** An ephemeral install: no icon in the launcher, gone with the session. */
        val instant: Boolean = false,
        /** Keep the previous version rollable-back to. */
        val rollback: Boolean = false,
        /** Compile without the app's own dexopt profile, in- or out-of-band. */
        val ignoreDexoptProfile: Boolean = false,
        /** A compiler filter for the install's own dexopt, or null for the platform's choice. */
        val dexoptFilter: String? = null,
        /** The URI the app is told it was referred from, or null for nothing. */
        val referrer: String? = null
    )

    sealed interface Outcome {
        val output: String

        /**
         * The words of the install's own command line, and the flags it actually ran with.
         *
         * The flags rather than the options as they were ticked: a switch can be on and still
         * leave nothing behind - the target SDK bypass does not exist before Android 14, and a
         * switch that changes nothing is worth being told about rather than silently ignored.
         */
        val flags: List<String>

        data class Done(override val output: String, override val flags: List<String>) : Outcome

        data class Failed(
            val message: String,
            override val output: String = "",
            override val flags: List<String> = emptyList()
        ) : Outcome
    }

    /**
     * Installs [target], which is an apk, an apks/apkm/xapk holding one, or an apk already
     * unpacked next to them.
     *
     * Runs on IO: every line of this goes through a binder call to the shell, and a package is
     * tens of megabytes of it.
     */
    suspend fun install(
        target: String,
        options: Options,
        onOutput: (String) -> Unit = {},
        cached: File? = null
    ): Outcome = withContext(Dispatchers.IO) {
        // One working directory per install, under the shell's own, because the package has to
        // be installed from there and from nowhere else. See [single].
        val work = "$ShellWorkspace/install-${UUID.randomUUID()}"
        var unpacking = false
        try {
            val apks = if (isContainer(target)) {
                unpacking = true
                unpackInto(target, work, onOutput, cached)
            } else {
                listOf(target)
            }
            // A root manifest found during extraction also identifies a single APK.
            // The shell cannot read the manager's private cache, so send its bytes over stdin.
            if (cached != null && apks.singleOrNull() == target) {
                val args = flags(options)
                val command = "pm install ${args.joinToString(" ", transform = ::quoted)} -S ${cached.length()}"
                return@withContext installStream(cached, command, args).also { onOutput(it.output) }
            }
            if (apks.isEmpty()) return@withContext Outcome.Failed("no apk in ${name(target)}")

            // Before anything is handed to the installer: a package whose own archive cannot be
            // read is refused by the platform too, and the reason it gives - "failed to extract
            // native libraries" - describes the symptom rather than the cause. Saying which
            // belongs to this app, because it is the one holding the file.
            apks.forEach { apk ->
                damage(apk)?.let { reason ->
                    val message = "${name(apk)} cannot be read: $reason"
                    Diag.warn(TAG, message)
                    // Nothing was run, so there is nothing to add to the message: it is the whole
                    // of what happened, and it is shown once.
                    return@withContext Outcome.Failed(message)
                }
            }

            // Every install is written down, not only the ones that go wrong: a log that shows
            // failures and says nothing about the rest cannot answer "did that work", which is
            // the first thing anybody asks it. The flags are in here because they are the whole
            // reason this screen exists, and "which options were on" is the next question.
            Diag.info(TAG, "installing ${name(target)}: ${flags(options).joinToString(" ")}")

            val script = if (apks.size == 1) {
                single(apks.first(), options, work)
            } else {
                session(apks, options, work, onOutput)
            }

            currentCoroutineContext().ensureActive()
            val output = PrivilegedFiles.exec(script)
            unpacking = false
            onOutput(output)
            // `pm` answers a refused install with a line starting "Failure" and still exits zero in
            // some releases, so the output is read as well as the exit code.
            val refusal = output.lineSequence().firstOrNull { it.trimStart().startsWith("Failure") }
            if (refusal != null) {
                Diag.warn(TAG, "${name(target)} was refused: ${refusal.trim()}")
                Outcome.Failed(
                    refusal.trim().removePrefix("Failure").trim().trim('[', ']'),
                    output,
                    flags(options)
                )
            } else {
                Diag.info(TAG, "installed ${name(target)}: ${headline(output)}")
                Outcome.Done(output, flags(options))
            }
        } catch (t: Throwable) {
            currentCoroutineContext().ensureActive()
            Diag.warn(TAG, "installing ${name(target)} failed", t)
            Outcome.Failed(t.message ?: "the install failed")
        } finally {
            // The script removes its workspace, but cancellation or a damaged APK can stop us earlier.
            if (unpacking) runCatching { PrivilegedFiles.delete(work) }
        }
    }

    // A cached standalone APK can go straight to pm over stdin when the data volume
    // cannot hold a second copy. Use the same flags as a path-based install.
    internal suspend fun installStream(apk: File, command: String, args: List<String> = emptyList()): Outcome {
        val size = apk.length()
        val process = newShellProcess("$command 2>&1") ?: return Outcome.Failed("Shizuku is unavailable")
        try {
            process.outputStream.use { out ->
                apk.inputStream().use { input ->
                    copyPackage(input, size) { bytes, count -> out.write(bytes, 0, count) }
                }
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }
            return if (process.waitFor() == 0 && output.lineSequence().any { it.trimStart().startsWith("Success") }) {
                Outcome.Done(output, args)
            } else {
                Outcome.Failed(output.trim().ifEmpty { "Installation failed" }, output, args)
            }
        } finally {
            runCatching { process.destroy() }
        }
    }

    /** The one line worth logging out of `pm`'s answer, which can run to a stack trace. */
    private fun headline(output: String): String = output.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.contains("Success") || it.startsWith("Failure") || it.isNotEmpty() }
        ?.take(200)
        ?: "no output"

    /**
     * Why a package cannot be installed, when its own archive is the reason.
     *
     * Nothing more than a listing, which is what makes it affordable: `unzip -v` prints the central
     * directory and checks that each entry's header is where that directory says it is, without
     * decompressing anything, so it costs the same on a two hundred megabyte package as on a small
     * one - fifty milliseconds, measured. A file whose entry headers were written over - which is
     * what a broken repack or a damaged download looks like - fails that walk, and the failure is
     * the answer to why the install would not go.
     *
     * Null when the package looks readable, and also when there is no `unzip` to ask: a check that
     * cannot be made is not a reason to refuse.
     */
    private fun damage(path: String): String? {
        val probe = runCatching {
            PrivilegedFiles.exec(
                "if command -v unzip >/dev/null 2>&1; then " +
                    "unzip -v ${quoted(path)} >/dev/null 2>&1; echo code=\$?; else echo code=none; fi"
            )
        }.getOrNull()
            ?.lineSequence()
            ?.lastOrNull { it.startsWith(CODE) }
            ?.removePrefix(CODE)
            ?.trim()

        // Nothing asked, nothing found, or a clean listing.
        if (probe == null || probe == "none" || probe == "0") return null

        // The listing again, this time keeping the complaint: its own output goes to /dev/null, so
        // what comes back is the line unzip wrote to stderr.
        val detail = runCatching {
            PrivilegedFiles.exec("unzip -v ${quoted(path)} >/dev/null; exit 0")
        }.getOrNull()
            ?.lineSequence()
            ?.firstOrNull { it.startsWith("unzip:") || it.contains("Invalid", ignoreCase = true) }
            ?.trim()

        return detail ?: "the archive could not be read (unzip exited with $probe)"
    }

    /**
     * The command for a single apk, which is a copy and then the install.
     *
     * The copy is not tidiness, it is the whole thing working: an install whose source is on the
     * shared storage is refused on this platform, and when it is not refused outright the native
     * libraries fail to extract, which is the error this screen used to answer with. The shell's
     * own directory is the one the installer is written for - `pm` says so itself, in the error it
     * gives for the other one - and the copy is removed whatever the install does.
     *
     * `-S` is deliberately not passed: with a path, `pm` reads the file itself, and a size would
     * be a second thing to be wrong.
     */
    private fun single(apk: String, options: Options, work: String): String {
        // A package already in the shell's directory - an unpacked bundle, or a file the screen
        // staged - is not copied onto itself; its own caller is the one that removes it.
        val staged = apk.startsWith("$ShellWorkspace/")
        val source = if (staged) apk else "$work/${name(apk)}"

        return buildString {
            appendLine("W=${quoted(work)}")
            if (!staged) {
                // A bundle containing only base.apk already lives in W. Removing W here
                // would delete the only APK before pm can read it.
                appendLine("mkdir -p \"\$W\" || { echo 'Failure: no working directory under $ShellWorkspace'; exit 1; }")
                appendLine("cp ${quoted(apk)} \"\$W\"/ || { echo 'Failure: could not copy the package'; rm -rf \"\$W\"; exit 1; }")
            }
            appendLine("pm install ${flags(options).joinToString(" ", transform = ::quoted)} ${quoted(source)}")
            appendLine("rc=\$?")
            appendLine("rm -rf \"\$W\"")
            appendLine("exit \$rc")
        }
    }

    /**
     * The session, for a package that arrives as several apks.
     *
     * One script rather than three round trips, and `sed` rather than a parse here: the session id
     * exists only inside this command, so nothing has to be remembered between calls - and a
     * session that was created and never committed is a leak the platform cleans up on its own.
     */
    private fun session(
        apks: List<String>,
        options: Options,
        work: String,
        onOutput: (String) -> Unit
    ): String {
        val sizes = apks.map { it to sizeOf(it) }
        val total = sizes.sumOf { it.second }
        val flagLine = flags(options).joinToString(" ", transform = ::quoted)

        return buildString {
            appendLine("W=${quoted(work)}")
            appendLine("S=\$(pm install-create $flagLine -S $total | sed -n 's/.*\\[\\([0-9]*\\)\\].*/\\1/p')")
            appendLine("if [ -z \"\$S\" ]; then echo 'Failure: could not open an install session'; rm -rf \"\$W\"; exit 1; fi")
            sizes.forEach { (path, size) ->
                appendLine("pm install-write -S $size \$S ${quoted(name(path))} ${quoted(path)}")
            }
            appendLine("pm install-commit \$S")
            appendLine("rc=\$?")
            appendLine("rm -rf \"\$W\"")
            appendLine("exit \$rc")
        }.also { onOutput("installing ${apks.size} apks as one package\n") }
    }

    private fun flags(options: Options): List<String> = buildList {
        if (options.replace) add("-r")
        if (options.downgrade) add("-d")
        if (options.grantAll) add("-g")
        if (options.allowTest) add("-t")
        if (options.keepRunning) add("--dont-kill")
        if (options.skipVerification) add("--skip-verification")
        // Only where the platform has the switch; passing an unknown flag makes `pm` refuse the
        // whole install, which would be a worse outcome than not bypassing anything.
        if (options.bypassLowTargetSdk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            add("--bypass-low-target-sdk-block")
        }
        add("--user")
        add(options.user)
        if (options.location in 1..2) {
            add("--install-location")
            add(options.location.toString())
        }
        options.installerPackage?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add("-i")
            add(it)
        }
        // The rest of what this `pm` documents, in the order its own help lists them. Every one
        // of these is a thing a terminal could do and a phone could not, which is the whole
        // reason the screen exists.
        if (options.instant) add("--instant")
        if (options.rollback) add("--enable-rollback")
        if (options.ignoreDexoptProfile) add("--ignore-dexopt-profile")
        options.dexoptFilter?.takeIf { it.isNotBlank() }?.let {
            add("--dexopt-compiler-filter")
            add(it)
        }
        options.referrer?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add("--referrer")
            add(it)
        }
    }

    /**
     * Puts [source] where the shell can read it, and answers that path.
     *
     * A package this app holds - a download, or a file somebody picked - is in a directory the
     * shell cannot open, and `pm` is run by the shell: the package has to reach the one place both
     * of them can, which is the shell's own directory under [ShellWorkspace]. The write goes
     * through [PrivilegedFiles], so the file arrives with the shell's own permissions rather than
     * this app's, and it is the caller's to remove afterwards.
     */
    suspend fun stage(source: InputStream, name: String): String {
        // Only the suffix is useful to the archive probe. Provider display names may
        // contain paths, and two downloads with the same name must never share a file.
        val suffix = name.substringAfterLast('.', "").lowercase()
            .takeIf { it in setOf("apk", "apks", "apkm", "xapk") } ?: "bin"
        val target = "$ShellWorkspace/installer-${UUID.randomUUID()}.$suffix"
        val descriptor = PrivilegedFiles.openWrite(target)
        return try {
            ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { sink ->
                copyPackage(source) { bytes, count -> sink.write(bytes, 0, count) }
            }
            target
        } catch (e: Exception) {
            removeStaged(target)
            throw e
        }
    }

    internal suspend inline fun copyPackage(input: InputStream, size: Long? = null, write: (ByteArray, Int) -> Unit) {
        val job = currentCoroutineContext()
        val buffer = ByteArray(256 * 1024)
        var copied = 0L
        while (true) {
            job.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            copied += count
            if (size != null && copied > size) throw IOException("Package grew during copy")
            write(buffer, count)
        }
        if (copied == 0L || (size != null && copied != size)) throw IOException("Incomplete package")
    }

    // The screen's scope is cancelled on the way out, exactly when cleanup has to run.
    // Retry only the specific UUID we opened. Other apps share the shell workspace.
    private val cleanup = CoroutineScope(Dispatchers.IO)
    private val pendingRemovals = MutableStateFlow(emptySet<String>())

    internal fun removeStaged(path: String) {
        cleanup.launch {
            if (tryRemoveStaged(path)) return@launch
            // The first path starts one observer. Later arrivals wake it even if the
            // service stayed connected while the previous batch was being deleted.
            if (pendingRemovals.getAndUpdate { it + path }.isNotEmpty()) return@launch
            pendingRemovals.combine(ShizukuStateMachine.asFlow()) { paths, state ->
                if (state != ShizukuStateMachine.State.RUNNING) return@combine false
                val removed = paths.filter(::tryRemoveStaged)
                pendingRemovals.updateAndGet { it - removed }.isEmpty()
            }.first { it }
        }
    }

    private fun tryRemoveStaged(path: String) = runCatching {
        PrivilegedFiles.delete(path, recursive = false)
    }.onFailure { Diag.warn(TAG, "Could not remove $path", it) }.isSuccess

    /**
     * The apks inside a packaged bundle, unpacked where the shell can read them.
     *
     * An APKS, an APKM and an XAPK are all a zip of apks, and `pm` cannot be pointed at a zip. The
     * unpacking is this app's own, through the same descriptors everything else uses, and the
     * result is left in the one directory both this app and the shell can be sure of.
     */
    private suspend fun isContainer(target: String): Boolean {
        if (listOf(".apks", ".apkm", ".xapk").any { target.endsWith(it, ignoreCase = true) }) {
            return true
        }
        // A picked file gets the provider's display name, which is not always the extension the
        // file had. A plain apk is cheap to rule out; anything else is read far enough to see
        // whether it holds apks of its own.
        if (target.endsWith(".apk", ignoreCase = true)) return false

        return try {
            ParcelFileDescriptor.AutoCloseInputStream(PrivilegedFiles.openRead(target)).use { probeSplit(it) }
        } catch (_: IOException) {
            false
        }
    }

    // A missing central directory can still leave readable local entries. Keep this fallback
    // inside the built-in installer. It cannot establish a MIME type for a third-party handler.
    internal suspend fun probeSplit(input: InputStream): Boolean = ZipInputStream(input).use { zip ->
        val job = currentCoroutineContext()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        repeat(MAX_PROBE_ENTRIES) { index ->
            job.ensureActive()
            val entry = zip.nextEntry ?: return false
            if (entry.name == "AndroidManifest.xml") return false
            if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) return true
            if (index == MAX_PROBE_ENTRIES - 1) return false
            // nextEntry drains the entry without checking cancellation. Limit the number of
            // entries, since a large OBB before base.apk can take over 30s on slow storage.
            while (zip.read(buffer) >= 0) job.ensureActive()
        }
        false
    }

    private suspend fun unpackInto(
        target: String, into: String, onOutput: (String) -> Unit, cached: File?
    ): List<String> {
        onOutput("unpacking ${name(target)}...\n")
        val job = currentCoroutineContext()
        val unpacked = FileOperations.extract(target, into, {}, { !job.isActive }) {
            if (cached == null) PrivilegedFiles.openRead(it)
            else ParcelFileDescriptor.open(cached, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        job.ensureActive()
        if (unpacked is FileOperations.Outcome.Failed) {
            throw IllegalStateException(unpacked.message)
        }

        // A late outer manifest wins even when a streaming probe saw an APK asset first.
        if (PrivilegedFiles.list(into).any { !it.directory && it.name == "AndroidManifest.xml" }) {
            return listOf(target)
        }
        val found = ArrayList<String>()
        collectApks(into, found)
        onOutput("found ${found.size} apks\n")
        return found
    }

    /** Every apk under a path, however the bundle nested them. */
    private fun collectApks(path: String, into: MutableList<String>) {
        val entries = runCatching { PrivilegedFiles.list(path) }.getOrNull() ?: return
        for (entry in entries) {
            val child = "$path/${entry.name}"
            if (entry.directory) collectApks(child, into)
            else if (entry.name.endsWith(".apk", ignoreCase = true)) into.add(child)
        }
    }

    /** The size of a file, as its directory reports it. Zero when it cannot be looked at. */
    private fun sizeOf(path: String): Long {
        val parent = path.substringBeforeLast('/', "/")
        return runCatching {
            PrivilegedFiles.list(parent).firstOrNull { it.name == name(path) }?.size ?: 0L
        }.getOrDefault(0L)
    }

    /** Single-quoted, with a quote inside closed and reopened, which is what a shell needs. */
    private fun quoted(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun name(path: String): String = path.substringAfterLast('/')
}
