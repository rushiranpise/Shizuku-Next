@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import moe.shizuku.manager.ui.component.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.NetworkMode
import moe.shizuku.manager.manage.NetworkModeControl
import moe.shizuku.manager.manage.NetworkModeCycle
import moe.shizuku.manager.manage.NetworkModePrefs
import moe.shizuku.manager.manage.TargetSim
import moe.shizuku.manager.manage.descriptionRes
import moe.shizuku.manager.manage.labelRes
import moe.shizuku.manager.manage.summaryRes
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.ExpressiveTopAppBar

/**
 * The Network mode screen in Labs, with the matching quick settings tile.
 *
 * The screen reads the selected SIM, shows the current mode, lets the user pick 2 or 3 modes for
 * the tile cycle, and chooses which SIM the change targets. The switching uses Shizuku and the
 * telephony approach ported from NetToggle by Dhangofa (https://github.com/Dhangofa/NetToggle).
 * The repository credit is kept in the README and source comments.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkModeScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var version by remember { mutableIntStateOf(0) }
    var firstResume by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<NetworkModeControl.Status?>(null) }
    var cycle by remember { mutableStateOf(NetworkModePrefs.cycle()) }
    var target by remember { mutableStateOf(NetworkModePrefs.target()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (firstResume) firstResume = false else version++
    }

    LaunchedEffect(version) {
        val read = withContext(Dispatchers.IO) {
            val selected = NetworkModePrefs.target()
            val modes = NetworkModePrefs.cycle()
            val state = NetworkModeControl.readStatus(context.applicationContext, selected)
            Triple(selected, modes, state)
        }
        target = read.first
        cycle = read.second
        status = read.third
        loaded = true
    }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun applyMode(mode: NetworkMode) {
        if (busy) return
        scope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) {
                val outcome = NetworkModeControl.applyMode(context.applicationContext, mode, target)
                val fresh = NetworkModeControl.readStatus(context.applicationContext, target)
                outcome to fresh
            }
            status = result.second
            busy = false
            val message = when (result.first) {
                NetworkModeControl.ApplyOutcome.SUCCESS -> context.getString(
                    R.string.network_mode_switched,
                    context.getString(mode.labelRes())
                )

                NetworkModeControl.ApplyOutcome.SHIZUKU_UNAVAILABLE ->
                    context.getString(R.string.network_mode_shizuku_unavailable)

                NetworkModeControl.ApplyOutcome.NO_SIM -> context.getString(
                    if (target == TargetSim.BOTH) R.string.network_mode_both_sims_required
                    else R.string.network_mode_no_sim
                )

                NetworkModeControl.ApplyOutcome.FAILED ->
                    context.getString(R.string.network_mode_apply_failed)
            }
            toast(message)
        }
    }

    fun changeCycle(mode: NetworkMode, selected: Boolean) {
        val result = NetworkModeCycle.setSelected(cycle, mode, selected)
        when (result.change) {
            NetworkModeCycle.Change.CHANGED -> {
                cycle = result.cycle
                NetworkModePrefs.saveCycle(result.cycle)
                NetworkModeControl.updateTile(context)
            }

            NetworkModeCycle.Change.MINIMUM_REACHED ->
                toast(context.getString(R.string.network_mode_min_modes))

            NetworkModeCycle.Change.MAXIMUM_REACHED ->
                toast(context.getString(R.string.network_mode_max_modes))

            NetworkModeCycle.Change.INVALID_MODE,
            NetworkModeCycle.Change.NO_CHANGE -> Unit
        }
    }

    fun chooseTarget(selected: TargetSim) {
        if (busy || selected == target) return
        target = selected
        NetworkModePrefs.saveTarget(selected)
        NetworkModeControl.updateTile(context)
        version++
    }

    val current = status
    val ready = current?.shizukuReady == true
    val hasSims = current != null &&
        if (current.target == TargetSim.BOTH) current.sims.size >= 2 else current.sims.isNotEmpty()

    val currentText = if (current == null || !ready || !hasSims || current.mode == NetworkMode.UNKNOWN) {
        stringResource(R.string.network_mode_current_unknown)
    } else {
        val modeLabel = stringResource(current.mode.labelRes())
        val simText = when (current.target) {
            TargetSim.BOTH -> stringResource(R.string.network_mode_on_both)
            TargetSim.SIM_1, TargetSim.SIM_2 -> stringResource(
                R.string.network_mode_on_sim,
                current.target.slotIndex + 1
            )

            TargetSim.AUTO -> {
                val slot = current.sims.firstOrNull()?.takeIf { it.hasSlot }?.slotIndex
                if (slot != null) stringResource(R.string.network_mode_on_sim, slot + 1)
                else stringResource(R.string.network_mode_on_active_sim)
            }
        }
        stringResource(R.string.network_mode_current_with_sim, modeLabel, simText)
    }

    val statusNote = when {
        current == null -> ""
        !current.shizukuReady -> stringResource(R.string.network_mode_shizuku_unavailable)
        !hasSims -> stringResource(
            if (current.target == TargetSim.BOTH) R.string.network_mode_both_sims_required
            else R.string.network_mode_no_sim
        )

        current.mode == NetworkMode.UNKNOWN -> stringResource(R.string.network_mode_read_failed)
        else -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
    ) {
        ExpressiveTopAppBar(
            flexible = false,
            title = { Text(stringResource(R.string.tab_network_mode)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
            actions = {
                IconButton(onClick = { version++ }) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.device_refresh)
                    )
                }
            }
        )

        if (!loaded) {
            CenteredMessage { LoadingIndicator() }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 8.dp,
                    end = 16.dp,
                    bottom = bottomPadding
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text(
                        text = stringResource(R.string.network_mode_summary),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }

                item {
                    SegmentedCard {
                        SegmentedListItem(
                            centerSlots = true,
                            headlineContent = {
                                Text(
                                    text = currentText,
                                    color = if (ready && hasSims && current?.mode != NetworkMode.UNKNOWN) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            },
                            supportingContent = if (statusNote.isNotEmpty()) {
                                { Text(statusNote) }
                            } else {
                                null
                            },
                            trailingContent = {
                                PillButton(
                                    onClick = {
                                        applyMode(
                                            NetworkModeCycle.next(
                                                current?.mode ?: NetworkMode.UNKNOWN,
                                                cycle
                                            )
                                        )
                                    },
                                    enabled = !busy && ready && hasSims
                                ) {
                                    Text(
                                        stringResource(
                                            if (busy) R.string.network_mode_switching
                                            else R.string.network_mode_switch_now
                                        )
                                    )
                                }
                            }
                        )
                    }
                }

                item {
                    Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                        Text(
                            text = stringResource(R.string.network_mode_cycle),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = stringResource(R.string.network_mode_cycle_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                item {
                    SegmentedColumn {
                        NetworkModeCycle.selectable.forEach { mode ->
                            item {
                                SegmentedListItem(
                                    centerSlots = true,
                                    headlineContent = { Text(stringResource(mode.labelRes())) },
                                    supportingContent = {
                                        Text(stringResource(mode.descriptionRes()))
                                    },
                                    switchState = mode in cycle,
                                    switchEnabled = !busy,
                                    onSwitchChange = { selected -> changeCycle(mode, selected) }
                                )
                            }
                        }
                    }
                }

                item {
                    Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                        Text(
                            text = stringResource(R.string.network_mode_target_sim),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = stringResource(R.string.network_mode_target_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                item {
                    SegmentedColumn {
                        TargetSim.entries.forEach { option ->
                            item {
                                ChoiceRow(
                                    selected = target == option,
                                    label = stringResource(option.labelRes()),
                                    supporting = option.summaryRes()?.let { stringResource(it) },
                                    enabled = !busy,
                                    onClick = { chooseTarget(option) }
                                )
                            }
                        }
                    }
                }

                item {
                    Text(
                        text = stringResource(R.string.network_mode_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}
