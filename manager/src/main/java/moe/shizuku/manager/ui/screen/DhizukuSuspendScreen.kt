package moe.shizuku.manager.ui.screen

import android.content.pm.ApplicationInfo
import android.widget.Toast
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.theme.LocalWatch

private enum class SuspendKindFilter { ALL, USER, SYSTEM }

private enum class SuspendStateFilter { ALL, SUSPENDED, NOT_SUSPENDED }

/**
 * Switches installed apps on and off for device policy suspension. Works for both Device Owner
 * and Profile Owner. This is a full app list with the same search, filters, sort, card rows and
 * switches as the other app lists. Boot-critical packages are not listed, and the apply path
 * checks them again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DhizukuSuspendScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<DhizukuAdminControls.SuspendAppInfo>>(emptyList()) }
    var suspended by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(SuspendKindFilter.ALL) }
    var stateFilter by remember { mutableStateOf(SuspendStateFilter.ALL) }
    // The order this list was last left in. Defaults to A-Z.
    val sort = rememberAppSort("DHIZUKU_SUSPEND")

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    LaunchedEffect(refresh) {
        val state =
            withContext(Dispatchers.IO) {
                DhizukuAdminControls.suspendPickerState(context.applicationContext)
            }
        apps = state.apps
        suspended = state.suspended
        loading = false
    }

    val systemPackages = remember(apps) {
        apps.filter { (it.info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { it.packageName }
            .toSet()
    }

    val shown = remember(apps, suspended, systemPackages, query, kind, stateFilter, sort.order) {
        val byKind =
            when (kind) {
                SuspendKindFilter.ALL -> apps
                SuspendKindFilter.USER -> apps.filterNot { it.packageName in systemPackages }
                SuspendKindFilter.SYSTEM -> apps.filter { it.packageName in systemPackages }
            }
        val byState =
            when (stateFilter) {
                SuspendStateFilter.ALL -> byKind
                SuspendStateFilter.SUSPENDED -> byKind.filter { it.packageName in suspended }
                SuspendStateFilter.NOT_SUSPENDED -> byKind.filter { it.packageName !in suspended }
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

    fun toast(message: String, long: Boolean = false) {
        Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    fun setSuspended(app: DhizukuAdminControls.SuspendAppInfo, suspend: Boolean) {
        if (busy || (app.packageName in suspended) == suspend) return
        busy = true
        val appContext = context.applicationContext
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    DhizukuAdminControls.setPackageSuspended(appContext, app.packageName, suspend)
                }
            val refreshed =
                withContext(Dispatchers.IO) {
                    DhizukuAdminControls.suspendPickerState(appContext)
                }
            apps = refreshed.apps
            suspended = refreshed.suspended
            busy = false
            when {
                result.error != null ->
                    toast(context.getString(R.string.dhizuku_suspend_error, result.error), long = true)
                result.failed.isNotEmpty() ->
                    toast(
                        context.getString(R.string.dhizuku_suspend_failed, result.failed.joinToString()),
                        long = true
                    )
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    text = stringResource(R.string.dhizuku_suspend_picker_title),
                    style = if (LocalWatch.current) {
                        MaterialTheme.typography.titleSmall
                    } else {
                        MaterialTheme.typography.titleLarge
                    },
                    maxLines = if (LocalWatch.current) 1 else Int.MAX_VALUE,
                    overflow = if (LocalWatch.current) TextOverflow.Ellipsis else TextOverflow.Clip
                )
            },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
            actions = {
                if (!LocalWatch.current) {
                    AppSortMenu(
                        sortOrder = sort.order,
                        onSortOrderChange = { sort.order = it }
                    )
                }
            }
        )

        if (!LocalWatch.current) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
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
                        modifier = Modifier.weight(1f),
                        label = stringResource(
                            when (option) {
                                SuspendKindFilter.ALL -> R.string.manage_filter_all
                                SuspendKindFilter.USER -> R.string.manage_filter_user
                                SuspendKindFilter.SYSTEM -> R.string.manage_filter_system
                            }
                        ),
                        count = count,
                        selected = kind == option,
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
                label = stringResource(R.string.dhizuku_suspend_filter_not_suspended),
                count = apps.size - suspended.size,
                selected = stateFilter == SuspendStateFilter.NOT_SUSPENDED,
                onClick = {
                    stateFilter = if (stateFilter == SuspendStateFilter.NOT_SUSPENDED) {
                        SuspendStateFilter.ALL
                    } else {
                        SuspendStateFilter.NOT_SUSPENDED
                    }
                }
            )
            AppFilterChip(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.dhizuku_suspend_filter_suspended),
                count = suspended.size,
                selected = stateFilter == SuspendStateFilter.SUSPENDED,
                onClick = {
                    stateFilter = if (stateFilter == SuspendStateFilter.SUSPENDED) {
                        SuspendStateFilter.ALL
                    } else {
                        SuspendStateFilter.SUSPENDED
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
                    val isSuspended = app.packageName in suspended
                    SegmentedCard {
                        ListItem(
                            modifier = Modifier.clickable(enabled = !busy) {
                                setSuspended(app, !isSuspended)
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
                                AppRowLine(
                                    text = app.packageName,
                                    chips = { AppStatusChips(app.info, hidden = false) }
                                ) {
                                    ExpressiveSwitch(
                                        checked = isSuspended,
                                        enabled = !busy,
                                        onCheckedChange = { checked -> setSuspended(app, checked) }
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
                                    stateFilter == SuspendStateFilter.SUSPENDED ->
                                        R.string.dhizuku_suspended_none
                                    stateFilter == SuspendStateFilter.NOT_SUSPENDED ->
                                        R.string.dhizuku_suspend_empty_not_suspended
                                    kind != SuspendKindFilter.ALL -> R.string.apps_filter_empty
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
