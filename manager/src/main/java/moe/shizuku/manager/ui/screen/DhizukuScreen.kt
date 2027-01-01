@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import moe.shizuku.manager.ui.component.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import moe.shizuku.manager.dhizuku.DhizukuAdminReceiver
import moe.shizuku.manager.dhizuku.DhizukuGrants
import moe.shizuku.manager.dhizuku.DhizukuMode
import moe.shizuku.manager.dhizuku.OwnerActivation
import moe.shizuku.manager.dhizuku.OwnershipTransfer
import moe.shizuku.manager.ui.Detail
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.ExpressiveTopAppBar
import moe.shizuku.manager.ui.televisionReturnFocus

private data class DhizukuUiState(
    val active: Boolean = false,
    val profileOwner: Boolean = false,
    val limitedMode: Boolean = false,
    val grants: List<Pair<String, Int>> = emptyList(),
    val canActivate: Boolean = false
)

/** The dialog that is open over the screen, if any. */
private sealed interface DhizukuDialog {
    data class SetupCommand(val command: String) : DhizukuDialog
    data class ConfirmActivation(val mode: OwnerActivation.Mode) : DhizukuDialog
    object ConfirmLimited : DhizukuDialog
    data class OtherUsers(val others: List<String>) : DhizukuDialog
    object OtherUsersUnknown : DhizukuDialog
    object ConfirmClearOwner : DhizukuDialog
    data class TransferTargets(val targets: List<OwnershipTransfer.Target>) : DhizukuDialog
    object NoTransferTargets : DhizukuDialog
    data class ConfirmTransfer(val target: OwnershipTransfer.Target) : DhizukuDialog
    data class TransferFailure(val output: String) : DhizukuDialog
    object Help : DhizukuDialog
    data class Leftovers(val items: List<String>) : DhizukuDialog
    data class Failure(val output: String) : DhizukuDialog
    object OemRestricted : DhizukuDialog
}

/**
 * Dhizuku settings, ported from ShizukuPlus.
 *
 * Shows whether this app is the Device Owner, lets Shizuku activate it from the phone when
 * possible, opens the Allowed apps screen for the Dhizuku grants, and opens Dhizuku Labs for the
 * Device Owner controls. Those grants are separate from the app's Shizuku grants, so changing one
 * here does not touch Shizuku access.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DhizukuScreen(
    bottomPadding: Dp,
    onBack: () -> Unit,
    onOpenLabs: () -> Unit,
    onOpenGrants: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf(DhizukuUiState()) }
    var busy by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<DhizukuDialog?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    LaunchedEffect(refresh) {
        state =
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                val active = OwnerActivation.isOwner(appContext)
                val profileOwner = OwnerActivation.isProfileOwner(appContext)
                DhizukuMode.syncSharingWithOwner(appContext)
                DhizukuUiState(
                    active = active,
                    profileOwner = profileOwner,
                    limitedMode = ShizukuSettings.isDhizukuLimitedModeEnabled(),
                    grants = DhizukuGrants.all(),
                    canActivate = OwnerActivation.serverCanActivate()
                )
            }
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
            } else if (OwnerActivation.isOemOwnerRestricted(result.output)) {
                dialog = DhizukuDialog.OemRestricted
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

    fun chooseTransferTarget() {
        if (busy || !state.active || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        busy = true
        val appContext = context.applicationContext
        scope.launch {
            val found =
                withContext(Dispatchers.IO) {
                    runCatching { OwnershipTransfer.targets(appContext) }
                }
            val failure = found.exceptionOrNull()
            val targets = found.getOrNull()
            busy = false
            dialog =
                when {
                    failure != null ->
                        DhizukuDialog.TransferFailure(
                            failure.message ?: failure.javaClass.simpleName
                        )
                    targets.isNullOrEmpty() -> DhizukuDialog.NoTransferTargets
                    else -> DhizukuDialog.TransferTargets(targets)
                }
        }
    }

    fun transferOwnership(target: OwnershipTransfer.Target) {
        if (busy || !state.active || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        busy = true
        val appContext = context.applicationContext
        scope.launch {
            val failure =
                withContext(Dispatchers.IO) {
                    runCatching { OwnershipTransfer.transfer(appContext, target.component) }
                        .exceptionOrNull()
                }
            busy = false
            if (failure == null) {
                DhizukuMode.onOwnerRemoved()
                OwnerActivation.clearBaseline()
                toast(context.getString(R.string.dhizuku_transfer_success, target.label), long = true)
                refresh++
            } else {
                dialog = DhizukuDialog.TransferFailure(failure.message ?: failure.javaClass.simpleName)
            }
        }
    }

    fun copyCommand(command: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("dpm command", command))
        toast(context.getString(R.string.dhizuku_setup_copied))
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

    Column(
        modifier = Modifier
            .fillMaxSize()
    ) {
        ExpressiveTopAppBar(
            flexible = false,
            title = { Text(stringResource(R.string.tools_dhizuku)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
            actions = {
                IconButton(onClick = { dialog = DhizukuDialog.Help }) {
                    Icon(
                        Icons.AutoMirrored.Outlined.HelpOutline,
                        contentDescription = stringResource(R.string.settings_help)
                    )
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
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!state.active) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(
                                onClick = { requestDeviceOwnerActivation() },
                                enabled = state.canActivate && !busy
                            ) {
                                Text(stringResource(R.string.dhizuku_setup_activate_now))
                            }
                            PillButtonQuiet(onClick = { dialog = DhizukuDialog.SetupCommand(setupCommand()) }) {
                                Text(stringResource(R.string.dhizuku_setup_button))
                            }
                        }
                    } else {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                shapes = ButtonDefaults.shapes(),
                                onClick = { chooseTransferTarget() },
                                enabled = !busy
                            ) {
                                Text(stringResource(R.string.dhizuku_transfer_owner))
                            }
                        }
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            shapes = ButtonDefaults.shapes(),
                            onClick = { dialog = DhizukuDialog.ConfirmClearOwner },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            )
                        ) {
                            Text(stringResource(R.string.dhizuku_uninstall))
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
                            modifier = Modifier.televisionReturnFocus(Detail.DHIZUKU_LABS),
                            centerSlots = true,
                            leadingContent = { Icon(Icons.Outlined.Science, contentDescription = null) },
                            headlineContent = { Text(stringResource(R.string.dhizuku_labs_title)) },
                            supportingContent = { Text(stringResource(R.string.dhizuku_labs_summary)) },
                            trailingContent = {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null
                                )
                            },
                            onClick = onOpenLabs
                        )
                    }
                }
            }

            item {
                SegmentedColumn {
                    item {
                        SegmentedListItem(
                            modifier = Modifier.televisionReturnFocus(Detail.DHIZUKU_GRANTS),
                            centerSlots = true,
                            leadingContent = { Icon(Icons.Outlined.Apps, contentDescription = null) },
                            headlineContent = { Text(stringResource(R.string.dhizuku_allowed_apps)) },
                            supportingContent = {
                                Text(
                                    if (state.grants.isEmpty()) {
                                        stringResource(R.string.dhizuku_allowed_apps_none)
                                    } else {
                                        pluralStringResource(
                                            R.plurals.dhizuku_allowed_count,
                                            state.grants.size,
                                            state.grants.size
                                        )
                                    }
                                )
                            },
                            trailingContent = {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null
                                )
                            },
                            onClick = onOpenGrants
                        )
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
        is DhizukuDialog.SetupCommand -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_setup_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.dhizuku_setup_message))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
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
        DhizukuDialog.Help -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_help_title)) },
                text = { Text(stringResource(R.string.dhizuku_help_message)) },
                confirmButton = {
                    PillButton(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            )
        }
        is DhizukuDialog.TransferTargets -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_transfer_owner)) },
                text = {
                    val targets = shown.targets
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.dhizuku_transfer_pick_message),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                        targets.forEach { target ->
                            ChoiceRow(
                                selected = false,
                                label = target.label,
                                supporting = target.component.packageName,
                                leading = { AppIcon(target.component.packageName) },
                                onClick = { dialog = DhizukuDialog.ConfirmTransfer(target) }
                            )
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    PillButtonQuiet(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            )
        }
        DhizukuDialog.NoTransferTargets -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_transfer_none_title)) },
                text = { Text(stringResource(R.string.dhizuku_transfer_none_message)) },
                confirmButton = {
                    PillButton(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            )
        }
        is DhizukuDialog.ConfirmTransfer -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = {
                    Text(stringResource(R.string.dhizuku_transfer_confirm_title, shown.target.label))
                },
                text = { Text(stringResource(R.string.dhizuku_transfer_confirm_message)) },
                confirmButton = {
                    PillButton(onClick = {
                        dialog = null
                        transferOwnership(shown.target)
                    }) { Text(stringResource(R.string.dhizuku_transfer_action)) }
                },
                dismissButton = {
                    PillButtonQuiet(onClick = { dialog = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                }
            )
        }
        is DhizukuDialog.TransferFailure -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_transfer_failed_title)) },
                text = {
                    Text(stringResource(R.string.dhizuku_transfer_failed_message, shown.output))
                },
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
                    }) { Text(stringResource(R.string.dhizuku_uninstall)) }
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
        DhizukuDialog.OemRestricted -> {
            AppAlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.dhizuku_activate_restricted_title)) },
                text = { Text(stringResource(R.string.dhizuku_activate_restricted_message)) },
                confirmButton = {
                    if (state.limitedMode) {
                        PillButton(onClick = { dialog = DhizukuDialog.ConfirmLimited }) {
                            Text(stringResource(R.string.dhizuku_limited_mode_use))
                        }
                    } else {
                        PillButton(onClick = { dialog = null }) {
                            Text(stringResource(android.R.string.ok))
                        }
                    }
                },
                dismissButton = {
                    if (state.limitedMode) {
                        PillButtonQuiet(onClick = { dialog = null }) {
                            Text(stringResource(android.R.string.cancel))
                        }
                    }
                }
            )
        }
    }
}
