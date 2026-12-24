package moe.shizuku.manager.dhizuku

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import com.rosan.dhizuku.aidl.IDhizuku
import com.rosan.dhizuku.aidl.IDhizukuClient
import com.rosan.dhizuku.aidl.IDhizukuLockTaskModeListener
import com.rosan.dhizuku.aidl.IDhizukuRemoteProcess
import com.rosan.dhizuku.aidl.IDhizukuUserServiceConnection
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.utils.Diag

/**
 * Answers Dhizuku clients at the Device Owner's provider authority.
 *
 * Dhizuku Mode makes Shizuku-Next the Device Owner and shares that privilege with apps the user
 * grants. Ported from ShizukuPlus but with two fixes: grants are kept only in [DhizukuGrants],
 * separate from Shizuku grants, and the full Dhizuku v2 protocol (version code 12 / API 0.3.0)
 * is implemented, including remoteProcess, UserService and lock task mode listeners.
 *
 * The protocol definitions follow Dhizuku-API by iamr0s (Apache 2.0).
 */
class DhizukuProvider : ContentProvider() {
    private val appContext: Context
        get() = context ?: ShizukuApplication.appContext

    private inner class V2Binder(
        private val clientVersion: Int,
        private val clientBinder: IBinder?
    ) : IDhizuku.Stub() {
        private val processes = Collections.synchronizedList(ArrayList<DhizukuRemoteProcess>())

        init {
            clientBinder?.let { binder ->
                runCatching { binder.linkToDeath({ destroyProcesses() }, 0) }
            }
        }

        private fun destroyProcesses() {
            synchronized(processes) {
                processes.forEach { runCatching { if (it.alive()) it.destroy() } }
                processes.clear()
            }
        }

        override fun getVersionCode(): Int = DhizukuMode.VERSION_CODE

        override fun getVersionName(): String = DhizukuMode.VERSION_NAME

        override fun isPermissionGranted(): Boolean =
            DhizukuMode.isPermissionGranted(appContext, Binder.getCallingUid())

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == IBinder.FIRST_CALL_TRANSACTION + 10) {
                return transactRemote(data, reply)
            }
            return super.onTransact(code, data, reply, flags)
        }

        private fun transactRemote(data: Parcel, reply: Parcel?): Boolean {
            if (!DhizukuMode.isAuthorized(appContext, Binder.getCallingUid())) return false
            if (!enforceAnyInterface(data, DhizukuVariables.BINDER_DESCRIPTOR, DhizukuVariables.AIDL_DESCRIPTOR)) {
                return false
            }
            val target = data.readStrongBinder() ?: return false
            val targetCode = data.readInt()
            val targetFlags = data.readInt()
            if (!isRelayTargetAllowed(target)) {
                Diag.warn("Dhizuku", "Refused relay to a protected binder")
                return false
            }
            if (isOwnershipChange(target, targetCode)) {
                Diag.warn("Dhizuku", "Blocked a relayed DevicePolicyManager ownership change")
                if (reply != null) {
                    runCatching {
                        reply.writeException(SecurityException("Device owner changes are not allowed through Dhizuku"))
                    }
                }
                return true
            }
            val targetData = Parcel.obtain()
            return try {
                targetData.appendFrom(data, data.dataPosition(), data.dataAvail())
                val identity = Binder.clearCallingIdentity()
                try {
                    target.transact(targetCode, targetData, reply, targetFlags)
                } finally {
                    Binder.restoreCallingIdentity(identity)
                }
            } catch (e: RemoteException) {
                Diag.warn("Dhizuku", "Relayed transaction failed", e)
                false
            } finally {
                targetData.recycle()
            }
        }

        private fun enforceAnyInterface(data: Parcel, vararg descriptors: String): Boolean {
            for (descriptor in descriptors) {
                data.setDataPosition(0)
                try {
                    data.enforceInterface(descriptor)
                    return true
                } catch (_: SecurityException) {
                }
            }
            return false
        }

        private fun isRelayTargetAllowed(target: IBinder): Boolean {
            // A binder object living in this process is one of ours.
            if (target is Binder) return false
            val descriptor =
                try {
                    target.interfaceDescriptor
                } catch (_: Exception) {
                    return false
                } ?: return true
            return OWN_DESCRIPTOR_PREFIXES.none { descriptor.startsWith(it) }
        }

        private fun isOwnershipChange(target: IBinder, code: Int): Boolean {
            val descriptor =
                try {
                    target.interfaceDescriptor
                } catch (_: Exception) {
                    return false
                } ?: return false
            if (descriptor != "android.app.admin.IDevicePolicyManager") return false
            val transactions = OWNERSHIP_TRANSACTIONS
            // If the hidden transaction names could not be resolved, block every relayed device
            // policy call instead of letting an ownership change through unguarded.
            return transactions.isEmpty() || transactions.containsKey(code)
        }

        override fun remoteProcess(
            cmd: Array<String>?,
            env: Array<String>?,
            dir: String?
        ): IDhizukuRemoteProcess {
            DhizukuMode.enforceAuthorized(appContext, "remote_process")
            if (cmd == null || cmd.isEmpty()) throw IllegalArgumentException("cmd is empty")
            val environment = LinkedHashMap<String, String>()
            if (env != null) {
                for (raw in env) {
                    val value = raw as String? ?: continue
                    val envstring = value.substringBefore('\u0000')
                    val sign = envstring.indexOf('=')
                    if (sign != -1) {
                        environment[envstring.substring(0, sign)] = envstring.substring(sign + 1)
                    }
                }
            }
            val builder = ProcessBuilder(cmd.toList())
            if (dir != null) builder.directory(File(dir))
            if (environment.isNotEmpty()) builder.environment().putAll(environment)
            val process =
                try {
                    builder.start()
                } catch (e: IOException) {
                    throw IllegalStateException(e)
                }
            val remote = DhizukuRemoteProcess(process)
            processes.add(remote)
            return remote
        }

        override fun bindUserService(
            connection: IDhizukuUserServiceConnection?,
            bundle: Bundle?
        ) {
            DhizukuMode.enforceAuthorized(appContext, "bind_user_service")
            if (connection == null || bundle == null) return
            val component =
                DhizukuUserServices.componentOf(bundle)
                    ?: throw SecurityException("UserService component is null")
            enforceComponentBelongsToCaller(component)
            DhizukuUserServices.bind(
                Binder.getCallingUid(),
                Binder.getCallingPid(),
                clientVersion,
                bundle,
                connection
            )
        }

        override fun unbindUserService(bundle: Bundle?) {
            DhizukuMode.enforceAuthorized(appContext, "unbind_user_service")
            if (bundle == null) return
            val component =
                DhizukuUserServices.componentOf(bundle)
                    ?: throw SecurityException("UserService component is null")
            enforceComponentBelongsToCaller(component)
            DhizukuUserServices.unbind(Binder.getCallingUid(), Binder.getCallingPid(), bundle)
        }

        override fun unbindUserServiceByConnection(
            connection: IDhizukuUserServiceConnection?,
            bundle: Bundle?
        ) {
            DhizukuMode.enforceAuthorized(appContext, "unbind_user_service")
            if (connection == null || bundle == null) return
            val component =
                DhizukuUserServices.componentOf(bundle)
                    ?: throw SecurityException("UserService component is null")
            enforceComponentBelongsToCaller(component)
            DhizukuUserServices.unbindByConnection(
                Binder.getCallingUid(),
                Binder.getCallingPid(),
                bundle,
                connection
            )
        }

        override fun getDelegatedScopes(packageName: String?): Array<String> {
            DhizukuMode.enforceAuthorized(appContext, "get_delegated_scopes")
            enforcePackageBelongsToCaller(packageName)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                throw UnsupportedOperationException("Delegated scopes need Android 8.0+")
            }
            val dpm = requireDpm()
            return dpm.getDelegatedScopes(OwnerActivation.component(appContext), packageName!!).toTypedArray()
        }

        override fun setDelegatedScopes(packageName: String?, scopes: Array<String>?) {
            DhizukuMode.enforceAuthorized(appContext, "set_delegated_scopes")
            enforcePackageBelongsToCaller(packageName)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                throw UnsupportedOperationException("Delegated scopes need Android 8.0+")
            }
            val dpm = requireDpm()
            dpm.setDelegatedScopes(
                OwnerActivation.component(appContext),
                packageName!!,
                scopes?.toList() ?: emptyList()
            )
        }

        override fun addLockTaskModeListener(listener: IDhizukuLockTaskModeListener?) {
            DhizukuMode.enforceAuthorized(appContext, "lock_task_mode_listener")
            DhizukuLockTaskListeners.add(listener)
        }

        override fun removeLockTaskModeListener(listener: IDhizukuLockTaskModeListener?) {
            DhizukuMode.enforceAuthorized(appContext, "lock_task_mode_listener")
            DhizukuLockTaskListeners.remove(listener)
        }
    }

    private fun requireDpm(): DevicePolicyManager =
        appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: throw IllegalStateException("DevicePolicyManager is not available")

    private fun enforceComponentBelongsToCaller(component: ComponentName) {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) return
        val packages = appContext.packageManager.getPackagesForUid(uid)
        if (packages == null || component.packageName !in packages) {
            throw SecurityException("Package ${component.packageName} does not belong to uid $uid")
        }
    }

    private fun enforcePackageBelongsToCaller(packageName: String?) {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) return
        val packages = appContext.packageManager.getPackagesForUid(uid)
        if (packageName == null || packages == null || packageName !in packages) {
            throw SecurityException("Package $packageName does not belong to uid $uid")
        }
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        DhizukuMode.syncSharingWithOwner(appContext)
        val uid = Binder.getCallingUid()
        if (uid != Process.myUid()) rememberClient(uid)
        if (method != "client") return null
        val clientBinder = extras?.getBinder("client")
        val clientVersion =
            clientBinder?.let { binder ->
                runCatching { IDhizukuClient.Stub.asInterface(binder).versionCode }.getOrDefault(0)
            } ?: 0
        val bundle = Bundle()
        bundle.putBinder("dhizuku_binder", V2Binder(clientVersion, clientBinder))
        bundle.putParcelable("component", OwnerActivation.component(appContext))
        return bundle
    }

    companion object {
        /** Descriptors of this app's own binders (Shizuku server, manager, rish and Dhizuku). */
        private val OWN_DESCRIPTOR_PREFIXES =
            listOf("moe.shizuku.", "af.shizuku.", "rikka.shizuku.", "rikka.rish.", "com.rosan.dhizuku.")

        private val OWNERSHIP_TRANSACTIONS: Map<Int, Boolean> by lazy {
            val transactions =
                runCatching {
                    val stub = Class.forName("android.app.admin.IDevicePolicyManager\$Stub")
                    listOf(
                        "TRANSACTION_transferOwnership",
                        "TRANSACTION_clearDeviceOwner",
                        "TRANSACTION_clearDeviceOwnerApp",
                        "TRANSACTION_clearProfileOwner",
                        "TRANSACTION_setDeviceOwner",
                        "TRANSACTION_setProfileOwner"
                    ).mapNotNull { name ->
                        runCatching {
                            stub.getDeclaredField(name).apply { isAccessible = true }.getInt(null)
                        }.getOrNull()
                    }.toSet()
                }.getOrNull().orEmpty()
            if (transactions.isEmpty()) {
                Diag.warn(
                    "Dhizuku",
                    "Could not resolve DevicePolicyManager ownership transactions; blocking all relayed DPM calls"
                )
            }
            transactions.associateWith { false }
        }

        private val connectedUids: MutableSet<Int> = ConcurrentHashMap.newKeySet()

        /** Whether [uid] has connected to this provider since the app process started. */
        fun hasConnected(uid: Int): Boolean = uid in connectedUids

        /** Apps the user granted Dhizuku access (separate from Shizuku grants). */
        fun grantedApps(): List<Pair<String, Int>> = DhizukuGrants.all()
    }

    private fun rememberClient(uid: Int) {
        if (uid == Process.myUid()) return
        connectedUids.add(uid)
    }
}

/** Protocol constants needed to verify the remote relay handshake. */
private object DhizukuVariables {
    const val BINDER_DESCRIPTOR = "com.rosan.dhizuku.server"
    const val AIDL_DESCRIPTOR = "com.rosan.dhizuku.aidl.IDhizuku"
}
