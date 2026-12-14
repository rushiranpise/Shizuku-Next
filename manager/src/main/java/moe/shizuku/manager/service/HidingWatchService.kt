package moe.shizuku.manager.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.ktx.isUserUnlockedCompat
import moe.shizuku.manager.manage.FirewallKey
import moe.shizuku.manager.manage.ForceDark
import moe.shizuku.manager.manage.Hiding
import moe.shizuku.manager.manage.HidingGrants
import moe.shizuku.manager.manage.RotationOverride
import moe.shizuku.manager.manage.Signal
import moe.shizuku.manager.receiver.HidingRestoreReceiver
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.service.HidingNotification.Change
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.createChannelCompat
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.PowerManager
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.manager.ktx.registerNotExportedReceiver

/**
 * The watch: while an app on one of the hiding lists is in front, the settings it objects to are
 * hidden, and they go back after the configured delay when it leaves.
 *
 * It carries force dark as well, because the question underneath is the same one. An app that
 * cannot see in the dark is an app whose switches have to be held while it is in front, and one
 * watch that asks what is in front beats two watches asking twice.
 *
 * This is the part that makes the lists worth having. A setting is the device's, so hiding one is
 * hiding it from everybody; what makes that liveable is doing it for exactly as long as the app
 * that cares is on screen, and that is a question only the foreground can answer.
 *
 * It runs in the foreground itself, which is not decoration: a process the platform is free to
 * kill between two polls would leave the device in its hidden state with nothing left to notice
 * that nobody is using the app any more. The ongoing notification is how the user can always see
 * that hiding is on, and it is where the way out is.
 *
 * Polling rather than listening, because there is nothing to listen to: no API for the foreground
 * app is available to the shell, and the usage-stats app op that would answer the same question
 * is one the platform refuses to change for adb. One filtered dumpsys is about twenty
 * milliseconds, which is what makes this affordable at this interval.
 */
class HidingWatchService : Service() {

    companion object {
        private const val TAG = AppConstants.TAG

        private const val POLL_MS = 1200L

        /** How often the state is looked at while hiding is paused and the other two are not. */
        private const val IDLE_MS = 1500L

        /**
         * The same when there is nothing else to do either. Resuming hiding, and every change to a
         * list, wakes the watch by itself, so this is only for a change that did not.
         */
        private const val PAUSED_MS = 60_000L

        /**
         * How often a dead server is asked for, at most.
         *
         * Long enough that a start which cannot work yet is not asked for every second, short
         * enough that the transport coming back is noticed while the user is still holding the
         * phone.
         */
        private const val START_RETRY_MS = 20_000L

        /**
         * Called after a list changes: starts the watch when anything is on a list and stops it,
         * putting everything back, when nothing is.
         *
         * Runs shell commands, so it does not belong on the main thread.
         */
        fun refresh(context: Context) {
            val intent = Intent(context, HidingWatchService::class.java)
            if (!isArmed()) {
                // No feature has an app left to act for, so nothing has a reason to stay
                // hidden, forced dark or rotation-locked - and nothing for a watch to watch.
                Hiding.restoreAll()
                ForceDark.restore()
                RotationOverride.restore()
                runCatching { context.stopService(intent) }
                return
            }

            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Diag.warn(TAG, "could not start the hiding watch", it) }
        }

        /**
         * Whether any of the three features the watch holds has something to do: a hiding list,
         * force dark, or a forced rotation. The one rule for whether a watch should be running,
         * used by [refresh], by the watch itself, and by the starts at boot and unlock - which
         * used to leave rotation out, so a rotation-only setup did nothing after a reboot.
         */
        fun isArmed(): Boolean =
            Hiding.hasWorkToDo() || ForceDark.hasWorkToDo() || RotationOverride.hasForceWork()

        /**
         * Starts the watch when something is armed, off the calling thread.
         *
         * Not before the first unlock: like the watchdog, this service is not direct-boot aware,
         * so a process woken by the locked-boot broadcast cannot start it - the platform does not
         * find it, and nothing came back to try again. Hiding then stayed off after every reboot
         * until the app was opened. The unlock and BOOT_COMPLETED call this again for that reason.
         */
        fun startIfArmed(context: Context, reason: String) {
            if (!context.isUserUnlockedCompat() || !isArmed()) return
            val app = context.applicationContext
            thread(name = "hiding-watch-start") {
                Diag.info(TAG, "starting the hiding watch: $reason")
                refresh(app)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, HidingWatchService::class.java)) }
        }

        /**
         * Whether hiding is live right now.
         *
         * The home screen says so, because the consequence is not obvious from the lists
         * themselves: while an app on one of them is open, Shizuku is expected to fall over and
         * come back, and somebody watching the status card deserves to have been told.
         */
        @JvmStatic
        fun isRunning(): Boolean = running.get()

        /**
         * The app a list is hiding for right now, or null.
         *
         * Read from outside this service because the rest of the app has to be told about it:
         * a start cannot work while the debugging toggle is being held off, and the attempt does
         * not merely fail - it writes the toggle back on, undoing the hide it could not use.
         */
        @JvmStatic
        fun holdingFor(): String? = holding.get() ?: Hiding.pendingOpening()

        /**
         * Whether hiding is holding a toggle off, and a restart attempt would therefore fight it.
         *
         * The hold a hide-then-open takes counts too. A restart hides from the launch activity,
         * not from a pass of this watch, so between that hide and the next pass [holding] is
         * still empty - and the watchdog, seeing the server die with nothing held, started it
         * again, writing the debugging toggle back on under the app being hidden from.
         *
         * Not tied to the watch running: [holding] is emptied when the watch goes away, and the
         * opening hold is live only while a hide-then-open is under way, whoever took it.
         */
        @JvmStatic
        fun holding(): Boolean = holdingFor() != null

        private val holding = AtomicReference<String?>(null)

        private val running = AtomicBoolean(false)

        /**
         * Held while a watch that stopped puts things back, and passed by the next one before its
         * first pass: whichever is in charge changes between the two and not in the middle.
         */
        private val handOver = Any()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watching: Job? = null

    /** Ends a wait between two passes: a list changed, or the screen came on. */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var screenInteractive = true

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> screenInteractive = false
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenInteractive = true
                    wake.trySend(Unit)
                }
            }
        }
    }

    /** Both belong to the main thread, as [show] does. */
    private var foregroundChannel: HidingChannel? = null
    private var shown: HidingNotification? = null

    /** When a start was last asked for, so a server that cannot come back is not nagged. */
    private var lastStartAttempt = 0L

    /**
     * What was hidden at the last pass that differed, so the log says the story once.
     *
     * Written because of the one thing this feature cannot be watched through: hiding a
     * transport turns off adb, which is the cable every log reader is holding. The hidden
     * window is therefore invisible while it lasts, and logcat is the only record that survives
     * it. A line per change rather than per pass, so a session is a handful of lines and not one
     * every second.
     */
    private var lastLoggedState: String? = null

    /**
     * The app this watch has already restarted, so one launch is restarted once.
     *
     * Not a cooldown: the relaunched app comes straight back to the front without the watch ever
     * seeing it leave, so a timer would only make the second kill later rather than absent. It is
     * cleared once another app is in front, which is when the user has left the app - and not
     * when nothing is hidden, because a hide that failed leaves the app open with nothing hidden,
     * and that cleared it and had the app force-stopped again on every pass.
     * See [Hiding.restartMarkerAfter].
     */
    private var restartedFor: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running.set(true)
        createChannels()
        screenInteractive = getSystemService(PowerManager::class.java)?.isInteractive ?: true
        registerNotExportedReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
        )

        // Asked for once, quietly, the first time the watch runs. Both are shell commands, so
        // there is no dialog to show and nothing for the user to decide: a list was switched on,
        // and without these two it cannot see the foreground without the shell.
        scope.launch { HidingGrants.ensureQuietly() }

        // Posted before the first pass, because a foreground service that has not posted its
        // notification yet is one the platform will kill.
        showCurrent()

        watching = scope.launch { watch() }
    }

    /** Goes to the foreground with what is true now, which every start of the service owes. */
    private fun showCurrent() {
        val current = notification(
            hidingFor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) holdingFor() else null,
            paused = Hiding.isPaused(),
            forcingDark = ForceDark.isApplied()
        )
        show(current, starting = true)
    }

    /**
     * Sticky, because the watch is the only thing that knows the settings are hidden.
     *
     * A process the platform kills for memory leaves the device lying about itself, and a watch
     * that did not come back would leave it that way until somebody opened this app. Sticky is
     * the platform asking for it to be started again, which is exactly what is wanted here.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        showCurrent()
        if (watching?.isActive != true) {
            watching = scope.launch { watch() }
        }
        wake.trySend(Unit)
        return START_STICKY
    }

    override fun onDestroy() {
        running.set(false)
        watching?.cancel()
        holding.set(null)
        runCatching { unregisterReceiver(screenReceiver) }
        // The display lock is device-wide, so a watch that goes away must put it back. If the
        // shell is already gone, restore keeps its saved base and the next watch tries again.
        // Off the main thread, because each of these runs shell commands and the first also waits
        // for a pass that is under way. A watch that has been started meanwhile looks after all
        // three itself, and must not have them put back under it.
        thread(name = "hiding-watch-restore") {
            synchronized(handOver) {
                if (running.get()) return@synchronized
                runCatching { Hiding.finishWatch() }
                runCatching { RotationOverride.restore() }
                runCatching { ForceDark.restore() }
            }
        }
        scope.cancel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && foregroundChannel != null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        super.onDestroy()
    }

    private suspend fun watch() {
        var paused = false
        // Nothing is done in here: it waits for a watch before this one to finish putting back.
        synchronized(handOver) { }

        while (scope.isActive) {
            if (!isArmed()) {
                holding.set(null)
                Hiding.restoreAll()
                ForceDark.restore()
                RotationOverride.restore()
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    notify(notification(hidingFor = null, paused = false))
                }
                stopSelf()
                return
            }

            // Nobody is using any app, so nothing changes until the screen is back. Except that
            // a wait to put settings back goes on: it ends by the clock and not by an app.
            if (!screenInteractive && !Hiding.waitingToRestore()) {
                wake.receive()
                continue
            }

            // Nothing can see the foreground, so nothing can know the app that made this
            // necessary is still open - and a device left hidden by a watch that stopped
            // watching is worse than not hiding at all. Everything goes back and it stands down.
            //
            // Only reached without usage access: with it, the platform answers this question
            // whether or not Shizuku is running, which is what lets a list hide the very
            // transport Shizuku is using.
            if (!Hiding.canWatch()) {
                Hiding.restoreAll()
                ForceDark.restore()
                RotationOverride.restore()
                notify(notification(hidingFor = null, paused = false, unavailable = true))
                stopSelf()
                return
            }

            // Rotation and force dark are rules of their own, and keep to them whether or not
            // hiding is paused. Both need the same answer about the app in front, so it is asked
            // once here rather than twice.
            // Rotation and force dark accept the cached fallback. It cannot justify a wait.
            //
            // Not asked at all while hiding is paused and neither of them has work: the question
            // costs a shell command, and nobody is left to use the answer.
            val idle = Hiding.isPaused() &&
                !RotationOverride.hasForceWork() && !ForceDark.hasWorkToDo()
            var observed = true
            val foreground = if (idle) null else runCatching {
                Hiding.foregroundPackage { cached ->
                    observed = false
                    cached
                }
            }
                .onFailure { Diag.warn(TAG, "the foreground read failed", it) }
                .getOrNull()

            // One answer about the user for both rules: the app in front may be a work copy.
            val foregroundUser = Hiding.foregroundUser()

            runCatching {
                if (RotationOverride.hasForceWork()) {
                    RotationOverride.applyFor(foreground, foregroundUser)
                } else {
                    RotationOverride.restore()
                }
            }.onFailure { Diag.warn(TAG, "the rotation pass failed", it) }

            runCatching {
                if (ForceDark.hasWorkToDo()) ForceDark.applyFor(foreground, foregroundUser)
                else ForceDark.restore()
            }.onFailure { Diag.warn(TAG, "the force dark pass failed", it) }

            if (Hiding.isPaused()) {
                // Restored once on the way in, not once a second: hiding is suspended, so there
                // is nothing to look at until somebody resumes it.
                if (!paused) {
                    holding.set(null)
                    Hiding.restoreAll()
                    notify(notification(hidingFor = null, paused = true))
                    paused = true
                }
                pause(if (idle) PAUSED_MS else IDLE_MS)
                continue
            }

            paused = false

            // A listed app that has just come to the front started before any of this, so it
            // has read the settings it objects to. Only a new process can read the hidden ones,
            // which is what the restart is for.
            //
            // Asked before this pass hides anything, not after: hiding the transport Shizuku runs
            // on kills the shell, and a restart asked for after that found no shell and never
            // happened. The restart hides and reopens on its own (see [Hiding.restartForLaunch]),
            // so this pass stops there and the next one finds the app held.
            //
            // Use the same observation for the delay and the restart, including the profile.
            val foregroundKey = foreground?.takeIf { observed }?.let { FirewallKey.of(foregroundUser, it) }
            var attempted = false
            val hidingFor = synchronized(Hiding) {
                // Do not start another wait or publish an old hold after onDestroy has cleared it.
                if (watching?.isCancelled == true) return
                runCatching {
                    Hiding.reconcile(foregroundKey) { key ->
                        if (key == restartedFor || !Hiding.isRestartOnOpenEnabled() ||
                            !Hiding.shellAvailable()
                        ) return@reconcile false

                        // Remember failed attempts too, so the next poll cannot retry over an open app.
                        restartedFor = key
                        attempted = true
                        if (runCatching { Hiding.restartForLaunch(key) }.getOrDefault(false)) {
                            Diag.info(TAG, "restarted $key so it reads the hidden settings")
                        }
                        true
                    }
                }.onFailure {
                    Diag.warn(TAG, "the hiding pass failed", it)
                    Hiding.finishWatch()
                }.getOrNull().also { holding.set(it) }
            }
            if (attempted) {
                pause(POLL_MS)
                continue
            }

            // The delay now covers a short return, even when the user switched to this manager.
            restartedFor = if (Hiding.waitingToRestore()) null
            else Hiding.restartMarkerAfter(restartedFor, foregroundKey, packageName)
            // A close ends the app's session even while it is still named in front, so the
            // marker goes; the close itself, kept by [Hiding.mayActFor], keeps the app from
            // being restarted until it is opened again.
            Hiding.takeUserClose()?.let { closed ->
                if (restartedFor == closed.first) restartedFor = null
            }

            notify(notification(hidingFor, paused = false, forcingDark = ForceDark.isApplied()))
            logState(hidingFor)
            askForTheServerBack(hidingFor)
            pause(POLL_MS)
        }
    }

    private suspend fun pause(millis: Long) {
        withTimeoutOrNull(millis) { wake.receive() }
    }

    /**
     * Says what is hidden, once per change.
     *
     * Deliberately one line per change and not per pass: this runs every 1.2 seconds, and a log
     * that has to be read through a window of a few minutes is worth nothing if it is a hundred
     * lines of the same thing.
     */
    private fun logState(hidingFor: String?) {
        val state = Signal.entries.joinToString(" ") { signal ->
            when {
                !Hiding.isSignalEnabled(signal) -> "${signal.name}=off"
                Hiding.appsFor(signal).isEmpty() -> "${signal.name}=off-list"
                Hiding.isHidden(signal, Hiding.foregroundUser()) -> "${signal.name}=HIDDEN"
                else -> "${signal.name}=visible"
            }
        }
        if (state == lastLoggedState) return
        lastLoggedState = state
        Diag.info(TAG, "hiding for ${hidingFor ?: "nothing"} | $state")
    }

    /**
     * The one piece of the server's own recovery this watch has to add.
     *
     * A list that hides the transport Shizuku is running on kills the server every time the
     * target app is opened. That part is not avoidable - the setting being hidden is the
     * connection - and the watchdog does notice and arm a retry. What it then waits for is
     * `ACTION_USER_PRESENT`: a screen unlock, which does not come, because nobody locks a phone
     * they are holding. Measured on the device: the server stayed down after the transport had
     * been put back, and the only line about it was "leaving the retry armed".
     *
     * This service is the one thing that knows the moment the target app is closed, which is the
     * moment the transport is back and a start can work. So it asks.
     */
    private fun askForTheServerBack(hidingFor: String?) {
        if (hidingFor != null) return
        if (Hiding.shellAvailable()) return
        // Never against a stop the user asked for: the starter clears that flag itself, so
        // asking would quietly turn their stop into a start.
        if (ShizukuSettings.getManuallyStopped()) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastStartAttempt < START_RETRY_MS) return
        lastStartAttempt = now

        Diag.info(TAG, "nothing is hidden and the server is down: asking for a start")
        runCatching { ShizukuReceiverStarter.start(applicationContext, forceStart = true, reason = "hiding-watch") }
            .onFailure { Diag.warn(TAG, "asking for a start failed", it) }
    }

    // Serialize updates with onCreate and onDestroy so a cancelled pass cannot post after stop.
    private suspend fun notify(state: HidingNotification) = withContext(Dispatchers.Main.immediate) {
        runCatching { show(state) }
            .onFailure { Diag.warn(TAG, "could not update the hiding notification", it) }
    }

    /**
     * Posts [state], unless it is what is already there: a pass runs every second, and posting the
     * same notification each time is work for the whole system. [starting] posts it regardless,
     * because a start has to be answered by going to the foreground.
     */
    private fun show(state: HidingNotification, starting: Boolean = false) {
        if (!starting && state == shown) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = state.channel
        val notification = buildNotification(state)

        val change = state.changeFrom(foregroundChannel).let {
            when {
                it != Change.UPDATE -> it
                starting -> Change.FOREGROUND
                // Android 7 has one ID for everything, and the notice would go with the service.
                state.unavailable -> Change.DETACH
                else -> it
            }
        }
        when (change) {
            Change.FOREGROUND -> {
                ServiceCompat.startForeground(
                    this, channel.notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
                foregroundChannel = channel
                // Also clear a previous run's Start again notice when starting idle.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val old = if (channel == HidingChannel.IDLE) HidingChannel.HIDING else HidingChannel.IDLE
                    manager?.cancel(old.notificationId)
                }
            }
            Change.UPDATE -> manager?.notify(channel.notificationId, notification)
            Change.DETACH, Change.REMOVE -> {
                // The Start again action must outlive stopSelf. Detach its ID if the service
                // already owns it, otherwise remove just the idle foreground notification.
                stopForeground(if (change == Change.DETACH) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE)
                foregroundChannel = null
                manager?.notify(channel.notificationId, notification)
            }
        }
        shown = state
    }

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createChannelCompat(
            HidingChannel.HIDING.id,
            getString(R.string.hiding_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
            showBadge = false
        )
        manager.createChannelCompat(
            HidingChannel.IDLE.id,
            getString(R.string.hiding_notification_idle_channel),
            NotificationManager.IMPORTANCE_LOW,
            showBadge = false
        )
    }

    private fun notification(
        hidingFor: String?,
        paused: Boolean,
        unavailable: Boolean = false,
        forcingDark: Boolean = false
    ) = HidingNotification(
        sdk = Build.VERSION.SDK_INT,
        hidingFor = hidingFor,
        paused = paused,
        unavailable = unavailable,
        hiding = Hiding.isActive(),
        rotatingFor = RotationOverride.applied()?.packageName,
        rotationWaiting = RotationOverride.hasForceWork(),
        forcingDark = forcingDark,
        darkWaiting = ForceDark.hasWorkToDo()
    )

    private fun buildNotification(state: HidingNotification): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, state.channel.id)
            .setSmallIcon(R.drawable.ic_system_icon)
            .setContentIntent(open)
            .setOngoing(true)

        if (state.unavailable) {
            builder
                .setContentTitle(getString(R.string.hiding_notification_stopped_title))
                .setContentText(getString(R.string.hiding_notification_stopped_text))
                .setOngoing(false)
                // A way back that does not need the lists to be touched again: the reason it
                // stopped was Shizuku, and Shizuku being back is the reason to start again.
                .addAction(
                    0,
                    getString(R.string.hiding_start_again),
                    broadcast(Hiding.ACTION_RESUME_HIDING, 1)
                )
            return builder.build()
        }

        if (state.paused) {
            builder
                .setContentTitle(getString(R.string.hiding_notification_paused_title))
                .setContentText(getString(R.string.hiding_notification_paused_text))
                .addAction(
                    0,
                    getString(R.string.hiding_resume),
                    broadcast(Hiding.ACTION_RESUME_HIDING, 1)
                )
            return builder.build()
        }

        // Two states and two sentences, because they are not the same news: a notification that
        // says the settings are hidden while they are not would have the user looking for a
        // problem that is not there.
        if (state.hidingFor == null) {
            // Three features, one notification, because it is the same fact either way: something
            // is being held for an app that is open, and this is how the user gets it back. Which
            // of the three is being said, though, and not assumed: the service is up whenever any
            // of their lists has an app on it, whether or not one of those apps is in front.
            val title = when {
                state.showHidingWatch -> R.string.hiding_notification_idle_title
                state.rotatingFor != null -> R.string.rotation_notification_title
                state.showRotationWatch -> R.string.rotation_notification_watching_title
                else -> R.string.force_dark_notification_title
            }
            val text = when {
                state.showHidingWatch -> getString(R.string.hiding_notification_watching)
                state.rotatingFor != null -> getString(
                    R.string.rotation_notification_text,
                    state.rotatingFor
                )
                state.showRotationWatch -> getString(R.string.rotation_notification_watching)
                state.forcingDark -> getString(R.string.force_dark_notification_text)
                else -> getString(R.string.force_dark_notification_watching)
            }
            builder
                .setContentTitle(getString(title))
                .setContentText(text)
            return builder.build()
        }

        builder
            .setContentTitle(getString(R.string.hiding_notification_title))
            .setContentText(getString(R.string.hiding_notification_text))
            .addAction(
                0,
                getString(R.string.hiding_restore),
                broadcast(Hiding.ACTION_RESTORE_HIDING, 0)
            )

        return builder.build()
    }

    private fun broadcast(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            this,
            requestCode,
            Intent(this, HidingRestoreReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

}
