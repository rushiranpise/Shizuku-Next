package moe.shizuku.manager.start

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings

/** Developer options' own master switch. */
private const val DEVELOPMENT_SETTINGS_ENABLED = "development_settings_enabled"

/** Wireless debugging's toggle, which Developer options drags down with it. */
private const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

/**
 * Turns Developer options off and keeps the ADB toggle(s) needed by the configured start method.
 *
 * Apps that refuse to run on a device with Developer options on check that one flag (and often
 * [Settings.Global.ADB_ENABLED] too), so a Wireless start leaves USB debugging untouched rather
 * than forcing it on, and a USB start leaves wireless debugging untouched.
 *
 * A Root start needs neither toggle. Writing either one turns on debugging the user did not ask
 * for, and wireless debugging left on by that write is what makes Android ask to trust the
 * network again after every boot. Root therefore only turns off the Developer options flag and
 * leaves both ADB settings exactly as they were.
 *
 * Returns false when the writes were refused, which in practice means this app has no
 * WRITE_SECURE_SETTINGS yet (the permissions page says how to give it one).
 */
fun applyAdbWithoutDeveloperOptions(context: Context): Boolean =
    applyAdbWithoutDeveloperOptions(ShizukuSettings.getStartMethod()) { key, value ->
        context.writeGlobalSetting(key, value)
    }

/** The writes above, with the trigger pulled out so a unit test can see exactly what is written. */
internal fun applyAdbWithoutDeveloperOptions(
    @ShizukuSettings.StartMethod method: Int,
    write: (key: String, value: Int) -> Boolean
): Boolean {
    val root = method == ShizukuSettings.StartMethod.ROOT
    val keepUsb = !root && method != ShizukuSettings.StartMethod.WIRELESS
    val keepWireless = !root && method != ShizukuSettings.StartMethod.USB

    // The flag first: turning it off from here does not clear the ADB settings, but if some
    // system build does clear them, the writes below still land after it.
    val developerOptionsOff = write(DEVELOPMENT_SETTINGS_ENABLED, 0)
    val adb = !keepUsb || write(Settings.Global.ADB_ENABLED, 1)
    val wireless = !keepWireless || write(ADB_WIFI_ENABLED, 1)

    if (!developerOptionsOff || !adb || !wireless) {
        Log.w(
            AppConstants.TAG,
            "Could not keep ADB on with Developer options off " +
                "(developer options off: $developerOptionsOff, adb: $adb, wireless: $wireless)"
        )
        return false
    }
    return true
}

/**
 * Puts Developer options back the way it was before the setting was switched on.
 *
 * Returns false when the write was refused. The permission can be gone since the setting was
 * switched on - an install under a new signing key loses it - so the caller has to know
 * whether Developer options are really back rather than assume the write landed.
 */
fun restoreDeveloperOptions(context: Context): Boolean =
    context.writeGlobalSetting(DEVELOPMENT_SETTINGS_ENABLED, 1)

/**
 * Whether Developer options is currently available at all.
 *
 * The screens this app sends people to for ADB wireless debugging, its own pairing
 * tutorial live under Developer options, so while our setting hides it those actions
 * would open nothing.
 *
 * The only hiding this app knows the reason for is its own setting, so that is what is
 * asked first: with "ADB without Developer options" off, Developer options were not
 * turned off by us, and a 0 read from the setting is either the user's own choice or the
 * value Android 17 (SDK 37) redacts for third-party apps. Since Android 17 QPR1 redacts
 * `development_settings_enabled` the way it redacts `ADB_ENABLED`, believing it was what
 * made a start that failed for some other reason put "Developer options is off because ADB
 * without Developer options is enabled" on the home card and offer to turn off a setting
 * nobody had switched on.
 */
fun Context.isDeveloperOptionsEnabled(): Boolean =
    !ShizukuSettings.getAdbWithoutDeveloperOptions() &&
        (Settings.Global.getInt(contentResolver, DEVELOPMENT_SETTINGS_ENABLED, 1) != 0 ||
            Build.VERSION.SDK_INT >= 37)

/**
 * Re-applies the setting after a reboot, for the starts that need an ADB toggle kept on.
 * Called from the boot receiver.
 */
fun reapplyAdbWithoutDeveloperOptionsIfEnabled(context: Context) {
    if (!ShizukuSettings.getAdbWithoutDeveloperOptions()) return
    applyAdbWithoutDeveloperOptions(context)
}
