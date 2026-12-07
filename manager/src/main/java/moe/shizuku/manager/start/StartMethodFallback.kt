package moe.shizuku.manager.start

import android.os.Build
import android.util.Log
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbRoot
import moe.shizuku.manager.utils.EnvironmentUtils

/**
 * Checks that the configured start method can actually run here.
 *
 * Root can be gone since the method was chosen: an OTA that relocks the bootloader, a ROM that
 * no longer grants it, root switched off in the manager while the stored setting stays as it was.
 * Shizuku would then try to escalate on every start (boot, the watchdog, the Start button), find
 * nothing to escalate with, and quietly do nothing: the app looks configured but never starts.
 * A debuggable build is the exception: its adbd can be rooted without a root manager, which is
 * what the Root start method falls back to.
 *
 * Wireless debugging is the other method that can be missing. It arrived with Android 11, and a
 * stored wireless choice on an older device has nothing to connect to. That start falls back to
 * USB, which is the method older devices can use.
 *
 * So a stored Root falls back to Wireless debugging, or to USB before Android 11, while the
 * device has neither a root manager nor a debuggable adbd. [droppedRoot] says so, so the settings
 * screen can explain the fallback. The setting itself is left alone: root can come back - root
 * switched back on, a reflash, an OTA reverted - and the next start after that has to use it again
 * without the user having to re-pick Root. A stored wireless method is migrated when it is read,
 * because Android never becomes older.
 *
 * The Root fallback is a choice now. With "Allow ADB fallback" off, a Root start is not replaced
 * by an ADB one: [resolve] keeps Root, and the start fails with a message instead of switching
 * wireless or USB debugging on. It is off by default, so choosing Root means root or a clear
 * failure unless the user asks for the fallback.
 */
object StartMethodGuard {

    /**
     * Whether the last resolution fell back from Root because the device has no root.
     * In memory only the point is to explain the fallback on the screen that shows it.
     */
    @Volatile
    var droppedRoot: Boolean = false
        private set

    /** Whether the user lets a Root start without root fall back to an ADB start. */
    fun allowsAdbFallback(): Boolean = ShizukuSettings.getAdbFallback()

    /** Wireless debugging exists from Android 11 onward. */
    fun supportsWirelessDebugging(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= Build.VERSION_CODES.R

    private fun isWireless(@ShizukuSettings.StartMethod method: Int): Boolean =
        method == ShizukuSettings.StartMethod.WIRELESS ||
            method == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK

    /**
     * The method to use: [configured] unless it cannot run here. Root falls back to Wireless
     * debugging, or to USB before Android 11, and a wireless method falls back to USB.
     * [configured] is kept as it is.
     *
     * Resolve Root off the main thread or pass the result of a background probe.
     * Checking for root access can spawn a shell.
     */
    @ShizukuSettings.StartMethod
    fun resolve(
        @ShizukuSettings.StartMethod configured: Int = ShizukuSettings.getStartMethod(),
        available: Boolean = isAvailable(configured)
    ): Int {
        if (available) {
            droppedRoot = false
            return configured
        }

        // Root without a fallback is not a method to replace: the start is the one the user
        // chose, and failing it with the reason is what they asked for. The stored choice stays
        // Root so root coming back needs no re-pick.
        if (configured == ShizukuSettings.StartMethod.ROOT && !allowsAdbFallback()) {
            droppedRoot = false
            Log.w(
                AppConstants.TAG,
                "Root is not available and the ADB fallback is off; the start will fail"
            )
            return configured
        }

        val fellBackFromRoot = configured == ShizukuSettings.StartMethod.ROOT
        droppedRoot = fellBackFromRoot
        val fallback =
            if (supportsWirelessDebugging() &&
                (fellBackFromRoot || configured == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK)
            ) {
                ShizukuSettings.StartMethod.WIRELESS
            } else {
                ShizukuSettings.StartMethod.USB
            }

        Log.w(
            AppConstants.TAG,
            when {
                fellBackFromRoot && supportsWirelessDebugging() ->
                    "Root is not available on this device; using Wireless debugging for this start"

                fellBackFromRoot ->
                    "Root is not available on this device; using USB for this start"

                isWireless(configured) ->
                    "Wireless debugging needs Android 11 or newer; using USB for this start"

                else -> "Start method $configured is not available on this device; using USB"
            }
        )
        return fallback
    }

    /**
     * True when this device can run [method]. Root needs root access, and the wireless methods
     * need Android 11. USB and system have no version or privilege requirement of their own.
     */
    fun isAvailable(@ShizukuSettings.StartMethod method: Int): Boolean = when (method) {
        ShizukuSettings.StartMethod.WIRELESS -> supportsWirelessDebugging()

        ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK -> supportsWirelessDebugging()

        // adbd root is an ADB start, so it counts as root only while that fallback is allowed:
        // otherwise picking Root on a debuggable build would still switch USB debugging on.
        ShizukuSettings.StartMethod.ROOT ->
            runCatching { EnvironmentUtils.isRooted() }.getOrDefault(false) ||
                (allowsAdbFallback() && AdbRoot.isSupported())

        else -> true
    }
}
