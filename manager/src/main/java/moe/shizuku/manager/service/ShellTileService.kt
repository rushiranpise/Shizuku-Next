package moe.shizuku.manager.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.MainActivity

/**
 * Opens the shell from the shade.
 *
 * A tile click may not start an activity directly on current releases, so the launch goes
 * through [startActivityAndCollapse] with a pending intent; the extra tells the app which
 * screen to open.
 */
class ShellTileService : TileService() {

    override fun onClick() {
        super.onClick()

        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AppConstants.EXTRA_OPEN_SHELL, true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
