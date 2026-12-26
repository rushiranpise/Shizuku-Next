package moe.shizuku.manager.dhizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import com.rosan.dhizuku.aidl.IDhizukuUserServiceConnection
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.utils.Diag
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Tracks the Dhizuku UserService bindings of every granted client.
 *
 * The client passes a ComponentName in the args bundle and a connection callback. The service
 * class runs in the host process ([DhizukuUserServiceHost]); this object starts it, links the
 * client binder's death to a cleanup, and notifies the connection when it is ready.
 * Ported from Dhizuku-API's UserServiceConnections / UserServiceConnection.
 */
object DhizukuUserServices {
    private const val EXTRA_COMPONENT = "component"
    private const val MIN_CLIENT_VERSION_FAILED = 2
    private const val START_FAILED = 2 // DhizukuUserServiceError.START_FAILED

    private class Connection(val binder: IDhizukuUserServiceConnection, val clientVersion: Int)

    private class Entry(
        val component: ComponentName,
        val args: Bundle
    ) {
        val connections = ArrayList<Connection>()
        var service: IBinder? = null
        var starting = false
    }

    private val lock = Any()
    private val entries = HashMap<String, Entry>()

    private val executor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "DhizukuUserService").apply { isDaemon = true }
        }

    @Volatile private var host: IUserServiceHost? = null
    @Volatile private var hostConnection: ServiceConnection? = null

    private val context: Context
        get() = ShizukuApplication.appContext

    private fun key(uid: Int, pid: Int, component: ComponentName): String =
        "$uid:$pid{${component.flattenToShortString()}}"

    fun componentOf(args: Bundle): ComponentName? {
        args.classLoader = ComponentName::class.java.classLoader
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            args.getParcelable(EXTRA_COMPONENT, ComponentName::class.java)
        } else {
            @Suppress("DEPRECATION")
            args.getParcelable(EXTRA_COMPONENT)
        }
    }

    fun bind(
        uid: Int,
        pid: Int,
        clientVersion: Int,
        args: Bundle,
        connection: IDhizukuUserServiceConnection
    ) {
        val component = componentOf(args) ?: throw SecurityException("UserService component is null")
        val key = key(uid, pid, component)
        var notifyNow: Pair<Bundle, IBinder>? = null
        synchronized(lock) {
            val entry =
                entries.getOrPut(key) {
                    Entry(component, Bundle(args))
                }
            if (entry.connections.none { it.binder.asBinder() == connection.asBinder() }) {
                val linked =
                    runCatching {
                        connection.asBinder().linkToDeath({ onConnectionDied(key, connection.asBinder()) }, 0)
                    }.isSuccess
                if (!linked) return
                entry.connections.add(Connection(connection, clientVersion))
            }
            val service = entry.service
            if (service != null && service.isBinderAlive) {
                notifyNow = entry.args to service
            } else if (!entry.starting) {
                entry.starting = true
                executor.execute { startEntry(key) }
            }
        }
        notifyNow?.let { (bundle, service) -> notifyConnected(connection, bundle, service) }
    }

    fun unbind(uid: Int, pid: Int, args: Bundle) {
        val component = componentOf(args) ?: return
        val key = key(uid, pid, component)
        val removed: Entry?
        synchronized(lock) {
            removed = entries.remove(key)
        }
        if (removed != null) stopServiceAsync(component)
    }

    fun unbindByConnection(
        uid: Int,
        pid: Int,
        args: Bundle,
        connection: IDhizukuUserServiceConnection
    ) {
        val component = componentOf(args) ?: return
        val key = key(uid, pid, component)
        val stop: Boolean
        synchronized(lock) {
            val entry = entries[key] ?: return
            entry.connections.removeAll { it.binder.asBinder() == connection.asBinder() }
            if (entry.connections.isEmpty()) {
                entries.remove(key)
                stop = true
            } else {
                stop = false
            }
        }
        if (stop) stopServiceAsync(component)
    }

    private fun startEntry(key: String) {
        val snapshot: Entry = synchronized(lock) { entries[key] } ?: return
        val iface = obtainHost()
        val service =
            try {
                iface?.startService(snapshot.component)
            } catch (e: Exception) {
                Diag.warn("DhizukuUserService", "Could not start the user service", e)
                null
            }
        if (service != null && service.isBinderAlive) {
            val connections: List<Connection>
            synchronized(lock) {
                val entry = entries[key]
                if (entry == null) {
                    // Unbound while starting: stop what was just started.
                    runCatching { iface?.stopService(snapshot.component) }
                    return
                }
                entry.starting = false
                if (entry.service == null) {
                    entry.service = service
                    runCatching {
                        service.linkToDeath({ onServiceDied(key, service) }, 0)
                    }
                }
                connections = entry.connections.toList()
            }
            connections.forEach { notifyConnected(it.binder, snapshot.args, service) }
        } else {
            val connections: List<Connection>
            synchronized(lock) {
                val entry = entries[key]
                entry?.starting = false
                connections = entry?.connections?.toList().orEmpty()
                if (entry != null && entry.connections.isEmpty()) entries.remove(key)
            }
            connections.forEach { notifyFailed(it, snapshot.args, START_FAILED) }
        }
    }

    private fun onConnectionDied(key: String, binder: IBinder) {
        val component: ComponentName?
        synchronized(lock) {
            val entry = entries[key] ?: return
            entry.connections.removeAll { it.binder.asBinder() == binder }
            if (entry.connections.isEmpty()) {
                entries.remove(key)
                component = entry.component
            } else {
                component = null
            }
        }
        component?.let { stopServiceAsync(it) }
    }

    private fun onServiceDied(key: String, service: IBinder) {
        synchronized(lock) {
            val entry = entries[key] ?: return
            if (entry.service == service) entries.remove(key)
        }
    }

    private fun stopServiceAsync(component: ComponentName) {
        executor.execute {
            synchronized(lock) {
                // Serialized with bind(): a bind that arrives after this point starts its service
                // again on this same single thread, so its service cannot be stopped by mistake.
                if (entries.values.any { it.component == component }) return@execute
                val iface = host
                if (iface == null || !iface.asBinder().isBinderAlive) {
                    if (entries.isEmpty()) releaseHostConnection()
                    return@execute
                }
                if (entries.isEmpty()) {
                    shutdownHostLocked(iface)
                } else {
                    runCatching { iface.stopService(component) }
                }
            }
        }
    }

    // Called on the executor with lock held.
    private fun shutdownHostLocked(iface: IUserServiceHost) {
        runCatching { iface.quit() }
        releaseHostConnection()
    }

    private fun releaseHostConnection() {
        val connection = hostConnection
        hostConnection = null
        host = null
        if (connection != null) {
            runCatching { context.unbindService(connection) }
        }
    }

    private fun notifyConnected(
        connection: IDhizukuUserServiceConnection,
        args: Bundle,
        service: IBinder
    ) {
        try {
            connection.connected(args, service)
        } catch (e: RemoteException) {
            Diag.warn("DhizukuUserService", "Failed to notify the connection", e)
        } catch (_: RuntimeException) {
        }
    }

    private fun notifyFailed(connection: Connection, args: Bundle, reason: Int) {
        if (connection.clientVersion < MIN_CLIENT_VERSION_FAILED) return
        try {
            connection.binder.failed(args, reason)
        } catch (e: RemoteException) {
            Diag.warn("DhizukuUserService", "Failed to report the user service failure", e)
        } catch (_: RuntimeException) {
        }
    }

    // Runs on the single user service thread. Binding callbacks land on the main looper, which
    // stays free while this thread waits for them.
    private fun obtainHost(): IUserServiceHost? {
        host?.let { if (it.asBinder().isBinderAlive) return it }
        releaseHostConnection()
        val latch = CountDownLatch(1)
        var result: IUserServiceHost? = null
        val connection =
            object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    val iface = binder?.let { IUserServiceHost.Stub.asInterface(it) }
                    if (hostConnection === this) {
                        host = iface
                        result = iface
                    }
                    latch.countDown()
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    if (hostConnection === this) host = null
                }
            }
        hostConnection = connection
        val bound =
            runCatching {
                context.bindService(
                    Intent(context, DhizukuUserServiceHost::class.java),
                    connection,
                    Context.BIND_AUTO_CREATE
                )
            }.getOrDefault(false)
        if (!bound) {
            if (hostConnection === connection) hostConnection = null
            return null
        }
        val connected =
            try {
                latch.await(3, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
        val iface = result
        if (!connected || iface == null || !iface.asBinder().isBinderAlive) {
            if (hostConnection === connection) {
                releaseHostConnection()
            } else {
                runCatching { context.unbindService(connection) }
            }
            return null
        }
        return iface
    }
}
