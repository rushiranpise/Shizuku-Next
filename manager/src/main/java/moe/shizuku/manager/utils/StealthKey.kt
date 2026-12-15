package moe.shizuku.manager.utils

import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.ApkUtils.ORIGINAL_PACKAGE_NAME

/**
 * Passes the key a hidden copy is signed with from the app that made the copy to the copy itself.
 *
 * The copy needs it: Android only installs an update signed the way the installed app is, and the
 * copy rebuilds its own updates. It used to travel inside the copy's APK, which any app on the phone
 * can read - and whoever holds that key can make an update of the hidden app, with everything the
 * hidden app is allowed to do. The two cannot hand it over in person either, because they declare
 * the same permission and so are never installed at once.
 *
 * What both of them do have is the shell. The key waits in a file only the shell's uid can read,
 * written through the server that is running while the copy is made, and the copy takes it the first
 * time it has a server of its own. Nothing is left behind after that.
 */
object StealthKey {

    private const val TAG = "StealthKey"
    private const val DIRECTORY = "/data/local/tmp/.shizuku-next-key"

    /** A keystore with one key in it is under three kilobytes. */
    private const val MAX_BYTES = 64 * 1024

    /** Set while a key that was taken may still be where it was left. */
    private const val PREF_LEFT_BEHIND = "stealth_key_left_behind"

    private val PACKAGE = Regex("[A-Za-z0-9_.]+")

    /** Where the key for [packageName] waits: each copy has its own, so none takes another's. */
    private fun fileFor(packageName: String): String? =
        packageName.takeIf(PACKAGE::matches)?.let { "$DIRECTORY/$it.key" }

    /** Leaves the signing key for the copy called [packageName], answering whether it is there. */
    fun handOver(packageName: String): Boolean {
        val file = fileFor(packageName) ?: return false
        val key = runCatching { ApkSigner.copyKeystoreFile.readBytes() }.getOrNull() ?: return false
        // Given to the shell when the server runs as root, since the next server may be only that.
        val process = newShellProcess(
            "umask 077; mkdir -p $DIRECTORY && cat > $file && " +
                "{ [ \"$(id -u)\" != 0 ] || chown -R 2000:2000 $DIRECTORY; } && " +
                "[ \"$(wc -c < $file)\" -eq ${key.size} ] && echo saved"
        ) ?: return false
        return try {
            process.outputStream.use { it.write(key) }
            process.inputStream.bufferedReader().use { it.readText() }.trim() == "saved"
        } catch (e: Throwable) {
            Diag.warn(TAG, "the signing key could not be left for the hidden copy", e)
            false
        } finally {
            runCatching { process.destroy() }
        }
    }

    /**
     * Takes the key that was left for this copy, answering whether the copy now has its own.
     *
     * Only a key this app is itself signed with is taken, and only then is the file removed. The
     * server can go away in between, so the removal is its own step and is tried again.
     */
    @Synchronized
    fun claim(): Boolean {
        if (ShizukuApplication.application.packageName == ORIGINAL_PACKAGE_NAME) return false
        val file = fileFor(ShizukuApplication.application.packageName) ?: return ApkSigner.hasOwnKey()
        if (ApkSigner.hasOwnKey()) {
            if (ShizukuSettings.getPreferences().getBoolean(PREF_LEFT_BEHIND, false)) remove(file)
            return true
        }

        val process = newShellProcess("cat $file 2>/dev/null") ?: return false
        val bytes = try {
            process.outputStream.close()
            process.inputStream.use { it.readAtMost(MAX_BYTES) }
        } catch (e: Throwable) {
            Diag.warn(TAG, "the signing key could not be read", e)
            return false
        } finally {
            runCatching { process.destroy() }
        }
        if (bytes.isEmpty()) return false
        ShizukuSettings.getPreferences().edit().putBoolean(PREF_LEFT_BEHIND, true).commit()
        if (!ApkSigner.importOwnKey(bytes)) return false

        Diag.info(TAG, "this copy has its signing key")
        remove(file)
        return true
    }

    /** Removes [file], and the directory once nothing else waits in it. */
    private fun remove(file: String) {
        val answer = runShellCommand(
            "rm -f $file; rmdir $DIRECTORY 2>/dev/null; [ ! -e $file ] && echo removed"
        )
        if (answer?.endsWith("removed") == true) {
            ShizukuSettings.getPreferences().edit().remove(PREF_LEFT_BEHIND).apply()
        }
    }
}
