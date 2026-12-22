package moe.shizuku.manager.manage

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.TileService
import java.net.IDN
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.service.PrivateDnsTileService
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.runShellCommand

/**
 * Private DNS on Android 9 and newer: the system mode, the saved hostnames, and the bridge
 * between them and the quick settings tile.
 *
 * The phone's global settings are the truth for what is active. The saved profiles are only the
 * list of choices a person wants in the app and the tile; a hostname that was set somewhere else
 * still reads and still shows as the current DNS.
 */
object PrivateDns {

    const val KEY_MODE = "private_dns_mode"
    const val KEY_SPECIFIER = "private_dns_specifier"

    private const val PREF_PROFILES = "private_dns_profiles"
    internal const val MAX_PROFILE_NAME_LENGTH = 80
    internal const val MAX_CUSTOM_PROFILES = 250
    private const val MAX_HOSTNAME_LENGTH = 253
    private const val MAX_LABEL_LENGTH = 63
    private const val DOT_PORT = 853
    private const val LEGACY_ADGUARD_HOSTNAME = "dns.adguard.com"
    private const val CURRENT_ADGUARD_HOSTNAME = "dns.adguard-dns.com"

    private data class Predefined(val name: String, val hostname: String)

    // The three built-ins QuickTile Settings defines. Its restore drops a custom profile that
    // borrows one of these ids and a predefined profile whose id it does not know, so the same
    // rules are kept here to make a file behave the same in both apps.
    private val PREDEFINED = mapOf(
        "adguard_default" to Predefined("AdGuard DNS", "dns.adguard-dns.com"),
        "cloudflare_default" to Predefined("Cloudflare (1.1.1.1)", "one.one.one.one"),
        "quad9_default" to Predefined("Quad9 Security", "dns.quad9.net")
    )

    /** Private DNS became a system setting in Android 9 (API 28). */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    enum class Mode(val value: String) {
        OFF("off"),
        AUTO("opportunistic"),
        HOSTNAME("hostname")
    }

    data class State(val mode: Mode, val hostname: String = "")

    /** Why a hostname field is not acceptable, for a useful error under the field. */
    enum class HostnameProblem {
        NONE,
        EMPTY,
        IP_ADDRESS,
        URL_SCHEME,
        URL_PATH,
        PORT,
        INVALID
    }

    /**
     * One saved DNS choice. [isPredefined], [isSelectedForCycle] and [descriptionResId] are kept
     * so a file from QuickTile Settings reads in and writes back out with the same fields.
     */
    data class Profile(
        val id: String,
        val name: String,
        val hostname: String,
        val isPredefined: Boolean = false,
        val isSelectedForCycle: Boolean = true,
        val descriptionResId: Int? = null
    )

    /** The phone's current Private DNS setting, or null below Android 9. */
    fun readState(context: Context = ShizukuApplication.appContext): State? {
        if (!isSupported()) return null
        val rawMode = readGlobal(context, KEY_MODE)?.trim()?.lowercase(Locale.ROOT)
        val rawHost = readGlobal(context, KEY_SPECIFIER)?.trim().orEmpty()
        val mode = when (rawMode) {
            "off" -> Mode.OFF
            "hostname" -> Mode.HOSTNAME
            "opportunistic", "auto", "", null -> Mode.AUTO
            else -> Mode.AUTO
        }
        return State(mode, rawHost)
    }

    /** Whether the current setting is the custom hostname on [profile]. */
    fun isActive(state: State?, profile: Profile): Boolean =
        state?.mode == Mode.HOSTNAME &&
            state.hostname.equals(profile.hostname, ignoreCase = true)

    fun activeProfile(state: State?, profiles: List<Profile>): Profile? {
        if (state?.mode != Mode.HOSTNAME || state.hostname.isEmpty()) return null
        return profiles.firstOrNull { it.hostname.equals(state.hostname, ignoreCase = true) }
    }

    /** The built-in profile for [id], or null when [id] is not one QuickTile Settings knows. */
    internal fun predefinedDefault(id: String): Profile? =
        PREDEFINED[id]?.let { entry ->
            Profile(
                id = id,
                name = entry.name,
                hostname = entry.hostname,
                isPredefined = true,
                isSelectedForCycle = true,
                descriptionResId = null
            )
        }

    internal fun isReservedId(id: String): Boolean = id in PREDEFINED

    /** The list order both the app and the picker show: built-ins first, then by name. */
    fun sortedProfiles(profiles: List<Profile>): List<Profile> = profiles.sortedWith(
        compareBy(
            { !it.isPredefined },
            { it.name.trim().lowercase(Locale.ROOT) },
            { it.hostname.lowercase(Locale.ROOT) },
            { it.id }
        )
    )

    /**
     * Changes the phone's Private DNS mode, or sets a custom hostname.
     *
     * The app's own WRITE_SECURE_SETTINGS grant is tried first so the tile keeps working after
     * Shizuku stops. A running server is the fallback: it is shell and can write these settings
     * where the app has no grant yet. Every write is read back, and a write that cannot be
     * confirmed is reported as a failure.
     */
    fun applyState(context: Context, target: State): Boolean {
        if (!isSupported()) return false

        val wanted = when (target.mode) {
            Mode.HOSTNAME -> {
                val host = normalizeHostname(target.hostname)
                if (!isValidHostname(host)) return false
                State(Mode.HOSTNAME, host)
            }

            else -> State(target.mode, "")
        }

        val direct = runCatching {
            val resolver = context.contentResolver
            if (wanted.mode == Mode.HOSTNAME) {
                Settings.Global.putString(resolver, KEY_SPECIFIER, wanted.hostname)
            }
            Settings.Global.putString(resolver, KEY_MODE, wanted.mode.value)
        }.isSuccess

        if (direct && matches(readState(context), wanted)) {
            updateTile(context)
            return true
        }

        if (Looper.myLooper() != Looper.getMainLooper()) {
            val command = if (wanted.mode == Mode.HOSTNAME) {
                "settings put global $KEY_SPECIFIER ${wanted.hostname}; " +
                    "settings put global $KEY_MODE ${wanted.mode.value}"
            } else {
                "settings put global $KEY_MODE ${wanted.mode.value}"
            }
            runCatching { runShellCommand(command) }
            if (matches(readState(context), wanted)) {
                updateTile(context)
                return true
            }
        }

        Diag.warn("PrivateDns", "Could not apply Private DNS mode ${wanted.mode}")
        return false
    }

    /** The saved profiles, in the order they were stored. */
    @Synchronized
    fun profiles(): List<Profile> {
        val raw = ShizukuSettings.getPreferences().getString(PREF_PROFILES, null) ?: return emptyList()
        return PrivateDnsBackup.decode(raw)?.profiles.orEmpty()
    }

    /** Replaces the saved profiles, keeping only valid entries. */
    @Synchronized
    fun replaceProfiles(profiles: List<Profile>) {
        val clean = cleanProfiles(profiles)
        ShizukuSettings.getPreferences().edit()
            .putString(PREF_PROFILES, PrivateDnsBackup.encodeStored(clean))
            .apply()
        updateTile(ShizukuApplication.appContext)
    }

    /** Whether another saved profile already uses [hostname]. */
    fun hasHostname(profiles: List<Profile>, hostname: String, exceptId: String? = null): Boolean {
        val host = normalizeHostname(hostname)
        return profiles.any {
            it.id != exceptId && it.hostname.equals(host, ignoreCase = true)
        }
    }

    /**
     * Adds a profile, answering the stored copy, or null when the name or hostname is not valid,
     * the hostname already has a saved profile, or the list already has the most custom profiles
     * a QuickTile Settings restore keeps.
     */
    @Synchronized
    fun addProfile(name: String, hostname: String): Profile? {
        val cleanName = cleanName(name)
        val cleanHost = normalizeHostname(hostname)
        if (cleanName.isEmpty() || !isValidHostname(cleanHost)) return null
        val current = profiles()
        if (hasHostname(current, cleanHost)) return null
        if (current.count { !it.isPredefined } >= MAX_CUSTOM_PROFILES) return null
        val profile = Profile(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            hostname = cleanHost
        )
        replaceProfiles(current + profile)
        return profile
    }

    /**
     * Changes the name or hostname of a saved profile.
     *
     * Editing one of QuickTile Settings' built-ins makes it a custom profile with a new id, so
     * the edit is not undone the next time either app reconciles a predefined entry.
     */
    @Synchronized
    fun updateProfile(id: String, name: String, hostname: String): Profile? {
        val cleanName = cleanName(name)
        val cleanHost = normalizeHostname(hostname)
        if (cleanName.isEmpty() || !isValidHostname(cleanHost)) return null
        val current = profiles()
        val old = current.firstOrNull { it.id == id } ?: return null
        if (hasHostname(current, cleanHost, exceptId = id)) return null
        val updated = if (old.isPredefined) {
            if (current.count { !it.isPredefined } >= MAX_CUSTOM_PROFILES) return null
            Profile(
                id = UUID.randomUUID().toString(),
                name = cleanName,
                hostname = cleanHost,
                isPredefined = false,
                isSelectedForCycle = old.isSelectedForCycle,
                descriptionResId = null
            )
        } else {
            old.copy(name = cleanName, hostname = cleanHost)
        }
        replaceProfiles(current.map { if (it.id == id) updated else it })
        return updated
    }

    @Synchronized
    fun deleteProfile(id: String): Boolean {
        val current = profiles()
        if (current.none { it.id == id }) return false
        replaceProfiles(current.filterNot { it.id == id })
        return true
    }

    private data class HostnameParse(val normalized: String, val problem: HostnameProblem)

    /** One parse of a hostname field, shared by validation and normalization. */
    private fun parseHostname(raw: String): HostnameParse {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return HostnameParse("", HostnameProblem.EMPTY)

        var value = trimmed
        if (value.startsWith("tls://", ignoreCase = true)) {
            value = value.substring(6)
        }
        if (value.isEmpty()) return HostnameParse("", HostnameProblem.EMPTY)
        if (value.contains("://")) return HostnameParse("", HostnameProblem.URL_SCHEME)
        if (value.contains('?') || value.contains('#')) {
            return HostnameParse("", HostnameProblem.URL_PATH)
        }

        value = value.trimEnd('/')
        if (value.contains('/')) return HostnameParse("", HostnameProblem.URL_PATH)
        if (value.isEmpty()) return HostnameParse("", HostnameProblem.EMPTY)
        if (value.startsWith("[") || value.count { it == ':' } > 1) {
            return HostnameParse("", HostnameProblem.IP_ADDRESS)
        }
        if (value.contains(':')) return HostnameParse("", HostnameProblem.PORT)

        val ascii = runCatching {
            IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES)
        }.getOrNull() ?: return HostnameParse(
            value.lowercase(Locale.ROOT),
            HostnameProblem.INVALID
        )
        val normalized = ascii.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return HostnameParse("", HostnameProblem.EMPTY)
        if (isIpLiteral(normalized)) return HostnameParse(normalized, HostnameProblem.IP_ADDRESS)
        if (!isValidHostnameShape(normalized)) {
            return HostnameParse(normalized, HostnameProblem.INVALID)
        }
        return HostnameParse(normalized, HostnameProblem.NONE)
    }

    /**
     * Cleans a hostname the way the reference apps do: trims space, accepts an optional `tls://`
     * prefix and trailing slash, converts international names to their ASCII (punycode) form
     * because Android's Private DNS setting needs ASCII, and lowercases the result.
     */
    fun normalizeHostname(raw: String): String = parseHostname(raw).normalized

    /** Applies QuickTile Settings' migration for its retired AdGuard hostname. */
    internal fun migrateHostname(raw: String): String {
        val normalized = normalizeHostname(raw)
        return if (normalized == LEGACY_ADGUARD_HOSTNAME) CURRENT_ADGUARD_HOSTNAME else normalized
    }

    /**
     * Says what is wrong with a hostname field, or [HostnameProblem.NONE].
     *
     * Android Private DNS takes a DNS hostname reachable over TLS on port 853. It does not take
     * an IP address, a URL with a scheme or path, or a port. Each gets its own answer so the
     * field can say what to fix instead of only "invalid".
     */
    fun hostnameProblem(raw: String): HostnameProblem = parseHostname(raw).problem

    /**
     * A Private DNS hostname is a DNS name: ASCII letters, digits and hyphens in dot-separated
     * labels, without a leading or trailing dot, and not an IP address.
     */
    fun isValidHostname(raw: String): Boolean = hostnameProblem(raw) == HostnameProblem.NONE

    /**
     * A TCP connection to port 853, the port Private DNS (DNS over TLS) uses.
     *
     * A provider that does not answer this test can still work on some networks, so this is a
     * warning and never a reason to block saving or using a profile.
     */
    suspend fun isReachable(hostname: String, timeoutMs: Int = 3000): Boolean {
        val host = normalizeHostname(hostname)
        if (!isValidHostname(host)) return false
        return withTimeoutOrNull(timeoutMs.toLong()) {
            runInterruptible(Dispatchers.IO) {
                runCatching {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(host, DOT_PORT), timeoutMs)
                        true
                    }
                }.getOrDefault(false)
            }
        } ?: false
    }

    /** Asks the system to draw the tile again after a setting or the profile list changed. */
    fun updateTile(context: Context) {
        runCatching {
            TileService.requestListeningState(
                context,
                ComponentName(context, PrivateDnsTileService::class.java)
            )
        }
    }

    private fun isValidHostnameShape(value: String): Boolean {
        if (value.length !in 1..MAX_HOSTNAME_LENGTH) return false
        if (value.startsWith('.') || value.endsWith('.')) return false
        return value.split('.').all { label ->
            label.length in 1..MAX_LABEL_LENGTH &&
                isAsciiAlnum(label.first()) &&
                isAsciiAlnum(label.last()) &&
                label.all { isAsciiAlnum(it) || it == '-' }
        }
    }

    private fun isAsciiAlnum(char: Char): Boolean =
        char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9'

    private fun isIpLiteral(value: String): Boolean {
        if (value.contains(':')) return true
        val labels = value.split('.')
        return labels.isNotEmpty() && labels.all { label ->
            label.isNotEmpty() && label.all { it.isDigit() }
        }
    }

    private fun matches(current: State?, wanted: State): Boolean {
        if (current == null || current.mode != wanted.mode) return false
        if (wanted.mode != Mode.HOSTNAME) return true
        return current.hostname.equals(wanted.hostname, ignoreCase = true)
    }

    /**
     * Re-applies the profile rules to a whole list before it is stored: known built-ins keep
     * their canonical fields, custom profiles stay under the restore limit, and no id clashes.
     */
    private fun cleanProfiles(profiles: List<Profile>): List<Profile> {
        val seenIds = mutableSetOf<String>()
        val seenHosts = mutableSetOf<String>()
        val result = mutableListOf<Profile>()
        var customCount = 0

        for (profile in profiles) {
            if (profile.isPredefined) {
                val canonical = predefinedDefault(profile.id.trim()) ?: continue
                if (!seenIds.add(canonical.id)) continue
                val hostKey = canonical.hostname.lowercase(Locale.ROOT)
                val before = result.size
                result.removeAll {
                    !it.isPredefined && it.hostname.equals(canonical.hostname, ignoreCase = true)
                }
                customCount -= before - result.size
                seenHosts += hostKey
                result += canonical.copy(
                    isSelectedForCycle = profile.isSelectedForCycle,
                    descriptionResId = profile.descriptionResId
                )
                continue
            }

            if (customCount >= MAX_CUSTOM_PROFILES) continue
            val cleanName = cleanName(profile.name)
            val cleanHost = migrateHostname(profile.hostname)
            if (cleanName.isEmpty() || !isValidHostname(cleanHost)) continue
            if (!seenHosts.add(cleanHost)) continue

            var id = profile.id.trim()
            if (id.isEmpty() || isReservedId(id) || !seenIds.add(id)) {
                id = UUID.randomUUID().toString()
                while (isReservedId(id) || !seenIds.add(id)) {
                    id = UUID.randomUUID().toString()
                }
            }
            customCount++
            result += profile.copy(
                id = id,
                name = cleanName,
                hostname = cleanHost,
                isPredefined = false,
                descriptionResId = null
            )
        }
        return result
    }

    private fun cleanName(raw: String): String =
        raw.trim().take(MAX_PROFILE_NAME_LENGTH)

    private fun readGlobal(context: Context, key: String): String? {
        val direct = runCatching {
            Settings.Global.getString(context.contentResolver, key)
        }
        if (direct.isSuccess) return direct.getOrNull()

        if (Looper.myLooper() == Looper.getMainLooper()) return null
        val output = runCatching { runShellCommand("settings get global $key") }
            .getOrNull()
            ?.trim()
        return output?.takeUnless { it.isEmpty() || it == "null" }
    }
}
