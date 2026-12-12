package moe.shizuku.manager.utils

import moe.shizuku.manager.ShizukuApplication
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

    /** Leaves the signing key for the copy to find, answering whether it is there. */
    fun handOver(): Boolean {
        val key = runCatching { ApkSigner.keystoreFile.readBytes() }.getOrNull() ?: return false
        // The directory is made from nothing each time, by whoever the server runs as: for one
        // running as root the file is given to the shell, since the next server may be only that.
        val process = newShellProcess(
            "umask 077; rm -rf $DIRECTORY; mkdir $DIRECTORY && cat > $DIRECTORY/key && " +
                "{ [ \"$(id -u)\" != 0 ] || chown -R 2000:2000 $DIRECTORY; } && " +
                "[ \"$(wc -c < $DIRECTORY/key)\" -eq ${key.size} ] && echo saved"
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
     * Only a key this app is itself signed with is taken, and only then is the file removed: one
     * that is not ours was left for a copy that has not been opened yet.
     */
    @Synchronized
    fun claim(): Boolean {
        if (ShizukuApplication.application.packageName == ORIGINAL_PACKAGE_NAME) return false
        if (ApkSigner.hasOwnKey()) return true

        val process = newShellProcess("cat $DIRECTORY/key 2>/dev/null") ?: return false
        val bytes = try {
            process.outputStream.close()
            process.inputStream.use { it.readAtMost(MAX_BYTES) }
        } catch (e: Throwable) {
            Diag.warn(TAG, "the signing key could not be read", e)
            return false
        } finally {
            runCatching { process.destroy() }
        }
        if (bytes.isEmpty() || !ApkSigner.importOwnKey(bytes)) return false

        runShellCommand("rm -rf $DIRECTORY")
        Diag.info(TAG, "this copy has its signing key")
        return true
    }
}
