package moe.shizuku.manager.ui.screen

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.widget.Toast
import androidx.annotation.StringRes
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.dhizuku.DhizukuAdminControls
import moe.shizuku.manager.dhizuku.DhizukuGrants
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppRowLine
import moe.shizuku.manager.ui.component.AppStatusChips
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.component.packageLine
import moe.shizuku.manager.ui.component.rowKey
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.theme.LocalWatch

private val GrantKinds =
    listOf(ManageFilter.ALL, ManageFilter.USER, ManageFilter.SYSTEM, ManageFilter.DISABLED)

@StringRes
private fun grantKindLabel(filter: ManageFilter): Int = when (filter) {
    ManageFilter.USER -> R.string.manage_filter_user
    ManageFilter.SYSTEM -> R.string.manage_filter_system
    ManageFilter.DISABLED -> R.string.manage_filter_disabled
    else -> R.string.manage_filter_all
}

/**
 * Lists every app and whether it may use Shizuku-Next as its Dhizuku server, with the same
 * search, filters, sort, card rows and switches as the Shizuku app grants list in Apps. Dhizuku
 * grants stay separate from Shizuku grants, so a switch here changes only Dhizuku access.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DhizukuGrantsScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val pm = context.packageManager
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<PackageInfo>>(emptyList()) }
    var grantedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(ManageFilter.ALL) }
    var filter by remember { mutableStateOf(AppFilter.ALL) }
    // The order this list was last left in. Defaults to A-Z.
    val sort = rememberAppSort("DHIZUKU_GRANTS")

    LaunchedEffect(Unit) {
        val loaded =
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                val installed = DhizukuAdminControls.installedPackages(appContext)
                val granted =
                    installed.filter { pi ->
                        val uid = pi.applicationInfo?.uid ?: return@filter false
                        DhizukuGrants.isGranted(pi.packageName, uid)
                    }.map { it.rowKey() }.toSet()
                installed to granted
            }
        apps = loaded.first
        grantedKeys = loaded.second
        loading = false
    }

    val systemPackages = remember(apps) {
        apps.filter { (it.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { it.packageName }
            .toSet()
    }
    val userPackages = remember(apps, systemPackages) {
        apps.filter { it.applicationInfo != null && it.packageName !in systemPackages }
            .map { it.packageName }
            .toSet()
    }
    val disabledPackages = remember(apps) {
        apps.filter {
            val ai = it.applicationInfo ?: return@filter false
            !ai.enabled || (ai.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
        }.map { it.rowKey() }.toSet()
    }

    val shown = remember(
        apps, grantedKeys, systemPackages, userPackages, disabledPackages,
        query, kind, filter, sort.order
    ) {
        val byKind = when (kind) {
            ManageFilter.USER -> apps.filter { it.packageName in userPackages }
            ManageFilter.SYSTEM -> apps.filter { it.packageName in systemPackages }
            ManageFilter.DISABLED -> apps.filter { it.rowKey() in disabledPackages }
            else -> apps
        }
        val byFilter = when (filter) {
            AppFilter.GRANTED -> byKind.filter { it.rowKey() in grantedKeys }
            AppFilter.REVOKED -> byKind.filter { it.rowKey() !in grantedKeys }
            else -> byKind
        }
        val trimmed = query.trim()
        val searched =
            if (trimmed.isBlank()) {
                byFilter
            } else {
                byFilter.filter {
                    appLabel(pm, it).contains(trimmed, ignoreCase = true) ||
                        it.packageName.contains(trimmed, ignoreCase = true)
                }
            }
        searched.sortedForDisplay(sort.order) { appLabel(pm, it) }
    }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun setGrant(pi: PackageInfo, grant: Boolean) {
        val uid = pi.applicationInfo?.uid ?: return
        val key = pi.rowKey()
        val label = appLabel(pm, pi)
        scope.launch {
            withContext(Dispatchers.IO) {
                if (grant) {
                    DhizukuGrants.grant(pi.packageName, uid)
                } else {
                    DhizukuGrants.revoke(pi.packageName, uid)
                }
            }
            grantedKeys = if (grant) grantedKeys + key else grantedKeys - key
            toast(
                context.getString(
                    if (grant) R.string.dhizuku_allowed_apps_granted
                    else R.string.dhizuku_allowed_apps_revoked,
                    label
                )
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text(
                        stringResource(R.string.dhizuku_allowed_apps),
                        style = if (LocalWatch.current) {
                            MaterialTheme.typography.titleSmall
                        } else {
                            MaterialTheme.typography.titleLarge
                        },
                        maxLines = if (LocalWatch.current) 1 else Int.MAX_VALUE,
                        overflow = if (LocalWatch.current) {
                            androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        } else {
                            androidx.compose.ui.text.style.TextOverflow.Clip
                        }
                    )
                    Text(
                        text = if (loading) {
                            ""
                        } else {
                            pluralStringResource(
                                R.plurals.dhizuku_allowed_count,
                                grantedKeys.size,
                                grantedKeys.size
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
                if (!LocalWatch.current) {
                    AppSortMenu(
                        sortOrder = sort.order,
                        onSortOrderChange = { sort.order = it }
                    )
                }
            }
        )

        if (!LocalWatch.current) {
            Text(
                text = stringResource(R.string.dhizuku_grants_separate_note),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GrantKinds.forEach { option ->
                    val count = when (option) {
                        ManageFilter.USER -> userPackages.size
                        ManageFilter.SYSTEM -> systemPackages.size
                        ManageFilter.DISABLED -> disabledPackages.size
                        else -> apps.size
                    }
                    AppFilterChip(
                        label = stringResource(grantKindLabel(option)),
                        count = count,
                        selected = kind == option,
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
                label = stringResource(R.string.apps_filter_granted),
                count = grantedKeys.size,
                selected = filter == AppFilter.GRANTED,
                onClick = {
                    filter = if (filter == AppFilter.GRANTED) AppFilter.ALL else AppFilter.GRANTED
                }
            )
            AppFilterChip(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.apps_filter_revoked),
                count = apps.size - grantedKeys.size,
                selected = filter == AppFilter.REVOKED,
                onClick = {
                    filter = if (filter == AppFilter.REVOKED) AppFilter.ALL else AppFilter.REVOKED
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
                items(shown, key = { it.rowKey() }) { pi ->
                    val granted = pi.rowKey() in grantedKeys
                    SegmentedCard {
                        ListItem(
                            modifier = Modifier.clickable { setGrant(pi, !granted) },
                            leadingContent = { AppIcon(pi) },
                            headlineContent = { Text(appLabel(pm, pi)) },
                            supportingContent = {
                                AppRowLine(pi.packageLine()) {
                                    AppStatusChips(pi, hidden = false)
                                    ExpressiveSwitch(
                                        checked = granted,
                                        onCheckedChange = { checked -> setGrant(pi, checked) }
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
                                    filter != AppFilter.ALL || kind != ManageFilter.ALL ->
                                        R.string.apps_filter_empty
                                    else -> R.string.apps_empty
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
