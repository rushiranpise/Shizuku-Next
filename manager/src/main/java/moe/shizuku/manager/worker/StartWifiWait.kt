package moe.shizuku.manager.worker

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.work.WorkInfo
import androidx.work.WorkManager
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.ktx.ensureWorkManager
import moe.shizuku.manager.ktx.isUserUnlockedCompat
import moe.shizuku.manager.receiver.StartWifiReceiver
import moe.shizuku.manager.start.ClientWifi
import moe.shizuku.manager.utils.Diag

/**
 * The Wi-Fi wait of an automatic start, kept for the request's whole life.
 *
 * WorkManager checks a network request against the default network only. A local-only Wi-Fi (a
 * hotspot, a car head unit) is Wi-Fi but never becomes the default while mobile data is on, so
 * the constraint alone would wait for it forever. This watches every Wi-Fi network for that case:
 * the PendingIntent callback wakes the app even when its process is dead and sends the queued
 * start back without the constraint, and a network callback catches Wi-Fi coming and going so
 * the start waits again instead of spending retries and backoff on mobile data.
 *
 * Each queued start carries a request id. Only the worker that owns the saved wait may clear or
 * arm it, so a replaced or cancelled attempt cannot undo a newer start's wait.
 */
object StartWifiWait {
    private const val PREFS = "start_wifi_wait"
    private const val KEY_ARMED = "armed"
    private const val KEY_REQUEST_ID = "request_id"
    private const val KEY_START_METHOD = "start_method"
    private const val KEY_ADB_ROOT = "adb_root"
    private const val KEY_FORCE_NORMAL = "force_normal"
    private const val KEY_GENERATION = "generation"
    private const val ACTION_WIFI_AVAILABLE = "moe.shizuku.manager.action.START_WIFI_AVAILABLE"

    /** The queued start and its identity, so the wait can put the same request back. */
    data class PendingStart(
        val requestId: Long,
        val startMethod: Int,
        val adbRoot: Boolean,
        val forceNormal: Boolean,
        val generation: Long
    )

    @Volatile
    private var watching: ConnectivityManager.NetworkCallback? = null

    /**
     * Any Wi-Fi network. Metered and without internet are both fine: mDNS and the wireless port
     * only need the local link. NOT_VPN is a default of every request and is taken out: with a
     * VPN on, the default network is the VPN, which has the Wi-Fi transport but not that
     * capability.
     */
    fun wifiRequest(): NetworkRequest = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .build()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun intent(context: Context): Intent =
        Intent(context.applicationContext, StartWifiReceiver::class.java).setAction(ACTION_WIFI_AVAILABLE)

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context.applicationContext,
            0,
            intent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun existingPendingIntent(context: Context): PendingIntent? =
        PendingIntent.getBroadcast(
            context.applicationContext,
            0,
            intent(context),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )

    /**
     * Saves [request], asks the system to wake [StartWifiReceiver] when any Wi-Fi network is
     * available, and watches for Wi-Fi going away. Called while no Wi-Fi is connected, so the
     * availability callback does not fire at once.
     */
    fun arm(context: Context, request: PendingStart) {
        val appContext = context.applicationContext
        save(appContext, request)
        registerPendingIntent(appContext)
        ensureWatching(appContext)
    }

    /**
     * Saves [request] and watches for Wi-Fi going away, without registering the availability
     * callback again: with Wi-Fi already connected that callback would fire at once, re-queue
     * the start and release a wait that is not waiting for anything.
     */
    fun track(context: Context, request: PendingStart) {
        val appContext = context.applicationContext
        save(appContext, request)
        ensureWatching(appContext)
    }

    fun pending(context: Context): PendingStart? {
        val p = prefs(context)
        if (!p.getBoolean(KEY_ARMED, false)) return null
        return PendingStart(
            requestId = p.getLong(KEY_REQUEST_ID, 0L),
            startMethod = p.getInt(KEY_START_METHOD, ShizukuSettings.StartMethod.WIRELESS),
            adbRoot = p.getBoolean(KEY_ADB_ROOT, false),
            forceNormal = p.getBoolean(KEY_FORCE_NORMAL, false),
            generation = p.getLong(KEY_GENERATION, 0L)
        )
    }

    /** Whether the saved wait belongs to the worker with [requestId]. */
    fun owns(context: Context, requestId: Long): Boolean {
        val appContext = context.applicationContext
        if (!appContext.isUserUnlockedCompat()) return false
        return pending(appContext)?.requestId == requestId
    }

    /**
     * Stops watching and forgets the waiting start. With [requestId] it only acts while the
     * saved wait is that request's, so a stale worker cannot clear a newer start's wait.
     */
    fun disarm(context: Context, requestId: Long? = null) {
        val appContext = context.applicationContext
        if (!appContext.isUserUnlockedCompat()) return
        if (requestId != null) {
            val current = pending(appContext) ?: return
            if (current.requestId != requestId) return
        }
        unwatch(appContext)
        unregisterPendingIntent(appContext)
        prefs(appContext).edit().clear().apply()
    }

    /** Re-queues the saved start with the constraints that fit what is connected now. */
    fun requeue(context: Context, request: PendingStart) {
        AdbStartWorker.enqueue(
            context,
            startMethod = request.startMethod,
            immediate = false,
            adbRoot = request.adbRoot,
            forceNormal = request.forceNormal,
            generation = request.generation
        )
    }

    private fun save(context: Context, request: PendingStart) {
        prefs(context).edit()
            .putBoolean(KEY_ARMED, true)
            .putLong(KEY_REQUEST_ID, request.requestId)
            .putInt(KEY_START_METHOD, request.startMethod)
            .putBoolean(KEY_ADB_ROOT, request.adbRoot)
            .putBoolean(KEY_FORCE_NORMAL, request.forceNormal)
            .putLong(KEY_GENERATION, request.generation)
            .apply()
    }

    private fun registerPendingIntent(context: Context) {
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
            cm.registerNetworkCallback(wifiRequest(), pendingIntent(context))
        }.onFailure { Diag.warn(AppConstants.TAG, "Could not watch for Wi-Fi", it) }
    }

    private fun unregisterPendingIntent(context: Context) {
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
            val pi = existingPendingIntent(context) ?: return
            cm.unregisterNetworkCallback(pi)
        }
    }

    @Synchronized
    private fun ensureWatching(context: Context) {
        if (watching != null) return
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        val handler = Handler(Looper.getMainLooper())
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                handler.post { onWifiArrived(appContext) }
            }

            override fun onLost(network: Network) {
                handler.post { onWifiLost(appContext) }
            }
        }
        runCatching { cm.registerNetworkCallback(wifiRequest(), callback) }
            .onSuccess { watching = callback }
            .onFailure { Diag.warn(AppConstants.TAG, "Could not watch for Wi-Fi loss", it) }
    }

    @Synchronized
    private fun unwatch(context: Context) {
        val callback = watching ?: return
        watching = null
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    private fun queryWork(context: Context, onResult: (List<WorkInfo>?) -> Unit) {
        if (!context.ensureWorkManager()) {
            onResult(null)
            return
        }
        val future = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(AdbStartWorker.UNIQUE_WORK_NAME)
        future.addListener({
            val infos = try {
                future.get()
            } catch (e: Exception) {
                Diag.warn(AppConstants.TAG, "Could not read the waiting start", e)
                null
            }
            onResult(infos)
        }, ContextCompat.getMainExecutor(context))
    }

    /**
     * A Wi-Fi network became available while the app process is alive. The availability callback
     * for a dead process is the one [StartWifiReceiver] gets.
     */
    private fun onWifiArrived(context: Context) {
        val appContext = context.applicationContext
        if (!appContext.isUserUnlockedCompat()) return
        if (pending(appContext) == null) return
        if (!ClientWifi.isConnected(appContext)) return
        queryWork(appContext) { infos ->
            if (infos != null) handleArrival(appContext, infos)
        }
    }

    /**
     * A Wi-Fi network went away. If that was the last one and a start is still queued, put the
     * wait back: the work must not run on mobile data and spend its retries there, and arming
     * again also sets the availability callback for when Wi-Fi returns.
     */
    private fun onWifiLost(context: Context) {
        val appContext = context.applicationContext
        if (!appContext.isUserUnlockedCompat()) return
        val request = pending(appContext) ?: return
        if (ClientWifi.isConnected(appContext)) return
        queryWork(appContext) { infos ->
            if (infos == null) return@queryWork
            val current = pending(appContext) ?: return@queryWork
            if (current.requestId != request.requestId) return@queryWork
            if (infos.any { it.state == WorkInfo.State.RUNNING }) {
                // A running attempt can be stopped by WorkManager's own Wi-Fi constraint and
                // rescheduled. Arm the availability callback while no Wi-Fi is connected, so
                // the next Wi-Fi wakes the app even if the process dies in between; the worker
                // clears it when it finishes for good.
                arm(appContext, current)
                return@queryWork
            }
            val waiting = infos.any {
                it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED
            }
            if (!waiting) {
                disarm(appContext, current.requestId)
                return@queryWork
            }
            requeue(appContext, current)
        }
    }

    /**
     * Called by [StartWifiReceiver] when the system reports a Wi-Fi network matching
     * [wifiRequest]. Runs the WorkManager query off the broadcast path and always finishes the
     * broadcast, so the receiver can return at once.
     */
    fun onWifiAvailable(context: Context, result: BroadcastReceiver.PendingResult) {
        val appContext = context.applicationContext
        var handedOff = false
        try {
            if (!appContext.isUserUnlockedCompat()) return
            if (pending(appContext) == null) {
                unregisterPendingIntent(appContext)
                return
            }
            if (!ClientWifi.isConnected(appContext)) return
            queryWork(appContext) { infos ->
                try {
                    if (infos != null) handleArrival(appContext, infos)
                } finally {
                    runCatching { result.finish() }
                }
            }
            handedOff = true
        } catch (e: Exception) {
            Diag.warn(AppConstants.TAG, "Could not handle the Wi-Fi start wake", e)
        } finally {
            if (!handedOff) runCatching { result.finish() }
        }
    }

    private fun handleArrival(context: Context, infos: List<WorkInfo>) {
        val request = pending(context) ?: run {
            unregisterPendingIntent(context)
            return
        }
        val running = infos.any { it.state == WorkInfo.State.RUNNING }
        val waiting = infos.firstOrNull {
            it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED
        }
        val wifiConnected = ClientWifi.isConnected(context)
        val action = wifiArrivalAction(
            wifiConnected = wifiConnected,
            hasActiveWork = running || waiting != null,
            workRunning = running,
            runAttemptCount = waiting?.runAttemptCount ?: 0,
            defaultSatisfiesWait = defaultNetworkSatisfiesWifiWait(context)
        )
        when (action) {
            // If Wi-Fi vanished between the wake and this query, arm the callback again so the
            // next network wakes the start; otherwise keep watching for Wi-Fi going away.
            WifiArrivalAction.IGNORE ->
                if (wifiConnected) ensureWatching(context) else arm(context, request)
            WifiArrivalAction.REQUEUE -> requeue(context, request)
            WifiArrivalAction.DISARM -> disarm(context)
        }
    }

    internal fun defaultNetworkSatisfiesWifiWait(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return defaultSatisfiesWifiWait(
            sdkInt = Build.VERSION.SDK_INT,
            hasWifiTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            hasValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        )
    }
}

internal enum class WifiArrivalAction { IGNORE, REQUEUE, DISARM }

/**
 * What to do when a Wi-Fi network is available for a start that was waiting for one.
 *
 * WorkManager runs a first attempt on its own as soon as the default network satisfies the
 * request, so that case is left alone; re-queuing it here would cancel the attempt WorkManager
 * just started. A local-only Wi-Fi the default-network constraint cannot see, or a retry sitting
 * in backoff, is put back so it runs at once.
 */
internal fun wifiArrivalAction(
    wifiConnected: Boolean,
    hasActiveWork: Boolean,
    workRunning: Boolean,
    runAttemptCount: Int,
    defaultSatisfiesWait: Boolean
): WifiArrivalAction = when {
    !hasActiveWork -> WifiArrivalAction.DISARM
    workRunning -> WifiArrivalAction.IGNORE
    !wifiConnected -> WifiArrivalAction.IGNORE
    defaultSatisfiesWait && runAttemptCount == 0 -> WifiArrivalAction.IGNORE
    else -> WifiArrivalAction.REQUEUE
}

/**
 * Whether the default network satisfies the Wi-Fi wait right now.
 *
 * From Android 9 the wait is the Wi-Fi network request itself, which every Wi-Fi default network
 * satisfies, with or without internet. Below that WorkManager falls back to NetworkType.CONNECTED:
 * a connected network on Android 7, and a validated one from Android 8.
 */
internal fun defaultSatisfiesWifiWait(
    sdkInt: Int,
    hasWifiTransport: Boolean,
    hasValidated: Boolean
): Boolean = when {
    !hasWifiTransport -> false
    sdkInt >= Build.VERSION_CODES.P -> true
    sdkInt >= Build.VERSION_CODES.O -> hasValidated
    else -> true
}
