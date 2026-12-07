@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import moe.shizuku.manager.ui.component.AppAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.R
import moe.shizuku.manager.stealth.Action
import moe.shizuku.manager.stealth.ApkType
import moe.shizuku.manager.stealth.StealthTutorialViewModel
import moe.shizuku.manager.stealth.UiState
import moe.shizuku.manager.stealth.MAX_DISPLAY_NAME_LENGTH
import moe.shizuku.manager.stealth.validateDisplayName
import moe.shizuku.manager.stealth.validatePackageName
import moe.shizuku.manager.settings.SettingsBackup
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.utils.ApkUtils.ORIGINAL_PACKAGE_NAME
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.ExternalApkInstaller
import moe.shizuku.manager.utils.ApkUtils.buildApkFilename
import moe.shizuku.manager.utils.ApkUtils.installPackage
import moe.shizuku.manager.utils.ApkUtils.uninstallPackage
import moe.shizuku.manager.utils.ApkUtils.wakeStub
import rikka.core.util.ClipboardUtils
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val codeSnippet = """
import android.content.Context
import rikka.shizuku.ShizukuProvider

private fun Context.shizukuPermission() =
    runCatching {
        packageManager.getPermissionInfo(ShizukuProvider.PERMISSION, 0)
    }.getOrNull()

fun Context.isShizukuInstalled() =
    shizukuPermission() != null

fun Context.getShizukuPackageName() =
    shizukuPermission()?.packageName
"""

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StealthScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: StealthTutorialViewModel = viewModel()
    val state by vm.uiState.observeAsState(UiState.Idle(Action.HIDE))

    var packageName by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var outDir by rememberSaveable { mutableStateOf<Uri?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingUninstall by remember { mutableStateOf(false) }
    var expectedClonePackage by rememberSaveable { mutableStateOf<String?>(null) }
    var cloneHandoffStarted by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            outDir = tree
            vm.createApk(ApkType.CLONE)
        } else {
            expectedClonePackage = null
            cloneHandoffStarted = false
        }
    }

    LaunchedEffect(state) {
        when (val s = state) {
            is UiState.Pending -> when (s.apkType) {
                ApkType.CLONE -> {
                    val dir = outDir
                    val target = expectedClonePackage
                    if (dir != null && target != null) {
                        runCatching {
                            val uri = withContext(Dispatchers.IO) {
                                // A package already present could be mistaken for a completed
                                // install when the screen resumes.
                                check(!context.isPackageInstalled(target)) {
                                    context.getString(R.string.catalog_apk_installed, target)
                                }
                                exportSettingsBackup(context, dir)
                                exportApk(context, dir, s.apk)
                            }
                            // The installer gets read access to the APK document alone.
                            ExternalApkInstaller.open(context, uri)
                        }
                            .onSuccess { cloneHandoffStarted = true }
                            .onFailure {
                                expectedClonePackage = null
                                // The stack is what says where an unexplained NPE came from; the
                                // dialog only has room for the sentence.
                                Diag.error(
                                    "Stealth",
                                    "Could not back up settings or prepare the repackaged APK",
                                    it
                                )
                                error = it.message ?: it.javaClass.simpleName
                            }
                    }
                    vm.refresh()
                }

                ApkType.STUB -> {
                    context.installPackage(s.apk) { ok, msg ->
                        vm.refresh()
                        if (ok) {
                            // Straight after the install, and not on first use: a stub that has
                            // never been started is stopped as far as the platform is concerned,
                            // and stops taking broadcasts - which for an automation app means
                            // silently doing nothing. See wakeStub.
                            wakeStub(context, ORIGINAL_PACKAGE_NAME)
                        } else {
                            error = msg ?: "Install failed"
                        }
                    }
                }
            }

            is UiState.Error -> {
                expectedClonePackage = null
                error = s.error.message ?: s.error.javaClass.simpleName
                vm.refresh()
            }

            else -> Unit
        }
    }

    // Export used to trigger the uninstall prompt. The handler can be dismissed or reject the APK
    // after launch, so offer removal only once the expected package is present.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!cloneHandoffStarted) return@LifecycleEventEffect
        val target = expectedClonePackage ?: return@LifecycleEventEffect
        if (context.isPackageInstalled(target)) {
            expectedClonePackage = null
            cloneHandoffStarted = false
            pendingUninstall = true
        }
    }

    val action = (state as? UiState.Idle)?.action ?: Action.HIDE
    val busy = state is UiState.Loading || state is UiState.Pending
    val packageNameError = packageName.validatePackageName()
    val displayNameError = displayName.validateDisplayName()

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.tools_stealth)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            }
        )

        if (busy) {
            // The wavy bar is Material 3's expressive indeterminate progress: it reads
            // as "something is running" at a glance without a track to fill.
            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
            // The description lives on the settings row; repeating it here would
            // just push the actual content down.
            // Tapping this card copies a snippet the user can send to a developer
            // whose "is Shizuku installed" check breaks while hidden.
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (ClipboardUtils.put(context, codeSnippet)) {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.toast_copied_to_clipboard),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = MaterialTheme.shapes.large
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.stealth_warning_compatibility),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = stringResource(R.string.stealth_warning_compatibility_2),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = stringResource(R.string.stealth_warning_compatibility_3),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.large
                ) {
                    Text(
                        text = stringResource(R.string.stealth_warning_detection),
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            item {
                SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.stealth_info_reconfigure)) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.stealth_info_rish)) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.stealth_info_intents)) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.stealth_info_update)) }
                        )
                    }
                }
            }

            if (action == Action.HIDE) {
                item {
                    OutlinedTextField(
                        value = packageName,
                        onValueChange = { packageName = it },
                        modifier = Modifier.fillMaxWidth().televisionTextInput(OutlinedTextFieldDefaults.shape),
                        label = { Text(stringResource(R.string.stealth_package_name)) },
                        supportingText = {
                            Text(
                                packageNameError?.let { stringResource(it) }
                                    ?: stringResource(R.string.stealth_package_name_helper_text)
                            )
                        },
                        isError = packageNameError != null,
                        singleLine = true
                    )
                }

                // The package name is what other apps address the copy by; this is what a person
                // sees it called. Both are the copy's, so both are asked for before it is built -
                // the APK carries the name, and changing it afterwards means hiding again.
                item {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        modifier = Modifier.fillMaxWidth().televisionTextInput(OutlinedTextFieldDefaults.shape),
                        label = { Text(stringResource(R.string.stealth_display_name)) },
                        supportingText = {
                            Text(
                                displayNameError?.let {
                                    stringResource(it, MAX_DISPLAY_NAME_LENGTH)
                                } ?: stringResource(R.string.stealth_display_name_helper_text)
                            )
                        },
                        isError = displayNameError != null,
                        singleLine = true
                    )
                }
            }

            // The stub is the part of this screen nobody expects: Unhide does not put the app
            // back, it puts a forwarding name back. Said here, next to the button, because the
            // label alone cannot carry that.
            if (action != Action.HIDE) {
                item {
                    Text(
                        text = stringResource(R.string.stealth_stub_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                Button(
                    onClick = {
                        when (action) {
                            Action.HIDE -> {
                                vm.setPackageName(packageName.ifEmpty { null })
                                vm.setDisplayName(displayName.ifEmpty { null })
                                expectedClonePackage = vm.targetPackageName
                                cloneHandoffStarted = false
                                picker.launch(null)
                            }

                            Action.UNHIDE -> vm.createApk(ApkType.STUB)

                            Action.REHIDE -> context.uninstallPackage(ORIGINAL_PACKAGE_NAME) { _, _ ->
                                vm.refresh()
                            }
                        }
                    },
                    enabled = !busy && (
                        action != Action.HIDE ||
                            (packageNameError == null && displayNameError == null)
                        )
                ) {
                    Text(
                        stringResource(
                            when (action) {
                                Action.HIDE -> R.string.stealth_hide
                                Action.UNHIDE -> R.string.stealth_unhide
                                else -> R.string.stealth_hide
                            }
                        )
                    )
                }
            }

            if (cloneHandoffStarted) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = MaterialTheme.shapes.large
                    ) {
                        Text(
                            text = stringResource(R.string.stealth_clone_handoff),
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = 16.dp,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }
    }

    if (pendingUninstall) {
        AppAlertDialog(
            onDismissRequest = { pendingUninstall = false },
            title = { Text(stringResource(R.string.stealth_uninstall_required)) },
            text = { Text(stringResource(R.string.stealth_uninstall_message)) },
            confirmButton = {
                PillButton(onClick = {
                    pendingUninstall = false
                    context.uninstallPackage(ORIGINAL_PACKAGE_NAME) { _, _ -> vm.refresh() }
                }) { Text(stringResource(R.string.stealth_uninstall)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { pendingUninstall = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    error?.let { message ->
        AppAlertDialog(
            onDismissRequest = { error = null },
            title = { Text(stringResource(R.string.error)) },
            text = { Text(message) },
            confirmButton = {
                PillButton(onClick = { error = null }) { Text(stringResource(android.R.string.ok)) }
            }
        )
    }
}

private fun Context.isPackageInstalled(packageName: String): Boolean = try {
    packageManager.getPackageInfo(packageName, 0)
    true
} catch (_: PackageManager.NameNotFoundException) {
    false
}

private fun exportSettingsBackup(context: Context, outDir: Uri): Uri {
    val uri = createDocument(
        context,
        outDir,
        "application/json",
        SettingsBackup.fileName()
    )
    val count = SettingsBackup.export(context, uri)
        ?: throw IllegalStateException("The settings backup could not be written")

    // Read back the provider's backup before handing off the APK. The user may later remove the
    // original app and need the backup to restore its settings.
    if (SettingsBackup.read(context, uri) == null) {
        throw IllegalStateException("The settings backup could not be read back")
    }
    Diag.info("Stealth", "Saved $count settings before hiding")
    return uri
}

private fun exportApk(context: Context, outDir: Uri, apk: File): Uri {
    val cr = context.contentResolver
    val doc = createDocument(
        context,
        outDir,
        "application/vnd.android.package-archive",
        buildApkFilename()
    )

    // Pass the provider's document URI only after its output stream has been closed.
    val output = cr.openOutputStream(doc)
        ?: throw IllegalStateException("The new file could not be opened for writing")
    output.use { out ->
        apk.inputStream().use { input -> input.copyTo(out) }
    }
    return doc
}

private fun createDocument(
    context: Context,
    outDir: Uri,
    mimeType: String,
    fileName: String
): Uri {
    val cr = context.contentResolver
    // The picker offers folders from any provider, and only a tree the platform can name by id
    // can be written to this way. Asking here turns an opaque failure from inside the framework
    // into a sentence about the folder.
    val treeDocumentId = runCatching { DocumentsContract.getTreeDocumentId(outDir) }
        .getOrElse {
            throw IllegalStateException(
                "That folder cannot be written to. Pick one on internal storage.", it
            )
        }
    val docUri = DocumentsContract.buildDocumentUriUsingTree(outDir, treeDocumentId)
    val doc = try {
        DocumentsContract.createDocument(
            cr, docUri, mimeType, fileName
        )
    } catch (e: Exception) {
        throw IllegalStateException("The folder refused a new file: ${e.message}", e)
    } ?: throw IllegalStateException("Could not create a file in the selected folder")
    return doc
}
