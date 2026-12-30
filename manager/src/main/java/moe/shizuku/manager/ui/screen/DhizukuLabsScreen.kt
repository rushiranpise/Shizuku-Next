package moe.shizuku.manager.ui.screen

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import moe.shizuku.manager.ui.component.IconButton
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.dhizuku.DhizukuAdminControls
import moe.shizuku.manager.dhizuku.DhizukuMode
import moe.shizuku.manager.dhizuku.OwnerActivation
import moe.shizuku.manager.ui.Detail
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.ExpressiveTopAppBar
import moe.shizuku.manager.ui.televisionReturnFocus

private data class DhizukuLabsState(
    val loaded: Boolean = false,
    val profileOwner: Boolean = false,
    val owner: Boolean = false,
    val modeEnabled: Boolean = false,
    val limitedMode: Boolean = false,
    val dpmFreeze: Boolean = true,
    val screenCaptureDisabled: Boolean = false,
    val usbBlocked: Boolean = false,
    val suspendedCount: Int = 0
) {
    val deviceOwner: Boolean get() = owner && !profileOwner
}

@StringRes
private fun sharingSummary(state: DhizukuLabsState): Int = when {
    !state.owner && state.modeEnabled -> R.string.dhizuku_mode_on_no_owner_summary
    !state.owner -> R.string.dhizuku_status_not_set_summary
    state.profileOwner && state.modeEnabled -> R.string.dhizuku_mode_on_summary_limited
    state.profileOwner -> R.string.dhizuku_mode_off_summary_limited
    state.modeEnabled -> R.string.dhizuku_mode_on_summary
    else -> R.string.dhizuku_mode_off_summary
}

/**
 * Dhizuku settings that do not sit on the main Dhizuku screen: sharing access with allowed apps,
 * limited mode, freezing with device policy, suspended apps, and the Device Owner controls.
 * Freezing and suspending work for both Device Owner and Profile Owner, so they sit with the
 * general settings. Screen capture and USB need real Device Owner access. Ported from ShizukuPlus.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DhizukuLabsScreen(bottomPadding: Dp, onBack: () -> Unit, onOpenSuspend: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf(DhizukuLabsState()) }
    var busy by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    LaunchedEffect(refresh) {
        val loaded =
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                val owner = OwnerActivation.isOwner(appContext)
                val profileOwner = OwnerActivation.isProfileOwner(appContext)
                val deviceOwner = owner && !profileOwner
                DhizukuLabsState(
                    loaded = true,
                    profileOwner = profileOwner,
                    owner = owner,
                    modeEnabled = ShizukuSettings.isDhizukuModeEnabled(),
                    limitedMode = ShizukuSettings.isDhizukuLimitedModeEnabled(),
                    dpmFreeze = ShizukuSettings.isDpmFreezeEnabled(),
                    screenCaptureDisabled = deviceOwner && DhizukuAdminControls.isScreenCaptureDisabled(appContext),
                    usbBlocked = deviceOwner && DhizukuAdminControls.isUsbFileTransferBlocked(appContext),
                    suspendedCount = if (owner) DhizukuAdminControls.suspendedPackages(appContext).size else 0
                )
            }
        state = loaded
    }

    fun toast(message: String, long: Boolean = false) {
        Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    fun changeSharing(enabled: Boolean) {
        if (busy || !state.owner) return
        DhizukuMode.setSharingEnabled(enabled)
        state = state.copy(modeEnabled = enabled)
    }

    fun changeScreenCapture(disabled: Boolean) {
        if (busy) return
        busy = true
        val appContext = context.applicationContext
        scope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    DhizukuAdminControls.setScreenCaptureDisabled(appContext, disabled)
                }
            busy = false
            if (ok) {
                state = state.copy(screenCaptureDisabled = disabled)
                toast(context.getString(if (disabled) R.string.dhizuku_screencap_on else R.string.dhizuku_screencap_off))
                refresh++
            } else {
                toast(context.getString(R.string.dhizuku_admin_failed), long = true)
            }
        }
    }

    fun changeUsbFileTransfer(blocked: Boolean) {
        if (busy) return
        busy = true
        val appContext = context.applicationContext
        scope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    DhizukuAdminControls.setUsbFileTransferBlocked(appContext, blocked)
                }
            busy = false
            if (ok) {
                state = state.copy(usbBlocked = blocked)
                toast(context.getString(if (blocked) R.string.dhizuku_usb_locked else R.string.dhizuku_usb_unlocked))
                refresh++
            } else {
                toast(context.getString(R.string.dhizuku_admin_failed), long = true)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
    ) {
        ExpressiveTopAppBar(
            flexible = false,
            title = { Text(stringResource(R.string.dhizuku_labs_title)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            item {
                SegmentedColumn {
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            headlineContent = {
                                Text(
                                    stringResource(
                                        if (state.profileOwner) R.string.dhizuku_mode_switch_limited
                                        else R.string.dhizuku_mode_switch
                                    )
                                )
                            },
                            supportingContent = {
                                Text(stringResource(sharingSummary(state)))
                            },
                            switchState = state.modeEnabled,
                            switchEnabled = state.owner && !busy,
                            onSwitchChange = { changeSharing(it) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            headlineContent = { Text(stringResource(R.string.dhizuku_limited_mode_switch)) },
                            supportingContent = { Text(stringResource(R.string.dhizuku_limited_mode_summary)) },
                            switchState = state.limitedMode,
                            switchEnabled = !busy,
                            onSwitchChange = { checked ->
                                ShizukuSettings.setDhizukuLimitedModeEnabled(checked)
                                state = state.copy(limitedMode = checked)
                            }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            headlineContent = { Text(stringResource(R.string.dhizuku_dpm_freeze_title)) },
                            supportingContent = { Text(stringResource(R.string.dhizuku_dpm_freeze_summary)) },
                            switchState = state.dpmFreeze,
                            switchEnabled = state.owner && !busy,
                            onSwitchChange = { checked ->
                                ShizukuSettings.setDpmFreezeEnabled(checked)
                                state = state.copy(dpmFreeze = checked)
                            }
                        )
                    }
                    item {
                        SegmentedListItem(
                            modifier = Modifier.televisionReturnFocus(Detail.DHIZUKU_SUSPEND),
                            centerSlots = true,
                            enabled = state.owner && !busy,
                            headlineContent = { Text(stringResource(R.string.dhizuku_suspended_title)) },
                            supportingContent = {
                                Text(
                                    if (state.suspendedCount > 0) {
                                        pluralStringResource(
                                            R.plurals.dhizuku_suspended_count,
                                            state.suspendedCount,
                                            state.suspendedCount
                                        )
                                    } else {
                                        stringResource(R.string.dhizuku_suspended_none)
                                    }
                                )
                            },
                            trailingContent = {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null
                                )
                            },
                            onClick = onOpenSuspend
                        )
                    }
                }
            }

            if (state.loaded && !state.deviceOwner) {
                item {
                    Text(
                        text = stringResource(R.string.dhizuku_labs_needs_owner),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            item {
                Text(
                    text = stringResource(R.string.dhizuku_admin_section),
                    style = MaterialTheme.typography.titleMedium
                )
            }

            item {
                SegmentedColumn {
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            headlineContent = { Text(stringResource(R.string.dhizuku_screencap_title)) },
                            supportingContent = { Text(stringResource(R.string.dhizuku_screencap_summary)) },
                            switchState = state.screenCaptureDisabled,
                            switchEnabled = state.deviceOwner && !busy,
                            onSwitchChange = { changeScreenCapture(it) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            headlineContent = { Text(stringResource(R.string.dhizuku_usb_title)) },
                            supportingContent = { Text(stringResource(R.string.dhizuku_usb_summary)) },
                            switchState = state.usbBlocked,
                            switchEnabled = state.deviceOwner && !busy,
                            onSwitchChange = { changeUsbFileTransfer(it) }
                        )
                    }
                }
            }
        }
    }
}
