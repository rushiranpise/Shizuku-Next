package moe.shizuku.manager.receiver

import android.content.Context
import android.content.Intent
import moe.shizuku.manager.utils.CANONICAL_START_ACTION

class ManualStartReceiver : AuthenticatedReceiver() {

    companion object {
        /** Whether [action] asks this app to start, under its current name or the stock one. */
        internal fun isStartAction(context: Context, action: String?): Boolean {
            val applicationId = context.packageName
            return action == "$applicationId.START" || action == CANONICAL_START_ACTION
        }

        /** The start itself, shared with MainActivity when the intent is sent to the activity. */
        internal fun start(context: Context) {
            // Deliberately not userInitiated, though a person did ask for this somewhere: the
            // request arrived as a broadcast from another app, so there is nobody in front of
            // *this* screen to tell. The difference is what happens on a wireless start with no
            // Wi-Fi - a start somebody tapped is answered at once with "connect to Wi-Fi",
            // while this one waits for the network like any unattended start, which is what an
            // automation tool calling this expects. It is also what this fork's base did before
            // the flag was passed here.
            //
            // It does replace a start already in flight. A stuck boot or watchdog attempt used
            // to swallow every later intent by being joined, and only a tap in the app could
            // replace it; a deliberate start from an automation has the same reason to try
            // again.
            ShizukuReceiverStarter.start(
                context,
                reason = "manual-start",
                replaceInFlight = true
            )
        }
    }

    override fun onAuthenticated(context: Context, intent: Intent) {
        // The package as it is now, not as it was built: a hidden copy answers to its own name,
        // and the build-time one would leave every automation aimed at the copy ignored in
        // silence. A client written before the copy was hidden still sends the stock action,
        // which the manifest keeps beside the renamed one (issue #349).
        if (!isStartAction(context, intent.action)) return
        start(context)
    }
}
