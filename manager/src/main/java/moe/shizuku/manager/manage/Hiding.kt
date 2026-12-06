package moe.shizuku.manager.manage

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.os.Build
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.app.usage.UsageStatsManager
import android.content.ContentResolver
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.annotation.StringRes
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.runShellCommand
import rikka.shizuku.Shizuku
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * One setting a restrictive app reads, and the value it is unhappy with.
 *
 * [namespace] and [name] are the arguments of `settings put`, and [hidden] is what the app
 * should see instead of the truth. Accessibility is two keys and not one - the switch and the
 * list of what it turns on - so a signal is a list of them and is only hidden when every one of
 * them says so.
 */
data class SettingKey(
    val namespace: String,
    val name: String,
    val hidden: String,
    /**
     * What to write when the setting is hidden and nothing was recorded to put back.
     *
     * Null for the keys where no value can stand in for what the user had: an accessibility
     * service list is theirs and cannot be invented, and a private DNS hostname is theirs too.
     * For those the recorded value is the only way back, which is why it is never thrown away.
     */
    val visible: String? = null
) {
    val id: String get() = "$namespace/$name"
}

/**
 * What a banking app, a payment app or a game looks at to decide this device is not one it will
 * run on.
 *
 * Every one of these is a real setting on the device, and hiding it means really changing it: the
 * shell writes the value and every app that reads it afterwards sees the lie. That is the whole
 * of what can be done without root, and it is worth being plain about the limit. An app that reads
 * its own process can be lied to alone, which is what the Xposed modules do; a setting read
 * through the settings provider is answered for whoever asks, and there is no way from outside
 * the system to answer one caller differently from the next.
 *
 * So a signal is hidden for the device while it is hidden, which is why the lists matter and why
 * the watch exists: hiding is for the length of the app that objects, and no longer.
 */
enum class Signal(
    @StringRes val labelRes: Int,
    val keys: List<SettingKey>
) {
    DEVELOPER_OPTIONS(
        R.string.hiding_signal_developer_options,
        listOf(SettingKey("global", "development_settings_enabled", "0", visible = "1"))
    ),

    USB_DEBUGGING(
        R.string.hiding_signal_usb_debugging,
        listOf(SettingKey("global", "adb_enabled", "0", visible = "1"))
    ),

    WIRELESS_DEBUGGING(
        R.string.hiding_signal_wireless_debugging,
        listOf(SettingKey("global", "adb_wifi_enabled", "0", visible = "1"))
    ),

    ACCESSIBILITY(
        R.string.hiding_signal_accessibility,
        // The list first in both directions. Hiding empties the list and then turns the master
        // switch off; restoring puts the services back and only then turns the switch on. The
        // other order leaves the switch on with nothing to turn on, which the platform answers
        // by turning it back off - and that is a device whose accessibility stays off after the
        // app that was hidden from is closed.
        listOf(
            SettingKey("secure", "enabled_accessibility_services", ""),
            SettingKey("secure", "accessibility_enabled", "0", visible = "1")
        )
    ),

    /**
     * Both keys, because the mode is not the whole answer: a device on a hostname has that
     * hostname written down beside it, and an app that reads settings directly would find it
     * still there while the mode said off. Restoring puts the mode back and the hostname with
     * it, which is the pair the settings screen writes and the pair to write back.
     */
    PRIVATE_DNS(
        R.string.hiding_signal_private_dns,
        listOf(
            SettingKey("global", "private_dns_mode", "off"),
            SettingKey("global", "private_dns_specifier", "")
        )
    ),

    /**
     * The tunnel, which is not a setting anywhere and cannot be written as one.
     *
     * There is no value in the settings provider that says a VPN is up: the state lives in a
     * service, as a live session, and an app reads it from the network it is routed over. So this
     * one is not hidden by writing anything - it is turned off by stopping the client that owns
     * the tunnel and has to be started again, which is why it carries no keys and answers
     * [isHidden] from the platform instead.
     *
     * A tunnel is the device's, so this is the device's VPN going down, not one app being lied to.
     */
    VPN(
        R.string.hiding_signal_vpn,
        emptyList()
    )
}

/**
 * The settings, what they were before, and the apps that say when to lie.
 *
 * Each signal keeps two things: what its keys said before this app touched them, and the apps it
 * is hidden for. The apps are a rule and not a state - a listed app means "hide this while that
 * app is in front" - and [reconcile] is the whole of the rule: read the app in the foreground,
 * hide the signals that name it, put back the rest.
 *
 * Nothing here trusts a write. Every change is read back and a signal counts as hidden only when
 * the device says it is, which is what lets a list say it did not take instead of showing a state
 * the platform never agreed to. What the values were is remembered per signal and restored
 * exactly, because the point is putting things back: an accessibility list is the user's own
 * services and not something to guess at, and `settings delete` is the only honest way to restore
 * a key that was never set at all.
 */
object Hiding {

    private const val TAG = AppConstants.TAG

    private const val PREF_PREFIX_ORIGINALS = "hiding_originals_"
    private const val PREF_PREFIX_APPS = "hiding_apps_"
    private const val PREF_PAUSED = "hiding_paused"
    private const val PREF_DISABLED = "hiding_disabled_signals"
    private const val PREF_HIDDEN_KEYS = "hiding_hidden_keys"
    private const val PREF_HIDDEN_SINCE = "hiding_since"
    private const val PREF_RESTART_ON_OPEN = "hiding_restart_on_open"

    /**
     * Per-app recovery grace, in minutes, stored as a set of `package\u001fminutes` entries.
     *
     * One value per package and not per signal: the grace is about the app, not about which
     * setting it objects to, and an app on three lists is one app the user went back and forth
     * from. A set of delimited strings rather than a key each, so the whole thing is one read and
     * clears to nothing when no app has a grace set.
     */
    private const val PREF_GRACE_MINUTES = "hiding_grace_minutes"
    private const val GRACE_SEP = "\u001f"

    /** The last custom grace the user typed, offered again as "last used" on the picker. */
    private const val PREF_GRACE_LAST_CUSTOM = "hiding_grace_last_custom"

    /** The most grace a single app may be given, so a stuck hold still has a ceiling. */
    const val GRACE_MINUTES_MAX = 30

    /** The two fixed choices the grace picker offers before "last used" and "custom". */
    val GRACE_PRESETS = listOf(5, 10)

    const val ACTION_RESTORE_HIDING = "moe.shizuku.manager.action.RESTORE_HIDING"
    const val ACTION_RESUME_HIDING = "moe.shizuku.manager.action.RESUME_HIDING"

    /** End the recovery grace now and let the server come back - the notification's "Start now". */
    const val ACTION_GRACE_START_NOW = "moe.shizuku.manager.action.GRACE_START_NOW"

    /** Add a minute to the running grace - the notification's "+1 min". */
    const val ACTION_GRACE_EXTEND = "moe.shizuku.manager.action.GRACE_EXTEND"

    private fun originalsPref(signal: Signal) = "$PREF_PREFIX_ORIGINALS${signal.name}"

    private fun appsPref(signal: Signal) = "$PREF_PREFIX_APPS${signal.name}"

    // ---- reading -----------------------------------------------------------------

    /**
     * What a key says now, or null when it was never set.
     *
     * `settings get` prints `null` for a key that is not there and an empty line for one that is
     * there and empty, and [runShellCommand] reports both as nothing. The empty line is what an
     * emptied accessibility list looks like and the null is what a key nobody ever wrote looks
     * like, so they are told apart here rather than two screens up.
     */
    fun readKey(key: SettingKey): String? = runCatching { resolver.getString(key.namespace, key.name) }
        .getOrNull()

    /**
     * The settings provider, reached directly.
     *
     * This is the whole reason the feature survives hiding the connection: the app holds
     * WRITE_SECURE_SETTINGS, so a hide or a restore is one call from this process and does not
     * need the shell at all. Doing it through Shizuku was the first attempt and it failed in the
     * worst possible way - hiding wireless debugging kills the connection Shizuku is running on,
     * which killed the server that was supposed to put it back (measured, twice in four seconds,
     * in the log of 09-30 15:56). The shell is left with the one job an app cannot do itself:
     * saying which app is in the foreground.
     */
    private val resolver: ContentResolver
        get() = ShizukuApplication.application.contentResolver

    private fun ContentResolver.getString(namespace: String, name: String): String? = when (namespace) {
        "global" -> Settings.Global.getString(this, name)
        "secure" -> Settings.Secure.getString(this, name)
        else -> null
    }

    /**
     * Whether the shell can still be asked anything.
     *
     * The watch lives or dies by this, and it is checked before every pass: a server that is gone
     * cannot say which app is in front, and a device left hidden by a watch that stopped watching
     * is the one outcome this feature must never have.
     */
    fun shellAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    /**
     * Whether the foreground can be read at all, which is whether the watch can watch.
     *
     * Usage access answers it with nothing running, so the watch survives Shizuku being down and
     * survives hiding the transport Shizuku rides. Without the grant the shell is the only
     * answer, and a watch that cannot see must stand down rather than guess.
     */
    fun canWatch(): Boolean = hasUsageAccess() || shellAvailable()

    /**
     * A signal is hidden only when every one of its keys says so, or when the tunnel is down.
     *
     * Android 17 redacts the three debugging switches to 0 for third-party apps, so a read there
     * cannot tell the lie from the truth. The write this app made is remembered instead - see
     * [markHidden] - because otherwise hiding USB debugging would see the redacted zero, decide
     * it was already hidden, and never write anything at all.
     */
    fun isHidden(signal: Signal): Boolean = when (signal) {
        Signal.VPN -> vpnTakenDown()
        else -> signal.keys.all { key ->
            if (isRedacted(key)) key.id in hiddenKeys() else readKey(key) == key.hidden
        }
    }

    /**
     * Whether [key] is one of the debugging switches Android 17 hides from third-party apps.
     *
     * A raw zero there is not a value: it is what a redacted read looks like, and it says
     * nothing about the switch. See [EnvironmentUtils.isDebugSwitchReadRedacted].
     */
    private fun isRedacted(key: SettingKey): Boolean =
        key.namespace == "global" && EnvironmentUtils.isDebugSwitchReadRedacted(key.name)

    private fun hiddenKeys(): Set<String> =
        ShizukuSettings.getPreferences()
            .getStringSet(PREF_HIDDEN_KEYS, emptySet()).orEmpty().toSet()

    /** Remembers a redacted key this app wrote hidden, or forgets one it has put back. */
    private fun markHidden(key: SettingKey, hidden: Boolean) {
        val keys = hiddenKeys().toMutableSet()
        if (hidden) keys.add(key.id) else keys.remove(key.id)
        ShizukuSettings.getPreferences().edit().putStringSet(PREF_HIDDEN_KEYS, keys).apply()
    }

    /** The apps this signal is hidden for. */
    fun appsFor(signal: Signal): Set<String> =
        ShizukuSettings.getPreferences().getStringSet(appsPref(signal), emptySet()).orEmpty().toSet()

    /** When the settings were first hidden for the app in front, or 0 when nothing is hidden. */
    private fun hiddenSince(): Long =
        ShizukuSettings.getPreferences().getLong(PREF_HIDDEN_SINCE, 0L)

    private fun forgetHiddenSince() {
        ShizukuSettings.getPreferences().edit().remove(PREF_HIDDEN_SINCE).apply()
    }

    /**
     * Whether the user closed [packageName] since [sinceMillis].
     *
     * Needs DUMP, which is one of the two grants the hiding screens set up: without it the
     * platform answers only about this app, and the answer here is quietly empty rather than
     * wrong.
     */
    private fun closedByUserSince(packageName: String, sinceMillis: Long): Boolean =
        userCloseSince(packageName, sinceMillis) != null

    /** When the user last closed [packageName] since [sinceMillis], or null. */
    private fun userCloseSince(packageName: String, sinceMillis: Long): Long? {
        if (sinceMillis == 0L) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null

        return runCatching {
            val manager = ShizukuApplication.application
                .getSystemService(ActivityManager::class.java) ?: return null
            val exits = manager.getHistoricalProcessExitReasons(packageName, 0, EXIT_RECORDS)
                .filter { info -> info.reason == ApplicationExitInfo.REASON_USER_REQUESTED }
                .map { it.timestamp }
            // A force-stop is recorded as the user's request, and the one a restart makes is not
            // the user leaving - but only that one exit is ours.
            managerStops.latestUserExit(packageName, exits, sinceMillis)
        }.getOrNull()
    }

    /** Enough records to see past an app that was killed for memory and restarted. */
    private const val EXIT_RECORDS = 5

    /** Whether any signal has an app on its list. */
    fun hasAnyApp(): Boolean = Signal.entries.any { appsFor(it).isNotEmpty() }

    /**
     * Whether any list is both switched on and has an app on it - which is when there is
     * something for the watch to do at all.
     *
     * Separate from [hasAnyApp] because a list can be kept while its mode is off: the names of the
     * apps that object are worth keeping, and somebody may want them kept while the hiding itself
     * is turned off for a while. Nothing should be watching in that state, and the notification
     * that says hiding is on should not be there either.
     */
    fun hasWorkToDo(): Boolean =
        Signal.entries.any { isSignalEnabled(it) && appsFor(it).isNotEmpty() }

    /**
     * Whether hiding is doing anything: a mode is switched on, it names an app, and nobody has
     * suspended it.
     *
     * Asked of the rule rather than of the process, and the difference is another feature
     * entirely: the watch also runs for force dark, which hides nothing, and it runs for a list a
     * mode has been switched off around, which hides nothing either. The home screen's notice is
     * about this question and not that one.
     */
    fun isActive(): Boolean = hasWorkToDo() && !isPaused()

    /**
     * Whether a whole mode is switched on.
     *
     * Off is stored rather than on, so that a list that existed before this switch did is on by
     * default and nothing has to be migrated: only somebody who turns a mode off has a record.
     */
    fun isSignalEnabled(signal: Signal): Boolean = signal.name !in disabledSignals()

    fun setSignalEnabled(signal: Signal, enabled: Boolean) {
        val disabled = disabledSignals().toMutableSet()
        if (enabled) disabled.remove(signal.name) else disabled.add(signal.name)
        ShizukuSettings.getPreferences().edit()
            .putStringSet(PREF_DISABLED, disabled)
            .apply()
    }

    private fun disabledSignals(): Set<String> =
        ShizukuSettings.getPreferences().getStringSet(PREF_DISABLED, emptySet()).orEmpty().toSet()

    /**
     * Whether hiding is suspended.
     *
     * This is what the notification's Restore leaves behind, and it exists because the list is a
     * rule about an app and not about this moment: a user who asks for their settings back while
     * the app is still open means now, and a watch that put them back within the second would be
     * obeying the rule and ignoring the person.
     */
    fun isPaused(): Boolean = ShizukuSettings.getPreferences().getBoolean(PREF_PAUSED, false)

    fun setPaused(paused: Boolean) {
        ShizukuSettings.getPreferences().edit().putBoolean(PREF_PAUSED, paused).apply()
    }

    /**
     * Whether a listed app is closed and opened again the moment it starts.
     *
     * Off by default, because of what it costs: the app is force-stopped, so whatever it had
     * open is gone. It exists because a hiding list cannot help an app that reads its settings
     * during startup - the list is applied once the app is already in front, which is after its
     * first read - and a process that has already looked has to be replaced to look again.
     *
     * This is the part of what Geto does by launching the app itself and what SU_IMD calls
     * auto-hide, without either's detector: the watch already asks which app is in front, and a
     * restart on the first pass that hides something for a newly opened app is the same answer
     * from a poll.
     */
    fun isRestartOnOpenEnabled(): Boolean =
        ShizukuSettings.getPreferences().getBoolean(PREF_RESTART_ON_OPEN, false)

    fun setRestartOnOpen(enabled: Boolean) {
        ShizukuSettings.getPreferences().edit().putBoolean(PREF_RESTART_ON_OPEN, enabled).apply()
    }

    // ---- recovery grace ----------------------------------------------------------

    /**
     * The whole per-app grace table, package to minutes.
     *
     * A grace of 0 is the same as not being in the table and is stored as absence, so the common
     * case - no grace anywhere - is an empty set and the behaviour that was there before this
     * feature: the settings go back the moment the app is no longer in front.
     */
    private fun graceTable(): Map<String, Int> =
        ShizukuSettings.getPreferences().getStringSet(PREF_GRACE_MINUTES, emptySet())
            .orEmpty()
            .mapNotNull { entry ->
                val at = entry.indexOf(GRACE_SEP)
                if (at <= 0) return@mapNotNull null
                val pkg = entry.substring(0, at)
                val minutes = entry.substring(at + 1).toIntOrNull() ?: return@mapNotNull null
                if (minutes <= 0) null else pkg to minutes.coerceAtMost(GRACE_MINUTES_MAX)
            }
            .toMap()

    /** The grace this app is given, in minutes; 0 means the old behaviour of an immediate restore. */
    fun graceMinutesFor(packageName: String): Int = graceTable()[packageName] ?: 0

    fun setGraceMinutesFor(packageName: String, minutes: Int) {
        val clamped = minutes.coerceIn(0, GRACE_MINUTES_MAX)
        val entries = graceTable().toMutableMap()
        if (clamped <= 0) entries.remove(packageName) else entries[packageName] = clamped
        ShizukuSettings.getPreferences().edit()
            .putStringSet(
                PREF_GRACE_MINUTES,
                entries.map { (pkg, m) -> "$pkg$GRACE_SEP$m" }.toSet()
            )
            .apply()
    }

    /**
     * The last custom grace the user typed on the picker, or 0 when they have not typed one. Offered
     * again as "last used" so a one-off value need not be retyped for the next app. Never 5 or 10,
     * which are already fixed choices, so the picker does not list the same number twice.
     */
    fun lastCustomGraceMinutes(): Int =
        ShizukuSettings.getPreferences().getInt(PREF_GRACE_LAST_CUSTOM, 0)
            .takeIf { it in 1..GRACE_MINUTES_MAX && it !in GRACE_PRESETS } ?: 0

    fun setLastCustomGraceMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(0, GRACE_MINUTES_MAX)
        ShizukuSettings.getPreferences().edit()
            .putInt(PREF_GRACE_LAST_CUSTOM, clamped)
            .apply()
    }

    /** Every app on any hiding list, which is the set the grace screen offers a minute each. */
    fun appsOnAnyList(): Set<String> =
        Signal.entries.flatMapTo(mutableSetOf()) { appsFor(it) }

    /**
     * Every app on a list whose mode is actually switched on - the set the grace works over. An app
     * that sits only on modes that are turned off is never hidden for, so it must not arm a grace,
     * and, more to the point, must not count as "a listed app came to the front" and end the hold
     * another app is relying on. The grace screen still offers every listed app a minute through
     * [appsOnAnyList]; this narrower set is only for deciding what is genuinely in front.
     */
    private fun appsOnEnabledList(): Set<String> =
        Signal.entries.filter { isSignalEnabled(it) }.flatMapTo(mutableSetOf()) { appsFor(it) }

    private fun graceMillisFor(packageName: String): Long = graceMinutesFor(packageName) * 60_000L

    /**
     * Each listed app's own recovery grace: the package, and the [SystemClock.elapsedRealtime] its
     * hold runs out at. A map, not one slot, so several listed apps open together each keep their
     * own deadline and the longest-lived one governs - opening a short-grace app (a UPI hop to pay)
     * never cuts a long-grace app (RailOne, held through an IRCTC booking) short, and when the short
     * one closes the long one goes on holding until its own deadline. Monotonic on purpose: a wall
     * clock that jumps while an app is open would end a grace early or hold one forever. Pruned on
     * expiry and on user-close, so a stale entry never holds the settings off for an app that is
     * gone. Concurrent because the watch thread writes it while the UI reads it for the notification.
     */
    private val graceDeadlines = ConcurrentHashMap<String, Long>()

    /**
     * Whether the last pass saw a grace's app genuinely in front. A grace clock is kept wound while
     * its app is open, so the deadline alone cannot tell "open" from "held"; this can, and it is
     * what keeps the countdown notification from showing while the app it speaks for is on screen.
     */
    @Volatile
    private var graceActiveInFront = false

    /** The app whose grace runs out last - the one the notification speaks for - or null. */
    private fun primaryGraceApp(): String? =
        graceDeadlines.maxByOrNull { it.value }?.key

    /** Whether a grace is holding the settings off for an app that is not in front right now. */
    fun graceHolding(): Boolean =
        primaryGraceApp() != null && !graceActiveInFront && graceRemainingMillis() > 0L

    /** The app a grace is holding for - the longest-lived one - or null. */
    fun graceAppName(): String? = primaryGraceApp().takeIf { graceHolding() }

    /** How much of the longest grace is left, in milliseconds, or 0 when none is running. */
    fun graceRemainingMillis(): Long {
        val until = graceDeadlines.values.maxOrNull() ?: return 0L
        return (until - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    }

    /**
     * Adds [minutes] to the running grace the notification speaks for (the longest-lived one),
     * capped so the notification's "+1 min" cannot run away.
     */
    fun extendGraceMillis(minutes: Int) {
        val primary = primaryGraceApp() ?: return
        val ceiling = SystemClock.elapsedRealtime() + GRACE_MINUTES_MAX * 60_000L
        val current = graceDeadlines[primary] ?: return
        graceDeadlines[primary] = (current + minutes * 60_000L).coerceAtMost(ceiling)
    }

    /**
     * Ends every running grace at once, which the notification's "Start Shizuku now" asks for: the
     * next pass then finds nothing held, puts the settings back, and the watch's own recovery asks
     * for the server back.
     */
    fun endGraceNow() {
        graceDeadlines.clear()
        graceActiveInFront = false
    }

    /**
     * The apps to treat as active this pass, each app's own grace folded in - a set, not one app,
     * so several listed apps open together each keep their own hold and the longest-lived one
     * governs.
     *
     * A listed app genuinely in front winds its own deadline to the full length from now, so its
     * countdown only starts once it leaves. Every app whose deadline has not run out and that the
     * user has not been seen to close stays in the set, which is what holds the settings off across
     * a floating window, a permission dialog, or a hop out to a UPI app and back - and keeps a long
     * grace (RailOne) alive even while a short-grace app (the UPI app) is opened and closed over it.
     *
     * Only an app we actually hide for arms or refreshes a grace. A different package in front - the
     * permission controller behind an in-app dialog, a UPI app RailOne opened to pay, the launcher -
     * is not the app being left for good; it is the very thing a grace is meant to sit through, so
     * it is left out of the set while the held apps stay in it. An app with no grace is dropped from
     * the set at once, the immediate-restore behaviour from before this existed, and without
     * touching any other app's hold.
     */
    private fun activeWithGrace(inFront: String?): Set<String> {
        val now = SystemClock.elapsedRealtime()
        val listedInFront = inFront != null && inFront in appsOnEnabledList()
        if (listedInFront && inFront != null) {
            val millis = graceMillisFor(inFront)
            // Grace > 0 winds this app's own deadline; grace 0 restores just this app, leaving every
            // other held app's deadline untouched (the old single-slot code cleared them all here).
            if (millis > 0L) graceDeadlines[inFront] = now + millis
            else graceDeadlines.remove(inFront)
        }
        // Drop every grace that has run out or whose app the user has been seen to close: that is
        // the moment the app is really gone and the server can come straight back for it.
        graceDeadlines.entries.removeAll { (pkg, until) ->
            until <= now || closedByUserSince(pkg, hiddenSince())
        }
        // The held apps, plus the genuine foreground when it is one we hide for even at grace 0.
        val active = HashSet(graceDeadlines.keys)
        if (listedInFront) active.add(inFront!!)
        // The countdown notification is suppressed only while the app it speaks for - the longest
        // grace - is the one on screen; a different held app in front still shows its countdown.
        graceActiveInFront = inFront != null && inFront == primaryGraceApp()
        return active
    }

    // ---- the rule ----------------------------------------------------------------

    /**
     * Whether the platform will say which app is in front.
     *
     * The grant is an AppOp, so it cannot be asked for with a dialog and is not something the
     * app can give itself: it comes from the usage-access page in Settings, or from Shizuku once.
     */
    fun hasUsageAccess(): Boolean = runCatching {
        val appOps = ShizukuApplication.application.getSystemService(AppOpsManager::class.java)
            ?: return false
        // `unsafeCheckOpNoThrow` arrived with Android 10 (API 29); `checkOpNoThrow` is the same
        // question asked the way the older platforms understand it.
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                ShizukuApplication.application.packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                ShizukuApplication.application.packageName
            )
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /**
     * The app in the foreground, or null.
     *
     * Asked of the platform rather than the shell, and that difference is the whole reason
     * hiding a debugging transport can work at all. A shell read is the first thing to die when
     * the setting being hidden is the one carrying the shell - measured: with Shizuku over
     * wireless debugging, hiding wireless debugging killed the server mid-write, so the write
     * that was supposed to put it back never ran. Usage events come from the platform, need
     * nothing running, and are answered while Shizuku is gone.
     *
     * Only the events since the last look are read, and the answer is remembered between calls,
     * for a reason worth stating: an app can be in front for longer than any window one could
     * query, so a query that asked "what came to the front in the last ten minutes" would decide
     * nothing is in front exactly when the user has been sitting in the banking app for eleven.
     *
     * [Foreground from the shell][foregroundFromShell] is kept for a device without the grant,
     * where a watch that cannot see is still better than no watch - and where the transport
     * lists are refused for exactly this reason.
     */
    fun foregroundPackage(): String? =
        if (hasUsageAccess()) foregroundFromUsage() else foregroundFromShell()

    /**
     * The activity last resumed and not paused since, as far as the usage events say.
     *
     * The activity and not only the package, because an app moving between its own activities
     * - a splash handing over to its main screen, a translucent security check closing over it -
     * can have the pause of the one it is leaving recorded after the resume of the one it is
     * going to. Compared by package alone, that pause reads as the app leaving, and the watch
     * puts the settings back while the app is still on screen.
     */
    internal data class TopActivity(
        val packageName: String,
        val className: String?,
        /**
         * When this activity was resumed, as a usage-event timestamp, or 0 when not known.
         *
         * Kept so a report can be told apart from a stale one: the top is remembered between
         * passes, so after a restart's force-stop the old top can still name the app until a newer
         * event replaces it. See [openingSeen].
         */
        val resumedAt: Long = 0L
    )

    /**
     * One usage event applied to what is in front.
     *
     * A pause clears the top only when it is the pause of the activity on top: a pause of another
     * activity of the same app is that app changing screens, not leaving. Where either side has no
     * class name the package is all there is to compare, which is the old behaviour.
     */
    internal fun foldForegroundEvent(
        top: TopActivity?,
        eventType: Int,
        packageName: String?,
        className: String?,
        timeStamp: Long = 0L
    ): TopActivity? {
        if (packageName == null) return top
        return when (eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> TopActivity(packageName, className, timeStamp)
            // Nothing is in front while an app is on its way out, which is the state a
            // recents swipe and a return to the home screen both pass through.
            UsageEvents.Event.ACTIVITY_PAUSED -> when {
                top == null || top.packageName != packageName -> top
                top.className == null || className == null -> null
                top.className == className -> null
                else -> top
            }

            else -> top
        }
    }

    /**
     * Where the events have been folded up to for good, and what was in front at that point.
     *
     * The platform records usage events on a handler of its own, so an event can become readable
     * a moment after its timestamp. A query that started each time exactly where the last one
     * ended would skip an event that arrived late - its timestamp falls before the new start - and
     * an app whose resume was skipped is an app the watch never sees in front: the hold that
     * opened it runs out and everything is put back while it is on screen. So the last
     * [EVENT_SETTLE_MILLIS] are read again on every pass, from the state before them, and only
     * what is older than that is taken as settled.
     */
    private var settledUntil = 0L
    private var settledTop: TopActivity? = null
    private var cachedForeground: String? = null

    /**
     * When the app the last foreground read named was resumed, or null when that read was live
     * and has no event behind it (the shell's answer, or nothing in front).
     */
    @Volatile
    private var foregroundResumedAt: Long? = null

    private const val EVENT_SETTLE_MILLIS = 5_000L

    private fun foregroundFromUsage(): String? {
        val manager = ShizukuApplication.application
            .getSystemService(UsageStatsManager::class.java) ?: return cachedForeground

        val now = System.currentTimeMillis()
        // Ten minutes back the first time, only the unsettled window after that.
        val since = if (settledUntil == 0L) now - FIRST_LOOK_BACK_MILLIS else settledUntil
        val events = runCatching { manager.queryEvents(since, now) }.getOrNull()
            ?: return cachedForeground

        val settleBefore = now - EVENT_SETTLE_MILLIS
        val event = UsageEvents.Event()
        var top = settledTop
        var settled = settledTop
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            top = foldForegroundEvent(
                top, event.eventType, event.packageName, event.className, event.timeStamp
            )
            // Events come in time order, so this is the state at the settle line once the
            // events before it are through.
            if (event.timeStamp < settleBefore) settled = top
        }

        settledUntil = maxOf(since, settleBefore)
        settledTop = settled
        cachedForeground = top?.packageName
        foregroundResumedAt = top?.resumedAt?.takeIf { it > 0L }
        return cachedForeground
    }

    /**
     * The same question asked of the shell, for a device with no usage access.
     *
     * One dumpsys, filtered on the device so only the one line comes back over the binder:
     * measured at about twenty milliseconds, which is what makes a poll every second or so
     * affordable.
     */
    private fun foregroundFromShell(): String? {
        // A live read: there is no event, so nothing to call stale.
        foregroundResumedAt = null
        val line = runShellCommand(
            "dumpsys activity activities 2>/dev/null | " +
                "grep -m1 -E 'topResumedActivity|mResumedActivity'"
        ) ?: return null

        // topResumedActivity=ActivityRecord{91967062 u0 com.example/.MainActivity t429}
        return FOREGROUND.find(line)?.groupValues?.get(1)
    }

    private const val FIRST_LOOK_BACK_MILLIS = 10 * 60 * 1000L

    private val FOREGROUND = Regex("""\bu\d+\s+([A-Za-z0-9_.]+)/""")

    /**
     * One pass of the rule: the app in front decides.
     *
     * Everything is derived from the foreground each time rather than tracked as state, which is
     * what makes this recoverable: whatever is hidden and should not be is put back on the next
     * pass, including after the process was killed in the middle of a hide.
     */
    fun reconcile(): String? {
        val foreground = foregroundPackage()

        // An app this app just launched counts as in front until it really is: the hiding has to be
        // in place before the app reads the settings, and the app being in front is already too late
        // for that. See [openWithHiding]. Dropped the moment the platform names it, so from there
        // the ordinary rule - hide while it is in front - is what holds it.
        //
        // Only by a report of it coming to the front after the hold was taken. The top is
        // remembered between passes, so right after a restart's force-stop the stopped app can
        // still be named; releasing on that let the next pass see the launch activity in front
        // and put everything back while it was still waiting to reopen the app.
        val hold = openingHold()
        if (hold != null && openingSeen(hold.first, hold.second, foreground, foregroundResumedAt)) {
            releaseOpening(hold)
        }
        val opening = openingPackage()

        var hidingFor: String? = null

        // An app the user closed counts as gone even when the platform still names it the last
        // app to come to the front: a swipe out of recents does not always leave a pause behind
        // it, and the watch would go on hiding for an app that is not there. That is what DUMP
        // is for, and it is the only reason it is asked for.
        //
        // And it stays gone after this hide ends. The pass that put the settings back also reset
        // the time the exit records are compared against, so on the next pass they no longer say
        // the app was closed - and the same stale report hid everything again for an app that was
        // not there. The close is kept until the app is opened again; see [openedAgainSinceClose].
        val closed = closedApp
        if (closed != null && foreground == closed.first &&
            openedAgainSinceClose(closed.first, closed, foregroundResumedAt)
        ) {
            closedApp = null
        }
        // Recovery grace is armed only from an app the platform actually reports in front, never
        // from an opening hold: a reopen that never landed would otherwise refresh the grace on
        // every pass and, once the 15-second hold timed out, keep the settings hidden for the whole
        // grace and block recovery. Before this it could be held for up to the full grace.
        val observedInFront = foreground?.takeIf {
            // Not the app whose opening hold is still pending: right after a restart's force-stop the
            // platform can still name the stopped app in front, and arming the grace from that stale
            // report would, if the reopen then failed, hold the settings off past the 15-second hold.
            // A genuine resume releases the hold above this line, so a real reopen still arms grace.
            it != opening && !closedByUserSince(it, hiddenSince()) && mayActFor(it)
        }
        // The observed app in front, plus - once an app leaves - every app a grace is still holding
        // the settings off for, until each one's grace runs out or the user is seen to close it.
        // A set, so several listed apps open together each keep their own hold at once.
        val held = activeWithGrace(observedInFront)
        // An app this app just launched still counts as active for the hiding itself until the
        // platform names it, so the hide is in place before the app reads the settings - but the
        // opening hold does not arm a grace above.
        val active = if (opening != null) held + opening else held
        // The app the notification speaks for: the launching app first, then the longest-lived
        // grace, then the plain foreground when it is one we hide for.
        val displayApp = opening ?: primaryGraceApp() ?: observedInFront?.takeIf { it in active }

        Signal.entries.forEach { signal ->
            // A mode somebody switched off is put back and left alone, list and all: turning it
            // off is a statement about now, not about the apps named on it.
            if (!isSignalEnabled(signal)) {
                putBack(signal)
                return@forEach
            }

            val apps = appsFor(signal)
            if (apps.isEmpty()) return@forEach

            // The one thing the watch will not do, whatever a list says: cut the connection it
            // is watching through. A list that names it stays named and is simply not applied.
            if (carriesSession(signal)) {
                putBack(signal)
                return@forEach
            }

            // Hidden if any active app lists this signal - the union, so one app's extra signal
            // stays hidden even while a different held app is the one on screen.
            val wanted = active.any { it in apps }
            when {
                wanted -> {
                    if (!isHidden(signal)) hide(signal)
                    // Only a signal that is really hidden names the app, so the notification says
                    // what is true rather than what was asked for.
                    if (isHidden(signal)) hidingFor = displayApp
                }

                // Only signals this app hid are put back; a setting that is already off with no
                // record belongs to the user or to another setting such as "Disable Developer
                // options" and must be left alone.
                else -> putBack(signal)
            }
        }

        // Why a hide ended, said once. The hidden window is the one stretch nobody can watch over
        // adb, so when an app complains that the settings came back while it was open, this line
        // is the only account of what the watch saw at that moment.
        val wasHidingFor = lastHidingFor
        if (wasHidingFor != null && hidingFor == null) {
            val closedAt = userCloseSince(wasHidingFor, hiddenSince())
            if (closedAt != null) {
                val close = wasHidingFor to closedAt
                // Kept here, so the app is neither hidden for nor restarted until it is opened
                // again, and handed to the watch once, so its restart marker goes.
                closedApp = close
                userClose = close
            }
            Diag.info(
                TAG,
                "stopped hiding for $wasHidingFor: foreground=${foreground ?: "nothing"}, " +
                    "opening=${opening ?: "none"}, " +
                    "closedByUser=${closedAt != null}"
            )
        }
        lastHidingFor = hidingFor

        if (hidingFor == null) {
            // Nothing is held, so a grace still counting down is holding nothing off and only
            // keeping the server from coming back. End it here as well as on close and expiry.
            endGraceNow()
            forgetHiddenSince()
            managerStops.clear()
        }
        return hidingFor
    }

    /** The app the last pass hid for, so the pass that lets go can say why. */
    private var lastHidingFor: String? = null

    /** An app the user closed while it was hidden for, and when; taken by the watch. */
    @Volatile
    private var userClose: Pair<String, Long>? = null

    /** The last user close [reconcile] saw end a hide, once. */
    fun takeUserClose(): Pair<String, Long>? = userClose.also { userClose = null }

    /**
     * The last app the user closed while it was hidden for, and when, kept until it is opened
     * again. Unlike [userClose] it is not taken: both the hide and the restart consult it.
     */
    @Volatile
    private var closedApp: Pair<String, Long>? = null

    /**
     * Whether [packageName], named in front by the last foreground read, may be hidden for or
     * restarted: not while it is the app the user closed and has not opened since.
     */
    fun mayActFor(packageName: String): Boolean =
        openedAgainSinceClose(packageName, closedApp, foregroundResumedAt)

    /**
     * Whether [packageName] in front is not the app the user [closed], or has been opened again.
     *
     * A swipe out of recents does not always leave a pause behind, so the closed app can go on
     * being named in front. Hiding for it then hides the settings for an app that is not there,
     * and restarting it reopens an app the user just closed. It is acted for again once it is
     * resumed after the close, or when the read is live ([resumedAt] null) and so cannot be
     * naming an app that has gone.
     */
    internal fun openedAgainSinceClose(
        packageName: String,
        closed: Pair<String, Long>?,
        resumedAt: Long?
    ): Boolean = closed == null || closed.first != packageName ||
        resumedAt == null || resumedAt > closed.second

    /**
     * Whether the foreground report shows the app a hold is waiting for, come to the front after
     * the hold was taken at [openingAt].
     *
     * [foregroundSince] null is a live read with no event behind it, which cannot be stale.
     */
    internal fun openingSeen(
        opening: String,
        openingAt: Long,
        foreground: String?,
        foregroundSince: Long?
    ): Boolean = foreground == opening && (foregroundSince == null || foregroundSince >= openingAt)

    /**
     * What the watch's restart marker becomes after a pass that saw [foreground].
     *
     * Kept while the restarted app is in front, while this app's own launch activity is (it is the
     * step between the stop and the reopen), and while nothing is named. Dropped once another app
     * is in front, which is the user leaving. Kept even when nothing could be hidden: the app is
     * reopened either way, and dropping the marker then had it force-stopped again on every pass.
     */
    internal fun restartMarkerAfter(marker: String?, foreground: String?, self: String): String? =
        when (foreground) {
            null, marker, self -> marker
            else -> null
        }


    // ---- changing ----------------------------------------------------------------

    /**
     * Whether hiding this signal would cut the connection Shizuku itself is running on.
     *
     * The setting hides, and then the server that hid it is gone: the shell is a child of the adb
     * daemon that serves this very toggle, so turning it off kills the shell mid-write, and with
     * it the only thing that could have put the setting back. Measured rather than guessed - with
     * Shizuku started over wireless debugging, hiding it left three writes unwritten and the
     * server dead, the watchdog brought the server back, and the next pass killed it again.
     */
    fun carriesSession(signal: Signal): Boolean = !hasUsageAccess() && when (signal) {
        Signal.WIRELESS_DEBUGGING ->
            runningStartMethod() == ShizukuSettings.StartMethod.WIRELESS

        Signal.USB_DEBUGGING ->
            runningStartMethod() == ShizukuSettings.StartMethod.USB

        else -> false
    }

    /**
     * How the running server was started, falling back to the method configured for the next
     * start when no start of ours recorded one. The running one is what decides whether a
     * transport is ours to cut, and it is not always the configured one.
     */
    private fun runningStartMethod(): Int {
        val running = ShizukuSettings.getRunningStartMethod()
        return if (running >= 0) running else ShizukuSettings.getStartMethod()
    }

    /**
     * Puts one app on or off a signal's list.
     *
     * Membership is a rule, so it is written down whether or not the setting is hidden at this
     * moment: whether it should be hidden is a question only the foreground can answer.
     */
    fun setOnList(signal: Signal, packageName: String, listed: Boolean): Boolean {
        val apps = appsFor(signal).toMutableSet()
        if (listed) apps.add(packageName) else apps.remove(packageName)
        ShizukuSettings.getPreferences().edit().putStringSet(appsPref(signal), apps).apply()
        // Changing a list is asking for the rule to run, so it also ends a suspension.
        setPaused(false)
        return appsFor(signal).contains(packageName) == listed
    }

    /** Takes an app off every list, which is what the notification's Restore does. */
    fun unlist(packageName: String): Boolean {
        var changed = false
        Signal.entries.forEach { signal ->
            if (setOnList(signal, packageName, false)) changed = true
        }
        return changed
    }

    /**
     * Hides one signal, remembering what each of its keys was first.
     *
     * The originals are written down before the first write and never overwritten, so hiding the
     * same thing twice cannot record the lie as the truth and leave restore with nothing to put
     * back.
     */
    /**
     * Applies the hiding for one app and then opens it, which is the order that works.
     *
     * An app that reads the settings while it starts cannot be helped by a watch that reacts to it
     * being in front - that is after its first read. Measured on a Nothing A065: YONO SBI crashed on
     * every launch with the watch's write landing a second in, and started normally when the same
     * write was made before the launch. So the write comes first, and the app is remembered as
     * coming: without that the watch's next pass would see nothing in front and put it straight
     * back, before the app had even drawn.
     */
    fun openWithHiding(signal: Signal, packageName: String): Boolean {
        val hidden = hide(signal)

        val intent = ShizukuApplication.appContext.packageManager
            .getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent == null) {
            // No way to open it: the hiding was asked for and stays, but nothing is coming for the
            // hold to wait on.
            forgetOpening()
            return hidden
        }

        openingRef.set(packageName to System.currentTimeMillis())
        runCatching { ShizukuApplication.appContext.startActivity(intent) }
            .onFailure {
                Diag.warn(TAG, "could not open $packageName with its settings hidden", it)
                forgetOpening()
            }
        return hidden
    }

    /**
     * Whether [packageName] is on a list that is switched on and that the watch will apply.
     *
     * What decides whether an app opened from the launcher is worth restarting: an app no list
     * applies to has nothing to read again.
     */
    fun isListed(packageName: String): Boolean = Signal.entries.any { signal ->
        isSignalEnabled(signal) && packageName in appsFor(signal) && !carriesSession(signal)
    }

    /** Whether the accessibility list names [packageName] and is hidden now. */
    fun isAccessibilityHiddenFor(packageName: String): Boolean =
        isSignalEnabled(Signal.ACCESSIBILITY) &&
            packageName in appsFor(Signal.ACCESSIBILITY) &&
            isHidden(Signal.ACCESSIBILITY)

    /** Whether [packageName] is the app a hide-then-open is waiting for. */
    fun isOpening(packageName: String): Boolean = openingPackage() == packageName

    /**
     * Hides every signal whose list names [packageName], and takes the hold that keeps them
     * hidden until the platform names the app in front. The first half of a hide-then-open; the
     * caller does the opening.
     */
    fun hideAllFor(packageName: String): Boolean {
        var hidden = false
        Signal.entries.forEach { signal ->
            if (!isSignalEnabled(signal)) return@forEach
            if (packageName !in appsFor(signal)) return@forEach
            if (carriesSession(signal)) return@forEach
            if (runCatching { hide(signal) }.getOrDefault(false)) hidden = true
        }
        openingRef.set(packageName to System.currentTimeMillis())
        return hidden
    }

    /**
     * Restarts [packageName] so it starts again with the hidden values.
     *
     * The app in front has already read the visible settings - it read them while starting,
     * before the watch could see it - and only a new process can read the hidden ones.
     *
     * The order is the whole of this. The old order was hide, then restart through the shell,
     * and it could never work for the transport Shizuku itself runs on: hiding wireless debugging
     * kills adbd, adbd takes the shell with it, and the restart that followed found no shell and
     * was skipped without a word - the app went on with the settings it read first. So the shell
     * does only what must happen while it is alive: it stops the app and opens
     * [HidingLaunchActivity]. That activity is in the foreground, so it may open another app
     * under the platform's background-activity rules, and it writes the settings with this app's
     * own WRITE_SECURE_SETTINGS - no shell needed - before it opens the app again. Whatever
     * happens to the shell after that no longer matters.
     *
     * The same hold [openWithHiding] uses is taken first, so the pass after the kill keeps
     * hiding instead of putting the settings back in the gap before the app is up again.
     */
    fun restartForLaunch(packageName: String): Boolean {
        if (!PACKAGE_NAME.matches(packageName)) {
            Diag.warn(TAG, "not restarting $packageName: not a package name")
            return false
        }
        if (!shellAvailable()) {
            Diag.warn(TAG, "not restarting $packageName: there is no shell to do it with")
            return false
        }

        val launchable = runCatching {
            ShizukuApplication.appContext.packageManager
                .getLaunchIntentForPackage(packageName) != null
        }.getOrDefault(false)
        if (!launchable) {
            Diag.warn(TAG, "not restarting $packageName: it has nothing to launch")
            return false
        }

        openingRef.set(packageName to System.currentTimeMillis())

        // Remembered so the exit this stop leaves behind is not read as the user closing the app.
        // Before the call, so the time cannot be later than the exit record: a stop that took
        // longer than the slack would otherwise have its own exit read as the user's.
        val stopAt = System.currentTimeMillis()
        managerStops.record(packageName, stopAt)
        // No stop, no restart: reopening an app that is still running would only bring the
        // process that already read the settings back to the front. The pass after this one
        // hides for it in the ordinary way. A stop that did not happen leaves no exit, so its
        // record goes too, or it would take the user's own close a moment later.
        if (!PackageTools.forceStop(ShizukuApplication.appContext, packageName)) {
            Diag.warn(TAG, "not restarting $packageName: the force-stop did not succeed")
            managerStops.forget(packageName, stopAt)
            forgetOpening()
            return false
        }

        val self = ShizukuApplication.appContext.packageName
        val trampoline = "$self/${HidingLaunchActivity::class.java.name}"
        val output = runShellCommand(
            "am start -n $trampoline --es ${HidingLaunchActivity.EXTRA_PACKAGE} $packageName"
        )
        // No output is not a failure here: the trampoline may hide the shell's own transport
        // before `am start` has finished answering.
        val started = output == null || !output.contains("Error")

        if (!started) {
            Diag.warn(TAG, "restart of $packageName did not take: $output")
            forgetOpening()
        }
        return started
    }

    /**
     * The stops [restartForLaunch] made in this hiding interval, per app.
     *
     * Per app and not only the last one: a restart of a second listed app in the same interval
     * used to overwrite the first app's stop, and the first app's exit record then read as the
     * user closing it - the settings came back while it was open. Cleared when the interval ends,
     * together with the time it began.
     */
    internal class ManagerStops {
        private val stops = HashMap<String, MutableList<Long>>()

        @Synchronized
        fun record(packageName: String, at: Long) {
            stops.getOrPut(packageName) { mutableListOf() }.add(at)
        }

        /**
         * The exits of [packageName] at [exits] that are not one of our stops, in their order.
         *
         * Each recorded stop accounts for one exit at most, the closest within the slack: a stop
         * leaves exactly one exit record behind, so any other exit near it - the user closing the
         * reopened app a moment later - is still the user's.
         */
        @Synchronized
        fun userExits(packageName: String, exits: List<Long>): List<Long> {
            val unmatched = exits.toMutableList()
            stops[packageName].orEmpty().sorted().forEach { stop ->
                unmatched
                    .filter { kotlin.math.abs(it - stop) <= FORCED_STOP_SLACK_MS }
                    .minByOrNull { kotlin.math.abs(it - stop) }
                    ?.let { unmatched.remove(it) }
            }
            return unmatched
        }

        /**
         * The latest user exit of [packageName] at or after [sinceMillis], or null.
         *
         * Matched against our stops before the time filter, not after: a restart stops the app
         * before the trampoline hides anything, so its exit comes before the hide began. Filtered
         * out first, it was never matched, and the stop left over took the user's own close.
         */
        @Synchronized
        fun latestUserExit(packageName: String, exits: List<Long>, sinceMillis: Long): Long? =
            userExits(packageName, exits).filter { it >= sinceMillis }.maxOrNull()

        /** Drops a stop recorded at [at] that did not happen, so it cannot take a user's exit. */
        @Synchronized
        fun forget(packageName: String, at: Long) {
            stops[packageName]?.remove(at)
        }

        @Synchronized
        fun clear() = stops.clear()
    }

    private val managerStops = ManagerStops()

    /** How far either side of a stop of ours an exit record is taken to be that stop. */
    private const val FORCED_STOP_SLACK_MS = 3_000L

    private val PACKAGE_NAME = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+""")

    /**
     * The app a hide-then-open is waiting for, and when it was asked for.
     *
     * Atomic, because it is written from the launch activity's thread and the UI while the watch,
     * the watchdog and the starter read it: a hold is only ever let go of by comparing it with the
     * one that was read, so a newer hold written in between is never lost with it.
     */
    private val openingRef = AtomicReference<Pair<String, Long>?>(null)

    /** How long an app may take to appear before the hold lets go. */
    private const val OPENING_GRACE_MS = 15_000L

    /** The live hold - the app and when it was taken - or null once it has run out. */
    private fun openingHold(): Pair<String, Long>? {
        while (true) {
            val hold = openingRef.get() ?: return null
            if (System.currentTimeMillis() - hold.second <= OPENING_GRACE_MS) return hold
            // Only the hold that ran out; a newer one written meanwhile is read again.
            if (openingRef.compareAndSet(hold, null)) return null
        }
    }

    /** Lets go of [hold], and only of it. */
    private fun releaseOpening(hold: Pair<String, Long>) {
        openingRef.compareAndSet(hold, null)
    }

    private fun openingPackage(): String? = openingHold()?.first

    /**
     * The app a hide-then-open is holding the settings hidden for, or null.
     *
     * Read by whatever would start the server: through the gap between the hide and the next
     * pass of the watch, this hold is the only record that a debugging toggle is being held off.
     */
    fun pendingOpening(): String? = openingPackage()

    private fun forgetOpening() {
        openingRef.set(null)
    }

    fun hide(signal: Signal): Boolean {
        // When the hiding started, which is what the exit records are compared against: an app
        // closed before this was hidden is not news. Set before the VPN branch returns, so an app
        // hidden only for VPN still gives the grace a session timestamp to measure a user-close
        // against - without one the close is never seen and the VPN stays down until the deadline.
        // This wall-clock stamp is separate from the grace's monotonic elapsedRealtime deadline.
        if (hiddenSince() == 0L) {
            ShizukuSettings.getPreferences().edit()
                .putLong(PREF_HIDDEN_SINCE, System.currentTimeMillis())
                .apply()
        }

        if (signal == Signal.VPN) return takeVpnDown()
        if (isHidden(signal)) return true

        val saved = originals(signal)
        signal.keys.forEach { key ->
            // A redacted read cannot say what the switch was, so it is not recorded at all:
            // restoring a redacted zero as if it were the truth is what would leave the toggle
            // off afterwards.
            if (isRedacted(key)) return@forEach
            if (!saved.containsKey(key.id)) {
                val current = readKey(key)
                // What the setting says now is only an original if it is not already the lie.
                if (trustworthy(key, current)) saved[key.id] = current
            }
        }
        writeOriginals(signal, saved)

        var applied = true
        signal.keys.forEach { key ->
            if (!writeKey(key, key.hidden)) {
                Diag.warn(TAG, "hiding ${signal.name} would not take: ${key.id}")
                applied = false
            } else if (isRedacted(key)) {
                markHidden(key, true)
            }
        }
        return applied
    }

    /**
     * Puts [signal] back the way it was found.
     *
     * A key that will not go back keeps its recorded value, so that a restore that did not take
     * is offered again rather than forgotten along with the value that would have put it back.
     */
    fun restore(signal: Signal): Boolean {
        if (signal == Signal.VPN) return bringVpnBack()

        val saved = originals(signal)
        var applied = true

        signal.keys.forEach { key ->
            if (!saved.containsKey(key.id)) {
                // A redacted key is never recorded, so the marker is the only record that it was
                // hidden. Put the switch back into view rather than leaving it off for good.
                if (isRedacted(key) && key.id in hiddenKeys()) {
                    val visible = key.visible
                    if (visible == null || !writeKey(key, visible)) {
                        Diag.warn(TAG, "bringing ${key.id} back would not take")
                        applied = false
                    } else {
                        markHidden(key, false)
                    }
                }
                return@forEach
            }

            val value = saved.remove(key.id)
            // A stored value for a redacted key cannot be what the switch was, so the value that
            // brings it back is used instead of replaying a redacted zero.
            val restoreTo = if (isRedacted(key)) key.visible else value

            if (restoreTo == null) {
                if (isRedacted(key)) return@forEach
                if (!deleteKey(key)) {
                    Diag.warn(TAG, "restoring ${key.id} would not take")
                    applied = false
                    saved[key.id] = value
                } else {
                    markHidden(key, false)
                }
                return@forEach
            }

            if (!isRedacted(key) && !trustworthy(key, value)) {
                // Nothing is written: putting the lie back is not a restore, and the value the
                // setting really had was never recorded, so there is nothing to put back.
                Diag.warn(TAG, "not restoring ${key.id}: the remembered value is the hidden one")
                return@forEach
            }

            if (!writeKey(key, restoreTo)) {
                Diag.warn(TAG, "restoring ${key.id} would not take")
                applied = false
                saved[key.id] = value
            } else {
                markHidden(key, false)
            }
        }

        writeOriginals(signal, saved)
        return applied
    }

    /** Puts everything back, which is what anything that stops hiding does. */
    fun restoreAll(): Boolean = Signal.entries.fold(true) { all, signal -> restore(signal) && all }

    /**
     * Puts a signal back only when this app recorded hiding it.
     *
     * Never writes a default visible value for an unrecorded off setting: that overwrote
     * "Disable Developer options" and any debugging switch the user turned off themselves.
     */
    private fun putBack(signal: Signal) {
        if (hasRecord(signal)) restore(signal)
    }

    /**
     * Whether a remembered value can be trusted as an original.
     *
     * A value equal to the hidden one is the lie itself rather than what the setting used to be:
     * the only way to remember it is to read the setting while it was already hidden, which is
     * what a read that failed part way through a hide used to look like. Writing that back is how
     * a device ends up with a setting that is neither what it had nor what was asked of it -
     * measured, once, on the private DNS mode, which came back empty and had to be put right by
     * hand.
     */
    private fun trustworthy(key: SettingKey, value: String?): Boolean = value != key.hidden

    /** Whether this app holds a record (saved originals, VPN client, or redacted marker) for [signal]. */
    private fun hasRecord(signal: Signal): Boolean = when (signal) {
        Signal.VPN -> rememberedVpnClient() != null
        else -> originals(signal).isNotEmpty() || run {
            val hidden = hiddenKeys()
            signal.keys.any { isRedacted(it) && it.id in hidden }
        }
    }

    /** Whether a signal is hidden, or a record says it is being hidden right now. */
    fun isHeld(signal: Signal): Boolean = hasRecord(signal) || isHidden(signal)

    // ---- the tunnel --------------------------------------------------------------

    private const val PREF_VPN_CLIENT = "hiding_vpn_client"
    private const val PREF_VPN_CHOSEN = "hiding_vpn_chosen"

    /**
     * Whether a VPN is up, asked of the platform rather than the shell.
     *
     * In-process and free: the tunnel is a network, and a network is something any app holding
     * ACCESS_NETWORK_STATE can see. That is what makes "back to what it was" possible at all -
     * an app that only knows how to force-stop a client can turn a VPN on that was never on.
     */
    fun vpnUp(): Boolean = runCatching {
        val manager = connectivity() ?: return false
        manager.allNetworks
            .mapNotNull { manager.getNetworkCapabilities(it) }
            .any { it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }
    }.getOrDefault(false)

    private fun connectivity(): ConnectivityManager? =
        ShizukuApplication.application.getSystemService(ConnectivityManager::class.java)

    /**
     * The apps that could be holding a tunnel, which is every app declaring a VpnService.
     *
     * Asked of the package manager rather than guessed from the network: a VPN network does not
     * name its owner in anything a normal app may read, and the field that does is hidden API.
     * VpnService answers to an intent action, so the clients are exactly the packages that
     * declare one - in-process, no permission, and needing the `<queries>` entry in the manifest
     * that package visibility demands.
     */
    fun vpnCandidates(): List<String> = runCatching {
        val manager = ShizukuApplication.application.packageManager
        manager.queryIntentServices(Intent("android.net.VpnService"), 0)
            .map { it.serviceInfo.packageName }
            .distinct()
    }.getOrDefault(emptyList())

    /**
     * The client to act on: the one chosen, or the only one there is.
     *
     * More than one candidate and no choice made means this refuses rather than guesses, because
     * stopping the wrong client is a tunnel taken down that can never be put back - the client
     * that was running is the only thing that knows how to bring it back.
     */
    private fun vpnClientPackage(): String? {
        chosenVpnClient()?.let { return it }

        val candidates = vpnCandidates()
        if (candidates.size == 1) return candidates.first()

        // Deliberately not "the first known client": a known name is not the same as the client
        // behind the tunnel, and stopping one while starting another would leave the device
        // without the VPN it had and with one it did not ask for.

        Diag.warn(TAG, "a VPN is up and ${candidates.size} clients could hold it: $candidates")
        return null
    }

    fun chosenVpnClient(): String? =
        ShizukuSettings.getPreferences().getString(PREF_VPN_CHOSEN, null)

    /** Set once a choice has been made, so a second client cannot be acted on by accident. */
    fun chooseVpnClient(packageName: String) {
        ShizukuSettings.getPreferences().edit().putString(PREF_VPN_CHOSEN, packageName).apply()
    }

    private fun rememberedVpnClient(): String? =
        ShizukuSettings.getPreferences().getString(PREF_VPN_CLIENT, null)

    private fun rememberVpnClient(packageName: String) {
        ShizukuSettings.getPreferences().edit().putString(PREF_VPN_CLIENT, packageName).apply()
    }

    private fun forgetVpnClient() {
        ShizukuSettings.getPreferences().edit().remove(PREF_VPN_CLIENT).apply()
    }

    /** Hidden means: this app took a tunnel down, and it is still down. */
    private fun vpnTakenDown(): Boolean = rememberedVpnClient() != null && !vpnUp()

    /**
     * Takes the tunnel down by stopping the client that owns it.
     *
     * Nothing to do when no VPN is up: the device is not on a tunnel and this app did not take
     * one away, so there is nothing to remember and nothing to put back later.
     */
    fun takeVpnDown(): Boolean {
        if (!vpnUp()) {
            forgetVpnClient()
            return true
        }

        val client = vpnClientPackage()
        if (client == null) {
            Diag.warn(TAG, "a VPN is up and the client behind it was not identified")
            return false
        }

        rememberVpnClient(client)
        runShellCommand("am force-stop $client")
        // Asked, not assumed: the tunnel is gone when the platform says there is no VPN network.
        return !vpnUp()
    }

    /**
     * Asks the same client for the tunnel back, and only if this app took it away.
     *
     * Five clients are known by the commands that start their tunnels, taken from what VPNOnOff
     * sends: a client whose own start action is known is asked directly, and anything else is
     * relaunched and left to reconnect on its own - which some do and some do not, so the record
     * is dropped either way rather than claiming a tunnel that may not be there.
     */
    private fun bringVpnBack(): Boolean {
        val client = rememberedVpnClient() ?: return true

        // Somebody else already brought it back, or it never really went down.
        if (vpnUp()) {
            forgetVpnClient()
            return true
        }

        if (!shellAvailable()) return false

        val command = VPN_START[client]
            ?: "monkey -p $client -c android.intent.category.LAUNCHER 1"
        Diag.info(TAG, "asking $client for the tunnel back")
        runShellCommand(command)
        forgetVpnClient()
        return true
    }

    private val VPN_START = mapOf(
        "com.github.metacubex.clash.meta" to
            "am start -a com.github.metacubex.clash.meta.action.START_CLASH " +
            "-n com.github.metacubex.clash.meta/com.github.kr328.clash.ExternalControlActivity " +
            "--activity-multiple-task --activity-no-history --activity-no-animation " +
            "--activity-exclude-from-recents",
        "com.appshub.bettbox" to
            "am start -a com.appshub.bettbox.action.START " +
            "-n com.appshub.bettbox/com.appshub.bettbox.TempActivity " +
            "--activity-multiple-task --activity-no-history --activity-no-animation " +
            "--activity-exclude-from-recents",
        "com.follow.clash" to
            "am start -a com.follow.clash.action.START -n com.follow.clash/.TempActivity " +
            "--activity-multiple-task --activity-no-history --activity-no-animation " +
            "--activity-exclude-from-recents",
        "com.getsurfboard" to
            "am start -a android.intent.action.VIEW -d surfboard:///start -p com.getsurfboard",
        "com.nebula.clashmi" to
            "cmd deviceidle tempwhitelist -d 10000 com.nebula.clashmi >/dev/null 2>&1; " +
            "am broadcast --user current --receiver-foreground --include-stopped-packages " +
            "-a com.nebula.clashmi.action.CONNECT " +
            "-n com.nebula.clashmi/com.nebula.clashmi.AutomationCommandReceiver"
    )

    private fun originals(signal: Signal): MutableMap<String, String?> =
        ShizukuSettings.getPreferences()
            .getStringSet(originalsPref(signal), emptySet())
            .orEmpty()
            .associate { entry ->
                val split = entry.indexOf('=')
                // No `=` at all is a key that was not set, which is not the same as one that was
                // set to nothing.
                if (split < 0) entry to null else entry.substring(0, split) to entry.substring(split + 1)
            }
            .toMutableMap()

    private fun writeOriginals(signal: Signal, saved: Map<String, String?>) {
        val entries = saved.entries.map { (id, value) -> if (value == null) id else "$id=$value" }
        ShizukuSettings.getPreferences().edit()
            .putStringSet(originalsPref(signal), entries.toSet())
            .apply()
    }

    private fun writeKey(key: SettingKey, value: String): Boolean = runCatching {
        val put = when (key.namespace) {
            "global" -> Settings.Global.putString(resolver, key.name, value)
            "secure" -> Settings.Secure.putString(resolver, key.name, value)
            else -> false
        }
        when {
            !put -> false
            // Android 17 will not read a redacted debug switch back, so the accepted write is the
            // only evidence there is; a read there answers 0 whatever was written.
            isRedacted(key) -> true
            // Read back, always: a write the provider accepted is not the same as a setting the
            // platform is using, and the switches have to be able to say which happened.
            else -> readKey(key) == value
        }
    }.getOrDefault(false)

    /**
     * Removes a key rather than setting it to nothing, which is the only way back to a key that
     * was never there: an empty string is a value somebody chose.
     */
    private fun deleteKey(key: SettingKey): Boolean = runCatching {
        val put = when (key.namespace) {
            "global" -> Settings.Global.putString(resolver, key.name, null)
            "secure" -> Settings.Secure.putString(resolver, key.name, null)
            else -> false
        }
        when {
            !put -> false
            isRedacted(key) -> true
            else -> readKey(key) == null
        }
    }.getOrDefault(false)
}
