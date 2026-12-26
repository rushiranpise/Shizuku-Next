package moe.shizuku.manager.dhizuku

import android.app.admin.DevicePolicyManager
import android.content.Context
import moe.shizuku.manager.manage.BootCriticalPackages
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.UserHandleCompat

/**
 * Freezes and unfreezes apps through DevicePolicyManager when Shizuku-Next itself is the Device
 * Owner or Profile Owner. Device policy only accepts these calls from the app that owns the admin
 * component, so this must run in the manager and cannot run in the Shizuku server.
 *
 * Uses suspension, not hiding: a hidden package reads as uninstalled to app queries and would
 * leave the app list, with no way to unfreeze it from there. A suspended app stays listed and can
 * be unfrozen. Ported from ShizukuPlus; boot-critical packages are always refused.
 */
object DpmAppHider {
    private fun dpm(context: Context): DevicePolicyManager? =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager

    private fun admin(context: Context) = OwnerActivation.component(context)

    fun isAvailable(context: Context): Boolean =
        runCatching {
            val dpm = dpm(context) ?: return@runCatching false
            dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName)
        }.getOrDefault(false)

    fun isFrozen(context: Context, packageName: String): Boolean =
        runCatching {
            dpm(context)?.isPackageSuspended(admin(context), packageName) == true
        }.getOrDefault(false)

    private fun isBootCritical(context: Context, packageName: String): Boolean {
        val info =
            InstalledPackages.one(context, packageName, 0, UserHandleCompat.myUserId())
                ?.applicationInfo
                ?: runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
        return BootCriticalPackages.isBootCritical(packageName, info)
    }

    /** Returns true only when device policy applied the change. */
    fun setFrozen(context: Context, packageName: String, frozen: Boolean): Boolean {
        if (packageName.isBlank()) return false
        if (frozen && isBootCritical(context, packageName)) {
            Diag.warn("DpmAppHider", "refused boot-critical package $packageName")
            return false
        }
        return try {
            // Returns the packages that could not be changed.
            dpm(context)?.setPackagesSuspended(admin(context), arrayOf(packageName), frozen)
                ?.isEmpty() == true
        } catch (e: Exception) {
            Diag.warn("DpmAppHider", "setPackagesSuspended($packageName, $frozen) failed", e)
            false
        }
    }
}
