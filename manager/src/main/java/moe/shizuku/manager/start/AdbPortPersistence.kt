package moe.shizuku.manager.start

import android.content.Context
import android.os.SystemProperties
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.shell.ShellBackend
import moe.shizuku.manager.shell.ShellLine
import moe.shizuku.manager.shell.ShellSession
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.Shizuku
import java.io.File

/** Only an explicit user transaction may modify the persistent property. */
object AdbPortPersistence {
    private const val KEY = "persist.adb.tcp.port"
    private val operations = Mutex()

    /** No su requests on entry, on resume or at boot. Never substitute the session port. */
    internal suspend fun inspect(): Int? = withContext(Dispatchers.IO) {
        operations.withLock {
            runCatching { SystemProperties.getInt(KEY, -1) }.getOrNull()?.takeIf { it in 0..65535 }
                ?: connection(ShellBackend.SHIZUKU)?.read()?.port
                ?: connection(ShellBackend.ROOT)?.read()?.port
        }
    }

    /** The user has chosen a backend. Keep the same shell for this review and its write. */
    internal suspend fun review(backend: ShellBackend): PortReview? = withContext(Dispatchers.IO) {
        operations.withLock {
            if (backend == ShellBackend.ROOT && !runCatching { EnvironmentUtils.isRooted() }.getOrDefault(false)) {
                return@withLock null
            }
            if (backend == ShellBackend.SHIZUKU) {
                if (!ShizukuStateMachine.isRunning()) return@withLock null
                val uid = runCatching { Shizuku.getUid() }.getOrNull()
                if (!canShizukuWritePersistPort(uid, selinuxNotEnforced())) return@withLock null
            }
            val access = connection(backend) ?: return@withLock null
            val reading = access.read() ?: return@withLock null
            PortReview(backend, reading, access)
        }
    }

    internal suspend fun setByUser(review: PortReview, target: Int, overwriteUnknown: Boolean): PortResult =
        withContext(Dispatchers.IO) {
            operations.withLock {
                // Once a write starts, finish verification even if the screen is dismissed.
                withContext(NonCancellable) {
                    val result = review.commit(target, overwriteUnknown)
                    if (result.outcome == PortOutcome.VERIFIED) {
                        ShizukuSettings.setLastVerifiedAdbPort(target)
                    }
                    result
                }
            }
        }

    private fun connection(backend: ShellBackend): PortAccess? {
        val run: (String) -> Pair<Int, String> = when (backend) {
            ShellBackend.ROOT -> {
                // A cached non-root libsu shell must never act as the selected root backend.
                val root = Shell.getCachedShell()?.takeIf { it.isRoot && it.isAlive } ?: return null
                { command ->
                    val result = root.newJob().add(command).exec()
                    result.code to result.out.joinToString("\n")
                }
            }
            ShellBackend.SHIZUKU -> {
                if (!ShizukuStateMachine.isRunning()) return null
                val session = ShellSession()
                fun(command: String): Pair<Int, String> {
                    val output = StringBuilder()
                    val code = session.run(backend, command) { line ->
                        if (line.kind == ShellLine.Kind.OUTPUT) output.appendLine(line.text)
                    }
                    return code to output.toString()
                }
            }
        }
        return object : PortAccess {
            override fun read(): PortReading? = runCatching {
                val (code, text) = run("getprop $KEY")
                if (code < 0) null else PortReading(if (code == 0) parsePort(text) else null)
            }.getOrNull()

            override fun write(port: Int): Int = run("setprop $KEY $port").first
        }
    }

    /** Read once per process: the policy does not change while the system runs. */
    @Volatile
    private var selinuxNotEnforcedCache: Boolean? = null

    /**
     * Whether SELinux is not enforced here, from selinuxfs alone: an app domain may read it only
     * where the policy is not enforced (the FYT 7870 head unit runs permissive), so an enforcing
     * phone answers false from the refused read itself - no shell, no `getenforce` process.
     */
    fun selinuxNotEnforced(): Boolean = selinuxNotEnforcedCache ?: runCatching {
        File("/sys/fs/selinux/enforce").readText().trim() == "0"
    }.getOrDefault(false).also { selinuxNotEnforcedCache = it }

    /**
     * Whether the start without Wi-Fi rests on the classic port on this device rather than on a
     * hotspot: one that takes Wi-Fi down, where the hotspot cannot get adbd's wireless server
     * started, or one whose policy lets the shell keep the port across reboots, where the port
     * makes the boot start need no network at all. Known without raising a hotspot first on the
     * latter, which is what makes the head unit start from its first boot after a start that got
     * through. False on a phone whose radio does both and whose SELinux is enforced.
     */
    fun needsClassicPortFallback(context: Context): Boolean =
        classicPortFallback(ClientWifi.hotspotDisplacesClient(context), selinuxNotEnforced())
}

/**
 * Whether a device needs the classic port for its start without Wi-Fi (see
 * [AdbPortPersistence.needsClassicPortFallback]): a hotspot takes Wi-Fi down, or SELinux is not
 * enforced. An unknown answer about the hotspot counts as "no".
 */
internal fun classicPortFallback(hotspotDisplacesClient: Boolean?, selinuxNotEnforced: Boolean): Boolean =
    hotspotDisplacesClient == true || selinuxNotEnforced

/** Whether a Shizuku server with [uid] may write the persistent port on this policy. */
internal fun canShizukuWritePersistPort(uid: Int?, selinuxNotEnforced: Boolean): Boolean =
    selinuxNotEnforced || uid == 0 || uid == 1000

/**
 * Whether the settings screen should show the persistent port. It stays visible while a verified
 * port is saved so it can be turned off, and otherwise only where root, a privileged Shizuku
 * server, or a policy that lets the shell write the property can change it.
 */
internal fun canOfferPersistAdbPort(
    rootAvailable: Boolean,
    runningStartMethod: Int,
    shizukuUid: Int?,
    selinuxNotEnforced: Boolean,
    lastVerifiedPort: Int
): Boolean =
    lastVerifiedPort > 0 ||
        rootAvailable ||
        runningStartMethod == ShizukuSettings.StartMethod.ROOT ||
        runningStartMethod == ShizukuSettings.StartMethod.SYSTEM ||
        canShizukuWritePersistPort(shizukuUid, selinuxNotEnforced)

internal fun parsePort(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 0..65535 }

/** A missing connection differs from an empty or unreadable property on a working shell. */
internal data class PortReading(val port: Int?)

internal interface PortAccess {
    fun read(): PortReading?
    fun write(port: Int): Int
}

internal enum class PortOutcome { VERIFIED, CHANGED, REFUSED, UNKNOWN, UNAVAILABLE, INVALID, CONSUMED }
internal data class PortResult(val outcome: PortOutcome, val port: Int? = null)

/** Single-use confirmation bound to the reviewed value and backend. */
internal class PortReview(
    val backend: ShellBackend,
    val reading: PortReading,
    private val access: PortAccess
) {
    private var consumed = false

    @Synchronized
    fun commit(target: Int, overwriteUnknown: Boolean): PortResult {
        if (consumed) return PortResult(PortOutcome.CONSUMED)
        consumed = true
        if (target !in 0..65535 || (reading.port == null && !overwriteUnknown)) {
            return PortResult(PortOutcome.INVALID)
        }
        val before = access.read() ?: return PortResult(PortOutcome.UNAVAILABLE)
        if (before != reading) return PortResult(PortOutcome.CHANGED, before.port)
        if (before.port == target) return PortResult(PortOutcome.VERIFIED, target)

        val exit = runCatching { access.write(target) }.getOrDefault(-1)
        val actual = access.read()?.port
        val outcome = when {
            exit > 0 -> PortOutcome.REFUSED
            exit < 0 || actual == null -> PortOutcome.UNKNOWN
            actual != target -> PortOutcome.REFUSED
            else -> PortOutcome.VERIFIED
        }
        return PortResult(outcome, actual)
    }
}
