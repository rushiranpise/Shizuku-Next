package moe.shizuku.manager.dhizuku

import android.content.Context
import android.os.Binder
import android.os.Process
import moe.shizuku.manager.ShizukuSettings

/**
 * The shared checks for Dhizuku Mode.
 *
 * Dhizuku access is checked only here and only against [DhizukuGrants]. The Shizuku manager's
 * own grants are not consulted, so one permission can never turn into the other.
 */
object DhizukuMode {
    /** Server API code and name this app implements, matching Dhizuku-API 0.3.0. */
    const val VERSION_CODE = 12
    const val VERSION_NAME = "0.3.0"

    fun isEnabled(): Boolean = ShizukuSettings.isDhizukuModeEnabled()

    /**
     * Owner activation, from this app or a computer, turns sharing on. A manual switch-off
     * stays off until the user turns sharing on again or an owner is activated again.
     * Returns whether sharing is on and this app is the owner.
     */
    fun syncSharingWithOwner(context: Context): Boolean {
        if (!OwnerActivation.isOwner(context)) return false
        if (!ShizukuSettings.isDhizukuModeEnabled() && !ShizukuSettings.isDhizukuSharingUserDisabled()) {
            ShizukuSettings.setDhizukuModeEnabled(true)
        }
        return ShizukuSettings.isDhizukuModeEnabled()
    }

    fun onOwnerActivated() {
        ShizukuSettings.setDhizukuModeEnabled(true)
        ShizukuSettings.setDhizukuSharingUserDisabled(false)
    }

    fun onOwnerRemoved() {
        ShizukuSettings.setDhizukuModeEnabled(false)
        ShizukuSettings.setDhizukuSharingUserDisabled(false)
    }

    /** The user's own switch choice; turning sharing off here keeps it off. */
    fun setSharingEnabled(enabled: Boolean) {
        ShizukuSettings.setDhizukuModeEnabled(enabled)
        ShizukuSettings.setDhizukuSharingUserDisabled(!enabled)
    }

    fun isActive(context: Context): Boolean = syncSharingWithOwner(context)

    fun packageNameForUid(context: Context, uid: Int): String =
        context.packageManager.getPackagesForUid(uid)?.firstOrNull().orEmpty()

    fun isGranted(context: Context, uid: Int): Boolean {
        if (uid == Process.myUid()) return true
        val packageName = packageNameForUid(context, uid)
        return DhizukuGrants.isGranted(packageName, uid)
    }

    fun isAuthorized(context: Context, uid: Int): Boolean =
        isActive(context) && isGranted(context, uid)

    fun isPermissionGranted(context: Context, uid: Int): Boolean =
        runCatching { isAuthorized(context, uid) }.getOrDefault(false)

    fun enforceAuthorized(context: Context, func: String) {
        val uid = Binder.getCallingUid()
        if (!isActive(context)) {
            throw SecurityException(
                if (OwnerActivation.isOwner(context)) "Dhizuku Mode is off"
                else "Shizuku-Next is not the Device Owner"
            )
        }
        if (!isGranted(context, uid)) {
            throw SecurityException("Permission Denial: $func is not allowed from uid=$uid")
        }
    }
}
