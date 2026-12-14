package moe.shizuku.manager.receiver

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import java.security.MessageDigest
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.createChannelCompat

abstract class AuthenticatedReceiver : BroadcastReceiver() {

    companion object {
        private const val CHANNEL_ID = "auth_errors"
        private const val CHANNEL_NAME = "Authentication Errors"
        private const val NOTIFICATION_ID = 1450

        /** How often a bad token may raise a notice. One sender must not be able to spam it. */
        private const val NOTICE_INTERVAL_MS = 24 * 60 * 60 * 1000L
        private const val PREF_NOTICE_AT = "auth_error_notice_at"
    }

    final override fun onReceive(context: Context, intent: Intent) {
        // With the token requirement switched off this is the whole check, and the intent runs
        // for whoever sent it. That is what makes one automation task work across devices,
        // which is why the setting exists, and what the row that turns it off warns about.
        if (!ShizukuSettings.getRequireIntentToken()) {
            onAuthenticated(context, intent)
            return
        }

        val authToken = runCatching { intent.getStringExtra("auth") }.getOrNull()
        val expectedToken = ShizukuSettings.getAuthToken()

        if (authToken.isNullOrEmpty()) {
            context.notify(
                R.string.notification_auth_missing_title,
                R.string.notification_auth_missing_message
            )
        } else if (!MessageDigest.isEqual(
                authToken.toByteArray(Charsets.UTF_8),
                expectedToken.toByteArray(Charsets.UTF_8)
            )
        ) {
            context.notify(
                R.string.notification_auth_invalid_title,
                R.string.notification_auth_invalid_message
            )
        } else {
            onAuthenticated(context, intent)
        }
    }

    private fun Context.notify(title: Int, message: Int) {
        // A notice for every bad request would let any app that knows an action fill the shade.
        // The first one in a day is enough to point the user at the setting.
        val prefs = ShizukuSettings.getPreferences()
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(PREF_NOTICE_AT, 0L) < NOTICE_INTERVAL_MS) return
        prefs.edit().putLong(PREF_NOTICE_AT, now).apply()

        val titleStr = getString(title)
        val messageStr = getString(message)

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createChannelCompat(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH)

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or 
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        val launchPendingIntent = PendingIntent.getActivity(
            this, 0, launchIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(titleStr)
            .setContentText(messageStr)
            .setContentIntent(launchPendingIntent)
            .setAutoCancel(true)
            .setSmallIcon(R.drawable.ic_system_icon)
            .build()

        nm.notify(NOTIFICATION_ID, notification)
    }

    abstract fun onAuthenticated(context: Context, intent: Intent)
}