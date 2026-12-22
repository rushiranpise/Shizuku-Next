package moe.shizuku.manager.manage

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Private DNS profiles as a file, and back again.
 *
 * The import reads the backup QuickTile Settings writes, because that is the file most people
 * already have: a root object whose `dns.hostnames` array holds each profile's `id`, `name`,
 * `hostname`, `isPredefined`, `isSelectedForCycle` and optional `descriptionResId`. It also
 * reads the legacy minified backups of QuickTile Settings 1.3 and 1.4, the backup from Private
 * DNS Quick Setting (`dnsProviders` with a `hostname` and optional `label`), and a bare array
 * or an object with only `hostnames` from this app or a hand-made list. A retired AdGuard
 * hostname becomes its current form, and one hostname is kept only once; a built-in profile
 * wins when a custom profile has the same hostname.
 *
 * The export writes the whole QuickTile Settings schema with its other sections set to their
 * defaults. That makes the file acceptable to its restore as well as to this app, while keeping
 * the DNS list the only thing this app actually owns.
 */
object PrivateDnsBackup {

    data class Decoded(
        val profiles: List<PrivateDns.Profile>,
        val skipped: Int
    )

    /** All hostnames in a file, or null when the text is not a recognizable profile file. */
    fun decode(text: String): Decoded? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null

        val root = runCatching {
            if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
        }.getOrNull() ?: return null

        if (root is JSONObject) {
            root.optJSONArray("dnsProviders")?.let { return decodeQuickSettingBackup(it) }
        }

        val array = when (root) {
            is JSONArray -> root
            is JSONObject -> root.optJSONObject("dns")?.optJSONArray("hostnames")
                ?: root.optJSONArray("hostnames")
                ?: legacyHostnamesArray(root)
                ?: return null

            else -> return null
        }

        val profiles = mutableListOf<PrivateDns.Profile>()
        val seenIds = mutableSetOf<String>()
        var customCount = 0
        var skipped = 0

        for (index in 0 until array.length()) {
            val rawItem = array.optJSONObject(index)
            if (rawItem == null) {
                skipped++
                continue
            }
            val item = normalizeLegacyEntry(rawItem)

            val rawId = if (item.isNull("id")) "" else item.optString("id")
            val descriptionResId = if (item.has("descriptionResId") && !item.isNull("descriptionResId")) {
                runCatching { item.getInt("descriptionResId") }.getOrNull()
            } else {
                null
            }

            // A predefined entry is rebuilt from QuickTile Settings' own defaults, as its restore
            // does. An unknown predefined id is dropped and does not count as a custom entry.
            if (item.optBoolean("isPredefined", false)) {
                val canonical = PrivateDns.predefinedDefault(rawId)
                if (canonical == null || !seenIds.add(canonical.id)) {
                    skipped++
                    continue
                }
                val collided = profiles.count {
                    !it.isPredefined && it.hostname.equals(canonical.hostname, ignoreCase = true)
                }
                if (collided > 0) {
                    profiles.removeAll {
                        !it.isPredefined &&
                            it.hostname.equals(canonical.hostname, ignoreCase = true)
                    }
                    customCount -= collided
                    skipped += collided
                }
                if (profiles.any { it.hostname.equals(canonical.hostname, ignoreCase = true) }) {
                    skipped++
                    continue
                }
                profiles += canonical.copy(
                    isSelectedForCycle = item.optBoolean("isSelectedForCycle", true),
                    descriptionResId = descriptionResId
                )
                continue
            }

            val name = item.optString("name").trim()
                .take(PrivateDns.MAX_PROFILE_NAME_LENGTH)
            val hostname = PrivateDns.migrateHostname(item.optString("hostname"))
            if (name.isEmpty() || !PrivateDns.isValidHostname(hostname) ||
                customCount >= PrivateDns.MAX_CUSTOM_PROFILES ||
                profiles.any { it.hostname.equals(hostname, ignoreCase = true) }
            ) {
                skipped++
                continue
            }

            // A custom entry may not borrow a built-in id, and a duplicate id gets a fresh one.
            var id = rawId.trim()
            if (id.isEmpty() || PrivateDns.isReservedId(id) || !seenIds.add(id)) {
                id = UUID.randomUUID().toString()
                while (PrivateDns.isReservedId(id) || !seenIds.add(id)) {
                    id = UUID.randomUUID().toString()
                }
            }
            customCount++

            profiles += PrivateDns.Profile(
                id = id,
                name = name,
                hostname = hostname,
                isPredefined = false,
                isSelectedForCycle = item.optBoolean("isSelectedForCycle", true),
                descriptionResId = null
            )
        }

        return Decoded(profiles, skipped)
    }

    /**
     * Reads Private DNS Quick Setting's backup: a `dnsProviders` array where each entry has a
     * `hostname` and an optional `label`, which becomes the profile name when it is not blank.
     * Its icon and shortcut fields are ignored here; the hostname list is what is shared.
     */
    private fun decodeQuickSettingBackup(array: JSONArray): Decoded {
        val profiles = mutableListOf<PrivateDns.Profile>()
        var skipped = 0

        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)
            if (item == null) {
                skipped++
                continue
            }

            val hostname = PrivateDns.migrateHostname(item.optString("hostname"))
            val label = if (item.isNull("label")) "" else item.optString("label").trim()
            val name = (label.ifEmpty { hostname })
                .take(PrivateDns.MAX_PROFILE_NAME_LENGTH)
            if (name.isEmpty() || !PrivateDns.isValidHostname(hostname) ||
                profiles.size >= PrivateDns.MAX_CUSTOM_PROFILES ||
                profiles.any { it.hostname.equals(hostname, ignoreCase = true) }
            ) {
                skipped++
                continue
            }

            profiles += PrivateDns.Profile(
                id = UUID.randomUUID().toString(),
                name = name,
                hostname = hostname,
                isPredefined = false,
                isSelectedForCycle = item.optBoolean("enabled", true),
                descriptionResId = null
            )
        }

        return Decoded(profiles, skipped)
    }

    /** The stored preference text: just the array of profiles. */
    internal fun encodeStored(profiles: List<PrivateDns.Profile>): String {
        val array = JSONArray()
        profiles.forEach { array.put(profileJson(it)) }
        return array.toString()
    }

    /**
     * The backup file, in the shape QuickTile Settings reads.
     *
     * [requireUnlock] carries this app's secure quick tiles choice into the DNS section. All
     * other QuickTile-specific options are written with the defaults its own backup uses.
     */
    fun encodeExport(
        profiles: List<PrivateDns.Profile>,
        nowMillis: Long,
        requireUnlock: Boolean
    ): String {
        val hostnames = JSONArray()
        profiles.forEach { hostnames.put(profileJson(it)) }

        val dns = JSONObject()
            .put("toggleOff", true)
            .put("toggleAuto", true)
            .put("hostnames", hostnames)
            .put("sortMode", "alphabetical")
            .put("enableAutoRevert", false)
            .put("autoRevertDelaySeconds", 5)
            .put("requireUnlock", requireUnlock)
            .put("vpnDetectionEnabled", false)
            .put("vpnDetectionMode", "tile_only")
            .put("networkTypeDetectionEnabled", false)
            .put("networkTypeDetectionMode", "tile_only")
            .put("dnsStateOnWifi", "off")
            .put("wifiNetworkRulesEnabled", false)
            .put("wifiNetworkRules", JSONArray())
            .put("knownWifiNetworks", JSONArray())
            .put("dnsStateOnMobile", "opportunistic")

        val usb = JSONObject()
            .put("toggleEnable", true)
            .put("toggleDisable", true)
            .put("alsoHideDevOptions", false)
            .put("allowWithoutDevOptions", false)
            .put("alsoDisableWirelessDebugging", false)
            .put("enableAutoRevert", false)
            .put("autoRevertDelaySeconds", 5)
            .put("requireUnlock", false)

        val shortcuts = JSONObject()
            .put("enabledShortcutIds", JSONArray())
            .put("favoriteShortcutIds", JSONArray())
            .put("allowPinnedShortcutsWhenDisabled", false)

        val root = JSONObject()
            .put("schemaVersion", 1)
            .put("exportedAtEpochMillis", nowMillis)
            .put("exportedAtIso8601", isoTimestamp(nowMillis))
            .put("dns", dns)
            .put("usb", usb)
            .put("shortcuts", shortcuts)
            .put("features", JSONObject())

        return root.toString(2)
    }

    private fun profileJson(profile: PrivateDns.Profile): JSONObject {
        val item = JSONObject()
            .put("id", profile.id)
            .put("name", profile.name)
            .put("hostname", profile.hostname)
            .put("isPredefined", profile.isPredefined)
            .put("isSelectedForCycle", profile.isSelectedForCycle)
        profile.descriptionResId?.let { item.put("descriptionResId", it) }
        return item
    }

    private fun isoTimestamp(millis: Long): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date(millis))
    }

    private val LEGACY_ROOT_KEYS = setOf("a", "b", "c", "d", "e", "f")
    private val LEGACY_ENTRY_KEYS = setOf("a", "b", "c", "d", "e", "f")

    /** QuickTile Settings 1.3 and 1.4 wrote minified field names into their backups. */
    private fun legacyHostnamesArray(root: JSONObject): JSONArray? {
        if (root.has("schemaVersion")) return null
        val keys = root.keys()
        val present = mutableSetOf<String>()
        while (keys.hasNext()) present += keys.next()
        if (present != LEGACY_ROOT_KEYS) return null
        return root.optJSONObject("c")?.optJSONArray("c")
    }

    private fun normalizeLegacyEntry(item: JSONObject): JSONObject {
        val keys = item.keys()
        while (keys.hasNext()) {
            if (keys.next() !in LEGACY_ENTRY_KEYS) return item
        }
        val name = item.opt("b") as? String ?: return item
        val hostname = item.opt("c") as? String ?: return item
        val stable = JSONObject()
            .put("id", item.opt("a") as? String ?: "")
            .put("name", name)
            .put("hostname", hostname)
            .put("isPredefined", item.opt("d") as? Boolean ?: false)
            .put("isSelectedForCycle", item.opt("e") as? Boolean ?: true)
        (item.opt("f") as? Number)?.let { stable.put("descriptionResId", it.toInt()) }
        return stable
    }
}
