package moe.shizuku.manager.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.dhizuku.DhizukuAdminControls
import moe.shizuku.manager.dhizuku.DhizukuAdminReceiver
import moe.shizuku.manager.dhizuku.DhizukuGrants
import moe.shizuku.manager.dhizuku.DhizukuMode
import moe.shizuku.manager.dhizuku.OwnerActivation
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem

private data class DhizukuUiState(
    val active: Boolean = false,
    val profileOwner: Boolean = false,
    val modeEnabled: Boolean = false,
    val limitedMode: Boolean = false,
    val grants: List<Pair<String, Int>> = emptyList(),
    val canActivate: Boolean = false,
    val screenCaptureDisabled: Boolean = false,
    val usbBlocked: Boolean = false,
    val suspendedCount: Int = 0
)

/** The dialog that is open over the screen, if any. */
private sealed interface DhizukuDialog {
    data class Setup(val command: String) : DhizukuDialog
    data class SetupCommand(val command: String) : DhizukuDialog
    data class ConfirmActivation(val mode: OwnerActivation.Mode) : DhizukuDialog
    object ConfirmLimited : DhizukuDialog
    data class OtherUsers(val others: List<String>) : DhizukuDialog
    object OtherUsersUnknown : DhizukuDialog
    object ConfirmClearOwner : DhizukuDialog
    data class Leftovers(val items: List<String>) : DhizukuDialog
    data class Revoke(val packageName: String, val uid: Int, val label: String) : DhizukuDialog
    object SuspendApps : DhizukuDialog
    data class Failure(val output: String) : DhizukuDialog
}

/**
 * Dhizuku Mode settings, ported from ShizukuPlus.
 *
 * Shows whether this app is the Device Owner, lets Shizuku activate it from the phone when
 * possible, and lists the apps that have a Dhizuku grant. Those grants are separate from the
 * app's Shizuku grants, so revoking one here does not touch Shizuku access.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DhizukuScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf(DhizukuUiState()) }
    var labels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var adminBusy by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<DhizukuDialog?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    LaunchedEffect(refresh) {
        val loaded =
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                val grants = DhizukuGrants.all()
                val pm = appContext.packageManager
                val names =
                    grants.associate { (pkg, _) ->
                        pkg to runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrDefault(pkg)
                    }
                val active = OwnerActivation.isOwner(appContext)
                val profileOwner = OwnerActivation.isProfileOwner(appContext)
                DhizukuMode.syncSharingWithOwner(appContext)
                DhizukuUiState(
                    active = active,
                    profileOwner = profileOwner,
                    modeEnabled = ShizukuSettings.isDhizukuModeEnabled(),
                    limitedMode = ShizukuSettings.isDhizukuLimitedModeEnabled(),
                    grants = grants,
                    canActivate = OwnerActivation.serverCanActivate(),
                    screenCaptureDisabled = active && DhizukuAdminControls.isScreenCaptureDisabled(appContext),
                    usbBlocked = active && DhizukuAdminControls.isUsbFileTransferBlocked(appContext),
                    suspendedCount = if (active) DhizukuAdminControls.suspendedPackages(appContext).size else 0
                ) to names
            }
        state = loaded.first
        labels = loaded.second
    }

    fun toast(message: String, long: Boolean = false) {
        Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    fun runActivation(mode: OwnerActivation.Mode) {
        if (busy) return
        busy = true
        val appContext = context.applicationContext
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    runCatching { OwnerActivation.activate(appContext, mode) }
                        .getOrElse { OwnerActivation.Result(it.message ?: it.javaClass.simpleName, null) }
                }
            busy = false
            refresh++
            if (result.backupOn != null) {
                toast(
                    context.getString(
                        if (mode == OwnerActivation.Mode.DEVICE_OWNER) R.string.dhizuku_activate_success
                        else R.string.dhizuku_limited_mode_success
                    )
                )
                if (result.backupOn == false) toast(context.getString(R.string.dhizuku_activate_backup_off), long = true)
            } else {
                dialog = DhizukuDialog.Failure(result.output)
            }
        }
    }

    fun requestDeviceOwnerActivation() {
        if (busy) return
        scope.launch {
            val others =
                withContext(Dispatchers.IO) {
                    runCatching { OwnerActivation.otherUsers() }.getOrNull()
                }
            when {
                others == null -> dialog = DhizukuDialog.OtherUsersUnknown
                others.isNotEmpty() -> dialog = DhizukuDialog.OtherUsers(others)
                else -> dialog = DhizukuDialog.ConfirmActivation(OwnerActivation.Mode.DEVICE_OWNER)
            }
        }
    }

    fun setupCommand(): String {
        val component = "${context.packageName}/${DhizukuAdminReceiver::class.java.name}"
        return "adb shell dpm set-device-owner $component"
    }

    fun openSetupDialog() {
        dialog = if (state.canActivate) {
            DhizukuDialog.Setup(setupCommand())
        } else {
            DhizukuDialog.SetupCommand(setupCommand())
        }
    }

    fun copyCommand(command: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("dpm command", command))
        toast(context.getString(R.string.dhizuku_setup_copied))
    }

    fun changeScreenCapture(disabled: Boolean) {
        if (adminBusy) return
        adminBusy = true
        val appContext = context.applicationContext
        scope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    DhizukuAdminControls.setScreenCaptureDisabled(appContext, disabled)
                }
            adminBusy = false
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
        if (adminBusy) return
        adminBusy = true
        val appContext = context.applicationContext
        scope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    DhizukuAdminControls.setUsbFileTransferBlocked(appContext, blocked)
                }
            adminBusy = false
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
        if (adminBusy) return
        adminBusy = true
        val appContext = context.applicationContext
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    DhizukuAdminControls.applySuspendedPackages(appContext, selected)
                }
            adminBusy = false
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
                result.suspended.isNotEmpty() ->
                    toast(context.getString(R.string.dhizuku_suspend_success, result.suspended.size))
                result.unsuspended.isNotEmpty() ->
                    toast(context.getString(R.string.dhizuku_unsuspend_success, result.unsuspended.size))
            }
        }
    }

    fun clearOwner() {
        if (busy) return
        busy = true
        val appContext = context.applicationContext
        scope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val dpm =
                            appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
                        if (dpm.isDeviceOwnerApp(appContext.packageName)) {
                            dpm.clearDeviceOwnerApp(appContext.packageName)
                        } else if (dpm.isProfileOwnerApp(appContext.packageName)) {
                            dpm.clearProfileOwner(OwnerActivation.component(appContext))
                        }
                        true
                    }.getOrDefault(false)
                }
            busy = false
            if (!ok) {
                toast(context.getString(R.string.dhizuku_clear_owner_failure), long = true)
                return@launch
            }
            DhizukuMode.onOwnerRemoved()
            toast(
                context.getString(
                    if (state.profileOwner) R.string.dhizuku_clear_profile_owner_success
                    else R.string.dhizuku_clear_owner_success
                ),
                long = true
            )
            refresh++
            delay(2_000)
            val left =
                withContext(Dispatchers.IO) {
                    runCatching { OwnerActivation.leftoverLimits(appContext) }.getOrNull()
                }
            when {
                left == null -> toast(context.getString(R.string.dhizuku_leftovers_check_failed), long = true)
                left.isEmpty() -> OwnerActivation.clearBaseline()
                else -> dialog = DhizukuDialog.Leftovers(left)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.tools_dhizuku)) },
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
                Text(
                    text = stringResource(R.string.dhizuku_summary),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            item {
                SegmentedColumn {
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { Icon(Icons.Outlined.AdminPanelSettings, contentDescription = null) },
                            headlineContent = {
                                Text(
                                    stringResource(
                                        when {
                                            state.profileOwner -> R.string.dhizuku_status_active_limited
                                            state.active -> R.string.dhizuku_status_active
                                            else -> R.string.dhizuku_status_not_set
                                        }
                                    )
                                )
                            },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        if (state.active) R.string.dhizuku_grants_separate_note
                                        else R.string.dhizuku_status_not_set_summary
                                    )
                                )
                            }
                        )
                    }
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
                                Text(
                                    stringResource(
                                        when {
                                            state.profileOwner && state.modeEnabled ->
                                                R.string.dhizuku_mode_on_summary_limited
                                            state.profileOwner -> R.string.dhizuku_mode_off_summary_limited
                                            state.modeEnabled -> R.string.dhizuku_mode_on_summary
                                            else -> R.string.dhizuku_mode_off_summary
                                        }
                                    )
                                )
                            },
                            switchState = state.modeEnabled,
                            onSwitchChange = { checked ->
                                if (!state.active) {
                                    openSetupDialog()
                                } else {
                                    DhizukuMode.setSharingEnabled(checked)
                                    state = state.copy(modeEnabled = checked)
                                }
                            }
                        )
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!state.active) {
                            PillButton(
                                onClick = { requestDeviceOwnerActivation() },
                                enabled = state.canActivate && !busy
                            ) {
                                Text(stringResource(R.string.dhizuku_setup_activate_now))
                            }
                            PillButtonQuiet(onClick = { dialog = DhizukuDialog.SetupCommand(setupCommand()) }) {
                                Text(stringResource(R.string.dhizuku_setup_button))
                            }
                        } else {
                            PillButtonQuiet(onClick = { dialog = DhizukuDialog.ConfirmClearOwner }, enabled = !busy) {
                                Text(
                                    stringResource(
                                        if (state.profileOwner) R.string.dhizuku_clear_profile_owner_title
                                        else R.string.dhizuku_clear_owner_title
                                    )
                                )
                            }
                        }
                    }
                    if (!state.active && !state.canActivate) {
                        Text(
                            text = stringResource(R.string.dhizuku_server_unavailable),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            item {
                SegmentedColumn {
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            headlineContent = { Text(stringResource(R.string.dhizuku_limited_mode_switch)) },
                            supportingContent = { Text(stringResource(R.string.dhizuku_limited_mode_summary)) },
                            switchState = state.limitedMode,
                            onSwitchChange = { checked ->
                                ShizukuSettings.setDhizukuLimitedModeEnabled(checked)
                                state = state.copy(limitedMode = checked)
                            }
                        )
                    }
                }
            }

            if (state.active) {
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
                                switchEnabled = !adminBusy,
                                onSwitchChange = { changeScreenCapture(it) }
                            )
                        }
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                headlineContent = { Text(stringResource(R.string.dhizuku_usb_title)) },
                                supportingContent = { Text(stringResource(R.string.dhizuku_usb_summary)) },
                                switchState = state.usbBlocked,
                                switchEnabled = !adminBusy,
                                onSwitchChange = { changeUsbFileTransfer(it) }
                            )
                        }
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                enabled = !adminBusy,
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
                                onClick = { dialog = DhizukuDialog.SuspendApps }
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.dhizuku_allowed_apps),
                    style = MaterialTheme.typography.titleMedium
                )
            }

            if (state.grants.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.dhizuku_allowed_apps_none),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                item {
                    SegmentedColumn {
                        state.grants.forEach { (pkg, uid) ->
                            val label = labels[pkg] ?: pkg
                            item {
                                SegmentedListItem(
                                    centerSlots = true,
                                    headlineContent = { Text(label) },
                                    supportingContent = { Text(pkg) },
                                    trailingContent = {
                                        PillButtonQuiet(onClick = { dialog = DhizukuDialog.Revoke(pkg, uid, label) }) {
                                            Text(stringResource(R.string.dhizuku_allowed_apps_revoke))
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.dhizuku_version, DhizukuMode.VERSION_NAME, DhizukuMode.VERSION_CODE),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }

    when (val shown = dialog) {
        null -> Unit
        is DhizukuDialog.Setup -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_setup_title)) },
                text = { Text(stringResource(R.string.dhizuku_setup_choice_message)) },
                confirmButton = {
                    PillButton(onClick = {
                        dialog = null
                        requestDeviceOwnerActivation()
                    }) { Text(stringResource(R.string.dhizuku_setup_activate_now)) }
                },
                dismissButton = {
                    PillButtonQuiet(onClick = { dialog = DhizukuDialog.SetupCommand(shown.command) }) {
                        Text(stringResource(R.string.dhizuku_setup_use_computer))
                    }
                    PillButtonQuiet(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            )
        }
        is DhizukuDialog.SetupCommand -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_setup_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.dhizuku_setup_message))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest
                        ) {
                            SelectionContainer {
                                Text(
                                    text = shown.command,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        if (!state.canActivate) {
                            Text(
                                text = stringResource(R.string.dhizuku_server_unavailable),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                confirmButton = {
                    PillButton(onClick = { copyCommand(shown.command) }) {
                        Text(stringResource(R.string.dhizuku_setup_copy))
                    }
                },
                dismissButton = {
                    PillButtonQuiet(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            )
        }
        is DhizukuDialog.ConfirmActivation -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_activate_confirm_title)) },
                text = { Text(stringResource(R.string.dhizuku_activate_confirm_message)) },
                confirmButton = {
                    PillButton(onClick = {
                        dialog = null
                        runActivation(shown.mode)
                    }) { Text(stringResource(R.string.dhizuku_setup_activate_now)) }
                },
                dismissButton = {
                    PillButtonQuiet(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            )
        }
        DhizukuDialog.ConfirmLimited -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_limited_mode_title)) },
                text = { Text(stringResource(R.string.dhizuku_limited_mode_message)) },
                confirmButton = {
                    PillButton(onClick = {
                        dialog = null
                        runActivation(OwnerActivation.Mode.PROFILE_OWNER)
                    }) { Text(stringResource(R.string.dhizuku_limited_mode_activate)) }
                },
                dismissButton = {
                    PillButtonQuiet(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            )
        }
        is DhizukuDialog.OtherUsers -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_activate_other_users_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.dhizuku_activate_other_users_message,
                            shown.others.joinToString("\n") { "- $it" }
                        )
                    )
                },
                confirmButton = {
                    PillButton(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.ok))
                    }
                },
                dismissButton = {
                    if (state.limitedMode) {
                        PillButtonQuiet(onClick = { dialog = DhizukuDialog.ConfirmLimited }) {
                            Text(stringResource(R.string.dhizuku_limited_mode_use))
                        }
                    }
                }
            )
        }
        DhizukuDialog.OtherUsersUnknown -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_other_users_failed_title)) },
                text = { Text(stringResource(R.string.dhizuku_other_users_failed_message)) },
                confirmButton = {
                    PillButton(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            )
        }
        DhizukuDialog.ConfirmClearOwner -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = {
                    Text(
                        stringResource(
                            if (state.profileOwner) R.string.dhizuku_clear_profile_owner_title
                            else R.string.dhizuku_clear_owner_title
                        )
                    )
                },
                text = {
                    Text(
                        stringResource(
                            if (state.profileOwner) R.string.dhizuku_clear_profile_owner_message
                            else R.string.dhizuku_clear_owner_message
                        )
                    )
                },
                confirmButton = {
                    PillButton(onClick = {
                        dialog = null
                        clearOwner()
                    }) { Text(stringResource(R.string.dhizuku_clear_owner_confirm)) }
                },
                dismissButton = {
                    PillButtonQuiet(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            )
        }
        is DhizukuDialog.Leftovers -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_clear_owner_leftovers_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.dhizuku_clear_owner_leftovers_message,
                            shown.items.joinToString("\n") { "- $it" }
                        )
                    )
                },
                confirmButton = {
                    PillButton(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            )
        }
        is DhizukuDialog.Revoke -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_apps_revoke_title)) },
                text = { Text(stringResource(R.string.dhizuku_apps_revoke_message, shown.label)) },
                confirmButton = {
                    PillButton(onClick = {
                        dialog = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                DhizukuGrants.revoke(shown.packageName, shown.uid)
                            }
                            toast(context.getString(R.string.dhizuku_allowed_apps_revoked, shown.label))
                            refresh++
                        }
                    }) { Text(stringResource(R.string.dhizuku_allowed_apps_revoke)) }
                },
                dismissButton = {
                    PillButtonQuiet(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            )
        }
        DhizukuDialog.SuspendApps -> {
            SuspendAppsDialog(
                onDismiss = { dialog = null },
                onApply = { selected ->
                    dialog = null
                    saveSuspendedApps(selected)
                }
            )
        }
        is DhizukuDialog.Failure -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_activate_failed_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.dhizuku_activate_failed_message,
                            shown.output.ifBlank { "-" }
                        )
                    )
                },
                confirmButton = {
                    PillButton(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            )
        }
    }
}
