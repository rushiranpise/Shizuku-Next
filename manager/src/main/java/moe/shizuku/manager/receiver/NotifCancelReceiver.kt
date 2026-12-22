package moe.shizuku.manager.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import moe.shizuku.manager.start.cancelPendingStart

class NotifCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The same stop the stop button makes: the watchdog must not bring back a start
        // somebody just called off, and the progress it showed has to end with it.
        // A cancel is best effort: there may be no WorkManager to cancel anything in, and a stop
        // the user asked for must still happen when there is none.
        cancelPendingStart(context, "cancelled from the notification")
    }
}
