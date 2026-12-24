package moe.shizuku.manager.dhizuku

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.UserManager
import moe.shizuku.manager.manage.BootCriticalPackages
import moe.shizuku.manager.manage.InstalledPackages

/**
 * Device Owner controls ported from ShizukuPlus: block screen capture, block USB file transfer
 * and manage suspended apps.
 *
 * Suspending never accepts a boot-critical package. The app picker hides them, and the check
 * runs again here, so a stale or tampered selection cannot suspend System UI or Settings.
 */
object DhizukuAdminControls {
    data class SuspendPlan(val toSuspend: List<String>, val toUnsuspend: List<String>)

    data class SuspendResult(
        val suspended: List<String>,
        val unsuspended: List<String>,
        val failed: List<String>,
        val error: String? = null
    )

    internal fun planSuspension(
        installed: Set<String>,
        currentlySuspended: Set<String>,
        desired: Set<String>,
        bootCritical: Set<String>
    ): SuspendPlan {
        val target = desired.filterTo(mutableSetOf()) { it in installed && it !in bootCritical }
        return SuspendPlan(
            toSuspend = (target - currentlySuspended).sorted(),
            toUnsuspend = (currentlySuspended - target).sorted()
        )
    }

    @Suppress("DEPRECATION")
    fun isScreenCaptureDisabled(context: Context): Boolean =
        runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            dpm.getScreenCaptureDisabled(OwnerActivation.component(context))
        }.getOrDefault(false)

    fun setScreenCaptureDisabled(context: Context, disabled: Boolean): Boolean =
        runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            dpm.setScreenCaptureDisabled(OwnerActivation.component(context), disabled)
            true
        }.getOrDefault(false)

    fun isUsbFileTransferBlocked(context: Context): Boolean =
        runCatching {
            val um = context.getSystemService(Context.USER_SERVICE) as UserManager
            um.hasUserRestriction(UserManager.DISALLOW_USB_FILE_TRANSFER)
        }.getOrDefault(false)

    fun setUsbFileTransferBlocked(context: Context, blocked: Boolean): Boolean =
        runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = OwnerActivation.component(context)
            if (blocked) {
                dpm.addUserRestriction(admin, UserManager.DISALLOW_USB_FILE_TRANSFER)
            } else {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_USB_FILE_TRANSFER)
            }
            true
        }.getOrDefault(false)

    fun installedPackages(context: Context): List<PackageInfo> =
        InstalledPackages.all(context.applicationContext, 0)
            .filter { it.applicationInfo != null }
            .distinctBy { it.packageName }

    fun suspendedPackages(context: Context): Set<String> =
        installedPackages(context)
            .filter { isSuspended(it) }
            .map { it.packageName }
            .toSet()

    private fun isSuspended(info: PackageInfo): Boolean =
        ((info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SUSPENDED) != 0

    fun applySuspendedPackages(context: Context, desired: Set<String>): SuspendResult {
        return try {
            val appContext = context.applicationContext
            val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = OwnerActivation.component(appContext)
            val apps = installedPackages(appContext)
            val installed = apps.map { it.packageName }.toSet()
            val bootCritical =
                apps.filter { BootCriticalPackages.isBootCritical(it.packageName, it.applicationInfo) }
                    .map { it.packageName }
                    .toSet()
            val currentlySuspended = apps.filter { isSuspended(it) }.map { it.packageName }.toSet()
            val plan = planSuspension(installed, currentlySuspended, desired, bootCritical)
            val failed = mutableListOf<String>()
            if (plan.toUnsuspend.isNotEmpty()) {
                dpm.setPackagesSuspended(admin, plan.toUnsuspend.toTypedArray(), false)
                    ?.let { failed.addAll(it.toList()) }
            }
            if (plan.toSuspend.isNotEmpty()) {
                dpm.setPackagesSuspended(admin, plan.toSuspend.toTypedArray(), true)
                    ?.let { failed.addAll(it.toList()) }
            }
            SuspendResult(plan.toSuspend, plan.toUnsuspend, failed)
        } catch (e: Exception) {
            SuspendResult(emptyList(), emptyList(), emptyList(), e.message ?: e.javaClass.simpleName)
        }
    }
}
