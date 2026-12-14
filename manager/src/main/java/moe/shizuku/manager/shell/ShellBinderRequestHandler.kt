package moe.shizuku.manager.shell

import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.Parcel
import moe.shizuku.manager.authorization.AuthorizationManager
import moe.shizuku.manager.utils.Logger.LOGGER
import moe.shizuku.manager.utils.ApkUtils.ORIGINAL_PACKAGE_NAME
import rikka.shizuku.Shizuku

object ShellBinderRequestHandler {

    private const val ACTION = "rikka.shizuku.intent.action.REQUEST_BINDER"

    private const val ROOT_UID = 0
    private const val SHELL_UID = 2000

    /** Whether [intent] says where an answer should go. One that does not is not a request. */
    fun hasCallback(intent: Intent): Boolean = callbackOf(intent) != null

    /** Caught, because the extras are whatever the sender made of them. */
    private fun callbackOf(intent: Intent): IBinder? = runCatching {
        intent.getBundleExtra("data")?.getBinder("binder")
    }.getOrNull()

    /**
     * Answers a legacy binder request.
     *
     * [callerUid] is the uid of the app or shell that asked, or null when it is not known. The
     * platform names it only from Android 14, and only for a sender that chose to share its
     * identity, which is not the default: the shells in use do not either, so an unknown sender
     * has to be answered. That makes this a courtesy and not a protection. What protects the API
     * is the server, which checks the permission of whoever makes each call.
     */
    fun handleRequest(context: Context, intent: Intent, callerUid: Int? = null): Boolean {
        if (intent.action != ACTION) {
            return false
        }

        if (callerUid != null && !isTrustedCaller(context, callerUid)) {
            LOGGER.w("Binder request from uid $callerUid refused")
            return false
        }

        val binder = callbackOf(intent) ?: return false
        val shizukuBinder = Shizuku.getBinder()
        if (shizukuBinder == null) {
            // Sending a null binder and returning success made a stopped server look like a
            // delivered binder. The caller is left to its own timeout and retry instead.
            LOGGER.w("Binder not received or Shizuku service not running")
            return false
        }

        val data = Parcel.obtain()
        return try {
            data.writeStrongBinder(shizukuBinder)
            // Read by shells exported by older versions, which load their classes from it. Not said
            // to anybody while there is no server: the path carries the package name, which is the
            // one thing a hidden copy keeps quiet.
            data.writeString(context.applicationInfo.sourceDir)
            binder.transact(1, data, null, IBinder.FLAG_ONEWAY)
            true
        } catch (e: Throwable) {
            e.printStackTrace()
            false
        } finally {
            data.recycle()
        }
    }

    /**
     * Root, the shell and this app always ask. So does the stub that carries the old package name:
     * it is the forwarding point a client reaches when the manager was renamed to hide it, and
     * nothing here can tell it from an app that took the name while it was free. An app that
     * already holds a Shizuku grant is allowed too, because it can reach the same binder through
     * the provider; an app with no grant is not.
     */
    private fun isTrustedCaller(context: Context, uid: Int): Boolean {
        if (uid == ROOT_UID || uid == SHELL_UID || uid == android.os.Process.myUid()) {
            return true
        }

        val packages = runCatching { context.packageManager.getPackagesForUid(uid) }
            .getOrNull()
            .orEmpty()
        for (packageName in packages) {
            if (packageName == ORIGINAL_PACKAGE_NAME) return true
            if (runCatching { AuthorizationManager.granted(packageName, uid) }
                    .getOrDefault(false)
            ) {
                return true
            }
        }
        return false
    }
}
