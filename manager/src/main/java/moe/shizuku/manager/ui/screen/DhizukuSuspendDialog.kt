package moe.shizuku.manager.ui.screen

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.dhizuku.DhizukuAdminControls
import moe.shizuku.manager.manage.BootCriticalPackages
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.theme.LocalWatch

private data class SuspendAppItem(val label: String, val packageName: String)

/**
 * Picks the apps that should be suspended through Device Owner. Boot-critical packages are
 * left out of the list, and the save path checks the selection again.
 */
@Composable
internal fun SuspendAppsDialog(
    onDismiss: () -> Unit,
    onApply: (Set<String>) -> Unit
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<SuspendAppItem>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var query by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val result =
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                val pm = appContext.packageManager
                val installed =
                    InstalledPackages.all(appContext, 0)
                        .filter { it.applicationInfo != null }
                        .distinctBy { it.packageName }
                val visible =
                    installed.filterNot {
                        BootCriticalPackages.isBootCritical(it.packageName, it.applicationInfo)
                    }
                val suspended =
                    visible
                        .filter {
                            ((it.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SUSPENDED) != 0
                        }
                        .map { it.packageName }
                        .toSet()
                visible
                    .map { SuspendAppItem(appLabel(pm, it), it.packageName) }
                    .sortedBy { it.label.lowercase() } to suspended
            }
        apps = result.first
        selected = result.second
        loaded = true
    }

    val shown = remember(apps, query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            apps
        } else {
            apps.filter {
                it.label.contains(trimmed, ignoreCase = true) ||
                    it.packageName.contains(trimmed, ignoreCase = true)
            }
        }
    }

    fun toggle(packageName: String) {
        selected = if (packageName in selected) selected - packageName else selected + packageName
    }

    if (LocalWatch.current) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val watchHeight = LocalConfiguration.current.screenHeightDp.dp
            Surface(
                modifier = Modifier.fillMaxWidth().height(watchHeight),
                color = MaterialTheme.colorScheme.background
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 24.dp, end = 24.dp, top = 48.dp, bottom = 16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.dhizuku_suspend_picker_title),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(android.R.string.cancel)
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.dhizuku_suspend_picker_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.app_management_search_hint)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(shown, key = { it.packageName }) { app ->
                            SuspendAppRow(
                                app = app,
                                checked = app.packageName in selected,
                                onClick = { toggle(app.packageName) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                    ) {
                        PillButtonQuiet(onClick = onDismiss) {
                            Text(stringResource(android.R.string.cancel))
                        }
                        PillButton(onClick = { onApply(selected) }) {
                            Text(stringResource(R.string.dhizuku_suspend_apply))
                        }
                    }
                }
            }
        }
        return
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dhizuku_suspend_picker_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.dhizuku_suspend_picker_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.app_management_search_hint)) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (!loaded) {
                    Text(
                        stringResource(R.string.modules_repo_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (shown.isEmpty()) {
                    Text(
                        stringResource(R.string.dhizuku_suspend_picker_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                    ) {
                        items(shown, key = { it.packageName }) { app ->
                            SuspendAppRow(
                                app = app,
                                checked = app.packageName in selected,
                                onClick = { toggle(app.packageName) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            PillButton(onClick = { onApply(selected) }) {
                Text(stringResource(R.string.dhizuku_suspend_apply))
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}

@Composable
private fun SuspendAppRow(
    app: SuspendAppItem,
    checked: Boolean,
    onClick: () -> Unit
) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}
