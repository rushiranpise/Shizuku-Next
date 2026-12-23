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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AdminPanelSettings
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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
    val canActivate: Boolean = false
)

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
                DhizukuUiState(
                    active = OwnerActivation.isOwner(appContext),
                    profileOwner = OwnerActivation.isProfileOwner(appContext),
                    modeEnabled = ShizukuSettings.isDhizukuModeEnabled(),
                    limitedMode = ShizukuSettings.isDhizukuLimitedModeEnabled(),
                    grants = grants,
                    canActivate = OwnerActivation.serverCanActivate()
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
            val result = withContext(Dispatchers.IO) { OwnerActivation.activate(appContext, mode) }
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
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.dhizuku_activate_failed_title)
                    .setMessage(context.getString(R.string.dhizuku_activate_failed_message, result.output.ifBlank { "-" }))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
    }

    fun confirmActivation(mode: OwnerActivation.Mode) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.dhizuku_activate_confirm_title)
            .setMessage(R.string.dhizuku_activate_confirm_message)
            .setPositiveButton(R.string.dhizuku_setup_activate_now) { _, _ -> runActivation(mode) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun confirmLimitedMode() {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.dhizuku_limited_mode_title)
            .setMessage(R.string.dhizuku_limited_mode_message)
            .setPositiveButton(R.string.dhizuku_limited_mode_activate) { _, _ -> runActivation(OwnerActivation.Mode.PROFILE_OWNER) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun showOtherUsersBlocked(others: List<String>?) {
        val builder =
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.dhizuku_activate_other_users_title)
                .setMessage(
                    context.getString(
                        R.string.dhizuku_activate_other_users_message,
                        others?.joinToString("\n") { "- $it" } ?: "-"
                    )
                ).setPositiveButton(android.R.string.ok, null)
        if (others != null && state.limitedMode) {
            builder.setNeutralButton(R.string.dhizuku_limited_mode_use) { _, _ -> confirmLimitedMode() }
        }
        builder.show()
    }

    fun requestDeviceOwnerActivation() {
        if (busy) return
        scope.launch {
            val others = withContext(Dispatchers.IO) { OwnerActivation.otherUsers() }
            if (others == null || others.isNotEmpty()) {
                showOtherUsersBlocked(others)
            } else {
                confirmActivation(OwnerActivation.Mode.DEVICE_OWNER)
            }
        }
    }

    fun showSetupDialog() {
        val component = "${context.packageName}/${DhizukuAdminReceiver::class.java.name}"
        val command = "adb shell dpm set-device-owner $component"
        val builder =
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.dhizuku_setup_title)
                .setMessage(context.getString(R.string.dhizuku_setup_message, command))
                .setPositiveButton(R.string.dhizuku_setup_copy) { _, _ ->
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("dpm command", command))
                    toast(context.getString(R.string.dhizuku_setup_copied))
                }.setNegativeButton(android.R.string.cancel, null)
        if (state.canActivate) {
            builder.setNeutralButton(R.string.dhizuku_setup_activate_now) { _, _ -> requestDeviceOwnerActivation() }
        }
        builder.show()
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
            ShizukuSettings.setDhizukuModeEnabled(false)
            toast(context.getString(R.string.dhizuku_clear_owner_success), long = true)
            refresh++
            delay(2_000)
            val left = withContext(Dispatchers.IO) { OwnerActivation.leftoverLimits(appContext) }
            if (left.isEmpty()) {
                OwnerActivation.clearBaseline()
            } else {
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.dhizuku_clear_owner_leftovers_title)
                    .setMessage(
                        context.getString(
                            R.string.dhizuku_clear_owner_leftovers_message,
                            left.joinToString("\n") { "- $it" }
                        )
                    ).setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
    }

    fun showClearOwnerDialog() {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.dhizuku_clear_owner_title)
            .setMessage(R.string.dhizuku_clear_owner_message)
            .setPositiveButton(R.string.dhizuku_clear_owner_confirm) { _, _ -> clearOwner() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun showRevokeDialog(packageName: String, uid: Int, label: String) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.dhizuku_apps_revoke_title)
            .setMessage(context.getString(R.string.dhizuku_apps_revoke_message, label))
            .setPositiveButton(R.string.dhizuku_allowed_apps_revoke) { _, _ ->
                scope.launch {
                    withContext(Dispatchers.IO) { DhizukuGrants.revoke(packageName, uid) }
                    toast(context.getString(R.string.dhizuku_allowed_apps_revoked, label))
                    refresh++
                }
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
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
                            headlineContent = { Text(stringResource(R.string.dhizuku_mode_switch)) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        if (state.modeEnabled) R.string.dhizuku_mode_on_summary
                                        else R.string.dhizuku_mode_off_summary
                                    )
                                )
                            },
                            switchState = state.modeEnabled,
                            onSwitchChange = { checked ->
                                if (!state.active) {
                                    showSetupDialog()
                                } else {
                                    ShizukuSettings.setDhizukuModeEnabled(checked)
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
                            PillButtonQuiet(onClick = { showSetupDialog() }) {
                                Text(stringResource(R.string.dhizuku_setup_button))
                            }
                        } else {
                            PillButtonQuiet(onClick = { showClearOwnerDialog() }, enabled = !busy) {
                                Text(stringResource(R.string.dhizuku_clear_owner_title))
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
                                        PillButtonQuiet(onClick = { showRevokeDialog(pkg, uid, label) }) {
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
}
