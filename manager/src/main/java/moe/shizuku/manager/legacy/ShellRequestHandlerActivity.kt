package moe.shizuku.manager.legacy

import android.os.Build
import android.os.Bundle
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.shell.ShellBinderRequestHandler

class ShellRequestHandlerActivity : AppActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Known only from Android 14 and only for a caller that shares its identity, which most
        // do not. See [ShellBinderRequestHandler.handleRequest].
        val callerUid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            launchedFromUid.takeIf { it >= 0 }
        } else {
            null
        }
        ShellBinderRequestHandler.handleRequest(this, intent, callerUid)
        finish()
    }
}
