package moe.shizuku.manager.legacy

import android.os.Build
import android.os.Bundle
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.shell.ShellBinderRequestHandler

class ShellRequestHandlerActivity : AppActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Who started this, when the platform can say. Before Android 14 the activity has no
        // answer to that, and the handler keeps the answer it gave then.
        val callerUid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            launchedFromUid.takeIf { it >= 0 }
        } else {
            null
        }
        ShellBinderRequestHandler.handleRequest(this, intent, callerUid)
        finish()
    }
}
