package moe.shizuku.manager.ui.screen

import android.widget.Toast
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import moe.shizuku.manager.dhizuku.DhizukuAdminControls
import moe.shizuku.manager.dhizuku.OwnerActivation
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem

private data class DhizukuLabsState(
    val loaded: Boolean = false,
    val active: Boolean = false,
    val screenCaptureDisabled: Boolean = false,
    val usbBlocked: Boolean = false,
    val suspendedCount: Int = 0
)

/**
 * Device Owner controls, kept on their own screen so the Dhizuku mode screen stays about
 * sharing access with allowed apps. These controls need real Device Owner access, so limited
 * Profile Owner mode does not open this screen. Ported from ShizukuPlus's Device Owner tools.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DhizukuLabsScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf(DhizukuLabsState()) }
    var busy by remember { mutableStateOf(false) }
    var showSuspendPicker by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    LaunchedEffect(refresh) {
        val loaded =
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                val owner = OwnerActivation.isOwner(appContext)
                val deviceOwner = owner && !OwnerActivation.isProfileOwner(appContext)
                DhizukuLabsState(
                    loaded = true,
                    active = deviceOwner,
                    screenCaptureDisabled = deviceOwner && DhizukuAdminControls.isScreenCaptureDisabled(appContext),
                    usbBlocked = deviceOwner && DhizukuAdminControls.isUsbFileTransferBlocked(appContext),
                    suspendedCount = if (deviceOwner) DhizukuAdminControls.suspendedPackages(appContext).size else 0
                )
            }
        state = loaded
    }

    fun toast(message: String, long: Boolean = false) {
        Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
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

    fun saveSuspendedApps(selected: Set<String>) {
        if (busy) return
        busy = true
        val appContext = context.applicationContext
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    DhizukuAdminControls.applySuspendedPackages(appContext, selected)
                }
            busy = false
            refresh++
            when {
                result.error != null ->
                    toast(context.getString(R.string.dhizuku_suspend_error, result.error), long = true)
                result.failed.isNotEmpty() ->
                    toast(
                        context.getString(R.string.dhizuku_suspend_failed, result.failed.joinToString()),
                        long = true
                    )
                result.suspended.isNotEmpty() && result.unsuspended.isNotEmpty() ->
                    toast(
                        context.getString(
                            R.string.dhizuku_suspend_updated,
                            result.suspended.size,
                            result.unsuspended.size
                        )
                    )
                result.suspended.isNotEmpty() -> toast(context.getString(R.string.dhizuku_suspend_success, result.suspended.size))
                result.unsuspended.isNotEmpty() -> toast(context.getString(R.string.dhizuku_unsuspend_success, result.unsuspended.size))
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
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
            if (state.loaded && !state.active) {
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
                            switchEnabled = state.active && !busy,
                            onSwitchChange = { changeScreenCapture(it) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            headlineContent = { Text(stringResource(R.string.dhizuku_usb_title)) },
                            supportingContent = { Text(stringResource(R.string.dhizuku_usb_summary)) },
                            switchState = state.usbBlocked,
                            switchEnabled = state.active && !busy,
                            onSwitchChange = { changeUsbFileTransfer(it) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            enabled = state.active && !busy,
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
                            onClick = { showSuspendPicker = true }
                        )
                    }
                }
            }
        }
    }

    if (showSuspendPicker) {
        SuspendAppsDialog(
            onDismiss = { showSuspendPicker = false },
            onApply = { selected ->
                showSuspendPicker = false
                saveSuspendedApps(selected)
            }
        )
    }
}
