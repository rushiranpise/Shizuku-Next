package moe.shizuku.manager.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.ktx.isUserUnlockedCompat
import moe.shizuku.manager.ktx.registerNotExportedReceiver
import moe.shizuku.manager.manage.RingerLock
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.createChannelCompat
import rikka.shizuku.Shizuku

/**
 * Holds the ringer mode while the keyguard is up.
 *
 * A foreground service, because the thing it watches has no broadcast that says "still locked"
 * and because the watch has to outlive the screen going off. The notification is the price of
 * that, and the way to the switch that stops it.
 *
 * The mode to hold is the last one seen before the keyguard came up. It is written down, so a
 * process the platform kills while locked comes back holding the same one rather than whatever
 * was set in the meantime.
 */
class RingerLockService : Service() {

    companion object {
        private const val TAG = AppConstants.TAG
        private const val CHANNEL_ID = "ringer_lock"
        private const val NOTIFICATION_ID = 1453

        private const val RETRY_BASE_MS = 1_000L
        private const val RETRY_MAX_MS = 30_000L
        private const val LOCK_DELAY_CHECK_MS = 5_000L

        private val running = AtomicBoolean(false)

        fun isRunning(): Boolean = running.get()

        /** Starts the watch when the feature is on, or stops it and clears the held mode. */
        fun refresh(context: Context) {
            val intent = Intent(context, RingerLockService::class.java)
            if (!RingerLock.hasWorkToDo()) {
                ShizukuSettings.setRingerLockMode(RingerLock.NO_MODE)
                runCatching { context.stopService(intent) }
                return
            }
            if (!context.isUserUnlockedCompat()) return

            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Diag.warn(TAG, "could not start the sound lock", it) }
        }

        /**
         * Starts the watch after a boot or an unlock, when it was armed before either.
         *
         * Not before the first unlock: the service is not direct-boot aware, and its watch has
         * nothing to do until the keyguard can be read.
         */
        fun startIfEnabled(context: Context, reason: String) {
            if (!RingerLock.hasWorkToDo() || !context.isUserUnlockedCompat()) return
            Diag.info(TAG, "starting the sound lock: $reason")
            refresh(context)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watching: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var pendingLockRecheck = false

    /** The mode the notification currently describes, so it is not posted on every pass. */
    @Volatile
    private var shownMode = RingerLock.NO_MODE

    /** The server being back is the moment a mode that could not be set can be. */
    private val binderReceived = Shizuku.OnBinderReceivedListener { wake.trySend(Unit) }

    private val eventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                pendingLockRecheck = true
            }
            wake.trySend(Unit)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running.set(true)
        channel()

        registerNotExportedReceiver(
            eventReceiver,
            IntentFilter().apply {
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
        )

        ensureForeground()
        Shizuku.addBinderReceivedListener(binderReceived)

        watching = scope.launch { watch() }
    }

    private fun ensureForeground() {
        // Posted before the first pass: a foreground service without its notification is one the
        // platform is free to kill.
        // The mode already shown, if there is one: this also runs for every later start, and the
        // watch only posts a mode that differs from the one it believes is up.
        val notification = notification(shownMode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    /**
     * Sticky, because a process the platform reclaims must come back to a lock that is still up.
     * The mode to hold is in preferences, so the restarted watch enforces the same one.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForeground()
        if (watching?.isActive != true) {
            watching = scope.launch { watch() }
        }
        wake.trySend(Unit)
        return START_STICKY
    }

    override fun onDestroy() {
        running.set(false)
        runCatching { unregisterReceiver(eventReceiver) }
        Shizuku.removeBinderReceivedListener(binderReceived)
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun watch() {
        var held = ShizukuSettings.getRingerLockMode()
        var lastUnlocked = RingerLock.currentMode(this)
        var retryDelayMs = RETRY_BASE_MS

        while (scope.isActive) {
            if (!RingerLock.hasWorkToDo()) {
                ShizukuSettings.setRingerLockMode(RingerLock.NO_MODE)
                stopSelf()
                return
            }

            val locked = RingerLock.locked(this)
            val current = RingerLock.currentMode(this)
            var nextWakeTimeoutMs: Long? = null

            if (!locked) {
                lastUnlocked = current
                retryDelayMs = RETRY_BASE_MS
                if (held != RingerLock.NO_MODE) {
                    ShizukuSettings.setRingerLockMode(RingerLock.NO_MODE)
                    held = RingerLock.NO_MODE
                }
                notify(RingerLock.NO_MODE)
                // If ACTION_SCREEN_OFF just fired before the keyguard timeout engaged, do one
                // delayed check rather than polling continuously while unlocked or asleep.
                if (pendingLockRecheck) {
                    pendingLockRecheck = false
                    nextWakeTimeoutMs = LOCK_DELAY_CHECK_MS
                }
            } else {
                pendingLockRecheck = false
                if (held == RingerLock.NO_MODE) {
                    // The mode saved at the lock, or the last one seen before it if the watch was
                    // started while the keyguard was already up.
                    held = ShizukuSettings.getRingerLockMode()
                        .takeIf { it != RingerLock.NO_MODE }
                        ?: lastUnlocked
                    ShizukuSettings.setRingerLockMode(held)
                }
                notify(held)

                if (current != RingerLock.NO_MODE && current != held) {
                    Diag.info(
                        TAG,
                        "ringer mode changed to ${RingerLock.modeName(current)} while locked; " +
                            "putting it back to ${RingerLock.modeName(held)}"
                    )
                    if (RingerLock.setMode(held)) {
                        retryDelayMs = RETRY_BASE_MS
                    } else if (!Shizuku.pingBinder()) {
                        // Nothing can set it without the server, and asking again does not bring
                        // one: the listener says when there is one.
                        Diag.warn(TAG, "could not put the ringer mode back: Shizuku is not running")
                        retryDelayMs = RETRY_BASE_MS
                    } else {
                        Diag.warn(TAG, "could not put the ringer mode back; backing off ${retryDelayMs}ms")
                        nextWakeTimeoutMs = retryDelayMs
                        retryDelayMs = (retryDelayMs * 2).coerceAtMost(RETRY_MAX_MS)
                    }
                } else {
                    retryDelayMs = RETRY_BASE_MS
                }
            }

            if (nextWakeTimeoutMs != null) {
                withTimeoutOrNull(nextWakeTimeoutMs) { wake.receive() }
            } else {
                wake.receive()
            }
        }
    }

    private fun channel() {
        getSystemService(NotificationManager::class.java).createChannelCompat(
            CHANNEL_ID,
            getString(R.string.ringer_lock_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
            showBadge = false
        )
    }

    private fun notify(mode: Int) {
        if (mode == shownMode) return
        shownMode = mode
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, notification(mode))
        }
    }

    private fun notification(mode: Int): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val text = if (mode == RingerLock.NO_MODE) {
            getString(R.string.ringer_lock_notification_watching)
        } else {
            getString(R.string.ringer_lock_notification_text, modeLabel(mode))
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_system_icon)
            .setContentTitle(getString(R.string.ringer_lock_notification_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun modeLabel(mode: Int): String = getString(
        when (mode) {
            android.media.AudioManager.RINGER_MODE_NORMAL -> R.string.ringer_lock_mode_normal
            android.media.AudioManager.RINGER_MODE_VIBRATE -> R.string.ringer_lock_mode_vibrate
            else -> R.string.ringer_lock_mode_silent
        }
    )
}
