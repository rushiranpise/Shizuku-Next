package moe.shizuku.manager.dhizuku

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs client DhizukuUserService classes in this app's separate :dhizuku_user_service process.
 *
 * A UserService is third-party code that expects to run with the Device Owner's identity. It
 * lives in its own process so a crash or a blocking call in client code cannot take the manager
 * down. The class is loaded from the client package with createPackageContext, the same way
 * Dhizuku's own server does it.
 */
class DhizukuUserServiceHost : Service() {
    private val services = ConcurrentHashMap<String, IBinder>()

    private val host =
        object : IUserServiceHost.Stub() {
            override fun startService(component: ComponentName?): IBinder? = component?.let { start(it) }

            override fun stopService(component: ComponentName?) {
                component?.let { stop(it) }
            }

            override fun quit() {
                services.keys.toList().forEach { key ->
                    ComponentName.unflattenFromString(key)?.let { stop(it) }
                }
                stopSelf()
            }
        }

    override fun onBind(intent: Intent?): IBinder = host

    private fun start(component: ComponentName): IBinder? {
        val key = component.flattenToShortString()
        val existing = services[key]
        if (existing != null && existing.isBinderAlive) return existing
        services.remove(key)
        return try {
            val packageContext =
                createPackageContext(
                    component.packageName,
                    Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY
                )
            val clazz = packageContext.classLoader.loadClass(component.className)
            val instance =
                try {
                    clazz.getConstructor(Context::class.java).newInstance(applicationContext)
                } catch (_: NoSuchMethodException) {
                    clazz.getConstructor().newInstance()
                }
            val service = instance as? IBinder ?: return null
            // Transaction 1 is the client interface's reserved onCreate method.
            if (!lifecycle(service, 1)) return null
            services[key] = service
            service
        } catch (t: Throwable) {
            Log.w("DhizukuUserService", "Could not start ${component.flattenToShortString()}", t)
            null
        }
    }

    private fun stop(component: ComponentName) {
        val key = component.flattenToShortString()
        val service = services.remove(key) ?: return
        runCatching { lifecycle(service, 2) } // Transaction 2 is the reserved onDestroy method.
    }

    private fun lifecycle(service: IBinder, code: Int): Boolean {
        val descriptor = service.interfaceDescriptor ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            service.transact(IBinder.FIRST_CALL_TRANSACTION + code, data, reply, IBinder.FLAG_ONEWAY)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
