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

        // "Retry now" skips the background Wi-Fi wait. If this method still needs Wi-Fi, the
        // shared starter can report that immediately. Before queueing a replacement it cancels
        // any foreground attempt begun before the first unlock and waits for it to finish.
        ShizukuReceiverStarter.start(
            context,
            userInitiated = true,
            startMethod = startMethod,
            reason = "notification-retry",
            tryPreferredNoWifi = startMethod == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
        )
    }
}
