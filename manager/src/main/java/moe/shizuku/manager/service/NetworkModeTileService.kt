package moe.shizuku.manager.service

import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.manage.NetworkMode
import moe.shizuku.manager.manage.NetworkModeControl
import moe.shizuku.manager.manage.NetworkModeCycle
import moe.shizuku.manager.manage.NetworkModePrefs
import moe.shizuku.manager.manage.TargetSim
import moe.shizuku.manager.manage.labelRes
import moe.shizuku.manager.utils.Diag

/**
 * The quick settings tile that steps the phone between 4G and 5G, or through the modes chosen
 * in the Labs screen.
 *
 * This is a port of the NetToggle tile by Dhangofa (https://github.com/Dhangofa/NetToggle): one
 * tap reads the current mode and applies the next one in the cycle, and the tile shows the mode
 * and target SIM so the shade shows the state without opening the app. The state is re-read when
 * the shade opens, so a change made elsewhere is shown too.
 */
class NetworkModeTileService : TileService() {

    companion object {
        private const val TAG = "NetworkModeTile"
        private val switching = AtomicBoolean(false)
    }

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

        if (ShizukuSettings.getSecureQuickTiles() && keyguardLocked()) {
            Toast.makeText(this, R.string.lab_switch_locked, Toast.LENGTH_SHORT).show()
            return
        }

        if (!switching.compareAndSet(false, true)) return

        scope.launch {
            try {
                if (!awaitShizuku()) {
                    showUnavailableAndOpenApp()
                    return@launch
                }

                withContext(Dispatchers.Main) { showSwitching() }

                val target = NetworkModePrefs.target()
                val status = withContext(Dispatchers.IO) {
                    NetworkModeControl.readStatus(applicationContext, target)
                }
                val next = NetworkModeCycle.next(status.mode, NetworkModePrefs.cycle())
                val outcome = withContext(Dispatchers.IO) {
                    NetworkModeControl.applyMode(applicationContext, next, target)
                }
                // A successful apply keeps `next` as the optimistic mode until the modem catches
                // up, so this readback draws the new mode instead of the old one.
                val fresh = withContext(Dispatchers.IO) {
                    NetworkModeControl.readStatus(applicationContext, target)
                }

                withContext(Dispatchers.Main) {
                    draw(fresh)
                    when (outcome) {
                        NetworkModeControl.ApplyOutcome.SUCCESS -> Unit
                        NetworkModeControl.ApplyOutcome.SHIZUKU_UNAVAILABLE -> openApp()
                        NetworkModeControl.ApplyOutcome.NO_SIM -> toast(
                            if (target == TargetSim.BOTH) R.string.network_mode_both_sims_required
                            else R.string.network_mode_no_sim
                        )

                        NetworkModeControl.ApplyOutcome.FAILED -> toast(R.string.network_mode_apply_failed)
                    }
                }
            } catch (e: Throwable) {
                Diag.warn(TAG, "The network mode tile could not switch", e)
                withContext(Dispatchers.Main) {
                    toast(R.string.network_mode_apply_failed)
                    refresh()
                }
            } finally {
                switching.set(false)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun refresh() {
        scope.launch {
            if (!awaitShizuku()) {
                val target = NetworkModePrefs.target()
                withContext(Dispatchers.Main) {
                    draw(NetworkModeControl.Status(NetworkMode.UNKNOWN, emptyList(), target, false))
                }
                return@launch
            }
            val status = withContext(Dispatchers.IO) {
                NetworkModeControl.readStatus(applicationContext)
            }
            withContext(Dispatchers.Main) { draw(status) }
        }
    }

    /** Gives a just-started process a moment to get its binder before saying Shizuku is off. */
    private suspend fun awaitShizuku(): Boolean {
        repeat(4) { attempt ->
            if (NetworkModeControl.isShizukuReady()) return true
            if (attempt < 3) delay(100)
        }
        return false
    }

    private suspend fun showUnavailableAndOpenApp() {
        val target = NetworkModePrefs.target()
        withContext(Dispatchers.Main) {
            draw(NetworkModeControl.Status(NetworkMode.UNKNOWN, emptyList(), target, false))
            toast(R.string.network_mode_shizuku_unavailable)
            openApp()
        }
    }

    private fun showSwitching() {
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.label = getString(R.string.network_mode_tile_switching)
        tile.icon = NetworkModeTileIcon.get("?")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = ""
        }
        tile.updateTile()
    }

    private fun draw(status: NetworkModeControl.Status) {
        val tile = qsTile ?: return
        val defaultLabel = getString(R.string.tab_network_mode)
        val target = status.target
        val hasSims = if (target == TargetSim.BOTH) status.sims.size >= 2 else status.sims.isNotEmpty()

        var label = defaultLabel
        var subtitle = defaultLabel
        var state = Tile.STATE_UNAVAILABLE
        var iconText = "?"

        when {
            !status.shizukuReady -> {
                label = getString(R.string.network_mode_tile_shizuku_off)
            }

            !hasSims -> {
                label = getString(R.string.network_mode_tile_no_sim)
            }

            else -> {
                subtitle = when (target) {
                    TargetSim.BOTH -> getString(R.string.network_mode_tile_both_sims)
                    TargetSim.SIM_1, TargetSim.SIM_2 ->
                        getString(R.string.network_mode_tile_sim, target.slotIndex + 1)

                    TargetSim.AUTO -> getString(R.string.network_mode_tile_auto_sim)
                }
                if (status.mode == NetworkMode.UNKNOWN) {
                    label = getString(R.string.network_mode_tile_set)
                    state = Tile.STATE_INACTIVE
                } else {
                    label = getString(status.mode.labelRes())
                    iconText = status.mode.iconText
                    state = Tile.STATE_ACTIVE
                }
            }
        }

        tile.state = state
        tile.label = fitLabel(label)
        tile.icon = NetworkModeTileIcon.get(iconText)
        tile.contentDescription = if (state == Tile.STATE_UNAVAILABLE) {
            defaultLabel
        } else {
            getString(R.string.network_mode_tile_cd, label, subtitle)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = label
        }
        tile.updateTile()
    }

    private fun fitLabel(label: String): String {
        val trimmed = label.trim()
        if (trimmed.length <= 18) return trimmed
        return trimmed.take(15).trimEnd() + "..."
    }

    private fun toast(resId: Int) {
        Toast.makeText(applicationContext, resId, Toast.LENGTH_SHORT).show()
    }

    private fun keyguardLocked(): Boolean =
        (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java)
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
