package moe.shizuku.manager.ui.screen

import android.content.pm.ApplicationInfo
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.dhizuku.DhizukuAdminControls
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppRowLine
import moe.shizuku.manager.ui.component.AppStatusChips
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.theme.LocalWatch

private enum class SuspendKindFilter { ALL, USER, SYSTEM }

private enum class SuspendStateFilter { ALL, SELECTED, NOT_SELECTED }

/**
 * Picks the apps that should be suspended through Device Owner. This is a full app list with the
 * same search, filters, sort and card rows as the other app lists. Boot-critical packages are not
 * listed, and the save path checks the selection again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DhizukuSuspendScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<DhizukuAdminControls.SuspendAppInfo>>(emptyList()) }
    var saved by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(SuspendKindFilter.ALL) }
    var stateFilter by remember { mutableStateOf(SuspendStateFilter.ALL) }
    // The order this list was last left in. Defaults to A-Z.
    val sort = rememberAppSort("DHIZUKU_SUSPEND")

    LaunchedEffect(Unit) {
        val state =
            withContext(Dispatchers.IO) {
                DhizukuAdminControls.suspendPickerState(context.applicationContext)
            }
        apps = state.apps
        saved = state.suspended
        selected = state.suspended
        loading = false
    }

    val systemPackages = remember(apps) {
        apps.filter { (it.info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { it.packageName }
            .toSet()
    }

    val shown = remember(apps, selected, systemPackages, query, kind, stateFilter, sort.order) {
        val byKind =
            when (kind) {
                SuspendKindFilter.ALL -> apps
                SuspendKindFilter.USER -> apps.filterNot { it.packageName in systemPackages }
                SuspendKindFilter.SYSTEM -> apps.filter { it.packageName in systemPackages }
            }
        val byState =
            when (stateFilter) {
                SuspendStateFilter.ALL -> byKind
                SuspendStateFilter.SELECTED -> byKind.filter { it.packageName in selected }
                SuspendStateFilter.NOT_SELECTED -> byKind.filter { it.packageName !in selected }
            }
        val trimmed = query.trim()
        val searched =
            if (trimmed.isBlank()) {
                byState
            } else {
                byState.filter {
                    it.label.contains(trimmed, ignoreCase = true) ||
                        it.packageName.contains(trimmed, ignoreCase = true)
                }
            }
        when (sort.order) {
            SortOrder.ALPHABETICAL -> searched.sortedBy { it.label.lowercase() }
            SortOrder.RECENTLY_INSTALLED -> searched.sortedByDescending { it.info.firstInstallTime }
            SortOrder.RECENTLY_UPDATED -> searched.sortedByDescending { it.info.lastUpdateTime }
        }
    }

    val hasChanges = selected != saved

    fun toast(message: String, long: Boolean = false) {
        Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    fun toggle(packageName: String) {
        if (saving) return
        selected = if (packageName in selected) selected - packageName else selected + packageName
    }

    fun save() {
        if (saving || !hasChanges) return
        saving = true
        val appContext = context.applicationContext
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    DhizukuAdminControls.applySuspendedPackages(appContext, selected)
                }
            val refreshed =
                withContext(Dispatchers.IO) {
                    DhizukuAdminControls.suspendPickerState(appContext)
                }
            apps = refreshed.apps
            saved = refreshed.suspended
            selected = refreshed.suspended
            saving = false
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

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text(
                        stringResource(R.string.dhizuku_suspend_picker_title),
                        style = if (LocalWatch.current) {
                            MaterialTheme.typography.titleSmall
                        } else {
                            MaterialTheme.typography.titleLarge
                        },
                        maxLines = if (LocalWatch.current) 1 else Int.MAX_VALUE,
                        overflow = if (LocalWatch.current) TextOverflow.Ellipsis else TextOverflow.Clip
                    )
                    Text(
                        text = when {
                            loading -> ""
                            saved.isEmpty() -> stringResource(R.string.dhizuku_suspended_none)
                            else -> pluralStringResource(
                                R.plurals.dhizuku_suspended_count,
                                saved.size,
                                saved.size
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
            actions = {
                if (LocalWatch.current) {
                    IconButton(
                        onClick = { save() },
                        enabled = hasChanges && !saving && !loading
                    ) {
                        Icon(
                            Icons.Filled.Save,
                            contentDescription = stringResource(R.string.dhizuku_suspend_apply)
                        )
                    }
                } else {
                    AppSortMenu(
                        sortOrder = sort.order,
                        onSortOrderChange = { sort.order = it }
                    )
                    PillButton(
                        onClick = { save() },
                        modifier = Modifier.padding(end = 8.dp),
                        enabled = hasChanges && !saving && !loading
                    ) {
                        Text(stringResource(R.string.dhizuku_suspend_apply))
                    }
                }
            }
        )

        if (!LocalWatch.current) {
            Text(
                text = stringResource(R.string.dhizuku_suspend_picker_note),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (!LocalWatch.current) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SuspendKindFilter.entries.forEach { option ->
                    val count = when (option) {
                        SuspendKindFilter.ALL -> apps.size
                        SuspendKindFilter.USER -> apps.size - systemPackages.size
                        SuspendKindFilter.SYSTEM -> systemPackages.size
                    }
                    AppFilterChip(
                        label = stringResource(
                            when (option) {
                                SuspendKindFilter.ALL -> R.string.manage_filter_all
                                SuspendKindFilter.USER -> R.string.manage_filter_user
                                SuspendKindFilter.SYSTEM -> R.string.manage_filter_system
                            }
                        ),
                        count = count,
                        selected = kind == option,
                        enabled = !saving,
                        fill = false,
                        onClick = { kind = option }
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppFilterChip(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.dhizuku_suspend_filter_not_selected),
                count = apps.size - selected.size,
                selected = stateFilter == SuspendStateFilter.NOT_SELECTED,
                enabled = !saving,
                onClick = {
                    stateFilter = if (stateFilter == SuspendStateFilter.NOT_SELECTED) {
                        SuspendStateFilter.ALL
                    } else {
                        SuspendStateFilter.NOT_SELECTED
                    }
                }
            )
            AppFilterChip(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.dhizuku_suspend_filter_selected),
                count = selected.size,
                selected = stateFilter == SuspendStateFilter.SELECTED,
                enabled = !saving,
                onClick = {
                    stateFilter = if (stateFilter == SuspendStateFilter.SELECTED) {
                        SuspendStateFilter.ALL
                    } else {
                        SuspendStateFilter.SELECTED
                    }
                }
            )
            if (LocalWatch.current) {
                IconButton(onClick = {
                    searchOpen = !searchOpen
                    if (!searchOpen) query = ""
                }) {
                    Icon(
                        if (searchOpen) Icons.Filled.Close else Icons.Filled.Search,
                        contentDescription = stringResource(R.string.app_management_search_hint)
                    )
                }
            }
        }

        if (LocalWatch.current) {
            if (searchOpen) {
                WatchSearchField(
                    query = query,
                    hint = stringResource(R.string.app_management_search_hint),
                    enabled = !saving,
                    onQuery = { query = it }
                )
            }
        } else OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .televisionTextInput(MaterialTheme.shapes.extraLarge),
            enabled = !saving,
            placeholder = { Text(stringResource(R.string.app_management_search_hint)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(android.R.string.cancel)
                        )
                    }
                }
            },
            singleLine = true,
            shape = MaterialTheme.shapes.extraLarge,
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                focusedBorderColor = MaterialTheme.colorScheme.primary
            )
        )

        Box(modifier = Modifier.fillMaxSize()) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 4.dp,
                    end = 16.dp,
                    bottom = bottomPadding
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(shown, key = { it.packageName }) { app ->
                    val isSelected = app.packageName in selected
                    SegmentedCard(
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        }
                    ) {
                        ListItem(
                            modifier = Modifier.clickable(enabled = !saving) {
                                toggle(app.packageName)
                            },
                            leadingContent = { AppIcon(app.info) },
                            headlineContent = {
                                Text(
                                    app.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            supportingContent = {
                                AppRowLine(app.packageName) {
                                    AppStatusChips(app.info, hidden = false)
                                    Checkbox(
                                        checked = isSelected,
                                        onCheckedChange = null,
                                        enabled = !saving
                                    )
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                    }
                }
            }

            if (loading || shown.isEmpty()) {
                if (loading) {
                    CenteredMessage { LoadingIndicator() }
                } else {
                    CenteredMessage {
                        Text(
                            text = stringResource(
                                when {
                                    query.isNotBlank() -> R.string.apps_no_match
                                    apps.isEmpty() -> R.string.dhizuku_suspend_picker_empty
                                    stateFilter == SuspendStateFilter.SELECTED ->
                                        R.string.dhizuku_suspend_empty_selected
                                    stateFilter == SuspendStateFilter.NOT_SELECTED ->
                                        R.string.dhizuku_suspend_empty_not_selected
                                    else -> R.string.dhizuku_suspend_picker_empty
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = bottomPadding,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }
    }
}
