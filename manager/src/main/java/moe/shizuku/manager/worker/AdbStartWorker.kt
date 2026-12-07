package moe.shizuku.manager.worker

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.*
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbStarter
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.receiver.ShizukuReceiverStarter.WorkerState
import moe.shizuku.manager.ktx.ensureWorkManager
import moe.shizuku.manager.start.AdbStartRun
import moe.shizuku.manager.start.StartStatusReporter
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.ShizukuStateMachine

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

    override suspend fun doWork(): Result {
        requestedMethod = inputData.getInt(KEY_START_METHOD, ShizukuSettings.StartMethod.WIRELESS)
        val fallback = inputData.getBoolean(KEY_IS_FALLBACK, false)
        val fallbackId = inputData.getString(KEY_FALLBACK_ID)?.let(UUID::fromString)
        if (fallback && !inputData.getBoolean(KEY_RUN_FALLBACK, false)) return Result.success()
        if (ShizukuSettings.getManuallyStopped()) return Result.failure()
        val userInitiated = inputData.getBoolean(KEY_USER_INITIATED, false)
        // Recheck connectivity for the queued fallback. Wi-Fi or a usable classic port can
        // change after enqueue. An unattended wireless start can wait and still run later.
        if (fallback && !userInitiated && ShizukuSettings.getWaitForWifi() &&
            !EnvironmentUtils.isWifiConnected() && !EnvironmentUtils.isTelevision()
        ) {
            val tcpPort = EnvironmentUtils.getAdbTcpPort()
            if (!ShizukuSettings.getTcpMode() || !AdbStarter.isPortListening(tcpPort)) {
                notify(WorkerState.AWAITING_WIFI)
                return Result.retry()
            }
        }

        val preferred = requestedMethod == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
        // A stopped or interrupted preferred worker has an unknown dispatch outcome. WorkManager
        // may run it again, but only a confirmed failure before dispatch lets its successor run.
        // See issue #302 in AdbStartRun for the cost of repeating the offline attempt.
        // runAttemptCount belongs to this WorkRequest. Each new manual, boot or watchdog request
        // starts with its own count.
        if (preferred && runAttemptCount > 0) {
            ShizukuStateMachine.markStartFailed()
            StartStatusReporter.failed(applicationContext.getString(R.string.start_failed))
            // There is no next attempt, so remove any ongoing notification that still says
            // it is waiting for a retry. The status card reports the failure.
            applicationContext.getSystemService(NotificationManager::class.java)
                .cancel(NOTIFICATION_ID)
            return Result.failure()
        }
        if (fallback && ShizukuReceiverStarter.rejectManualWirelessWithoutWifi(
                applicationContext, requestedMethod, userInitiated
            )
        ) return Result.failure()
        if (!ShizukuReceiverStarter.checkAdbStartPermissions(applicationContext, requestedMethod)) {
            return Result.failure()
        }

        val adbRoot = inputData.getBoolean(KEY_ADB_ROOT, false)
        val outcome = AdbStartRun(applicationContext, this, adbRoot = adbRoot)
            .execute(requestedMethod, allowWirelessFallback = fallbackId != null)
        currentCoroutineContext().ensureActive()
        return when (outcome) {
            AdbStartRun.Outcome.SUCCESS -> {
                if (fallbackId != null) WorkManager.getInstance(applicationContext).cancelWorkById(fallbackId)
                Result.success()
            }
            AdbStartRun.Outcome.FAILURE -> Result.failure()
            // Ordinary wireless work retains its backoff and can still start when Wi-Fi returns.
            AdbStartRun.Outcome.RETRY -> if (preferred) Result.failure() else Result.retry()
            AdbStartRun.Outcome.FALL_BACK_TO_WIRELESS -> {
                if (ShizukuSettings.getManuallyStopped()) return Result.failure()
                val wireless = ShizukuSettings.StartMethod.WIRELESS
                if (ShizukuReceiverStarter.rejectManualWirelessWithoutWifi(
                        applicationContext, wireless,
                        userInitiated
                    )
                ) return Result.failure()
                if (!ShizukuReceiverStarter.checkAdbStartPermissions(applicationContext, wireless)) {
                    return Result.failure()
                }
                val waitsForWifi = inputData.getBoolean(KEY_FALLBACK_WAITS_FOR_WIFI, false)
                StartStatusReporter.starting()
                ShizukuReceiverStarter.updateNotification(
                    applicationContext,
                    if (waitsForWifi && !EnvironmentUtils.isWifiConnected()) WorkerState.AWAITING_WIFI
                    else WorkerState.RUNNING,
                    wireless
                )
                Result.success(workDataOf(KEY_RUN_FALLBACK to true))
            }
        }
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
        private const val KEY_FALLBACK_ID = "wireless_fallback_id"
        private const val KEY_IS_FALLBACK = "is_wireless_fallback"
        private const val KEY_RUN_FALLBACK = "run_wireless_fallback"
        private const val KEY_USER_INITIATED = "user_initiated"
        private const val KEY_FALLBACK_WAITS_FOR_WIFI = "fallback_waits_for_wifi"
        internal const val WIRELESS_FALLBACK_TAG = "adb_start_wireless_fallback"

        /**
         * The unique name the queued start goes under. Named once because three places cancel it:
         * a stop, the notification's own Cancel, and a server that came up some other way.
         */
        const val UNIQUE_WORK_NAME = "adb_start_worker"

        /**
         * Submits one start to WorkManager. A true result means the submission call returned.
         * WorkManager reports the asynchronous result through its Operation.
         *
         * A process started before the first unlock may have no WorkManager, and asking for it
         * can throw. [ensureWorkManager] checks availability before submission. Report failure
         * to the user if WorkManager is unavailable or the submission call throws.
         */
        fun enqueue(
            context: Context,
            startMethod: Int = ShizukuSettings.StartMethod.WIRELESS,
            immediate: Boolean = false,
            adbRoot: Boolean = false,
            preferNoWifi: Boolean = false,
            userInitiated: Boolean = false,
            continuingWirelessFallback: Boolean = false
        ): Boolean {
            val fallbackWaitsForWifi = !userInitiated && waitsForWifiAfterFallback()
            val fallback = if (preferNoWifi) {
                buildRequest(
                    ShizukuSettings.StartMethod.WIRELESS,
                    immediate = !fallbackWaitsForWifi,
                    inputData = workDataOf(
                        KEY_START_METHOD to ShizukuSettings.StartMethod.WIRELESS,
                        KEY_IS_FALLBACK to true,
                        KEY_USER_INITIATED to userInitiated
                    ),
                    wirelessFallback = true
                )
            } else null
            val firstMethod = if (fallback != null) ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
                else startMethod
            val request = buildRequest(
                firstMethod,
                immediate,
                workDataOf(
                    KEY_START_METHOD to firstMethod,
                    KEY_ADB_ROOT to adbRoot,
                    KEY_FALLBACK_ID to fallback?.id?.toString(),
                    KEY_FALLBACK_WAITS_FOR_WIFI to fallbackWaitsForWifi,
                    KEY_USER_INITIATED to userInitiated
                ),
                wirelessFallback = continuingWirelessFallback
            )

            if (!context.ensureWorkManager()) {
                Diag.warn("AdbStartWorker", "No WorkManager to queue a start with")
                return false
            }
            return runCatching {
                val workManager = WorkManager.getInstance(context)
                val chain = workManager.beginUniqueWork(
                    UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request
                )
                // The prerequisite's result releases this step only after a qualifying failure.
                // A replacement or cancellation under the unique name applies to both steps.
                if (fallback == null) chain.enqueue() else chain.then(fallback).enqueue()
                true
            }.getOrElse {
                Diag.error("AdbStartWorker", "Could not queue the start", it)
                false
            }
        }

        internal fun waitsForWifiAfterFallback(): Boolean =
            ShizukuSettings.getWaitForWifi() &&
                EnvironmentUtils.isWifiRequired(ShizukuSettings.StartMethod.WIRELESS)

        private fun buildRequest(
            startMethod: Int,
            immediate: Boolean,
            inputData: Data,
            wirelessFallback: Boolean
        ): OneTimeWorkRequest {
            val cb = Constraints.Builder()
            // Waiting for a network is only worth it when the start has no other way to
            // reach the port: a wireless start needs one to find the TLS port over mDNS,
            // while a classic port that TCP mode keeps open needs nothing, and a start
            // that has one would sit on this constraint forever on a device with no Wi-Fi.
            // Only ordinary wireless can require Wi-Fi here. USB and the preferred no-Wi-Fi
            // attempt have no Wi-Fi constraint. `immediate` also skips the wait so a start
            // the user asked for can report back right away.
            val needsNetwork = EnvironmentUtils.isWifiRequired(startMethod)
            if (needsNetwork && !immediate)
                cb.setRequiredNetworkType(NetworkType.UNMETERED)
            val constraints = cb.build()

            val requestBuilder = OneTimeWorkRequestBuilder<AdbStartWorker>()
                .setConstraints(constraints)
                .setInputData(inputData)
                // Retry about once a minute, doubling as it keeps failing: a boot start
                // usually just needs to wait for Wi-Fi to associate, and giving up after
                // one attempt is what left Shizuku down until the next manual start.
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)

            // Ordinary work queued from the background can sit until the app is next opened.
            // Expedite immediate requests so a START broadcast can run promptly when it does
            // not need to wait for Wi-Fi. If the quota is gone, the request runs as normal.
            // A wireless fallback uses ordinary work even when it skips the Wi-Fi wait.
            if (immediate && !wirelessFallback) {
                requestBuilder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            if (wirelessFallback) {
                requestBuilder.addTag(WIRELESS_FALLBACK_TAG)
            }
            return requestBuilder.build()
        }
        const val CHANNEL_ID = AdbStartRun.CHANNEL_ID
        const val NOTIFICATION_ID = AdbStartRun.NOTIFICATION_ID
    }
}
