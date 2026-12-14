package moe.shizuku.manager.settings

import moe.shizuku.manager.manage.AutoStartGate
import moe.shizuku.manager.manage.FirewallAppMode
import moe.shizuku.manager.manage.RestoreDelay
import moe.shizuku.manager.manage.RotationMode
import moe.shizuku.manager.manage.Signal
import moe.shizuku.manager.settings.SettingsBackup.Value

/**
 * What a settings backup may hold: which keys, what type each one is, and what it may say.
 *
 * A backup is a file somebody picked, and it is written into preferences the rest of the app reads
 * without asking - a string where a boolean is expected is a crash on every start from then on, and
 * a package name that is not one ends up in a shell command. So a value is checked here, once,
 * rather than in each of the places that reads it, and one that does not fit is left out.
 *
 * Credentials (`auth_token`, `adbkey*`), module trust flags and digests, and runtime observations
 * (boot counts, last ports, active hiding originals) are excluded by omission, so unknown or newly
 * added internal state can never be leaked or injected through a backup file.
 */
internal object SettingsBackupSchema {

    /** Answers the value to write for what a file said, or null when it is not acceptable. */
    fun interface Rule {
        fun accept(value: Value): Value?
    }

    private val BOOL = Rule { it as? Value.Bool }

    private fun intIn(range: IntRange) = Rule { value ->
        (value as? Value.IntValue)?.takeIf { it.value in range }
    }

    private fun text(check: (String) -> Boolean) = Rule { value ->
        (value as? Value.Text)?.takeIf { it.value.length <= MAX_TEXT && check(it.value) }
    }

    /** A set keeps the entries that are what it holds, so one bad line does not lose the list. */
    private fun setOf(check: (String) -> Boolean) = Rule { value ->
        (value as? Value.StringSetValue)?.let { set ->
            Value.StringSetValue(set.value.filterTo(LinkedHashSet(), check))
        }
    }

    private const val MAX_TEXT = 256 * 1024

    private const val PACKAGE = "[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)*"

    /** An app as every list here names one: the package, with its user in front for another user. */
    private val APP_KEY = Regex("^(\\d{1,6}:)?$PACKAGE$")
    private val WORD = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val LANGUAGE = Regex("^[A-Za-z0-9_-]{0,35}$")
    private val COLOR = Regex("^[A-Za-z0-9_#-]{0,64}$")
    private val REPOSITORY = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
    private val SERVICE_ID = Regex("^$PACKAGE/[A-Za-z0-9_.$]+$")

    fun isAppKey(value: String): Boolean = APP_KEY.matches(value)

    private val APPS = setOf(::isAppKey)

    private val ROTATIONS = setOf { entry ->
        isAppKey(entry.substringBefore('=')) &&
            RotationMode.entries.any { it.name == entry.substringAfter('=', "") }
    }

    private val KEYS: Map<String, Rule> = buildMap {
        listOf(
            // Core Shizuku settings
            "start_on_boot",
            "adb_without_developer_options",
            "adb_without_developer_options_after_start",
            "watchdog",
            "tcp_mode",
            "auto_disable_usb_debugging",
            "auto_disable_usb_debugging_after_start",
            "auto_disable_wireless_debugging",
            "auto_disable_wireless_debugging_after_start",
            "ringer_lock",
            "black_night_theme",
            "amoled_background_only",
            "high_contrast",
            "use_system_color",
            "always_show_navigation_bar",
            "show_scroll_to_top",
            "secure_quick_tiles",
            "require_grant_authentication",
            "legacy_pairing",
            "wait_for_wifi",
            "adb_fallback",
            "force_wireless_debugging",
            "persist_adb_port",
            "persist_adb_port_declined",
            "require_intent_token",
            // Labs switches
            "hiding_paused",
            "hiding_restart_on_open",
            "force_dark_enabled",
            "force_dark_system_theme",
            "rotation_enabled",
            // Module settings, never what is trusted
            "module_allow_background",
            "module_sort_a_to_z",
            "module_sort_z_to_a",
            "module_sort_size_low_to_high",
            "module_sort_size_high_to_low",
            "module_sort_enabled_first",
            "module_sort_action_first",
            "module_sort_webui_first",
            "module_repo_sort_a_to_z",
            "module_repo_sort_z_to_a",
            "module_repo_sort_stars_low_to_high",
            "module_repo_sort_stars_high_to_low",
        ).forEach { put(it, BOOL) }

        put("hiding_restore_delay_seconds", intIn(RestoreDelay.SECONDS))
        put("hiding_vpn_chosen", text(::isAppKey))
        put("night_mode", intIn(-1..3))
        put("update_mode", intIn(0..2))
        put("start_method", intIn(0..4))

        put("tcp_port", text { port -> port.toIntOrNull()?.let { it in 1..65535 } == true })
        put("language", text(LANGUAGE::matches))
        put("light_theme", text(WORD::matches))
        put("accent_color", text(COLOR::matches))
        put("palette_style", text(WORD::matches))
        put("system_start_method", text(WORD::matches))
        put("module_access_mode", text { it == ACCESS_SAFE || it == ACCESS_FULL })
        // Free text with separators of its own; its reader drops a record that is not whole.
        put("activities_saved", text { true })

        put("labs_pinned_apps", APPS)
        put("firewall_blocked_packages", APPS)
        put("firewall_mobile_only_packages", APPS)
        put("force_dark_apps", APPS)
        put("hiding_disabled_signals", setOf { name -> Signal.entries.any { it.name == name } })
        put("rotation_modes", ROTATIONS)
        put(AutoStartGate.MODES, setOf { entry ->
            AutoStartGate.isMode(entry.substringBefore('=')) && isAppKey(entry.substringAfter('=', ""))
        })
    }

    /** Keys that end in something: the rule for the value, and the one for what follows the prefix. */
    private class Prefix(val prefix: String, val rule: Rule, val suffix: (String) -> Boolean)

    private val PREFIXES = listOf(
        Prefix(
            "firewall_app_mode_",
            text { name -> FirewallAppMode.entries.any { it.name == name } },
            ::isAppKey
        ),
        Prefix("labs_gate_", BOOL, WORD::matches),
        Prefix("labs_kept_", APPS, WORD::matches),
        Prefix("labs_sort_order_", text(WORD::matches), WORD::matches),
        Prefix("labs_sort_keep_place_", BOOL, WORD::matches),
        Prefix("hiding_apps_", APPS) { name -> Signal.entries.any { it.name == name } },
        Prefix("module_source_", text(REPOSITORY::matches)) { it.isNotEmpty() && it.length <= 128 },
    )

    private fun ruleFor(key: String): Rule? = KEYS[key]
        ?: PREFIXES.firstOrNull { key.startsWith(it.prefix) && it.suffix(key.removePrefix(it.prefix)) }
            ?.rule

    /** Whether a backup is about [key] at all, which is what makes it one a restore replaces. */
    fun isSetting(key: String): Boolean =
        key in KEYS || PREFIXES.any { key.startsWith(it.prefix) }

    fun setting(key: String, value: Value): Value? = ruleFor(key)?.accept(value)

    private val ACCESSIBILITY: Map<String, Rule> = mapOf(
        ENABLED to BOOL,
        "auto_boot" to BOOL,
        PINNED to text { ids -> ids.split(':').all { it.isEmpty() || SERVICE_ID.matches(it) } },
    )

    fun isAccessibility(key: String): Boolean = key in ACCESSIBILITY

    fun accessibility(key: String, value: Value): Value? = ACCESSIBILITY[key]?.accept(value)

    fun isBookmarks(key: String): Boolean = key == BOOKMARKS

    /** The list as the shell stores it. Its reader drops an entry that is not one. */
    fun bookmarks(key: String, value: Value): Value? =
        if (isBookmarks(key)) text { true }.accept(value) else null

    /**
     * The security settings a restore leaves the phone with, for what it [had] and what the file
     * [wants].
     *
     * Restoring a file is one tap on a message about settings and lists, which is not somebody
     * deciding to stop asking for a token or to let modules run services. So a restore can tighten
     * any of these and loosen none: what the file asks for beyond that is left as it was, to be
     * changed by its own switch, where the question it comes with is asked.
     */
    fun guarded(had: Map<String, Any?>, wants: Map<String, Value>): Map<String, Value> = buildMap {
        fun had(key: String, default: Boolean) = had[key] as? Boolean ?: default
        fun wants(key: String, default: Boolean) = (wants[key] as? Value.Bool)?.value ?: default

        for ((key, default) in PROTECTIONS) {
            put(key, Value.Bool(had(key, default) || wants(key, false)))
        }

        val background = "module_allow_background"
        put(background, Value.Bool(had(background, false) && wants(background, false)))

        val mode = "module_access_mode"
        val full = had[mode] == ACCESS_FULL && (wants[mode] as? Value.Text)?.value == ACCESS_FULL
        put(mode, Value.Text(if (full) ACCESS_FULL else ACCESS_SAFE))
    }

    /** The switches that protect something while they are on, with what each one starts as. */
    private val PROTECTIONS = mapOf(
        "require_intent_token" to true,
        "require_grant_authentication" to false,
        "secure_quick_tiles" to false,
    )

    private const val ACCESS_SAFE = "safe"
    private const val ACCESS_FULL = "full"

    const val ENABLED = "enabled"
    const val PINNED = "pinned"
    const val BOOKMARKS = "bookmarks"
}
