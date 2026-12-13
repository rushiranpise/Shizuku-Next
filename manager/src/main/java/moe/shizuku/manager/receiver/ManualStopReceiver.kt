package moe.shizuku.manager.receiver

import android.content.Context
import android.content.Intent
import moe.shizuku.manager.start.stopShizuku
import moe.shizuku.manager.utils.CANONICAL_STOP_ACTION

class ManualStopReceiver : AuthenticatedReceiver() {
    override fun onAuthenticated(context: Context, intent: Intent) {
        // The runtime package: see [ManualStartReceiver] for why the build-time one is wrong here.
        // The stock action is accepted too, for clients written before the copy was hidden.
        val applicationId = context.packageName
        if (intent.action != "${applicationId}.STOP" && intent.action != CANONICAL_STOP_ACTION) return

        // The same stop a tile or a widget makes: the rules about the watchdog and the queued
        // start live in one place, so a stop from outside the app cannot mean something else.
        stopShizuku(context)
    }
}
