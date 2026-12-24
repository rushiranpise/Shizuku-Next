package moe.shizuku.manager.dhizuku

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings

/** Device Admin receiver for Dhizuku Mode. Ported from ShizukuPlus. */
class DhizukuAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Toast.makeText(context, R.string.dhizuku_device_owner_enabled, Toast.LENGTH_SHORT).show()
        // setBackupServiceEnabled is API 26+, and a missing method is an Error the catch below misses.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
            val componentName = OwnerActivation.component(context)
            dpm.setBackupServiceEnabled(componentName, true)
        } catch (_: Exception) {
            // Ignored, may not be device owner yet or method not available
        }
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        ShizukuSettings.setDhizukuModeEnabled(false)
        ShizukuSettings.setDhizukuSharingUserDisabled(false)
        Toast.makeText(context, R.string.dhizuku_device_owner_disabled, Toast.LENGTH_SHORT).show()
    }

    override fun onLockTaskModeEntering(context: Context, intent: Intent, pkg: String) {
        super.onLockTaskModeEntering(context, intent, pkg)
        DhizukuLockTaskListeners.notifyLockTaskModeChanged(true, pkg)
    }

    override fun onLockTaskModeExiting(context: Context, intent: Intent) {
        super.onLockTaskModeExiting(context, intent)
        DhizukuLockTaskListeners.notifyLockTaskModeChanged(false, null)
    }
}
