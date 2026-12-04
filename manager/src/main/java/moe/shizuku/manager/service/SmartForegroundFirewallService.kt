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
import android.os.IBinder
import java.io.IOException
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.FirewallChain
import moe.shizuku.manager.manage.SmartForegroundFirewall
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.createChannelCompat
import rikka.shizuku.Shizuku

/** Watches only while the user has requested Smart Foreground. Never starts Shizuku. */
class SmartForegroundFirewallService : Service() {

    enum class Status { OFF, STARTING, WATCHING, UNAVAILABLE, RESTORING }

    companion object {
        private const val CHANNEL_ID = "smart_foreground_firewall"
        private const val NOTIFICATION_ID = 1455
        private const val STOP = "moe.shizuku.manager.action.STOP_SMART_FOREGROUND_FIREWALL"
        private const val POLL_MS = 1000L

        private val mutableStatus = MutableStateFlow(Status.OFF)
        val status = mutableStatus.asStateFlow()

        fun start(context: Context): Boolean {
            if (!FirewallChain.canReadRule()) return false
            mutableStatus.value = Status.STARTING
            return runCatching {
                ContextCompat.startForegroundService(
                    context, Intent(context, SmartForegroundFirewallService::class.java)
                )
            }.onFailure { mutableStatus.value = Status.OFF }.isSuccess
        }

        fun stop(context: Context): Boolean = runCatching {
            context.startService(Intent(context, SmartForegroundFirewallService::class.java).setAction(STOP))
        }.isSuccess
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var lastStartId = 0

    @Volatile
    private var requested = false
    private val binderDead = Shizuku.OnBinderDeadListener {
        requested = false
        wake.trySend(Unit)
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            wake.trySend(Unit)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createChannelCompat(
            CHANNEL_ID, getString(R.string.firewall_smart_title),
            NotificationManager.IMPORTANCE_LOW, showBadge = false
        )
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(Status.STARTING),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        )
        Shizuku.addBinderDeadListener(binderDead)
        ContextCompat.registerReceiver(
            this, screen, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }, ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val firstStart = lastStartId == 0
        lastStartId = startId
        // A sticky restart restores the last block and ends the session.
        requested = intent != null && intent.action != STOP && Shizuku.pingBinder()
        if (firstStart) scope.launch { watch() }
        wake.trySend(Unit)
        return START_STICKY
    }

    override fun onDestroy() {
        requested = false
        scope.cancel()
        Shizuku.removeBinderDeadListener(binderDead)
        unregisterReceiver(screen)
        mutableStatus.value = Status.OFF
        super.onDestroy()
    }

    private suspend fun watch() {
        var recovered = false
        while (scope.isActive) {
            val startId = lastStartId
            val status = withContext(Dispatchers.IO) {
                try {
                    val context = this@SmartForegroundFirewallService
                    if (!recovered || !requested) {
                        recovered = SmartForegroundFirewall.restoreBlock(context)
                        if (!recovered) return@withContext Status.RESTORING
                        if (!requested) return@withContext Status.OFF
                    }
                    when (SmartForegroundFirewall.reconcile(context) { requested }) {
                        SmartForegroundFirewall.Pass.WATCHING -> Status.WATCHING
                        SmartForegroundFirewall.Pass.UNAVAILABLE -> Status.UNAVAILABLE
                        SmartForegroundFirewall.Pass.RESTORING -> Status.RESTORING
                    }
                } catch (e: IOException) {
                    Diag.warn("SmartForeground", "Could not read the firewall recovery record", e)
                    Status.RESTORING
                }
            }
            if (startId != lastStartId) continue
            if (status == Status.OFF) {
                stopSelfResult(startId)
                return
            }
            if (status != mutableStatus.value) {
                mutableStatus.value = status
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID, notification(status)
                )
            }
            withTimeoutOrNull(POLL_MS) { wake.receive() }
        }
    }

    private fun notification(status: Status): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, SmartForegroundFirewallService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val message = when (status) {
            Status.RESTORING -> R.string.firewall_smart_restoring
            Status.UNAVAILABLE -> R.string.firewall_smart_unavailable
            else -> R.string.firewall_smart_running
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_firewall)
            .setContentTitle(getString(R.string.firewall_smart_title))
            .setContentText(getString(message))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, getString(R.string.firewall_smart_stop), stop)
            .build()
    }
}
