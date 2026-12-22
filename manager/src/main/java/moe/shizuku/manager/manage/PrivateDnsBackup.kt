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
 * `hostname`, `isPredefined`, `isSelectedForCycle` and optional `descriptionResId`. A bare array
 * or an object with only `hostnames` is read too, so a smaller file from this app or a hand-made
 * list imports the same way.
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

        val array = when (root) {
            is JSONArray -> root
            is JSONObject -> root.optJSONObject("dns")?.optJSONArray("hostnames")
                ?: root.optJSONArray("hostnames")
                ?: return null

            else -> return null
        }

        val profiles = mutableListOf<PrivateDns.Profile>()
        val seenIds = mutableSetOf<String>()
        var customCount = 0
        var skipped = 0

        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)
            if (item == null) {
                skipped++
                continue
            }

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
                profiles += canonical.copy(
                    isSelectedForCycle = item.optBoolean("isSelectedForCycle", true),
                    descriptionResId = descriptionResId
                )
                continue
            }

            val name = item.optString("name").trim()
                .take(PrivateDns.MAX_PROFILE_NAME_LENGTH)
            val hostname = PrivateDns.normalizeHostname(item.optString("hostname"))
            if (name.isEmpty() || !PrivateDns.isValidHostname(hostname) ||
                customCount >= PrivateDns.MAX_CUSTOM_PROFILES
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
}
