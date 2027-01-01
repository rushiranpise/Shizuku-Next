package moe.shizuku.manager.worker

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.*
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.receiver.ShizukuReceiverStarter.WorkerState
import moe.shizuku.manager.ktx.ensureWorkManager
import moe.shizuku.manager.start.AdbStartRun
import moe.shizuku.manager.start.ClientWifi
import moe.shizuku.manager.start.StartRetryRule
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils

/**
 * Runs [AdbStartRun] as unique, retried work.
 *
 * All the starting is in [AdbStartRun]; what is left here is what only WorkManager provides: the
 * queue (one start at a time, the newest replacing the one before it), the Wi-Fi constraint, the
 * backoff between retries, and the foreground promotion the platform grants a worker.
 */
class AdbStartWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params), AdbStartRun.Host {

    /** The method this start was asked for, so notifications retry the same way. */
    private var requestedMethod = ShizukuSettings.StartMethod.WIRELESS

    /**
     * Normal Wireless debugging after a failed no-network start. The worker waits for Wi-Fi
     * or a usable classic port instead of spending more two-minute attempts on a hotspot the
     * platform refuses. This flag overrides Start without Wi-Fi for the rest of this request
     * and its notification retries, leaving the user's setting alone.
     */
    private var forceNormal = false
    private var generation = 0L

    private fun readRequest() {
        requestedMethod = inputData.getInt(KEY_START_METHOD, ShizukuSettings.StartMethod.WIRELESS)
        generation = inputData.getLong(KEY_GENERATION, 0L)
        val previousAttempts = maxOf(runAttemptCount, ShizukuSettings.getForcedStartAttempts())
        forceNormal = inputData.getBoolean(KEY_FORCE_NORMAL, false) ||
            (ShizukuSettings.startsWithoutWifi(requestedMethod) && previousAttempts >= StartRetryRule.FORCED_ATTEMPTS)
        if (forceNormal) requestedMethod = ShizukuSettings.StartMethod.WIRELESS
    }

    /** The id this request's wait is saved under in [StartWifiWait]. */
    private val requestId: Long
        get() = inputData.getLong(KEY_REQUEST_ID, 0L)

    override suspend fun doWork(): Result {
        readRequest()
        var outcome = AdbStartRun.Outcome.RETRY
        try {
            outcome = attempt()
            if (outcome == AdbStartRun.Outcome.RETRY && shouldFallBack()) {
                // Keep the same WorkRequest. Enqueueing a replacement here could cancel a newer start.
                // The next attempt updates the notification in place so its Retry uses normal Wireless.
                Diag.info(AppConstants.TAG, "Start without Wi-Fi failed; falling back to normal Wireless debugging")
                forceNormal = true
                requestedMethod = ShizukuSettings.StartMethod.WIRELESS
                outcome = attempt()
            }
        } catch (e: CancellationException) {
            // WorkManager stops a running attempt when its Wi-Fi constraint goes away and
            // reschedules it. If this request still owns the wait and what is connected now
            // does not satisfy the constraint (no Wi-Fi, or a local-only Wi-Fi WorkManager
            // cannot see), put the start back so the next attempt runs now or keeps waiting.
            // A cancel or replace has already cleared or taken over the wait, so the ownership
            // check keeps those stopped.
            if (StartWifiWait.owns(applicationContext, requestId) &&
                !StartWifiWait.defaultNetworkSatisfiesWifiWait(applicationContext)
            ) {
                StartWifiWait.pending(applicationContext)?.let {
                    StartWifiWait.requeue(applicationContext, it)
                }
            }
            throw e
        }
        if (isStopped || ShizukuSettings.getManuallyStopped()) {
            StartWifiWait.disarm(applicationContext, requestId)
            return Result.failure()
        }
        if (outcome == AdbStartRun.Outcome.RETRY) {
            rearmWifiWaitIfNeeded()
            return Result.retry()
        }
        StartWifiWait.disarm(applicationContext, requestId)
        ShizukuSettings.setForcedStartAttempts(0)
        if (outcome == AdbStartRun.Outcome.SUCCESS) return Result.success()
        cancelStartNotification()
        return Result.failure()
    }

    /**
     * Keeps the Wi-Fi wait alive after a retry when Wi-Fi is gone again.
     *
     * The availability callback that woke the attempt is spent by the time the attempt ends. If
     * it failed without Wi-Fi, registering it again makes the next Wi-Fi network wake the waiting
     * start at once and reset the backoff, instead of leaving the start to the next retry timer.
     * It is only registered while no Wi-Fi is connected: with Wi-Fi present the callback would
     * fire at once and release a wait that is not waiting for anything. A newer request's wait is
     * left alone.
     */
    private fun rearmWifiWaitIfNeeded() {
        if (!inputData.getBoolean(KEY_WAITS_FOR_WIFI, false)) return
        if (ClientWifi.isConnected(applicationContext)) return
        val request = StartWifiWait.pending(applicationContext) ?: return
        if (request.requestId != requestId) return
        StartWifiWait.arm(applicationContext, request)
    }

    private suspend fun attempt(): AdbStartRun.Outcome {
        if (forceNormal) {
            if (isStopped || ShizukuSettings.getManuallyStopped()) return AdbStartRun.Outcome.FAILURE
            ShizukuSettings.setRunningStartMethod(requestedMethod)
        }
        return AdbStartRun(
            applicationContext,
            this,
            adbRoot = inputData.getBoolean(KEY_ADB_ROOT, false),
            forceNormal = forceNormal,
            generation = generation
        ).execute(requestedMethod)
    }

    /**
     * Whether a start that forced wireless debugging has had its few tries.
     *
     * A forced start is the one with no network constraint (see [enqueue]), and its attempt is the
     * expensive one: a hotspot, up to two minutes of writing the wireless debugging setting, and a
     * search for a port the framework will not leave open without a network. Retrying that is what
     * issue #302 was - a couple of minutes of heavy work, a backoff, and the same thing again for
     * hours, because nothing counted the attempts. The count is WorkManager's own: a start somebody
     * asks for, a boot start and a watchdog restart are each a new request with its own count, so
     * the limit is per chain of unattended retries rather than per app install.
     *
     * A start that can use the network is left retrying as before: its worker waits for Wi-Fi
     * instead of spending the attempt, so a retry is the wait, and a phone that joins a network an
     * hour later still starts.
     */
    private fun shouldFallBack(): Boolean {
        if (forceNormal || !ShizukuSettings.startsWithoutWifi(requestedMethod) ||
            isStopped || ShizukuSettings.getManuallyStopped()
        ) return false
        val attempts = StartRetryRule.attemptsMade(runAttemptCount, ShizukuSettings.getForcedStartAttempts())
        ShizukuSettings.setForcedStartAttempts(attempts)
        if (!StartRetryRule.shouldRetry(forced = true, attemptsMade = attempts)) return true
        Diag.info(
            AppConstants.TAG,
            "Forced wireless start failed (attempt $attempts of ${StartRetryRule.FORCED_ATTEMPTS}); retrying"
        )
        return false
    }

    // The status card already has the failure reason. An ongoing notification must not
    // keep saying it is waiting for a retry that will never come.
    // On Android 12+ a background attempt can run without foreground promotion. WorkManager
    // then has no foreground notification to remove on behalf of the receiver.
    private fun cancelStartNotification() {
        (applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(ShizukuReceiverStarter.NOTIFICATION_ID)
    }

    override fun notify(state: WorkerState) =
        ShizukuReceiverStarter.updateNotification(applicationContext, state, requestedMethod, forceNormal)

    override suspend fun promoteToForeground() = setForeground(buildForegroundInfo())

    override fun promoteToForegroundAsync() {
        setForegroundAsync(buildForegroundInfo())
    }

    /** Required for expedited work on Android 11 and lower, where WorkManager runs it in a
     * foreground service. Without it setExpedited crashes before doWork gets a chance. */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        readRequest()
        return buildForegroundInfo()
    }

    override fun stoppedState(): WorkerState =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            WorkerState.AWAITING_RETRY
        } else {
            when (stopReason) {
                WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY -> WorkerState.AWAITING_WIFI
                WorkInfo.STOP_REASON_CANCELLED_BY_APP -> WorkerState.STOPPED
                else -> WorkerState.AWAITING_RETRY
            }
        }

    /**
     * The type has to be handed over here, not only declared in the manifest: WorkManager passes
     * on what this carries, so the two argument form asks for a foreground service with no type at
     * all, which Android 14 refuses outright and takes the process down with it. That combination is
     * the locked-device start, and therefore every start a reboot makes, which is where the crashes
     * came from: the manifest was right and the call was not.
     */
    private fun buildForegroundInfo(): ForegroundInfo {
        val notification: Notification = ShizukuReceiverStarter.buildNotification(
            applicationContext,
            null,
            requestedMethod,
            forceNormal
        )
        return if (Build.VERSION.SDK_INT >= 34) {
            ForegroundInfo(
                ShizukuReceiverStarter.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            ForegroundInfo(ShizukuReceiverStarter.NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_START_METHOD = "start_method"
        const val KEY_ADB_ROOT = "adb_root"
        const val KEY_FORCE_NORMAL = "force_normal"
        const val KEY_GENERATION = "start_generation"
        const val KEY_WAITS_FOR_WIFI = "waits_for_wifi"
        const val KEY_REQUEST_ID = "request_id"

        private val requestIds = AtomicLong(System.currentTimeMillis() * 1000L)

        private fun nextRequestId(): Long = requestIds.incrementAndGet()

        /**
         * The unique name the queued start goes under. Named once because three places cancel it:
         * a stop, the notification's own Cancel, and a server that came up some other way.
         */
        const val UNIQUE_WORK_NAME = "adb_start_worker"

        /**
         * Queues one start, and says whether it was queued.
         *
         * False when this process has no WorkManager to queue it in, which is the case for a
         * process that started before the first unlock and never had one set up. The caller has
         * to say the start failed rather than let it look as if it is under way.
         */
        fun enqueue(
            context: Context,
            startMethod: Int = ShizukuSettings.StartMethod.WIRELESS,
            immediate: Boolean = false,
            adbRoot: Boolean = false,
            forceNormal: Boolean = false,
            generation: Long = 0L
        ): Boolean {
            // A new request starts a new chain, so the attempt count from the last one does not
            // carry into it. WorkManager's retry does not come through here and keeps the count.
            ShizukuSettings.setForcedStartAttempts(0)
            val cb = Constraints.Builder()
            // Waiting for a network is only worth it when the start has no other way to
            // reach the port: a wireless start needs one to find the TLS port over mDNS,
            // while a classic port that TCP mode keeps open needs nothing, and a start
            // that has one would sit on this constraint forever on a device with no Wi-Fi.
            // `immediate` (a start the user asked for) skips the wait either way: they get
            // an answer now instead of a job that sits there.
            val needsNetwork = EnvironmentUtils.isWifiRequired(
                forceWireless = !forceNormal && ShizukuSettings.startsWithoutWifi(startMethod)
            )
            // A classic port may come up after enqueue. A network constraint would keep
            // doWork from seeing it offline, so let the fallback recheck on backoff.
            val waitsForWifi = needsNetwork && !immediate &&
                !(forceNormal && ShizukuSettings.getTcpMode())
            val television = EnvironmentUtils.isTelevision()
            val watchesWifi = waitsForWifi && !television
            // Any Wi-Fi satisfies the start, but WorkManager checks a network request against
            // the default network only. A local-only Wi-Fi (a hotspot, a car head unit) never
            // becomes the default while mobile data is on, so a request constrained to Wi-Fi
            // would never run there. That case runs without the constraint and the any-Wi-Fi
            // watcher puts the wait back if the Wi-Fi goes away.
            val wifiConnected = watchesWifi && ClientWifi.isConnected(context)
            val wifiIsDefault = wifiConnected && StartWifiWait.defaultNetworkSatisfiesWifiWait(context)
            if (waitsForWifi) {
                if (television) {
                    // A TV can use Ethernet, so any network will do there.
                    cb.setRequiredNetworkType(NetworkType.CONNECTED)
                } else if (!wifiConnected || wifiIsDefault) {
                    // Wait for Wi-Fi itself: mobile data satisfies CONNECTED too, so the work ran
                    // at once, failed for want of Wi-Fi and went into backoff, and Wi-Fi arriving
                    // later did not start it. The constraint stays on the request for its whole
                    // life, so a Wi-Fi that goes away before the worker runs holds it instead of
                    // spending retries on mobile data.
                    cb.setRequiredNetworkRequest(StartWifiWait.wifiRequest(), NetworkType.CONNECTED)
                }
            }
            val constraints = cb.build()

            val requestId = nextRequestId()
            val inputData = workDataOf(
                KEY_START_METHOD to startMethod,
                KEY_ADB_ROOT to adbRoot,
                KEY_FORCE_NORMAL to forceNormal,
                KEY_GENERATION to generation,
                KEY_WAITS_FOR_WIFI to watchesWifi,
                KEY_REQUEST_ID to requestId
            )

            val requestBuilder = OneTimeWorkRequestBuilder<AdbStartWorker>()
                .setConstraints(constraints)
                .setInputData(inputData)
                // Retry about once a minute, doubling as it keeps failing: a boot start
                // usually just needs to wait for Wi-Fi to associate, and giving up after
                // one attempt is what left Shizuku down until the next manual start.
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)

            // An immediate start is one somebody asked for, including the authenticated START
            // broadcast. Ordinary work queued from the background can sit until the app is next
            // opened, which is the difference between an intent that starts Shizuku and the same
            // start from the screen. Expedite it; if the quota is gone, it still runs as normal.
            if (immediate) {
                requestBuilder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }

            val request = requestBuilder.build()

            // A process that started before the first unlock has no WorkManager, and asking it
            // for one throws. A start that cannot be queued has failed, and says so here rather
            // than letting the exception out of a call the caller cannot catch it from.
            if (!context.ensureWorkManager()) {
                Diag.warn("AdbStartWorker", "No WorkManager to queue a start with")
                return false
            }
            return runCatching {
                // Save this request's wait before queueing, so a worker replaced by this enqueue
                // sees a different owner and cannot bring the old wait back.
                val pending = StartWifiWait.PendingStart(requestId, startMethod, adbRoot, forceNormal, generation)
                when {
                    !watchesWifi -> StartWifiWait.disarm(context)
                    // No Wi-Fi yet: the callback waits for any Wi-Fi and wakes the app even if
                    // its process is gone. With Wi-Fi already connected it is not registered,
                    // because it would fire at once; the watcher handles that case.
                    !wifiConnected -> StartWifiWait.arm(context, pending)
                    else -> StartWifiWait.track(context, pending)
                }
                WorkManager.getInstance(context).enqueueUniqueWork(
                    UNIQUE_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
                true
            }.getOrElse {
                StartWifiWait.disarm(context, requestId)
                Diag.error("AdbStartWorker", "Could not queue the start", it)
                false
            }
        }
        const val CHANNEL_ID = AdbStartRun.CHANNEL_ID
        const val NOTIFICATION_ID = AdbStartRun.NOTIFICATION_ID
    }
}
