package moe.shizuku.manager.manage

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.ktx.isUserUnlockedCompat
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.ShizukuSystemApis
import moe.shizuku.manager.utils.UserHandleCompat
import moe.shizuku.manager.utils.runShellCommand
import rikka.shizuku.Shizuku

/**
 * Temporarily lifts the foreground app's deny rule. The saved block list is also the policy after
 * stopping the watch. Only the exact UID and chain that were verified blocked may be opened.
 */
object SmartForegroundFirewall {
    private const val APP_MODE_PREFIX = "firewall_app_mode_"
    private const val TOP_HEADER = "ACTIVITY MANAGER TOP-RESUMED (dumpsys activity top-resumed)"
    private const val MAX_SAMPLE_AGE_MS = 1000L
    private val topPackage = Regex("""packageName=([A-Za-z0-9_.]+) processName=\S+""")
    private val topUser = Regex("""launchedFromUid=-?\d+ .* userId=(\d+)""")

    internal data class ForegroundApp(val userId: Int, val packageName: String)

    internal data class ExceptionRule(val key: String, val uid: Int, val chain: Int)

    enum class Pass { WATCHING, UNAVAILABLE, RESTORING }

    fun appMode(key: String): FirewallAppMode =
        decodeAppMode(ShizukuSettings.getPreferences().getString(APP_MODE_PREFIX + key, null))

    internal fun decodeAppMode(saved: String?): FirewallAppMode =
        FirewallAppMode.entries.firstOrNull { it.name == saved } ?: FirewallAppMode.ALWAYS_BLOCK

    fun setAppMode(context: Context, key: String, mode: FirewallAppMode): Boolean =
        synchronized(PackageTools.firewallBlockedLock) {
            if (mode == appMode(key)) return@synchronized true
            if (!restoreBlock(context, key)) return@synchronized false
            val edit = ShizukuSettings.getPreferences().edit()
            if (mode == FirewallAppMode.ALWAYS_BLOCK) {
                edit.remove(APP_MODE_PREFIX + key)
            } else {
                edit.putString(APP_MODE_PREFIX + key, mode.name)
            }
            edit.apply()
            true
        }

    internal fun exceptionKey(
        policies: Map<String, FirewallAppMode>,
        foregroundKey: String?,
        unlocked: Boolean
    ): String? = foregroundKey?.takeIf { unlocked && policies[it] == FirewallAppMode.FOREGROUND_ONLY }

    private fun policies(context: Context, mode: FirewallMode): Map<String, FirewallAppMode> {
        val selected = PackageTools.readFirewallBlocked(context)
        return when (mode) {
            FirewallMode.DEFAULT -> emptyMap()
            FirewallMode.SMART_FOREGROUND -> selected.associateWith { FirewallAppMode.FOREGROUND_ONLY }
            FirewallMode.HYBRID -> selected.associateWith(::appMode)
        }
    }

    internal fun foregroundApp(output: String?): ForegroundApp? {
        val lines = output.orEmpty().lineSequence().take(3).toList()
        if (lines.size != 3 || lines[0] != TOP_HEADER) return null
        val packageName = topPackage.matchEntire(lines[1])?.groupValues?.get(1) ?: return null
        val userId = topUser.matchEntire(lines[2])?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return ForegroundApp(userId, packageName)
    }

    internal fun screenOn(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isInteractive == true

    internal fun unlockedScreen(context: Context): Boolean {
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return false
        return screenOn(context) &&
            !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked
    }

    @Suppress("DEPRECATION")
    private fun eligibleUid(context: Context, key: String): Int? {
        val users = context.getSystemService(UserManager::class.java) ?: return null
        val userId = FirewallKey.userIdOf(key)
        val info = ShizukuSystemApis.getPackageInfoAsShell(FirewallKey.packageOf(key), 0L, userId)
            ?: return null
        // Android applies the exception to the whole UID. Never give a shared UID an exception.
        if (info.sharedUserId != null) return null
        return info.applicationInfo?.uid?.takeIf {
            val profile = UserHandle.getUserHandleForUid(it)
            UserHandleCompat.getUserId(it) == userId &&
                profile in users.userProfiles &&
                runCatching { !users.isQuietModeEnabled(profile) }.getOrDefault(false)
        }
    }

    fun reconcile(context: Context, mode: FirewallMode, mayAllow: () -> Boolean): Pass {
        val chainOn = if (Shizuku.pingBinder()) FirewallApi.chainEnabled() else null
        val sampledAt = SystemClock.elapsedRealtime()
        val canSample = chainOn == true && mayAllow() && unlockedScreen(context) &&
            FirewallAppMode.FOREGROUND_ONLY in policies(context, mode).values
        val app = if (canSample) {
            foregroundApp(runShellCommand("dumpsys -t 1 activity top-resumed"))
        } else {
            null
        }

        return synchronized(PackageTools.firewallBlockedLock) {
            val journal = journal(context)
            val previous = read(journal)
            val currentPolicies = policies(context, mode)
            fun sampleIsFresh() = SystemClock.elapsedRealtime() - sampledAt < MAX_SAMPLE_AGE_MS
            fun canOpen() = mayAllow() && unlockedScreen(context)
            fun foregroundStillValid() = canOpen() && sampleIsFresh()

            val foregroundKey = app?.takeIf { sampleIsFresh() }
                ?.let { FirewallKey.of(it.userId, it.packageName) }
            val wanted = exceptionKey(currentPolicies, foregroundKey, chainOn == true && canOpen())
                ?.let { key ->
                    eligibleUid(context, key)?.let {
                        ExceptionRule(key, it, PackageTools.firewallChain(context, key))
                    }
                }
            val retained = if (wanted != null && wanted in previous) setOf(wanted) else emptySet()
            if (!restoreRules(context, journal, previous, retained)) return@synchronized Pass.RESTORING

            if (chainOn == null || (canSample && app == null)) return@synchronized Pass.UNAVAILABLE
            if (wanted == null) return@synchronized Pass.WATCHING
            val blocked = FirewallApi.isBlocked(FirewallApi.blockedRule(wanted.uid, wanted.chain))
            if (retained.isNotEmpty() && (blocked == null || !foregroundStillValid())) {
                if (!restoreRules(context, journal, retained, emptySet())) {
                    return@synchronized Pass.RESTORING
                }
                return@synchronized if (blocked == null) Pass.UNAVAILABLE else Pass.WATCHING
            }
            when (blocked) {
                false -> return@synchronized Pass.WATCHING
                null -> return@synchronized Pass.UNAVAILABLE
                true -> Unit
            }

            // Write the recovery record before touching Android. A crash during either Binder
            // call leaves enough information to reapply the block on the next connection.
            val recorded = setOf(wanted)
            if (!write(journal, recorded)) return@synchronized Pass.UNAVAILABLE
            if (FirewallApi.chainEnabled() != true || !foregroundStillValid()) {
                return@synchronized if (write(journal, emptySet())) Pass.WATCHING else Pass.RESTORING
            }
            val opened = FirewallApi.setBlocked(wanted.uid, false, wanted.chain) &&
                FirewallApi.isBlocked(FirewallApi.blockedRule(wanted.uid, wanted.chain)) == false
            if (opened && foregroundStillValid()) return@synchronized Pass.WATCHING
            if (!restoreRules(context, journal, recorded, emptySet())) return@synchronized Pass.RESTORING
            if (opened) Pass.WATCHING else Pass.UNAVAILABLE
        }
    }

    /** Must be called under the firewall lock when invoked immediately before a static edit. */
    fun restoreBlock(context: Context, key: String? = null): Boolean =
        synchronized(PackageTools.firewallBlockedLock) {
            if (!context.isUserUnlockedCompat()) return@synchronized true
            val journal = journal(context)
            try {
                val rules = read(journal)
                val keep = if (key == null) emptySet() else rules.filterTo(mutableSetOf()) { it.key != key }
                restoreRules(context, journal, rules, keep)
            } catch (e: IOException) {
                Diag.warn("Firewall", "Could not update the firewall recovery record", e)
                false
            }
        }

    private fun restoreRules(
        context: Context, journal: AtomicFile, recorded: Set<ExceptionRule>, keep: Set<ExceptionRule>
    ): Boolean {
        val pending = (recorded - keep).filterNotTo(mutableSetOf()) { restore(context, it) }
        val remaining = keep + pending
        return (remaining == recorded || write(journal, remaining)) && pending.isEmpty()
    }

    private fun restore(context: Context, rule: ExceptionRule): Boolean {
        if (rule.key in PackageTools.readFirewallBlocked(context)) {
            val info = ShizukuSystemApis.queryPackageInfoAsShell(
                FirewallKey.packageOf(rule.key), 0L, FirewallKey.userIdOf(rule.key)
            ).getOrElse { return false }
            val uid = if (info == null) null else info.applicationInfo?.uid ?: return false
            if (uid == rule.uid) {
                val blocked = FirewallApi.isBlocked(FirewallApi.blockedRule(rule.uid, rule.chain))
                if (blocked != true && (!FirewallApi.setBlocked(rule.uid, true, rule.chain) ||
                        FirewallApi.isBlocked(FirewallApi.blockedRule(rule.uid, rule.chain)) != true)
                ) {
                    return false
                }
            }
        }
        return true
    }

    private fun journal(context: Context) =
        AtomicFile(File(context.noBackupFilesDir, "smart_foreground_firewall"))

    /**
     * What the recovery record says, as it was last read or written here.
     *
     * A pass runs every second and this process is the only one that writes the file, so the file
     * itself is read once. Guarded by the firewall lock, like the file.
     */
    private var cachedRules: Set<ExceptionRule>? = null

    private fun read(journal: AtomicFile): Set<ExceptionRule> =
        cachedRules ?: readFile(journal).also { cachedRules = it }

    private fun readFile(journal: AtomicFile): Set<ExceptionRule> {
        val fields = try {
            journal.openRead().bufferedReader().use { it.readLines() }
        } catch (_: FileNotFoundException) {
            return emptySet()
        }
        return try {
            decodeRules(fields)
        } catch (e: Throwable) {
            // A record written by an older build, or one torn by a crash, must not fail every
            // pass: the service would stay in "restoring" forever and never block anything.
            // It names no rule that can be trusted, so it is dropped.
            Diag.warn("Firewall", "Dropping a damaged recovery record", e)
            journal.delete()
            emptySet()
        }
    }

    // Keep reading multiple records so upgrades can restore exceptions from older Hybrid sessions.
    internal fun decodeRules(fields: List<String>): Set<ExceptionRule> {
        return fields.chunked(3).mapTo(mutableSetOf()) { record ->
            val key = record[0]
            val uid = record.getOrNull(1)?.toIntOrNull()
            val chain = record.getOrNull(2)?.toIntOrNull()
            if (key.isEmpty() || uid == null || uid < 0 ||
                (chain != FirewallApi.CHAIN && chain != FirewallApi.CHAIN_METERED)
            ) {
                throw IOException("Invalid firewall recovery record")
            }
            ExceptionRule(key, uid, chain)
        }
    }

    private fun write(journal: AtomicFile, rules: Set<ExceptionRule>): Boolean {
        // Unknown until it has been read back: the record is what a block is restored from.
        cachedRules = null
        if (rules.isEmpty()) {
            journal.delete()
            return read(journal).isEmpty()
        }
        val stream = runCatching { journal.startWrite() }.getOrNull() ?: return false
        try {
            for (rule in rules) {
                stream.write("${rule.key}\n${rule.uid}\n${rule.chain}\n".toByteArray())
            }
            stream.fd.sync()
            journal.finishWrite(stream)
        } catch (_: IOException) {
            journal.failWrite(stream)
            return false
        }
        return read(journal) == rules
    }
}
