package moe.shizuku.manager.manage

import moe.shizuku.manager.ShizukuSettings

/**
 * Apps that bulk changes in Labs leave alone.
 *
 * A pin is a property of the app rather than of one list: somebody who pins an app does not want
 * it silently changed by an "all" action, whichever list they are looking at. The set is stored
 * beside the other settings, so a backup carries it and a restore brings it back.
 *
 * The entries are [FirewallKey] strings, the way every per-user list is keyed: a work profile
 * copy and the personal copy of the same package are two apps, and pinning one must not pin the
 * other. The owner's key is the bare package name, so a set saved before this was keyed per user
 * still reads correctly.
 */
object PinnedApps {

    private const val KEY = "labs_pinned_apps"

    /** The pinned apps, as [FirewallKey] strings. */
    fun all(): Set<String> = ShizukuSettings.getPreferences()
        .getStringSet(KEY, emptySet())
        .orEmpty()
        // Copied: a set handed back by SharedPreferences is not one to mutate.
        .toSet()

    /** Pins or unpins the app [key] names, returning whether it is pinned afterwards. */
    fun toggle(key: String): Boolean {
        val pinned = all()
        val shouldPin = key !in pinned
        write(if (shouldPin) pinned + key else pinned - key)
        return shouldPin
    }

    fun clear() {
        ShizukuSettings.getPreferences().edit().remove(KEY).apply()
    }

    private fun write(keys: Set<String>) {
        ShizukuSettings.getPreferences().edit()
            .putStringSet(KEY, keys)
            .apply()
    }
}
