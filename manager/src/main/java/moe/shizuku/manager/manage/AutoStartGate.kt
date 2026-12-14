package moe.shizuku.manager.manage

import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.ShizukuSystemApis
import moe.shizuku.manager.utils.UserHandleCompat
import moe.shizuku.manager.utils.runShellCommand

/**
 * The whole autostart list as one switch: on means its apps are denied the op, off means every one
 * of them is allowed again and the list is kept for when it goes back on.
 *
 * This is the gate the autostart screen's own switch has, moved out of the screen so a tile and a
 * widget can work the same switch. The rule is the screen's, unchanged: off only reads as off once
 * every app on the list was actually allowed again, because reporting a list as disarmed while the
 * platform is still denying some of it is a switch that lies (issue #101). One that could not be
 * put back leaves the gate on, and the caller is told.
 */
object AutoStartGate {

    /** The op behind autostart: the blunter half of RUN_IN_BACKGROUND. */
    const val OP = "RUN_ANY_IN_BACKGROUND"
    private const val ALLOW = "allow"
    /** The key the gate's own record is kept under, which is the feature's name. */
    private const val KEY = "AUTOSTART"
    // Reuse the original disarm record for interrupted writes in either direction.
    internal const val DISARMING = "labs_pending_autostart_disarm"
    internal const val PENDING = "labs_pending_autostart_changes"
    /** The modes other than deny the apps on the kept list were found in, as "mode=key". */
    internal const val MODES = "labs_autostart_modes"
    private const val DENY = "deny"
    private val prefs get() = ShizukuSettings.getPreferences()
    private val changes = MutableStateFlow(0L)
    internal val revision = changes.asStateFlow()
    val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    private data class Snapshot(
        val on: Boolean, val kept: Set<String>, val incomplete: Boolean, val pending: Map<String, Boolean>,
        val modes: Map<String, String> = emptyMap()
    ) {
        fun recover(actual: Map<String, Mode>): Snapshot {
            val applied = pending.filter { (key, block) -> actual[key]?.blocked == block }
            return copy(kept = (kept - applied.keys) + applied.filterValues { it }.keys,
                pending = pending.filterKeys { it !in actual })
        }
    }

    private fun snapshot(): Snapshot {
        val on = BlockedGates.isEnabled(KEY)
        val interrupted = prefs.getStringSet(DISARMING, null).takeIf { on }
        return Snapshot(on, BlockedGates.kept(KEY) + interrupted.orEmpty(), interrupted != null,
            prefs.getStringSet(PENDING, null).orEmpty().associate { it.drop(1) to it.startsWith('B') },
            prefs.getStringSet(MODES, null).orEmpty()
                .associate { it.substringAfter('=') to it.substringBefore('=') }
                .filterValues { it in modes })
    }

    // SharedPreferences updates memory before the disk commit result is known.
    @Volatile private var gateBeforeCommit: Boolean? = null
    fun isOn(): Boolean = gateBeforeCommit ?: BlockedGates.isEnabled(KEY)

    private fun editor(value: Snapshot) =
        prefs.edit().putBoolean("labs_gate_$KEY", value.on).putStringSet("labs_kept_$KEY", value.kept)
            .putStringSet(PENDING, value.pending.mapTo(mutableSetOf()) { (key, block) ->
                (if (block) "B" else "A") + key
            }).putStringSet(DISARMING, value.kept.takeIf { value.incomplete })
            .putStringSet(MODES, value.modes.filterKeys { it in value.kept }
                .mapTo(mutableSetOf()) { (key, mode) -> "$mode=$key" }.takeIf { it.isNotEmpty() })

    private fun save(value: Snapshot): Boolean {
        val before = snapshot()
        gateBeforeCommit = before.on
        return try {
            editor(value).commit().also { if (!it) editor(before).apply() }
        } finally {
            gateBeforeCommit = null
            changes.value++
        }
    }

    internal data class Restrictions(val blocked: Set<String>, val uidWide: Set<String>)

    @Synchronized
    internal fun restrictions(): Restrictions? = readAll()?.let { modes ->
        Restrictions(modes.filterValues { it.blocked }.keys, modes.filterValues { it.uidWide }.keys)
    }

    @Synchronized
    fun setExplicitChanges(keys: List<String>, block: Boolean, onProgress: (Int) -> Unit = {}): Int {
        val before = snapshot()
        if (!before.on) return keys.size
        val actual = readAll() ?: return keys.size
        val ready = keys.filterTo(mutableSetOf()) { key -> actual[key]?.let { !it.uidWide || it.blocked == block } == true }
        // Record a replacement only after reconciling the older request against a readable mode.
        val recovered = before.recover(actual)
        val pending = recovered.pending + ready.associateWith { block }
        if (!save(recovered.copy(pending = pending))) return keys.size
        keys.forEachIndexed { index, key ->
            if (key in ready && actual.getValue(key).blocked != block) write(key, if (block) DENY else ALLOW)
            onProgress(index + 1)
        }
        val observed = readAll() ?: return keys.size
        return if (save(snapshot().recover(observed))) keys.size - ready.count { observed[it]?.blocked == block }
        else keys.size
    }

    /**
     * Arms or disarms the list, answering whether it ended up in the state that was asked for.
     *
     * Called off the main thread: every changed app on the list is one shell call.
     * The list is keyed by user, so a work profile app is allowed again under its own user.
     */
    @Synchronized
    fun setOn(on: Boolean): Boolean {
        val before = snapshot()
        if (on && before.on && !before.incomplete) return true
        val actual = readAll() ?: return false
        val recovered = before.recover(actual)
        val gone = (recovered.kept + recovered.pending.keys).filter { it !in actual && confirmedGone(it) }.toSet()
        val target = recovered.copy(kept = recovered.kept - gone, pending = recovered.pending - gone)
        if (target.pending.isNotEmpty()) {
            save(target)
            return false
        }
        val kept = if (on) target.kept else {
            // Preserve all original members on retry, including ones already allowed by this disarm.
            val retained = if (target.incomplete || !target.on) target.kept else emptySet()
            retained + actual.filterValues { it.blocked }.keys
        }
        // A package write cannot override a UID mode. Changing the UID itself could affect
        // sibling packages, so reject the whole operation before recording or writing it.
        for (key in kept) {
            val mode = actual[key] ?: return false
            if (mode.uidWide && mode.blocked != on) return false
        }
        // Once the first write lands, global allow is no longer certain. Keep the list editable
        // and block backup restore until a readback confirms the whole operation.
        // The mode each app is in goes with it, so that arming again gives back the restriction
        // that was there rather than one of this app's own.
        val found = if (on) target.modes else modesToKeep(target.modes, actual)
        val attempt = target.copy(on = true, kept = kept, incomplete = true, modes = found)
        if (!save(attempt)) return false
        for (key in kept) if (actual.getValue(key).blocked != on) {
            write(key, if (on) found[key] ?: DENY else ALLOW)
        }
        val observed = readAll() ?: return false
        if (kept.any { observed[it]?.blocked != on }) {
            // Only a complete readback can distinguish a no-op from a partial write.
            if (on && !before.on && observed.keys.containsAll(kept) && observed.values.none { it.blocked }) {
                save(target)
            }
            return false
        }
        return (on || observed.values.none { it.blocked }) && save(attempt.copy(on = on, incomplete = false))
    }

    /** [known] brought up to date by what is blocked now. A deny is what arming writes anyway. */
    internal fun modesToKeep(known: Map<String, String>, actual: Map<String, Mode>): Map<String, String> =
        (known + actual.filterValues { it.blocked }.mapValues { (_, mode) -> mode.value ?: DENY })
            .filterValues { it != DENY }

    private fun confirmedGone(key: String): Boolean = ShizukuSystemApis.queryPackageInfoAsShell(
        FirewallKey.packageOf(key), 0L, FirewallKey.userIdOf(key)
    ).fold({ it == null }, { error ->
        generateSequence(error) { it.cause }.any {
            it is PackageManager.NameNotFoundException || it.message?.contains("NameNotFoundException") == true
        }
    })

    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)*")
    private val uidLabel = Regex("(?:[0-9]+|u[0-9]+(?:ai|[asi])[0-9]+)")
    // Android 17 dropped the first word.
    private val headers = setOf("Current AppOps Service state:", "AppOps Service state:")
    private val modes = setOf("allow", "deny", "ignore", "default", "foreground")
    /** Whether [value] is a mode an app on the list can have been found in. */
    internal fun isMode(value: String): Boolean = value in modes && value != ALLOW
    private val packageMode = Regex("""\S+ \((\w+)(?: / switch [^)]+)?\):.*""")

    internal class Mode(val value: String?, val uidWide: Boolean) {
        // RUN_ANY_IN_BACKGROUND defaults to allow when absent. Android 9's AppStateTracker
        // treats an explicit MODE_DEFAULT like any recorded mode other than MODE_ALLOWED.
        val blocked = value != null && value != "allow"
    }

    private fun readAll(): Map<String, Mode>? {
        if (!supported) return null
        val users = ShizukuSystemApis.getUsersOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val output = runShellCommand("dumpsys appops --op $OP 2>&1 && echo APPOPS_OK") ?: return null
        val dump = output.takeIf { it.endsWith("\nAPPOPS_OK") }?.let(::parseDump) ?: return null
        return buildMap {
            for (user in users) {
                val apps = ShizukuSystemApis.getInstalledPackagesAsShellOrNull(0L, user.id) ?: return null
                for (app in apps) {
                    val uid = app.applicationInfo?.uid ?: return null
                    val labels = listOf(appOpsUidLabel(uid), uid.toString())
                    val uidMode = labels.firstNotNullOfOrNull { dump[it to null] }
                    val mode = uidMode ?: labels.firstNotNullOfOrNull { dump[it to app.packageName] }
                    put(FirewallKey.of(user.id, app.packageName), Mode(mode, uidMode != null))
                }
            }
        }
    }

    // Both AOSP checking services dump package rows under their UID. query-op alone cannot do
    // this join, and older appops get commands omit UID overrides.
    internal fun parseDump(output: String): Map<Pair<String, String?>, String>? {
        if (output.lineSequence().first() !in headers) return null
        if (output.lineSequence().none { it.trim() == "Settings:" }) return null
        val entries = mutableMapOf<Pair<String, String?>, String>()
        var uid = ""
        var pkg: String? = null
        for (raw in output.lineSequence()) {
            val line = raw.trimStart()
            when {
                raw.startsWith("***") -> return null
                raw.startsWith("  Uid ") -> {
                    uid = line.removePrefix("Uid ").removeSuffix(":")
                    if (!uidLabel.matches(uid) || !line.endsWith(':')) return null
                    pkg = null
                }
                raw.isNotBlank() && !raw.startsWith("    ") -> uid = ""
                uid.isEmpty() || (pkg != null && raw.startsWith("        ") && (uid to pkg) in entries) -> Unit
                line.startsWith("Package ") -> pkg = line.removePrefix("Package ").removeSuffix(":")
                    .takeIf { line.endsWith(':') && packageName.matches(it) } ?: return null
                line.startsWith("$OP: mode=") && pkg == null ->
                    entries[uid to null] = line.substringAfter("mode=")
                line.startsWith("$OP (") && pkg != null ->
                    entries[uid to pkg] = packageMode.matchEntire(line)?.groupValues?.get(1) ?: return null
                line == "$OP: WATCHER" || line == "$OP: SILENT" -> Unit
                line.contains(OP, ignoreCase = true) || ": mode=" in line || packageMode.matches(line) ->
                    return null
            }
        }
        return entries.takeIf { it.values.all(modes::contains) }
    }

    internal fun appOpsUidLabel(uid: Int): String {
        val user = uid / UserHandleCompat.PER_USER_RANGE
        val appId = uid % UserHandleCompat.PER_USER_RANGE
        return if (appId >= 10_000) "u${user}a${appId - 10_000}" else "u${user}s$appId"
    }

    private fun write(key: String, mode: String) {
        val user = FirewallKey.userIdOf(key)
        val pkg = FirewallKey.packageOf(key)
        if (user < 0 || !packageName.matches(pkg)) return
        runShellCommand("cmd appops set --user $user $pkg $OP $mode")
    }
}
