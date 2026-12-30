@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import moe.shizuku.manager.ui.component.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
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
import moe.shizuku.manager.accessibility.AccessibilityKeepAlive
import moe.shizuku.manager.accessibility.AccessibilityKeepAliveService
import moe.shizuku.manager.accessibility.AccessibilityServiceEntry
import moe.shizuku.manager.accessibility.AccessibilitySettings
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppFilterRow
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppListRow
import moe.shizuku.manager.ui.component.AppListSpacing
import moe.shizuku.manager.ui.component.AppSearchField
import moe.shizuku.manager.ui.component.AppStatusChips
import moe.shizuku.manager.ui.component.appListPadding
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.ExpressiveTopAppBar
import moe.shizuku.manager.ui.theme.LocalWatch

/** Which services the list is showing, the same two-chip filter its sibling lists use. */
private enum class ServiceFilter { ALL, OFF, ON }

/**
 * Every accessibility service on the device, in the shape this app's other app lists have.
 *
 * The header switch is the keep-alive, not a service: the services themselves stay switches on
 * their rows, because they exist whether the keep-alive is armed or not. A lock on a row is what
 * makes the keep-alive act on that service, and turning a service off unlocks it so the watch
 * cannot put it back a second later.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessibilityScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var services by remember { mutableStateOf<List<AccessibilityServiceEntry>>(emptyList()) }
    var enabled by remember { mutableStateOf<Set<String>>(emptySet()) }
    var launcherless by remember { mutableStateOf<Set<String>>(emptySet()) }
    var keepAlive by remember { mutableStateOf(false) }
    var autoBoot by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ServiceFilter.ALL) }
    // The kind of app, from the same set of filters the other app lists use.
    var kind by remember { mutableStateOf(ManageFilter.ALL) }
    var searchOpen by remember { mutableStateOf(false) }

    // The system accessibility screen can switch a service too, so this is read again whenever
    // the page is come back to.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    LaunchedEffect(refresh) {
        keepAlive = AccessibilityKeepAlive.isEnabled(context)
        autoBoot = AccessibilityKeepAlive.isAutoBoot(context)
        val loaded = withContext(Dispatchers.IO) {
            val installed = AccessibilitySettings.installed(context)
            val on = AccessibilitySettings.enabled(context)
            // The same hidden mark the other app lists carry: a service whose app has nothing
            // in the launcher.
            val hidden = InstalledPackages.launcherlessByKey(
                context,
                installed.associate { it.firewallKey to it.packageName }
            )
            Triple(installed, on, hidden)
        }
        services = loaded.first
        enabled = loaded.second
        launcherless = loaded.third
        loading = false
    }

    fun setService(id: String, on: Boolean) {
        val before = enabled
        enabled = if (on) before + id else before - id
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                AccessibilitySettings.setEnabled(context, id, on)
            }
            if (!ok) {
                enabled = before
                Toast.makeText(
                    context,
                    R.string.accessibility_write_failed,
                    Toast.LENGTH_LONG
                ).show()
            } else if (on) {
                // With the lock on, a service switched on here is one of the services it keeps.
                if (keepAlive) AccessibilityKeepAlive.pin(context, id)
            } else {
                // Off here must stay off: a lock left behind would have the watch turn it back on.
                AccessibilityKeepAlive.unpin(context, id)
                AccessibilityKeepAliveService.refresh(context)
            }
        }
    }

    val onCount = services.count { it.id in enabled }
    val serviceKeys = remember(services) { services.map { it.firewallKey } }
    val kinds = remember(services, launcherless) {
        AppKinds.of(
            services.map { AppKindRow(it.firewallKey, it.appInfo) },
            launcherless
        )
    }

    val shown = remember(services, enabled, kinds, query, filter, kind) {
        val byKind = services.filter { kinds.matches(kind, it.firewallKey) }
        val byState = when (filter) {
            ServiceFilter.ALL -> byKind
            ServiceFilter.ON -> byKind.filter { it.id in enabled }
            ServiceFilter.OFF -> byKind.filter { it.id !in enabled }
        }
        val trimmed = query.trim()
        val searched = if (trimmed.isBlank()) {
            byState
        } else {
            byState.filter {
                it.label.contains(trimmed, ignoreCase = true) ||
                    it.appLabel.contains(trimmed, ignoreCase = true) ||
                    it.packageName.contains(trimmed, ignoreCase = true)
            }
        }
        // On first, then by name, like the other lists: what somebody opens this screen for is
        // what is already switched on.
        searched.sortedWith(compareBy({ it.id !in enabled }, { it.label.lowercase() }))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
    ) {
        ExpressiveTopAppBar(
            flexible = false,
            title = {
                Column {
                    Text(
                        stringResource(R.string.tab_accessibility),
                        style = if (LocalWatch.current) {
                            MaterialTheme.typography.titleSmall
                        } else {
                            MaterialTheme.typography.titleLarge
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (!keepAlive) {
                            stringResource(R.string.accessibility_gate_off)
                        } else {
                            stringResource(R.string.accessibility_count, onCount)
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
                // The keep-alive lives in the header, where one look says whether the screen is
                // keeping anything on. The per-service switches are the list below it.
                ExpressiveSwitch(
                    checked = keepAlive,
                    onCheckedChange = { checked ->
                        keepAlive = checked
                        AccessibilityKeepAlive.setEnabled(context, checked)
                        if (checked) {
                            // One switch for every service, so turning it on locks whatever is
                            // on at that moment. Services switched on later are locked by
                            // [setService].
                            AccessibilityKeepAlive.pinAll(context, enabled)
                            AccessibilityKeepAliveService.refresh(context)
                        } else {
                            AccessibilityKeepAlive.clearPinned(context)
                            AccessibilityKeepAliveService.stop(context)
                        }
                    },
                    modifier = Modifier.padding(end = 16.dp)
                )
            }
        )

        // The one setting the keep-alive owns besides the lock, in the same place the force-dark
        // screen puts its own: a single row above the list, not a card in it.
        SegmentedCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            ListItem(
                content = { Text(stringResource(R.string.accessibility_boot)) },
                supportingContent = if (!LocalWatch.current) {
                    { Text(stringResource(R.string.accessibility_boot_summary)) }
                } else null,
                trailingContent = {
                    ExpressiveSwitch(
                        checked = autoBoot,
                        enabled = keepAlive,
                        onCheckedChange = {
                            autoBoot = it
                            AccessibilityKeepAlive.setAutoBoot(context, it)
                        }
                    )
                },
                shapes = ListItemDefaults.shapes(),
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
        }

        if (!LocalWatch.current) {
            ManageKindFilterRow(
                options = kinds.options(kind),
                selected = kind,
                count = { option -> kinds.count(option, serviceKeys) },
                onClick = { kind = it }
            )
        }

        AppFilterRow {
            AppFilterChip(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.accessibility_filter_off),
                count = services.size - onCount,
                selected = filter == ServiceFilter.OFF,
                onClick = {
                    filter = if (filter == ServiceFilter.OFF) ServiceFilter.ALL
                    else ServiceFilter.OFF
                }
            )
            AppFilterChip(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.accessibility_filter_on),
                count = onCount,
                selected = filter == ServiceFilter.ON,
                onClick = {
                    filter = if (filter == ServiceFilter.ON) ServiceFilter.ALL
                    else ServiceFilter.ON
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
        } else AppSearchField(
            query = query,
            onQuery = { query = it },
            hint = stringResource(R.string.app_management_search_hint)
        )

        Box(modifier = Modifier.fillMaxSize()) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = appListPadding(bottomPadding),
                verticalArrangement = Arrangement.spacedBy(AppListSpacing)
            ) {
                items(shown, key = { it.id }) { entry ->
                    AppListRow(
                        text = entry.packageName,
                        headlineContent = { Text(entry.label) },
                        leadingContent = { AppIcon(entry.packageName) },
                        chips = {
                            AppStatusChips(
                                entry.appInfo,
                                hidden = entry.firewallKey in launcherless
                            )
                        }
                    ) {
                        ExpressiveSwitch(
                            checked = entry.id in enabled,
                            onCheckedChange = { setService(entry.id, it) }
                        )
                    }
                }
            }

            if (loading) {
                CenteredMessage { CircularWavyProgressIndicator() }
            } else if (shown.isEmpty()) {
                CenteredMessage {
                    Text(
                        text = stringResource(
                            when {
                                query.isNotBlank() -> R.string.accessibility_no_match
                                kind != ManageFilter.ALL -> R.string.apps_filter_empty
                                else -> R.string.accessibility_empty
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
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
