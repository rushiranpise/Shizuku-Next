package moe.shizuku.manager.receiver

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.WorkManager
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import moe.shizuku.manager.R
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuManagerProvider
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbRoot
import moe.shizuku.manager.start.StartFailureKind
import moe.shizuku.manager.service.WatchdogGuard
import moe.shizuku.manager.start.StartStatusReporter
import moe.shizuku.manager.start.StartMethodGuard
import moe.shizuku.manager.start.stopShizuku
import moe.shizuku.manager.start.canWriteSecureSettings
import moe.shizuku.manager.start.needsWriteSecureSettingsFor
import moe.shizuku.manager.start.startMethodLabelRes
import moe.shizuku.manager.starter.Starter
import moe.shizuku.manager.starter.StarterActivity
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.SettingsPage
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.UserHandleCompat
import moe.shizuku.manager.utils.createChannelCompat
import moe.shizuku.manager.ktx.ensureWorkManager
import moe.shizuku.manager.ktx.isUserUnlockedCompat
import moe.shizuku.manager.service.LockedBootStartService
import moe.shizuku.manager.start.AdbStartRun
import moe.shizuku.manager.worker.AdbStartWorker
import moe.shizuku.manager.worker.StartWifiWait
import moe.shizuku.manager.utils.BootTimeline
import moe.shizuku.manager.utils.Diag
import rikka.shizuku.Shizuku

object ShizukuReceiverStarter {

    const val NOTIFICATION_ID = 1447
    private const val CHANNEL_ID = "AdbStartWorker"

    /** Root starts probe a shell and may wait for adbd to come back; never on the caller's thread. */
    private val rootScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val probeGeneration = AtomicLong()
    @Volatile private var automaticAdbGeneration = -1L
    @Volatile private var rootProbeSince: Long? = null
    @Volatile private var joinedAfterUnlock = false
    internal val probingRoot get() = rootProbeSince != null
    @Volatile private var pendingRootStop: Pair<Long, Int>? = null
    @Volatile private var activeRootPid: Pair<Long, Int>? = null
    @Volatile private var cancelledGeneration = -1L

    private const val SHELL_UID = 2000
    private val adbStopLock = Any()
    @Volatile private var pendingAdbStop: Pair<Long, Int?>? = null
    @Volatile private var activeAdbSent = -1L
    @Volatile private var activeAdbPid: Pair<Long, Int>? = null

    // Opening a port and checking Root can both finish after Stop or a replacement.
    @Synchronized
    internal fun beginRequest(root: Boolean = false, automaticAdb: Boolean = false): Long {
        val generation = probeGeneration.incrementAndGet()
        automaticAdbGeneration = if (automaticAdb && !root) generation else -1L
        rootProbeSince = if (root) SystemClock.elapsedRealtime() else null
        joinedAfterUnlock = false
        // A new permitted request supersedes a stop kept for a root server not up yet.
        pendingRootStop = null
        activeRootPid = null
        synchronized(adbStopLock) {
            pendingAdbStop = null
            activeAdbSent = -1L
            activeAdbPid = null
        }
        return generation
    }

    // A probe may have started since the watchdog scheduled its direct USB restart.
    @Synchronized
    internal fun beginWatchdogStart(): Long? {
        if (AdbStartRun.startInProgress() || ShizukuSettings.getManuallyStopped()) return null
        return beginRequest(automaticAdb = true)
    }

    internal fun mayJoinAdbStarter(generation: Long): Boolean =
        generation > 0 && generation == automaticAdbGeneration && isCurrentRequest(generation)

    @Synchronized
    internal fun cancelRequest() {
        val generation = probeGeneration.get()
        cancelledGeneration = generation
        rootProbeSince = null
        // The starter may already be running. Keep its child so a late binder is stopped.
        activeRootPid?.takeIf { it.first == generation }?.let { pendingRootStop = it }
        if (!ShizukuStateMachine.isRunning()) {
            synchronized(adbStopLock) {
                if (activeAdbSent == generation) {
                    pendingAdbStop = generation to
                        activeAdbPid?.takeIf { it.first == generation }?.second
                }
            }
        }
    }

    @Synchronized
    private fun endRootProbe(generation: Long, lockedFailure: Boolean = false): Boolean {
        if (!isCurrentRequest(generation)) return false
        // An unlocked caller joined the Direct Boot probe. Keep its place for one retry.
        if (lockedFailure && joinedAfterUnlock) {
            StartStatusReporter.starting(ShizukuSettings.StartMethod.ROOT)
            return true
        }
        rootProbeSince = null
        return false
    }

    // The ADB starter may have been sent before Stop or a replacement. Keep its request
    // generation and child pid so a late binder can be matched and stopped once.
    internal fun onAdbStarterSent(generation: Long) {
        if (generation <= 0L) return
        synchronized(adbStopLock) {
            if (probeGeneration.get() != generation) return
            activeAdbSent = generation
            activeAdbPid = null
            if (cancelledGeneration == generation) {
                pendingAdbStop = generation to null
            }
        }
    }

    internal fun onAdbServerPid(generation: Long, pid: Int) {
        if (generation <= 0L) return
        val armed = synchronized(adbStopLock) {
            if (probeGeneration.get() != generation) return
            if (activeAdbSent == generation) activeAdbPid = generation to pid
            if (pendingAdbStop?.first == generation) {
                pendingAdbStop = generation to pid
                true
            } else false
        }
        if (armed && ShizukuStateMachine.isRunning()) {
            rootScope.launch(Dispatchers.Main) {
                handleCancelledAdb(ShizukuApplication.appContext)
            }
        }
    }

    internal fun isCurrentRequest(generation: Long) =
        probeGeneration.get() == generation && cancelledGeneration != generation

    private fun isCurrentStart(generation: Long) =
        isCurrentRequest(generation) && !ShizukuSettings.getManuallyStopped()

    enum class WorkerState {
        AWAITING_WIFI,
        AWAITING_RETRY,
        CONNECTING,
        WAITING_FOR_UNLOCK,
        FORCING_WIRELESS,
        RUNNING,
        STOPPED
    }

    /**
     * Starts Shizuku with [startMethod], defaulting to the method chosen in
     * settings. Every entry point goes through here the Start button, start on
     * boot, the watchdog, the manual-start intent and the pairing flow so they
     * all behave the same instead of guessing from whichever method worked last.
     *
     * [userInitiated] means a person asked for *this* start from a control in front of them, and
     * nothing else counts. It is what decides whether a wireless start with no Wi-Fi fails at once
     * or waits: somebody looking at the screen is owed the answer now, while a start that arrived
     * from another app's intent, from the pairing flow or from a boot is nobody's tap and waits for
     * the network - which is what the unattended starts have to do, since Wi-Fi routinely arrives a
     * few seconds after they try.
     *
     * [reason] names the entry point, for the log only.
     *
     * [replaceInFlight] is for a start that has a reason to replace an attempt already under way
     * without being a user's Restart, such as a pairing that just completed.
     *
     * One start at a time: a request that arrives while another is under way joins it instead of
     * queueing its own, unless somebody tapped a start or the pairing just completed. See
     * [decideStart].
     */
    fun start(
        context: Context,
        forceStart: Boolean = false,
        userInitiated: Boolean = false,
        @ShizukuSettings.StartMethod startMethod: Int = ShizukuSettings.getStartMethod(),
        reason: String = "unspecified",
        replaceInFlight: Boolean = false
    ) {
        BootTimeline.phase("start request method=$startMethod")
        // Who asked, written down for every request: a server replaced out of the blue has no
        // other trace of what replaced it.
        Diag.info(
            AppConstants.TAG,
            "Start requested by $reason (forced=$forceStart, user=$userInitiated)" +
                BootTimeline.suffix()
        )

        // A start request from any entry point clears manual-stop suppression.
        ShizukuSettings.setManuallyStopped(false)
        // And it ends the watchdog's boot gate: a server asked for is a server worth keeping
        // alive, so a failed start from here may be retried.
        ShizukuSettings.setServerRanSinceBoot(true)

        // Ask the binder rather than trusting the last thing this process heard. A server
        // stopped from somewhere else, or one that died while the manager was not looking,
        // left the belief behind, and a start was then ignored in silence: a tap that does
        // nothing at all, until a reboot resets the belief. The refusal is also said out
        // loud now, because a tap that quietly does nothing is the worst of the two.
        // Asked before anything is marked or queued: a request that is only joining a start
        // must leave the watchdog's guard, the running method and the status card as that start
        // set them.
        // Asked of the binder on every user. A non-owner user is not proof that a server runs:
        // the manager in a work profile can see the binder too.
        val binderAlive = ShizukuStateMachine.update() == ShizukuStateMachine.State.RUNNING
        // Before the first unlock nothing below may touch WorkManager: its database is in storage
        // that cannot be read yet, and asking for it takes the process down. A wireless start is
        // made in the foreground service instead; any other waits for the unlock to ask again.
        val userUnlocked = context.isUserUnlockedCompat()
        // A USB start has the classic port to reach or it has nothing: the port that is
        // already there is what makes it a locked start rather than one waiting for a cable.
        val canStartLocked = !userUnlocked && canStartBeforeUnlock(
            startMethod,
            classicPortOpen = startMethod == ShizukuSettings.StartMethod.USB && EnvironmentUtils.getAdbTcpPort() > 0
        )
        val decision: StartDecision
        // Reserve the probe before returning to the caller. The Binder grace starts at dispatch.
        val generation = synchronized(this) {
            val inFlightAgeMs = rootProbeSince?.let { SystemClock.elapsedRealtime() - it }
                ?: AdbStartRun.inFlightAgeMs()
                ?: ShizukuStateMachine.startingAgeMs()?.takeIf { it < ShizukuStateMachine.STARTING_GRACE_MS }
            decision = decideStart(
                binderAlive, forceStart, userInitiated,
                startInFlight = inFlightAgeMs != null,
                userUnlocked = userUnlocked,
                canStartLocked = canStartLocked,
                replaceInFlight = replaceInFlight
            )
            when (decision) {
                StartDecision.IGNORE_RUNNING -> {
                    Diag.info(AppConstants.TAG, "Start ignored: the service is already running")
                    return
                }
                StartDecision.JOIN_IN_FLIGHT -> {
                    if (probingRoot && userUnlocked) joinedAfterUnlock = true
                    Diag.info(
                        AppConstants.TAG,
                        "Start requested by $reason joined the one already in flight " +
                            "(${(inFlightAgeMs ?: 0L) / 1000} s old)"
                    )
                    return
                }
                StartDecision.DEFER_UNTIL_UNLOCK -> {
                    Diag.info(
                        AppConstants.TAG,
                        "Start requested by $reason deferred: the user has not unlocked yet and " +
                            "method $startMethod cannot start before that" + BootTimeline.suffix()
                    )
                    return
                }
                StartDecision.START, StartDecision.START_LOCKED ->
                    beginRequest(
                        root = startMethod == ShizukuSettings.StartMethod.ROOT,
                        automaticAdb = !userInitiated && !replaceInFlight
                    )
            }
        }
        BootTimeline.phase("start accepted method=$startMethod")
        val lockedStart = decision == StartDecision.START_LOCKED

        // A start somebody tapped, or one following a completed pairing, gets past a start in
        // flight and replaces it by cancelling it: queued work is replaced by enqueueing over it,
        // but a start running in the foreground service is not queued work and nothing below would
        // touch it. Cancelled here, and the new start made once it has really ended - cancelling
        // does not interrupt the blocking calls in an attempt, so "asked to stop" is not yet "will
        // not send its starter", and the second starter is the one that kills the first one's
        // server.
        if (decision == StartDecision.START && LockedBootStartService.isRunning()) {
            endRootProbe(generation)
            LockedBootStartService.cancelRun("replaced by a restart requested by $reason") {
                if (!isCurrentStart(generation)) return@cancelRun
                start(
                    context,
                    forceStart,
                    userInitiated,
                    startMethod,
                    "$reason (after cancelling the start begun before the unlock)",
                    replaceInFlight
                )
            }
            return
        }
        // A forced start replaces whatever is there, so the binder death on the way is ours,
        // and the watchdog reads a binder death as a crash unless it is told otherwise: it
        // would answer a deliberate Restart with a crash notification and a second start
        // racing this one.
        //
        // Marked for any forced start rather than only when this process can still see the
        // server, because by the time a start request is handled the old server may already
        // be gone: there is nothing left to ping then, and the death it left behind would go
        // through unclaimed. The mark carries a deadline, so the worst a forced start with
        // nothing to replace can do is ignore one genuine death inside the next half minute.
        if (forceStart) {
            Diag.info(AppConstants.TAG, "Forced start: the server's death is expected")
            WatchdogGuard.expectDeath()
        }

        // Root can be gone since the method was chosen (an OTA, root switched off), and a
        // root start with nothing to escalate with does nothing at all so a start that
        // asks for root on a device without it falls back to wireless debugging instead of
        // failing silently. The setting stays Root, so root coming back restores the method
        // on the next start without the user having to pick it again.
        //
        // Not asked before the unlock: the guard exists to fall back when root has gone, and it
        // answers by spawning a shell. A locked start is made with the method as it is asked for,
        // and [rootStart] says so itself when root is not there, which is the same answer.
        if (startMethod == ShizukuSettings.StartMethod.ROOT) {
            // Probing root spawns a shell, and a tap or a broadcast reaches this on the main
            // thread. Resolved where the root start itself runs.
            StartStatusReporter.starting(startMethod)
            rootStart(context, userInitiated, lockedStart, generation, forceStart)
            return
        }

        startResolved(
            context,
            if (lockedStart) startMethod else StartMethodGuard.resolve(startMethod),
            userInitiated,
            lockedStart,
            generation
        )
    }

    /** The part of a start after its method is known. Split out because the root probe can wait. */
    private fun startResolved(
        context: Context,
        @ShizukuSettings.StartMethod requested: Int,
        userInitiated: Boolean,
        lockedStart: Boolean,
        generation: Long
    ) {
        // Pin the preference once, before the locked service and the worker paths diverge.
        val method = if (ShizukuSettings.startsWithoutWifi(requested)) {
            ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
        } else requested
        StartStatusReporter.starting(method)

        // Remember how this launch was started: the status card and the notification
        // report the method the server is actually running under, which isn't always
        // the one configured for the next start.
        ShizukuSettings.setRunningStartMethod(method)

        when (method) {
            ShizukuSettings.StartMethod.SYSTEM -> systemStart(context)
            else -> adbStart(context, userInitiated, method, lockedStart, generation = generation)
        }
    }

    /**
     * The system start runs the built-in exploit (or an external command) through
     * [StarterActivity], which needs the app in the foreground a background start
     * such as boot or the watchdog cannot drive it.
     */
    private fun systemStart(context: Context) {
        // "Custom command" is the same start with the escalation left to the user: no
        // device exploit is attempted, and the activity says what to run and waits for the
        // binder instead. The setting used to be read by nothing at all, so choosing it
        // changed a preference and nothing else.
        val custom =
            ShizukuSettings.getSystemStartMethod() == ShizukuSettings.SYSTEM_START_CUSTOM

        val started = runCatching {
            context.startActivity(
                Intent(context, StarterActivity::class.java)
                    .putExtra(StarterActivity.EXTRA_IS_SYSTEM, true)
                    .putExtra(StarterActivity.EXTRA_SYSTEM_CUSTOM, custom)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess

        if (!started) {
            StartStatusReporter.failed(context.getString(R.string.start_failed_system_needs_app))
        }
    }

    private fun adbStart(
        context: Context,
        userInitiated: Boolean,
        startMethod: Int,
        lockedStart: Boolean = false,
        adbRoot: Boolean = false,
        generation: Long = 0L
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R
            && !EnvironmentUtils.isTelevision()
            && EnvironmentUtils.getAdbTcpPort() <= 0
        ) {
            StartStatusReporter.failed(context.getString(R.string.start_failed_unsupported))
            Diag.warn(AppConstants.TAG, "Background start not supported")
            return
        }

        // This used to refuse every ADB start without WRITE_SECURE_SETTINGS, including the
        // ones that never write anything: a USB start, a classic-port start, and a wireless
        // start whose debugging toggle is already on. On a fresh install where the grant
        // from the previous install is gone that demanded a computer before Shizuku could
        // start at all. Now only the start that actually has to switch wireless debugging on
        // is held up, and only when there is no way to write that setting at all: the app's own
        // grant, or a running server, which writes it as shell.
        if (context.needsWriteSecureSettingsFor(startMethod) && !context.canWriteSecureSettings()) {
            StartStatusReporter.failed(
                context.getString(
                    R.string.start_failed_write_secure_settings,
                    context.packageName
                ),
                // The card opens Wireless debugging so the user can switch it on by hand 
                // the permission is only how the app would have done it for them.
                StartFailureKind.SETTINGS
            )
            showPermissionErrorNotification(context, startMethod)
            return
        }

        // A wireless start needs a network the system turns wireless debugging back off
        // without one, so discovery can never find a port. Only fail the start the user
        // asked for, though: an unattended one (boot, watchdog) must keep trying instead,
        // because Wi-Fi routinely arrives a few seconds after boot and failing it there
        // just leaves Shizuku down. The worker carries a Wi-Fi constraint and retries, so
        // it starts by itself once the network is up.
        //
        // Which starts need it is asked of the same place the worker asks it, rather than being
        // read off the method: a start that chose no network (Without Wi-Fi, or the experiment
        // that makes the same start) needs none, and neither does one that TCP mode has left a
        // classic port to use. Comparing the method alone refused exactly those - a phone with
        // Wi-Fi off and the no-network mode on was sent to connect to a Wi-Fi network by the
        // wireless card, which passes the plain wireless method, while the same start arriving
        // as an intent went ahead, since an unattended start is never refused (issue #79).
        val withoutNetwork = startMethod == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
        val wirelessStart = startMethod == ShizukuSettings.StartMethod.WIRELESS || withoutNetwork
        val needsNetwork = wirelessStart && EnvironmentUtils.isWifiRequired(forceWireless = withoutNetwork)
        // The worker owns the network constraint for unattended, unlocked starts.
        val immediate = userInitiated || !ShizukuSettings.getWaitForWifi()
        val missingWifi = needsNetwork && (userInitiated || (lockedStart && !immediate)) &&
            !EnvironmentUtils.isWifiConnected() && !EnvironmentUtils.isTelevision()
        if (userInitiated && missingWifi) {
            StartStatusReporter.failed(
                context.getString(R.string.start_failed_wifi_required),
                StartFailureKind.WIFI
            )
            return
        }

        if (lockedStart) {
            // The service does not wait for a network the way the queued work does: it makes one
            // attempt. So a start that needs Wi-Fi, has none yet and is meant to wait for it is
            // left for the unlock, where the queued work's own constraint takes over. Wi-Fi
            // routinely associates a few seconds after the boot that started this.
            if (missingWifi) {
                StartStatusReporter.clear()
                Diag.info(
                    AppConstants.TAG,
                    "Start before the unlock left for the unlock: it needs Wi-Fi and there is none yet"
                )
                return
            }
            if (!LockedBootStartService.start(context, startMethod, generation)) {
                StartStatusReporter.clear()
            }
            return
        }

        if (!AdbStartWorker.enqueue(
                context,
                startMethod = startMethod,
                immediate = immediate,
                adbRoot = adbRoot,
                generation = generation
            )
        ) {
            StartStatusReporter.failed(context.getString(R.string.start_failed))
            return
        }
        // "Waiting for Wi-Fi" only when there is a wait: a start that goes ahead without one
        // would say it was waiting for a network it does not use, which is the line the user
        // reads after a tap that already worked.
        updateNotification(
            context,
            if (needsNetwork && !immediate) WorkerState.AWAITING_WIFI else WorkerState.RUNNING,
            startMethod
        )
    }

    /**
     * A server that is up, and a start that was still waiting for a network.
     *
     * The two only meet when the server arrived by another route: a root or system start from the
     * card, or an `adb` connection from a computer, while this app's own wireless start sat on its
     * Wi-Fi constraint. Nothing took that queued work back, so its notification stayed on the phone
     * saying "Waiting for Wi-Fi" over a service that was already running - and the moment a network
     * did appear, the worker would have started a second server on top of the one that was there,
     * replacing the root server the user had just started by hand.
     *
     * Called from the state machine on every RUNNING transition rather than from the starts
     * themselves, because the start that won need not be one of ours.
     *
     * A worker already in flight is left alone: that one is what brought this server up, it
     * cancels its own notification when it is done, and cancelling it here would end a start
     * mid-connect - the TCP port it opens afterwards, and the settle check that reconnects a
     * server the platform took away again, both run after the binder appears.
     */
    fun onServerRunning(context: Context) {
        rootScope.launch(Dispatchers.Main) {
            stopCancelledRoot(context)
            if (!handleCancelledAdb(context)) {
                synchronized(adbStopLock) {
                    activeAdbSent = -1L
                    activeAdbPid = null
                }
            }
        }
        if (AdbStartRun.inFlight) return
        cancelAdbStart(context)
    }

    // Stop cannot recall a dispatched command. Its binder can arrive after the UI timeout.
    // Consume the cancellation once on the main thread, only for the child the starter forked.
    private fun stopCancelledRoot(context: Context) {
        val (generation, pid) = pendingRootStop ?: return
        if (probeGeneration.get() != generation) {
            pendingRootStop = null
            return
        }
        if (!ShizukuStateMachine.isRunning()) return
        // Keep the marker until the provider has recorded the sender; a later RUNNING
        // transition can still match it.
        val sender = ShizukuManagerProvider.lastSender ?: return
        pendingRootStop = null
        if (sender.uid == 0 && sender.pid == pid && sender.binder === Shizuku.getBinder()) {
            stopShizuku(context)
        }
    }

    // A Stop that arrives after the ADB starter was sent must still stop the child it
    // starts. Match the child pid from the starter output to the binder sender once; if
    // that output was lost, the shell or root sender and current binder are enough.
    private fun handleCancelledAdb(context: Context): Boolean {
        val pending = synchronized(adbStopLock) { pendingAdbStop } ?: return false
        val generation = pending.first
        if (probeGeneration.get() != generation) {
            synchronized(adbStopLock) {
                if (pendingAdbStop === pending) pendingAdbStop = null
            }
            return true
        }
        if (!ShizukuStateMachine.isRunning()) return true
        val pid = pending.second
        val sender = ShizukuManagerProvider.lastSender ?: return true
        synchronized(adbStopLock) {
            if (pendingAdbStop === pending) pendingAdbStop = null
            activeAdbSent = -1L
            activeAdbPid = null
        }
        if ((sender.uid == 0 || sender.uid == SHELL_UID) &&
            (pid == null || sender.pid == pid) && sender.binder === Shizuku.getBinder()
        ) {
            stopShizuku(context)
        }
        return true
    }

    internal fun cancelAdbStart(context: Context) {
        // Nothing can be queued before the unlock, and asking WorkManager for its instance then is
        // an exception (a process that woke without credential storage has none). The notification
        // is still ours to take down.
        // Clear the wait before the cancel, so the stopping worker cannot put it back.
        StartWifiWait.disarm(context)
        if (context.isUserUnlockedCompat() && context.ensureWorkManager()) {
            runCatching {
                WorkManager.getInstance(context).cancelUniqueWork(AdbStartWorker.UNIQUE_WORK_NAME)
            }.onFailure { Diag.warn(AppConstants.TAG, "Could not drop the queued start", it) }
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIFICATION_ID)
    }

    fun buildNotification(
        context: Context,
        msg: String?,
        @ShizukuSettings.StartMethod startMethod: Int,
        forceNormal: Boolean = false
    ): Notification {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createChannelCompat(
            CHANNEL_ID,
            context.getString(R.string.wadb_notification_title),
            NotificationManager.IMPORTANCE_LOW
        )

        val cancelIntent = Intent(context, NotifCancelReceiver::class.java)
        val cancelPendingIntent = PendingIntent.getBroadcast(
            context, 0, cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val attemptNowIntent = Intent(context, NotifAttemptReceiver::class.java)
            // Keep the retry on the same method the start used.
            .putExtra(AppConstants.EXTRA_START_METHOD, startMethod)
            .putExtra(AdbStartWorker.KEY_FORCE_NORMAL, forceNormal)
        val attemptNowPendingIntent = PendingIntent.getBroadcast(
            context, 0, attemptNowIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val restoreIntent = Intent(context, NotifRestoreReceiver::class.java)
            .putExtra(AppConstants.EXTRA_START_METHOD, startMethod)
            .putExtra(AdbStartWorker.KEY_FORCE_NORMAL, forceNormal)
        val restorePendingIntent = PendingIntent.getBroadcast(
            context, 0, restoreIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val wifiIntent = SettingsPage.InternetPanel.buildIntent(context)
        val wifiPendingIntent = PendingIntent.getActivity(
            context, 0, wifiIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nb = NotificationCompat.Builder(context, CHANNEL_ID)

        // Say which method this start is using, next to the state, so the notification
        // answers "over wireless, USB, system or root?" on its own.
        nb.setContentText(
            listOfNotNull(context.getString(startMethodLabelRes(startMethod)), msg)
                .joinToString(" · ")
        )

        return nb
            .setSmallIcon(R.drawable.ic_system_icon)
            .setContentTitle(context.getString(R.string.wadb_notification_title))
            .setOngoing(true)
            .setSilent(true)
            .addAction(R.drawable.ic_server_restart, context.getString(R.string.wadb_notification_attempt_now), attemptNowPendingIntent)
            .addAction(R.drawable.ic_close_24, context.getString(android.R.string.cancel), cancelPendingIntent)
            .setDeleteIntent(restorePendingIntent)
            .setContentIntent(wifiPendingIntent)
            .build()
    }

    fun updateNotification(
        context: Context,
        state: WorkerState,
        @ShizukuSettings.StartMethod startMethod: Int,
        forceNormal: Boolean = false
    ) {
        if (state == WorkerState.STOPPED || ShizukuSettings.getManuallyStopped()) return
        val msgId = when (state) {
            WorkerState.AWAITING_WIFI -> R.string.wadb_notification_wifi_required
            WorkerState.AWAITING_RETRY -> R.string.wadb_notification_retry
            WorkerState.CONNECTING -> R.string.wadb_notification_connecting
            WorkerState.WAITING_FOR_UNLOCK -> R.string.wadb_notification_waiting_for_unlock
            WorkerState.FORCING_WIRELESS -> R.string.wadb_notification_forcing_wireless
            else -> null
        }
        val msg = if (msgId != null) context.getString(msgId) else null
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(context, msg, startMethod, forceNormal))
    }

    /**
     * Starts the server as uid 0, with a root manager or with adbd's own root switch.
     *
     * The root shell is tried first so a device with Magisk, KernelSU, Sui or a ROM root
     * manager keeps exactly the start it has today. When there is no root shell, a debuggable
     * build can still give adbd uid 0; the server is then started over USB and adbd is put back
     * to the shell user afterwards. A production build has neither path and says so.
     */
    private fun rootStart(
        context: Context,
        userInitiated: Boolean,
        lockedStart: Boolean,
        generation: Long,
        forceStart: Boolean
    ) {
        var lockedFailure = false
        rootScope.launch {
            if (!isCurrentStart(generation)) return@launch
            val root = ShizukuSettings.StartMethod.ROOT
            val resolved = if (lockedStart) root else StartMethodGuard.resolve(root)
            if (!isCurrentStart(generation)) return@launch
            // Reached before the unlock too, where a shell may not be ready at all: libsu is given
            // one by the root manager, and a refusal there is a start that cannot be made rather
            // than an exception out of a request nobody asked a question of.
            val shell = if (resolved == root) runCatching { Shell.getShell() }.getOrNull() else null
            // The shell prompt may outlive a stop or a replacement. Return to the UI
            // thread before checking ownership and handing the result to the starter.
            val dispatch = withContext(Dispatchers.Main) {
                if (!isCurrentStart(generation)) return@withContext false
                if (!forceStart && ShizukuStateMachine.update() == ShizukuStateMachine.State.RUNNING) {
                    StartStatusReporter.succeeded()
                    return@withContext false
                }
                if (forceStart && (resolved != root || shell?.isRoot == true)) WatchdogGuard.expectDeath()
                if (resolved != root) {
                    startResolved(context, resolved, userInitiated, lockedStart, generation)
                    return@withContext false
                }
                ShizukuSettings.setRunningStartMethod(root)
                true
            }
            // The user can stop or replace the request while the shell is being acquired.
            if (!dispatch || !isCurrentStart(generation)) return@launch
            if (shell?.isRoot == true) {
                var pid: Int? = null
                try {
                    ShizukuStateMachine.set(ShizukuStateMachine.State.STARTING)
                    endRootProbe(generation)
                    val deadline = SystemClock.elapsedRealtime() + ShizukuStateMachine.STARTING_GRACE_MS
                    BootTimeline.phase("root starter dispatch")
                    val result = Shell.cmd(Starter.internalCommand).exec()
                    check(result.isSuccess) { "Root starter failed" }
                    pid = result.out.firstNotNullOfOrNull {
                        it.substringAfter("shizuku_server pid is ", "").trim().toIntOrNull()
                    }
                    if (pid != null && probeGeneration.get() == generation) {
                        activeRootPid = generation to pid
                    }
                    val state = withTimeoutOrNull(deadline - SystemClock.elapsedRealtime()) {
                        ShizukuStateMachine.asFlow().first { it != ShizukuStateMachine.State.STARTING }
                    }
                    // STOPPING falls through to the pending stop below when this request was
                    // cancelled; a binder that still arrives is stopped on the RUNNING change.
                    if (state != ShizukuStateMachine.State.RUNNING &&
                        state != ShizukuStateMachine.State.STOPPING
                    ) {
                        error("Root service ended in $state")
                    }
                } catch (e: Exception) {
                    if (probeGeneration.get() != generation) return@launch
                    if (ShizukuStateMachine.get() == ShizukuStateMachine.State.STARTING) ShizukuStateMachine.markStartFailed()
                    if (isCurrentRequest(generation) && ShizukuStateMachine.isDead()) {
                        Diag.error(AppConstants.TAG, "Failed to start Shizuku with root", e)
                        StartStatusReporter.failed(context.getString(R.string.start_failed))
                    }
                }
                // The final ping in markStartFailed can itself discover the cancelled server.
                if (pid != null && cancelledGeneration == generation) withContext(Dispatchers.Main) {
                    if (probeGeneration.get() != generation) return@withContext
                    pendingRootStop = generation to pid
                    stopCancelledRoot(context.applicationContext)
                }
                return@launch
            }

            // A shell built while root was away is plain and is reused by libsu. Drop it before
            // asking adbd, for the same reason [EnvironmentUtils.isRooted] does.
            shell?.let { runCatching { it.close() } }
            if (!isCurrentStart(generation)) return@launch
            lockedFailure = lockedStart
            if (lockedFailure && joinedAfterUnlock) return@launch

            // The adbd route below is an ADB start, and it writes the debugging settings on the
            // way. Off means this start stops here, with the reason, rather than turning any of
            // them on.
            if (!ShizukuSettings.getAdbFallback()) {
                Diag.warn(AppConstants.TAG, "No root shell and the ADB fallback is off")
                StartStatusReporter.failed(
                    context.getString(R.string.start_failed_root_no_fallback)
                )
                ShizukuStateMachine.markStartFailed()
                return@launch
            }

            if (lockedStart) {
                Diag.warn(
                    AppConstants.TAG,
                    "No root shell before the unlock; the unlocked start can try adb root"
                )
                StartStatusReporter.failed(context.getString(R.string.start_failed_root_unavailable))
                ShizukuStateMachine.markStartFailed()
                return@launch
            }

            if (AdbRoot.isSupported()) {
                if (!isCurrentStart(generation)) return@launch
                Diag.info(AppConstants.TAG, "No root shell; starting adbd as root over USB")
                adbStart(
                    context,
                    userInitiated,
                    ShizukuSettings.StartMethod.USB,
                    lockedStart = false,
                    adbRoot = true,
                    generation = generation
                )
                return@launch
            }

            Diag.warn(AppConstants.TAG, "No root shell and adb root is not available")
            StartStatusReporter.failed(context.getString(R.string.start_failed_root_unavailable))
            ShizukuStateMachine.markStartFailed()
        }.invokeOnCompletion {
            if (endRootProbe(generation, lockedFailure)) {
                rootStart(context, userInitiated, false, generation, forceStart)
            }
        }
    }

    private fun showPermissionErrorNotification(
        context: Context,
        @ShizukuSettings.StartMethod startMethod: Int
    ) {

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createChannelCompat(
            CHANNEL_ID,
            context.getString(R.string.wadb_notification_title),
            NotificationManager.IMPORTANCE_LOW
        )

        val webpageIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/thedjchi/Shizuku/wiki#shizuku-isnt-starting-on-boot-for-me"))
        val pendingWebpageIntent = PendingIntent.getActivity(
            context, 0, webpageIntent, PendingIntent.FLAG_IMMUTABLE
        )

        // Name the method this start was using, like the other status notifications.
        val msg = context.getString(R.string.wadb_permission_error_notification_content) +
            " · " + context.getString(startMethodLabelRes(startMethod))

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_system_icon)
            .setContentTitle(context.getString(R.string.wadb_permission_error_notification_title))
            .setContentText(msg)
            .setSilent(true)
            .setContentIntent(pendingWebpageIntent)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .build()

        nm.notify(NOTIFICATION_ID, notification)
    }
}
