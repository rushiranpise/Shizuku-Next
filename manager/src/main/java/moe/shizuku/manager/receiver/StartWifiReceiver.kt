package moe.shizuku.manager.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import moe.shizuku.manager.worker.StartWifiWait

/**
 * Receives the Wi-Fi availability callback for an automatic start that is waiting for Wi-Fi.
 * The system sends it even when the app process is dead; [StartWifiWait] decides what the
 * waiting work needs.
 */
class StartWifiReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        StartWifiWait.onWifiAvailable(context, goAsync())
    }
}
