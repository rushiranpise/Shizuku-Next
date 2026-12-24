package moe.shizuku.manager.ui.screen

import android.content.pm.ApplicationInfo
import android.util.Log
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.AppConstants
import android.content.pm.PackageInfo
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.SelectAll
import moe.shizuku.manager.ui.component.AppAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import moe.shizuku.manager.ui.component.RefreshBox
import moe.shizuku.manager.ui.component.TelevisionRefreshButton
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.televisionTextInput
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.Helps
import moe.shizuku.manager.R
import moe.shizuku.manager.authorization.AuthorizationManager
import moe.shizuku.manager.authorization.ClientProcessInfo
import moe.shizuku.manager.authorization.GrantAuthenticator
import moe.shizuku.manager.manage.AppFreeze
import moe.shizuku.manager.manage.InstalledPackages
import moe.shizuku.manager.manage.firewallKey
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.ui.component.AppFilterChip
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.appLabel
import moe.shizuku.manager.ui.component.isPersonalProfile
import moe.shizuku.manager.ui.component.packageLine
import moe.shizuku.manager.ui.component.rowKey
import moe.shizuku.manager.ui.component.AppRowLine
import moe.shizuku.manager.ui.component.AppStatusChips
import moe.shizuku.manager.ui.component.ProcessCountChip
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.ChipEmphasis
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.StatusChip
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.ui.component.WatchSearchField
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.utils.ShizukuStateMachine

/**
 * The Shizuku half of the filter: whether this app is allowed to use the service.
 *
 * The other half - what kind of app it is - is the same list every other app list in the app
 * uses, so the words are the same wherever the question is asked. Filtering by kind was on the
 * app-ops and Labs lists long before it was here, and a list of the same apps with a different
 * set of chips is how two screens end up disagreeing about what "hidden" means.
 */
enum class AppFilter {
    ALL,

    /** Shizuku's permission is granted to these. */
    GRANTED,

    /** It is not the apps you can still hand it to. */
    REVOKED
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AppsScreen(
    bottomPadding: Dp,
    active: Boolean = true,
    warmUp: Boolean = false,
    // Reported so the tab bar can carry it as a badge: the count is worked out here, over the
    // list the server just handed over, and nowhere else has that list.
    onGrantedCount: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val pm = context.packageManager

    var all by remember { mutableStateOf<List<PackageInfo>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    // The order this list was last left in. Defaults to recently added.
    val sort = rememberAppSort("APPS", SortOrder.RECENTLY_INSTALLED)
    // The set holds row keys, not package names: a work profile copy and a personal copy
    // are two different grants, and the list has to select them separately.
    var selected by remember { mutableStateOf(setOf<String>()) }
    var version by remember { mutableIntStateOf(0) }
    var sortMenu by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var selectionMenu by remember { mutableStateOf(false) }
    var freezeMenu by remember { mutableStateOf(false) }
    var freezeBusy by remember { mutableStateOf(false) }
    var quickActionRowKey by remember { mutableStateOf<String?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(AppFilter.ALL) }
    // The kind of app, from the same set of filters the app-ops and Labs lists use.
    var kind by remember { mutableStateOf(ManageFilter.ALL) }
    var pendingBatch by remember { mutableStateOf<Boolean?>(null) }
    // Set to the state every listed app should end up in, once the user confirms.
    var pendingToggleAll by remember { mutableStateOf<Boolean?>(null) }
    var permissionLimited by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var running by remember { mutableStateOf(ShizukuStateMachine.isRunning()) }
    // Pull-to-refresh. While this is set the list is being read again behind the rows
    // already on screen, so the gesture's own indicator stands in for the page spinner
    // and the list never blinks back to blank.
    var refreshing by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }

    // Attached client processes, per app uid. These are read with the app list and expanded
    // inline, so this screen does not need a separate temporary-grants tab or filter.
    var clientProcessesByUid by remember { mutableStateOf<Map<Int, List<ClientProcessInfo>>>(emptyMap()) }
    var expandedProcessUid by remember { mutableStateOf<Int?>(null) }
    var pendingStopProcess by remember { mutableStateOf<ClientProcessInfo?>(null) }

    // The list comes from the server, so it has to be re-read when that comes or goes
    // (and the answer while it is down is "there is nothing to list", not an empty page).
    DisposableEffect(Unit) {
        val listener: (ShizukuStateMachine.State) -> Unit = {
            running = it == ShizukuStateMachine.State.RUNNING
        }
        ShizukuStateMachine.addListener(listener)
        onDispose { ShizukuStateMachine.removeListener(listener) }
    }

    // Read once per version: either when this is the tab on screen, or once the app has
    // settled after launch, so that the swipe towards it stays cheap and the first visit does
    // not wait for the server to be asked about every package.
    var loadedFor by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    LaunchedEffect(running, active, warmUp, refreshKey, version) {
        if (!active && !warmUp) return@LaunchedEffect
        // A pull starts from a list that is already on screen, so it is the one case that
        // skips the guard: reading again is the whole point of the gesture. Every other
        // trigger still waits until its version is the one that was read.
        if (!refreshing && loadedFor == (running to version)) return@LaunchedEffect

        loading = true
        Log.d(AppConstants.TAG, "Apps: reading the authorised apps")
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                AuthorizationManager.getPackages(exclude = listOf(context.packageName))
            }.getOrDefault(emptyList())
        }
        all = loaded
        clientProcessesByUid = withContext(Dispatchers.IO) {
            val uids = loaded.mapNotNull { it.applicationInfo?.uid }.distinct().toIntArray()
            if (uids.isEmpty()) {
                emptyMap()
            } else {
                AuthorizationManager.getClientProcesses(uids).groupBy { it.uid }
            }
        }
        expandedProcessUid = null
        loadedFor = running to version
        loading = false
        refreshing = false
    }

    // Both sets are worked out once per loaded list, off the main thread: the granted one is
    // a server round trip per app, and the chips want its size before anyone picks that
    // filter. Recomputed when a toggle changes something (version), which is what keeps the
    // counts honest. The grant set holds row keys, not package names: two copies of one app
    // are two grants, and a granted personal copy says nothing about its work copy.
    var permanentGrantedKeys by remember { mutableStateOf(emptySet<String>()) }
    var launcherless by remember { mutableStateOf(emptySet<String>()) }
    var derivedFor by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    LaunchedEffect(all, version, active, warmUp) {
        if ((!active && !warmUp) || all.isEmpty()) {
            permanentGrantedKeys = emptySet()
            launcherless = emptySet()
            // The list is empty because the server went away, so what was derived from it is
            // stale. Dropped here, because the next list can be the same list: the guard below
            // would otherwise see the same running flag and version and keep the empty sets.
            derivedFor = null
            return@LaunchedEffect
        }
        if (derivedFor == (running to version)) return@LaunchedEffect
        val (granted, withoutLauncher) = withContext(Dispatchers.IO) {
            val granted = all.filter {
                val uid = it.applicationInfo?.uid ?: return@filter false
                runCatching { AuthorizationManager.granted(it.packageName, uid) }.getOrDefault(false)
            }.map { it.rowKey() }.toSet()

            // An app with no launcher entry is what "hidden" means: it is in the list, but
            // never in the app drawer. The leanback category counts as an entry on TV.
            val withoutLauncher = InstalledPackages.launcherless(context, all)

            granted to withoutLauncher
        }
        permanentGrantedKeys = granted
        launcherless = withoutLauncher
    }

    // A temporary grant lives in the server's attached process, not in the saved flags. Its app
    // is still holding access, so the Granted filter and the tab count include it. The row keeps
    // the switch off because there is no permanent grant to switch off. A process names its app
    // by uid, which is also what tells the two copies of an app apart here.
    val oneTimeKeys = remember(all, clientProcessesByUid, permanentGrantedKeys) {
        val keyByUid = all.mapNotNull { pi ->
            pi.applicationInfo?.uid?.let { uid -> uid to pi.rowKey() }
        }.toMap()
        clientProcessesByUid
            .filterValues { processes -> processes.any { it.allowed } }
            .keys
            .mapNotNull { keyByUid[it] }
            .filterNot { it in permanentGrantedKeys }
            .toSet()
    }
    val grantedKeys = permanentGrantedKeys + oneTimeKeys

    LaunchedEffect(grantedKeys.size) { onGrantedCount(grantedKeys.size) }

    // What kind of app it is, which needs no server: the flags and the record are on the app
    // already, so these three are worked out from the list the package manager just handed over.
    val systemPackages = remember(all) {
        all.filter { (it.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { it.packageName }.toSet()
    }
    val userPackages = remember(all, systemPackages) {
        all.filter { it.applicationInfo != null && it.packageName !in systemPackages }
            .map { it.packageName }.toSet()
    }
    // Keyed per user as well as per package: a work copy disabled on its own is not the same
    // fact about the personal copy.
    val disabledPackages = remember(all) {
        all.filter {
            val ai = it.applicationInfo ?: return@filter false
            !ai.enabled || (ai.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
        }.map { it.firewallKey() }.toSet()
    }
    // A work profile is another Android user, so the uid says which side of the profile
    // filter a row belongs to.
    val personalCount = remember(all) { all.count { it.isPersonalProfile() } }
    val hasWork = personalCount < all.size

    val shown = remember(
        all, query, sort.order, filter, kind,
        userPackages, systemPackages, disabledPackages, launcherless, grantedKeys
    ) {
        val q = query.trim()
        val byKind = when (kind) {
            ManageFilter.ALL -> all
            ManageFilter.USER -> all.filter { it.packageName in userPackages }
            ManageFilter.SYSTEM -> all.filter { it.packageName in systemPackages }
            ManageFilter.DISABLED -> all.filter { it.firewallKey() in disabledPackages }
            ManageFilter.HIDDEN -> all.filter { it.firewallKey() in launcherless }
            ManageFilter.PERSONAL -> all.filter { it.isPersonalProfile() }
            ManageFilter.WORK -> all.filterNot { it.isPersonalProfile() }
        }
        val byFilter = when (filter) {
            AppFilter.ALL -> byKind
            AppFilter.GRANTED -> byKind.filter { it.rowKey() in grantedKeys }
            AppFilter.REVOKED -> byKind.filter { it.rowKey() !in grantedKeys }
        }
        val filtered = if (q.isBlank()) {
            byFilter
        } else {
            byFilter.filter {
                val label = runCatching { it.applicationInfo?.loadLabel(pm)?.toString() ?: "" }.getOrDefault("")
                label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
            }
        }
        // The two timestamps the package manager keeps: when it was installed, and when the
        // APK was last replaced. They differ for anything that has been updated.
        filtered.sortedForDisplay(sort.order) { appLabel(pm, it) }
    }

    val selectionMode = selected.isNotEmpty()
    val scope = rememberCoroutineScope()
    // Remembered for the whole screen rather than per batch, so a second batch replaces
    // the first offer to undo instead of stacking snackbars.
    val snackbarHostState = remember { SnackbarHostState() }

    fun toggleProcesses(uid: Int) {
        expandedProcessUid = if (expandedProcessUid == uid) null else uid
    }

    fun stopProcess(process: ClientProcessInfo) {
        pendingStopProcess = null
        scope.launch {
            val stopped = withContext(Dispatchers.IO) {
                AuthorizationManager.stopClientProcess(process.uid, process.pid)
            }
            if (!stopped) {
                snackbarHostState.showSnackbar(context.getString(R.string.apps_process_stop_failed))
                return@launch
            }

            val remaining = clientProcessesByUid[process.uid].orEmpty()
                .filterNot { it.pid == process.pid }
            clientProcessesByUid = clientProcessesByUid + (process.uid to remaining)
            if (remaining.none { it.allowed }) expandedProcessUid = null
            version++
        }
    }

    /**
     * Changes one app's grant, asking for the device's authentication first when that grant is
     * being created. Revoking needs no proof: it only takes access away.
     */
    fun updateGrant(pi: PackageInfo, grant: Boolean) {
        if (!grant) {
            val result = runCatching { AuthorizationManager.revoke(pi.packageName, pi.applicationInfo!!.uid) }
            if (result.exceptionOrNull() is SecurityException) permissionLimited = true
            version++
            return
        }

        val host = activity ?: return
        scope.launch {
            if (!GrantAuthenticator.authenticate(host)) return@launch
            val result = withContext(Dispatchers.IO) {
                runCatching { AuthorizationManager.grant(pi.packageName, pi.applicationInfo!!.uid) }
            }
            if (result.exceptionOrNull() is SecurityException) permissionLimited = true
            version++
        }
    }

    /** Freezes or unfreezes apps, through device policy when available. */
    fun freezeApps(target: List<PackageInfo>, freeze: Boolean) {
        if (freezeBusy || target.isEmpty()) return
        freezeBusy = true
        scope.launch {
            val changed = withContext(Dispatchers.IO) {
                target.count { pi ->
                    val uid = pi.applicationInfo?.uid ?: return@count false
                    runCatching {
                        AppFreeze.setFrozen(context, pi.packageName, uid, freeze)
                    }.getOrDefault(false)
                }
            }
            freezeBusy = false
            version++
            val message = if (changed == target.size) {
                context.resources.getQuantityString(
                    if (freeze) R.plurals.apps_freeze_done else R.plurals.apps_unfreeze_done,
                    changed,
                    changed
                )
            } else {
                context.getString(R.string.apps_freeze_partial, changed, target.size)
            }
            snackbarHostState.showSnackbar(message)
        }
    }

    /** Freezes or unfreezes the selected apps. */
    fun applyFreeze(freeze: Boolean) {
        if (freezeBusy || selected.isEmpty()) return
        val target = all.filter { it.rowKey() in selected }
        selected = emptySet()
        freezeApps(target, freeze)
    }

    /**
     * Applies a batch and offers to take it back.
     *
     * Flipping every listed app is one tap and one confirmation, which is a lot of
     * permission to change by accident, so the snackbar that follows carries Undo and
     * puts the same apps back the way they were. A batch the server refused is not
     * reversible and gets no offer to undo it.
     */
    fun applyBatch(grant: Boolean, apps: List<PackageInfo>) {
        scope.launch {
            val host = activity ?: return@launch
            if (grant && !GrantAuthenticator.authenticate(host)) return@launch
            val limited = withContext(Dispatchers.IO) {
                var limited = false
                for (pi in apps) {
                    val result = runCatching {
                        if (grant) AuthorizationManager.grant(pi.packageName, pi.applicationInfo!!.uid)
                        else AuthorizationManager.revoke(pi.packageName, pi.applicationInfo!!.uid)
                    }
                    if (result.exceptionOrNull() is SecurityException) limited = true
                }
                limited
            }
            if (limited) permissionLimited = true
            version++
            if (limited) return@launch

            val result = snackbarHostState.showSnackbar(
                message = context.getString(
                    if (grant) R.string.app_management_batch_granted
                    else R.string.app_management_batch_revoked,
                    apps.size
                ),
                actionLabel = context.getString(R.string.action_undo),
                withDismissAction = true,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                // Turning a revoke back into a grant is a new grant, so it is authenticated too.
                if (!grant && !GrantAuthenticator.authenticate(host)) return@launch
                // Back the other way, over the same apps.
                withContext(Dispatchers.IO) {
                    for (pi in apps) {
                        runCatching {
                            if (grant) AuthorizationManager.revoke(pi.packageName, pi.applicationInfo!!.uid)
                            else AuthorizationManager.grant(pi.packageName, pi.applicationInfo!!.uid)
                        }
                    }
                }
                version++
            }
        }
    }

    val refresh: () -> Unit = {
        refreshing = true
        // The derived sets are worked out per list, so a re-read has to ask for
        // them again too: a pull is how you pick up a grant made elsewhere.
        derivedFor = null
        refreshKey++
    }

    val listState = rememberLazyListState()

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (selectionMode && LocalWatch.current) {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.batch_selected_count, selected.size),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1
                    )
                },
                windowInsets = watchTopAppBarInsets(),
                navigationIcon = {
                    IconButton(onClick = { selected = emptySet() }) {
                        Icon(Icons.Filled.Close, contentDescription = null)
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { selectionMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = null)
                        }
                        DropdownMenu(
                            expanded = selectionMenu,
                            onDismissRequest = { selectionMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.app_management_action_select_all)) },
                                onClick = {
                                    selected = shown.map { it.rowKey() }.toSet()
                                    selectionMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.app_management_action_grant)) },
                                onClick = {
                                    pendingBatch = true
                                    selectionMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.app_management_action_revoke)) },
                                onClick = {
                                    pendingBatch = false
                                    selectionMenu = false
                                }
                            )
                            FreezeMenuItems { freeze ->
                                selectionMenu = false
                                applyFreeze(freeze)
                            }
                        }
                    }
                }
            )
        } else if (selectionMode) {
            TopAppBar(
                title = { Text(stringResource(R.string.batch_selected_count, selected.size)) },
                windowInsets = watchTopAppBarInsets(),
                navigationIcon = {
                    IconButton(onClick = { selected = emptySet() }) {
                        Icon(Icons.Filled.Close, contentDescription = null)
                    }
                },
                actions = {
                    PillButtonQuiet(onClick = { pendingBatch = true }) {
                        Text(stringResource(R.string.app_management_action_grant))
                    }
                    PillButtonQuiet(onClick = { pendingBatch = false }) {
                        Text(stringResource(R.string.app_management_action_revoke))
                    }
                    Box {
                        IconButton(
                            onClick = { freezeMenu = true },
                            enabled = !freezeBusy
                        ) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = stringResource(R.string.apps_selection_menu)
                            )
                        }
                        DropdownMenu(
                            expanded = freezeMenu,
                            onDismissRequest = { freezeMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.app_management_action_select_all)) },
                                onClick = {
                                    selected = shown.map { it.rowKey() }.toSet()
                                    freezeMenu = false
                                }
                            )
                            FreezeMenuItems { freeze ->
                                freezeMenu = false
                                applyFreeze(freeze)
                            }
                        }
                    }
                }
            )
        } else if (LocalWatch.current) {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.tab_apps),
                        style = MaterialTheme.typography.titleMedium
                    )
                },
                windowInsets = watchTopAppBarInsets(),
                actions = {
                    IconButton(onClick = {
                        if (searchOpen) {
                            searchOpen = false
                            query = ""
                        } else {
                            searchOpen = true
                        }
                    }) {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = stringResource(R.string.app_management_search_hint)
                        )
                    }
                    Box {
                        IconButton(onClick = { filterMenu = true }) {
                            Icon(
                                Icons.Filled.FilterList,
                                contentDescription = stringResource(R.string.apps_filter_title),
                                tint = if (kind != ManageFilter.ALL || filter != AppFilter.ALL) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        DropdownMenu(
                            expanded = filterMenu,
                            onDismissRequest = { filterMenu = false }
                        ) {
                            ManageFilter.entries.filter {
                                hasWork || it == kind ||
                                    (it != ManageFilter.PERSONAL && it != ManageFilter.WORK)
                            }.forEach { option ->
                                val count = when (option) {
                                    ManageFilter.ALL -> all.size
                                    ManageFilter.USER -> userPackages.size
                                    ManageFilter.SYSTEM -> systemPackages.size
                                    ManageFilter.DISABLED -> disabledPackages.size
                                    ManageFilter.HIDDEN -> launcherless.size
                                    ManageFilter.PERSONAL -> personalCount
                                    ManageFilter.WORK -> all.size - personalCount
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                when (option) {
                                                    ManageFilter.ALL -> R.string.manage_filter_all
                                                    ManageFilter.USER -> R.string.manage_filter_user
                                                    ManageFilter.SYSTEM -> R.string.manage_filter_system
                                                    ManageFilter.DISABLED -> R.string.manage_filter_disabled
                                                    ManageFilter.HIDDEN -> R.string.manage_filter_hidden
                                                    ManageFilter.PERSONAL -> R.string.manage_filter_personal
                                                    ManageFilter.WORK -> R.string.manage_filter_work
                                                }
                                            ) + "  " + count
                                        )
                                    },
                                    onClick = {
                                        kind = option
                                        filterMenu = false
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(R.string.apps_filter_granted) +
                                            "  " + grantedKeys.size
                                    )
                                },
                                onClick = {
                                    filter = if (filter == AppFilter.GRANTED) {
                                        AppFilter.ALL
                                    } else {
                                        AppFilter.GRANTED
                                    }
                                    filterMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(R.string.apps_filter_revoked) +
                                            "  " + (all.size - grantedKeys.size)
                                    )
                                },
                                onClick = {
                                    filter = if (filter == AppFilter.REVOKED) {
                                        AppFilter.ALL
                                    } else {
                                        AppFilter.REVOKED
                                    }
                                    filterMenu = false
                                }
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { moreMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = null)
                        }
                        DropdownMenu(
                            expanded = moreMenu,
                            onDismissRequest = { moreMenu = false }
                        ) {
                            if (shown.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.app_management_toggle_all))
                                    },
                                    onClick = {
                                        moreMenu = false
                                        scope.launch {
                                            val allGranted = shown.all {
                                                it.rowKey() in grantedKeys
                                            }
                                            pendingToggleAll = !allGranted
                                        }
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.app_management_sort_last_added)) },
                                onClick = {
                                    sort.order = SortOrder.RECENTLY_INSTALLED
                                    moreMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.app_management_sort_updated)) },
                                onClick = {
                                    sort.order = SortOrder.RECENTLY_UPDATED
                                    moreMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.app_management_sort_alphabetical)) },
                                onClick = {
                                    sort.order = SortOrder.ALPHABETICAL
                                    moreMenu = false
                                }
                            )
                        }
                    }
                }
            )
        } else {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_apps)) },
                windowInsets = watchTopAppBarInsets(),
                actions = {
                    // Long-press and Select all exist for picking individual apps; this is
                    // the one-tap version for when every listed app should be flipped.
                    if (shown.isNotEmpty()) {
                        PillButtonQuiet(onClick = {
                            scope.launch {
                                // A temporary grant is access too, so an app holding one
                                // counts as granted here. Otherwise Toggle all offers to grant
                                // it permanently instead of taking the access away.
                                val allGranted = shown.all { it.rowKey() in grantedKeys }
                                pendingToggleAll = !allGranted
                            }
                        }) { Text(stringResource(R.string.app_management_toggle_all)) }
                    }
                    TelevisionRefreshButton(refreshing, refresh)
                    IconButton(onClick = { sortMenu = true }) {
                        Icon(Icons.Filled.Sort, contentDescription = null)
                    }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.app_management_sort_last_added)) },
                            onClick = { sort.order = SortOrder.RECENTLY_INSTALLED; sortMenu = false }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.app_management_sort_updated)) },
                            onClick = { sort.order = SortOrder.RECENTLY_UPDATED; sortMenu = false }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.app_management_sort_alphabetical)) },
                            onClick = { sort.order = SortOrder.ALPHABETICAL; sortMenu = false }
                        )
                    }
                }
            )
        }

        // A search field, not just a text field: Material 3 gives search boxes the fully
        // rounded shape and a quieter outline, so this reads as "search" at a glance
        // instead of as a box someone put a magnifier in.
        // Same two rows as the app-ops and Labs lists: what kind of app it is on one row,
        // then Shizuku's own question on a row of its own. The kind row scrolls sideways:
        // with the profile filters there are more than fit.
        // Filter first, search within it: the two answer different questions and the search
        // box alone cannot say "only what is granted".
        if (!LocalWatch.current) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ManageFilter.entries.filter {
                    hasWork || it == kind ||
                        (it != ManageFilter.PERSONAL && it != ManageFilter.WORK)
                }.forEach { option ->
                    val count = when (option) {
                        ManageFilter.ALL -> all.size
                        ManageFilter.USER -> userPackages.size
                        ManageFilter.SYSTEM -> systemPackages.size
                        ManageFilter.DISABLED -> disabledPackages.size
                        ManageFilter.HIDDEN -> launcherless.size
                        ManageFilter.PERSONAL -> personalCount
                        ManageFilter.WORK -> all.size - personalCount
                    }
                    AppFilterChip(
                        label = stringResource(
                            when (option) {
                                ManageFilter.ALL -> R.string.manage_filter_all
                                ManageFilter.USER -> R.string.manage_filter_user
                                ManageFilter.SYSTEM -> R.string.manage_filter_system
                                ManageFilter.DISABLED -> R.string.manage_filter_disabled
                                ManageFilter.HIDDEN -> R.string.manage_filter_hidden
                                ManageFilter.PERSONAL -> R.string.manage_filter_personal
                                ManageFilter.WORK -> R.string.manage_filter_work
                            }
                        ),
                        count = count,
                        selected = kind == option,
                        fill = false,
                        onClick = { kind = option }
                    )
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
                    count = all.size - grantedKeys.size,
                    selected = filter == AppFilter.REVOKED,
                    onClick = {
                        filter = if (filter == AppFilter.REVOKED) AppFilter.ALL else AppFilter.REVOKED
                    }
                )
            }
        }

        if (!LocalWatch.current || searchOpen) {
            if (LocalWatch.current) {
                WatchSearchField(
                    query = query,
                    hint = stringResource(R.string.app_management_search_hint),
                    onQuery = { query = it }
                )
            } else {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .televisionTextInput(MaterialTheme.shapes.extraLarge),
                    placeholder = { Text(stringResource(R.string.app_management_search_hint)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        // Clearing a search is the one thing you always end up wanting.
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(android.R.string.cancel))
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
            }
        }

        RefreshBox(
            isRefreshing = refreshing,
            onRefresh = refresh,
            modifier = Modifier.fillMaxSize()
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // Every app is its own card, so they need room between them; the padding
            // keeps the cards off the edges like the cards on the other tabs.
            contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(shown, key = { it.rowKey() }) { pi ->
                val uid = pi.applicationInfo!!.uid
                val rowKey = pi.rowKey()
                val permanentGranted = remember(rowKey, version, refreshKey) {
                    runCatching { AuthorizationManager.granted(pi.packageName, uid) }.getOrDefault(false)
                }
                val oneTime = rowKey in oneTimeKeys
                // The switch is on while either kind of access is held, so turning it off
                // revokes the temporary grant as well as the permanent one.
                val granted = permanentGranted || oneTime
                val isSelected = rowKey in selected
                val processes = clientProcessesByUid[uid].orEmpty().filter { it.allowed }

                SegmentedCard(
                    // A selected row tints its card, so a multi-select pass reads at a
                    // glance instead of needing the checkbox to be spotted each time.
                    color = if (selectionMode && isSelected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                ) {
                    Column {
                        ListItem(
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    if (selectionMode) {
                                        selected = if (isSelected) selected - rowKey else selected + rowKey
                                    } else {
                                        updateGrant(pi, !granted)
                                    }
                                },
                                onLongClick = {
                                    if (selectionMode) {
                                        selected = if (isSelected) selected - rowKey else selected + rowKey
                                    } else {
                                        quickActionRowKey = rowKey
                                    }
                                }
                            ),
                            leadingContent = { AppIcon(pi) },
                            headlineContent = {
                                Text(
                                    runCatching { pi.applicationInfo!!.loadLabel(pm).toString() }
                                        .getOrDefault(pi.packageName)
                                )
                            },
                            // The name has the whole first line now, so a long one no longer wraps to
                            // make room for the chip and the switch: they moved to the line under it,
                            // with the package name giving way instead.
                            supportingContent = {
                                AppRowLine(pi.packageLine()) {
                                    // The process count comes first when there is one, then the
                                    // same chips every app list carries.
                                    if (!selectionMode && processes.isNotEmpty()) {
                                        ProcessCountChip(
                                            count = processes.size,
                                            expanded = expandedProcessUid == uid,
                                            onClick = { toggleProcesses(uid) }
                                        )
                                    }
                                    AppStatusChips(
                                        pi,
                                        hidden = pi.firewallKey() in launcherless,
                                        oneTime = oneTime
                                    )
                                    if (selectionMode) {
                                        Checkbox(checked = isSelected, onCheckedChange = null)
                                    } else {
                                        ExpressiveSwitch(
                                            checked = granted,
                                            onCheckedChange = { checked -> updateGrant(pi, checked) }
                                        )
                                    }
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                        if (expandedProcessUid == uid && processes.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            processes.forEach { process ->
                                ClientProcessRow(
                                    process = process,
                                    onStop = { pendingStopProcess = process }
                                )
                            }
                        }
                    }
                }
            }
        }

        // While the first read is in flight the rows are stood in for rather than left as
        // a blank page with a spinner over it; the list keeps its shape and the wait is
        // spent looking at where the content will be. A pull is not this case: the rows
        // already there stay, which is why the skeleton asks for an empty list as well.
        if (loading && shown.isEmpty()) {
            CenteredMessage { LoadingIndicator() }
        }

        // Say why the page is empty: no server to ask, nothing matching the search, or
        // genuinely no apps a blank page explains nothing.
        if (!loading && shown.isEmpty()) {
            CenteredMessage {
                when {
                    !running -> {
                        Text(
                            text = stringResource(R.string.apps_needs_shizuku),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            modifier = Modifier.padding(top = 12.dp),
                            onClick = {
                                ShizukuReceiverStarter.start(context, userInitiated = true, reason = "apps-screen")
                            }
                        ) { Text(stringResource(R.string.action_start)) }
                    }

                    query.isNotBlank() -> Text(
                        text = stringResource(R.string.apps_no_match),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )

                    // A filter can legitimately hold nothing (Hidden often does), which is
                    // not the same as there being no apps at all.
                    filter != AppFilter.ALL || kind != ManageFilter.ALL -> Text(
                        text = stringResource(R.string.apps_filter_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )

                    else -> Text(
                        text = stringResource(R.string.apps_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        }
    }

    // The undo offer sits above the list and above the floating bar, which is drawn over
    // the page rather than beside it, so the same padding the list uses to clear the bar is
    // what keeps the snackbar from appearing underneath it.
    SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(start = 16.dp, end = 16.dp, bottom = bottomPadding + 16.dp)
    )

    ScrollToTopButton(
        listState = listState,
        bottomPadding = bottomPadding,
        modifier = Modifier.align(Alignment.BottomEnd)
    )
    }

    if (permissionLimited) {
        val adbUrl = runCatching { Helps.ADB.get() }.getOrDefault("")
        AppAlertDialog(
            onDismissRequest = { permissionLimited = false },
            title = { Text(stringResource(R.string.app_management_dialog_adb_is_limited_title)) },
            text = {
                // The string is written for the View UI, which parses its markup: here the tags
                // were drawn as tags. It links the document it names, and the link is inside the
                // markup, so the address is printed under the sentence rather than lost with it.
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.app_management_dialog_adb_is_limited_message, adbUrl)
                            .stripHtmlTags()
                    )
                    if (adbUrl.isNotEmpty()) {
                        Text(
                            adbUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            confirmButton = {
                PillButton(onClick = { permissionLimited = false }) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        )
    }

    pendingToggleAll?.let { grant ->
        AppAlertDialog(
            onDismissRequest = { pendingToggleAll = null },
            title = {
                Text(
                    stringResource(
                        if (grant) R.string.app_management_batch_grant_title
                        else R.string.app_management_batch_revoke_title
                    )
                )
            },
            // Only what is listed: searching first is how you narrow this down.
            text = { Text(stringResource(R.string.app_management_toggle_all_message, shown.size)) },
            confirmButton = {
                PillButton(onClick = {
                    val target = shown.toList()
                    pendingToggleAll = null
                    applyBatch(grant, target)
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { pendingToggleAll = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    pendingBatch?.let { grant ->
        AppAlertDialog(
            onDismissRequest = { pendingBatch = null },
            title = {
                Text(
                    stringResource(
                        if (grant) R.string.app_management_batch_grant_title
                        else R.string.app_management_batch_revoke_title
                    )
                )
            },
            text = { Text(stringResource(R.string.app_management_batch_message, selected.size)) },
            confirmButton = {
                PillButton(onClick = {
                    // Same path as Toggle all, so a hand-picked batch can be taken back
                    // just as easily.
                    val target = all.filter { it.rowKey() in selected }
                    pendingBatch = null
                    selected = emptySet()
                    applyBatch(grant, target)
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { pendingBatch = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    pendingStopProcess?.let { process ->
        val label = all.firstOrNull { it.applicationInfo?.uid == process.uid }
            ?.let { runCatching { it.applicationInfo?.loadLabel(pm)?.toString() }.getOrNull() }
            ?: process.packageName.ifBlank { "uid ${process.uid}" }
        AppAlertDialog(
            onDismissRequest = { pendingStopProcess = null },
            title = { Text(stringResource(R.string.apps_process_stop_title)) },
            text = { Text(stringResource(R.string.apps_process_stop_message, process.pid, label)) },
            confirmButton = {
                PillButton(onClick = { stopProcess(process) }) {
                    Text(stringResource(R.string.apps_process_stop))
                }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { pendingStopProcess = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    quickActionRowKey?.let { key ->
        val pi = all.firstOrNull { it.rowKey() == key }
        if (pi != null) {
            val label = runCatching { pi.applicationInfo?.loadLabel(pm)?.toString() }
                .getOrNull()
                ?: pi.packageName
            val frozen = ((pi.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SUSPENDED) != 0
            AppQuickActionsDialog(
                pi = pi,
                label = label,
                frozen = frozen,
                canFreeze = AppFreeze.canSetFrozen(context, pi.packageName, frozen, running),
                busy = freezeBusy,
                onFreeze = {
                    quickActionRowKey = null
                    freezeApps(listOf(pi), !frozen)
                },
                onSelect = {
                    quickActionRowKey = null
                    selected = selected + key
                },
                onDismiss = { quickActionRowKey = null }
            )
        }
    }
}

@Composable
private fun AppQuickActionsDialog(
    pi: PackageInfo,
    label: String,
    frozen: Boolean,
    canFreeze: Boolean,
    busy: Boolean,
    onFreeze: () -> Unit,
    onSelect: () -> Unit,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = pi.packageName,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
                SegmentedColumn {
                    if (canFreeze) {
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                leadingContent = { Icon(Icons.Outlined.AcUnit, contentDescription = null) },
                                headlineContent = {
                                    Text(
                                        stringResource(
                                            if (frozen) R.string.apps_unfreeze_action
                                            else R.string.apps_freeze_action
                                        )
                                    )
                                },
                                enabled = !busy,
                                onClick = onFreeze
                            )
                        }
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { Icon(Icons.Outlined.SelectAll, contentDescription = null) },
                            headlineContent = { Text(stringResource(R.string.apps_select_multiple)) },
                            onClick = onSelect
                        )
                    }
                }
            }
        },
        confirmButton = {
            PillButtonQuiet(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}

@Composable
private fun FreezeMenuItems(onPick: (Boolean) -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.apps_freeze_action)) },
        onClick = { onPick(true) }
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.apps_unfreeze_action)) },
        onClick = { onPick(false) }
    )
}
