package moe.shizuku.manager.worker

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.work.*
import java.util.concurrent.TimeUnit
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.receiver.ShizukuReceiverStarter.WorkerState
import moe.shizuku.manager.ktx.ensureWorkManager
import moe.shizuku.manager.start.AdbStartRun
import moe.shizuku.manager.start.StartRetryRule
import moe.shizuku.manager.start.StartTransport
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

    /** True for the normal-Wireless fallback from a failed no-network start. */
    private var forceNormal = false

    override suspend fun doWork(): Result {
        requestedMethod = inputData.getInt(KEY_START_METHOD, ShizukuSettings.StartMethod.WIRELESS)
        forceNormal = inputData.getBoolean(KEY_FORCE_NORMAL, false)
        val adbRoot = inputData.getBoolean(KEY_ADB_ROOT, false)
        val outcome = AdbStartRun(
            applicationContext,
            this,
            adbRoot = adbRoot,
            forceNormal = forceNormal
        ).execute(requestedMethod)
        return when (outcome) {
            AdbStartRun.Outcome.SUCCESS -> {
                ShizukuSettings.setForcedStartAttempts(0)
                Result.success()
            }
            AdbStartRun.Outcome.FAILURE ->
                if (requestedMethod == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK) {
                    fallBackToWireless()
                } else {
                    ShizukuSettings.setForcedStartAttempts(0)
                    Result.failure()
                }
            // Without the fallback below: it would be turned away with the same key.
            AdbStartRun.Outcome.KEY_REJECTED -> {
                ShizukuSettings.setForcedStartAttempts(0)
                Result.failure()
            }
            AdbStartRun.Outcome.RETRY -> retryOrGiveUp()
        }
    }

    /**
     * Retries a failed attempt, until a start that forced wireless debugging has had its few tries.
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
    private fun retryOrGiveUp(): Result {
        val forced = !forceNormal &&
            (requestedMethod == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK ||
                ShizukuSettings.getForceWirelessDebugging())
        val attemptsMade = StartRetryRule.attemptsMade(
            runAttemptCount,
            ShizukuSettings.getForcedStartAttempts()
        )
        if (StartRetryRule.shouldRetry(forced, attemptsMade)) {
            ShizukuSettings.setForcedStartAttempts(attemptsMade)
            if (forced) {
                Diag.info(
                    AppConstants.TAG,
                    "Forced wireless start failed (attempt $attemptsMade of " +
                        "${StartRetryRule.FORCED_ATTEMPTS}); retrying"
                )
            }
            return Result.retry()
        }

        // The no-network start has had its few attempts. From here normal Wireless debugging is
        // the start that can still work: it waits for a network instead of bringing up a hotspot
        // the platform refuses.
        if (requestedMethod == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK) {
            return fallBackToWireless()
        }

        // There is not going to be another attempt, so the ongoing notification must not go on
        // saying it is waiting for a retry that will not come. The reason is the one the attempt
        // already put on the status card; this says in the log why the attempts have ended.
        Diag.warn(
            AppConstants.TAG,
            "Forced wireless start gave up: ${StartRetryRule.FORCED_ATTEMPTS} attempts could " +
                "not turn wireless debugging on without a network"
        )
        ShizukuSettings.setForcedStartAttempts(0)
        (applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(ShizukuReceiverStarter.NOTIFICATION_ID)
        return Result.failure()
    }

    /**
     * Normal Wireless debugging, queued in place of the no-network start that just failed.
     *
     * The queued worker keeps its network constraint, so it waits for Wi-Fi rather than spending
     * more two-minute attempts on a hotspot the platform refuses. [forceNormal] makes this attempt
     * normal even while the Start without Wi-Fi setting is still on; the setting itself is the
     * user's and is left alone.
     */
    private fun fallBackToWireless(): Result {
        ShizukuSettings.setForcedStartAttempts(0)
        Diag.info(
            AppConstants.TAG,
            "Start without Wi-Fi failed; falling back to normal Wireless debugging"
        )
        if (!enqueue(
                applicationContext,
                startMethod = ShizukuSettings.StartMethod.WIRELESS,
                immediate = false,
                forceNormal = true
            )
        ) {
            Diag.warn(AppConstants.TAG, "Could not queue the normal Wireless start")
        }
        return Result.failure()
    }

    override fun notify(state: WorkerState) =
        ShizukuReceiverStarter.updateNotification(applicationContext, state, requestedMethod)

    override suspend fun promoteToForeground() = setForeground(buildForegroundInfo())

    override fun promoteToForegroundAsync() {
        setForegroundAsync(buildForegroundInfo())
    }

    /** Required for expedited work on Android 11 and lower, where WorkManager runs it in a
     * foreground service. Without it setExpedited crashes before doWork gets a chance. */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        requestedMethod = inputData.getInt(KEY_START_METHOD, requestedMethod)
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
            requestedMethod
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

        /**
         * The unique name the queued start goes under. Named once because three places cancel it:
         * a stop, the notification's own Cancel, and a server that came up some other way.
         */
        const val UNIQUE_WORK_NAME = "adb_start_worker"

        private fun wifiRequest(): NetworkRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .apply {
                // A television is started over whatever it is connected with.
                if (EnvironmentUtils.isTelevision()) {
                    addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                }
            }
            // Wi-Fi under a VPN is still Wi-Fi.
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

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
            forceNormal: Boolean = false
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
            //
            // Only the plain wireless method looks for that port. A USB start goes over the cable's
            // classic port and a start without Wi-Fi is one that promises to need none, so either
            // of them waiting here for a network waited for something it has no use for.
            val needsNetwork = startMethod == ShizukuSettings.StartMethod.WIRELESS &&
                StartTransport.wifiRequired(
                    EnvironmentUtils.getAdbTcpPort(),
                    ShizukuSettings.getTcpMode(),
                    forceWireless = !forceNormal && ShizukuSettings.getForceWirelessDebugging()
                )
            if (needsNetwork && !immediate)
                // Wi-Fi itself, metered or not. Any connected network let mobile data start the
                // work, which then failed for want of Wi-Fi and backed off for up to hours, with
                // nothing left to run it when Wi-Fi came. Android 8.1 and older cannot name a
                // transport, and an unmetered network is the closest they can ask for.
                cb.setRequiredNetworkRequest(wifiRequest(), NetworkType.UNMETERED)
            val constraints = cb.build()

            val inputData = workDataOf(
                KEY_START_METHOD to startMethod,
                KEY_ADB_ROOT to adbRoot,
                KEY_FORCE_NORMAL to forceNormal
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
                WorkManager.getInstance(context).enqueueUniqueWork(
                    UNIQUE_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
                true
            }.getOrElse {
                Diag.error("AdbStartWorker", "Could not queue the start", it)
                false
            }
        }
        const val CHANNEL_ID = AdbStartRun.CHANNEL_ID
        const val NOTIFICATION_ID = AdbStartRun.NOTIFICATION_ID
    }
}
