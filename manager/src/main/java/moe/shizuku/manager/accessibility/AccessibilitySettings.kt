package moe.shizuku.manager.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import moe.shizuku.manager.manage.FirewallKey
import moe.shizuku.manager.manage.Hiding
import moe.shizuku.manager.manage.Signal
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.start.hasWriteSecureSettings
import moe.shizuku.manager.utils.newShellProcess
import rikka.shizuku.Shizuku

/**
 * The long form of an accessibility service's component name.
 *
 * Android writes some enabled services as `pkg/.Class` and others as `pkg/pkg.Class`, while the
 * installed list builds every id in the long form. Comparing the raw strings makes the same
 * service look off, or look missing to the keep-alive, so both sides are put in one form first.
 */
internal fun canonicalAccessibilityId(id: String): String {
    val slash = id.indexOf('/')
    if (slash <= 0 || slash == id.lastIndex) return id

    val pkg = id.substring(0, slash)
    val cls = id.substring(slash + 1)
    return if (cls.startsWith(".")) "$pkg/$pkg$cls" else id
}

/**
 * Whether an audio mode indicates a phone or VoIP call is active.
 *
 * Writing `enabled_accessibility_services` while a call is active triggers Google Play Services'
 * in-call anti-scam dialog (`A11yAccessBlockedDialogActivity`) on Android 15+.
 */
internal fun isCallAudioMode(mode: Int): Boolean =
    mode == AudioManager.MODE_IN_CALL ||
        mode == AudioManager.MODE_IN_COMMUNICATION ||
        mode == AudioManager.MODE_RINGTONE

/**
 * The pinned services to write back, or null when nothing should be written.
 *
 * Call and ringtone audio modes pause restore, so a missing service stays missing until the mode
 * returns to normal. Already enabled services and an empty pinned set also return null.
 */
internal fun missingRestoreIds(
    pinned: Set<String>,
    current: Set<String>,
    audioMode: Int,
): Set<String>? {
    if (isCallAudioMode(audioMode)) return null
    return (pinned - current).takeIf { it.isNotEmpty() }
}

/** One service the accessibility list can offer, with the labels the row shows. */
data class AccessibilityServiceEntry(
    val id: String,
    val label: String,
    val appLabel: String,
    val packageName: String,
    /** The application record the row's status chips are read from. */
    val appInfo: ApplicationInfo?
) {
    /** The key the hidden lookup uses for the service's app. */
    val firewallKey: String
        get() = FirewallKey.fromUid(appInfo?.uid ?: 0, packageName)
}

/**
 * Reads and writes the list of enabled accessibility services.
 *
 * The list lives in [Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES], a colon-separated run of
 * flattened component names. Writing it is the same thing the accessibility settings screen does;
 * it simply needs a permission an app is not given, so the write goes through this app's own
 * resolver when it holds WRITE_SECURE_SETTINGS and through the Shizuku shell when it does not.
 *
 * The write is a whole list, not one entry: Android has no per-service switch, so enabling one
 * means reading what is on, changing the one name, and putting the result back.
 */
object AccessibilitySettings {

    private const val TAG = "AccessibilitySettings"
    private const val SERVICES = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    private const val ENABLED = Settings.Secure.ACCESSIBILITY_ENABLED

    /** Every installed accessibility service, enabled or not, sorted by the name on the row. */
    fun installed(context: Context): List<AccessibilityServiceEntry> {
        val pm = context.packageManager
        val intent = Intent(AccessibilityService.SERVICE_INTERFACE)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(
                intent,
                PackageManager.ResolveInfoFlags.of(
                    PackageManager.MATCH_DISABLED_COMPONENTS.toLong()
                )
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(intent, PackageManager.MATCH_DISABLED_COMPONENTS)
        }

        return resolved.mapNotNull { it.serviceInfo }
            .map { info ->
                AccessibilityServiceEntry(
                    id = canonicalAccessibilityId(
                        ComponentName(info.packageName, info.name).flattenToString()
                    ),
                    label = info.loadLabel(pm).toString(),
                    appLabel = info.applicationInfo?.loadLabel(pm)?.toString()
                        ?: info.packageName,
                    packageName = info.packageName,
                    appInfo = info.applicationInfo
                )
            }
            .distinctBy { it.id }
            .sortedBy { it.label.lowercase() }
    }

    /** The flattened names that are on right now, in their long form. */
    fun enabled(context: Context): Set<String> {
        val raw = Settings.Secure.getString(context.contentResolver, SERVICES)
            ?: return emptySet()
        return raw.split(':')
            .filter { it.isNotBlank() }
            .map(::canonicalAccessibilityId)
            .toSet()
    }

    /** Adds or removes one service, leaving the rest of the list as it was. */
    fun setEnabled(context: Context, id: String, enabled: Boolean): Boolean {
        val wanted = canonicalAccessibilityId(id)
        val current = enabled(context)
        if (enabled == (wanted in current)) return true
        val next = if (enabled) current + wanted else current - wanted
        return write(context, next)
    }

    /** Puts back every pinned service that is missing, and says whether anything was written. */
    fun restoreMissing(context: Context): Boolean {
        // Hiding accessibility for a listed app empties this list on purpose. Putting pinned
        // services straight back would be the keep-alive undoing that hide, which the watch then
        // repeats a second later - a fight that leaves the master switch wherever the last write
        // landed. Only a running watch can be holding the list down, so a stale hide left by a
        // dead process still gets its services put back here.
        if (HidingWatchService.isRunning() && Hiding.isHeld(Signal.ACCESSIBILITY)) return false

        val pinned = AccessibilityKeepAlive.pinned(context)
        if (pinned.isEmpty()) return false

        val audioMode = context.getSystemService(AudioManager::class.java)?.mode
            ?: AudioManager.MODE_NORMAL
        val current = enabled(context)
        val missing = missingRestoreIds(pinned, current, audioMode) ?: return false

        return write(context, current + missing)
    }

    /**
     * Whether the list can be written at all right now.
     *
     * The direct write needs WRITE_SECURE_SETTINGS and works with Shizuku stopped; the shell
     * fallback needs a running server. Callers that show whether the keep-alive is acting ask
     * this instead of repeating the condition.
     */
    fun canWrite(context: Context): Boolean =
        context.hasWriteSecureSettings() || Shizuku.pingBinder()

    /**
     * Writes the whole list, and the master switch with it.
     *
     * The direct write is tried first because it is atomic; the shell fallback is one `settings`
     * command on the same device, which is what the accessibility screen itself does.
     */
    fun write(context: Context, ids: Set<String>): Boolean {
        val value = ids.joinToString(":")

        val direct = runCatching {
            Settings.Secure.putString(context.contentResolver, SERVICES, value) &&
                Settings.Secure.putInt(
                    context.contentResolver,
                    ENABLED,
                    if (value.isEmpty()) 0 else 1
                )
        }.getOrDefault(false)
        if (direct) return true

        // Component names cannot contain a quote, so single-quoting the list is enough.
        val quoted = value.replace("'", "")
        val listCommand = if (quoted.isEmpty()) {
            "settings delete secure enabled_accessibility_services"
        } else {
            "settings put secure enabled_accessibility_services '$quoted'"
        }
        val master = if (quoted.isEmpty()) 0 else 1
        val process = newShellProcess(
            "$listCommand; settings put secure accessibility_enabled $master"
        ) ?: return false

        return try {
            process.waitFor() == 0
        } catch (e: Throwable) {
            Log.w(TAG, "Accessibility list could not be written through the shell", e)
            false
        }
    }
}
