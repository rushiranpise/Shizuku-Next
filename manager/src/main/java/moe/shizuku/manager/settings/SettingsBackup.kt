package moe.shizuku.manager.settings

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.accessibility.AccessibilityKeepAlive
import moe.shizuku.manager.accessibility.AccessibilityKeepAliveService
import moe.shizuku.manager.authorization.ApiScopes
import moe.shizuku.manager.dhizuku.DhizukuMode
import moe.shizuku.manager.manage.AutoStartGate
import moe.shizuku.manager.manage.FirewallKey
import moe.shizuku.manager.manage.PackageTools
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.service.RingerLockService
import moe.shizuku.manager.shell.ShellBookmarks
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.worker.UpdateCheckWorker
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A file the user can keep of everything they configured, and put back after a reinstall.
 *
 * The preference files are written by name rather than through the app's own getters, because
 * this has to include the Labs lists, the accessibility locks and the shell's bookmarks, and not
 * the shell's history. Runtime bookkeeping - the auth token, the ADB key, the last port, the last
 * boot, the hiding originals - is left out on purpose: those are facts about this install, not
 * settings.
 *
 * The Dhizuku switches (KEY_DHIZUKU_MODE and the limited mode and manual-off keys) are user
 * settings and travel in the file. The grants file and the owner role stay on this device, and
 * after a restore sharing is put back in step with whichever owner this install has.
 */
object SettingsBackup {

    private const val FORMAT = "shizuku-next-settings"
    private const val VERSION = 1

    private const val KEY_FORMAT = "format"
    private const val KEY_VERSION = "version"
    private const val KEY_EXPORTED_AT = "exportedAt"
    private const val KEY_APP_VERSION = "appVersion"
    private const val KEY_SETTINGS = "settings"
    private const val KEY_ACCESSIBILITY = "accessibility"
    private const val KEY_BOOKMARKS = "bookmarks"
    private const val KEY_AUTOSTART = "autostart"
    private const val KEY_TYPE = "type"
    private const val KEY_VALUE = "value"

    /**
     * Keys that describe what the app is doing right now, or that must not travel in a plain file.
     *
     * The ADB private key and the intent auth token are per-install credentials. The rest are
     * observations - boot count, the last port, whether a hiding operation is in progress - and
     * restoring an old observation would make the app act on something that is no longer true.
     */
    private val EXCLUDED_KEYS = setOf(
        "adbkey",
        // The software fallback is the other half of "adbkey": exporting it alone would put the
        // AES key in a plain file, and restoring it alone would point the app at a key that
        // cannot open the ciphertext this install holds.
        "adbkey_encryption_mode",
        "adbkey_software_key",
        "auth_token",
        "boot_count",
        "force_dark_applied",
        "force_dark_saved_night_mode",
        "hiding_paused",
        "hiding_since",
        "hiding_vpn_client",
        "hotspot_displaces_wifi_build",
        // Incomplete AppOps writes belong to the current device.
        AutoStartGate.PENDING,
        AutoStartGate.DISARMING,
        "last_notified_update",
        "last_adb_port",
        "last_adb_port_boot",
        "last_adb_transport",
        "last_verified_adb_port",
        "manually_stopped",
        "mode",
        // Owner activation bookkeeping describes this device, not a setting.
        "owner_activation_baseline",
        "owner_activation_setup_flip_user",
        "persist_adb_port",
        "persist_adb_port_auto",
        "persist_adb_port_declined",
        "persist_adb_port_refused_build",
        "running_start_method",
        "ringer_lock_mode",
        "server_ran_since_boot",
        "setup_done"
    )

    /** The values remembered to put a hidden setting back, which are not settings themselves. */
    private val EXCLUDED_PREFIXES = listOf("hiding_originals_")

    private val PACKAGE_HANDLER_KEYS = setOf(
        ShizukuSettings.Keys.KEY_USE_DEFAULT_PACKAGE_HANDLER,
        ShizukuSettings.Keys.KEY_USE_DEFAULT_HANDLER_FOR_SPLITS
    )

    data class Backup(
        val settings: Map<String, Value>,
        val accessibility: Map<String, Value>,
        val exportedAt: String?,
        /** Null means it was not read because Shizuku was not running, so do not touch it. */
        val autostart: Set<String>? = null,
        /** Null means the backup predates bookmark support, so leave the current list alone. */
        val bookmarks: Map<String, Value>? = null
    ) {
        val count: Int
            get() = settings.size + accessibility.size + (bookmarks?.size ?: 0) +
                if (autostart != null) 1 else 0
    }

    sealed interface Value {
        fun write(editor: SharedPreferences.Editor, key: String)

        data class Bool(val value: Boolean) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putBoolean(key, value)
            }
        }

        data class Text(val value: String) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putString(key, value)
            }
        }

        data class IntValue(val value: Int) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putInt(key, value)
            }
        }

        data class LongValue(val value: Long) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putLong(key, value)
            }
        }

        data class FloatValue(val value: Float) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putFloat(key, value)
            }
        }

        data class StringSetValue(val value: Set<String>) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putStringSet(key, value)
            }
        }
    }

    /** A name that says what the file is and when it was made. */
    fun fileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        return "shizuku-next-settings-$stamp.json"
    }

    /** Writes the current settings to [uri], returning how many were written, or null on failure. */
    fun export(context: Context, uri: Uri): Int? {
        return runCatching {
            val settings = encode(ShizukuSettings.getPreferences())
            val accessibility = encode(accessibilityPreferences(context))
            val bookmarks = encode(bookmarkPreferences(context))
            val autostart = if (shellAvailable()) {
                // Every user, not the reader's: a work copy is its own autostart entry.
                PackageTools.readOpDeniedInstalledKeys(context, AutoStartGate.OP)
            } else {
                null
            }
            val root = JSONObject()
                .put(KEY_FORMAT, FORMAT)
                .put(KEY_VERSION, VERSION)
                .put(KEY_EXPORTED_AT, SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
                .put(KEY_APP_VERSION, BuildConfig.VERSION_NAME)
                .put(KEY_SETTINGS, settings)
                .put(KEY_ACCESSIBILITY, accessibility)
                .put(KEY_BOOKMARKS, bookmarks)
            autostart?.let { root.put(KEY_AUTOSTART, JSONArray(it.sorted())) }

            context.contentResolver.openOutputStream(uri)?.use { output ->
                output.write(root.toString(2).toByteArray(Charsets.UTF_8))
            } ?: return@runCatching null

            settings.length() + accessibility.length() + bookmarks.length() +
                if (autostart != null) 1 else 0
        }.getOrNull()
    }

    /** Reads a backup chosen by the user, or null when the file is not one of ours. */
    fun read(context: Context, uri: Uri): Backup? {
        return runCatching {
            val text = context.contentResolver.openInputStream(uri)
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
                ?: return@runCatching null

            val root = JSONObject(text)
            if (root.optString(KEY_FORMAT) != FORMAT) return@runCatching null
            if (root.optInt(KEY_VERSION, -1) != VERSION) return@runCatching null

            val entries = root.getJSONObject(KEY_SETTINGS)
            val settings = decode(entries) ?: return@runCatching null
            // optBoolean also accepts strings. Only an explicit boolean may enable external handoff.
            for (key in PACKAGE_HANDLER_KEYS) {
                val value = settings[key] ?: continue
                if (value !is Value.Bool || entries.getJSONObject(key).opt(KEY_VALUE) !is Boolean) {
                    return@runCatching null
                }
            }
            val accessibility = root.optJSONObject(KEY_ACCESSIBILITY)?.let(::decode) ?: emptyMap()
            val bookmarks = if (root.has(KEY_BOOKMARKS)) {
                decode(root.getJSONObject(KEY_BOOKMARKS)) ?: return@runCatching null
            } else {
                null
            }
            val exportedAt = root.optString(KEY_EXPORTED_AT, "").takeIf { it.isNotEmpty() }
            val autostart = root.optJSONArray(KEY_AUTOSTART)?.let { array ->
                decodePackages(array) ?: return@runCatching null
            }
            Backup(settings, accessibility, exportedAt, autostart, bookmarks)
        }.getOrNull()
    }

    /**
     * Replaces the current settings with [backup].
     *
     * Existing user-facing keys are removed first, not the whole preference file: clearing it
     * would also take the auth token and the ADB key, which are deliberately not in the backup.
     */
    fun apply(context: Context, backup: Backup): Int? = synchronized(AutoStartGate) {
        val preferences = ShizukuSettings.getPreferences()
        // The backup covers the current user's AppOps, but local recovery can span profiles.
        if (preferences.contains(AutoStartGate.DISARMING) ||
            !preferences.getStringSet(AutoStartGate.PENDING, null).isNullOrEmpty()
        ) {
            Diag.warn("SettingsBackup", "Finish the pending autostart operation before restoring a backup")
            return@synchronized null
        }
        val oldAutostart = if (backup.autostart != null && shellAvailable()) {
            PackageTools.readOpDeniedInstalledKeys(context, AutoStartGate.OP)
        } else {
            null
        }

        val editor = preferences.edit()
        preferences.all.keys.filter(::isEligible).forEach(editor::remove)
        val settings = backup.settings.filterKeys(::isEligible)
        settings.forEach { (key, value) -> value.write(editor, key) }
        if (!editor.commit()) return@synchronized null

        var applied = settings.size
        val accessibility = accessibilityPreferences(context)
        val accessibilityEditor = accessibility.edit().clear()
        backup.accessibility.forEach { (key, value) ->
            value.write(accessibilityEditor, key)
            applied++
        }
        if (!accessibilityEditor.commit()) return@synchronized null

        backup.bookmarks?.let { bookmarks ->
            val bookmarksEditor = bookmarkPreferences(context).edit().clear()
            bookmarks.forEach { (key, value) ->
                value.write(bookmarksEditor, key)
                applied++
            }
            if (!bookmarksEditor.commit()) return@synchronized null
        }

        // Put the services that are driven by these preferences back in step with them.
        ShizukuSettings.updateBootReceiver(context)
        ShizukuSettings.setWatchdog(context, ShizukuSettings.getWatchdog())
        AccessibilityKeepAliveService.refresh(context)
        HidingWatchService.refresh(context)
        RingerLockService.refresh(context)
        UpdateCheckWorker.schedule(context)
        DhizukuMode.syncSharingWithOwner(context)

        if (backup.autostart != null && oldAutostart != null) {
            // The keys name the user as well as the package. A backup written before that holds
            // bare package names, and those parse as the owner's, which is where they were from.
            (oldAutostart - backup.autostart).forEach { key ->
                PackageTools.setOpBlocked(
                    context, FirewallKey.packageOf(key), AutoStartGate.OP, false,
                    FirewallKey.userIdOf(key)
                )
            }
            (backup.autostart - oldAutostart).forEach { key ->
                PackageTools.setOpBlocked(
                    context, FirewallKey.packageOf(key), AutoStartGate.OP, true,
                    FirewallKey.userIdOf(key)
                )
            }
        }

        applied
    }.also { applied ->
        // The firewall list is this app's own record; the platform has to be asked to apply it.
        // The API scope rules also live in preferences, so push the restored rules to the server.
        if (applied != null) {
            PackageTools.reapplyNetworkBlocked(context)
            ApiScopes.scheduleSync()
        }
    }

    private fun accessibilityPreferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(
            AccessibilityKeepAlive.FILE,
            Context.MODE_PRIVATE
        )

    private fun bookmarkPreferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(
            ShellBookmarks.PREFS,
            Context.MODE_PRIVATE
        )

    private fun isEligible(key: String): Boolean =
        key !in EXCLUDED_KEYS && EXCLUDED_PREFIXES.none { key.startsWith(it) }

    private fun shellAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    private fun decodePackages(array: JSONArray): Set<String>? {
        val packages = mutableSetOf<String>()
        for (index in 0 until array.length()) {
            val packageName = array.opt(index) as? String ?: return null
            if (packageName.isNotBlank()) packages.add(packageName)
        }
        return packages
    }

    private fun encode(preferences: SharedPreferences): JSONObject {
        val result = JSONObject()
        preferences.all.forEach { (key, value) ->
            if (!isEligible(key)) return@forEach
            encodeValue(value)?.let { result.put(key, it) }
        }
        return result
    }

    private fun decode(json: JSONObject): Map<String, Value>? {
        val result = mutableMapOf<String, Value>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = json.optJSONObject(key)?.let(::decodeValue) ?: return null
            result[key] = value
        }
        return result
    }

    private fun encodeValue(value: Any?): JSONObject? {
        return when (value) {
            is Boolean -> JSONObject().put(KEY_TYPE, "boolean").put(KEY_VALUE, value)
            is String -> JSONObject().put(KEY_TYPE, "string").put(KEY_VALUE, value)
            is Int -> JSONObject().put(KEY_TYPE, "int").put(KEY_VALUE, value)
            is Long -> JSONObject().put(KEY_TYPE, "long").put(KEY_VALUE, value)
            is Float -> value.takeIf { it.isFinite() }?.let { finite ->
                JSONObject().put(KEY_TYPE, "float").put(KEY_VALUE, finite)
            }

            is Set<*> -> {
                val strings = value.mapNotNull { it as? String }
                if (strings.size != value.size) return null
                JSONObject()
                    .put(KEY_TYPE, "string_set")
                    .put(KEY_VALUE, JSONArray(strings.sorted()))
            }

            else -> null
        }
    }

    private fun decodeValue(json: JSONObject): Value? {
        if (!json.has(KEY_VALUE)) return null

        return when (json.optString(KEY_TYPE)) {
            "boolean" -> Value.Bool(json.optBoolean(KEY_VALUE))
            "string" -> Value.Text(json.optString(KEY_VALUE))
            "int" -> (json.opt(KEY_VALUE) as? Number)?.let { Value.IntValue(it.toInt()) }
            "long" -> (json.opt(KEY_VALUE) as? Number)?.let { Value.LongValue(it.toLong()) }
            "float" -> (json.opt(KEY_VALUE) as? Number)
                ?.let { it.toFloat().takeIf { value -> value.isFinite() } }
                ?.let { Value.FloatValue(it) }

            "string_set" -> {
                val array = json.optJSONArray(KEY_VALUE) ?: return null
                val values = mutableSetOf<String>()
                for (index in 0 until array.length()) {
                    val item = array.opt(index) as? String ?: return null
                    values.add(item)
                }
                Value.StringSetValue(values)
            }

            else -> null
        }
    }
}
