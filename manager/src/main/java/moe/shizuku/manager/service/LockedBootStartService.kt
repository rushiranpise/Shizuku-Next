package moe.shizuku.manager.service

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.ktx.isUserUnlockedCompat
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.receiver.ShizukuReceiverStarter.WorkerState
import moe.shizuku.manager.service.LockedBootStartHandoff.Outcome
import moe.shizuku.manager.start.AdbStartRun
import moe.shizuku.manager.start.cancelQueuedAdbStart
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.createChannelCompat
import moe.shizuku.manager.worker.AdbStartWorker

/**
 * Starts the server before the first unlock over wireless debugging or an open USB ADB port.
 *
 * The ordinary start is WorkManager work, and WorkManager's database lives in credential-encrypted
 * storage that cannot be read until the user has unlocked for the first time - which, after a
 * restart, is when they get to type the PIN, half a minute or more after the system is ready for
 * everything this start needs. This service is direct-boot aware and runs the same attempt
 * ([AdbStartRun]) without WorkManager, from LOCKED_BOOT_COMPLETED, so the server can be up by the
 * time the PIN is in.
 *
 * The service runs without WorkManager backoff. A preferred no-Wi-Fi attempt can fall back to
 * ordinary wireless debugging in the service if it can run while the device is still locked.
 * Retryable results and fallbacks that need to wait are handed to the normal startup path after
 * the first unlock. The request counts in the same [AdbStartRun.inFlight] as the worker, so the
 * unlock, BOOT_COMPLETED, a client asking for the binder and the watchdog can see it in flight.
 *
 * What the platform allows is the part that cannot be checked here: a foreground service may be
 * started from LOCKED_BOOT_COMPLETED (the exemption from the background-start restrictions
 * names it), and `specialUse` is not among the types Android 15 refuses to a boot receiver
 * (dataSync, camera, mediaPlayback, phoneCall, mediaProjection, microphone). Whether the local-only
 * hotspot, wireless debugging and the TLS handshake with adbd work before the unlock is for a
 * device to say.
 */
class LockedBootStartService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requestId = intent?.getLongExtra(EXTRA_REQUEST_ID, 0L) ?: 0L

        // The platform gives a service started with startForegroundService a few seconds to call
        // startForeground. Missing that deadline crashes the process, even if the request was
        // cancelled before delivery to the service.
        synchronized(lock) {
            val request = handoff.running(requestId)
            if (request == null) {
                if (job == null) acknowledgeCancelledForegroundStart()
                if (requestId != 0L) AdbStartRun.releaseReservation()
                stopSelf(startId)
                return START_NOT_STICKY
            }
            val notification = ShizukuReceiverStarter.buildNotification(this, null, request.method)
            if (!enterForeground(notification, ShizukuReceiverStarter.NOTIFICATION_ID)) {
                handoff.finish(requestId, Outcome.COMPLETE)
                AdbStartRun.releaseReservation()
                stopSelf(startId)
                return START_NOT_STICKY
            }
            // ATOMIC, because the cancel that matters can arrive before this coroutine is
            // dispatched: `cancelRun` cancels a job it can see as active, and a DEFAULT job
            // cancelled in that window never runs its body at all. The reservation that
            // `AdbStartRun.reserveAttempt` took is given back in `runStart`'s finally, and
            // `runStart`'s finally is what calls stopSelf, so both would be skipped and the
            // service, its notification and the in-flight count would stay up for good.
            // With ATOMIC the body always starts; the first suspension point throws the
            // cancellation and the existing finally blocks clean up.
            val running = scope.launch(start = CoroutineStart.ATOMIC) { runStart(request, startId) }
            job = running
            running.invokeOnCompletion {
                synchronized(lock) {
                    if (job === running) job = null
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runStart(request: LockedBootStartHandoff.Request, startId: Int) {
        var activeMethod = request.method
        val host = object : AdbStartRun.Host {
            override fun notify(state: WorkerState) {
                synchronized(lock) {
                    if (handoff.running(request.id) != null) {
                        ShizukuReceiverStarter.updateNotification(applicationContext, state, activeMethod)
                    }
                }
            }

            // Already there: this is a foreground service.
            override suspend fun promoteToForeground() = Unit

            override fun promoteToForegroundAsync() = Unit

            override fun stoppedState(): WorkerState = WorkerState.STOPPED
        }

        var result = Outcome.COMPLETE
        try {
            currentCoroutineContext().ensureActive()
            val outcome = AdbStartRun(applicationContext, host, lockedStart = true)
                .execute(request.method, allowWirelessFallback = request.preferred)
            if (outcome == AdbStartRun.Outcome.FALL_BACK_TO_WIRELESS) {
                currentCoroutineContext().ensureActive()
                activeMethod = ShizukuSettings.StartMethod.WIRELESS
                val waitsForWifi = AdbStartWorker.waitsForWifiAfterFallback() &&
                    !EnvironmentUtils.isWifiConnected() && !EnvironmentUtils.isTelevision()
                result = if (applicationContext.isUserUnlockedCompat() || waitsForWifi) {
                    Outcome.WIRELESS_FALLBACK
                } else {
                    val canContinue = synchronized(lock) {
                        if (handoff.running(request.id) == null || ShizukuSettings.getManuallyStopped()) {
                            return
                        }
                        ShizukuReceiverStarter.checkAdbStartPermissions(applicationContext, activeMethod)
                    }
                    if (canContinue) {
                        val fallback = AdbStartRun(applicationContext, host, lockedStart = true)
                            .execute(activeMethod)
                        followUp(fallback, preferred = true, wirelessFallback = true)
                    } else {
                        Outcome.TERMINAL
                    }
                }
            } else {
                result = followUp(outcome, request.preferred)
            }
        } catch (e: CancellationException) {
            Diag.info(AppConstants.TAG, "Start before the unlock was cancelled")
            throw e
        } catch (e: Throwable) {
            Diag.error(AppConstants.TAG, "Start before the unlock failed unexpectedly", e)
        } finally {
            synchronized(lock) {
                try {
                    AdbStartRun.releaseReservation()
                    // The service used to keep the process in the foreground until it handed the
                    // retry to WorkManager. Record the result before stopping so the unlock
                    // receiver can pick it up. If storage is already available, that receiver may
                    // have run. Post the handoff on the main thread where WorkManager can
                    // initialize. A newer request or cancellation invalidates the post.
                    if (handoff.finish(request.id, result) &&
                        (result == Outcome.RETRY || result == Outcome.WIRELESS_FALLBACK) &&
                        applicationContext.isUserUnlockedCompat()
                    ) {
                        val app = applicationContext
                        mainHandler.post {
                            synchronized(lock) {
                                if (handoff.isCurrent(request.id)) handleLockedBootStart(app)
                            }
                        }
                    }
                } finally {
                    stopSelf(startId)
                }
            }
        }
    }

    private fun followUp(
        outcome: AdbStartRun.Outcome,
        preferred: Boolean,
        wirelessFallback: Boolean = false
    ): Outcome = when (outcome) {
        AdbStartRun.Outcome.SUCCESS -> Outcome.COMPLETE
        AdbStartRun.Outcome.FAILURE -> if (preferred) Outcome.TERMINAL else Outcome.COMPLETE
        AdbStartRun.Outcome.RETRY -> if (wirelessFallback) Outcome.WIRELESS_FALLBACK else Outcome.RETRY
        AdbStartRun.Outcome.FALL_BACK_TO_WIRELESS -> Outcome.WIRELESS_FALLBACK
    }

    /**
     * Meets the foreground deadline when cancellation arrives before [onStartCommand].
     *
     * The temporary notification has its own ID so it can be removed without dismissing the
     * shared start notification.
     */
    private fun acknowledgeCancelledForegroundStart() {
        getSystemService(NotificationManager::class.java).createChannelCompat(
            AdbStartRun.CHANNEL_ID,
            getString(R.string.wadb_notification_title),
            NotificationManager.IMPORTANCE_LOW
        )
        val notification = NotificationCompat.Builder(this, AdbStartRun.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_system_icon)
            .setContentTitle(getString(R.string.app_data_cancelled))
            .setSilent(true)
            .build()
        if (enterForeground(notification, CANCELLED_NOTIFICATION_ID)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    /** Puts the service in the foreground with the request's notification, if the platform allows it. */
    private fun enterForeground(notification: Notification, notificationId: Int): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(notificationId, notification)
        }
        true
    } catch (e: Exception) {
        // ForegroundServiceStartNotAllowedException and the like: an ordinary outcome for a service
        // the platform did not expect to be allowed, and worth knowing about on a device.
        Diag.warn(AppConstants.TAG, "Start before the unlock could not enter the foreground", e)
        false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_REQUEST_ID = "locked_boot_request_id"
        private const val CANCELLED_NOTIFICATION_ID = 1456
        private val handoff = LockedBootStartHandoff()
        private val lock = handoff
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

        /**
         * The boot and unlock callbacks share the attempt begun by this service. A pending retry
         * or wireless fallback is offered to the normal starter once credential storage is available.
         */
        private fun handleLockedBootStart(context: Context): Boolean =
            handoff.handleUnlock(context.isUserUnlockedCompat()) { request, outcome ->
                val wirelessFallback = outcome == Outcome.WIRELESS_FALLBACK
                ShizukuReceiverStarter.continueLockedBootStart(
                    context,
                    if (wirelessFallback) ShizukuSettings.StartMethod.WIRELESS else request.method,
                    preferNoWifi = request.preferred && !wirelessFallback,
                    wirelessFallback = wirelessFallback
                )
            }

        internal fun requestBootStart(context: Context, reason: String): Boolean = synchronized(lock) {
            if (!ShizukuSettings.getStartOnBoot(context) || ShizukuSettings.getManuallyStopped()) {
                return true
            }
            if (handleLockedBootStart(context)) return true
            ShizukuReceiverStarter.start(context, reason = reason)
            false
        }

        private var job: Job? = null

        /** Whether a start is running in this service at the moment. */
        @JvmStatic
        fun isRunning(): Boolean = synchronized(lock) {
            job?.isCompleted == false || handoff.running() != null
        }

        internal fun discardPendingHandoff(context: Context) {
            synchronized(lock) {
                if (handoff.running() == null) {
                    if (handoff.wasDispatched()) cancelQueuedAdbStart(context)
                    handoff.cancel()
                }
            }
        }

        /**
         * Asks for the service, and says whether it was asked for.
         *
         * The attempt is counted as in flight from here, not from when the service gets going, so a
         * request that arrives in between joins it. The count is given back if the service is not
         * going to run.
         */
        @JvmStatic
        fun start(context: Context, method: Int, preferred: Boolean = false): Boolean = synchronized(lock) {
            if (isRunning()) return true
            val request = handoff.begin(method, preferred)
            AdbStartRun.reserveAttempt()
            val started = try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, LockedBootStartService::class.java)
                        .putExtra(EXTRA_REQUEST_ID, request.id)
                )
            } catch (e: Exception) {
                Diag.warn(AppConstants.TAG, "Start before the unlock could not start its service", e)
                null
            }
            if (started == null) {
                handoff.finish(request.id, Outcome.COMPLETE)
                AdbStartRun.releaseReservation()
                return false
            }
            Diag.info(AppConstants.TAG, "Start before the unlock: service requested")
            return true
        }

        /**
         * Cancels the start running in the service and calls [then] once it has ended.
         *
         * Ended, not merely asked to: the blocking calls in the attempt do not stop for a
         * cancellation, and what makes it safe to begin another start is that this one has reached
         * the check in front of the starter and found itself cancelled, or finished. [then] is
         * posted to the main thread so WorkManager can initialize there after the first unlock.
         * With no job to wait for, it is posted immediately. A newer request or cancellation
         * supersedes the callback.
         */
        @JvmStatic
        fun cancelRun(reason: String, onCancel: (Boolean) -> Unit = {}, then: (() -> Unit)? = null) {
            synchronized(lock) {
                val dispatched = handoff.wasDispatched()
                val generation = handoff.cancel()
                onCancel(dispatched)
                val running = job?.takeUnless { it.isCompleted }
                if (then != null) {
                    val resume = {
                        mainHandler.post {
                            synchronized(lock) {
                                if (handoff.isCurrent(generation)) then()
                            }
                        }
                    }
                    if (running == null) resume() else running.invokeOnCompletion { resume() }
                }
                if (running != null) {
                    Diag.info(AppConstants.TAG, "Cancelling the start before the unlock: $reason")
                    running.cancel()
                }
            }
        }
    }
}
