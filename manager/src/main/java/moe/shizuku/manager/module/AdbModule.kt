package moe.shizuku.manager.module

import java.io.File

/**
 * A module as it sits on disk: what it says about itself, where it lives, and what it turned out to
 * contain.
 *
 * Nothing here is persisted: a module is its directory, and the manager reads it back rather than
 * keeping a copy that can drift from what is actually there. The same goes for whether it is
 * enabled - that is one marker file, so a module disabled by hand in the app's own data is disabled.
 */
data class AdbModule(
    val prop: ModuleProp,
    val directory: File,
) {
    val id: String get() = prop.id
    val name: String get() = prop.name

    /** Magisk's convention, which the ADB module format inherits: a `disable` file means off. */
    val enabled: Boolean get() = !File(directory, DISABLE_MARKER).exists()

    val logsDir: File get() = File(directory, LOGS_DIR)

    val lastActionLog: File get() = File(logsDir, ACTION_LOG)
    val lastServiceLog: File get() = File(logsDir, SERVICE_LOG)

    /** The banner to show, or null when the module has none under any of the usual names. */
    val banner: File?
        get() = prop.banner?.let { named(it) } ?: ModuleProp.BANNER_NAMES.firstNotNullOfOrNull { named(it) }

    /** The WebUI directory, or null when the module has none under any of the usual names. */
    val webRoot: File?
        get() = prop.webUi?.let { named(it) } ?: ModuleProp.WEB_UI_NAMES.firstNotNullOfOrNull { named(it) }

    val hasWebUi: Boolean
        get() = webRoot?.resolve(ModuleProp.WEB_UI_ENTRY)?.isFile == true

    /** The script an action runs, when the module shipped one. */
    val actionScript: File?
        get() = named(prop.action)?.takeIf { it.isFile }

    val hasAction: Boolean get() = actionScript != null

    val serviceScript: File?
        get() = named(ModuleProp.SERVICE_SCRIPT)?.takeIf { it.isFile }

    val hasService: Boolean get() = serviceScript != null

    /** How much space the module takes, counted from what is on disk. */
    val sizeBytes: Long
        get() = directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /**
     * A file the module named, or null when the name is not one a module may name.
     *
     * The names come out of `module.prop`, so they get the same treatment the zip's entries got: a
     * name that climbs out of the module directory is not a file in it. The path is resolved as
     * well as read, because a link inside the directory climbs out without saying so in its name.
     *
     * Nor is anything under [LOGS_DIR]: what is written there is output, which the integrity check
     * that stands behind a trusted module cannot hold to a digest, so nothing there may be run or
     * served. The comparison ignores case because shared storage does.
     */
    private fun named(name: String): File? {
        if (!ModulePackage.isSafeEntry(name)) return null

        val file = File(directory, name)
        if (!file.exists()) return null

        return runCatching {
            val root = directory.canonicalFile
            val resolved = file.canonicalFile
            val inside = resolved.startsWith(root) && resolved != root
            val inLogs = inside && resolved.relativeTo(root).invariantSeparatorsPath
                .substringBefore('/')
                .equals(LOGS_DIR, ignoreCase = true)
            file.takeIf { inside && !inLogs }
        }.getOrNull()
    }

    companion object {
        const val DISABLE_MARKER = "disable"
        const val LOGS_DIR = "logs"
        const val ACTION_LOG = "action-last.log"
        const val SERVICE_LOG = "service-last.log"

        /**
         * The files this app itself writes into a module's directory, by their path inside it.
         *
         * These change without the module having changed, so they are the only ones its integrity
         * digest leaves out. Everything else counts, including whatever else turns up in the logs
         * directory: a script can read any file beside it, whatever the directory is called.
         */
        val OWN_FILES = setOf(
            DISABLE_MARKER,
            "$LOGS_DIR/$ACTION_LOG",
            "$LOGS_DIR/$SERVICE_LOG",
        )
    }
}

/**
 * What running a module's script produced.
 *
 * Both streams are kept, and the exit code with them: the output is what the user is shown and what
 * is written to the module's log, and a module that failed and said nothing is still a module that
 * failed. "No output" is written out rather than left empty so that an empty log is a fact about the
 * script rather than a log that was never written.
 */
data class ModuleActionResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
) {
    val combinedOutput: String
        get() = buildString {
            if (stdout.isNotBlank()) append(stdout.trim())
            if (stderr.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(stderr.trim())
            }
            if (isBlank()) append("No output.")
        }
}

/**
 * Every module installed under [root], in name order.
 *
 * A directory without a readable `module.prop` is not a module and is skipped: that is what the
 * staging directory of an install in progress looks like, and what is left of a module whose zip
 * was refused.
 */
fun installedModules(root: File): List<AdbModule> =
    root.listFiles()
        ?.filter { it.isDirectory }
        ?.mapNotNull { directory ->
            val propFile = File(directory, ModuleProp.FILE_NAME)
            if (!propFile.isFile) return@mapNotNull null

            runCatching { ModuleProp.parse(propFile.readText()) }
                .getOrNull()
                ?.let { prop -> AdbModule(prop, directory) }
        }
        ?.sortedBy { it.name.lowercase() }
        ?: emptyList()
