@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import java.io.File
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.BuildConfig
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Wifi
import moe.shizuku.manager.ui.component.AppAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.manager.Manifest
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbRoot
import moe.shizuku.manager.home.showAccessibilityDialog
import moe.shizuku.manager.manage.Hiding
import moe.shizuku.manager.manage.LabSwitch
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.start.StartFailureKind
import moe.shizuku.manager.start.StartStatus
import moe.shizuku.manager.start.StartStatusReporter
import moe.shizuku.manager.start.stillInTheWay
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.start.isDeveloperOptionsEnabled
import moe.shizuku.manager.start.isPermissionPermanentlyDenied
import moe.shizuku.manager.start.restoreDeveloperOptions
import moe.shizuku.manager.start.localHotspotPermission
import moe.shizuku.manager.start.localNetworkPermission
import moe.shizuku.manager.start.missingStartRuntimePermissions
import moe.shizuku.manager.start.openAppSettings
import moe.shizuku.manager.start.openAdbPortAndStart
import moe.shizuku.manager.start.stopShizuku
import moe.shizuku.manager.start.StartMethodGuard
import moe.shizuku.manager.start.AdbStartRun
import moe.shizuku.manager.start.startMethodLabelRes
import moe.shizuku.manager.starter.Starter
import moe.shizuku.manager.ui.component.AutoSizeText
import moe.shizuku.manager.ui.component.ChoiceActionRow
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.ExpressiveCard
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.theme.LocalAmoledTheme
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.ui.component.televisionFocusShape
import moe.shizuku.manager.utils.CustomTabsHelper
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.PermissionOwnership
import moe.shizuku.manager.utils.SelinuxMode
import moe.shizuku.manager.utils.SettingsHelper
import moe.shizuku.manager.utils.SettingsPage
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.permissionOwnership
import moe.shizuku.manager.utils.readSelinuxMode
import moe.shizuku.manager.utils.UpdateHelper
import rikka.core.util.ClipboardUtils
import rikka.shizuku.Shizuku

private enum class HomeStartAction { START, RESTART, OPEN_ADB_PORT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    bottomPadding: Dp,
    oneTimeMethod: Int?,
    onOneTimeMethodChange: (Int?) -> Unit
) {
    val context = LocalContext.current

    var running by remember { mutableStateOf(ShizukuStateMachine.isRunning()) }
    var uid by remember { mutableStateOf(if (running) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1) }
    var batteryIgnored by remember {
        mutableStateOf(SettingsHelper.isIgnoringBatteryOptimizations(context))
    }
    var showAdbCommand by rememberSaveable { mutableStateOf(false) }
    // What Android says about who owns Shizuku's permission. Reported, never enforced: neither
    // answer it can give keeps Shizuku from working, see PermissionOwnership.
    var permissionOwner by remember { mutableStateOf<PermissionOwnership>(PermissionOwnership.Ours) }
    // The warning already read and put away. Only that one is hidden, so a state that changes
    // still comes up.
    var permissionWarningDismissed by remember { mutableStateOf<PermissionOwnership?>(null) }
    var updateAvailable by remember { mutableStateOf(false) }
    var updateInProgress by remember { mutableStateOf(false) }
    var rootAvailable by remember { mutableStateOf<Boolean?>(null) }
    var defaultMethod by remember { mutableStateOf(ShizukuSettings.getStartMethod()) }
    var startOnBoot by remember { mutableStateOf(ShizukuSettings.getStartOnBoot(context)) }
    var showBootBatteryPrompt by remember { mutableStateOf(false) }
    // Keep the expanded picker open across rotation.
    var pickingMethod by rememberSaveable { mutableStateOf(false) }
    // An activity restored from an older version can still hold the retired one-time choice.
    val nextMethod = oneTimeMethod.takeUnless {
        it == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
    } ?: defaultMethod
    // Wireless debugging is Android 11 and newer. Below that, the card would offer a start that
    // has no wireless debugging toggle or TLS port to reach.
    val wirelessSupported = remember { StartMethodGuard.supportsWirelessDebugging() }
    var developerOptionsOn by remember { mutableStateOf(context.isDeveloperOptionsEnabled()) }
    // The three platform switches, read through the same objects the tiles and widgets use.
    // Android 17 redacts the raw read; those objects ask the shell for the real value, off the
    // main thread. Read again on resume and after every tap, so the buttons show the phone's
    // state rather than the last thing this screen asked for.
    var devOptions by remember { mutableStateOf(LabSwitch.DEVELOPER_OPTIONS.isOn() ?: false) }
    var usbDebugging by remember { mutableStateOf(LabSwitch.USB_DEBUGGING.isOn() ?: false) }
    var wirelessDebugging by remember {
        mutableStateOf(LabSwitch.WIRELESS_DEBUGGING.isOn() ?: false)
    }
    var hidingActive by remember { mutableStateOf(false) }
    var selinuxRes by remember { mutableStateOf<Int?>(null) }
    var seccompRes by remember { mutableStateOf<Int?>(null) }
    var diagnostics by remember { mutableStateOf("") }
    val startStatus by StartStatusReporter.status.collectAsState()

    // A wireless start with no pairing behind it fails at the handshake, and that failure is the
    // only reliable way to learn the device is not paired: a pairing is a connection, not a flag.
    // So it is not left in a card with a Pair button - the pairing flow opens itself, the same
    // dialog that button opens, and the failure goes away with it. If the dialog cannot be shown,
    // the card stays with its button, which is the way out that already existed.
    LaunchedEffect(startStatus) {
        if ((startStatus as? StartStatus.Failed)?.kind == StartFailureKind.PAIRING) {
            runCatching { context.showAccessibilityDialog() }
                .onSuccess { StartStatusReporter.clear() }
        }
    }
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        val preferences = ShizukuSettings.getPreferences()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                null -> {
                    defaultMethod = ShizukuSettings.getStartMethod()
                    startOnBoot = ShizukuSettings.getStartOnBoot(context)
                    rootAvailable = null
                }
                ShizukuSettings.Keys.KEY_START_METHOD -> {
                    defaultMethod = ShizukuSettings.getStartMethod()
                }
                ShizukuSettings.Keys.KEY_START_ON_BOOT -> {
                    startOnBoot = ShizukuSettings.getStartOnBoot(context)
                }
                ShizukuSettings.Keys.KEY_ADB_FALLBACK -> rootAvailable = null
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        defaultMethod = ShizukuSettings.getStartMethod()
        startOnBoot = ShizukuSettings.getStartOnBoot(context)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    LaunchedEffect(running, startStatus) {
        if (running || startStatus is StartStatus.Starting) pickingMethod = false
    }

    LaunchedEffect(pickingMethod) {
        if (pickingMethod) {
            rootAvailable = withContext(Dispatchers.IO) {
                StartMethodGuard.isAvailable(ShizukuSettings.StartMethod.ROOT)
            }
        }
    }

    /**
     * Flips one of the three platform switches, then reads it back.
     *
     * The same call the tiles use, so this row and a tile cannot disagree, and the state shown is
     * the one the platform ended up with: a setting adb refuses leaves the button where it was and
     * the toast says so, instead of a button that moved and a setting that did not.
     *
     * These settings are redacted on Android 17 and read through a shell that needs the server, so
     * the read has no answer while Shizuku is stopped. A tap then flips what the button is showing:
     * the button is the state the person is acting on, and a tap that did nothing at all was the
     * reported bug.
     */
    fun toggleSwitch(switch: LabSwitch, shown: Boolean, show: (Boolean) -> Unit) {
        scope.launch {
            val now = withContext(Dispatchers.IO) {
                val current = switch.isOn() ?: shown
                switch.apply(context, !current)
                switch.isOn()
            }
            // A read that still has no answer after the write must not turn the button off:
            // the last state it had is the only honest one left.
            show(now ?: shown)
            switch.announce(context, now)
        }
    }

    // Android can deliver the permission result to a recreated activity. A remembered callback
    // used to disappear on rotation, so even granting permission could leave the start undone.
    // Save the requested action and its method together until the result arrives.
    var pendingStartAction by rememberSaveable { mutableStateOf<HomeStartAction?>(null) }
    var pendingStartMethod by rememberSaveable { mutableStateOf(defaultMethod) }

    fun performStart(action: HomeStartAction, method: Int, tryPreferredNoWifi: Boolean) {
        if (action == HomeStartAction.OPEN_ADB_PORT) {
            scope.launch { openAdbPortAndStart(context) }
            return
        }
        // A normal start is ignored while the server runs. Restart asks to replace it.
        val restart = action == HomeStartAction.RESTART
        onOneTimeMethodChange(null)
        ShizukuReceiverStarter.start(
            context,
            forceStart = restart,
            userInitiated = true,
            startMethod = method,
            reason = if (restart) "home-restart" else "home-start",
            tryPreferredNoWifi = tryPreferredNoWifi
        )
    }

    val startPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val action = pendingStartAction ?: return@rememberLauncherForActivityResult
        pendingStartAction = null
        val denied = results.filterValues { !it }.keys
        // Android 16 uses NEARBY_WIFI_DEVICES for both discovery and the hotspot. Android 17
        // uses ACCESS_LOCAL_NETWORK for discovery, so denying the separate hotspot grant can
        // still leave ordinary wireless available. See localNetworkPermission and
        // localHotspotPermission for the platform gates.
        val optionalHotspot = localHotspotPermission()?.takeUnless { it == localNetworkPermission() }
        val permanentlyDenied = denied.firstOrNull {
            it != optionalHotspot && context.isPermissionPermanentlyDenied(it)
        }
        if (permanentlyDenied != null) {
            // Android stops showing the dialog after a permanent denial. Open app settings
            // so the user can grant the permission before the start reaches discovery.
            Toast.makeText(
                context,
                context.getString(R.string.permissions_open_settings_hint),
                Toast.LENGTH_LONG
            ).show()
            context.openAppSettings()
            return@rememberLauncherForActivityResult
        }
        // Skip the preferred attempt when its optional hotspot grant is denied. Let the
        // resulting attempt report other failures on the card.
        performStart(action, pendingStartMethod, optionalHotspot == null || optionalHotspot !in denied)
    }

    fun startWithRequiredPermissions(
        @ShizukuSettings.StartMethod method: Int,
        action: HomeStartAction
    ) {
        // Ask before the selected route reaches discovery (Android 16 and later) or requests
        // a local-only hotspot (Android 13 and later). On a fresh install, a denial at that
        // point used to appear only in the log.
        val missing = context.missingStartRuntimePermissions(method)
        if (missing.isEmpty()) {
            performStart(action, method, tryPreferredNoWifi = true)
        } else {
            pendingStartAction = action
            pendingStartMethod = method
            startPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    fun startFromHome(restart: Boolean) {
        val method = nextMethod
        val action = if (restart) HomeStartAction.RESTART else HomeStartAction.START
        if (method == ShizukuSettings.StartMethod.ROOT && StartMethodGuard.allowsAdbFallback()) {
            // Root probing can spawn a shell. Resolve it off the main thread before asking for
            // permissions so a Root request that becomes an ADB start gets the right prompt.
            scope.launch {
                val resolved = withContext(Dispatchers.IO) { StartMethodGuard.resolve(method) }
                startWithRequiredPermissions(resolved, action)
            }
        } else {
            startWithRequiredPermissions(method, action)
        }
    }

    fun setStartOnBoot(enabled: Boolean) {
        ShizukuSettings.setStartOnBoot(context, enabled)
        startOnBoot = ShizukuSettings.getStartOnBoot(context)
    }

    /**
     * Reads everything the home screen shows, so no row keeps a value from an earlier
     * state. Called on resume, on every state change (a start or stop finishing) and
     * once at first composition.
     */
    suspend fun refresh() {
        ShizukuStateMachine.update()
        running = ShizukuStateMachine.isRunning()
        batteryIgnored = SettingsHelper.isIgnoringBatteryOptimizations(context)
        startOnBoot = ShizukuSettings.getStartOnBoot(context)
        developerOptionsOn = context.isDeveloperOptionsEnabled()
        // Not the watch being up, which is a different question with two other answers: it is up
        // for force dark as well, and up for a list that a mode has been switched off around.
        // Only hiding that is armed and live makes the warning under it true.
        hidingActive = HidingWatchService.isRunning() && Hiding.isActive()
        // Restart can still be pending or have failed while the previous server is running.
        if (running) {
            if (startStatus is StartStatus.Starting && !AdbStartRun.startInProgress()) {
                // An attempt completed by another path can otherwise leave progress stuck.
                StartStatusReporter.clear()
            }
        } else {
            // The other state with nothing left to report: a failure whose cause was dealt with
            // while the app was away. This screen refreshes when it comes back into view, which is
            // exactly when somebody has just been to Developer options or to the accessibility
            // list and done what the message asked for - so the message is asked about again, and
            // dropped when the thing it wanted is now true. Leaving it there asks for the same
            // step twice and hides the next one behind a Start press.
            val status = StartStatusReporter.status.value
            if (status is StartStatus.Failed &&
                !status.kind.stillInTheWay(
                    wifiConnected = EnvironmentUtils.isWifiConnected(),
                    wirelessDebuggingOn = EnvironmentUtils.isWirelessDebuggingEnabled(),
                    adbPort = EnvironmentUtils.getAdbTcpPort()
                )
            ) {
                // Written down because the message it drops is the one somebody was looking at: a
                // report that says "the step went away" or "the step never went away" is answered
                // by this line, and by nothing else.
                Diag.info(TAG, "dropping the start failure whose cause is gone: ${status.kind}")
                StartStatusReporter.clear()
            }
        }

        withContext(Dispatchers.IO) {
            // The redacted switches ask the shell, so they are read here rather than on the
            // main thread.
            // An unreadable switch keeps the state the button already shows. Forcing it off
            // made a stopped server look as if it had turned wireless debugging off, when the
            // setting was still on in Developer options.
            devOptions = LabSwitch.DEVELOPER_OPTIONS.isOn() ?: devOptions
            usbDebugging = LabSwitch.USB_DEBUGGING.isOn() ?: usbDebugging
            wirelessDebugging = LabSwitch.WIRELESS_DEBUGGING.isOn() ?: wirelessDebugging
            // Reset rather than keep: the card must not show the uid of a server that is
            // gone.
            uid = if (running) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1
            // Root can disappear after an OTA or a root manager change. On debuggable builds,
            // adbd can still satisfy the probe when the user allows ADB fallback.
            val rooted = runCatching { EnvironmentUtils.isRooted() }.getOrDefault(false)
            rootAvailable = rooted || (StartMethodGuard.allowsAdbFallback() && AdbRoot.isSupported())
            val (selinux, seccomp) = readDeviceStatus()
            selinuxRes = selinux
            seccompRes = seccomp
            // Read off the same pass as the rest of the state, so the card cannot describe a
            // service that was there when the screen appeared and not now.
            diagnostics = buildDiagnostics(
                context = context,
                running = running,
                uid = uid,
                method = defaultMethod,
                hidingActive = hidingActive,
                batteryIgnored = batteryIgnored,
                rooted = rooted
            )
        }
    }

    /**
     * Undoes our own "ADB without Developer options" setting: the flag goes back on, so the
     * screens the failed start wanted are reachable again.
     */
    fun turnDeveloperOptionsBackOn() {
        ShizukuSettings.setAdbWithoutDeveloperOptions(context, false)
        restoreDeveloperOptions(context)
        scope.launch { refresh() }
    }

    DisposableEffect(Unit) {
        val listener: (ShizukuStateMachine.State) -> Unit = {
            // Covers "after each start": refresh every row, not just the state flag.
            scope.launch { refresh() }
        }
        ShizukuStateMachine.addListener(listener)
        onDispose { ShizukuStateMachine.removeListener(listener) }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch { refresh() }

        // Asked again every time the screen comes back: what clears this is the platform reading
        // the declaration, or a reboot, and a warning that outlives its cause is one nobody reads.
        permissionOwner = readPermissionOwnership(context)
    }

    LaunchedEffect(Unit) {
        refresh()

        // Asked once when the screen first opens, and again on every resume: a reinstall
        // commonly leaves the platform answering with a package that owns Shizuku's permission
        // and is not installed any more, and this is what tells the user whose it is.
        permissionOwner = readPermissionOwnership(context)

        updateAvailable = runCatching {
            UpdateHelper.isCheckForUpdatesEnabled() && UpdateHelper.isNewUpdateAvailable()
        }.getOrDefault(false)
        if (updateAvailable) {
            runCatching { UpdateHelper.updateLastPromptedVersion() }
        }    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.app_name)) },
            windowInsets = watchTopAppBarInsets(),
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
            // A warning about where Android says Shizuku's permission lives, and nothing more:
            // every part of the app works with it wrong, but other apps look Shizuku up by that
            // permission, so finding out what they find is worth saying - once, and out of the way.
            val ownership = permissionOwner
            if (ownership !is PermissionOwnership.Ours && ownership != permissionWarningDismissed) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = MaterialTheme.shapes.large
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    if (ownership is PermissionOwnership.Other)
                                        R.string.home_dialog_duplicate_app_detected_title
                                    else R.string.home_dialog_reboot_required_title
                                ),
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = if (ownership is PermissionOwnership.Other) {
                                    stringResource(
                                        R.string.home_permission_owned_by,
                                        ownership.packageName
                                    )
                                } else {
                                    stringResource(R.string.home_permission_not_registered)
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                            PillButtonQuiet(onClick = { permissionWarningDismissed = ownership }) {
                                Text(stringResource(R.string.action_dismiss))
                            }
                        }
                    }
                }
            }

            if (updateAvailable) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        shape = MaterialTheme.shapes.large
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.snackbar_update_available),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            PillButton(
                                enabled = !updateInProgress,
                                onClick = {
                                    updateInProgress = true
                                    scope.launch {
                                        try {
                                            UpdateHelper.update()
                                        } finally {
                                            updateInProgress = false
                                        }
                                    }
                                }
                            ) { Text(stringResource(R.string.snackbar_action_update)) }
                        }
                    }
                }
            }

            (startStatus as? StartStatus.Failed)?.let { failed ->
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = MaterialTheme.shapes.large
                    ) {
                        // Message on top, actions stacked full-width underneath: in a row
                        // they sat shoulder-to-shoulder and read as one control.
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                // The failures that name a command to run mark it with <b>,
                                // which used to arrive here as the tags themselves.
                                text = "${stringResource(R.string.start_failed)}: " +
                                    failed.message.stripHtmlTags(),
                                style = MaterialTheme.typography.bodyMedium
                            )

                            // Two of these failures are answered by a screen that lives
                            // under Developer options, which our own setting can hide so
                            // those cards say why, and offer the one tap that puts it back
                            // instead of a button that opens nothing.
                            val needsDeveloperOptions =
                                failed.kind == StartFailureKind.SETTINGS ||
                                    failed.kind == StartFailureKind.PAIRING
                            val developerOptionsHidden =
                                needsDeveloperOptions && !developerOptionsOn

                            if (developerOptionsHidden) {
                                Text(
                                    text = stringResource(R.string.start_failed_developer_options_off),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 8.dp)
                                )
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (developerOptionsHidden) {
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = { turnDeveloperOptionsBackOn() },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError
                                        )
                                    ) {
                                        Text(stringResource(R.string.action_turn_on_developer_options))
                                    }
                                } else if (failed.kind == StartFailureKind.WIFI) {
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            runCatching {
                                                context.startActivity(
                                                    SettingsPage.InternetPanel.buildIntent(context)
                                                )
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError
                                        )
                                    ) { Text(stringResource(R.string.action_connect_wifi)) }
                                } else if (failed.kind == StartFailureKind.PORT) {
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            // Opening the classic port borrows a wireless
                                            // connection on Android 11 and later, so it can
                                            // need discovery permission. Without Wi-Fi the card
                                            // can offer Connect. Older releases lack wireless
                                            // debugging and can use the computer's ADB command.
                                            startWithRequiredPermissions(
                                                ShizukuSettings.StartMethod.USB,
                                                HomeStartAction.OPEN_ADB_PORT
                                            )
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError
                                        )
                                    ) { Text(stringResource(R.string.action_open_adb_port)) }
                                } else if (failed.kind == StartFailureKind.SETTINGS) {
                                    // The same thing the adb command would buy, done by hand:
                                    // switching wireless debugging on in Developer options.
                                    // Shizuku can't do it without WRITE_SECURE_SETTINGS, but
                                    // the user can, and not everyone has adb to hand.
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            runCatching {
                                                SettingsPage.Developer.HighlightWirelessDebugging
                                                    .launch(context)
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError
                                        )
                                    ) { Text(stringResource(R.string.action_open_wireless_debugging)) }
                                } else if (failed.kind == StartFailureKind.PAIRING) {
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                                // Pair without typing: the code is read out
                                                // of the system dialog. The manual flow
                                                // stays one tap away in that dialog.
                                                runCatching { context.showAccessibilityDialog() }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError
                                        )
                                    ) { Text(stringResource(R.string.action_pair)) }
                                }

                                OutlinedButton(
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = { StartStatusReporter.clear() },
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.onErrorContainer
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                ) { Text(stringResource(R.string.action_dismiss)) }
                            }
                        }
                    }
                }
            }

            if (!batteryIgnored) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = MaterialTheme.shapes.large
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = stringResource(R.string.home_battery_warning),
                                style = MaterialTheme.typography.bodyMedium
                            )

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 16.dp)
                            ) {
                                Button(
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        SettingsHelper.requestIgnoreBatteryOptimizationsPrivileged(context) {
                                            batteryIgnored = SettingsHelper.isIgnoringBatteryOptimizations(context)
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    )
                                ) { Text(stringResource(R.string.snackbar_action_fix)) }
                            }
                        }
                    }
                }
            }

            // Said here rather than only on the lists, because this is the screen somebody
            // looks at when Shizuku is not running and they want to know why. While hiding is
            // live, a server that dies on its own, and comes back on its own, is the expected
            // behaviour - and an app that hides the connection it runs on cannot avoid it.
            if (hidingActive) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        shape = MaterialTheme.shapes.large
                    ) {
                        // The summary alone: the sentence already says what is happening and why,
                        // and a heading over one line of text read as a label for itself.
                        Text(
                            text = stringResource(R.string.home_hiding_active_note),
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            item {
                StatusCard(
                    running = running,
                    uid = uid,
                    defaultMethod = defaultMethod,
                    nextMethod = nextMethod,
                    expanded = pickingMethod,
                    wirelessSupported = wirelessSupported,
                    rootAvailable = rootAvailable,
                    onChooseMethod = if (!running && startStatus !is StartStatus.Starting) {
                        { pickingMethod = !pickingMethod }
                    } else {
                        null
                    },
                    onSelect = { method ->
                        onOneTimeMethodChange(method.takeUnless { it == defaultMethod })
                    },
                    onSetDefault = {
                        ShizukuSettings.setStartMethod(nextMethod)
                        onOneTimeMethodChange(null)
                        scope.launch { refresh() }
                    },
                    onPair = {
                        pickingMethod = false
                        context.showAccessibilityDialog()
                    },
                    onShowAdbCommand = { showAdbCommand = true }
                )
            }

            item {
                // The actions sit outside the status card and stay on screen in the
                // same place, so the buttons don't move around as the state changes.
                ServerActionButtons(
                    running = running,
                    starting = startStatus is StartStatus.Starting,
                    startOnBoot = startOnBoot,
                    onStart = { startFromHome(restart = false) },
                    // One tap, no confirmation: stopping is a normal action and the
                    // dialog only slowed it down. The shared stop also cancels a start that
                    // is still queued, which a bare Shizuku.exit() cannot reach.
                    onStop = { stopShizuku(context) },
                    // The same battery prerequisite the Settings switch applies, because a boot
                    // start that the system is free to kill is not the setting the user asked for.
                    onToggleStartOnBoot = {
                        if (!startOnBoot && !batteryIgnored && !EnvironmentUtils.isTelevision()) {
                            showBootBatteryPrompt = true
                        } else {
                            setStartOnBoot(!startOnBoot)
                        }
                    },
                    onRestart = { startFromHome(restart = true) }
                )
            }
            item {
                // The three debugging switches, under the server's own, because they are what
                // starting needs and what a person turns off when they are done. Blue is on and
                // the quiet surface is off. The icons name each switch without colour.
                DebuggingActionButtons(
                    devOptions = devOptions,
                    usbDebugging = usbDebugging,
                    wirelessDebugging = wirelessDebugging,
                    onDevOptions = {
                        toggleSwitch(LabSwitch.DEVELOPER_OPTIONS, devOptions) { devOptions = it }
                    },
                    onUsbDebugging = {
                        toggleSwitch(LabSwitch.USB_DEBUGGING, usbDebugging) { usbDebugging = it }
                    },
                    wirelessSupported = wirelessSupported,
                    onWirelessDebugging = {
                        toggleSwitch(LabSwitch.WIRELESS_DEBUGGING, wirelessDebugging) {
                            wirelessDebugging = it
                        }
                    }
                )
            }
            item {
                SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
                    // Same rows KernelSU's manager shows, so the device is described the
                    // same way in both apps.
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.home_device_manager_version)) },
                            supportingContent = { Text(BuildConfig.VERSION_NAME) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.home_device_android_version)) },
                            supportingContent = { Text(androidVersion()) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.home_device_kernel_version)) },
                            supportingContent = { Text(kernelVersion()) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.home_device_model)) },
                            supportingContent = { Text(deviceModel()) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.home_device_fingerprint)) },
                            supportingContent = { Text(Build.FINGERPRINT ?: "-") }
                        )
                    }
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.home_device_selinux)) },
                            supportingContent = { Text(selinuxRes?.let { stringResource(it) } ?: "-") }
                        )
                    }
                    item {
                        SegmentedListItem(
                            headlineContent = { Text(stringResource(R.string.home_device_seccomp)) },
                            supportingContent = { Text(seccompRes?.let { stringResource(it) } ?: "-") }
                        )
                    }
                }
            }

            if (diagnostics.isNotEmpty()) {
                item {
                    // Last of the state, after the device rows: the status card is the
                    // glance, this is the whole answer, and it is the one place that puts it
                    // on the clipboard. Whoever needs it has already scrolled this far.
                    DiagnosticsCard(
                        text = diagnostics,
                        onCopy = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                as ClipboardManager
                            clipboard.setPrimaryClip(
                                ClipData.newPlainText(
                                    context.getString(R.string.diagnostics_title),
                                    diagnostics
                                )
                            )
                            Toast.makeText(
                                context,
                                R.string.diagnostics_copied,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }
            }

            item {
                // The other half of the About row in Settings, and at the end of the page
                // rather than the top: nobody opens this app to be asked, and the person who
                // has scrolled past the device details is the one who has got something out
                // of it. Same page, same way of opening it.
                ExpressiveCard(
                    icon = Icons.Rounded.Coffee,
                    title = stringResource(R.string.settings_support_coffee),
                    body = stringResource(R.string.home_support_body),
                    onClick = {
                        CustomTabsHelper.launchUrlOrCopy(
                            context,
                            context.getString(R.string.buymeacoffee_url)
                        )
                    }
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

    if (showAdbCommand) {
        AppAlertDialog(
            onDismissRequest = { showAdbCommand = false },
            title = { Text(stringResource(R.string.home_start_via_adb_command)) },
            text = { Text(Starter.adbCommand, fontFamily = FontFamily.Monospace) },
            confirmButton = {
                PillButton(onClick = {
                    if (ClipboardUtils.put(context, Starter.adbCommand)) {
                        Toast.makeText(context, context.getString(R.string.toast_copied_to_clipboard), Toast.LENGTH_SHORT).show()
                    }
                    showAdbCommand = false
                }) { Text(stringResource(R.string.intents_copy)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { showAdbCommand = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    if (showBootBatteryPrompt) {
        AppAlertDialog(
            onDismissRequest = { showBootBatteryPrompt = false },
            title = { Text(stringResource(R.string.tools_battery)) },
            text = { Text(stringResource(R.string.snackbar_battery_optimization_settings)) },
            confirmButton = {
                PillButton(onClick = {
                    SettingsHelper.requestIgnoreBatteryOptimizationsPrivileged(context) {
                        batteryIgnored = SettingsHelper.isIgnoringBatteryOptimizations(context)
                    }
                    setStartOnBoot(true)
                    showBootBatteryPrompt = false
                }) { Text(stringResource(R.string.snackbar_action_fix)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { showBootBatteryPrompt = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeStartMethodPicker(
    selected: Int,
    defaultMethod: Int,
    wirelessSupported: Boolean,
    rootAvailable: Boolean?,
    onSelect: (Int) -> Unit,
    onSetDefault: () -> Unit,
    onPair: () -> Unit
) {
    val methods = buildList {
        if (wirelessSupported) add(ShizukuSettings.StartMethod.WIRELESS)
        add(ShizukuSettings.StartMethod.USB)
        add(ShizukuSettings.StartMethod.ROOT)
        add(ShizukuSettings.StartMethod.SYSTEM)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        methods.forEach { method ->
            val isSelected = method == selected
            val isWireless = method == ShizukuSettings.StartMethod.WIRELESS
            val supporting = listOfNotNull(
                when {
                    method == defaultMethod -> stringResource(R.string.home_status_started_default)
                    isSelected -> stringResource(R.string.home_use_start_method_once)
                    else -> null
                },
                if (method == ShizukuSettings.StartMethod.ROOT && rootAvailable == false) {
                    stringResource(R.string.home_root_not_detected)
                } else {
                    null
                }
            ).joinToString("\n").takeIf { it.isNotEmpty() }
            val canSetDefault = method != defaultMethod
            Surface(
                color = if (isSelected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    Color.Transparent
                },
                shape = MaterialTheme.shapes.small
            ) {
                Column {
                    ChoiceRow(
                        selected = isSelected,
                        label = stringResource(startMethodLabelRes(method)),
                        supporting = supporting,
                        onClick = { onSelect(method) }
                    )
                    if (isSelected && (isWireless || canSetDefault)) {
                        if (isWireless) {
                            HomeNoWifiStartOption()
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.End
                        ) {
                            if (isWireless) {
                                TextButton(onClick = onPair) {
                                    Text(stringResource(R.string.dialog_adb_pairing_title))
                                }
                            }
                            if (canSetDefault) {
                                TextButton(onClick = onSetDefault) {
                                    Text(stringResource(R.string.home_set_default_start_method))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeNoWifiStartOption() {
    var checked by remember { mutableStateOf(ShizukuSettings.getPreferNoWifiStart()) }
    DisposableEffect(Unit) {
        val preferences = ShizukuSettings.getPreferences()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == ShizukuSettings.Keys.KEY_PREFER_NO_WIFI_START) {
                checked = ShizukuSettings.getPreferNoWifiStart()
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        checked = ShizukuSettings.getPreferNoWifiStart()
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .televisionFocusShape(MaterialTheme.shapes.small)
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = ShizukuSettings::setPreferNoWifiStart
            )
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Checkbox(checked = checked, onCheckedChange = null)
        }
        Text(
            text = stringResource(R.string.settings_prefer_no_wifi_start),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun StatusCard(
    running: Boolean,
    uid: Int,
    defaultMethod: Int,
    nextMethod: Int,
    expanded: Boolean,
    wirelessSupported: Boolean,
    rootAvailable: Boolean?,
    onChooseMethod: (() -> Unit)?,
    onSelect: (Int) -> Unit,
    onSetDefault: () -> Unit,
    onPair: () -> Unit,
    onShowAdbCommand: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
        StatusSummaryCard(
            running = running,
            nextMethod = nextMethod,
            defaultMethod = defaultMethod,
            expanded = expanded,
            wirelessSupported = wirelessSupported,
            rootAvailable = rootAvailable,
            onChooseMethod = onChooseMethod,
            onSelect = onSelect,
            onSetDefault = onSetDefault,
            onPair = onPair,
            onShowAdbCommand = onShowAdbCommand
        )
        StatusFactsCard(
            running = running,
            uid = uid,
            startMethodLabelRes = startMethodLabelRes(defaultMethod)
        )
    }
}

/**
 * The state at a glance: the badge, what the service is doing, and whether it is active.
 * The facts moved to their own card underneath so the summary can breathe and the values
 * keep their own alignment.
 */
@Composable
private fun StatusSummaryCard(
    running: Boolean,
    nextMethod: Int,
    defaultMethod: Int,
    expanded: Boolean,
    wirelessSupported: Boolean,
    rootAvailable: Boolean?,
    onChooseMethod: (() -> Unit)?,
    onSelect: (Int) -> Unit,
    onSetDefault: () -> Unit,
    onPair: () -> Unit,
    onShowAdbCommand: () -> Unit
) {
    // "Stopped" is a normal state, not an error a red container made the primary action
    // clash. Use a neutral surface instead.
    val containerColor = if (running) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (running) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val shape = MaterialTheme.shapes.large
    val outlined = LocalAmoledTheme.current && !running
    val chooseLabel = stringResource(R.string.home_choose_start_method)
    val chooseModifier = if (onChooseMethod == null) Modifier else Modifier.clickable(
        role = Role.Button,
        onClickLabel = chooseLabel,
        onClick = onChooseMethod
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (outlined) {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                } else {
                    Modifier
                }
            ),
        color = containerColor,
        contentColor = contentColor,
        shape = shape
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(chooseModifier)
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Same tint as the old status icon: the badge is that colour at low alpha,
                // so the glyph keeps its contrast instead of becoming a second colour role.
                // AMOLED paints every surface black, so the ring is what keeps the badge
                // from disappearing into the stopped card.
                Surface(
                    modifier = Modifier.size(58.dp),
                    shape = CircleShape,
                    color = contentColor.copy(alpha = 0.12f),
                    contentColor = contentColor,
                    border = if (LocalAmoledTheme.current) {
                        BorderStroke(1.dp, contentColor.copy(alpha = 0.45f))
                    } else {
                        null
                    }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (running) Icons.Rounded.Check else Icons.Rounded.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(
                            if (running) R.string.status_running_short else R.string.status_stopped_short
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        if (running) {
                            stringResource(R.string.home_status_service_active)
                        } else {
                            stringResource(
                                R.string.home_next_start_method,
                                stringResource(startMethodLabelRes(nextMethod))
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor.copy(alpha = 0.82f)
                    )
                }
                if (onChooseMethod != null) {
                    Icon(
                        if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = contentColor
                    )
                }
            }

            if (expanded && onChooseMethod != null) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    color = contentColor.copy(alpha = 0.18f)
                )
                Column(
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    HomeStartMethodPicker(
                        selected = nextMethod,
                        defaultMethod = defaultMethod,
                        wirelessSupported = wirelessSupported,
                        rootAvailable = rootAvailable,
                        onSelect = onSelect,
                        onSetDefault = onSetDefault,
                        onPair = onPair
                    )
                    ChoiceActionRow(
                        label = stringResource(R.string.home_start_via_adb_command),
                        icon = Icons.Rounded.Computer,
                        onClick = onShowAdbCommand
                    )
                }
            }
        }
    }
}

/**
 * The facts from the old status card, now in their own row: how the server was started,
 * what Start will do next, the wire, and the uid. The same facts are also in the diagnostics
 * card at the end of the page, where they are one block for copying.
 */
@Composable
private fun StatusFactsCard(
    running: Boolean,
    uid: Int,
    @StringRes startMethodLabelRes: Int
) {
    val context = LocalContext.current
    val shape = MaterialTheme.shapes.large
    val borderColor = if (LocalAmoledTheme.current) {
        MaterialTheme.colorScheme.outlineVariant
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    val facts = listOf(
        StatusFactEntry(
            label = R.string.home_status_started_with,
            value = if (running) startedWithLabel(context, uid)
            else stringResource(R.string.status_value_none)
        ),
        StatusFactEntry(
            label = R.string.home_status_started_default,
            value = stringResource(startMethodLabelRes)
        ),
        StatusFactEntry(
            label = R.string.home_status_transport_label,
            value = if (running) transportLabel(context, uid)
            else stringResource(R.string.status_value_none)
        ),
        StatusFactEntry(
            label = R.string.uid_label,
            value = if (uid < 0) stringResource(R.string.status_value_none) else uid.toString(),
            detail = uidName(context, uid)
        )
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, shape),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = shape
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 14.dp),
            // Top, not centre: the uid has a detail line under it, and centring the column
            // lifted its label above the other three.
            verticalAlignment = Alignment.Top
        ) {
            facts.forEachIndexed { index, fact ->
                if (index > 0) {
                    VerticalDivider(
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .height(44.dp),
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                }
                StatusFact(
                    fact,
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                )
            }
        }
    }
}

/**
 * KernelSU's fallback for the device name: manufacturer, brand when it differs, model.
 * Their per-manufacturer "marketing name" properties (Samsung, Xiaomi, OPPO…) could be
 * layered on top later; on a Nothing phone this is the name KSU shows too.
 */
/** What this screen's own decisions are filed under in the on-device log. */
private const val TAG = "StartStatus"

private fun deviceModel(): String = buildString {
    // Capitalised because manufacturers report themselves in lowercase ("samsung"),
    // and without their marketing-name layer there is nothing else to show.
    append(Build.MANUFACTURER.replaceFirstChar { it.uppercase() })
    if (!Build.BRAND.equals(Build.MANUFACTURER, ignoreCase = true)) {
        append(' ').append(Build.BRAND)
    }
    append(' ').append(Build.MODEL)
}

private fun kernelVersion(): String = System.getProperty("os.version").orEmpty().ifEmpty { "-" }

/** The Android release beside its API level, which is the pair that names it: "16 (SDK 36)". */
private fun androidVersion(): String = "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"

/** The kernel's SELinux state for the device card; see [readSelinuxMode]. */
@StringRes
private fun readSelinuxStatus(): Int? = when (readSelinuxMode()) {
    SelinuxMode.ENFORCING -> R.string.selinux_enforcing
    SelinuxMode.PERMISSIVE -> R.string.selinux_permissive
    SelinuxMode.DISABLED -> R.string.selinux_disabled
    null -> null
}

/** Seccomp mode for this process, from our own /proc entry. */
@StringRes
private fun readSeccompStatus(): Int? {
    val mode = runCatching {
        File("/proc/self/status").readLines()
            .firstOrNull { it.startsWith("Seccomp:") }
            ?.substringAfter(':')
            ?.trim()
    }.getOrNull()

    return when (mode) {
        "0" -> R.string.seccomp_disabled
        "1" -> R.string.seccomp_strict
        "2" -> R.string.seccomp_filter
        else -> null
    }
}

/** Reads what the device card shows, off the main thread. */
private fun readDeviceStatus(): Pair<Int?, Int?> = readSelinuxStatus() to readSeccompStatus()

/**
 * One fact in the status row. Each takes an equal share of the width so the rules land in
 * even gaps, and long values ellipsise inside their share rather than pushing the next one
 * along.
 */
private data class StatusFactEntry(
    @StringRes val label: Int,
    val value: String,
    /** A quieter line under the value, for what the value is called rather than what it is. */
    val detail: String? = null
)

/**
 * One fact: its label above its value, centred in its own share of the row. The four columns
 * are equals, so centring them keeps the gaps even and stops the last one reading as a
 * separate, flush-left block.
 */
@Composable
private fun StatusFact(fact: StatusFactEntry, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AutoSizeText(
            text = stringResource(fact.label),
            style = MaterialTheme.typography.bodySmall,
            color = LocalContentColor.current.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            maxLines = 1
        )
        AutoSizeText(
            text = fact.value,
            // One step up from the label and no more: four facts share the width. The value
            // may use two lines, but its font shrinks first so the row keeps its shape.
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            maxLines = 2
        )
        fact.detail?.let {
            AutoSizeText(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = LocalContentColor.current.copy(alpha = 0.7f),
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

/** The platform debugging switches share one row below the service actions. */
@Composable
private fun DebuggingActionButtons(
    devOptions: Boolean,
    usbDebugging: Boolean,
    wirelessDebugging: Boolean,
    wirelessSupported: Boolean,
    onDevOptions: () -> Unit,
    onUsbDebugging: () -> Unit,
    onWirelessDebugging: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DebuggingButton(
            icon = Icons.Rounded.Code,
            label = stringResource(R.string.home_switch_dev_options),
            on = devOptions,
            onClick = onDevOptions
        )
        DebuggingButton(
            icon = Icons.Rounded.Usb,
            label = stringResource(R.string.home_switch_usb),
            on = usbDebugging,
            labelMaxLines = 1,
            onClick = onUsbDebugging
        )
        if (wirelessSupported) {
            DebuggingButton(
                icon = Icons.Rounded.Wifi,
                label = stringResource(R.string.home_switch_wireless),
                on = wirelessDebugging,
                onClick = onWirelessDebugging
            )
        }
    }
}

@Composable
private fun RowScope.DebuggingButton(
    icon: ImageVector,
    label: String,
    on: Boolean,
    labelMaxLines: Int = 2,
    onClick: () -> Unit
) {
    Button(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 64.dp),
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
        // The active debugging state follows the wallpaper accent with dynamic colour
        // enabled and the app's seed colour otherwise.
        colors = ButtonDefaults.buttonColors(
            containerColor = if (on) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = if (on) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant
        ),
        // On the pure black theme that off container is black as well, so the button itself
        // disappeared into the page and left three labels floating with nothing around them.
        // The same hairline the other quiet buttons wear is what says where it is.
        border = if (LocalAmoledTheme.current && !on) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        } else {
            null
        }
    ) {
        Row(
            // No fillMaxWidth here: the icon and label are centred as one group. Letting the
            // label take the remaining width centred the text inside its own box but left the
            // icon at the button's edge, which is what still read as left-aligned.
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            AutoSizeText(
                // Some USB translations already contain a newline, so flatten it for the
                // single-line label. For two-line labels, break after the first word so
                // translators can keep their wording and a long word can shrink to avoid a
                // stray fragment on a third line.
                text = if (labelMaxLines == 1) label.replace('\n', ' ').trim()
                else label.replaceFirst(' ', '\n'),
                textAlign = TextAlign.Center,
                maxLines = labelMaxLines,
                fillWidth = false
            )
        }
    }
}

/** A button's glyph and label, kept together and centred in the pill. */
@Composable
private fun ButtonIconLabel(
    icon: ImageVector,
    label: String,
    textAlign: TextAlign = TextAlign.Center
) {
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            textAlign = textAlign
        )
    }
}

private val BootBlue = Color(0xFF2563EB)

/**
 * Start and Stop share a button. A separate Restart button stays in place as the service changes
 * state and becomes available when the service is running.
 */
@Composable
private fun ServerActionButtons(
    running: Boolean,
    starting: Boolean,
    startOnBoot: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onToggleStartOnBoot: () -> Unit,
    onRestart: () -> Unit
) {
    // The smaller horizontal padding gives long words room before they wrap. The minimum
    // height leaves room to grow, and the explicit pill shape keeps the wrapped button round.
    val buttonPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
    // The earlier wireless card could spend about two minutes looking for a port, during which
    // a spinner alone looked stuck. Keep Stop available so a long startup can be cancelled.
    val serviceActive = running || starting
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
            onClick = if (serviceActive) onStop else onStart,
            shape = CircleShape,
            contentPadding = buttonPadding,
            // The error role marks Stop as destructive even when the theme seed changes.
            colors = if (serviceActive) {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            } else {
                ButtonDefaults.buttonColors()
            }
        ) {
            ButtonIconLabel(
                icon = if (serviceActive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                label = stringResource(
                    if (serviceActive) R.string.action_stop else R.string.action_start
                )
            )
        }

        Button(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
            onClick = onToggleStartOnBoot,
            shape = CircleShape,
            contentPadding = buttonPadding,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (startOnBoot) BootBlue
                else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (startOnBoot) Color.White
                else MaterialTheme.colorScheme.onSurface
            )
        ) {
            ButtonIconLabel(
                icon = Icons.Rounded.RestartAlt,
                label = stringResource(
                    if (startOnBoot) R.string.home_boot_autostart_on
                    else R.string.home_boot_autostart_off
                )
            )
        }

        Button(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
            enabled = running && !starting,
            onClick = onRestart,
            shape = CircleShape,
            contentPadding = buttonPadding
        ) {
            ButtonIconLabel(
                icon = Icons.Rounded.Refresh,
                label = stringResource(R.string.action_restart)
            )
        }
    }
}

/**
 * What Android answers about Shizuku's own permission.
 *
 * Both look-ups are wrapped because "not there" is one of the answers and the platform says it by
 * throwing. The group is asked as well as the permission: a reinstall can leave either of them
 * unprocessed, and the two together are what tells the two states apart.
 */
private fun readPermissionOwnership(context: Context): PermissionOwnership {
    val manager = context.packageManager
    val owner = runCatching {
        manager.getPermissionInfo(Manifest.permission.API_V23, 0).packageName
    }.getOrNull()
    val groupResolved = runCatching {
        manager.getPermissionGroupInfo(Manifest.permission_group.API, 0)
    }.isSuccess

    return permissionOwnership(context.packageName, owner, groupResolved)
}


