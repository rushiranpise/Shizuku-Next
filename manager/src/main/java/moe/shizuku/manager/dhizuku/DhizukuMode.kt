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

    fun isActive(context: Context): Boolean =
        ShizukuSettings.isDhizukuModeEnabled() && OwnerActivation.isOwner(context)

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
        if (!ShizukuSettings.isDhizukuModeEnabled()) {
            throw SecurityException("Dhizuku Mode is off")
        }
        if (!OwnerActivation.isOwner(context)) {
            throw SecurityException("Shizuku-Next is not the Device Owner")
        }
        if (!isGranted(context, uid)) {
            throw SecurityException("Permission Denial: $func is not allowed from uid=$uid")
        }
    }
}
