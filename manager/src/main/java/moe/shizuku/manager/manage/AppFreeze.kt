package moe.shizuku.manager.manage

import android.content.Context
import android.content.pm.ApplicationInfo
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.dhizuku.DpmAppHider
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.UserHandleCompat

/**
 * Freezes and unfreezes an app for the app list.
 *
 * When "Freeze with device policy" is on and Shizuku-Next is the Device Owner or Profile Owner,
 * freezing goes through device policy suspension in the manager. Otherwise, or for a work profile
 * copy, it uses the Shizuku shell suspend command. Unfreezing always tries device policy first for
 * an app that is already suspended by it, so turning the setting off cannot leave that app stuck.
 */
object AppFreeze {
    /** True when the current state of [packageName] can be changed with the available paths. */
    fun canSetFrozen(
        context: Context,
        packageName: String,
        currentlyFrozen: Boolean,
        shellRunning: Boolean = ShizukuStateMachine.isRunning()
    ): Boolean {
        if (shellRunning) return true
        if (!DpmAppHider.isAvailable(context)) return false
        return if (currentlyFrozen) {
            DpmAppHider.isFrozen(context, packageName)
        } else {
            ShizukuSettings.isDpmFreezeEnabled()
        }
    }

    fun setFrozen(context: Context, packageName: String, uid: Int, frozen: Boolean): Boolean {
        val appContext = context.applicationContext
        val userId = UserHandleCompat.getUserId(uid)
        val myUser = userId == UserHandleCompat.myUserId()

        if (frozen) {
            val useDpm =
                myUser &&
                    ShizukuSettings.isDpmFreezeEnabled() &&
                    DpmAppHider.isAvailable(appContext)
            if (useDpm && DpmAppHider.setFrozen(appContext, packageName, true)) return true
            if (!ShizukuStateMachine.isRunning()) return false
            return PackageTools.setSuspended(appContext, packageName, true, userId) &&
                isSuspended(appContext, packageName, userId)
        }

        if (myUser && DpmAppHider.isAvailable(appContext) && DpmAppHider.isFrozen(appContext, packageName)) {
            DpmAppHider.setFrozen(appContext, packageName, false)
        }
        if (isSuspended(appContext, packageName, userId) && ShizukuStateMachine.isRunning()) {
            PackageTools.setSuspended(appContext, packageName, false, userId)
        }
        return !isSuspended(appContext, packageName, userId)
    }

    private fun isSuspended(context: Context, packageName: String, userId: Int): Boolean {
        val info = InstalledPackages.one(context, packageName, 0, userId) ?: return false
        return (info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SUSPENDED != 0
    }
}
