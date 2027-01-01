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
 * start back without the constraint, and a network callback catches Wi-Fi going away again so
 * the start waits again instead of spending retries and backoff on mobile data.
 */
object StartWifiWait {
    private const val PREFS = "start_wifi_wait"
    private const val KEY_ARMED = "armed"
    private const val KEY_START_METHOD = "start_method"
    private const val KEY_ADB_ROOT = "adb_root"
    private const val KEY_FORCE_NORMAL = "force_normal"
    private const val KEY_GENERATION = "generation"
    private const val ACTION_WIFI_AVAILABLE = "moe.shizuku.manager.action.START_WIFI_AVAILABLE"

    /** The parameters of the queued start, so the wait can put the same request back. */
    data class PendingStart(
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
     * PendingIntent does not fire at once.
     */
    fun arm(context: Context, request: PendingStart) {
        val appContext = context.applicationContext
        save(appContext, request)
        registerPendingIntent(appContext)
        watch(appContext)
    }

    /**
     * Saves [request] and watches for Wi-Fi going away, without registering the availability
     * callback again: with Wi-Fi already connected that callback would fire at once, re-queue
     * the start and release the wait that is not waiting for anything.
     */
    fun keep(context: Context, request: PendingStart) {
        val appContext = context.applicationContext
        save(appContext, request)
        watch(appContext)
    }

    /** Puts the availability callback back for a start that is waiting with no Wi-Fi. */
    fun rearm(context: Context, request: PendingStart) = arm(context, request)

    fun pending(context: Context): PendingStart? {
        val p = prefs(context)
        if (!p.getBoolean(KEY_ARMED, false)) return null
        return PendingStart(
            startMethod = p.getInt(KEY_START_METHOD, ShizukuSettings.StartMethod.WIRELESS),
            adbRoot = p.getBoolean(KEY_ADB_ROOT, false),
            forceNormal = p.getBoolean(KEY_FORCE_NORMAL, false),
            generation = p.getLong(KEY_GENERATION, 0L)
        )
    }

    /** Stops watching and forgets the waiting start: it finished, was stopped or was replaced. */
    fun disarm(context: Context) {
        val appContext = context.applicationContext
        if (!appContext.isUserUnlockedCompat()) return
        unwatch(appContext)
        unregisterPendingIntent(appContext)
        prefs(appContext).edit().clear().apply()
    }

    private fun save(context: Context, request: PendingStart) {
        prefs(context).edit()
            .putBoolean(KEY_ARMED, true)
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
    private fun watch(context: Context) {
        if (watching != null) return
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                Handler(Looper.getMainLooper()).post { onWifiLost(appContext) }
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

    /**
     * A Wi-Fi network went away. If that was the last one and a start is still queued, put the
     * wait back: the work must not run on mobile data and spend its retries there, and arming
     * again also sets the availability callback for when Wi-Fi returns.
     */
    private fun onWifiLost(context: Context) {
        val appContext = context.applicationContext
        if (!appContext.isUserUnlockedCompat()) return
        if (pending(appContext) == null) return
        if (ClientWifi.isConnected(appContext)) return
        if (!appContext.ensureWorkManager()) return
        val future = WorkManager.getInstance(appContext)
            .getWorkInfosForUniqueWork(AdbStartWorker.UNIQUE_WORK_NAME)
        future.addListener({
            val infos = try {
                future.get()
            } catch (e: Exception) {
                Diag.warn(AppConstants.TAG, "Could not read the waiting start", e)
                return@addListener
            }
            val request = pending(appContext) ?: return@addListener
            // A running attempt is left to finish: the worker arms the wait again itself when
            // it fails for want of Wi-Fi.
            if (infos.any { it.state == WorkInfo.State.RUNNING }) return@addListener
            val waiting = infos.any {
                it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED
            }
            if (!waiting) {
                disarm(appContext)
                return@addListener
            }
            AdbStartWorker.enqueue(
                appContext,
                startMethod = request.startMethod,
                immediate = false,
                adbRoot = request.adbRoot,
                forceNormal = request.forceNormal,
                generation = request.generation
            )
        }, ContextCompat.getMainExecutor(appContext))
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
            if (!appContext.ensureWorkManager()) return
            val future = WorkManager.getInstance(appContext)
                .getWorkInfosForUniqueWork(AdbStartWorker.UNIQUE_WORK_NAME)
            future.addListener({
                try {
                    val infos = try {
                        future.get()
                    } catch (e: Exception) {
                        Diag.warn(AppConstants.TAG, "Could not read the waiting start", e)
                        return@addListener
                    }
                    handleArrival(appContext, infos)
                } finally {
                    result.finish()
                }
            }, ContextCompat.getMainExecutor(appContext))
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
            // If Wi-Fi vanished between the broadcast and this query, arm the callback again so
            // the next network wakes the start; otherwise keep watching for Wi-Fi going away.
            WifiArrivalAction.IGNORE ->
                if (wifiConnected) watch(context) else arm(context, request)
            WifiArrivalAction.REQUEUE -> AdbStartWorker.enqueue(
                context,
                startMethod = request.startMethod,
                immediate = false,
                adbRoot = request.adbRoot,
                forceNormal = request.forceNormal,
                generation = request.generation
            )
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
