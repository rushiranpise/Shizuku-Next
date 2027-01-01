package moe.shizuku.manager.start

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.service.WatchdogGuard
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.runShellCommand
import rikka.shizuku.Shizuku

/**
 * Developer options > Default USB configuration, and the data modes that make some phones
 * restart adbd at every screen lock and unlock.
 *
 * On One UI and some other builds, locking switches USB back to charging and unlocking switches
 * the screen-unlocked mode on again even with no cable attached. Each switch restarts adbd, and
 * a server started over ADB lives in adbd's cgroup, so it dies with it. Clearing the default USB
 * function with `svc usb setScreenUnlockedFunctions` stops those switches. File transfer stays
 * available by hand from the USB notification.
 *
 * Deliberately not changed by the start path. It is a global setting, and the permissions page is
 * where the person says yes and can put the old mode back. Changing it is itself a USB switch, so
 * the helper waits for the server to return and starts it again when the watchdog did not see the
 * death or is off. The app process is outside adbd's cgroup and stays alive.
 */
object UsbDefaultMode {

    private const val TAG = "UsbDefaultMode"

    /** No default data function: unlocking does not switch USB or restart adbd. */
    internal const val NONE = "NONE"

    private const val READ = "dumpsys usb"
    private const val SET = "svc usb setScreenUnlockedFunctions"
    private const val DUMP_MARKER = "device_manager="
    private const val NCM_BIT = "0X400"

    /** Last value read, so the permissions row and diagnostics still know it with no server. */
    private const val KEY_MODE = "usb_default_mode"

    /** The mode that was there before this app cleared it, for the way back. */
    private const val KEY_PREVIOUS = "usb_default_mode_previous"

    private const val SETTLE_MS = 1_500L
    private const val RETURN_MS = 60_000L

    // The dump lists the functions only when there are any, as KEY=MIDI or, for several,
    // KEY=[ MTP ... . One it has no name for is a number: One UI 9 prints NCM as 0x400.
    private val FUNCTIONS = Regex("""screen_unlocked_functions=\s*(?:\[\s*)?([A-Za-z0-9_]+)""")

    // The switch and the restart belong to the app, not to a screen. A screen that goes away
    // mid-switch must not cancel the restart after the death was marked expected, and two taps
    // must not race two starts. The lock also makes a second tap wait for the first to finish.
    private val operationScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
    private val operationLock = Mutex()

    /**
     * The default USB function in a `dumpsys usb` report, [NONE] when unset, null when the text is
     * not such a report.
     */
    internal fun parseMode(dump: String?): String? {
        if (dump == null || DUMP_MARKER !in dump) return null
        return FUNCTIONS
            .find(dump)
            ?.groupValues
            ?.get(1)
            ?.uppercase()
            ?.let { value ->
                when (value) {
                    NCM_BIT -> "NCM"
                    "0", "0X0" -> NONE
                    else -> value
                }
            } ?: NONE
    }

    /** The lowercase function name `svc usb` takes for a stored mode, or null when it takes none. */
    internal fun functionName(mode: String?): String? = when (mode?.uppercase()) {
        "MTP" -> "mtp"
        "PTP" -> "ptp"
        "RNDIS" -> "rndis"
        "MIDI" -> "midi"
        "NCM" -> "ncm"
        else -> null
    }

    /** The mode as Android's own settings name it. */
    fun label(context: Context, mode: String): String = when (mode.uppercase()) {
        NONE -> context.getString(R.string.usb_mode_none)
        "MTP" -> context.getString(R.string.usb_mode_mtp)
        "PTP" -> context.getString(R.string.usb_mode_ptp)
        "RNDIS", "NCM" -> context.getString(R.string.usb_mode_tethering)
        "MIDI" -> context.getString(R.string.usb_mode_midi)
        else -> mode
    }

    /** The mode last read from the device, or null before it has been read once. */
    fun cachedMode(context: Context): String? =
        ShizukuSettings.getPreferences()?.getString(KEY_MODE, null)

    /** The mode the device had before the fix, or null when there is nothing to put back. */
    fun previousMode(context: Context): String? =
        ShizukuSettings.getPreferences()?.getString(KEY_PREVIOUS, null)

    /**
     * Reads the default USB function and remembers it. Falls back to the stored value when the
     * server is down. Call off the main thread when the server may be running.
     */
    fun readMode(context: Context): String? {
        if (!binderAlive()) return cachedMode(context)
        val mode = parseMode(runShellCommand(READ)) ?: return cachedMode(context)
        ShizukuSettings.getPreferences()?.edit()?.putString(KEY_MODE, mode)?.apply()
        return mode
    }

    /**
     * Sets the default USB mode to No data transfer, which stops the lock and unlock USB switches
     * from restarting adbd. Remembers the old mode for [restore].
     *
     * Runs in the app's own scope, so leaving the screen does not cancel the restart.
     */
    suspend fun disable(context: Context): Boolean = runOperation {
        if (!binderAlive()) return@runOperation false
        val current = withContext(Dispatchers.IO) { readMode(context) } ?: return@runOperation false
        if (current == NONE) return@runOperation true
        if (functionName(current) != null) {
            ShizukuSettings.getPreferences()
                ?.edit()
                ?.putString(KEY_PREVIOUS, current)
                ?.apply()
        }
        switch(context, SET, NONE)
    }

    /** Puts the default USB mode back the way it was found. */
    suspend fun restore(context: Context): Boolean = runOperation {
        if (!binderAlive()) return@runOperation false
        val previous = previousMode(context) ?: return@runOperation false
        val function = functionName(previous) ?: return@runOperation false
        val changed = switch(context, "$SET $function", previous.uppercase())
        if (changed) {
            ShizukuSettings.getPreferences()?.edit()?.remove(KEY_PREVIOUS)?.apply()
        }
        changed
    }

    private suspend fun runOperation(block: suspend () -> Boolean): Boolean =
        operationScope.async {
            operationLock.withLock { block() }
        }.await()

    private suspend fun switch(context: Context, command: String, wanted: String): Boolean {
        // The command kills the shell that runs it when the platform switches USB and restarts
        // adbd. Mark the death so the watchdog shows no crash notice, wait for the switch to
        // settle, and start the server again here if it did not survive.
        WatchdogGuard.expectDeath()
        withContext(Dispatchers.IO) {
            runShellCommand(command)
        }
        delay(SETTLE_MS)
        if (binderAlive()) {
            WatchdogGuard.clear()
        } else {
            Diag.info(TAG, "The USB mode switch stopped the server; starting it again")
            ShizukuReceiverStarter.start(
                context.applicationContext,
                forceStart = true,
                reason = "usb-mode-fix"
            )
            val back = awaitBinder()
            WatchdogGuard.clear()
            if (!back) {
                Diag.warn(TAG, "The server did not come back after changing the USB mode")
                return false
            }
        }
        val mode = withContext(Dispatchers.IO) { readMode(context) }
        return mode == wanted
    }

    private suspend fun awaitBinder(): Boolean {
        val end = System.currentTimeMillis() + RETURN_MS
        while (System.currentTimeMillis() < end) {
            if (binderAlive()) return true
            delay(500)
        }
        return false
    }

    private fun binderAlive(): Boolean =
        runCatching { Shizuku.pingBinder() }.getOrDefault(false)
}
