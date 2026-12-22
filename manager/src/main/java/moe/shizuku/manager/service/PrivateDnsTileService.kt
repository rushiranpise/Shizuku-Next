package moe.shizuku.manager.service

import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.manage.PrivateDns
import moe.shizuku.manager.ui.screen.PrivateDnsPickerActivity

/**
 * The current Private DNS mode in the shade, and the way to choose another profile.
 *
 * The tile only reads and shows the phone's setting; choosing a mode or a profile happens in the
 * picker a tap opens. That is what the issue asks for - pressing the tile lets the user choose a
 * DNS - and it also means a mis-tap in the shade cannot silently send DNS to a different server.
 *
 * The label is the active profile's name when the phone is using a custom hostname, so the tile
 * says which DNS is in force without being opened. The hostname is the subtitle on Android 10 and
 * newer, where tiles have one. Below that the label still carries the name.
 */
class PrivateDnsTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        refresh()
    }

    override fun onClick() {
        super.onClick()

        // A locked phone that can still reach the shade must not be able to change DNS.
        if (ShizukuSettings.getSecureQuickTiles() && keyguardLocked()) {
            Toast.makeText(this, R.string.lab_switch_locked, Toast.LENGTH_SHORT).show()
            return
        }

        if (!PrivateDns.isSupported()) {
            Toast.makeText(this, R.string.private_dns_unsupported, Toast.LENGTH_SHORT).show()
            return
        }

        openPicker()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun refresh() {
        scope.launch {
            val read = withContext(Dispatchers.IO) {
                PrivateDns.readState(this@PrivateDnsTileService) to PrivateDns.profiles()
            }
            withContext(Dispatchers.Main) {
                draw(read.first, read.second)
            }
        }
    }

    /** Draws the tile, on the main thread, which is the only one allowed to touch its views. */
    private fun draw(state: PrivateDns.State?, profiles: List<PrivateDns.Profile>) {
        val tile = qsTile ?: return

        val defaultSubtitle = getString(R.string.tab_private_dns)
        val label: String
        val subtitle: String
        val tileState: Int
        val spokenState: String

        if (state == null) {
            label = defaultSubtitle
            subtitle = ""
            tileState = Tile.STATE_UNAVAILABLE
            spokenState = defaultSubtitle
        } else {
            when (state.mode) {
                PrivateDns.Mode.OFF -> {
                    label = getString(R.string.private_dns_off)
                    subtitle = defaultSubtitle
                    tileState = Tile.STATE_INACTIVE
                    spokenState = label
                }

                PrivateDns.Mode.AUTO -> {
                    label = getString(R.string.private_dns_auto)
                    subtitle = defaultSubtitle
                    tileState = Tile.STATE_ACTIVE
                    spokenState = label
                }

                PrivateDns.Mode.HOSTNAME -> {
                    val profile = PrivateDns.activeProfile(state, profiles)
                    val name = profile?.name?.takeIf { it.isNotBlank() }
                        ?: state.hostname.takeIf { it.isNotBlank() }
                        ?: getString(R.string.private_dns_state_on)
                    label = fitTileLabel(name)
                    spokenState = name
                    subtitle = state.hostname.takeIf { it.isNotBlank() }
                        ?: profile?.hostname
                        ?: defaultSubtitle
                    tileState = Tile.STATE_ACTIVE
                }
            }
        }

        tile.state = tileState
        tile.label = label
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_private_dns)
        tile.contentDescription = defaultSubtitle
        // Tile.subtitle and stateDescription arrived in Android 10 and 11.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = spokenState
        }
        tile.updateTile()
    }

    private fun keyguardLocked(): Boolean =
        (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true

    /** A name short enough to sit on a quick settings tile without being cut off. */
    private fun fitTileLabel(label: String): String {
        val trimmed = label.trim()
        if (trimmed.length <= 18) return trimmed
        return trimmed.take(15).trimEnd() + "..."
    }

    private fun openPicker() {
        val intent = Intent(this, PrivateDnsPickerActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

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
