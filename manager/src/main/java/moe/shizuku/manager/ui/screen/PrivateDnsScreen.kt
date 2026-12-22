package moe.shizuku.manager.ui.screen

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.manage.PrivateDns
import moe.shizuku.manager.manage.PrivateDnsBackup
import moe.shizuku.manager.manage.PrivateDnsPresets
import moe.shizuku.manager.start.canWriteSecureSettings
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.televisionTextInput

/**
 * The Private DNS screen in Labs.
 *
 * The mode rows and the saved hostnames write the phone's global Private DNS setting. The list of
 * saved profiles is this app's own record and is not the same thing as the active setting: a
 * hostname set from Android Settings shows here as the current DNS even if it is not in the list,
 * and the tile reads the setting rather than the list.
 *
 * Profiles can be added, edited and deleted, and imported or exported in the backup format
 * QuickTile Settings uses. The list itself is kept in the app's preferences, so the general
 * settings backup already carries it as well.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivateDnsScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var version by remember { mutableIntStateOf(0) }
    var firstResume by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf<PrivateDns.State?>(null) }
    var profiles by remember { mutableStateOf(emptyList<PrivateDns.Profile>()) }
    var canWrite by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var actionsMenu by remember { mutableStateOf(false) }
    var profileMenuFor by remember { mutableStateOf<String?>(null) }

    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<PrivateDns.Profile?>(null) }
    var deleting by remember { mutableStateOf<PrivateDns.Profile?>(null) }
    var pendingReplace by remember { mutableStateOf<PrivateDnsBackup.Decoded?>(null) }
    var nameField by remember { mutableStateOf("") }
    var hostField by remember { mutableStateOf("") }
    var showErrors by remember { mutableStateOf(false) }
    var presetMenuOpen by remember { mutableStateOf(false) }
    var dialogTesting by remember { mutableStateOf(false) }
    var dialogTestResult by remember { mutableStateOf<Boolean?>(null) }
    var testingId by remember { mutableStateOf<String?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (firstResume) firstResume = false else version++
    }

    LaunchedEffect(version) {
        val read = withContext(Dispatchers.IO) {
            Triple(
                PrivateDns.readState(context),
                PrivateDns.profiles(),
                runCatching { context.canWriteSecureSettings() }.getOrDefault(false)
            )
        }
        state = read.first
        profiles = read.second
        canWrite = read.third
        loaded = true
    }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun applyTarget(target: PrivateDns.State, label: String) {
        if (busy) return
        scope.launch {
            busy = true
            val ok = withContext(Dispatchers.IO) {
                PrivateDns.applyState(context.applicationContext, target)
            }
            busy = false
            toast(
                if (ok) context.getString(R.string.private_dns_applied, label)
                else context.getString(R.string.private_dns_apply_failed)
            )
            version++
        }
    }

    fun testProfile(profile: PrivateDns.Profile) {
        if (testingId != null) return
        testingId = profile.id
        scope.launch {
            val reachable = PrivateDns.isReachable(profile.hostname)
            testingId = null
            toast(
                context.getString(
                    if (reachable) R.string.private_dns_reachable
                    else R.string.private_dns_unreachable,
                    profile.name
                )
            )
        }
    }

    fun testEditorHost() {
        val host = PrivateDns.normalizeHostname(hostField)
        val problem = PrivateDns.hostnameProblem(hostField)
        if (problem != PrivateDns.HostnameProblem.NONE ||
            PrivateDns.hasHostname(profiles, host, exceptId = editing?.id)
        ) {
            showErrors = true
            return
        }
        val testedHost = host
        scope.launch {
            dialogTesting = true
            dialogTestResult = null
            val reachable = PrivateDns.isReachable(testedHost)
            dialogTesting = false
            if (PrivateDns.normalizeHostname(hostField) == testedHost) {
                dialogTestResult = reachable
            }
        }
    }

    fun saveEditor() {
        val name = nameField.trim()
        val host = PrivateDns.normalizeHostname(hostField)
        if (name.isEmpty() || !PrivateDns.isValidHostname(host)) return
        val old = editing
        if (PrivateDns.hasHostname(profiles, host, exceptId = old?.id)) return
        val wasActive = old != null && PrivateDns.isActive(state, old)
        val creatingCustom = old == null || old.isPredefined
        if (creatingCustom &&
            profiles.count { !it.isPredefined } >= PrivateDns.MAX_CUSTOM_PROFILES
        ) {
            toast(context.getString(R.string.private_dns_profiles_full))
            return
        }

        scope.launch {
            busy = true
            val outcome = withContext(Dispatchers.IO) {
                val saved = if (old == null) {
                    PrivateDns.addProfile(name, host)
                } else {
                    PrivateDns.updateProfile(old.id, name, host)
                } ?: return@withContext null
                // Editing the profile that is in force applies the new hostname at once, so the
                // phone does not keep pointing at the value that was just replaced.
                val applied = if (wasActive) {
                    PrivateDns.applyState(
                        context.applicationContext,
                        PrivateDns.State(PrivateDns.Mode.HOSTNAME, saved.hostname)
                    )
                } else {
                    true
                }
                saved to applied
            }
            busy = false
            if (outcome == null) {
                toast(context.getString(R.string.private_dns_action_failed))
                return@launch
            }
            val (saved, applied) = outcome
            adding = false
            editing = null
            toast(
                if (applied) context.getString(R.string.private_dns_saved, saved.name)
                else context.getString(R.string.private_dns_apply_failed)
            )
            version++
        }
    }

    fun deleteProfile(profile: PrivateDns.Profile) {
        deleting = null
        scope.launch {
            busy = true
            val removed = withContext(Dispatchers.IO) { PrivateDns.deleteProfile(profile.id) }
            busy = false
            toast(
                if (removed) context.getString(R.string.private_dns_deleted, profile.name)
                else context.getString(R.string.private_dns_action_failed)
            )
            version++
        }
    }

    fun commitImport(decoded: PrivateDnsBackup.Decoded) {
        scope.launch {
            busy = true
            withContext(Dispatchers.IO) { PrivateDns.replaceProfiles(decoded.profiles) }
            busy = false
            val message = if (decoded.skipped > 0) {
                context.getString(
                    R.string.private_dns_imported_skipped,
                    decoded.profiles.size,
                    decoded.skipped
                )
            } else {
                context.getString(R.string.private_dns_imported, decoded.profiles.size)
            }
            toast(message)
            version++
        }
    }

    val createFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val sorted = PrivateDns.sortedProfiles(profiles)
        scope.launch {
            busy = true
            val message = withContext(Dispatchers.IO) {
                val text = PrivateDnsBackup.encodeExport(
                    profiles = sorted,
                    nowMillis = System.currentTimeMillis(),
                    requireUnlock = ShizukuSettings.getSecureQuickTiles()
                )
                val written = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(text.toByteArray(Charsets.UTF_8))
                    } != null
                }.getOrDefault(false)
                if (written) {
                    context.getString(R.string.private_dns_exported, sorted.size)
                } else {
                    context.getString(R.string.private_dns_unwritable)
                }
            }
            busy = false
            toast(message)
        }
    }

    val openFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val decoded = withContext(Dispatchers.IO) {
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    }
                }.getOrNull()
                text?.let { PrivateDnsBackup.decode(it) }
            }
            busy = false
            when {
                decoded == null -> toast(context.getString(R.string.private_dns_import_unreadable))
                decoded.profiles.isEmpty() ->
                    toast(context.getString(R.string.private_dns_import_empty))

                profiles.isEmpty() -> commitImport(decoded)
                else -> pendingReplace = decoded
            }
        }
    }

    val sortedProfiles = remember(profiles) { PrivateDns.sortedProfiles(profiles) }
    val currentState = state
    val activeHost = currentState?.takeIf { it.mode == PrivateDns.Mode.HOSTNAME }
        ?.hostname.orEmpty()
    val unsavedCurrent = activeHost.isNotEmpty() &&
        PrivateDns.activeProfile(currentState, profiles) == null

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.tab_private_dns)) },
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
                Box {
                    IconButton(onClick = { actionsMenu = true }) {
                        Icon(
                            Icons.Outlined.MoreVert,
                            contentDescription = stringResource(R.string.private_dns_actions)
                        )
                    }
                    DropdownMenu(
                        expanded = actionsMenu,
                        onDismissRequest = { actionsMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.private_dns_import)) },
                            onClick = {
                                actionsMenu = false
                                openFile.launch(arrayOf("*/*"))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.private_dns_export)) },
                            onClick = {
                                actionsMenu = false
                                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                                    .format(Date())
                                createFile.launch("shizuku-private-dns-$stamp.json")
                            }
                        )
                    }
                }
            }
        )

        if (!PrivateDns.isSupported()) {
            CenteredMessage {
                Text(
                    text = stringResource(R.string.private_dns_unsupported),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            return@Column
        }

        if (!loaded) {
            CenteredMessage { LoadingIndicator() }
        } else {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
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
                        text = privateDnsSummary(state, profiles),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }

                if (unsavedCurrent) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.private_dns_current_unsaved),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp)
                            )
                            PillButtonQuiet(
                                onClick = {
                                    editing = null
                                    adding = true
                                    nameField = ""
                                    hostField = activeHost
                                    showErrors = false
                                    presetMenuOpen = false
                                    dialogTesting = false
                                    dialogTestResult = null
                                },
                                enabled = !busy
                            ) {
                                Text(stringResource(R.string.private_dns_save_current))
                            }
                        }
                    }
                }

                if (!canWrite) {
                    item {
                        Text(
                            text = stringResource(R.string.private_dns_needs_permission),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }

                item {
                    Text(
                        text = stringResource(R.string.private_dns_mode_title),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }

                item {
                    SegmentedColumn {
                        item {
                            ChoiceRow(
                                selected = state?.mode == PrivateDns.Mode.OFF,
                                label = stringResource(R.string.private_dns_off),
                                supporting = stringResource(R.string.private_dns_off_summary),
                                enabled = !busy,
                                onClick = {
                                    applyTarget(
                                        PrivateDns.State(PrivateDns.Mode.OFF),
                                        context.getString(R.string.private_dns_off)
                                    )
                                }
                            )
                        }
                        item {
                            ChoiceRow(
                                selected = state?.mode == PrivateDns.Mode.AUTO,
                                label = stringResource(R.string.private_dns_auto),
                                supporting = stringResource(R.string.private_dns_auto_summary),
                                enabled = !busy,
                                onClick = {
                                    applyTarget(
                                        PrivateDns.State(PrivateDns.Mode.AUTO),
                                        context.getString(R.string.private_dns_auto)
                                    )
                                }
                            )
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            Text(
                                text = stringResource(R.string.private_dns_profiles),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = stringResource(R.string.private_dns_profiles_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        PillButton(
                            onClick = {
                                editing = null
                                adding = true
                                nameField = ""
                                hostField = ""
                                showErrors = false
                                presetMenuOpen = false
                                dialogTesting = false
                                dialogTestResult = null
                            },
                            enabled = !busy
                        ) {
                            Text(stringResource(R.string.private_dns_add))
                        }
                    }
                }

                if (sortedProfiles.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.private_dns_profiles_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                } else {
                    item {
                        SegmentedColumn {
                            sortedProfiles.forEach { profile ->
                                item {
                                    ProfileRow(
                                        profile = profile,
                                        active = PrivateDns.isActive(state, profile),
                                        busy = busy,
                                        testing = testingId == profile.id,
                                        testEnabled = testingId == null,
                                        menuOpen = profileMenuFor == profile.id,
                                        onSelect = {
                                            applyTarget(
                                                PrivateDns.State(
                                                    PrivateDns.Mode.HOSTNAME,
                                                    profile.hostname
                                                ),
                                                profile.name
                                            )
                                        },
                                        onMenuOpen = { profileMenuFor = profile.id },
                                        onMenuDismiss = { profileMenuFor = null },
                                        onEdit = {
                                            profileMenuFor = null
                                            editing = profile
                                            adding = false
                                            nameField = profile.name
                                            hostField = profile.hostname
                                            showErrors = false
                                            presetMenuOpen = false
                                            dialogTesting = false
                                            dialogTestResult = null
                                        },
                                        onTest = {
                                            profileMenuFor = null
                                            testProfile(profile)
                                        },
                                        onDelete = {
                                            profileMenuFor = null
                                            deleting = profile
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (adding || editing != null) {
        val isEdit = editing != null
        val nameOk = nameField.trim().isNotEmpty()
        val hostProblem = PrivateDns.hostnameProblem(hostField)
        val duplicateHost = hostProblem == PrivateDns.HostnameProblem.NONE &&
            PrivateDns.hasHostname(
                profiles,
                PrivateDns.normalizeHostname(hostField),
                exceptId = editing?.id
            )
        val hostOk = hostProblem == PrivateDns.HostnameProblem.NONE && !duplicateHost

        AppAlertDialog(
            onDismissRequest = {
                if (!busy) {
                    adding = false
                    editing = null
                    presetMenuOpen = false
                    dialogTesting = false
                    dialogTestResult = null
                }
            },
            title = {
                Text(
                    stringResource(
                        if (isEdit) R.string.private_dns_edit else R.string.private_dns_add
                    )
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        PillButtonQuiet(
                            onClick = { presetMenuOpen = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.private_dns_choose_preset))
                        }
                        DropdownMenu(
                            expanded = presetMenuOpen,
                            onDismissRequest = { presetMenuOpen = false }
                        ) {
                            PrivateDnsPresets.all.forEach { preset ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(preset.name)
                                            Text(
                                                preset.hostname,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        nameField = preset.name
                                        hostField = preset.hostname
                                        showErrors = false
                                        presetMenuOpen = false
                                        dialogTesting = false
                                        dialogTestResult = null
                                    }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = nameField,
                        onValueChange = {
                            nameField = it.take(PrivateDns.MAX_PROFILE_NAME_LENGTH)
                        },
                        singleLine = true,
                        enabled = !busy,
                        label = { Text(stringResource(R.string.private_dns_name)) },
                        isError = showErrors && !nameOk,
                        supportingText = if (showErrors && !nameOk) {
                            { Text(stringResource(R.string.private_dns_name_required)) }
                        } else {
                            null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .televisionTextInput()
                    )
                    OutlinedTextField(
                        value = hostField,
                        onValueChange = {
                            hostField = it
                            dialogTestResult = null
                        },
                        singleLine = true,
                        enabled = !busy,
                        label = { Text(stringResource(R.string.private_dns_hostname)) },
                        isError = showErrors && !hostOk,
                        supportingText = {
                            Text(
                                when {
                                    showErrors && duplicateHost -> stringResource(
                                        R.string.private_dns_hostname_duplicate
                                    )

                                    showErrors && hostProblem != PrivateDns.HostnameProblem.NONE ->
                                        stringResource(hostnameProblemRes(hostProblem))

                                    else -> stringResource(R.string.private_dns_hostname_hint)
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .televisionTextInput()
                    )
                    PillButtonQuiet(
                        onClick = { testEditorHost() },
                        enabled = !busy && !dialogTesting && hostOk,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.private_dns_test))
                    }
                    when {
                        dialogTesting -> Text(
                            text = stringResource(R.string.private_dns_testing),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        dialogTestResult != null -> Text(
                            text = stringResource(
                                if (dialogTestResult == true) {
                                    R.string.private_dns_test_reachable
                                } else {
                                    R.string.private_dns_test_unreachable
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (dialogTestResult == true) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                }
            },
            confirmButton = {
                PillButton(
                    enabled = !busy,
                    onClick = {
                        showErrors = true
                        if (nameOk && hostOk) saveEditor()
                    }
                ) {
                    Text(stringResource(R.string.private_dns_save))
                }
            },
            dismissButton = {
                PillButtonQuiet(
                    enabled = !busy,
                    onClick = {
                        adding = false
                        editing = null
                        presetMenuOpen = false
                        dialogTesting = false
                        dialogTestResult = null
                    }
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    deleting?.let { profile ->
        AppAlertDialog(
            onDismissRequest = { if (!busy) deleting = null },
            title = { Text(stringResource(R.string.private_dns_delete)) },
            text = {
                Text(
                    stringResource(R.string.private_dns_delete_message, profile.name),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                PillButton(
                    enabled = !busy,
                    onClick = { deleteProfile(profile) }
                ) {
                    Text(stringResource(R.string.private_dns_delete))
                }
            },
            dismissButton = {
                PillButtonQuiet(
                    enabled = !busy,
                    onClick = { deleting = null }
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    pendingReplace?.let { decoded ->
        AppAlertDialog(
            onDismissRequest = { pendingReplace = null },
            title = { Text(stringResource(R.string.private_dns_import_replace_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.private_dns_import_replace_message,
                        profiles.size,
                        decoded.profiles.size
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                PillButton(onClick = {
                    pendingReplace = null
                    commitImport(decoded)
                }) {
                    Text(stringResource(R.string.private_dns_import))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { pendingReplace = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

/** One saved profile: tapping the row switches to it, and its menu edits or deletes it. */
@Composable
private fun ProfileRow(
    profile: PrivateDns.Profile,
    active: Boolean,
    busy: Boolean,
    testing: Boolean,
    testEnabled: Boolean,
    menuOpen: Boolean,
    onSelect: () -> Unit,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    SegmentedListItem(
        leadingContent = {
            RadioButton(selected = active, onClick = null, enabled = !busy)
        },
        headlineContent = { Text(profile.name) },
        supportingContent = { Text(profile.hostname) },
        trailingContent = {
            if (testing) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LoadingIndicator(modifier = Modifier.size(24.dp))
                }
            } else {
                Box {
                    IconButton(
                        onClick = onMenuOpen,
                        enabled = !busy
                    ) {
                        Icon(
                            Icons.Outlined.MoreVert,
                            contentDescription = stringResource(
                                R.string.private_dns_profile_actions,
                                profile.name
                            )
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = onMenuDismiss) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.private_dns_edit)) },
                            onClick = onEdit
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.private_dns_test)) },
                            enabled = testEnabled,
                            onClick = onTest
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.private_dns_delete)) },
                            onClick = onDelete
                        )
                    }
                }
            }
        },
        enabled = !busy,
        onClick = if (testing) null else onSelect
    )
}

@StringRes
private fun hostnameProblemRes(problem: PrivateDns.HostnameProblem): Int = when (problem) {
    PrivateDns.HostnameProblem.EMPTY -> R.string.private_dns_hostname_empty
    PrivateDns.HostnameProblem.IP_ADDRESS -> R.string.private_dns_hostname_ip
    PrivateDns.HostnameProblem.URL_SCHEME -> R.string.private_dns_hostname_scheme
    PrivateDns.HostnameProblem.URL_PATH -> R.string.private_dns_hostname_path
    PrivateDns.HostnameProblem.PORT -> R.string.private_dns_hostname_port
    PrivateDns.HostnameProblem.INVALID, PrivateDns.HostnameProblem.NONE ->
        R.string.private_dns_hostname_invalid
}
