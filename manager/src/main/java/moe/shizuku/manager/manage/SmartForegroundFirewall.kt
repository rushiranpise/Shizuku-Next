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
import moe.shizuku.manager.ktx.isUserUnlockedCompat
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.ShizukuSystemApis
import moe.shizuku.manager.utils.UserHandleCompat
import moe.shizuku.manager.utils.runShellCommand
import rikka.shizuku.Shizuku

/**
 * Temporarily lifts one of our saved deny rules. The saved block list is also the policy after
 * stopping the watch. Only the exact UID and chain that were verified blocked may be opened.
 */
object SmartForegroundFirewall {
    private const val TOP_HEADER = "ACTIVITY MANAGER TOP-RESUMED (dumpsys activity top-resumed)"
    private const val MAX_SAMPLE_AGE_MS = 1000L
    private val topPackage = Regex("""packageName=([A-Za-z0-9_.]+) processName=\S+""")
    private val topUser = Regex("""launchedFromUid=-?\d+ .* userId=(\d+)""")

    internal data class ForegroundApp(val userId: Int, val packageName: String)

    private data class ExceptionRule(val key: String, val uid: Int, val chain: Int)

    enum class Pass { WATCHING, UNAVAILABLE, RESTORING }

    internal fun foregroundApp(output: String?): ForegroundApp? {
        val lines = output.orEmpty().lineSequence().take(3).toList()
        if (lines.size != 3 || lines[0] != TOP_HEADER) return null
        val packageName = topPackage.matchEntire(lines[1])?.groupValues?.get(1) ?: return null
        val userId = topUser.matchEntire(lines[2])?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return ForegroundApp(userId, packageName)
    }

    private fun unlockedScreen(context: Context): Boolean {
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return false
        return context.getSystemService(PowerManager::class.java)?.isInteractive == true &&
            !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked
    }

    @Suppress("DEPRECATION")
    private fun eligibleUid(context: Context, app: ForegroundApp): Int? {
        val profiles = context.getSystemService(UserManager::class.java)?.userProfiles ?: return null
        val info = ShizukuSystemApis.getPackageInfoAsShell(app.packageName, 0L, app.userId)
            ?: return null
        // Android applies the exception to the whole UID. Never give a shared UID an exception.
        if (info.sharedUserId != null) return null
        return info.applicationInfo?.uid?.takeIf {
            UserHandleCompat.getUserId(it) == app.userId &&
                UserHandle.getUserHandleForUid(it) in profiles
        }
    }

    fun reconcile(context: Context, mayAllow: () -> Boolean): Pass {
        val chainOn = if (Shizuku.pingBinder()) FirewallApi.chainEnabled() else null
        val sampledAt = SystemClock.elapsedRealtime()
        val canSample = chainOn == true && mayAllow() && unlockedScreen(context) &&
            PackageTools.readFirewallBlocked(context).isNotEmpty()
        val app = if (canSample) {
            foregroundApp(runShellCommand("dumpsys -t 1 activity top-resumed"))
        } else {
            null
        }

        return synchronized(PackageTools.firewallBlockedLock) {
            val journal = journal(context)
            val previous = read(journal)
            val key = app?.let { FirewallKey.of(it.userId, it.packageName) }
            val candidate = if (app != null && key != null && mayAllow() && unlockedScreen(context) &&
                SystemClock.elapsedRealtime() - sampledAt < MAX_SAMPLE_AGE_MS &&
                key in PackageTools.readFirewallBlocked(context)
            ) {
                eligibleUid(context, app)?.let { uid ->
                    ExceptionRule(key, uid, PackageTools.firewallChain(context, key))
                }
            } else {
                null
            }
            if (previous != null && previous != candidate && !restore(context, journal, previous)) {
                return@synchronized Pass.RESTORING
            }
            if (chainOn == null || (canSample && app == null)) return@synchronized Pass.UNAVAILABLE
            if (candidate == null || candidate == previous) return@synchronized Pass.WATCHING

            // A write-only ROM cannot distinguish a valid baseline from an unverified rule.
            if (FirewallApi.isBlocked(FirewallApi.blockedRule(candidate.uid, candidate.chain)) != true) {
                return@synchronized Pass.WATCHING
            }
            // Write the recovery record before touching Android. A crash during either Binder
            // call leaves enough information to reapply the block on the next connection.
            if (!write(journal, candidate)) return@synchronized Pass.UNAVAILABLE
            if (FirewallApi.chainEnabled() != true || !mayAllow() || !unlockedScreen(context) ||
                SystemClock.elapsedRealtime() - sampledAt >= MAX_SAMPLE_AGE_MS
            ) {
                journal.delete()
                return@synchronized Pass.WATCHING
            }
            val opened = FirewallApi.setBlocked(candidate.uid, false, candidate.chain) &&
                FirewallApi.isBlocked(FirewallApi.blockedRule(candidate.uid, candidate.chain)) == false
            if (opened && mayAllow() && unlockedScreen(context)) return@synchronized Pass.WATCHING
            if (!restore(context, journal, candidate)) return@synchronized Pass.RESTORING
            if (opened) Pass.WATCHING else Pass.UNAVAILABLE
        }
    }

    /** Must be called under the firewall lock when invoked immediately before a static edit. */
    fun restoreBlock(context: Context, key: String? = null): Boolean =
        synchronized(PackageTools.firewallBlockedLock) {
            if (!context.isUserUnlockedCompat()) return@synchronized true
            val journal = journal(context)
            val rule = try {
                read(journal) ?: return@synchronized true
            } catch (e: IOException) {
                Diag.warn("SmartForeground", "Could not read the firewall recovery record", e)
                return@synchronized false
            }
            if (key != null && key != rule.key) return@synchronized true
            restore(context, journal, rule)
        }

    private fun restore(context: Context, journal: AtomicFile, rule: ExceptionRule): Boolean {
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
        journal.delete()
        return true
    }

    private fun journal(context: Context) =
        AtomicFile(File(context.noBackupFilesDir, "smart_foreground_firewall"))

    private fun read(journal: AtomicFile): ExceptionRule? {
        val fields = try {
            journal.openRead().bufferedReader().use { it.readLines() }
        } catch (_: FileNotFoundException) {
            return null
        }
        val uid = fields.getOrNull(1)?.toIntOrNull()
        val chain = fields.getOrNull(2)?.toIntOrNull()
        if (fields.size != 3 || uid == null ||
            (chain != FirewallApi.CHAIN && chain != FirewallApi.CHAIN_METERED)
        ) {
            throw IOException("Invalid Smart Foreground recovery record")
        }
        return ExceptionRule(fields[0], uid, chain)
    }

    private fun write(journal: AtomicFile, rule: ExceptionRule): Boolean {
        val stream = runCatching { journal.startWrite() }.getOrNull() ?: return false
        try {
            stream.write("${rule.key}\n${rule.uid}\n${rule.chain}\n".toByteArray())
            stream.fd.sync()
            journal.finishWrite(stream)
        } catch (_: IOException) {
            journal.failWrite(stream)
            return false
        }
        return read(journal) == rule
    }
}
