package moe.shizuku.manager.home

import android.Manifest.permission.WRITE_SECURE_SETTINGS
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.accessibility.canonicalAccessibilityId
import moe.shizuku.manager.adb.AdbPairingAccessibilityService
import moe.shizuku.manager.adb.AdbPairingTutorialActivity
import moe.shizuku.manager.start.isDeveloperOptionsEnabled
import moe.shizuku.manager.ui.component.DialogAction
import moe.shizuku.manager.ui.component.showComposeDialog
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.SettingsPage

/**
 * Starts the pairing flow. The ways want different things from the user: automated pairing
 * reads the code out of the system dialog and so needs the accessibility service running,
 * while manual pairing needs nothing but typing it. Switching the service on is the
 * automated branch's business, and it is only ever raised there: asking for it up front
 * demanded something of a user who may be about to choose the way that doesn't need it.
 *
 * With legacy pairing on, the choice has already been made, so asking again would only
 * stand between the user and the dialog they asked for.
 */
fun Context.showAccessibilityDialog() {
    if (ShizukuSettings.getLegacyPairing()) {
        startManualPairing()
        return
    }
    showNavigateDialog()
}

/**
 * Makes sure the accessibility service is on for automated pairing, and reports whether it
 * is. When it can't be switched on, the dialog that explains why is shown instead.
 *
 * Shizuku can normally do this by itself: writing the enabled-services setting only needs
 * WRITE_SECURE_SETTINGS, which is why the prompt never appeared on installs that had it. A
 * fresh install doesn't have it yet, so there the user is asked or told the one command
 * that would save them the asking.
 */
private fun Context.ensureAccessibilityService(): Boolean {
    if (isAccessibilityEnabled()) {
        refreshAccessibilityServiceIfNeeded()
        return true
    }

    if (checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED &&
        enableAccessibilityService()
    ) {
        ShizukuSettings.setAccessibilityConfigVersion(ACCESSIBILITY_CONFIG_VERSION)
        return true
    }

    showEnableDialog()
    return false
}

/**
 * Restarts an already enabled service when its declaration changed.
 *
 * The system keeps the declaration a service was bound with: a new APK that adds a capability,
 * or marks the service as an accessibility tool, is not seen until the service binds again, and
 * the flow keeps using the old, blind reader. Removing and re-adding the component gives that
 * bind. Phones only: on TV the rebind would bring the app over the screen it is about to use.
 */
private fun Context.refreshAccessibilityServiceIfNeeded() {
    if (EnvironmentUtils.isTelevision() || EnvironmentUtils.isWatch()) return
    if (ShizukuSettings.getAccessibilityConfigVersion() >= ACCESSIBILITY_CONFIG_VERSION) return
    // Without this permission the write throws. Skipping leaves the service with the
    // declaration it has, which is the state the flow ran in before this restart existed.
    if (checkSelfPermission(WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return

    val serviceName = canonicalAccessibilityId(
        "$packageName/${AdbPairingAccessibilityService::class.java.canonicalName}"
    )
    val enabled = getEnabledAccessibilityServices()?.filter { it.isNotBlank() } ?: return
    val without = enabled.filterNot { canonicalAccessibilityId(it) == serviceName }
    // The service was not in the list after all. Leave the setting alone.
    if (without.size == enabled.size) return

    val removed = runCatching {
        Settings.Secure.putString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            without.joinToString(":"),
        )
    }.onFailure { Diag.warn(TAG, "Could not restart the pairing service", it) }
    if (removed.isFailure) return

    Handler(Looper.getMainLooper()).postDelayed({
        restoreAccessibilityService(serviceName)
    }, 400)
}

/**
 * Puts the service back after the restart, and tries again if the first write failed: the
 * setting was just cleared, so leaving it that way would turn the reader off for good.
 */
private fun Context.restoreAccessibilityService(serviceName: String) {
    val restored = writeAccessibilityService(serviceName)
    if (restored.isSuccess) {
        ShizukuSettings.setAccessibilityConfigVersion(ACCESSIBILITY_CONFIG_VERSION)
        return
    }
    Diag.warn(TAG, "Could not turn the pairing service back on", restored.exceptionOrNull())

    Handler(Looper.getMainLooper()).postDelayed({
        val retried = writeAccessibilityService(serviceName)
        if (retried.isSuccess) {
            ShizukuSettings.setAccessibilityConfigVersion(ACCESSIBILITY_CONFIG_VERSION)
        } else {
            Diag.warn(TAG, "The pairing service is still off", retried.exceptionOrNull())
        }
    }, 1_000)
}

private fun Context.writeAccessibilityService(serviceName: String): Result<Unit> = runCatching {
    val current = getEnabledAccessibilityServices()?.filter { it.isNotBlank() }.orEmpty()
    Settings.Secure.putString(
        contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        (current + serviceName).distinct().joinToString(":"),
    )
}

/**
 * The one dialog between the automated way and nothing happening, and it names both reasons the
 * switch can refuse to move.
 *
 * A fresh install has no WRITE_SECURE_SETTINGS, so it cannot turn the service on by itself; and
 * Android's restricted settings keep the accessibility switch of an app that did not come from
 * an app store greyed out and inert, which is what the list shows as "Controlled by Restricted
 * Setting". The second one cannot be read back from the platform - the app-op behind it reports
 * the same state before and after Android decides to grey the row - so it is described rather
 * than detected, and the same dialog has to serve both: sending somebody to a dead switch with
 * no explanation is exactly how they end up hunting through App info by themselves.
 */
private fun Context.showEnableDialog() {
    // The reason this dialog is here, then the whole of what the greyed-out row means and both
    // ways to open it: the App info menu on the phone, the command with a computer attached.
    // A TV (the Google TV Streamer among them) has no "Allow restricted settings" entry in App
    // info: TV Settings has no corner menu to put it in. Sending somebody there is a dead end, so
    // on a TV the button is left out and the message names the computer-side ways instead.
    val television = EnvironmentUtils.isTelevision()
    val watch = EnvironmentUtils.isWatch()
    val command = "adb shell cmd appops set $packageName ACCESS_RESTRICTED_SETTINGS allow"

    // On a watch the long computer-side explanation is not what the user is holding. Say what
    // to do in the fewest lines that fit, and let the watch panel scroll if it still needs to.
    showComposeDialog(
        title = getString(R.string.dialog_adb_pairing_title),
        message = if (watch) {
            getString(R.string.dialog_adb_pairing_accessibility_enable_watch)
        } else {
            pairingEnableMessage(television)
        },
        monospace = if (watch) null else command,
        positive = DialogAction(getString(R.string.enable)) {
            SettingsPage.Accessibility.launch(this)
        },
        // The way out that needs none of this: type the code yourself.
        negative = DialogAction(getString(R.string.auto_pair_manual)) { startManualPairing() },
        neutral = if (television) null else DialogAction(
            getString(R.string.dialog_adb_pairing_open_app_info)
        ) {
            SettingsPage.ApplicationDetails.launch(this)
        },
    )
}

/**
 * The two paragraphs of the dialog, with the one ADB command in them set in monospace.
 *
 * The placeholders are filled in here rather than with TextUtils.expandTemplate: that one parses
 * the whole message as one template and throws for a placeholder a translation carries over from
 * a string it no longer belongs to, and a dialog is a poor place to crash.
 */
private fun Context.pairingEnableMessage(television: Boolean): String {
    val command = "adb shell cmd appops set $packageName ACCESS_RESTRICTED_SETTINGS allow"
    return buildString {
        // The package as it is installed now, not the one it was built as: a hidden copy is
        // told to grant a name that is not installed otherwise, and the command fails.
        append(getString(R.string.dialog_adb_pairing_accessibility_enable, packageName))
        append("\n\n")
        if (television) {
            append(getString(R.string.dialog_adb_pairing_accessibility_permission_tv).replace("^1", command))
        } else {
            append(
                getString(R.string.dialog_adb_pairing_accessibility_permission)
                    .replace("^1", "ACCESS_RESTRICTED_SETTINGS")
                    .replace("^2", command),
            )
        }
    }
}

/**
 * Explains the automated flow and opens Developer options once the accessibility service is
 * ready. The manual path stays one tap away.
 */
private fun Context.showNavigateDialog() {
    val isTelevision = EnvironmentUtils.isTelevision() && EnvironmentUtils.isTlsSupported()
    val watch = EnvironmentUtils.isWatch()

    // A watch has neither the width nor the taps for the full instructions, so the panel
    // scrolls in a square that fits the circle instead.
    showComposeDialog(
        title = getString(R.string.dialog_adb_pairing_title),
        message = when {
            watch -> getString(R.string.auto_pair_instructions_watch)
            isTelevision -> getString(R.string.dialog_adb_pairing_accessibility_navigate)
            else -> getString(R.string.auto_pair_instructions)
        },
        positive = DialogAction(getString(R.string.development_settings)) { startAutomaticPairing() },
        negative = DialogAction(getString(R.string.auto_pair_manual)) { startManualPairing() },
    )
}

/** The version of the declaration in accessibility_service_config.xml. */
private const val ACCESSIBILITY_CONFIG_VERSION = 1

private const val TAG = "AccessibilityPairing"

/** The automated branch: make sure the reader is on, then open the screen it drives. */
fun Context.startAutomaticPairing() {
    // Only now, having chosen the automated way, is the accessibility service
    // needed and only if Shizuku can't switch it on itself.
    // The screen this opens is under Developer options, which this app's own "ADB
    // without Developer options" setting hides: launching then would open nothing.
    if (!isDeveloperOptionsEnabled()) {
        Toast.makeText(
            this,
            getString(R.string.toast_developer_options_required),
            Toast.LENGTH_LONG
        ).show()
        return
    }

    if (ensureAccessibilityService()) {
        SettingsPage.Developer.HighlightWirelessDebugging.launch(this)
        // The service may already be connected from an earlier attempt, in which case no new
        // connection comes and nothing would drive Settings: ask it directly. A service that is
        // not connected yet schedules the same drive when the system binds it, so this is safe
        // on every device and not only where the connection is known to be reused.
        AdbPairingAccessibilityService.drive()
    }
}

/** The manual branch: type the code in the app, or in the notification. */
private fun Context.startManualPairing() {
    // The setting is about this choice: with it on, the code is entered in a dialog in
    // the app instead of the notification flow. The tutorial that hosts the dialog is an
    // Android 11 activity (wireless pairing arrived with it), so below that the call is not
    // made at all and the notification flow below is the way in, as it always was.
    if (ShizukuSettings.getLegacyPairing() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // The tutorial activity is still the way in: it asks for the permissions discovery
        // needs, then shows the code dialog instead of starting the notification flow.
        runCatching {
            startActivity(AdbPairingTutorialActivity.inAppPairingIntent(this))
        }
        return
    }

    // Reading the code can still fail (OEM dialog, service killed) keep the
    // notification flow one tap away as the fallback.
    runCatching {
        startActivity(Intent(this, AdbPairingTutorialActivity::class.java))
    }
}

/**
 * True when the pairing accessibility service is switched on, i.e. codes can be read
 * out of the pairing dialog without the user typing them.
 */
fun Context.isAccessibilityEnabled(): Boolean {
    val accessibilityServiceName = canonicalAccessibilityId(
        "$packageName/${AdbPairingAccessibilityService::class.java.canonicalName}"
    )
    return getEnabledAccessibilityServices()?.any {
        canonicalAccessibilityId(it) == accessibilityServiceName
    } ?: false
}

private fun Context.getEnabledAccessibilityServices(): List<String>? {
    val enabledServices =
        Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
    return enabledServices?.split(":")
}

/**
 * Writes the pairing service into the enabled-services setting.
 *
 * The app marks the connection before the write, so the service leaves Developer options in
 * front, and clears the mark if the write did not take.
 */
private fun Context.enableAccessibilityService(): Boolean {
    if (isAccessibilityEnabled()) return true

    val accessibilityServiceName = canonicalAccessibilityId(
        "$packageName/${AdbPairingAccessibilityService::class.java.canonicalName}"
    )
    val enabledServices = getEnabledAccessibilityServices()
    val newServices =
        if (enabledServices.isNullOrEmpty()) {
            accessibilityServiceName
        } else {
            enabledServices.joinToString(":") + ":$accessibilityServiceName"
        }

    // This app is enabling the service, so the connection that follows belongs to this
    // flow. Leave Developer options in front instead of pulling Shizuku back over it.
    AdbPairingAccessibilityService.noteAppEnabledService()
    val written = runCatching {
        Settings.Secure.putString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            newServices,
        )
    }.onFailure { Diag.warn(TAG, "Could not turn the pairing service on", it) }
    if (written.isFailure) {
        AdbPairingAccessibilityService.clearAppEnabledService()
        return false
    }

    return isAccessibilityEnabled().also { enabled ->
        if (!enabled) AdbPairingAccessibilityService.clearAppEnabledService()
    }
}
