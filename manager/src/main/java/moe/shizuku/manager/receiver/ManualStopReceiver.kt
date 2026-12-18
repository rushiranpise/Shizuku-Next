package moe.shizuku.manager.receiver

import android.content.Context
import android.content.Intent
import moe.shizuku.manager.start.stopShizuku
import moe.shizuku.manager.utils.CANONICAL_STOP_ACTION

class ManualStopReceiver : AuthenticatedReceiver() {

    companion object {
        /** Whether [action] asks this app to stop, under its current name or the stock one. */
        internal fun isStopAction(context: Context, action: String?): Boolean {
            val applicationId = context.packageName
            return action == "$applicationId.STOP" || action == CANONICAL_STOP_ACTION
        }

        /** The stop itself, shared with MainActivity when the intent is sent to the activity. */
        internal fun stop(context: Context) {
            // The same stop a tile or a widget makes: the rules about the watchdog and the
            // queued start live in one place, so a stop from outside the app cannot mean
            // something else.
            stopShizuku(context)
        }
    }

    override fun onAuthenticated(context: Context, intent: Intent) {
        // The runtime package: see [ManualStartReceiver] for why the build-time one is wrong
        // here. The stock action is accepted too, for clients written before the copy was
        // hidden.
        if (!isStopAction(context, intent.action)) return
        stop(context)
    }
}
