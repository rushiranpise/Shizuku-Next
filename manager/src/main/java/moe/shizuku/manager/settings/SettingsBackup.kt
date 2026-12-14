package moe.shizuku.manager.settings

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.accessibility.AccessibilityKeepAlive
import moe.shizuku.manager.accessibility.AccessibilityKeepAliveService
import moe.shizuku.manager.accessibility.AccessibilitySettings
import moe.shizuku.manager.accessibility.canonicalAccessibilityId
import moe.shizuku.manager.manage.AutoStartGate
import moe.shizuku.manager.manage.FirewallKey
import moe.shizuku.manager.manage.PackageTools
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.service.RingerLockService
import moe.shizuku.manager.shell.ShellBookmarks
import moe.shizuku.manager.utils.readAtMost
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

    /** Far more than every list here could hold, and little enough to read into memory. */
    private const val MAX_FILE_BYTES = 4 * 1024 * 1024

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
            val settings = encode(
                ShizukuSettings.getPreferences(),
                SettingsBackupSchema::isSetting,
                SettingsBackupSchema::setting
            )
            val accessibility = encode(
                accessibilityPreferences(context),
                SettingsBackupSchema::isAccessibility,
                SettingsBackupSchema::accessibility
            )
            val bookmarks = encode(
                bookmarkPreferences(context),
                SettingsBackupSchema::isBookmarks,
                SettingsBackupSchema::bookmarks
            )
            val autostart = if (shellAvailable()) {
                // Every user, not the reader's: a work copy is its own autostart entry.
                // What the autostart screen shows as blocked, which is more than the denied ones.
                AutoStartGate.restrictions()?.blocked
                    ?: PackageTools.readOpDeniedInstalledKeys(context, AutoStartGate.OP)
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
                ?.use { String(it.readAtMost(MAX_FILE_BYTES), Charsets.UTF_8) }
                ?: return@runCatching null

            val root = JSONObject(text)
            if (root.optString(KEY_FORMAT) != FORMAT) return@runCatching null
            if (root.optInt(KEY_VERSION, -1) != VERSION) return@runCatching null

            val settings = decode(root.getJSONObject(KEY_SETTINGS), SettingsBackupSchema::setting)
                ?: return@runCatching null
            val accessibility = root.optJSONObject(KEY_ACCESSIBILITY)
                ?.let { decode(it, SettingsBackupSchema::accessibility) }
                ?: emptyMap()
            val bookmarks = if (root.has(KEY_BOOKMARKS)) {
                decode(root.getJSONObject(KEY_BOOKMARKS), SettingsBackupSchema::bookmarks)
                    ?: return@runCatching null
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
     *
     * Two things are never taken from the file: a security setting looser than the one in force,
     * and the accessibility lock being on. See [SettingsBackupSchema.guarded] and
     * [restoreAccessibility].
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

        // Only what is denied is ever allowed again, since an older backup lists nothing else. An
        // app restricted in another way is left as it is, whether or not the backup names it.
        val blockedNow = oldAutostart.orEmpty() +
            (if (oldAutostart != null) AutoStartGate.restrictions()?.blocked else null).orEmpty()

        val editor = preferences.edit()
        val current = preferences.all
        current.keys.filter(SettingsBackupSchema::isSetting).forEach(editor::remove)

        var applied = backup.settings.size
        (backup.settings + SettingsBackupSchema.guarded(current, backup.settings))
            .forEach { (key, value) -> value.write(editor, key) }
        if (!editor.commit()) return@synchronized null

        // Backups made before these two were written correctly hold an empty object for each, which
        // is nothing recorded rather than a list that was empty: the ones here are left alone.
        if (backup.accessibility.isNotEmpty()) {
            if (restoreAccessibility(context, backup.accessibility)) {
                applied += backup.accessibility.size
            } else {
                // The rest of the backup is in place by now and is worth keeping.
                Diag.warn("SettingsBackup", "The accessibility services were left as they were")
            }
        }

        backup.bookmarks?.takeIf { it.isNotEmpty() }?.let { bookmarks ->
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

        if (backup.autostart != null && oldAutostart != null) {
            // The keys name the user as well as the package. A backup written before that holds
            // bare package names, and those parse as the owner's, which is where they were from.
            (oldAutostart - backup.autostart).forEach { key ->
                PackageTools.setOpBlocked(
                    context, FirewallKey.packageOf(key), AutoStartGate.OP, false,
                    FirewallKey.userIdOf(key)
                )
            }
            (backup.autostart - blockedNow).forEach { key ->
                PackageTools.setOpBlocked(
                    context, FirewallKey.packageOf(key), AutoStartGate.OP, true,
                    FirewallKey.userIdOf(key)
                )
            }
        }

        applied
    }.also { applied ->
        // The firewall list is this app's own record; the platform has to be asked to apply it.
        if (applied != null) PackageTools.reapplyNetworkBlocked(context)
    }

    /**
     * Puts back which accessibility services were locked on, without locking them on.
     *
     * An accessibility service sees the screen and can act on it, and the lock is what switches one
     * on through the server with nobody asked. A file naming a service is not the person holding
     * the phone choosing it, so the choice comes back - of the services that are installed here -
     * and the lock itself is theirs to switch on again, unless it was already on over these very
     * services.
     *
     * Answers whether it did. Not knowing what is installed changes nothing: taken for nothing
     * being installed, it would drop every service there is.
     */
    private fun restoreAccessibility(context: Context, values: Map<String, Value>): Boolean {
        val installed = runCatching { AccessibilitySettings.installed(context) }
            .onFailure { Diag.warn("SettingsBackup", "The accessibility services could not be read", it) }
            .getOrElse { return false }
            .mapTo(HashSet()) { canonicalAccessibilityId(it.id) }
        val pinned = (values[SettingsBackupSchema.PINNED] as? Value.Text)?.value.orEmpty()
            .split(':')
            .filter { it.isNotBlank() }
            .mapTo(LinkedHashSet(), ::canonicalAccessibilityId)
            .filterTo(LinkedHashSet()) { it in installed }
        val stays = AccessibilityKeepAlive.isEnabled(context) &&
            (values[SettingsBackupSchema.ENABLED] as? Value.Bool)?.value == true &&
            AccessibilityKeepAlive.pinned(context).containsAll(pinned)

        val editor = accessibilityPreferences(context).edit().clear()
        (values + mapOf(
            SettingsBackupSchema.PINNED to Value.Text(pinned.joinToString(":")),
            SettingsBackupSchema.ENABLED to Value.Bool(stays),
        )).forEach { (key, value) -> value.write(editor, key) }
        return editor.commit()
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

    private fun shellAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    private fun decodePackages(array: JSONArray): Set<String>? {
        val packages = mutableSetOf<String>()
        for (index in 0 until array.length()) {
            val packageName = array.opt(index) as? String ?: return null
            if (SettingsBackupSchema.isAppKey(packageName)) packages.add(packageName)
        }
        return packages
    }

    /** What [preferences] holds that a restore would take back, so neither half drops a key alone. */
    private fun encode(
        preferences: SharedPreferences,
        belongs: (String) -> Boolean,
        accept: (String, Value) -> Value?
    ): JSONObject {
        val result = JSONObject()
        preferences.all.forEach { (key, value) ->
            if (!belongs(key)) return@forEach
            val encoded = encodeValue(value) ?: return@forEach
            if (decodeValue(encoded)?.let { accept(key, it) } != null) result.put(key, encoded)
        }
        return result
    }

    /** The acceptable values in [json], or null when it is not shaped like a backup at all. */
    private fun decode(
        json: JSONObject,
        accept: (String, Value) -> Value?
    ): Map<String, Value>? {
        val result = mutableMapOf<String, Value>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = json.optJSONObject(key)?.let(::decodeValue) ?: return null
            accept(key, value)?.let { result[key] = it }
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
            "boolean" -> (json.opt(KEY_VALUE) as? Boolean)?.let { Value.Bool(it) }
            "string" -> (json.opt(KEY_VALUE) as? String)?.let { Value.Text(it) }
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
