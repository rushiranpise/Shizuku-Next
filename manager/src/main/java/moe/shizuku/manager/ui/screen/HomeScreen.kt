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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Wifi
import moe.shizuku.manager.ui.component.AppAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import moe.shizuku.manager.Helps
import moe.shizuku.manager.Manifest
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbRoot
import moe.shizuku.manager.adb.AdbStarter
import moe.shizuku.manager.home.showAccessibilityDialog
import moe.shizuku.manager.home.startAutomaticPairing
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
import moe.shizuku.manager.start.needsLocalHotspotPermissionFor
import moe.shizuku.manager.start.needsLocalNetworkPermissionFor
import moe.shizuku.manager.start.openAppSettings
import moe.shizuku.manager.start.openAdbPortAndStart
import moe.shizuku.manager.start.stopShizuku
import moe.shizuku.manager.start.StartMethodGuard
import moe.shizuku.manager.start.startMethodLabelRes
import moe.shizuku.manager.starter.Starter
import moe.shizuku.manager.ui.component.AutoSizeText
import moe.shizuku.manager.ui.component.ExpressiveCard
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.theme.LocalAmoledTheme
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.UpdateNotesDialog
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.utils.CustomTabsHelper
import moe.shizuku.manager.utils.DebugSwitchState
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.PermissionOwnership
import moe.shizuku.manager.utils.SelinuxMode
import moe.shizuku.manager.utils.SettingsHelper
import moe.shizuku.manager.utils.SettingsPage
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.permissionOwnership
import moe.shizuku.manager.utils.readSelinuxMode
import moe.shizuku.manager.utils.UpdateHelper
import moe.shizuku.manager.utils.releaseNotesText
import rikka.core.util.ClipboardUtils
import rikka.shizuku.Shizuku

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(bottomPadding: Dp) {
    val context = LocalContext.current

    var running by remember { mutableStateOf(ShizukuStateMachine.isRunning()) }
    var uid by remember { mutableStateOf(if (running) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1) }
    var batteryIgnored by remember {
        mutableStateOf(SettingsHelper.isIgnoringBatteryOptimizations(context))
    }
    var showAdbCommand by remember { mutableStateOf(false) }
    // What Android says about who owns Shizuku's permission. Reported, never enforced: neither
    // answer it can give keeps Shizuku from working, see PermissionOwnership.
    var permissionOwner by remember { mutableStateOf<PermissionOwnership>(PermissionOwnership.Ours) }
    // The warning already read and put away. Only that one is hidden, so a state that changes
    // still comes up.
    var permissionWarningDismissed by remember { mutableStateOf<PermissionOwnership?>(null) }
    // The release the card offers, notes included: null when there is nothing newer.
    var pendingUpdate by remember { mutableStateOf<UpdateHelper.Release?>(null) }
    var showChangelog by remember { mutableStateOf(false) }
    var rooted by remember { mutableStateOf(false) }
    // Debuggable builds can give adbd root without a root manager. The Root card, the
    // configured Root method and the Root option in Settings all follow this answer.
    var adbRootSupported by remember { mutableStateOf(false) }
    var startMethod by remember { mutableStateOf(ShizukuSettings.getStartMethod()) }
    // Whether the device trusts this app's ADB key. Read from the record rather than asked of
    // the platform, which has no flag for it: see ShizukuSettings.getAdbPaired.
    var paired by remember { mutableStateOf(ShizukuSettings.getAdbPaired()) }
    // Whether the classic ADB port is there right now. A start over it needs no pairing, so
    // the wireless handshake is not the only route while it is open.
    var classicPortOpen by remember { mutableStateOf(false) }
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
    // Saved, so the section somebody opened is still open after a rotation.
    var otherMethodsOpen by rememberSaveable { mutableStateOf(false) }
    var selinuxRes by remember { mutableStateOf<Int?>(null) }
    var seccompRes by remember { mutableStateOf<Int?>(null) }
    var diagnostics by remember { mutableStateOf("") }
    val startStatus by StartStatusReporter.status.collectAsState()

    // A start on a device that has not paired fails at the handshake. The pairing record says
    // where that stands before the attempt, so the wireless Start becomes a Pair button on a
    // fresh install. This stays as the fallback for the one case the record cannot know: the
    // device forgot the key, and only the failed handshake can say so.
    LaunchedEffect(startStatus) {
        if ((startStatus as? StartStatus.Failed)?.kind == StartFailureKind.PAIRING) {
            runCatching { context.showAccessibilityDialog() }
                .onSuccess { StartStatusReporter.clear() }
        }
    }
    val scope = rememberCoroutineScope()

    // A wireless start with no pairing behind it can only fail at the handshake, so the button
    // that would attempt it is a Pair button instead. Methods that do not use the wireless port
    // are left alone: USB, root and system have nothing to pair. So is a start that has the
    // classic ADB port to go over: that port accepts a key it already trusts, and TCP mode is
    // what keeps it open, so Start stays while it answers.
    val needsPairing = !running &&
        wirelessSupported &&
        !paired &&
        !classicPortOpen &&
        (startMethod == ShizukuSettings.StartMethod.WIRELESS ||
            startMethod == ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK)

    /**
     * Whether the start has the classic ADB port to go over, which is what makes Pair
     * unnecessary. Asked of the port itself: after TCP mode changes, after a debugging switch
     * brings adbd up, and on the full refresh, so a Start only turns into a Pair while the
     * wireless handshake really is the only route left.
     */
    suspend fun refreshClassicPort() {
        val port = EnvironmentUtils.getAdbTcpPort()
        classicPortOpen = ShizukuSettings.getTcpMode() &&
            port > 0 &&
            AdbStarter.isPortListening(port)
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
            // A debugging switch is what brings adbd up, and with TCP mode on that is what
            // puts the classic port behind the setting. The Pair button depends on it.
            refreshClassicPort()
        }
    }

    // Two runtime permissions stand between a start and its first network operation: Android 16+
    // gates local-network discovery, and Android 13+ gates the local-only hotspot a no-network
    // (or forced-wireless) start may need. Asking here, on the path that needs them, keeps a
    // fresh install from failing with only a denial in the log.
    var pendingStartAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val startPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val action = pendingStartAction
        pendingStartAction = null
        val permanentlyDenied = results
            .filterValues { !it }
            .keys
            .firstOrNull { context.isPermissionPermanentlyDenied(it) }
        if (permanentlyDenied != null) {
            // The dialog will never come back, so the start would fail at discovery or at the
            // hotspot with nothing to explain it: say where the switch is and open it, rather
            // than burning the start on a permission the user cannot grant from here.
            Toast.makeText(
                context,
                context.getString(R.string.permissions_open_settings_hint),
                Toast.LENGTH_LONG
            ).show()
            context.openAppSettings()
            return@rememberLauncherForActivityResult
        }
        // Otherwise carry on either way: a denial means discovery or the hotspot fails, which
        // the failure card then explains, rather than the tap appearing to do nothing.
        action?.invoke()
    }

    // The trip to Developer options, launched for a result so only the resume that follows it
    // continues the pairing. A resume from anywhere else, including one after the activity was
    // recreated, carries no result and must not open the pairing by itself.
    val pairingSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        // With the toggle on, the pairing continues here and only automatic: the
        // manual/automatic choice was the tap that started the trip, and asking it again is
        // what made the first attempt feel like two.
        scope.launch {
            if (context.isWirelessDebuggingOn()) {
                runCatching { context.startAutomaticPairing() }
                    .onFailure { Diag.warn(TAG, "Could not start the automatic pairing", it) }
            }
        }
    }

    fun startWithRequiredPermissions(
        @ShizukuSettings.StartMethod method: Int,
        action: () -> Unit
    ) {
        val missing = listOfNotNull(
            localNetworkPermission()?.takeIf { context.needsLocalNetworkPermissionFor(method) },
            localHotspotPermission()?.takeIf { context.needsLocalHotspotPermissionFor(method) }
        ).distinct()
        if (missing.isEmpty()) {
            action()
        } else {
            pendingStartAction = action
            startPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    /**
     * Starts the pairing, but not before wireless debugging is on.
     *
     * The pairing service has nothing to pair while the toggle is off, and opening the
     * manual/automatic question then sent the user to Settings only to be asked the same question
     * when they came back. So the question is not asked in that case at all: Developer options
     * opens on the Wireless debugging row, and its result opens the automatic pairing, which is
     * the choice the tap already made.
     *
     * "Off" is only answered when the toggle is known to be off. Android 17 hides the setting,
     * and there its own advertisement is the signal: a toggle that is on has a port to find.
     */
    fun pairWireless() {
        startWithRequiredPermissions(ShizukuSettings.StartMethod.WIRELESS) {
            scope.launch {
                if (context.isWirelessDebuggingOn()) {
                    runCatching { context.showAccessibilityDialog() }
                } else {
                    // Launched for a result, so the pairing follows that trip and no other
                    // resume: nothing is remembered after this call.
                    SettingsHelper.wirelessDebuggingIntent(context)?.let { intent ->
                        runCatching { pairingSettingsLauncher.launch(intent) }
                            .onFailure { Diag.warn(TAG, "Could not open Developer options", it) }
                    }
                }
            }
        }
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
        developerOptionsOn = context.isDeveloperOptionsEnabled()
        // Not the watch being up, which is a different question with two other answers: it is up
        // for force dark as well, and up for a list that a mode has been switched off around.
        // Only hiding that is armed and live makes the warning under it true.
        hidingActive = HidingWatchService.isRunning() && Hiding.isActive()
        // A start that is already running has nothing left to report; without this a
        // "starting" state from a path that finishes elsewhere would stick.
        if (running) {
            StartStatusReporter.clear()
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
            // Both of these can spawn a shell: the probe when the cached one is not root, and the
            // guard because it asks the same question. Off the main thread for that reason, and
            // resolved here so the card cannot describe a root that is no longer there.
            startMethod = StartMethodGuard.resolve()
            // Written by a pairing or a handshake, so it can change while this screen is open.
            paired = ShizukuSettings.getAdbPaired()
            rooted = runCatching { EnvironmentUtils.isRooted() }.getOrDefault(false)
            adbRootSupported = AdbRoot.isSupported()
            val (selinux, seccomp) = readDeviceStatus()
            selinuxRes = selinux
            seccompRes = seccomp
            // Read off the same pass as the rest of the state, so the card cannot describe a
            // service that was there when the screen appeared and not now.
            diagnostics = buildDiagnostics(
                context = context,
                running = running,
                uid = uid,
                method = startMethod,
                hidingActive = hidingActive,
                batteryIgnored = batteryIgnored,
                rooted = rooted
            )
        }

        refreshClassicPort()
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

    // TCP mode decides whether a classic port is kept open, so turning it on removes the need
    // for a pairing while this screen is still composed. Asked again on every change of the
    // setting rather than left to the next resume.
    DisposableEffect(Unit) {
        val preferences = ShizukuSettings.getPreferences()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ShizukuSettings.Keys.KEY_TCP_MODE) {
                scope.launch { refreshClassicPort() }
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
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

        pendingUpdate = runCatching {
            if (UpdateHelper.isCheckForUpdatesEnabled()) UpdateHelper.availableRelease() else null
        }.getOrNull()    }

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

            pendingUpdate?.let { release ->
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shape = MaterialTheme.shapes.large
                    ) {
                        // One row: the version and the one action that opens the notes. The
                        // notes can be long, so they stay behind the button instead of
                        // pushing the page down.
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                modifier = Modifier.weight(1f),
                                text = stringResource(
                                    R.string.update_available_version,
                                    release.version.toString()
                                ),
                                style = MaterialTheme.typography.titleSmall
                            )
                            // The notes come first: the download starts only from the
                            // dialog's own Update.
                            PillButton(onClick = { showChangelog = true }) {
                                Text(stringResource(R.string.snackbar_action_update))
                            }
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
                                            // Opens the port and starts over it; if that
                                            // needs Wi-Fi, the card comes back offering
                                            // Connect instead.
                                            // Opening the port borrows the wireless
                                            // connection, so it discovers the port too.
                                            startWithRequiredPermissions(ShizukuSettings.StartMethod.USB) {
                                                scope.launch { openAdbPortAndStart(context) }
                                            }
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
                    startMethodLabelRes = startMethodLabelRes(startMethod)
                )
            }

            item {
                // The actions sit outside the status card and stay on screen in the
                // same place, so the buttons don't move around as the state changes.
                ServerActionButtons(
                    running = running,
                    starting = startStatus is StartStatus.Starting,
                    pairing = needsPairing,
                    // Waits for wireless debugging before it opens the pairing, so a first
                    // attempt does not ask the manual/automatic question twice.
                    onPair = { pairWireless() },
                    // Uses whichever method is set in Settings; never guesses from the
                    // last one that happened to work.
                    onStart = {
                        startWithRequiredPermissions(ShizukuSettings.getStartMethod()) {
                            ShizukuReceiverStarter.start(context, userInitiated = true, reason = "home-start")
                        }
                    },
                    // One tap, no confirmation: stopping is a normal action and the
                    // dialog only slowed it down. The shared stop also cancels a start that
                    // is still queued, which a bare Shizuku.exit() cannot reach.
                    onStop = { stopShizuku(context) },
                    // A bounce: forceStart replaces the running server instead of
                    // being ignored as "already running".
                    onRestart = {
                        startWithRequiredPermissions(ShizukuSettings.getStartMethod()) {
                            ShizukuReceiverStarter.start(
                                context,
                                forceStart = true,
                                userInitiated = true,
                                reason = "home-restart"
                            )
                        }
                    }
                )
            }
            item {
                // The three debugging switches, under the server's own, because they are what
                // starting needs and what a person turns off when they are done. Blue is on and
                // the quiet surface is off, the same blue the Restart button uses for "this does
                // something": no new colour role. The icons name each switch without colour.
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
                // The ways to start, as cards rather than rows: each one is a decision with
                // a reason attached, so it gets an icon to be recognised by and a body that
                // says the trade. The start options are disabled while Shizuku is running,
                // because starting again does nothing and Restart is how you relaunch it.
                //
                // Folded away by default behind one card. The button above already starts with
                // whichever method is set, so these are the ones you go looking for rarely, and
                // four cards of explanation for them is most of the home screen when what
                // somebody came to look at is whether Shizuku is running.
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ExpressiveCard(
                        icon = Icons.Rounded.MoreHoriz,
                        title = stringResource(R.string.home_other_methods),
                        onClick = { otherMethodsOpen = !otherMethodsOpen },
                        trailing = {
                            val turn by animateFloatAsState(
                                targetValue = if (otherMethodsOpen) 180f else 0f,
                                label = "otherMethodsChevron"
                            )
                            Icon(
                                Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.rotate(turn)
                            )
                        }
                    )

                    if (otherMethodsOpen) {
                        if (wirelessSupported) {
                            ExpressiveCard(
                                icon = Icons.Rounded.Wifi,
                                title = stringResource(R.string.home_wireless_adb_title),
                                // A start with the experiment on can spend two minutes asking before it
                                // either starts or gives up, and a card that only spins for that long
                                // reads as stuck.
                                body = if (startStatus is StartStatus.Starting &&
                                    ShizukuSettings.getForceWirelessDebugging()
                                ) {
                                    stringResource(R.string.home_wireless_adb_starting_without_wifi)
                                } else {
                                    stringResource(R.string.home_wireless_adb_summary)
                                },
                                enabled = !running,
                                onClick = {
                                    startWithRequiredPermissions(ShizukuSettings.StartMethod.WIRELESS) {
                                        ShizukuReceiverStarter.start(
                                            context,
                                            userInitiated = true,
                                            startMethod = ShizukuSettings.StartMethod.WIRELESS,
                                            reason = "home-wireless"
                                        )
                                    }
                                }
                            )
                        }
                        ExpressiveCard(
                            icon = Icons.Rounded.Usb,
                            title = stringResource(R.string.home_usb_adb_title),
                            // A USB start needs the classic port. On Android 11 and newer with no
                            // network and no port, the wireless card above is the other way; on
                            // older versions there is no wireless method, so the ADB command is.
                            body = if (!wirelessSupported &&
                                EnvironmentUtils.getAdbTcpPort() <= 0
                            ) {
                                stringResource(R.string.home_usb_adb_needs_computer)
                            } else if (!EnvironmentUtils.isWifiConnected() &&
                                EnvironmentUtils.getAdbTcpPort() <= 0
                            ) {
                                stringResource(R.string.home_usb_adb_needs_network).stripHtmlTags()
                            } else {
                                stringResource(R.string.home_usb_adb_summary).stripHtmlTags()
                            },
                            enabled = !running,
                            onClick = {
                                ShizukuReceiverStarter.start(
                                    context,
                                    userInitiated = true,
                                    startMethod = ShizukuSettings.StartMethod.USB,
                                    reason = "home-usb"
                                )
                            }
                        )
                        // adbd root is an ADB start, so the card is offered only while the
                        // fallback that makes it a root start is allowed.
                        if (rooted || (adbRootSupported && ShizukuSettings.getAdbFallback())) {
                            val rootDescription = stringResource(
                                R.string.home_root_description,
                                "<b><a href=\"${Helps.SUI.get()}\">Sui</a></b>",
                                "Sui"
                            ).stripHtmlTags()

                            // Always says what it does: start over root. It used to flip to
                            // "Restart" once a root server was running, which just duplicated the
                            // Restart button above (and hid the fact that this card starts over
                            // root whatever the start method is set to).
                            ExpressiveCard(
                                // A hash, which is what a root shell is: the same mark the shell's
                                // own prompt uses.
                                icon = Icons.Rounded.Numbers,
                                title = stringResource(R.string.home_root_title),
                                body = rootDescription,
                                enabled = !running,
                                onClick = {
                                    ShizukuReceiverStarter.start(
                                        context,
                                        userInitiated = true,
                                        startMethod = ShizukuSettings.StartMethod.ROOT,
                                        reason = "home-root"
                                    )
                                }
                            )
                        }
                        ExpressiveCard(
                            icon = Icons.Rounded.AdminPanelSettings,
                            title = stringResource(R.string.home_system_title),
                            body = stringResource(R.string.home_system_summary),
                            enabled = !running,
                            onClick = {
                                ShizukuReceiverStarter.start(
                                    context,
                                    userInitiated = true,
                                    startMethod = ShizukuSettings.StartMethod.SYSTEM,
                                    reason = "home-system"
                                )
                            }
                        )

                        // Starting from a computer is the same kind of decision as the rest, so it
                        // is a card as well: as a row underneath them it read as something else.
                        ExpressiveCard(
                            icon = Icons.Rounded.Computer,
                            title = stringResource(R.string.intents_adb_command),
                            // The command itself is long enough to swamp a card; it lives in the
                            // dialog this opens, where it can be copied.
                            body = stringResource(R.string.home_adb_command_summary),
                            enabled = !running,
                            onClick = { showAdbCommand = true }
                        )
                    }
                }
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
            title = { Text(stringResource(R.string.intents_adb_command)) },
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

    if (showChangelog) {
        pendingUpdate?.let { release ->
            UpdateNotesDialog(
                release = release,
                onDismiss = { showChangelog = false },
                onUpdate = { scope.launch { runCatching { UpdateHelper.update() } } }
            )
        }
    }
}

@Composable
private fun StatusCard(
    running: Boolean,
    uid: Int,
    @StringRes startMethodLabelRes: Int
) {
    Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
        StatusSummaryCard(running)
        StatusFactsCard(
            running = running,
            uid = uid,
            startMethodLabelRes = startMethodLabelRes
        )
    }
}

/**
 * The state at a glance: the badge, what the service is doing, and whether it is active.
 * The facts moved to their own card underneath so the summary can breathe and the values
 * keep their own alignment.
 */
@Composable
private fun StatusSummaryCard(running: Boolean) {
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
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
                    stringResource(
                        if (running) R.string.home_status_service_active
                        else R.string.home_status_service_stopped
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.74f)
                )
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

/** Restart's blue see the note where it is used. */
/**
 * The three debugging switches, as three buttons under the server's own.
 *
 * Two lines each, with the break after the first word. The label shrinks to keep those
 * lines whole instead of adding a third line made of a stray "s" or the end of a word.
 */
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
    onClick: () -> Unit
) {
    Button(
        // The height a two-line label needs; a longer translation grows the button instead
        // of being cut off.
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 64.dp),
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
        // The theme's own roles rather than a fixed blue: with dynamic colour on, "on" is the
        // wallpaper's accent, and with it off it is the brand seed - the same pair the rest of the
        // screen is drawn in. Restart keeps its blue on purpose, because it is an action and not a
        // state, and a state that changes colour with the wallpaper would stop being recognisable.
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
                // The break goes after the first word rather than into the string: a
                // translation keeps its own words, and the font shrinks only if one of
                // those words still does not fit on its line.
                text = label.replaceFirst(' ', '\n'),
                // Both lines sit centred under each other, and the group is centred in the
                // button by the row above.
                textAlign = TextAlign.Center,
                maxLines = 2,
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

private val RestartBlue = Color(0xFF2563EB)

/**
 * Start, Stop and Restart below the status card, all always visible. An action that
 * doesn't apply right now is disabled rather than hidden, so the row never shifts.
 * A start in flight shows as progress inside Start, where the eye already is.
 *
 * The row is a set of equals: the pill shape and a minimum height are set here rather than
 * left to the button default, because a longer translation wraps and the default shape turns
 * into a rounded rectangle while its one-line neighbours stay pills. The button grows when
 * the label needs more room, so the translation is not cut off.
 */
@Composable
private fun ServerActionButtons(
    running: Boolean,
    starting: Boolean,
    pairing: Boolean,
    onStart: () -> Unit,
    onPair: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit
) {
    // The minimum keeps the row compact when the labels fit and lets a wrapped translation
    // grow the button when it does not. The smaller horizontal padding leaves long words more
    // width before they have to break.
    val buttonPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
            enabled = !running && !starting,
            onClick = if (pairing) onPair else onStart,
            shape = CircleShape,
            contentPadding = buttonPadding
        ) {
            if (starting) {
                // The morphing loader rather than a ring: it is the shape Material 3
                // gives an action that is running, and it is legible at button size.
                LoadingIndicator(
                    modifier = Modifier.size(22.dp),
                    // The button is disabled while starting, so pick a colour that
                    // still reads against the disabled container.
                    color = MaterialTheme.colorScheme.primary
                )
            } else if (pairing) {
                // Nothing can start before the device trusts this app's key, so the one
                // action the row can offer is the pairing.
                ButtonIconLabel(
                    icon = Icons.Rounded.Link,
                    label = stringResource(R.string.action_pair)
                )
            } else {
                ButtonIconLabel(
                    icon = Icons.Rounded.PlayArrow,
                    label = stringResource(R.string.action_start)
                )
            }
        }

        // Red: stopping is the destructive one, and the theme's error role stays red
        // whatever the seed colour is. Enabled while a start is in flight as well: that is
        // precisely when a start that hangs has to be called off.
        Button(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
            enabled = running || starting,
            onClick = onStop,
            shape = CircleShape,
            contentPadding = buttonPadding,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError
            )
        ) {
            ButtonIconLabel(
                icon = Icons.Rounded.Stop,
                label = stringResource(R.string.action_stop)
            )
        }

        // Blue on purpose: Material 3 has no blue role and the palette is seeded from
        // the wallpaper or the brand colour, so a role here would come out indigo or
        // teal depending on the theme.
        Button(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp),
            enabled = running,
            onClick = onRestart,
            shape = CircleShape,
            contentPadding = buttonPadding,
            colors = ButtonDefaults.buttonColors(
                containerColor = RestartBlue,
                contentColor = Color.White
            )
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
/**
 * Whether wireless debugging is on, by the best answer the platform gives.
 *
 * The setting answers directly where it is readable. Android 17 hides it, and the server that
 * could read it as shell is the thing the pairing is for, so there the answer is adbd's own
 * advertisement: it appears with the toggle and goes away with it.
 */
private suspend fun Context.isWirelessDebuggingOn(): Boolean =
    when (EnvironmentUtils.wirelessDebuggingState()) {
        DebugSwitchState.ON -> true
        DebugSwitchState.OFF -> false
        DebugSwitchState.UNKNOWN -> EnvironmentUtils.isWirelessDebuggingAdvertised()
    }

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


