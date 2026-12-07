package moe.shizuku.manager.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings

class NotifAttemptReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Retry the method the start was asked for, not whatever is default now.
        val startMethod = intent.getIntExtra(
            AppConstants.EXTRA_START_METHOD,
            ShizukuSettings.getStartMethod()
        )

        ShizukuReceiverStarter.start(
            context,
            userInitiated = true,
            startMethod = startMethod,
            reason = "notification-retry",
            tryPreferredNoWifi = startMethod == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
        )
    }
}
