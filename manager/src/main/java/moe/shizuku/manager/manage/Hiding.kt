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
import moe.shizuku.manager.accessibility.canonicalAccessibilityId
import moe.shizuku.manager.utils.amReportedError
import moe.shizuku.manager.utils.runShellCommand
import rikka.shizuku.Shizuku
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.ShizukuSystemApis
import moe.shizuku.manager.utils.UserHandleCompat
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
    private const val PREF_RESTORE_DELAY = "hiding_restore_delay_seconds"

    const val ACTION_RESTORE_HIDING = "moe.shizuku.manager.action.RESTORE_HIDING"
    const val ACTION_RESUME_HIDING = "moe.shizuku.manager.action.RESUME_HIDING"

    private fun originalsPref(signal: Signal, userId: Int) =
        // The owner keeps the old name, so a record written before this change is still found.
        if (userId == UserHandleCompat.myUserId()) "$PREF_PREFIX_ORIGINALS${signal.name}"
        else "${PREF_PREFIX_ORIGINALS}${signal.name}_$userId"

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
    fun readKey(key: SettingKey, userId: Int = UserHandleCompat.myUserId()): String? =
        if (userId == UserHandleCompat.myUserId()) {
            runCatching { resolver.getString(key.namespace, key.name) }.getOrNull()
        } else {
            readKeyAsShell(key, userId).getOrNull()
        }

    /**
     * The same read for a value that is about to be recorded or trusted, where a read that failed
     * must not look like a key that was never set: recorded as that, it has the restore delete it.
     */
    private fun readKeyOrFail(key: SettingKey, userId: Int): Result<String?> =
        if (userId == UserHandleCompat.myUserId()) {
            runCatching { resolver.getString(key.namespace, key.name) }
        } else {
            readKeyAsShell(key, userId)
        }

    /**
     * One key read under another user, through the shell.
     *
     * The app's own resolver reads its own user; a work profile's secure settings are not its
     * to read. `settings get` prints `null` for a key that is not there and nothing for one that
     * is empty, and the two are told apart here because an emptied accessibility list is a
     * value this app wrote and has to be able to put back. No answer at all is a failure.
     */
    private fun readKeyAsShell(key: SettingKey, userId: Int): Result<String?> = parseShellRead(
        runShellCommand(
            "v=\$(settings --user $userId get ${key.namespace} ${key.name}) || exit 1; " +
                "if [ \"\$v\" = null ]; then echo __NULL__; " +
                "elif [ -z \"\$v\" ]; then echo __EMPTY__; else printf '%s' \"\$v\"; fi"
        )
    )

    internal fun parseShellRead(output: String?): Result<String?> = when (output) {
        null -> Result.failure(IllegalStateException("The shell did not answer"))
        "__NULL__" -> Result.success(null)
        "__EMPTY__" -> Result.success("")
        else -> Result.success(output)
    }

    /**
     * The user whose record and settings [signal] lives under.
     *
     * A signal made of global settings is the device's, whichever copy of an app it is hidden for:
     * it is read and written from this process and recorded once. Going through the shell for a
     * work copy made the restore depend on the very connection the hide can cut.
     */
    internal fun settingsUser(
        signal: Signal,
        userId: Int,
        myUserId: Int = UserHandleCompat.myUserId()
    ): Int = if (signal.keys.all { it.namespace == "global" }) myUserId else userId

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
    fun isHidden(signal: Signal, userId: Int = UserHandleCompat.myUserId()): Boolean {
        if (signal == Signal.VPN) return vpnTakenDown()
        val user = settingsUser(signal, userId)
        return signal.keys.all { key ->
            if (isRedacted(key, user)) key.id in hiddenKeys(user)
            else readKey(key, user) == key.hidden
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

    /** Only the owner's read is redacted: the shell reads another user's value in full. */
    private fun isRedacted(key: SettingKey, userId: Int): Boolean =
        userId == UserHandleCompat.myUserId() && isRedacted(key)

    private fun hiddenKeysPref(userId: Int) =
        if (userId == UserHandleCompat.myUserId()) PREF_HIDDEN_KEYS
        else "${PREF_HIDDEN_KEYS}_$userId"

    private fun hiddenKeys(userId: Int = UserHandleCompat.myUserId()): Set<String> =
        ShizukuSettings.getPreferences()
            .getStringSet(hiddenKeysPref(userId), emptySet()).orEmpty().toSet()

    /** Remembers a redacted key this app wrote hidden, or forgets one it has put back. */
    private fun markHidden(key: SettingKey, hidden: Boolean, userId: Int) {
        val keys = hiddenKeys(userId).toMutableSet()
        if (hidden) keys.add(key.id) else keys.remove(key.id)
        ShizukuSettings.getPreferences().edit()
            .putStringSet(hiddenKeysPref(userId), keys).apply()
    }

    /** The apps this signal is hidden for. */
    fun appsFor(signal: Signal): Set<String> =
        // Stored as keys: a bare name is an owner key from before this app kept the user, which
        // [FirewallKey.of] also writes bare, so old lists need no migration.
        ShizukuSettings.getPreferences()
            .getStringSet(appsPref(signal), emptySet()).orEmpty().toSet()

    /** When the settings were first hidden for the app in front, or 0 when nothing is hidden. */
    private fun hiddenSince(): Long =
        ShizukuSettings.getPreferences().getLong(PREF_HIDDEN_SINCE, 0L)

    private fun forgetHiddenSince() {
        ShizukuSettings.getPreferences().edit().remove(PREF_HIDDEN_SINCE).apply()
    }

    /**
     * When the user last closed this copy of the app since [sinceMillis], or null.
     *
     * Needs DUMP, which is one of the two grants the hiding screens set up: without it the
     * platform answers only about this app, and the answer here is quietly empty rather than
     * wrong.
     */
    private fun userCloseSince(key: String, sinceMillis: Long): Long? {
        if (sinceMillis == 0L) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null

        return runCatching {
            val manager = ShizukuApplication.application
                .getSystemService(ActivityManager::class.java) ?: return null
            val packageName = FirewallKey.packageOf(key)
            val exits = manager.getHistoricalProcessExitReasons(packageName, 0, EXIT_RECORDS)
                .filter { info ->
                    info.reason == ApplicationExitInfo.REASON_USER_REQUESTED &&
                        FirewallKey.fromUid(info.packageUid, packageName) == key
                }
                .map { it.timestamp }
            // A force-stop is recorded as the user's request, and the one a restart makes is not
            // the user leaving - but only that one exit is ours.
            managerStops.latestUserExit(key, exits, sinceMillis)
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

    fun restoreDelaySeconds(): Int = RestoreDelay.seconds(
        ShizukuSettings.getPreferences().getInt(PREF_RESTORE_DELAY, RestoreDelay.DEFAULT_SECONDS)
    )

    fun setRestoreDelaySeconds(seconds: Int) {
        ShizukuSettings.getPreferences().edit()
            .putInt(PREF_RESTORE_DELAY, RestoreDelay.seconds(seconds)).apply()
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
    fun foregroundPackage(onUnavailable: (String?) -> String? = { it }): String? {
        if (!hasUsageAccess()) return foregroundFromShell()
        if (!hasOtherUser()) return foregroundFromUsage(onUnavailable)

        // Usage events are answered for this app's user only. With a work profile, an app in
        // that profile can be in front while the events name nothing, so the shell is asked:
        // its line names both the package and the user. A failed read falls back to the events.
        return foregroundFromShell() ?: foregroundFromUsage(onUnavailable)
    }

    /** Whether another Android user, such as a work profile, holds apps. */
    private fun hasOtherUser(): Boolean =
        ShizukuSystemApis.getUsers().any { it.id != UserHandleCompat.myUserId() }

    /** The Android user of the app in front, as far as the last read could tell. */
    fun foregroundUser(): Int = cachedForegroundUser ?: UserHandleCompat.myUserId()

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
    @Volatile
    private var cachedForeground: String? = null
    // The user the cached foreground belongs to. Usage events are the calling user's; the
    // shell's activity line names the user, which is what a work profile app needs.
    @Volatile
    private var cachedForegroundUser: Int? = null

    /**
     * When the app the last foreground read named was resumed, or null when that read was live
     * and has no event behind it (the shell's answer, or nothing in front).
     */
    @Volatile
    private var foregroundResumedAt: Long? = null

    private const val EVENT_SETTLE_MILLIS = 5_000L

    private fun foregroundFromUsage(onUnavailable: (String?) -> String?): String? {
        val manager = ShizukuApplication.application
            .getSystemService(UsageStatsManager::class.java) ?: return onUnavailable(cachedForeground)

        val now = System.currentTimeMillis()
        // Ten minutes back the first time, only the unsettled window after that.
        val since = if (settledUntil == 0L) now - FIRST_LOOK_BACK_MILLIS else settledUntil
        val events = runCatching { manager.queryEvents(since, now) }.getOrNull()
            ?: return onUnavailable(cachedForeground)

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
        // Usage events are answered for the user this app runs as, so that is the user they
        // describe.
        cachedForegroundUser = UserHandleCompat.myUserId()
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
        cachedForegroundUser = FOREGROUND_USER.find(line)?.groupValues?.get(1)?.toIntOrNull()
        return FOREGROUND.find(line)?.groupValues?.get(1)
    }

    private const val FIRST_LOOK_BACK_MILLIS = 10 * 60 * 1000L

    private val FOREGROUND = Regex("""\bu\d+\s+([A-Za-z0-9_.]+)/""")
    private val FOREGROUND_USER = Regex("""\bu(\d+)\s+""")

    private val restoreDelay = RestoreDelay()

    /** The receiver and the watch must not race a restore against a pass that starts a wait. */
    @Synchronized
    fun reconcile(
        foregroundKey: String? = foregroundPackage { null }?.let { FirewallKey.of(foregroundUser(), it) },
        restart: (String) -> Boolean = { false }
    ): String? {
        if (isPaused()) {
            restoreAll()
            return null
        }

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
        if (hold != null && openingSeen(hold.first, hold.second, foregroundKey, foregroundResumedAt)) {
            releaseOpening(hold)
        }
        val opening = openingKey()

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
        if (closed != null && foregroundKey == closed.first &&
            openedAgainSinceClose(closed.first, closed, foregroundResumedAt)
        ) {
            closedApp = null
        }
        val previous = restoreDelay.key
        val since = hiddenSince()
        val closedAt = previous?.let { userCloseSince(it, since) }
        val inFront = opening ?: foregroundKey?.takeIf { key ->
            val exit = if (key == previous) closedAt else userCloseSince(key, since)
            exit == null && mayActFor(key)
        }
        val rules = Signal.entries.filter { inFront != null && appliesTo(it, inFront) }
        val appliedBefore = restoreDelay.applied
        val action = restoreDelay.advance(
            foreground = inFront,
            listed = rules.isNotEmpty(),
            delaySeconds = restoreDelaySeconds(),
            now = SystemClock.elapsedRealtime()
        ) { signal ->
            previous != null && closedAt == null && hold == null && stillApplied(previous, signal)
        }
        if (action == RestoreDelay.Action.WAIT) {
            // A partial write can leave a saved original without a working hide.
            Signal.entries.filterNot { it in restoreDelay.applied }.forEach(::putBack)
            return previous?.let(FirewallKey::packageOf)
        }

        if (action == RestoreDelay.Action.RESTORE && previous != null) {
            if (closedAt != null) {
                closedApp = previous to closedAt
                userClose = closedApp
            }
            Diag.info(
                TAG,
                "stopped hiding for $previous: foreground=${foregroundKey ?: "nothing"}, " +
                    "opening=${opening ?: "none"}, closedByUser=${closedAt != null}"
            )
            // An ordinary exit still uses the per-signal putBack below. Before a new entry,
            // release only settings that cannot carry over to the next app's rules. A return
            // on or after the deadline starts fresh even if no poll saw the expiry earlier.
            if (hold == null && inFront != null && rules.isNotEmpty()) {
                val sameUser = FirewallKey.userIdOf(previous) == FirewallKey.userIdOf(inFront)
                val keep = if (sameUser && previous != inFront) rules else emptyList()
                restoreApplied(previous, appliedBefore - keep)
                if (previous == inFront) {
                    forgetHiddenSince()
                    managerStops.clear()
                }
            }
        }

        // Restart needs the shell before any new writes. A short return is still the same entry.
        if (action.allowsRestart && hold == null && inFront != null &&
            rules.isNotEmpty() && restart(inFront)
        ) return null

        val applied = mutableSetOf<Signal>()
        Signal.entries.forEach { signal ->
            if (inFront != null && signal in rules) {
                val userId = FirewallKey.userIdOf(inFront)
                if (!isHidden(signal, userId)) hide(signal, userId)
                // Only a signal that is really hidden names the app, so the notification says
                // what is true rather than what was asked for.
                if (isHidden(signal, userId)) {
                    hidingFor = inFront
                    // Already-off settings have no original to restore. A launch that has not
                    // reached the foreground yet has its own, separate opening hold.
                    if (opening == null && hasRecord(signal, userId)) applied.add(signal)
                }
            } else {
                // Only signals this app hid are put back; a setting that is already off with no
                // record belongs to the user or to another setting such as "Disable Developer
                // options" and must be left alone.
                putBack(signal)
            }
        }

        // VPN-only rules have no setting write to start the user-close interval.
        if (Signal.VPN in applied) rememberHiddenSince()
        restoreDelay.record(hidingFor, applied)
        if (hidingFor == null) {
            forgetHiddenSince()
            managerStops.clear()
        }
        return hidingFor?.let(FirewallKey::packageOf)
    }

    /** Waiting may only keep existing writes. It never applies a rule in the background. */
    private fun stillApplied(key: String, signal: Signal): Boolean {
        val userId = FirewallKey.userIdOf(key)
        return appliesTo(signal, key) && hasRecord(signal, userId) && isHidden(signal, userId)
    }

    internal fun waitingToRestore(): Boolean = restoreDelay.waiting

    private fun restoreApplied(key: String, signals: Set<Signal>) {
        val userId = FirewallKey.userIdOf(key)
        signals.forEach { signal ->
            if (hasRecord(signal, userId)) restore(signal, userId)
        }
    }

    @Synchronized
    internal fun finishWatch() {
        restoreDelay.finish(opening = openingKey() != null) { key, pending ->
            restoreApplied(key, pending)
            forgetHiddenSince()
            managerStops.clear()
        }
    }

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
     * the hold was taken at [openingAt]. Both are keys, so a work copy is not mistaken for the
     * owner's app of the same name.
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
     *
     * Which toggle that is comes from the transport the start actually used, not from the method
     * that was asked for: a wireless start in TCP mode reaches adbd over the classic port, and
     * that port rides on USB debugging. A start without Wi-Fi follows the same rule for the
     * transport it recorded; only when no transport was recorded are both toggles refused, since
     * either could be the one carrying the server.
     *
     * Usage access lifts this for this app's own user only. [otherUser] is an app of another one,
     * such as a work profile: usage events do not name it and only the shell can open it, so
     * without the server nothing would see it close or be able to reopen it.
     */
    fun carriesSession(signal: Signal, otherUser: Boolean = false): Boolean =
        (otherUser || !hasUsageAccess()) && carriesSignal(
            signal,
            runningStartMethod(),
            ShizukuSettings.getLastAdbTransport()
        )

    private fun carriesSessionFor(signal: Signal, key: String): Boolean =
        carriesSession(signal, FirewallKey.userIdOf(key) != UserHandleCompat.myUserId())

    /**
     * The transport rule behind [carriesSession], split out so it can be decided without a device.
     *
     * [method] is how the running server was started and [transport] is the transport its start
     * recorded. A method that did not come over ADB has no toggle to protect. An unknown
     * transport falls back to the method's own toggle, or to both toggles for a start without
     * Wi-Fi, so an older record cannot turn the guard off.
     */
    internal fun carriesSignal(signal: Signal, method: Int, transport: Int): Boolean {
        if (signal != Signal.USB_DEBUGGING && signal != Signal.WIRELESS_DEBUGGING) return false
        if (method != ShizukuSettings.StartMethod.USB &&
            method != ShizukuSettings.StartMethod.WIRELESS &&
            method != ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
        ) {
            return false
        }
        // A start without Wi-Fi can use either port: the classic one on Android 17, the
        // wireless one on older platforms. The running server only needs the toggle behind
        // the port it actually used, so the recorded transport decides. With no record, both
        // are refused because either one could be the one carrying the server.
        if (method == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK) {
            return when (transport) {
                ShizukuSettings.ADB_TRANSPORT_TCP -> signal == Signal.USB_DEBUGGING
                ShizukuSettings.ADB_TRANSPORT_TLS -> signal == Signal.WIRELESS_DEBUGGING
                else -> true
            }
        }

        val onClassicPort = when (transport) {
            ShizukuSettings.ADB_TRANSPORT_TCP -> true
            ShizukuSettings.ADB_TRANSPORT_TLS -> false
            // No start of ours recorded a transport: judge it by the method it used.
            else -> method == ShizukuSettings.StartMethod.USB
        }
        return signal == if (onClassicPort) Signal.USB_DEBUGGING else Signal.WIRELESS_DEBUGGING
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
    fun setOnList(signal: Signal, key: String, listed: Boolean): Boolean {
        val apps = appsFor(signal).toMutableSet()
        if (listed) apps.add(key) else apps.remove(key)
        ShizukuSettings.getPreferences().edit().putStringSet(appsPref(signal), apps).apply()
        // Changing a list is asking for the rule to run, so it also ends a suspension.
        setPaused(false)
        return appsFor(signal).contains(key) == listed
    }

    /** Takes an app off every list, which is what the notification's Restore does. */
    fun unlist(key: String): Boolean {
        var changed = false
        Signal.entries.forEach { signal ->
            if (setOnList(signal, key, false)) changed = true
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
    @Synchronized
    fun openWithHiding(signal: Signal, key: String): Boolean {
        val userId = FirewallKey.userIdOf(key)
        if (carriesSessionFor(signal, key)) return false
        val hidden = hide(signal, userId)

        if (!launchable(key)) {
            // No way to open it: the hiding was asked for and stays, but nothing is coming for the
            // hold to wait on.
            forgetOpening()
            return hidden
        }

        openingRef.set(key to System.currentTimeMillis())
        if (!launch(key)) {
            Diag.warn(TAG, "could not open $key with its settings hidden")
            forgetOpening()
        }
        return hidden
    }

    /** Whether the app has something to open, asked for its own user. */
    private fun launchable(key: String): Boolean {
        val packageName = FirewallKey.packageOf(key)
        val userId = FirewallKey.userIdOf(key)
        if (userId == UserHandleCompat.myUserId()) {
            return runCatching {
                ShizukuApplication.appContext.packageManager
                    .getLaunchIntentForPackage(packageName) != null
            }.getOrDefault(false)
        }
        return resolveComponent(packageName, userId) != null
    }

    /** The activity `am start` would name for a package under [userId], or null. */
    private fun resolveComponent(packageName: String, userId: Int): String? {
        // Part of a command, and it comes from a list that a backup can have written.
        if (!PACKAGE_NAME.matches(packageName)) return null
        val out = runShellCommand(
            "cmd package resolve-activity --brief --user $userId $packageName"
        ) ?: return null
        return out.lineSequence().map { it.trim() }.lastOrNull { it.contains('/') && '\'' !in it }
    }

    /**
     * Opens a key, for the user it belongs to.
     *
     * The owner is opened directly, through the package manager, which is what the launch
     * activity needs to be able to do. Another user's copy is opened by the shell with
     * `am start --user`, which is also the only way to name it.
     */
    fun launch(key: String): Boolean {
        val packageName = FirewallKey.packageOf(key)
        val userId = FirewallKey.userIdOf(key)
        if (userId == UserHandleCompat.myUserId()) {
            val intent = ShizukuApplication.appContext.packageManager
                .getLaunchIntentForPackage(packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ?: return false
            return runCatching { ShizukuApplication.appContext.startActivity(intent) }
                .onFailure { Diag.warn(TAG, "could not open $packageName", it) }
                .isSuccess
        }

        if (!PACKAGE_NAME.matches(packageName)) return false
        val component = resolveComponent(packageName, userId)
        val command = if (component != null) {
            // Quoted: the name of a nested class has a $ in it, which the shell would expand.
            "am start --user $userId -n '$component'"
        } else {
            // No component named: let am resolve the launcher activity itself. `-p` is the
            // package filter, and this form is the one am documents.
            "am start --user $userId -a android.intent.action.MAIN " +
                "-c android.intent.category.LAUNCHER -p $packageName"
        }
        // `set -e` keeps the marker off a start that failed, and am prints Error on the ones
        // it answers anyway.
        val out = runShellCommand("set -e; $command; echo hiding-opened") ?: return false
        return out.contains("hiding-opened") && !amReportedError(out)
    }

    /**
     * Whether [packageName] is on a list that is switched on and that the watch will apply.
     *
     * What decides whether an app opened from the launcher is worth restarting: an app no list
     * applies to has nothing to read again.
     */
    fun isListed(key: String): Boolean = Signal.entries.any { appliesTo(it, key) }

    private fun appliesTo(signal: Signal, key: String): Boolean =
        isSignalEnabled(signal) && key in appsFor(signal) && !carriesSessionFor(signal, key)

    /** Whether the accessibility list names [key] and is hidden for its user now. */
    fun isAccessibilityHiddenFor(key: String): Boolean =
        isSignalEnabled(Signal.ACCESSIBILITY) &&
            key in appsFor(Signal.ACCESSIBILITY) &&
            isHidden(Signal.ACCESSIBILITY, FirewallKey.userIdOf(key))

    /** Whether the app named by [packageName] is the one a hide-then-open is waiting for. */
    fun isOpening(packageName: String): Boolean = openingPackage() == packageName

    /** Whether this exact copy is the one a hide-then-open is waiting for. */
    fun isOpeningKey(key: String): Boolean = openingKey() == key

    /**
     * Hides every signal whose list names [packageName], and takes the hold that keeps them
     * hidden until the platform names the app in front. The first half of a hide-then-open; the
     * caller does the opening.
     */
    @Synchronized
    fun hideAllFor(key: String): Boolean {
        val userId = FirewallKey.userIdOf(key)
        var hidden = false
        Signal.entries.forEach { signal ->
            if (!isSignalEnabled(signal)) return@forEach
            if (key !in appsFor(signal)) return@forEach
            if (carriesSessionFor(signal, key)) return@forEach
            if (runCatching { hide(signal, userId) }.getOrDefault(false)) hidden = true
        }
        openingRef.set(key to System.currentTimeMillis())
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
    fun restartForLaunch(key: String): Boolean {
        val packageName = FirewallKey.packageOf(key)
        val userId = FirewallKey.userIdOf(key)
        if (!PACKAGE_NAME.matches(packageName)) {
            Diag.warn(TAG, "not restarting $packageName: not a package name")
            return false
        }
        if (!shellAvailable()) {
            Diag.warn(TAG, "not restarting $packageName: there is no shell to do it with")
            return false
        }
        if (!launchable(key)) {
            Diag.warn(TAG, "not restarting $packageName: it has nothing to launch")
            return false
        }

        openingRef.set(key to System.currentTimeMillis())

        // Remembered so the exit this stop leaves behind is not read as the user closing the app.
        // Before the call, so the time cannot be later than the exit record: a stop that took
        // longer than the slack would otherwise have its own exit read as the user's.
        val stopAt = System.currentTimeMillis()
        managerStops.record(key, stopAt)
        // No stop, no restart: reopening an app that is still running would only bring the
        // process that already read the settings back to the front. The pass after this one
        // hides for it in the ordinary way. A stop that did not happen leaves no exit, so its
        // record goes too, or it would take the user's own close a moment later.
        if (!PackageTools.forceStop(ShizukuApplication.appContext, packageName, userId)) {
            Diag.warn(TAG, "not restarting $packageName: the force-stop did not succeed")
            managerStops.forget(key, stopAt)
            forgetOpening()
            return false
        }

        val self = ShizukuApplication.appContext.packageName
        val trampoline = "$self/${HidingLaunchActivity::class.java.name}"
        val output = runShellCommand(
            "am start -n $trampoline --es ${HidingLaunchActivity.EXTRA_KEY} $key"
        )
        // No output is not a failure here: the trampoline may hide the shell's own transport
        // before `am start` has finished answering.
        val started = output == null || !amReportedError(output)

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

    private fun openingKey(): String? = openingHold()?.first

    private fun openingPackage(): String? = openingKey()?.let { FirewallKey.packageOf(it) }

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

    private fun rememberHiddenSince() {
        // When the hiding started, which is what the exit records are compared against: an app
        // closed before this was hidden is not news.
        if (hiddenSince() == 0L) {
            ShizukuSettings.getPreferences().edit()
                .putLong(PREF_HIDDEN_SINCE, System.currentTimeMillis())
                .apply()
        }
    }

    fun hide(signal: Signal, forUser: Int = UserHandleCompat.myUserId()): Boolean {
        if (signal == Signal.VPN) return takeVpnDown()
        val userId = settingsUser(signal, forUser)
        if (isHidden(signal, userId)) return true

        val saved = originals(signal, userId)
        signal.keys.forEach { key ->
            // A redacted read cannot say what the switch was, so it is not recorded at all:
            // restoring a redacted zero as if it were the truth is what would leave the toggle
            // off afterwards.
            if (isRedacted(key, userId)) return@forEach
            if (!saved.containsKey(key.id)) {
                // Nothing is recorded or hidden on a read that failed: there would be no knowing
                // what to put back.
                val current = readKeyOrFail(key, userId).getOrElse {
                    Diag.warn(TAG, "not hiding ${signal.name} for user $userId: ${key.id} was not read")
                    return false
                }
                // What the setting says now is only an original if it is not already the lie.
                if (trustworthy(key, current)) saved[key.id] = current
            }
        }
        rememberHiddenSince()
        writeOriginals(signal, saved, userId)

        var applied = true
        signal.keys.forEach { key ->
            if (!writeKey(key, key.hidden, userId)) {
                Diag.warn(TAG, "hiding ${signal.name} for user $userId would not take: ${key.id}")
                applied = false
            } else if (isRedacted(key, userId)) {
                markHidden(key, true, userId)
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
    fun restore(signal: Signal, forUser: Int = UserHandleCompat.myUserId()): Boolean {
        if (signal == Signal.VPN) return bringVpnBack()

        val userId = settingsUser(signal, forUser)
        val saved = originals(signal, userId)
        var applied = true

        signal.keys.forEach { key ->
            if (!saved.containsKey(key.id)) {
                // A redacted key is never recorded, so the marker is the only record that it was
                // hidden. Put the switch back into view rather than leaving it off for good.
                if (isRedacted(key, userId) && key.id in hiddenKeys(userId)) {
                    val visible = key.visible
                    if (visible == null || !writeKey(key, visible, userId)) {
                        Diag.warn(TAG, "bringing ${key.id} back would not take")
                        applied = false
                    } else {
                        markHidden(key, false, userId)
                    }
                }
                return@forEach
            }

            val value = saved.remove(key.id)
            // A stored value for a redacted key cannot be what the switch was, so the value that
            // brings it back is used instead of replaying a redacted zero.
            val restoreTo = if (isRedacted(key, userId)) key.visible else value

            if (restoreTo == null) {
                if (isRedacted(key, userId)) return@forEach
                if (!deleteKey(key, userId)) {
                    Diag.warn(TAG, "restoring ${key.id} would not take")
                    applied = false
                    saved[key.id] = value
                } else {
                    markHidden(key, false, userId)
                }
                return@forEach
            }

            if (!isRedacted(key, userId) && !trustworthy(key, value)) {
                // Nothing is written: putting the lie back is not a restore, and the value the
                // setting really had was never recorded, so there is nothing to put back.
                Diag.warn(TAG, "not restoring ${key.id}: the remembered value is the hidden one")
                return@forEach
            }

            if (!writeKey(key, restoreTo, userId, restoring = true)) {
                Diag.warn(TAG, "restoring ${key.id} would not take")
                applied = false
                saved[key.id] = value
            } else {
                markHidden(key, false, userId)
            }
        }

        writeOriginals(signal, saved, userId)
        return applied
    }

    /** Puts everything back, for every user a record was written under. */
    @Synchronized
    fun restoreAll(): Boolean {
        restoreDelay.record(null)
        var all = restore(Signal.VPN)
        usersWithRecords().forEach { userId ->
            Signal.entries.forEach { signal ->
                if (signal != Signal.VPN && hasRecord(signal, userId)) {
                    all = restore(signal, userId) && all
                }
            }
        }
        return all
    }

    /**
     * Every user this app has hidden settings for: the owner always, and any other user named
     * by a saved record or a redacted-key marker.
     */
    private fun usersWithRecords(): Set<Int> {
        adoptDeviceWideRecords()
        val ids = linkedSetOf(UserHandleCompat.myUserId())
        ShizukuSettings.getPreferences().all.keys.forEach { name ->
            if (!name.startsWith(PREF_PREFIX_ORIGINALS) &&
                !name.startsWith(PREF_HIDDEN_KEYS)
            ) {
                return@forEach
            }
            name.substringAfterLast('_', "").toIntOrNull()?.let { ids.add(it) }
        }
        return ids
    }

    /**
     * Moves what an earlier version recorded for a global setting under another user to the one
     * record it has now, so that a setting left hidden by it is still put back.
     *
     * A key recorded as never set is kept only while it still reads as hidden: that version also
     * wrote it for a read that failed, and deleting a setting that is not hidden would lose it.
     */
    private fun adoptDeviceWideRecords() {
        val myUser = UserHandleCompat.myUserId()
        val names = ShizukuSettings.getPreferences().all.keys
        Signal.entries.filter { it != Signal.VPN && settingsUser(it, -1, myUser) == myUser }
            .forEach { signal ->
                val prefix = "$PREF_PREFIX_ORIGINALS${signal.name}_"
                names.filter { it.startsWith(prefix) }.forEach names@{ name ->
                    val user = name.removePrefix(prefix).toIntOrNull() ?: return@names
                    val found = originals(signal, user).filter { (id, value) ->
                        value != null || signal.keys.any { key ->
                            key.id == id && !isRedacted(key, myUser) &&
                                readKey(key, myUser) == key.hidden
                        }
                    }
                    writeOriginals(signal, found + originals(signal, myUser), myUser)
                    ShizukuSettings.getPreferences().edit().remove(name).apply()
                }
            }
    }

    /**
     * Puts a signal back only when this app recorded hiding it.
     *
     * Never writes a default visible value for an unrecorded off setting: that overwrote
     * "Disable Developer options" and any debugging switch the user turned off themselves.
     */
    private fun putBack(signal: Signal) {
        usersWithRecords().forEach { userId ->
            if (hasRecord(signal, userId)) restore(signal, userId)
        }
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
    private fun hasRecord(
        signal: Signal,
        userId: Int = UserHandleCompat.myUserId()
    ): Boolean {
        if (signal == Signal.VPN) return rememberedVpnClient() != null
        val user = settingsUser(signal, userId)
        if (originals(signal, user).isNotEmpty()) return true
        val hidden = hiddenKeys(user)
        return signal.keys.any { isRedacted(it, user) && it.id in hidden }
    }

    /** Whether any user's record says a signal is hidden, or it is hidden anywhere. */
    fun isHeld(signal: Signal): Boolean = usersWithRecords().any { userId ->
        hasRecord(signal, userId) || isHidden(signal, userId)
    }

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
        val keys = linkedSetOf<String>()
        val myUser = UserHandleCompat.myUserId()
        ShizukuSystemApis.getUsers().forEach { user ->
            if (user.id == myUser) {
                manager.queryIntentServices(Intent("android.net.VpnService"), 0)
                    .forEach { resolve ->
                        val info = resolve.serviceInfo ?: return@forEach
                        val uid = info.applicationInfo?.uid ?: return@forEach
                        keys.add(FirewallKey.fromUid(uid, info.packageName))
                    }
            } else {
                // `pm` names the user, which the in-process query cannot do for a work copy.
                runShellCommand(
                    "pm query-services --brief --user ${user.id} -a android.net.VpnService"
                )?.lineSequence()?.map { it.trim() }?.forEach { line ->
                    val packageName = line.substringBefore('/').trim()
                    if (line.contains('/') && packageName.isNotEmpty() &&
                        !packageName.contains(' ')
                    ) {
                        keys.add(FirewallKey.of(user.id, packageName))
                    }
                }
            }
        }
        keys.toList()
    }.getOrDefault(emptyList())

    /**
     * The client to act on: the one chosen, or the only one there is.
     *
     * More than one candidate and no choice made means this refuses rather than guesses, because
     * stopping the wrong client is a tunnel taken down that can never be put back - the client
     * that was running is the only thing that knows how to bring it back.
     */
    private fun vpnClientKey(): String? {
        val candidates = vpnCandidates()
        chosenVpnClient()?.let { return canonicalVpnClient(it, candidates) }
        if (candidates.size == 1) return candidates.first()

        // Deliberately not "the first known client": a known name is not the same as the client
        // behind the tunnel, and stopping one while starting another would leave the device
        // without the VPN it had and with one it did not ask for.

        Diag.warn(TAG, "a VPN is up and ${candidates.size} clients could hold it: $candidates")
        return null
    }

    fun chosenVpnClient(): String? =
        ShizukuSettings.getPreferences().getString(PREF_VPN_CHOSEN, null)

    /**
     * The key a stored client name refers to now.
     *
     * A name stored before the key carried its user is a bare package, and for a work copy that
     * reads as the personal app: the force-stop and the start then act on the wrong copy. When
     * exactly one installed copy has that package the name can only mean it, so that copy's key
     * is used. With two copies the stored name cannot say which one was meant and is kept.
     */
    private fun canonicalVpnClient(stored: String, candidates: List<String>): String {
        if (candidates.any { it == stored }) return stored
        // A key that already carries a user is the answer, even if that user is gone: another
        // user's copy is not the client that was chosen.
        if (stored.indexOf(':') > 0) return stored
        val packageName = FirewallKey.packageOf(stored)
        val matches = candidates.filter { FirewallKey.packageOf(it) == packageName }
        return if (matches.size == 1) matches.first() else stored
    }

    /** Set once a choice has been made, so a second client cannot be acted on by accident. */
    fun chooseVpnClient(key: String) {
        ShizukuSettings.getPreferences().edit().putString(PREF_VPN_CHOSEN, key).apply()
    }

    private fun rememberedVpnClient(): String? =
        ShizukuSettings.getPreferences().getString(PREF_VPN_CLIENT, null)

    private fun rememberVpnClient(key: String) {
        ShizukuSettings.getPreferences().edit().putString(PREF_VPN_CLIENT, key).apply()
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

        val client = vpnClientKey()
        if (client == null) {
            Diag.warn(TAG, "a VPN is up and the client behind it was not identified")
            return false
        }

        // The key names the user as well, so the name in it is what has to be one.
        if (!PACKAGE_NAME.matches(FirewallKey.packageOf(client))) return false
        rememberVpnClient(client)
        runShellCommand(
            "am force-stop --user ${FirewallKey.userIdOf(client)} " +
                FirewallKey.packageOf(client)
        )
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
        val remembered = rememberedVpnClient() ?: return true
        val client = canonicalVpnClient(remembered, vpnCandidates())
        val packageName = FirewallKey.packageOf(client)
        val userId = FirewallKey.userIdOf(client)

        // Somebody else already brought it back, or it never really went down.
        if (vpnUp()) {
            forgetVpnClient()
            return true
        }

        if (!shellAvailable()) return false

        if (!PACKAGE_NAME.matches(packageName)) {
            forgetVpnClient()
            return false
        }

        val template = VPN_START[packageName]
        val command = if (template != null) {
            // The client may be a work copy, so every command that names an app carries the
            // user it belongs to.
            template.replace("{user}", userId.toString()).replace("{package}", packageName)
        } else {
            "am start --user $userId -a android.intent.action.MAIN " +
                "-c android.intent.category.LAUNCHER -p $packageName"
        }
        Diag.info(TAG, "asking $client for the tunnel back")
        runShellCommand(command)
        forgetVpnClient()
        return true
    }

    private val VPN_START = mapOf(
        "com.github.metacubex.clash.meta" to
            "am start --user {user} -a com.github.metacubex.clash.meta.action.START_CLASH " +
            "-n com.github.metacubex.clash.meta/com.github.kr328.clash.ExternalControlActivity " +
            "--activity-multiple-task --activity-no-history --activity-no-animation " +
            "--activity-exclude-from-recents",
        "com.appshub.bettbox" to
            "am start --user {user} -a com.appshub.bettbox.action.START " +
            "-n com.appshub.bettbox/com.appshub.bettbox.TempActivity " +
            "--activity-multiple-task --activity-no-history --activity-no-animation " +
            "--activity-exclude-from-recents",
        "com.follow.clash" to
            "am start --user {user} -a com.follow.clash.action.START " +
            "-n com.follow.clash/.TempActivity " +
            "--activity-multiple-task --activity-no-history --activity-no-animation " +
            "--activity-exclude-from-recents",
        "com.getsurfboard" to
            "am start --user {user} -a android.intent.action.VIEW " +
            "-d surfboard:///start -p com.getsurfboard",
        "com.nebula.clashmi" to
            "cmd deviceidle tempwhitelist -u {user} -d 10000 {package} >/dev/null 2>&1; " +
            "am broadcast --user {user} --receiver-foreground --include-stopped-packages " +
            "-a com.nebula.clashmi.action.CONNECT " +
            "-n com.nebula.clashmi/com.nebula.clashmi.AutomationCommandReceiver"
    )

    private fun originals(
        signal: Signal,
        userId: Int = UserHandleCompat.myUserId()
    ): MutableMap<String, String?> =
        ShizukuSettings.getPreferences()
            .getStringSet(originalsPref(signal, userId), emptySet())
            .orEmpty()
            .associate { entry ->
                val split = entry.indexOf('=')
                // No `=` at all is a key that was not set, which is not the same as one that was
                // set to nothing.
                if (split < 0) entry to null else entry.substring(0, split) to entry.substring(split + 1)
            }
            .toMutableMap()

    private fun writeOriginals(
        signal: Signal,
        saved: Map<String, String?>,
        userId: Int = UserHandleCompat.myUserId()
    ) {
        val entries = saved.entries.map { (id, value) -> if (value == null) id else "$id=$value" }
        ShizukuSettings.getPreferences().edit()
            .putStringSet(originalsPref(signal, userId), entries.toSet())
            .apply()
    }

    private const val IDENTIFIER = """[\p{L}_$][\p{L}\p{N}_$]*"""
    private const val QUALIFIED_NAME = "$IDENTIFIER(?:\\.$IDENTIFIER)*"
    private val SERVICE_COMPONENT = Regex("$QUALIFIED_NAME/\\.?$QUALIFIED_NAME")

    private fun serviceIds(value: String): Set<String>? {
        val ids = mutableSetOf<String>()
        for (id in value.split(':')) {
            if (id.isEmpty()) continue
            if (!SERVICE_COMPONENT.matches(id)) return null
            ids.add(canonicalAccessibilityId(id))
        }
        return ids
    }

    /** Android may reorder the restored services and shorten their class names. */
    internal fun restoredServicesMatch(expected: String?, actual: String?): Boolean {
        if (expected == null || actual == null) return expected == actual
        val wanted = serviceIds(expected) ?: return false
        return serviceIds(actual) == wanted
    }

    internal fun restoredShellServicesMatch(expected: String?, output: String?): Boolean {
        if (output == null || !output.startsWith('[') || !output.endsWith("\n]")) return false
        val actual = output.substring(1, output.length - 2).takeUnless { it == "null" }
        return restoredServicesMatch(expected, actual)
    }

    private fun verifyKey(key: SettingKey, value: String?, userId: Int, restoring: Boolean): Boolean {
        if (!restoring || key.id != "secure/enabled_accessibility_services") {
            return readKeyOrFail(key, userId).fold({ it == value }, { false })
        }

        if (userId == UserHandleCompat.myUserId()) {
            // Let the caller's runCatching distinguish an exception from an unset key.
            return restoredServicesMatch(value, resolver.getString(key.namespace, key.name))
        }
        // Preserve the empty line through runShellCommand's trim and require a successful get.
        val out = runShellCommand(
            "printf '['; settings --user $userId get ${key.namespace} ${key.name} && printf ']'"
        )
        return restoredShellServicesMatch(value, out)
    }

    private fun writeKey(
        key: SettingKey,
        value: String,
        userId: Int = UserHandleCompat.myUserId(),
        restoring: Boolean = false
    ): Boolean {
        if (userId != UserHandleCompat.myUserId()) {
            val quoted = "'" + value.replace("'", "'\\''") + "'"
            val out = runShellCommand(
                "set -e; settings --user $userId put ${key.namespace} ${key.name} $quoted; " +
                    "echo hiding-write-ok"
            )
            if (out?.contains("hiding-write-ok") != true) return false
            return verifyKey(key, value, userId, restoring)
        }
        return runCatching {
            val put = when (key.namespace) {
                "global" -> Settings.Global.putString(resolver, key.name, value)
                "secure" -> Settings.Secure.putString(resolver, key.name, value)
                else -> false
            }
            when {
                !put -> false
                // Android 17 will not read a redacted debug switch back, so the accepted write is
                // the only evidence there is; a read there answers 0 whatever was written.
                isRedacted(key, userId) -> true
                // Read back, always: a write the provider accepted is not the same as a setting
                // the platform is using, and the switches have to be able to say which happened.
                else -> verifyKey(key, value, userId, restoring)
            }
        }.getOrDefault(false)
    }

    /**
     * Removes a key rather than setting it to nothing, which is the only way back to a key that
     * was never there: an empty string is a value somebody chose.
     */
    private fun deleteKey(
        key: SettingKey,
        userId: Int = UserHandleCompat.myUserId()
    ): Boolean {
        if (userId != UserHandleCompat.myUserId()) {
            val out = runShellCommand(
                "set -e; settings --user $userId delete ${key.namespace} ${key.name}; " +
                    "echo hiding-delete-ok"
            )
            if (out?.contains("hiding-delete-ok") != true) return false
            return verifyKey(key, null, userId, restoring = true)
        }
        return runCatching {
            val put = when (key.namespace) {
                "global" -> Settings.Global.putString(resolver, key.name, null)
                "secure" -> Settings.Secure.putString(resolver, key.name, null)
                else -> false
            }
            when {
                !put -> false
                isRedacted(key, userId) -> true
                else -> verifyKey(key, null, userId, restoring = true)
            }
        }.getOrDefault(false)
    }
}
