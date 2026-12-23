package moe.shizuku.manager.dhizuku

import android.os.IBinder
import android.os.RemoteException
import com.rosan.dhizuku.aidl.IDhizukuLockTaskModeListener

/**
 * Registered lock task mode listeners from Dhizuku clients.
 *
 * The Device Admin receiver gets onLockTaskModeEntering/Exiting because this app is the Device
 * Owner; these callbacks pass them on to every granted client that asked. Removed when the
 * client binder dies. Ported from Dhizuku-API's LockTaskModeListeners.
 */
object DhizukuLockTaskListeners {
    private val lock = Any()
    private val listeners = LinkedHashMap<IBinder, Entry>()

    private class Entry(
        val binder: IBinder,
        val listener: IDhizukuLockTaskModeListener,
        val recipient: IBinder.DeathRecipient
    )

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
        synchronized(lock) {
            if (listeners.containsKey(binder)) {
                runCatching { binder.unlinkToDeath(recipient, 0) }
                return
            }
            listeners[binder] = Entry(binder, listener, recipient)
        }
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
    }

    fun notifyLockTaskModeChanged(entering: Boolean, pkg: String?) {
        val entries =
            synchronized(lock) {
                listeners.values.toList()
            }
        for (entry in entries) {
            if (!entry.binder.isBinderAlive) {
                removeByBinder(entry.binder)
                continue
            }
            try {
                entry.listener.onLockTaskModeChanged(entering, pkg)
            } catch (_: RemoteException) {
                removeByBinder(entry.binder)
            } catch (_: RuntimeException) {
                removeByBinder(entry.binder)
            }
        }
    }
}
