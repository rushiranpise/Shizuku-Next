package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.annotation.StringRes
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
import moe.shizuku.manager.dhizuku.DhizukuGrants
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.AppRowLine
import moe.shizuku.manager.ui.component.AppStatusChips
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.component.appRowKey
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.utils.UserHandleCompat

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
 * One app with a Dhizuku grant. [info] is null when the package cannot be read (another user's
 * copy, or Shizuku is off and package visibility hides it), but a grant that exists must still be
 * listed and revocable.
 */
private data class GrantApp(
    val packageName: String,
    val uid: Int,
    val info: PackageInfo?,
    val label: String
) {
    val key: String get() = appRowKey(packageName, uid)
}

/** Only apps the user allowed to use this app as their Dhizuku server. */
private fun loadEnabledGrantApps(context: Context, pm: PackageManager): List<GrantApp> {
    val appContext = context.applicationContext
    return DhizukuGrants.all().map { (packageName, uid) ->
        val info =
            InstalledPackages.one(appContext, packageName, 0, UserHandleCompat.getUserId(uid))
                ?.takeIf { it.applicationInfo?.uid == uid }
        val label =
            info?.let { appLabel(pm, it) }?.takeIf { it.isNotBlank() } ?: packageName
        GrantApp(packageName, uid, info, label)
    }
}

/**
 * Lists the apps that hold Dhizuku access. Apps show up here only after they ask for access; an
 * app with no grant is not listed. Every revoke is confirmed and also drops the app's delegated
 * scopes. Dhizuku grants stay separate from Shizuku grants.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DhizukuGrantsScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val pm = context.packageManager
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<GrantApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<GrantApp?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(ManageFilter.ALL) }
    // The order this list was last left in. Defaults to A-Z.
    val sort = rememberAppSort("DHIZUKU_GRANTS")

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    LaunchedEffect(refresh) {
        val loaded =
            withContext(Dispatchers.IO) {
                loadEnabledGrantApps(context, pm)
            }
        apps = loaded
        loading = false
    }

    val systemKeys = remember(apps) {
        apps.filter { (it.info?.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { it.key }
            .toSet()
    }
    val userKeys = remember(apps, systemKeys) {
        apps.filter { it.key !in systemKeys }.map { it.key }.toSet()
    }
    val disabledKeys = remember(apps) {
        apps.filter {
            val ai = it.info?.applicationInfo ?: return@filter false
            !ai.enabled || (ai.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
        }.map { it.key }.toSet()
    }

    val shown = remember(
        apps, systemKeys, userKeys, disabledKeys,
        query, kind, sort.order
    ) {
        val byKind = when (kind) {
            ManageFilter.USER -> apps.filter { it.key in userKeys }
            ManageFilter.SYSTEM -> apps.filter { it.key in systemKeys }
            ManageFilter.DISABLED -> apps.filter { it.key in disabledKeys }
            else -> apps
        }
        val trimmed = query.trim()
        val searched =
            if (trimmed.isBlank()) {
                byKind
            } else {
                byKind.filter {
                    it.label.contains(trimmed, ignoreCase = true) ||
                        it.packageName.contains(trimmed, ignoreCase = true)
                }
            }
        when (sort.order) {
            SortOrder.ALPHABETICAL -> searched.sortedBy { it.label.lowercase() }
            SortOrder.RECENTLY_INSTALLED -> searched.sortedByDescending { it.info?.firstInstallTime ?: 0L }
            SortOrder.RECENTLY_UPDATED -> searched.sortedByDescending { it.info?.lastUpdateTime ?: 0L }
        }
    }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun requestRevoke(app: GrantApp) {
        if (busy) return
        pending = app
    }

    fun applyRevoke(app: GrantApp) {
        if (busy) return
        busy = true
        scope.launch {
            val revoked =
                withContext(Dispatchers.IO) {
                    DhizukuGrants.revoke(app.packageName, app.uid)
                }
            if (revoked) {
                apps = apps.filterNot { it.key == app.key }
                toast(context.getString(R.string.dhizuku_allowed_apps_revoked, app.label))
            } else {
                toast(context.getString(R.string.dhizuku_allowed_apps_revoke_failed, app.label))
            }
            busy = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    stringResource(R.string.dhizuku_allowed_apps),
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
                GrantKinds.forEach { option ->
                    val count = when (option) {
                        ManageFilter.USER -> userKeys.size
                        ManageFilter.SYSTEM -> systemKeys.size
                        ManageFilter.DISABLED -> disabledKeys.size
                        else -> apps.size
                    }
                    AppFilterChip(
                        modifier = Modifier.weight(1f),
                        label = stringResource(grantKindLabel(option)),
                        count = count,
                        selected = kind == option,
                        onClick = { kind = option }
                    )
                }
            }
        }

        if (LocalWatch.current) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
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
                items(shown, key = { it.key }) { app ->
                    val info = app.info
                    val otherUser =
                        UserHandleCompat.getUserId(app.uid).takeIf {
                            it != UserHandleCompat.myUserId()
                        }
                    val packageLine =
                        if (otherUser == null) {
                            app.packageName
                        } else {
                            app.packageName + "  \u00b7  " +
                                stringResource(R.string.app_row_user, otherUser)
                        }
                    SegmentedCard {
                        ListItem(
                            modifier = Modifier.clickable(enabled = !busy) {
                                requestRevoke(app)
                            },
                            leadingContent = {
                                if (info != null) AppIcon(info) else AppIcon(app.packageName)
                            },
                            headlineContent = { Text(app.label) },
                            supportingContent = {
                                AppRowLine(
                                    text = packageLine,
                                    // A grant can outlive its package record; the missing record
                                    // still gets a chip so the row keeps the same shape.
                                    chips = { AppStatusChips(info?.applicationInfo, hidden = false) }
                                ) {
                                    ExpressiveSwitch(
                                        checked = true,
                                        enabled = !busy,
                                        onCheckedChange = { checked ->
                                            if (!checked) requestRevoke(app)
                                        }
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
                                    kind != ManageFilter.ALL -> R.string.apps_filter_empty
                                    else -> R.string.dhizuku_allowed_apps_none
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

    pending?.let { app ->
        AppAlertDialog(
            onDismissRequest = { pending = null },
            title = {
                Text(stringResource(R.string.dhizuku_apps_revoke_title))
            },
            text = {
                Text(stringResource(R.string.dhizuku_apps_revoke_message, app.label))
            },
            confirmButton = {
                PillButton(onClick = {
                    pending = null
                    applyRevoke(app)
                }) {
                    Text(stringResource(R.string.dhizuku_allowed_apps_revoke))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { pending = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}
