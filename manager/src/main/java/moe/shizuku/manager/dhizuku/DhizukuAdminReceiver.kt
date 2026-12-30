package moe.shizuku.manager.dhizuku

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.widget.Toast
import moe.shizuku.manager.R

/** Device Admin receiver for Dhizuku. Ported from ShizukuPlus. */
class DhizukuAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Toast.makeText(context, R.string.dhizuku_device_owner_enabled, Toast.LENGTH_SHORT).show()
        OwnerActivation.enableBackupService(context)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        DhizukuMode.onOwnerRemoved()
        Toast.makeText(context, R.string.dhizuku_device_owner_disabled, Toast.LENGTH_SHORT).show()
    }

    override fun onTransferOwnershipComplete(context: Context, bundle: PersistableBundle?) {
        super.onTransferOwnershipComplete(context, bundle)
        OwnerActivation.onOwnershipReceived(context)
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
