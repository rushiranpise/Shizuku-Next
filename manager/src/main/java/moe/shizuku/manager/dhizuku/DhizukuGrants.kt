package moe.shizuku.manager.dhizuku

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.utils.Diag

/**
 * Apps the user allowed to use Shizuku-Next as their Dhizuku server.
 *
 * Ported from ShizukuPlus, with one deliberate difference: this store is the only source of
 * Dhizuku access. A Shizuku grant does not give Dhizuku access and a Dhizuku grant does not
 * give Shizuku access. The two permission systems stay separate.
 *
 * Kept in the app itself because Dhizuku runs on Device Owner, not on the Shizuku service:
 * after a reboot, with Shizuku not started yet, apps the user allowed must keep working.
 * Keyed by uid, package and first-install time, so an app that was uninstalled and installed
 * again (even on the same uid) asks again, while updates keep the grant. Lives in
 * device-protected storage, which is readable before the first unlock, and is not in the
 * backup files.
 */
object DhizukuGrants {
    private const val FILE = "dhizuku_grants"
    private const val KEY = "granted"

    private val prefs: SharedPreferences
        get() =
            ShizukuApplication.appContext
                .createDeviceProtectedStorageContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun entry(packageName: String, uid: Int): String {
        val installed =
            try {
                ShizukuApplication.appContext.packageManager
                    .getPackageInfo(packageName, 0)
                    .firstInstallTime
            } catch (_: Exception) {
                -1L
            }
        return "$uid:$packageName:$installed"
    }

    fun isGranted(packageName: String, uid: Int): Boolean {
        if (packageName.isEmpty()) return false
        return entry(packageName, uid) in prefs.getStringSet(KEY, emptySet()).orEmpty()
    }

    @Synchronized
    fun grant(packageName: String, uid: Int) {
        if (packageName.isEmpty()) return
        val set = prefs.getStringSet(KEY, emptySet()).orEmpty().toMutableSet()
        if (set.add(entry(packageName, uid))) prefs.edit().putStringSet(KEY, set).commit()
    }

    /** Apps with a Dhizuku grant for their current install, as (package, uid). */
    fun all(): List<Pair<String, Int>> =
        prefs
            .getStringSet(KEY, emptySet())
            .orEmpty()
            .mapNotNull { e ->
                val parts = e.split(':', limit = 3)
                val uid = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
                val pkg = parts.getOrNull(1) ?: return@mapNotNull null
                (pkg to uid).takeIf { entry(pkg, uid) == e }
            }.distinct()

    @Synchronized
    fun revoke(packageName: String, uid: Int): Boolean {
        val prefix = "$uid:$packageName:"
        val set = prefs.getStringSet(KEY, emptySet()).orEmpty().toMutableSet()
        if (set.removeAll { it.startsWith(prefix) } &&
            !prefs.edit().putStringSet(KEY, set).commit()
        ) {
            return false
        }
        clearDelegatedScopes(packageName)
        return true
    }

    /**
     * Scopes a Dhizuku client set through us outlive its grant in Android unless they are
     * dropped here, which is what Dhizuku itself does when an app loses access. No-op unless
     * this app is the owner.
     */
    private fun clearDelegatedScopes(packageName: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val context = ShizukuApplication.appContext
            val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
            if (!dpm.isDeviceOwnerApp(context.packageName) && !dpm.isProfileOwnerApp(context.packageName)) return
            val admin = OwnerActivation.component(context)
            if (dpm.getDelegatedScopes(admin, packageName).isNotEmpty()) {
                dpm.setDelegatedScopes(admin, packageName, emptyList())
            }
        } catch (t: Throwable) {
            Diag.warn("Dhizuku", "clearing Dhizuku scopes failed for $packageName", t)
        }
    }
}
