package moe.shizuku.manager.authorization

import android.os.Parcel
import android.util.Log
import moe.shizuku.manager.ShizukuSettings
import rikka.shizuku.Shizuku
import rikka.shizuku.server.ServerConstants
import java.util.concurrent.Executors

/**
 * Per-app API scopes, adapted from ShizukuPlus.
 *
 * The manager keeps the rules in its preferences and sends them to the server, which persists
 * them and enforces them on binder calls, shell processes, rish and user services.
 */
object ApiScopes {
    const val SHELL = "shell"
    const val PACKAGE_MANAGER = "package_manager"
    const val ACTIVITY_MANAGER = "activity_manager"
    const val APPOPS = "appops"
    const val SYSTEM_SETTINGS = "system_settings"

    /** The scopes shown for each app, in dialog order. */
    val all = listOf(SHELL, PACKAGE_MANAGER, ACTIVITY_MANAGER, APPOPS, SYSTEM_SETTINGS)

    /** Tool scopes whose absence also takes shell away unless the app keeps shell commands. */
    val toolScopes = listOf(PACKAGE_MANAGER, ACTIVITY_MANAGER, APPOPS, SYSTEM_SETTINGS)

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "api-scopes-sync").apply { isDaemon = true }
    }

    @Volatile
    private var queued = false

    fun scheduleSync() {
        if (queued) return
        queued = true
        executor.execute {
            queued = false
            runCatching { syncNow() }
        }
    }

    fun syncNow(): Boolean {
        val binder = Shizuku.getBinder() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken("moe.shizuku.server.IShizukuService")
            data.writeString(ShizukuSettings.getPerAppDisabledScopesSerialized())
            data.writeString(ShizukuSettings.getShellAllowedPackagesSerialized())
            binder.transact(ServerConstants.BINDER_TRANSACTION_setScopeRules, data, reply, 0)
            reply.readException()
            true
        } catch (e: Throwable) {
            Log.w("ApiScopes", "Could not send API scope rules to the server", e)
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }
}
