package moe.shizuku.manager.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.worker.AdbStartWorker

class NotifRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val startMethod = intent.getIntExtra(
            AppConstants.EXTRA_START_METHOD,
            ShizukuSettings.getStartMethod()
        )
        val forceNormal = intent.getBooleanExtra(AdbStartWorker.KEY_FORCE_NORMAL, false)
        ShizukuReceiverStarter.updateNotification(
            context,
            ShizukuReceiverStarter.WorkerState.RUNNING,
            startMethod,
            forceNormal
        )
    }
}
