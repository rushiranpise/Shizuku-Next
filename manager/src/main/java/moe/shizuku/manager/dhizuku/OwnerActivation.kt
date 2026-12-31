package moe.shizuku.manager.dhizuku

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.IBinder
import java.util.concurrent.TimeUnit
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.newShellProcess
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.ShizukuRemoteProcess
import rikka.shizuku.SystemServiceHelper

/**
 * Makes Shizuku-Next the Device Owner or (limited mode) the Profile Owner of this user through
 * the running server, which is the ADB shell or root, so no PC is needed.
 *
 * Ported from ShizukuPlus. Android only refuses an owner while accounts are signed in once
 * setup has completed, so for the moment the owner is set this user's setup is marked not
 * complete. That also lifts Android's refusal of a Device Owner while other users or profiles
 * exist, and on Samsung a new Device Owner then removes Secure Folder with everything in it,
 * so the Device Owner path refuses to run at all while [otherUsers] finds any. A Profile Owner
 * has no such check in Android and does not remove profiles; it cannot install apps silently
 * or use device-wide policies.
 */
object OwnerActivation {
    /** Set while user_setup_complete is temporarily 0, so a crash in between can be undone. */
    private const val KEY_SETUP_FLIP_USER = "owner_activation_setup_flip_user"

    /** What was already limited before activating, so removal only reports what the owner left behind. */
    private const val KEY_BASELINE = "owner_activation_baseline"

    /** Restrictions a Device Owner adds, plus Samsung's Knox flag (read as the server). */
    private val PROFILE_RESTRICTIONS =
        listOf("no_add_managed_profile", "no_add_clone_profile", "no_add_private_profile", "no_add_user")
    private const val KNOX_FLAG = "persist.sys.knox.device_owner"

    class Result(val output: String, /** null when not activated; false when the backup service stayed off. */
        val backupOn: Boolean?)

    enum class Mode { DEVICE_OWNER, PROFILE_OWNER }

    fun component(context: Context) = ComponentName(context, DhizukuAdminReceiver::class.java)

    /** The server can run dpm as the shell user or root. */
    fun serverCanActivate(): Boolean =
        runCatching { Shizuku.pingBinder() && Shizuku.getUid().let { it == 0 || it == 2000 } }.getOrDefault(false)

    /**
     * Every user and profile except this one, as "Name (id)" from `pm list users`
     * (UserInfo{150:Secure Folder:...}); null when the list cannot be read.
     */
    fun otherUsers(): List<String>? {
        val (code, out) = runServerShell("pm list users")
        if (code != 0) return null
        return parseOtherUsers(out, android.os.Process.myUid() / 100000)
    }

    /** The parsing half of [otherUsers], pure so it can be tested with real `pm list users` output. */
    internal fun parseOtherUsers(out: String, me: Int): List<String>? {
        val users =
            Regex("""UserInfo\{(\d+):([^:}]*):""").findAll(out).map { it.groupValues[1].toInt() to it.groupValues[2] }.toList()
        if (users.isEmpty()) return null
        return users.filter { it.first != me }.map { (id, name) -> "${name.ifBlank { "User" }} ($id)" }
    }

    /**
     * Runs dpm for [mode]. The caller has already checked [otherUsers] for [Mode.DEVICE_OWNER].
     * Becoming an owner switches the backup service off for the user; it is switched back on.
     */
    fun activate(context: Context, mode: Mode): Result {
        val flat = component(context).flattenToShortString()
        val user = android.os.Process.myUid() / 100000
        val command =
            when (mode) {
                Mode.DEVICE_OWNER -> "dpm set-device-owner $flat"
                Mode.PROFILE_OWNER -> "dpm set-profile-owner --user $user $flat"
            }
        val before = currentLimits(context)
        val output = withSetupIncomplete(context) { runServerShell(command).second }
        if (!isOwner(context)) return Result(output, null)
        // Sharing starts on after a successful activation; the switch can still turn it off.
        DhizukuMode.onOwnerActivated()
        ShizukuSettings
            .getPreferences()
            ?.edit()
            ?.putStringSet(KEY_BASELINE, before.toSet())
            ?.apply()
        return Result(output, enableBackupService(context))
    }

    /**
     * Runs after another app transfers ownership to this app. Android has already moved the old
     * owner's policies here; this app turns sharing on and makes sure backup is on again.
     */
    fun onOwnershipReceived(context: Context) {
        DhizukuMode.onOwnerActivated()
        // Limits already on the phone came with the old owner, so removing this owner later
        // still reports anything left behind.
        ShizukuSettings
            .getPreferences()
            ?.edit()
            ?.putStringSet(KEY_BASELINE, emptySet<String>())
            ?.apply()
        enableBackupService(context)
    }

    /** Turns backup back on after ownership changes, and reports whether it is on. */
    internal fun enableBackupService(context: Context): Boolean {
        // Both calls exist from Android 8.0. A missing method is an Error, which runCatching
        // does not catch, so the version is checked before either call.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        runCatching { dpm.setBackupServiceEnabled(component(context), true) }
            .onFailure { Diag.warn("DhizukuActivation", "setBackupServiceEnabled after activation failed", it) }
        // A Profile Owner may not be allowed to ask; unknown is not reported as off.
        return runCatching { dpm.isBackupServiceEnabled(component(context)) }.getOrDefault(true)
    }

    /** Limits set now that were not before activating (empty when nothing was left behind). */
    fun leftoverLimits(context: Context): List<String> {
        val baseline = ShizukuSettings.getPreferences()?.getStringSet(KEY_BASELINE, null) ?: emptySet()
        return currentLimits(context).filter { it !in baseline }
    }

    fun clearBaseline() {
        ShizukuSettings
            .getPreferences()
            ?.edit()
            ?.remove(KEY_BASELINE)
            ?.apply()
    }

    private fun currentLimits(context: Context): List<String> {
        val um = context.getSystemService(Context.USER_SERVICE) as android.os.UserManager
        val restrictions = PROFILE_RESTRICTIONS.filter { runCatching { um.hasUserRestriction(it) }.getOrDefault(false) }
        val knox = runServerShell("getprop $KNOX_FLAG").second.trim() == "true"
        return restrictions + listOfNotNull(KNOX_FLAG.takeIf { knox })
    }

    /**
     * ColorOS, OxygenOS and Realme UI (Oplus) restrict Device Owner to system and test-key
     * signed apps. When `oplus.deviceowner.support` is absent and the app's signing
     * certificate is not in OplusDevicePolicyUtils' whitelist, set-device-owner fails with
     * precondition 99, which the framework reports as an unexpected value.
     */
    fun isOemOwnerRestricted(output: String): Boolean =
        output.contains("Unexpected @ProvisioningPreCondition: 99")

    fun isOwner(context: Context): Boolean =
        runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName)
        }.getOrDefault(false)

    fun isProfileOwner(context: Context): Boolean =
        runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            dpm.isProfileOwnerApp(context.packageName)
        }.getOrDefault(false)

    /**
     * If the app was killed while setup was marked not complete, the device would keep behaving
     * as not set up (setup wizard, missing lock screen features). Called whenever the server
     * connects.
     */
    fun recoverStuckSetup(context: Context) {
        val prefs = ShizukuSettings.getPreferences() ?: return
        val user = prefs.getInt(KEY_SETUP_FLIP_USER, -1)
        if (user < 0) return
        val (code, _) = runServerShell("settings --user $user put secure user_setup_complete 1")
        if (code != 0) return
        forceUpdateUserSetupComplete(user)
        prefs.edit().remove(KEY_SETUP_FLIP_USER).apply()
        Diag.warn("DhizukuActivation", "Restored user_setup_complete for user $user after an interrupted owner activation")
    }

    private fun <T> withSetupIncomplete(context: Context, block: () -> T): T {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return block()
        val user = android.os.Process.myUid() / 100000
        val (_, current) = runServerShell("settings --user $user get secure user_setup_complete")
        if (current.trim() != "1") return block()
        val prefs = ShizukuSettings.getPreferences()
        // Written before the flip (commit, not apply) so recoverStuckSetup sees it after a kill.
        prefs?.edit()?.putInt(KEY_SETUP_FLIP_USER, user)?.commit()
        if (runServerShell("settings --user $user put secure user_setup_complete 0").first != 0) {
            prefs?.edit()?.remove(KEY_SETUP_FLIP_USER)?.apply()
            return block()
        }
        forceUpdateUserSetupComplete(user)
        try {
            return block()
        } finally {
            if (runServerShell("settings --user $user put secure user_setup_complete 1").first == 0) {
                prefs?.edit()?.remove(KEY_SETUP_FLIP_USER)?.apply()
            }
            forceUpdateUserSetupComplete(user)
        }
    }

    // Hidden IDevicePolicyManager.forceUpdateUserSetupComplete, called as the server (shell holds
    // the permission it needs) through a Shizuku binder wrapper. The service caches the setting.
    private fun forceUpdateUserSetupComplete(user: Int) {
        runCatching {
            val binder: IBinder = SystemServiceHelper.getSystemService(Context.DEVICE_POLICY_SERVICE) ?: return
            val service =
                Class
                    .forName("android.app.admin.IDevicePolicyManager\$Stub")
                    .getMethod("asInterface", IBinder::class.java)
                    .invoke(null, ShizukuBinderWrapper(binder))
            val iface = Class.forName("android.app.admin.IDevicePolicyManager")
            runCatching { iface.getMethod("forceUpdateUserSetupComplete", Int::class.javaPrimitiveType).invoke(service, user) }
                .getOrElse { iface.getMethod("forceUpdateUserSetupComplete").invoke(service) }
        }.onFailure { Diag.warn("DhizukuActivation", "forceUpdateUserSetupComplete failed", it) }
    }

    // Runs [command] as the server and returns its exit code and combined output (dpm's own message
    // is the useful part when it refuses).
    private fun runServerShell(command: String): Pair<Int, String> {
        try {
            val proc = newShellProcess("$command 2>&1") ?: return -1 to "Shizuku is not running"
            val out = StringBuilder()
            val reader =
                Thread {
                    runCatching { out.append(proc.inputStream.bufferedReader().use { it.readText() }) }
                }.apply {
                    isDaemon = true
                    start()
                }
            val finished = awaitExit(proc, 30_000)
            if (!finished) runCatching { proc.destroy() }
            runCatching { reader.join(2_000) }
            val code = if (finished) runCatching { proc.exitValue() }.getOrDefault(-1) else -1
            return code to out.toString().trim()
        } catch (e: Exception) {
            return -1 to (e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Waits until [proc] finishes or [timeoutMs] passes.
     *
     * A Shizuku remote process already knows how to wait across the binder, so it is asked
     * directly. A plain [Process] reports "still running" as [IllegalThreadStateException], and
     * some remote wrappers report it with [IllegalArgumentException]; any other runtime error
     * means the server is gone, so waiting stops with false.
     */
    internal fun awaitExit(proc: Process, timeoutMs: Long): Boolean {
        if (proc is ShizukuRemoteProcess) {
            return try {
                proc.waitForTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            } catch (_: RuntimeException) {
                false
            }
        }
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (true) {
            try {
                proc.exitValue()
                return true
            } catch (_: IllegalThreadStateException) {
            } catch (_: IllegalArgumentException) {
            } catch (_: RuntimeException) {
                return false
            }
            if (System.nanoTime() >= deadline) return false
            try {
                Thread.sleep(50)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }
}
