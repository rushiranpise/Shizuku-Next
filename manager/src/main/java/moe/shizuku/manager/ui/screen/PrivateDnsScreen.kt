@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import moe.shizuku.manager.start.canWriteSecureSettings
import moe.shizuku.manager.ui.component.CenteredMessage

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
    var profileMenuFor by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<PrivateDnsEditorState?>(null) }
    var deleting by remember { mutableStateOf<PrivateDns.Profile?>(null) }
    var pendingReplace by remember { mutableStateOf<PrivateDnsBackup.Decoded?>(null) }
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

    fun openEditor(
        profile: PrivateDns.Profile? = null,
        hostname: String = profile?.hostname.orEmpty()
    ) {
        editor = PrivateDnsEditorState(
            editing = profile,
            name = profile?.name.orEmpty(),
            hostname = hostname
        )
    }

    fun closeEditor() {
        editor = null
    }

    fun updateEditor(change: (PrivateDnsEditorState) -> PrivateDnsEditorState) {
        editor = editor?.let(change)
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
        val current = editor ?: return
        if (!checkPrivateDnsHost(
                profiles,
                current.hostname,
                exceptId = current.editing?.id
            ).ok
        ) {
            updateEditor { it.copy(showErrors = true) }
            return
        }
        val testedHost = PrivateDns.normalizeHostname(current.hostname)
        val session = current.session
        scope.launch {
            val started = editor?.takeIf { it.session === session } ?: return@launch
            editor = started.copy(testing = true, testResult = null)
            val reachable = PrivateDns.isReachable(testedHost)
            val latest = editor?.takeIf { it.session === session } ?: return@launch
            editor = latest.copy(
                testing = false,
                testResult = if (PrivateDns.normalizeHostname(latest.hostname) == testedHost) {
                    reachable
                } else {
                    latest.testResult
                }
            )
        }
    }

    fun saveEditor(current: PrivateDnsEditorState) {
        val name = current.name.trim()
        val host = PrivateDns.normalizeHostname(current.hostname)
        val old = current.editing
        if (name.isEmpty() ||
            !checkPrivateDnsHost(profiles, host, exceptId = old?.id).ok
        ) {
            return
        }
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
            closeEditor()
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
    val activeHost = state
        ?.takeIf { it.mode == PrivateDns.Mode.HOSTNAME }
        ?.hostname
        .orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
    ) {
        PrivateDnsTopBar(
            onBack = onBack,
            onRefresh = { version++ },
            onImport = { openFile.launch(arrayOf("*/*")) },
            onExport = {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                createFile.launch("shizuku-private-dns-$stamp.json")
            },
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
            PrivateDnsScreenList(
                state = state,
                profiles = profiles,
                sortedProfiles = sortedProfiles,
                activeHost = activeHost,
                busy = busy,
                canWrite = canWrite,
                testingId = testingId,
                profileMenuFor = profileMenuFor,
                bottomPadding = bottomPadding,
                onSelectMode = { mode ->
                    val label = context.getString(
                        if (mode == PrivateDns.Mode.OFF) R.string.private_dns_off
                        else R.string.private_dns_auto
                    )
                    applyTarget(PrivateDns.State(mode), label)
                },
                onSaveCurrent = { openEditor(hostname = activeHost) },
                onAdd = { openEditor() },
                onSelectProfile = { profile ->
                    applyTarget(
                        PrivateDns.State(PrivateDns.Mode.HOSTNAME, profile.hostname),
                        profile.name
                    )
                },
                onMenuOpen = { profileMenuFor = it },
                onMenuDismiss = { profileMenuFor = null },
                onEditProfile = { profile ->
                    profileMenuFor = null
                    openEditor(profile)
                },
                onTestProfile = { profile ->
                    profileMenuFor = null
                    testProfile(profile)
                },
                onDeleteProfile = { profile ->
                    profileMenuFor = null
                    deleting = profile
                }
            )
        }
    }

    editor?.let { current ->
        PrivateDnsEditorDialog(
            editor = current,
            profiles = profiles,
            busy = busy,
            onNameChange = { value ->
                updateEditor {
                    it.copy(name = value.take(PrivateDns.MAX_PROFILE_NAME_LENGTH))
                }
            },
            onHostnameChange = { value ->
                updateEditor { it.copy(hostname = value, testResult = null) }
            },
            onPresetMenuOpen = {
                updateEditor { it.copy(presetMenuOpen = true) }
            },
            onPresetMenuDismiss = {
                updateEditor { it.copy(presetMenuOpen = false) }
            },
            onPresetPick = { preset ->
                updateEditor {
                    it.copy(
                        name = preset.name,
                        hostname = preset.hostname,
                        showErrors = false,
                        presetMenuOpen = false,
                        testing = false,
                        testResult = null
                    )
                }
            },
            onTest = { testEditorHost() },
            onClose = { if (!busy) closeEditor() },
            onSave = {
                val latest = editor ?: current
                editor = latest.copy(showErrors = true)
                saveEditor(latest)
            }
        )
    }

    deleting?.let { profile ->
        PrivateDnsDeleteDialog(
            profile = profile,
            busy = busy,
            onConfirm = { deleteProfile(profile) },
            onDismiss = { deleting = null }
        )
    }

    pendingReplace?.let { decoded ->
        PrivateDnsReplaceDialog(
            currentCount = profiles.size,
            replacementCount = decoded.profiles.size,
            onConfirm = {
                pendingReplace = null
                commitImport(decoded)
            },
            onDismiss = { pendingReplace = null }
        )
    }
}
