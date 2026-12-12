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
import moe.shizuku.manager.ktx.registerNotExportedReceiver
import moe.shizuku.manager.manage.FirewallChain
import moe.shizuku.manager.manage.FirewallMode
import moe.shizuku.manager.manage.SmartForegroundFirewall
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.createChannelCompat
import rikka.shizuku.Shizuku

/** Applies dynamic firewall policies only during a user-started session. Never starts Shizuku. */
class SmartForegroundFirewallService : Service() {

    enum class Status { OFF, STARTING, WATCHING, UNAVAILABLE, RESTORING }

    companion object {
        private const val CHANNEL_ID = "smart_foreground_firewall"
        private const val NOTIFICATION_ID = 1455
        private const val MODE = "firewall_mode"
        private const val POLL_MS = 1000L

        /** While the screen is on and locked: the unlock is announced, this is for one that is not. */
        private const val LOCKED_POLL_MS = 5000L

        private val mutableStatus = MutableStateFlow(Status.OFF)
        val status = mutableStatus.asStateFlow()
        private val mutableMode = MutableStateFlow(FirewallMode.DEFAULT)
        val mode = mutableMode.asStateFlow()

        fun selectMode(context: Context, mode: FirewallMode): Boolean {
            val intent = Intent(context, SmartForegroundFirewallService::class.java)
                .putExtra(MODE, mode.name)
            if (mode == FirewallMode.DEFAULT) return runCatching { context.startService(intent) }.isSuccess
            if (!FirewallChain.canReadRule() || !Shizuku.pingBinder()) return false
            val previous = mutableStatus.value
            mutableStatus.value = Status.STARTING
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { mutableStatus.value = previous }.isSuccess
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var lastStartId = 0

    @Volatile
    private var requestedMode = FirewallMode.DEFAULT
    private val binderDead = Shizuku.OnBinderDeadListener {
        requestedMode = FirewallMode.DEFAULT
        wake.trySend(Unit)
    }

    /** A block that could not be put back without the server can be put back once it is there. */
    private val binderReceived = Shizuku.OnBinderReceivedListener { wake.trySend(Unit) }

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
            CHANNEL_ID, getString(R.string.firewall_mode_title),
            NotificationManager.IMPORTANCE_LOW, showBadge = false
        )
        startAsForeground()
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addBinderReceivedListener(binderReceived)
        registerNotExportedReceiver(
            screen,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
        )
    }

    private fun startAsForeground() {
        val status = mutableStatus.value.takeIf { it != Status.OFF } ?: Status.STARTING
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(status, mutableMode.value),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every startForegroundService has to be answered, not only the one that created this.
        startAsForeground()
        val firstStart = lastStartId == 0
        lastStartId = startId
        // A sticky restart restores outstanding blocks and ends the session.
        val name = intent?.getStringExtra(MODE)
        requestedMode = FirewallMode.entries.firstOrNull { it.name == name && Shizuku.pingBinder() }
            ?: FirewallMode.DEFAULT
        mutableMode.value = requestedMode
        if (firstStart) scope.launch { watch() }
        wake.trySend(Unit)
        return START_STICKY
    }

    override fun onDestroy() {
        requestedMode = FirewallMode.DEFAULT
        scope.cancel()
        Shizuku.removeBinderDeadListener(binderDead)
        Shizuku.removeBinderReceivedListener(binderReceived)
        runCatching { unregisterReceiver(screen) }
        mutableMode.value = FirewallMode.DEFAULT
        mutableStatus.value = Status.OFF
        super.onDestroy()
    }

    private suspend fun watch() {
        var recovered = false
        while (scope.isActive) {
            val startId = lastStartId
            val currentMode = requestedMode
            val status = withContext(Dispatchers.IO) {
                try {
                    val context = this@SmartForegroundFirewallService
                    if (!recovered || currentMode == FirewallMode.DEFAULT) {
                        recovered = SmartForegroundFirewall.restoreBlock(context)
                        if (!recovered) return@withContext Status.RESTORING
                        if (currentMode == FirewallMode.DEFAULT) return@withContext Status.OFF
                    }
                    when (SmartForegroundFirewall.reconcile(context, currentMode) { requestedMode == currentMode }) {
                        SmartForegroundFirewall.Pass.WATCHING -> Status.WATCHING
                        SmartForegroundFirewall.Pass.UNAVAILABLE -> Status.UNAVAILABLE
                        SmartForegroundFirewall.Pass.RESTORING -> Status.RESTORING
                    }
                } catch (e: IOException) {
                    Diag.warn("Firewall", "Could not read the firewall recovery record", e)
                    Status.RESTORING
                }
            }
            if (startId != lastStartId) continue
            if (status == Status.OFF) {
                if (stopSelfResult(startId)) return
                continue
            }
            if (status != mutableStatus.value || requestedMode != mutableMode.value) {
                mutableStatus.value = status
                mutableMode.value = requestedMode
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID, notification(status, requestedMode)
                )
            }
            // No app is in front while the screen is off, and the pass above has put its block
            // back, so there is nothing to look at until the screen comes on. Not while a block
            // could not be put back: that is tried again until it is, as long as there is a
            // server to do it.
            val interval = when {
                status == Status.RESTORING -> if (Shizuku.pingBinder()) POLL_MS else null
                !SmartForegroundFirewall.screenOn(this) -> null
                !SmartForegroundFirewall.unlockedScreen(this) -> LOCKED_POLL_MS
                else -> POLL_MS
            }
            if (interval == null) wake.receive()
            else withTimeoutOrNull(interval) { wake.receive() }
        }
    }

    private fun notification(status: Status, mode: FirewallMode): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, SmartForegroundFirewallService::class.java)
            .putExtra(MODE, FirewallMode.DEFAULT.name)
        val stop = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val message = when (status) {
            Status.RESTORING -> R.string.firewall_smart_restoring
            Status.UNAVAILABLE -> R.string.firewall_smart_unavailable
            else -> R.string.firewall_smart_running
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_firewall)
            .setContentTitle(getString(when (mode) {
                FirewallMode.DEFAULT -> R.string.firewall_mode_title
                FirewallMode.SMART_FOREGROUND -> R.string.firewall_smart_title
                FirewallMode.HYBRID -> R.string.firewall_hybrid_title
            }))
            .setContentText(getString(message))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, getString(R.string.firewall_smart_stop), stop)
            .build()
    }
}
