package moe.shizuku.manager.accessibility

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.ktx.registerNotExportedReceiver
import moe.shizuku.manager.utils.createChannelCompat

/**
 * Keeps pinned accessibility services switched on.
 *
 * Android, and battery savers in particular, can drop a service out of the enabled list without
 * asking. A service that was locked is put back the next time this looks, which is why the
 * notification is ongoing: while it is up, the user can see that something is being held on.
 *
 * Three triggers rather than a poll alone. The content observer catches a change as it happens,
 * the screen-on broadcast catches the moment a service is most likely to have been killed in the
 * background, and the minute heartbeat catches changes that produce neither while the screen is
 * on. The check itself is one preference read and one secure-settings read, and writes only when
 * something is missing.
 */
class AccessibilityKeepAliveService : Service() {

    companion object {
        private const val TAG = "AccessibilityKeepAlive"
        private const val CHANNEL_ID = "accessibility"
        private const val NOTIFICATION_ID = 1457
        private const val CHECK_MS = 60_000L
        private const val MIN_GAP_MS = 3_000L

        /** The longest gap between checks, for a service that something keeps taking out again. */
        private const val MAX_GAP_MS = 10 * 60_000L

        /** Starts the daemon when there is something to keep on, and stops it when there is not. */
        fun refresh(context: Context) {
            val intent = Intent(context, AccessibilityKeepAliveService::class.java)
            if (!AccessibilityKeepAlive.isEnabled(context) ||
                AccessibilityKeepAlive.pinned(context).isEmpty()
            ) {
                runCatching { context.stopService(intent) }
                return
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Log.w(TAG, "Could not start the accessibility keep-alive", it) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, AccessibilityKeepAliveService::class.java)) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var heartbeat: Job? = null
    private var observer: ContentObserver? = null

    /** Guards the three below: checks are asked for from several threads. */
    private val checkLock = Any()
    private var lastCheck = -MAX_GAP_MS
    private var gapMs = MIN_GAP_MS
    private var postponed: Job? = null

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> heartbeat?.cancel()
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    // Somebody is here, so a service that was given up on for a while is tried.
                    resetGap()
                    schedule(1_500L)
                    startHeartbeat()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        channel()
        startAsForeground()

        observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                schedule(500L)
            }
        }
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            observer!!
        )

        registerNotExportedReceiver(
            screen,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
        )

        schedule(0L)
        startHeartbeat()
    }

    /** Runs while the screen is on; a change made while it is off still reaches the observer. */
    private fun startHeartbeat() {
        if (heartbeat?.isActive == true) return
        if (getSystemService(PowerManager::class.java)?.isInteractive == false) return
        heartbeat = scope.launch {
            while (isActive) {
                delay(CHECK_MS)
                check()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every startForegroundService has to be answered, not only the one that created this.
        startAsForeground()
        startHeartbeat()
        // The list of pinned services may be what changed.
        resetGap()
        schedule(0L)
        return START_STICKY
    }

    override fun onDestroy() {
        observer?.let { contentResolver.unregisterContentObserver(it) }
        observer = null
        runCatching { unregisterReceiver(screen) }
        heartbeat?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Back to checking often. A check put off for the longer gap goes, as the next asks for its own. */
    private fun resetGap() = synchronized(checkLock) {
        gapMs = MIN_GAP_MS
        postponed?.cancel()
        postponed = null
    }

    private fun schedule(delayMs: Long) {
        scope.launch {
            if (delayMs > 0) delay(delayMs)
            check()
        }
    }

    private fun check() {
        // A restore writes the list, which notifies the observer, which would check again. A few
        // seconds apart is enough for that second look to see the list already repaired. A look
        // asked for too early is made when the gap is over, not dropped: it can be the change.
        synchronized(checkLock) {
            val now = SystemClock.elapsedRealtime()
            val wait = lastCheck + gapMs - now
            if (wait > 0) {
                if (postponed == null) {
                    postponed = scope.launch {
                        delay(wait)
                        synchronized(checkLock) {
                            // Cancelled means another may be on record in its place.
                            ensureActive()
                            postponed = null
                        }
                        check()
                    }
                }
                return
            }
            lastCheck = now
        }

        if (!AccessibilityKeepAlive.isEnabled(this) ||
            AccessibilityKeepAlive.pinned(this).isEmpty()
        ) {
            stopSelf()
            return
        }

        val restored = runCatching { AccessibilitySettings.restoreMissing(this) }
            .onFailure { Log.w(TAG, "Accessibility check failed", it) }
            .getOrDefault(false)
        // Taken out again as soon as it is put back, something on the device does not want it
        // there, and writing it every few seconds changes nothing but the battery.
        synchronized(checkLock) {
            gapMs = if (restored) (gapMs * 2).coerceAtMost(MAX_GAP_MS) else MIN_GAP_MS
        }
        if (restored) Log.i(TAG, "Restored a pinned accessibility service")
    }

    private fun channel() {
        getSystemService(NotificationManager::class.java).createChannelCompat(
            CHANNEL_ID,
            getString(R.string.accessibility_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
            showBadge = false
        )
    }

    private fun startAsForeground() {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_system_icon)
            .setContentTitle(getString(R.string.accessibility_notification_title))
            .setContentText(getString(R.string.accessibility_notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}
