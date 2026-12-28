package moe.shizuku.manager.module

import android.content.SharedPreferences
import moe.shizuku.manager.ShizukuSettings

/**
 * What modules are allowed to do, as the user set it.
 *
 * Two switches and a per-module mark of trust, all kept where every other setting of this app is
 * kept. They default to the cautious end: safe access, no background actions, no module trusted.
 */
object ModuleSettings {

    private const val KEY_ACCESS_MODE = "module_access_mode"
    private const val KEY_BACKGROUND = "module_allow_background"
    private const val KEY_TRUSTED_PREFIX = "module_trusted_"
    private const val KEY_SOURCE_PREFIX = "module_source_"
    private const val KEY_AUTO_START_PREFIX = "module_auto_start_ids_"
    private const val KEY_AUTO_START_SESSIONS = "module_auto_start_sessions"
    private const val KEY_LEGACY_AUTO_START_SESSION = "module_auto_start_session"
    private const val KEY_LEGACY_AUTO_START_IDS = "module_auto_start_ids"
    private const val MAX_AUTO_START_SESSIONS = 8

    private val autoStartPrefsLock = Any()

    fun getAccessMode(): ModuleAccessMode =
        ModuleAccessMode.fromValue(ShizukuSettings.getPreferences().getString(KEY_ACCESS_MODE, null))

    fun setAccessMode(mode: ModuleAccessMode) {
        ShizukuSettings.getPreferences().edit().putString(KEY_ACCESS_MODE, mode.value).apply()
    }

    fun allowsBackground(): Boolean =
        ShizukuSettings.getPreferences().getBoolean(KEY_BACKGROUND, false)

    fun setAllowsBackground(allowed: Boolean) {
        ShizukuSettings.getPreferences().edit().putBoolean(KEY_BACKGROUND, allowed).apply()
    }

    /** Whether global module settings allow unattended `service.sh` auto-start. */
    fun canAutoStart(): Boolean =
        getAccessMode() == ModuleAccessMode.FULL && allowsBackground()

    /** Module ids already auto-started for [sessionKey], or empty for a different session. */
    fun autoStartedModuleIds(sessionKey: String): Set<String> = synchronized(autoStartPrefsLock) {
        autoStartedModuleIds(ShizukuSettings.getPreferences(), sessionKey)
    }

    internal fun autoStartedModuleIds(prefs: SharedPreferences, sessionKey: String): Set<String> {
        prefs.getStringSet(KEY_AUTO_START_PREFIX + sessionKey, null)?.let { return it.toSet() }
        // Upgrade from the single-session keys written before records became per session.
        if (prefs.getString(KEY_LEGACY_AUTO_START_SESSION, null) == sessionKey) {
            return prefs.getStringSet(KEY_LEGACY_AUTO_START_IDS, null)?.toSet() ?: emptySet()
        }
        return emptySet()
    }

    fun recordAutoStartedModule(sessionKey: String, moduleId: String) =
        synchronized(autoStartPrefsLock) {
            recordAutoStartedModule(ShizukuSettings.getPreferences(), sessionKey, moduleId)
        }

    /**
     * Records [moduleId] as auto-started for [sessionKey].
     *
     * Records are stored per server session key, so a late write from an ended session cannot
     * replace another session's records. Uses synchronous commit (called from `Dispatchers.IO`)
     * so completion survives an immediate manager process kill while the Shizuku server stays
     * running.
     */
    internal fun recordAutoStartedModule(
        prefs: SharedPreferences,
        sessionKey: String,
        moduleId: String,
    ) {
        val recordKey = KEY_AUTO_START_PREFIX + sessionKey
        val legacySameSession =
            prefs.getString(KEY_LEGACY_AUTO_START_SESSION, null) == sessionKey
        val updated = prefs.getStringSet(recordKey, null)?.toMutableSet()
            ?: if (legacySameSession) {
                prefs.getStringSet(KEY_LEGACY_AUTO_START_IDS, null)?.toMutableSet()
                    ?: mutableSetOf()
            } else {
                mutableSetOf()
            }
        updated.add(moduleId)
        val sessions = (prefs.getString(KEY_AUTO_START_SESSIONS, "") ?: "")
            .split(',')
            .filter { it.isNotBlank() }
            .toMutableList()
        if (sessionKey !in sessions) sessions.add(sessionKey)
        val editor = prefs.edit()
            .putStringSet(recordKey, updated)
        while (sessions.size > MAX_AUTO_START_SESSIONS) {
            val expired = sessions.removeAt(0)
            editor.remove(KEY_AUTO_START_PREFIX + expired)
        }
        editor.putString(KEY_AUTO_START_SESSIONS, sessions.joinToString(","))
        if (prefs.contains(KEY_LEGACY_AUTO_START_SESSION) ||
            prefs.contains(KEY_LEGACY_AUTO_START_IDS)
        ) {
            editor.remove(KEY_LEGACY_AUTO_START_SESSION)
            editor.remove(KEY_LEGACY_AUTO_START_IDS)
        }
        editor.commit()
    }

    fun isTrusted(moduleId: String): Boolean =
        ShizukuSettings.getPreferences().getBoolean(KEY_TRUSTED_PREFIX + moduleId, false)

    fun setTrusted(moduleId: String, trusted: Boolean) {
        ShizukuSettings.getPreferences().edit()
            .putBoolean(KEY_TRUSTED_PREFIX + moduleId, trusted)
            .apply()
    }

    /**
     * Where a module came from, when this app installed it from the catalogue.
     *
     * A module's directory name is its own id, which says nothing about the repository it was built
     * from - so the catalogue, which shows repositories, had no way to tell that one of them was
     * already installed: it compared the repository's name against the ids and the two could never
     * match, since an id cannot contain a slash. Recording the source at install is what makes the
     * question answerable, and it is the only answer that is a fact rather than a guess.
     */
    fun setSource(moduleId: String, repoFullName: String) {
        ShizukuSettings.getPreferences().edit()
            .putString(KEY_SOURCE_PREFIX + moduleId, repoFullName)
            .apply()
    }

    fun sourceOf(moduleId: String): String? =
        ShizukuSettings.getPreferences().getString(KEY_SOURCE_PREFIX + moduleId, null)

    /** Everything an installed module answers to: its own id, and the repository it came from. */
    fun installedKeys(modules: List<AdbModule>): Set<String> = buildSet {
        modules.forEach { module ->
            add(module.id.lowercase())
            sourceOf(module.id)?.lowercase()?.let(::add)
        }
    }

    /**
     * Whether a repository's module is already installed, as far as [keys] can tell.
     *
     * The full name matches when this app recorded where a module came from. A repository's own
     * name matches a module's id, which is what a module installed by hand has to go on: a module
     * built from a repository is usually named after it. That half is a guess, and it can only be
     * wrong in the direction of a mark that is missing rather than one that is not earned.
     */
    fun installedMatch(keys: Set<String>, repo: ModuleRepo): Boolean =
        repo.fullName.lowercase() in keys || repo.name.lowercase() in keys

    /**
     * The order the module list is shown in, under the same keys their screen keeps it in, so the
     * names mean the same thing to anybody who has seen both.
     */
    const val SORT_A_TO_Z = "module_sort_a_to_z"
    const val SORT_Z_TO_A = "module_sort_z_to_a"
    const val SORT_SIZE_LOW_TO_HIGH = "module_sort_size_low_to_high"
    const val SORT_SIZE_HIGH_TO_LOW = "module_sort_size_high_to_low"
    const val SORT_ENABLED_FIRST = "module_sort_enabled_first"
    const val SORT_ACTION_FIRST = "module_sort_action_first"
    const val SORT_WEBUI_FIRST = "module_sort_webui_first"

    /**
     * The order the find-modules list is shown in.
     *
     * Their screen keeps this order under its own keys, which are the same words as the module
     * list's but a different list: the modules installed here and the repositories to install
     * from are sorted independently, so they get keys of their own.
     */
    const val REPO_SORT_A_TO_Z = "module_repo_sort_a_to_z"
    const val REPO_SORT_Z_TO_A = "module_repo_sort_z_to_a"
    const val REPO_SORT_STARS_LOW_TO_HIGH = "module_repo_sort_stars_low_to_high"
    const val REPO_SORT_STARS_HIGH_TO_LOW = "module_repo_sort_stars_high_to_low"

    fun sortFlag(key: String, default: Boolean = false): Boolean =
        ShizukuSettings.getPreferences().getBoolean(key, default)

    fun setSortFlag(key: String, value: Boolean) {
        ShizukuSettings.getPreferences().edit().putBoolean(key, value).apply()
    }
}
