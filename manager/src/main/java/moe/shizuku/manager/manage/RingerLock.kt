package moe.shizuku.manager.manage

import android.app.KeyguardManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.service.RingerLockService
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.newShellProcess
import rikka.shizuku.Shizuku

/**
 * Keeps the ringer mode at the value it had before the device locked.
 *
 * The mode is changed through the shell, not by this app. `cmd audio set-ringer-mode` is the audio
 * service's own command, so it works where a background app cannot change the ringer on Android
 * 17, and the shell holds the `MANAGE_AUDIO_POLICY` permission the command asks for. The command
 * arrived with Android 15, which is why the feature is offered only from there.
 *
 * Nothing here can stop the first change: the platform gives an app no way to intercept a quick
 * settings tile or a volume key. The watch puts the mode back as soon as it sees a different one,
 * which is the "block or immediately revert" the feature request asks for.
 */
object RingerLock {

    /** No mode is being held, and the current one is the user's to change. */
    const val NO_MODE = -1

    /** `cmd audio set-ringer-mode` exists from Android 15. */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    fun isEnabled(): Boolean = ShizukuSettings.getRingerLock()

    fun hasWorkToDo(): Boolean = isSupported() && isEnabled()

    fun setEnabled(context: Context, enabled: Boolean) {
        ShizukuSettings.setRingerLock(enabled)
        if (!enabled) ShizukuSettings.setRingerLockMode(NO_MODE)
        RingerLockService.refresh(context)
    }

    fun currentMode(context: Context): Int =
        context.getSystemService(AudioManager::class.java)?.ringerMode ?: NO_MODE

    /** Whether the keyguard is up, which is when the mode is held. */
    fun locked(context: Context): Boolean =
        (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)
            ?.isKeyguardLocked == true

    fun modeName(mode: Int): String? = when (mode) {
        AudioManager.RINGER_MODE_NORMAL -> "NORMAL"
        AudioManager.RINGER_MODE_VIBRATE -> "VIBRATE"
        AudioManager.RINGER_MODE_SILENT -> "SILENT"
        else -> null
    }

    /**
     * Puts the ringer back in [mode] through the shell, answering whether the command exited 0.
     *
     * Called off the main thread: the shell call blocks until the command is done.
     */
    fun setMode(mode: Int): Boolean {
        val name = modeName(mode) ?: return false
        if (!Shizuku.pingBinder()) return false

        val process = newShellProcess("cmd audio set-ringer-mode $name") ?: return false
        return try {
            process.waitFor() == 0
        } catch (e: Throwable) {
            Diag.warn(AppConstants.TAG, "Could not set the ringer mode", e)
            false
        } finally {
            runCatching { process.destroy() }
        }
    }
}
