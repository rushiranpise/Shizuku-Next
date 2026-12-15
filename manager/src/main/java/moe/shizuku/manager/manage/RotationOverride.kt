package moe.shizuku.manager.manage

import android.os.Build
import androidx.annotation.StringRes
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.runShellCommand

/** What an app's rotation should do while it is in front. */
enum class RotationMode(
    @StringRes val labelRes: Int,
    @StringRes val noteRes: Int,
    /** Portrait and Landscape take over the display; Auto only sets the compat override. */
    val forced: Boolean = false,
    /** Surface rotation used for the two forced modes. */
    val rotation: Int = -1
) {
    OFF(
        R.string.rotation_mode_off,
        R.string.rotation_mode_off_note
    ),
    AUTO(
        R.string.rotation_mode_auto,
        R.string.rotation_mode_auto_note
    ),
    PORTRAIT(
        R.string.rotation_mode_portrait,
        R.string.rotation_mode_portrait_note,
        forced = true,
        rotation = 0
    ),
    LANDSCAPE(
        R.string.rotation_mode_landscape,
        R.string.rotation_mode_landscape_note,
        forced = true,
        rotation = 1
    );

    companion object {
        fun from(value: String?): RotationMode =
            entries.firstOrNull { it.name == value } ?: OFF
    }
}

/**
 * Per-app rotation, with a compat change for Auto and a temporary display lock for the two
 * forced modes.
 *
 * Auto is the change from issue #210: `OVERRIDE_ANY_ORIENTATION_TO_USER`. It only works where
 * the platform applies that override, and an app targeting Android 16 can keep requesting its
 * own orientation, which is exactly what the 1.1.1.1 app does. Portrait and Landscape therefore
 * do the thing AppRotate does: `wm fixed-to-user-rotation enabled` plus a locked
 * `user_rotation`, restored when the app leaves. The display is shared, so the lock only lasts
 * while the named app is in front; the watcher applies and restores it.
 *
 * Everything written here is read back. The compat state comes from `dumpsys platform_compat`,
 * and the display mode comes from `wm` and `settings`, so a command that was accepted but not
 * applied does not leave a row claiming it worked.
 */
object RotationOverride {

    private const val CHANGE = "OVERRIDE_ANY_ORIENTATION_TO_USER"
    private const val PREF_MODES = "rotation_modes"
    private const val PREF_ENABLED = "rotation_enabled"
    private const val PREF_BASE = "rotation_base"
    private const val PREF_APPLIED = "rotation_applied"
    private const val FIELD = "\u001f"

    private data class DisplayState(
        val autoRotate: String?,
        val userRotation: String?,
        val fixedToUser: String?,
        val userRotationMode: String?
    )

    /** The forced mode currently holding the display, if any. */
    data class Applied(val packageName: String, val userId: Int, val mode: RotationMode)

    private fun prefs() = ShizukuSettings.getPreferences()

    /** The forced display lock arrived with Android 16's rotation behaviour. */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 36

    /**
     * Whether the per-app rules are being applied. The modes stay saved while this is off, so
     * switching it back on restores the list exactly as it was.
     */
    fun isEnabled(): Boolean = prefs().getBoolean(PREF_ENABLED, true)

    /**
     * Every app with a mode other than Off, keyed the way an app is keyed everywhere else: the
     * bare package for the user holding the phone, and user:package for a work profile copy.
     */
    fun modes(): Map<String, RotationMode> =
        prefs().getStringSet(PREF_MODES, emptySet()).orEmpty()
            .mapNotNull { entry ->
                val key = entry.substringBefore('=')
                val mode = RotationMode.from(entry.substringAfter('=', ""))
                key.takeIf { it.isNotEmpty() && mode != RotationMode.OFF }?.let { it to mode }
            }
            .toMap()

    fun modeFor(userId: Int, packageName: String): RotationMode =
        modes()[FirewallKey.of(userId, packageName)] ?: RotationMode.OFF

    fun hasWorkToDo(): Boolean = isEnabled() && modes().isNotEmpty()

    fun hasForceWork(): Boolean = isEnabled() && modes().values.any { it.forced }

    /**
     * Turns the whole feature on or off.
     *
     * Off restores any display lock and removes the compat override from the Auto apps. On puts
     * the override back; the watch applies the forced modes on its next pass. The saved modes are
     * never touched, which is what lets the switch be flipped back without rebuilding the list.
     */
    fun setEnabled(enabled: Boolean): Boolean {
        if (!isSupported() || !ShizukuStateMachine.isRunning()) return false

        val modes = modes()
        if (enabled) {
            // The flag is saved only after every compat change took: saved first, a switch that
            // reported on while an app kept the default rotation would not be turned off by the
            // restore path, because that path starts by asking whether the feature is on.
            var ok = true
            for ((key, mode) in modes) {
                if (mode == RotationMode.AUTO && !setCompat(FirewallKey.packageOf(key), true)) {
                    ok = false
                }
            }
            if (!ok) {
                // Put back the compat changes that did take, so a failed enable leaves no
                // app with an override the switch does not know about.
                modes.forEach { (key, mode) ->
                    if (mode == RotationMode.AUTO) setCompat(FirewallKey.packageOf(key), false)
                }
                return false
            }
            prefs().edit().putBoolean(PREF_ENABLED, true).apply()
            return true
        }

        prefs().edit().putBoolean(PREF_ENABLED, false).apply()
        restore()
        var ok = true
        for ((key, mode) in modes) {
            if (mode == RotationMode.AUTO && !setCompat(FirewallKey.packageOf(key), false)) {
                ok = false
            }
        }
        return ok
    }

    /**
     * Saves one app's mode and applies the compat half.
     *
     * Forced modes deliberately leave the compat change alone: it does not affect an app that
     * targets Android 16, and the display lock is what makes those modes work. Auto is the one
     * mode that depends on the compat change, so it is the one that fails if the change cannot
     * be enabled.
     */
    fun setMode(userId: Int, packageName: String, mode: RotationMode): Boolean {
        if (!isSupported() || !isEnabled()) return false

        // The compat change is a package-wide platform flag: `am compat` has no user argument,
        // so Auto cannot be set for one copy alone. The saved mode still can, and the forced
        // modes act on the copy that is actually in front.
        val key = FirewallKey.of(userId, packageName)
        // The compat flag is package-wide, so turning one copy Off must not take Auto away from
        // another copy of the same package that still has it. Checked before the compat write.
        val otherCopyWantsAuto = modes().any { (otherKey, otherMode) ->
            otherKey != key && otherMode == RotationMode.AUTO &&
                FirewallKey.packageOf(otherKey) == packageName
        }
        if (mode == RotationMode.AUTO && !setCompat(packageName, true)) return false
        // Off takes the package-wide compat, and so does leaving Auto for another mode, which would
        // otherwise go on under it - but only when no other copy still asks for Auto.
        val previous = modeFor(userId, packageName)
        if (mode != RotationMode.AUTO &&
            (mode == RotationMode.OFF || previous == RotationMode.AUTO) &&
            !otherCopyWantsAuto &&
            !setCompat(packageName, false)
        ) {
            return false
        }
        val entries = prefs().getStringSet(PREF_MODES, emptySet()).orEmpty().toMutableSet()
        entries.removeAll { it.substringBefore('=') == key }
        if (mode != RotationMode.OFF) entries.add("$key=${mode.name}")
        prefs().edit().putStringSet(PREF_MODES, entries).apply()
        return modeFor(userId, packageName) == mode
    }

    /**
     * Applies the lock for [foreground], or puts the display back when that app has no forced
     * mode. Called from the watch every pass, so it has to be cheap when nothing changed.
     */
    fun applyFor(foreground: String?, userId: Int) {
        if (!isEnabled()) {
            restore()
            return
        }

        val packageName = foreground ?: run {
            restore()
            return
        }
        val wanted = modeFor(userId, packageName).takeIf { it.forced } ?: run {
            restore()
            return
        }

        val current = applied()
        if (current?.packageName == packageName && current.userId == userId &&
            current.mode == wanted
        ) {
            return
        }
        if (!ShizukuStateMachine.isRunning()) return

        // The first lock records the display as the user had it. A base left in settings is
        // reused after a process restart: capturing the forced state as the base would make
        // restore put the phone back into the lock it was trying to remove.
        if (readBase() == null) {
            val base = readDisplayState() ?: return
            saveBase(base)
        }

        if (applyLock(wanted)) {
            saveApplied(Applied(packageName, userId, wanted))
        }
    }

    /** The forced mode currently applied, for the notification and for the next pass. */
    fun applied(): Applied? {
        val raw = prefs().getString(PREF_APPLIED, null) ?: return null
        val key = raw.substringBefore('=')
        val mode = RotationMode.from(raw.substringAfter('=', ""))
        if (key.isEmpty() || !mode.forced) return null
        return Applied(FirewallKey.packageOf(key), FirewallKey.userIdOf(key), mode)
    }

    /**
     * Puts the display back exactly as it was before the first lock.
     *
     * Safe to call every pass: with no saved base there is nothing to restore. The order is the
     * one measured on the device: fixed-to-user first, then the two settings, then the user
     * rotation mode that was in force.
     */
    fun restore() {
        val base = readBase()
        if (base == null) {
            clearApplied()
            return
        }

        val commands = restoreCommands(
            fixedToUser = base.fixedToUser,
            autoRotate = base.autoRotate,
            userRotation = base.userRotation,
            userRotationMode = base.userRotationMode
        )
        if (commands.isNotEmpty()) {
            // Without a shell the lock cannot be undone. Keeping the saved base is what lets
            // the next watch pass put the display back instead of forgetting what it replaced.
            if (!ShizukuStateMachine.isRunning()) return
            val ran = runShellCommand("set -e; ${commands.joinToString("; ")}; echo rotation-ok")
            if (ran?.contains("rotation-ok") != true) {
                // The display was not put back, so the base stays: the next pass can try again.
                return
            }
        }

        clearBase()
        clearApplied()
    }

    /**
     * The commands that put back what was read, in the order [restore] needs.
     *
     * Each value is held to the few things its own command prints, rather than to what is harmless
     * in a shell in general: the rotation mode of a phone whose rotation was locked is two words,
     * `lock 1`, which a rule about single words refused - leaving that phone unlocked - and which
     * quoting would hand to `wm` as one argument it does not know.
     */
    internal fun restoreCommands(
        fixedToUser: String?,
        autoRotate: String?,
        userRotation: String?,
        userRotationMode: String?
    ): List<String> = buildList {
        fixedToUser?.takeIf { FIXED_TO_USER.matches(it) }
            ?.let { add("wm fixed-to-user-rotation $it") }
        autoRotate?.takeIf { it == "0" || it == "1" }
            ?.let { add("settings put system accelerometer_rotation $it") }
        userRotation?.takeIf { ROTATION.matches(it) }
            ?.let { add("settings put system user_rotation $it") }
        userRotationMode?.takeIf { USER_ROTATION_MODE.matches(it) }
            ?.let { add("wm user-rotation $it") }
    }

    private val FIXED_TO_USER = Regex("^[a-z_]{1,40}$")
    private val ROTATION = Regex("^[0-3]$")
    private val USER_ROTATION_MODE = Regex("^(free|lock( [0-3])?)$")

    // ---- compat ------------------------------------------------------------------

    private fun setCompat(packageName: String, enabled: Boolean): Boolean {
        if (!SAFE_ARG_PATTERN.matches(packageName)) return false
        if (!ShizukuStateMachine.isRunning()) return false

        val current = isEnabled(packageName) ?: return false
        if (current == enabled) return true

        val verb = if (enabled) "enable" else "disable"
        runShellCommand("am compat $verb $CHANGE ${quoted(packageName)}")
        return isEnabled(packageName) == enabled
    }

    private val SAFE_ARG_PATTERN = Regex("^[A-Za-z0-9._:-]+$")

    private fun quoted(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Whether [packageName] holds the override, or null when there is no shell to ask. */
    fun isEnabled(packageName: String): Boolean? {
        val dump = runShellCommand("dumpsys platform_compat") ?: return null
        return packageName in parse(dump)
    }

    /**
     * The packages marked true in the change's `packageOverrides` map.
     *
     * One line of the dump carries the whole map, for example
     * `... packageOverrides={com.example=true}; rawOverrides=...`. A package explicitly set to
     * false is present but not enabled, and an absent package is at the platform default.
     */
    internal fun parse(dump: String?): Set<String> {
        val line = dump
            ?.lineSequence()
            ?.firstOrNull { it.contains("name=$CHANGE") }
            ?: return emptySet()

        val overrides = line
            .substringAfter("packageOverrides={", "")
            .substringBefore("}", "")

        if (overrides.isBlank()) return emptySet()

        return overrides
            .split(',')
            .mapNotNull { entry ->
                val name = entry.substringBefore('=').trim()
                val value = entry.substringAfter('=', "").trim()
                name.takeIf { it.isNotEmpty() && value == "true" }
            }
            .toSet()
    }

    // ---- display lock ------------------------------------------------------------

    private fun readDisplayState(): DisplayState? {
        val output = runShellCommand(
            "settings get system accelerometer_rotation; " +
                "settings get system user_rotation; " +
                "wm fixed-to-user-rotation; " +
                "wm user-rotation"
        ) ?: return null

        val lines = output.lineSequence().map { it.trim() }.toList()
        if (lines.size < 4) return null

        return DisplayState(
            autoRotate = lines[0].usable(),
            userRotation = lines[1].usable(),
            fixedToUser = lines[2].usable(),
            userRotationMode = lines[3].usable()
        )
    }

    private fun applyLock(mode: RotationMode): Boolean {
        val rotation = mode.rotation
        runShellCommand(
            "settings put system accelerometer_rotation 0; " +
                "settings put system user_rotation $rotation; " +
                "wm fixed-to-user-rotation enabled; " +
                "wm user-rotation lock $rotation"
        )

        val state = readDisplayState() ?: return false
        return state.autoRotate == "0" &&
            state.userRotation == rotation.toString() &&
            state.fixedToUser == "enabled" &&
            state.userRotationMode == "lock $rotation"
    }

    private fun saveBase(state: DisplayState) {
        prefs().edit().putString(
            PREF_BASE,
            listOf(
                state.autoRotate,
                state.userRotation,
                state.fixedToUser,
                state.userRotationMode
            ).joinToString(FIELD) { it ?: "" }
        ).apply()
    }

    private fun readBase(): DisplayState? {
        val raw = prefs().getString(PREF_BASE, null) ?: return null
        val fields = raw.split(FIELD)
        if (fields.size != 4) return null
        return DisplayState(
            fields[0].usable(),
            fields[1].usable(),
            fields[2].usable(),
            fields[3].usable()
        )
    }

    private fun clearBase() {
        prefs().edit().remove(PREF_BASE).apply()
    }

    private fun saveApplied(applied: Applied) {
        val key = FirewallKey.of(applied.userId, applied.packageName)
        prefs().edit().putString(PREF_APPLIED, "$key=${applied.mode.name}").apply()
    }

    private fun clearApplied() {
        prefs().edit().remove(PREF_APPLIED).apply()
    }

    /** `settings get` prints "null" for an unset key; that is not a value to write back. */
    private fun String?.usable(): String? =
        this?.takeIf { it.isNotBlank() && it != "null" }
}
