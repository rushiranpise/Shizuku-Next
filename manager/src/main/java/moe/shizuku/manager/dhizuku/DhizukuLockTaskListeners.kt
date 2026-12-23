package moe.shizuku.manager.dhizuku

import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import com.rosan.dhizuku.aidl.IDhizukuLockTaskModeListener
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

/**
 * Registered lock task mode listeners from Dhizuku clients.
 *
 * The Device Admin receiver gets onLockTaskModeEntering/Exiting because this app is the Device
 * Owner; these callbacks pass them on to every granted client that asked. Removed when the
 * client binder dies.
 *
 * Ported from Dhizuku-API's LockTaskModeListeners. On Android 16+ a client process can be frozen
 * while it has a registered listener, so the latest event is buffered and delivered when the
 * binder unfreezes instead of being dropped or blocking the server.
 */
object DhizukuLockTaskListeners {
    private val lock = Any()
    private val listeners = LinkedHashMap<IBinder, Entry>()

    private class Entry(
        val binder: IBinder,
        val listener: IDhizukuLockTaskModeListener,
        val recipient: IBinder.DeathRecipient
    ) {
        @Volatile var frozen = false
        var hasPending = false
        var pendingEntering = false
        var pendingPkg: String? = null
        @Volatile var frozenCallback: Any? = null
    }

    fun add(listener: IDhizukuLockTaskModeListener?) {
        if (listener == null) return
        val binder = listener.asBinder() ?: return
        synchronized(lock) {
            if (listeners.containsKey(binder)) return
        }
        val recipient = IBinder.DeathRecipient { removeByBinder(binder) }
        try {
            binder.linkToDeath(recipient, 0)
        } catch (_: RemoteException) {
            return
        }
        val entry = Entry(binder, listener, recipient)
        synchronized(lock) {
            if (listeners.containsKey(binder)) {
                runCatching { binder.unlinkToDeath(recipient, 0) }
                return
            }
            listeners[binder] = entry
        }
        registerFrozenCallback(entry)
    }

    fun remove(listener: IDhizukuLockTaskModeListener?) {
        if (listener == null) return
        val binder = listener.asBinder() ?: return
        removeByBinder(binder)
    }

    private fun removeByBinder(binder: IBinder) {
        val entry =
            synchronized(lock) {
                listeners.remove(binder)
            } ?: return
        runCatching { binder.unlinkToDeath(entry.recipient, 0) }
        unregisterFrozenCallback(entry)
    }

    fun notifyLockTaskModeChanged(entering: Boolean, pkg: String?) {
        for (entry in snapshot()) {
            val deliverNow =
                synchronized(lock) {
                    if (listeners[entry.binder] !== entry) return@synchronized false
                    if (entry.frozen) {
                        entry.hasPending = true
                        entry.pendingEntering = entering
                        entry.pendingPkg = pkg
                        false
                    } else {
                        true
                    }
                }
            if (deliverNow) deliver(entry, entering, pkg)
        }
    }

    private fun deliver(entry: Entry, entering: Boolean, pkg: String?) {
        if (!entry.binder.isBinderAlive) {
            removeByBinder(entry.binder)
            return
        }
        try {
            entry.listener.onLockTaskModeChanged(entering, pkg)
        } catch (_: RemoteException) {
            removeByBinder(entry.binder)
        } catch (_: RuntimeException) {
            removeByBinder(entry.binder)
        }
    }

    private fun snapshot(): List<Entry> =
        synchronized(lock) {
            listeners.values.toList()
        }

    private fun registerFrozenCallback(entry: Entry) {
        val add = FrozenState.ADD ?: return
        val callbackClass = FrozenState.CALLBACK_CLASS ?: return
        try {
            val callback =
                Proxy.newProxyInstance(
                    callbackClass.classLoader,
                    arrayOf(callbackClass)
                ) { proxy, method, args ->
                    when (method.name) {
                        "onFrozenStateChanged" -> {
                            val state = args?.getOrNull(1) as? Int
                            if (state != null) onFrozenStateChanged(entry, state)
                            null
                        }
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.getOrNull(0)
                        "toString" -> "DhizukuLockTaskListeners.FrozenStateCallback"
                        else -> null
                    }
                }
            add.invoke(entry.binder, Executor { command -> command.run() }, callback)
            synchronized(lock) {
                if (listeners[entry.binder] !== entry) {
                    unregisterFrozenCallback(entry.binder, callback)
                    return
                }
                entry.frozenCallback = callback
            }
        } catch (_: Throwable) {
            // Frozen-state callbacks are only a delivery aid; listeners still work without them.
        }
    }

    private fun unregisterFrozenCallback(entry: Entry) {
        val callback: Any?
        synchronized(lock) {
            callback = entry.frozenCallback
            entry.frozenCallback = null
        }
        if (callback != null) unregisterFrozenCallback(entry.binder, callback)
    }

    private fun unregisterFrozenCallback(binder: IBinder, callback: Any) {
        val remove = FrozenState.REMOVE ?: return
        runCatching { remove.invoke(binder, callback) }
    }

    private fun onFrozenStateChanged(entry: Entry, state: Int) {
        var deliverPending = false
        var entering = false
        var pkg: String? = null
        synchronized(lock) {
            if (listeners[entry.binder] !== entry) return
            entry.frozen = state == FrozenState.STATE_FROZEN
            if (!entry.frozen && entry.hasPending) {
                deliverPending = true
                entering = entry.pendingEntering
                pkg = entry.pendingPkg
                entry.hasPending = false
                entry.pendingPkg = null
            }
        }
        if (deliverPending) deliver(entry, entering, pkg)
    }

    private object FrozenState {
        val CALLBACK_CLASS: Class<*>?
        val ADD: Method?
        val REMOVE: Method?
        val STATE_FROZEN: Int

        init {
            var callbackClass: Class<*>? = null
            var add: Method? = null
            var remove: Method? = null
            var frozen = -1
            if (Build.VERSION.SDK_INT >= 36) {
                try {
                    callbackClass = Class.forName("android.os.IBinder\$FrozenStateChangeCallback")
                    add =
                        IBinder::class.java.getMethod(
                            "addFrozenStateChangeCallback",
                            Executor::class.java,
                            callbackClass
                        )
                    remove = IBinder::class.java.getMethod("removeFrozenStateChangeCallback", callbackClass)
                    frozen = callbackClass.getField("STATE_FROZEN").getInt(null)
                } catch (_: Throwable) {
                    callbackClass = null
                    add = null
                    remove = null
                }
            }
            CALLBACK_CLASS = callbackClass
            ADD = add
            REMOVE = remove
            STATE_FROZEN = frozen
        }
    }
}
