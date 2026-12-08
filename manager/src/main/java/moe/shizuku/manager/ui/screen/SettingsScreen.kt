package moe.shizuku.manager.ui.screen

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeveloperMode
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiTethering
import moe.shizuku.manager.ui.component.AppAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ChoiceRow
import moe.shizuku.manager.ui.component.Contributor
import moe.shizuku.manager.ui.component.ContributorCredits
import moe.shizuku.manager.ui.component.ContributorDetailsDialog
import moe.shizuku.manager.ui.component.ContributorWall
import moe.shizuku.manager.ui.component.ExpressiveSwitch
import moe.shizuku.manager.ui.component.SegmentedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.settings.BugReportDialogActivity
import moe.shizuku.manager.settings.SettingsBackup
import moe.shizuku.manager.ui.Detail
import moe.shizuku.manager.ui.televisionReturnFocus
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.theme.DEFAULT_ACCENT_COLOR
import moe.shizuku.manager.ui.theme.ThemeState
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.adb.AdbStarter
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.start.StartMethodGuard
import moe.shizuku.manager.start.canWriteSecureSettings
import moe.shizuku.manager.start.AdbPortPersistence
import moe.shizuku.manager.start.applyAdbWithoutDeveloperOptions
import moe.shizuku.manager.start.restoreDeveloperOptions
import moe.shizuku.manager.start.startMethodLabelRes
import moe.shizuku.manager.utils.AppLocale
import moe.shizuku.manager.utils.CustomTabsHelper
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.SelinuxMode
import moe.shizuku.manager.utils.SettingsHelper
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.UpdateHelper
import moe.shizuku.manager.utils.releaseNotesText
import moe.shizuku.manager.utils.readSelinuxMode
import moe.shizuku.manager.worker.UpdateCheckWorker
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.manager.ShizukuLocales

/** The agent a system uid start goes through, checked for when it is not running yet. */
private const val FOTA_AGENT_PACKAGE = "com.sdet.fotaagent"

/** The value the accent dialog uses to open the free-form HEX entry. */
private const val CUSTOM_ACCENT = "custom"

/** The seeds offered when the system palette is off. */
private val AccentChoices = listOf(
    DEFAULT_ACCENT_COLOR to R.string.settings_accent_indigo,
    "#6750A4" to R.string.settings_accent_purple,
    "#1565C0" to R.string.settings_accent_blue,
    "#006A6A" to R.string.settings_accent_teal,
    "#2E6B30" to R.string.settings_accent_green,
    "#8B5000" to R.string.settings_accent_orange,
    "#8E4585" to R.string.settings_accent_pink,
)

/** A six-digit HEX colour in the form the theme stores, or null when it is not one. */
private fun normalizedAccentHex(value: String): String? {
    val digits = value.trim().removePrefix("#")
    if (digits.length != 6 || digits.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) {
        return null
    }
    return "#${digits.uppercase()}"
}

/** The material-kolor styles offered with a custom accent. */
private val PaletteStyles = listOf(
    PaletteStyle.TonalSpot,
    PaletteStyle.Vibrant,
    PaletteStyle.Expressive,
    PaletteStyle.Monochrome,
)

@StringRes
private fun paletteLabelRes(style: PaletteStyle): Int = when (style) {
    PaletteStyle.Vibrant -> R.string.settings_palette_vibrant
    PaletteStyle.Expressive -> R.string.settings_palette_expressive
    PaletteStyle.Monochrome -> R.string.settings_palette_monochrome
    else -> R.string.settings_palette_tonal_spot
}

/** The settings categories. The tab lists these and opens one at a time. */
private enum class SettingsSection(
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int,
    val icon: ImageVector
) {
    STARTUP(
        R.string.settings_section_startup,
        R.string.settings_section_startup_summary,
        Icons.Outlined.PowerSettingsNew
    ),
    WIRELESS(
        R.string.settings_section_wireless,
        R.string.settings_section_wireless_summary,
        Icons.Outlined.Wifi
    ),
    TOOLS(
        R.string.settings_section_tools,
        R.string.settings_section_tools_summary,
        Icons.Outlined.Tune
    ),
    APPEARANCE(
        R.string.settings_section_appearance,
        R.string.settings_section_appearance_summary,
        Icons.Outlined.Palette
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    bottomPadding: Dp,
    onOpenDetail: (Detail) -> Unit,
    onRunSetup: () -> Unit,
    showNavigationBarSetting: Boolean = false,
    alwaysShowNavigationBar: Boolean = false,
    onAlwaysShowNavigationBarChange: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current

    // Null is the index. Anything else is one of the short category screens.
    var section by rememberSaveable { mutableStateOf<SettingsSection?>(null) }

    var startOnBoot by remember { mutableStateOf(ShizukuSettings.getStartOnBoot(context)) }
    var watchdog by remember { mutableStateOf(ShizukuSettings.getWatchdog()) }
    var autoDisableUsb by remember { mutableStateOf(ShizukuSettings.getAutoDisableUsbDebugging()) }
    var autoDisableUsbAfterStart by remember {
        mutableStateOf(ShizukuSettings.getAutoDisableUsbDebuggingAfterStart())
    }
    var autoDisableWireless by remember { mutableStateOf(ShizukuSettings.getAutoDisableWirelessDebugging()) }
    var autoDisableWirelessAfterStart by remember {
        mutableStateOf(ShizukuSettings.getAutoDisableWirelessDebuggingAfterStart())
    }
    var startMethod by remember { mutableStateOf(ShizukuSettings.getStartMethod()) }
    var adbFallback by remember { mutableStateOf(ShizukuSettings.getAdbFallback()) }
    // Wireless debugging starts at Android 11. On older devices the wireless methods and the
    // rows that only exist to manage wireless debugging are not offered at all.
    val wirelessSupported = remember { StartMethodGuard.supportsWirelessDebugging() }
    var waitForWifi by remember { mutableStateOf(ShizukuSettings.getWaitForWifi()) }
    var forceWireless by remember { mutableStateOf(ShizukuSettings.getForceWirelessDebugging()) }
    val forceWirelessActive = wirelessSupported && forceWireless
    var persistAdbPort by remember { mutableStateOf(ShizukuSettings.getPersistAdbPort()) }
    // Read off the main thread: finding out runs commands.
    val selinuxPermissive by produceState(initialValue = false) {
        value = withContext(Dispatchers.IO) {
            runCatching { readSelinuxMode() }.getOrNull().let {
                it == SelinuxMode.PERMISSIVE || it == SelinuxMode.DISABLED
            }
        }
    }
    var tcpMode by remember { mutableStateOf(ShizukuSettings.getTcpMode()) }
    // Whether this device's start without Wi-Fi rests on the classic port (a radio that drops Wi-Fi
    // for a hotspot, or SELinux not enforced); off the main thread, it reads selinuxfs.
    val classicPortFallback by produceState(initialValue = false) {
        value = withContext(Dispatchers.IO) {
            runCatching { AdbPortPersistence.needsClassicPortFallback(context) }.getOrDefault(false)
        }
    }
    // Start without Wi-Fi switches TCP mode on where it needs the classic port, but the switch
    // stays the user's after that. The warning in the row says what turning it off costs.
    val forceWirelessNeedsTcp =
        forceWireless && (EnvironmentUtils.isAdbWifiOverhauled() || classicPortFallback)
    // The persistent ADB port follows the start method and TCP mode as they change: written where
    // the start without Wi-Fi needs it (switching to that method while the server runs must not wait
    // for the next start with a network), taken back when the fallback wrote it and the start no
    // longer needs it. Through the server, so only while it runs; otherwise the next start that gets
    // through does the same. Sends nothing on a device the fallback is not for.
    LaunchedEffect(startMethod, tcpMode) {
        if (!ShizukuStateMachine.isRunning()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching { AdbPortPersistence.reconcile(context.applicationContext, startMethod) }
        }
        persistAdbPort = ShizukuSettings.getPersistAdbPort()
    }
    var tcpPort by remember { mutableStateOf(ShizukuSettings.getTcpPort().toString()) }
    var systemStartMethod by remember { mutableStateOf(ShizukuSettings.getSystemStartMethod()) }
    var updateMode by remember { mutableStateOf(ShizukuSettings.getUpdateMode()) }
    var nightMode by remember { mutableStateOf(ShizukuSettings.getNightMode()) }
    var themeDialog by remember { mutableStateOf(false) }
    var languageDialog by remember { mutableStateOf(false) }
    var language by remember { mutableStateOf(ShizukuSettings.getLanguageTag()) }
    var useSystemColor by remember {
        mutableStateOf(ShizukuSettings.getPreferences().getBoolean(ShizukuSettings.Keys.KEY_USE_SYSTEM_COLOR, true))
    }
    var blackNight by remember {
        mutableStateOf(ShizukuSettings.getPreferences().getBoolean(ShizukuSettings.Keys.KEY_BLACK_NIGHT_THEME, false))
    }
    var blackNightBackgroundOnly by remember {
        mutableStateOf(
            ShizukuSettings.getPreferences().getBoolean(
                ShizukuSettings.Keys.KEY_AMOLED_BACKGROUND_ONLY,
                false
            )
        )
    }
    var highContrast by remember {
        mutableStateOf(
            ShizukuSettings.getPreferences().getBoolean(
                ShizukuSettings.Keys.KEY_HIGH_CONTRAST,
                false
            )
        )
    }
    var showScrollToTop by remember { mutableStateOf(ShizukuSettings.getShowScrollToTop()) }
    var accentColor by remember {
        mutableStateOf(
            normalizedAccentHex(
                ShizukuSettings.getPreferences().getString(
                    ShizukuSettings.Keys.KEY_ACCENT_COLOR,
                    DEFAULT_ACCENT_COLOR
                ) ?: DEFAULT_ACCENT_COLOR
            ) ?: DEFAULT_ACCENT_COLOR
        )
    }
    var accentDialog by remember { mutableStateOf(false) }
    var customAccentDialog by remember { mutableStateOf(false) }
    var customAccentDraft by remember { mutableStateOf(accentColor) }
    var paletteStyle by remember {
        mutableStateOf(
            runCatching {
                PaletteStyle.valueOf(
                    ShizukuSettings.getPreferences().getString(
                        ShizukuSettings.Keys.KEY_PALETTE_STYLE,
                        PaletteStyle.TonalSpot.name
                    ) ?: PaletteStyle.TonalSpot.name
                )
            }.getOrDefault(PaletteStyle.TonalSpot)
        )
    }
    var paletteDialog by remember { mutableStateOf(false) }

    fun setAccentColor(value: String) {
        ShizukuSettings.getPreferences().edit()
            .putString(ShizukuSettings.Keys.KEY_ACCENT_COLOR, value).apply()
        accentColor = value
        ThemeState.refresh()
    }

    fun setPaletteStyle(value: PaletteStyle) {
        ShizukuSettings.getPreferences().edit()
            .putString(ShizukuSettings.Keys.KEY_PALETTE_STYLE, value.name).apply()
        paletteStyle = value
        ThemeState.refresh()
    }

    var legacyPairing by remember { mutableStateOf(ShizukuSettings.getLegacyPairing()) }
    var secureQuickTiles by remember { mutableStateOf(ShizukuSettings.getSecureQuickTiles()) }
    var requireGrantAuthentication by remember {
        mutableStateOf(ShizukuSettings.getRequireGrantAuthentication())
    }
    var adbWithoutDeveloperOptions by remember {
        mutableStateOf(ShizukuSettings.getAdbWithoutDeveloperOptions())
    }
    var adbWithoutDeveloperOptionsAfterStart by remember {
        mutableStateOf(ShizukuSettings.getAdbWithoutDeveloperOptionsAfterStart())
    }
    var adbWithoutDeveloperOptionsPrompt by remember { mutableStateOf(false) }

    /**
     * Whether the persistent ADB port can be written here at all.
     *
     * The property belongs to adbd, so root or a server running as the system uid is the
     * only thing allowed to write it, and on a shell-only server the platform refuses it
     * outright. Offering a switch that can only fail is worse than not offering it, so the
     * row appears when one of those is running, or when the device has what it takes to
     * reach one: root as the chosen start method, or the agent a system start goes through.
     *
     * Nothing here prompts for root the way checking for a root shell would, and the row
     * stays visible while the setting is on, so it can always be turned off again.
     *
     * A policy that is not enforced lets the shell write it too (the FYT 7870 head unit runs
     * SELinux permissive), so the row is offered there as well: [selinuxPermissive] below.
     */
    val canPersistAdbPort = remember {
        val running = ShizukuSettings.getRunningStartMethod()
        val agent = runCatching {
            context.packageManager.getPackageInfo(FOTA_AGENT_PACKAGE, 0)
        }.isSuccess

        startMethod == ShizukuSettings.StartMethod.ROOT ||
            running == ShizukuSettings.StartMethod.ROOT ||
            running == ShizukuSettings.StartMethod.SYSTEM ||
            agent
    }

    /**
     * Applies the setting and keeps the switch honest: if the writes were refused (no
     * WRITE_SECURE_SETTINGS yet) the setting is put back rather than left showing on for
     * something that did not happen.
     */
    fun setAdbWithoutDeveloperOptions(enable: Boolean) {
        val applied = if (enable) {
            applyAdbWithoutDeveloperOptions(context)
        } else {
            // The way back is a write as well, and the permission can be gone since the
            // setting was switched on - a reinstall under a new key loses it - so this is
            // the one place where being refused would otherwise leave Developer options
            // hidden and the switch claiming they are not. A refusal keeps the setting as
            // it was, which is what the device is actually in.
            restoreDeveloperOptions(context)
        }
        ShizukuSettings.setAdbWithoutDeveloperOptions(context, if (applied) enable else !enable)
        adbWithoutDeveloperOptions = ShizukuSettings.getAdbWithoutDeveloperOptions()
        if (!applied) {
            Toast.makeText(
                context,
                context.getString(R.string.settings_adb_without_developer_options_failed),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    var closeTcpDialog by remember { mutableStateOf(false) }
    var restartAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var restartWifiNote by remember { mutableStateOf(false) }
    var batteryPrompt by remember { mutableStateOf<(() -> Unit)?>(null) }
    var restorePending by remember { mutableStateOf<SettingsBackup.Backup?>(null) }
    val scope = rememberCoroutineScope()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val count = withContext(Dispatchers.IO) { SettingsBackup.export(context, uri) }
            Toast.makeText(
                context,
                if (count != null) {
                    context.getString(R.string.settings_backup_exported, count)
                } else {
                    context.getString(R.string.settings_backup_export_failed)
                },
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val backup = withContext(Dispatchers.IO) { SettingsBackup.read(context, uri) }
            if (backup == null) {
                Toast.makeText(
                    context,
                    R.string.settings_backup_unreadable,
                    Toast.LENGTH_LONG
                ).show()
            } else {
                restorePending = backup
            }
        }
    }

    var startMethodDialog by remember { mutableStateOf(false) }
    var tcpPortDialog by remember { mutableStateOf(false) }
    var systemStartDialog by remember { mutableStateOf(false) }
    var updateDialog by remember { mutableStateOf(false) }
    // The release the check found, kept so its notes can be read before the download starts.
    var pendingUpdate by remember { mutableStateOf<UpdateHelper.Release?>(null) }
    var selectedContributor by remember { mutableStateOf<Contributor?>(null) }
    // The wall is folded away until somebody asks for it. It is a credit rather than a setting, and
    // it is heavier than everything else on this screen put together - a hundred and forty faces,
    // each with its own layer - which is what made scrolling past it cost three times what the rest
    // of the list costs. Remembered across a rotation, so a wall that was opened stays open, and not
    // across a restart: somebody who opened it once is not asking for it every time.
    var creditsOpen by rememberSaveable { mutableStateOf(false) }
    val contributors = rememberContributors()

    // Whether the experiment can write the setting it is made of, which is what decides if it
    // is offered at all. It arrives without this screen being told - a running Shizuku grants
    // itself the permission, and `pm grant` from a computer does the same - so it is read
    // again every time the screen is come back to rather than once when it is built.
    // True when a secure setting can be written either way: the app's own grant, or the running
    // server, which is shell and may write them itself. A phone whose shell cannot grant
    // permissions has no other route, and the rows below used to stay disabled there forever.
    var writeSecureSettings by remember { mutableStateOf(context.canWriteSecureSettings()) }

    // The language can be changed without this screen: from Android 13 the system's own per-app
    // language screen sets it too, and the framework rebuilds the activities rather than the
    // process, so the row would go on naming the language that used to be chosen.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        AppLocale.reconcile(context)
        language = ShizukuSettings.getLanguageTag()
        writeSecureSettings = context.canWriteSecureSettings()
    }

    // Root can be gone since the method was chosen (an OTA, root switched off in the
    // manager), and the resolver then uses Wireless debugging for this start while keeping
    // Root as the choice: root coming back restores it. Root is left out of the list below
    // only while it cannot run. Both probes spawn a shell, hence off the main thread.
    var rootAvailable by remember { mutableStateOf(false) }
    var rootMethodDropped by remember { mutableStateOf(false) }
    // Keyed on the switch as well as the screen: flipping ADB fallback changes whether Root is
    // available (adbd root counts only while the fallback is allowed) and whether resolve()
    // falls back at all, so the row and the dialog have to be worked out again right there
    // rather than when the screen is next opened.
    LaunchedEffect(adbFallback) {
        withContext(Dispatchers.IO) {
            StartMethodGuard.isAvailable(ShizukuSettings.StartMethod.ROOT) to
                StartMethodGuard.resolve()
        }.let { (available, resolved) ->
            rootAvailable = available
            // Read after resolving: the drop may have happened on the home screen
            // already, and it is still worth explaining here.
            rootMethodDropped = StartMethodGuard.droppedRoot
            startMethod = resolved
        }
    }

    val currentSection = section

    // Back leaves the category before it leaves the tab.
    BackHandler(enabled = currentSection != null) { section = null }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    if (currentSection == null) stringResource(R.string.tab_settings)
                    else stringResource(currentSection.titleRes)
                )
            },
            navigationIcon = {
                if (currentSection != null) {
                    IconButton(onClick = { section = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                }
            },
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
            if (currentSection == null) {
                item {
                    SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
                        SettingsSection.entries.forEach { target ->
                            item {
                                SegmentedListItem(
                                    centerSlots = true,
                                    leadingContent = { SettingsIcon(target.icon) },
                                    headlineContent = { Text(stringResource(target.titleRes)) },
                                    supportingContent = { Text(stringResource(target.summaryRes)) },
                                    trailingContent = {
                                        Icon(
                                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = { section = target }
                                )
                            }
                        }
                    }
                }
            }

            if (currentSection == SettingsSection.STARTUP) {
            item {
                SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.PowerSettingsNew) },
                            headlineContent = { Text(stringResource(R.string.settings_start_on_boot)) },
                            switchState = startOnBoot,
                            onSwitchChange =
                                { checked ->
                                    if (checked && needsBatteryPrompt(context)) {
                                        batteryPrompt = {
                                            ShizukuSettings.setStartOnBoot(context, true)
                                            startOnBoot = ShizukuSettings.getStartOnBoot(context)
                                        }
                                        startOnBoot = false
                                    } else {
                                        ShizukuSettings.setStartOnBoot(context, checked)
                                        startOnBoot = ShizukuSettings.getStartOnBoot(context)
                                    }
                                }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.MonitorHeart) },
                            headlineContent = { Text(stringResource(R.string.settings_watchdog)) },
                            supportingContent = { Text(stringResource(R.string.settings_watchdog_summary)) },
                            switchState = watchdog,
                            onSwitchChange =
                                { checked ->
                                    if (checked && needsBatteryPrompt(context)) {
                                        batteryPrompt = {
                                            ShizukuSettings.setWatchdog(context, true)
                                            watchdog = true
                                        }
                                    } else {
                                        ShizukuSettings.setWatchdog(context, checked)
                                        watchdog = checked
                                    }
                                }
                        )
                    }
                    item {
                        // A switch whose whole effect is one write to the settings provider,
                        // so it is offered only while that write can be made - see
                        // writeSecureSettings above. On stays on offer, because a device that
                        // is already in the state has to be able to leave it.
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Usb) },
                            headlineContent = { Text(stringResource(R.string.settings_auto_disable_usb_debugging)) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        if (writeSecureSettings)
                                            R.string.settings_auto_disable_usb_debugging_summary
                                        else R.string.settings_needs_write_secure_settings
                                    )
                                )
                            },
                            switchState = autoDisableUsb,
                            switchEnabled = autoDisableUsb || writeSecureSettings,
                            onSwitchChange =
                                {
                                    ShizukuSettings.getPreferences().edit()
                                        .putBoolean(ShizukuSettings.Keys.KEY_AUTO_DISABLE_USB_DEBUGGING, it).apply()
                                    autoDisableUsb = it
                                }
                        )
                    }
                    if (autoDisableUsb) {
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                leadingContent = { SettingsIcon(Icons.Outlined.Restore) },
                                headlineContent = { Text(stringResource(R.string.settings_after_start)) },
                                supportingContent = {
                                    Text(stringResource(R.string.settings_auto_disable_usb_after_start_summary))
                                },
                                switchState = autoDisableUsbAfterStart,
                                onSwitchChange =
                                    {
                                        ShizukuSettings.getPreferences().edit()
                                            .putBoolean(
                                                ShizukuSettings.Keys.KEY_AUTO_DISABLE_USB_DEBUGGING_AFTER_START,
                                                it
                                            ).apply()
                                        autoDisableUsbAfterStart = it
                                    }
                            )
                        }
                    }
                    if (wirelessSupported) {
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                leadingContent = { SettingsIcon(Icons.Outlined.Wifi) },
                                headlineContent = { Text(stringResource(R.string.settings_auto_disable_wireless_debugging)) },
                                supportingContent = {
                                    Text(
                                        stringResource(
                                            when {
                                                !writeSecureSettings ->
                                                    R.string.settings_needs_write_secure_settings

                                                forceWirelessActive ->
                                                    R.string.settings_forced_off_override

                                                else -> R.string.settings_auto_disable_wireless_debugging_summary
                                            }
                                        )
                                    )
                                },
                                // Start without Wi-Fi turns this off once, but it stays the
                                // user's setting: overriding it may stop that start working.
                                switchState = autoDisableWireless,
                                switchEnabled = autoDisableWireless || writeSecureSettings,
                                onSwitchChange =
                                    {
                                        ShizukuSettings.getPreferences().edit()
                                            .putBoolean(ShizukuSettings.Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING, it).apply()
                                        autoDisableWireless = it
                                    }
                            )
                        }
                        if (autoDisableWireless) {
                            item {
                                SegmentedListItem(
                                    centerSlots = true,
                                    leadingContent = { SettingsIcon(Icons.Outlined.Restore) },
                                    headlineContent = { Text(stringResource(R.string.settings_after_start)) },
                                    supportingContent = {
                                        Text(stringResource(R.string.settings_auto_disable_wireless_after_start_summary))
                                    },
                                    switchState = autoDisableWirelessAfterStart,
                                    onSwitchChange =
                                        {
                                            ShizukuSettings.getPreferences().edit()
                                                .putBoolean(
                                                    ShizukuSettings.Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING_AFTER_START,
                                                    it
                                                ).apply()
                                            autoDisableWirelessAfterStart = it
                                        }
                                )
                            }
                        }
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.RocketLaunch) },
                            headlineContent = { Text(stringResource(R.string.settings_start_method)) },
                            supportingContent = {
                                // Say why the row no longer reads Root, rather than changing
                                // the setting behind the user's back without a word.
                                Text(
                                    stringResource(startMethodLabelRes(startMethod)) +
                                        if (rootMethodDropped) {
                                            "\n" + stringResource(
                                                if (wirelessSupported) {
                                                    R.string.settings_start_method_root_unavailable
                                                } else {
                                                    R.string.settings_start_method_root_unavailable_usb
                                                }
                                            )
                                        } else {
                                            ""
                                        }
                                )
                            },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { startMethodDialog = true }
                        )
                    }
                    item {
                        // A Root start normally stops at "no root"; this is the one switch that
                        // lets it become an ADB start, which is also the only way that start
                        // switches the debugging settings on.
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Usb) },
                            headlineContent = { Text(stringResource(R.string.settings_adb_fallback)) },
                            supportingContent = {
                                Text(stringResource(R.string.settings_adb_fallback_summary))
                            },
                            switchState = adbFallback,
                            onSwitchChange = {
                                ShizukuSettings.setAdbFallback(it)
                                adbFallback = it
                            }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.DeveloperMode) },
                            headlineContent = { Text(stringResource(R.string.settings_adb_without_developer_options)) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        if (writeSecureSettings)
                                            R.string.settings_adb_without_developer_options_summary
                                        else R.string.settings_needs_write_secure_settings
                                    )
                                )
                            },
                            switchState = adbWithoutDeveloperOptions,
                            switchEnabled = adbWithoutDeveloperOptions || writeSecureSettings,
                            onSwitchChange =
                                { checked ->
                                    // Hiding Developer options is not something to do to
                                    // someone on a stray tap, so it asks first, with what
                                    // it costs spelled out. Putting it back is the safe
                                    // direction and needs no ceremony.
                                    if (checked) {
                                        adbWithoutDeveloperOptionsPrompt = true
                                    } else {
                                        setAdbWithoutDeveloperOptions(false)
                                    }
                                }
                        )
                    }
                    if (adbWithoutDeveloperOptions) {
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                leadingContent = { SettingsIcon(Icons.Outlined.Restore) },
                                headlineContent = { Text(stringResource(R.string.settings_after_start)) },
                                supportingContent = {
                                    Text(
                                        stringResource(
                                            R.string.settings_adb_without_developer_options_after_start_summary
                                        )
                                    )
                                },
                                switchState = adbWithoutDeveloperOptionsAfterStart,
                                onSwitchChange =
                                    {
                                        ShizukuSettings.getPreferences().edit()
                                            .putBoolean(
                                                ShizukuSettings.Keys.KEY_ADB_WITHOUT_DEVELOPER_OPTIONS_AFTER_START,
                                                it
                                            ).apply()
                                        adbWithoutDeveloperOptionsAfterStart = it
                                    }
                            )
                        }
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.NetworkCheck) },
                            headlineContent = { Text(stringResource(R.string.settings_wait_for_wifi)) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        if (forceWirelessActive) R.string.settings_forced_off_override
                                        else R.string.settings_wait_for_wifi_summary
                                    )
                                )
                            },
                            // Start without Wi-Fi turns this off once, but the user can put it
                            // back: the two together may stop that start from working.
                            switchState = waitForWifi,
                            onSwitchChange =
                                {
                                    ShizukuSettings.setWaitForWifi(it)
                                    waitForWifi = it
                                }
                        )
                    }
                    if (wirelessSupported) {
                    item {
                        // The experiment is a write to the settings provider, and a fresh
                        // install has no WRITE_SECURE_SETTINGS to make it with: switching it
                        // on there asks for a start that cannot happen, from a screen whose
                        // own warning is then the only way out. So it is offered only once
                        // the permission is there, which a running Shizuku grants itself - and
                        // a switch that is already on stays operable, because a device that
                        // reached that state has to be able to leave it.
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.WifiTethering) },
                            headlineContent = { Text(stringResource(R.string.settings_force_wireless_debugging)) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        if (writeSecureSettings)
                                            R.string.settings_force_wireless_debugging_summary
                                        else R.string.settings_needs_write_secure_settings
                                    )
                                )
                            },
                            switchState = forceWireless,
                            // On stays on offer so it can be turned back off: the state it
                            // describes is the one that cannot start anything.
                            switchEnabled = forceWireless || writeSecureSettings,
                            onSwitchChange =
                                { checked ->
                                    // The two settings this one normally turns off are still
                                    // turned off here, and both are rows in this same list,
                                    // so the user can put them back: waiting for a network
                                    // is the thing the attempt is trying to start without,
                                    // and turning wireless debugging off when Shizuku stops
                                    // would undo it on the way out.
                                    if (checked) {
                                        ShizukuSettings.setWaitForWifi(false)
                                        waitForWifi = false
                                        ShizukuSettings.getPreferences().edit()
                                            .putBoolean(
                                                ShizukuSettings.Keys.KEY_AUTO_DISABLE_WIRELESS_DEBUGGING,
                                                false
                                            ).apply()
                                        autoDisableWireless = false
                                        // Android 17 only, and the reason is the platform: it refuses
                                        // to run adbd's wireless server without a wireless network,
                                        // so there the classic port is this mode's only transport
                                        // rather than the faster one. TCP mode is switched on with
                                        // it, and the row below refuses to switch it off while this
                                        // is on. Everywhere else the hotspot route still works and
                                        // the two settings stay the user's to choose.
                                        // The same on a device whose start without Wi-Fi
                                        // rests on the classic port (a head unit whose radio
                                        // drops Wi-Fi for a hotspot, or SELinux not enforced).
                                        if (EnvironmentUtils.isAdbWifiOverhauled() || classicPortFallback) {
                                            ShizukuSettings.setTcpMode(true)
                                            tcpMode = true
                                        }
                                    }
                                    ShizukuSettings.setForceWirelessDebugging(checked)
                                    forceWireless = checked

                                    // It is a start method as well as a setting, so switching
                                    // it on makes that the default and switching it off takes
                                    // the default back to plain wireless debugging. The two
                                    // cannot then disagree about how a start should work, and
                                    // nothing is left pointing at a method that is no longer
                                    // offered.
                                    if (checked) {
                                        ShizukuSettings.setStartMethod(
                                            ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
                                        )
                                        startMethod =
                                            ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
                                    } else if (startMethod ==
                                        ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK
                                    ) {
                                        ShizukuSettings.setStartMethod(
                                            ShizukuSettings.StartMethod.WIRELESS
                                        )
                                        startMethod = ShizukuSettings.StartMethod.WIRELESS
                                    }
                                }
                        )
                    }
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.AdminPanelSettings) },
                            headlineContent = { Text(stringResource(R.string.settings_system_start_method)) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        if (systemStartMethod == ShizukuSettings.SYSTEM_START_EXPLOIT)
                                            R.string.settings_system_start_method_exploit
                                        else R.string.settings_system_start_method_custom
                                    )
                                )
                            },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { systemStartDialog = true }
                        )
                    }
                }
            }
            }

            if (currentSection == SettingsSection.WIRELESS) {
            item {
                SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Link) },
                            headlineContent = { Text(stringResource(R.string.settings_tcp_mode)) },
                            supportingContent = {
                                Text(
                                    stringResource(
                                        if (forceWirelessNeedsTcp) R.string.settings_forced_on_override
                                        else R.string.settings_tcp_mode_summary
                                    )
                                )
                            },
                            switchState = tcpMode,
                            // Start without Wi-Fi turns this on where it needs the classic port,
                            // but the switch stays the user's: turning it off may stop that
                            // start, and that is the user's call.
                            onSwitchChange =
                                { checked ->
                                    when {
                                        !checked && EnvironmentUtils.getAdbTcpPort() > 0 ->
                                            closeTcpDialog = true

                                        ShizukuStateMachine.isRunning() &&
                                            needsRestart(ShizukuSettings.Keys.KEY_TCP_MODE, checked) -> {
                                            restartAction = {
                                                ShizukuSettings.setTcpMode(checked)
                                                tcpMode = checked
                                            }
                                            restartWifiNote = true
                                        }

                                        else -> {
                                            ShizukuSettings.setTcpMode(checked)
                                            tcpMode = checked
                                        }
                                    }
                                }
                        )
                    }
                    if (persistAdbPort || canPersistAdbPort || selinuxPermissive) item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.PushPin) },
                            headlineContent = { Text(stringResource(R.string.settings_persist_adb_port)) },
                            supportingContent = {
                                Text(stringResource(R.string.settings_persist_adb_port_summary))
                            },
                            switchState = persistAdbPort,
                            onSwitchChange =
                                { checked ->
                                    // The write is the platform's to allow or refuse, so the
                                    // switch follows what actually happened rather than
                                    // what was asked for.
                                    scope.launch {
                                        val outcome = AdbPortPersistence.setByUser(checked)
                                        persistAdbPort = ShizukuSettings.getPersistAdbPort()
                                        val message = when (outcome) {
                                            // Switched off and done: the switch says so itself,
                                            // and "will stay open" would be the opposite.
                                            AdbPortPersistence.Outcome.APPLIED ->
                                                if (checked) R.string.settings_persist_adb_port_ok else null

                                            AdbPortPersistence.Outcome.REFUSED ->
                                                R.string.settings_persist_adb_port_refused

                                            AdbPortPersistence.Outcome.UNKNOWN,
                                            AdbPortPersistence.Outcome.UNAVAILABLE ->
                                                R.string.settings_persist_adb_port_unavailable
                                        }
                                        message?.let {
                                            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Numbers) },
                            headlineContent = { Text(stringResource(R.string.settings_tcp_port)) },
                            supportingContent = { Text(tcpPort) },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { tcpPortDialog = true }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Devices) },
                            headlineContent = { Text(stringResource(R.string.settings_legacy_pairing)) },
                            supportingContent = { Text(stringResource(R.string.settings_legacy_pairing_summary)) },
                            switchState = legacyPairing,
                            onSwitchChange =
                                {
                                    ShizukuSettings.getPreferences().edit()
                                        .putBoolean(ShizukuSettings.Keys.KEY_LEGACY_PAIRING, it).apply()
                                    legacyPairing = it
                                }
                        )
                    }
                }
            }
            }

            if (currentSection == SettingsSection.TOOLS) {
            item {
                SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Lock) },
                            headlineContent = { Text(stringResource(R.string.settings_secure_quick_tiles)) },
                            supportingContent = {
                                Text(stringResource(R.string.settings_secure_quick_tiles_summary))
                            },
                            switchState = secureQuickTiles,
                            onSwitchChange = {
                                ShizukuSettings.setSecureQuickTiles(it)
                                secureQuickTiles = it
                            }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Lock) },
                            headlineContent = { Text(stringResource(R.string.settings_require_grant_authentication)) },
                            supportingContent = {
                                Text(stringResource(R.string.settings_require_grant_authentication_summary))
                            },
                            switchState = requireGrantAuthentication,
                            onSwitchChange = {
                                ShizukuSettings.setRequireGrantAuthentication(it)
                                requireGrantAuthentication = it
                            }
                        )
                    }
                    // Battery optimisation moved onto the permissions page: it answers the
                    // same question as the rest of that page (may this app do its job?)
                    item {
                        SegmentedListItem(
                            modifier = Modifier.televisionReturnFocus(Detail.PERMISSIONS),
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.VerifiedUser) },
                            headlineContent = { Text(stringResource(R.string.settings_permissions)) },
                            supportingContent = { Text(stringResource(R.string.settings_permissions_summary)) },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { onOpenDetail(Detail.PERMISSIONS) }
                        )
                    }
                    // The setup is not a permission and not a setting, but this is where
                    // somebody goes looking for a thing they have already seen once: the same
                    // pages, on demand, with the answers already filled in.
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Tune) },
                            headlineContent = { Text(stringResource(R.string.settings_run_setup)) },
                            supportingContent = { Text(stringResource(R.string.settings_run_setup_summary)) },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = onRunSetup
                        )
                    }
                    item {
                        SegmentedListItem(
                            modifier = Modifier.televisionReturnFocus(Detail.STEALTH),
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.VisibilityOff) },
                            headlineContent = { Text(stringResource(R.string.tools_stealth)) },
                            supportingContent = { Text(stringResource(R.string.stealth_description)) },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { onOpenDetail(Detail.STEALTH) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            modifier = Modifier.televisionReturnFocus(Detail.TERMINAL),
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Terminal) },
                            headlineContent = { Text(stringResource(R.string.tools_terminal)) },
                            supportingContent = { Text(stringResource(R.string.tools_terminal_summary)) },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { onOpenDetail(Detail.TERMINAL) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            modifier = Modifier.televisionReturnFocus(Detail.INTENTS),
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Bolt) },
                            headlineContent = { Text(stringResource(R.string.intents_title)) },
                            supportingContent = { Text(stringResource(R.string.intents_description)) },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { onOpenDetail(Detail.INTENTS) }
                        )
                    }
                }
            }

            item {
                SettingsSectionHeader(titleRes = R.string.settings_backup_section)
            }
            item {
                SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.SaveAlt) },
                            headlineContent = { Text(stringResource(R.string.settings_backup_export)) },
                            supportingContent = {
                                Text(stringResource(R.string.settings_backup_export_summary))
                            },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { exportLauncher.launch(SettingsBackup.fileName()) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Restore) },
                            headlineContent = { Text(stringResource(R.string.settings_backup_restore)) },
                            supportingContent = {
                                Text(stringResource(R.string.settings_backup_restore_summary))
                            },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = {
                                restoreLauncher.launch(
                                    arrayOf(
                                        "application/json",
                                        "text/plain",
                                        "application/octet-stream"
                                    )
                                )
                            }
                        )
                    }
                }
            }
            }

            if (currentSection == SettingsSection.APPEARANCE) {
            item {
                SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.DarkMode) },
                            headlineContent = { Text(stringResource(R.string.settings_theme)) },
                            supportingContent = {
                                Text(
                                    when (nightMode) {
                                        AppCompatDelegate.MODE_NIGHT_NO -> stringResource(R.string.settings_theme_light)
                                        AppCompatDelegate.MODE_NIGHT_YES -> stringResource(R.string.settings_theme_dark)
                                        else -> stringResource(R.string.settings_theme_system)
                                    }
                                )
                            },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { themeDialog = true }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Palette) },
                            headlineContent = { Text(stringResource(R.string.settings_use_system_color)) },
                            supportingContent = {
                                Text(stringResource(R.string.settings_use_system_color_summary))
                            },
                            switchState = useSystemColor,
                            onSwitchChange =
                                {
                                    ShizukuSettings.getPreferences().edit()
                                        .putBoolean(ShizukuSettings.Keys.KEY_USE_SYSTEM_COLOR, it).apply()
                                    useSystemColor = it
                                    ThemeState.refresh()
                                }
                        )
                    }
                    if (!useSystemColor) {
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                leadingContent = { SettingsIcon(Icons.Outlined.Palette) },
                                headlineContent = { Text(stringResource(R.string.settings_accent_color)) },
                                supportingContent = {
                                    Text(stringResource(R.string.settings_accent_color_summary))
                                },
                                trailingContent = {
                                    Icon(
                                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null
                                    )
                                },
                                onClick = { accentDialog = true }
                            )
                        }
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                leadingContent = { SettingsIcon(Icons.Outlined.Palette) },
                                headlineContent = {
                                    Text(stringResource(R.string.settings_palette_style))
                                },
                                supportingContent = {
                                    Text(stringResource(paletteLabelRes(paletteStyle)))
                                },
                                trailingContent = {
                                    Icon(
                                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null
                                    )
                                },
                                onClick = { paletteDialog = true }
                            )
                        }
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Contrast) },
                            headlineContent = { Text(stringResource(R.string.settings_black_night_theme)) },
                            supportingContent = { Text(stringResource(R.string.settings_black_night_theme_summary)) },
                            switchState = blackNight,
                            onSwitchChange =
                                {
                                    ShizukuSettings.getPreferences().edit()
                                        .putBoolean(ShizukuSettings.Keys.KEY_BLACK_NIGHT_THEME, it).apply()
                                    blackNight = it
                                    ThemeState.refresh()
                                }
                        )
                    }
                    if (blackNight) {
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                leadingContent = { SettingsIcon(Icons.Outlined.DarkMode) },
                                headlineContent = {
                                    Text(stringResource(R.string.settings_amoled_background_only))
                                },
                                supportingContent = {
                                    Text(stringResource(R.string.settings_amoled_background_only_summary))
                                },
                                switchState = blackNightBackgroundOnly,
                                onSwitchChange =
                                    {
                                        ShizukuSettings.getPreferences().edit()
                                            .putBoolean(
                                                ShizukuSettings.Keys.KEY_AMOLED_BACKGROUND_ONLY,
                                                it
                                            ).apply()
                                        blackNightBackgroundOnly = it
                                        ThemeState.refresh()
                                    }
                            )
                        }
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Tune) },
                            headlineContent = { Text(stringResource(R.string.settings_high_contrast)) },
                            supportingContent = {
                                Text(stringResource(R.string.settings_high_contrast_summary))
                            },
                            switchState = highContrast,
                            onSwitchChange =
                                {
                                    ShizukuSettings.getPreferences().edit()
                                        .putBoolean(ShizukuSettings.Keys.KEY_HIGH_CONTRAST, it).apply()
                                    highContrast = it
                                    ThemeState.refresh()
                                }
                        )
                    }
                    if (showNavigationBarSetting) {
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                leadingContent = { SettingsIcon(Icons.Outlined.Visibility) },
                                headlineContent = { Text(stringResource(R.string.settings_always_show_navigation_bar)) },
                                supportingContent = {
                                    Text(stringResource(R.string.settings_always_show_navigation_bar_summary))
                                },
                                switchState = alwaysShowNavigationBar,
                                onSwitchChange = onAlwaysShowNavigationBarChange
                            )
                        }
                    }
                    // The button is already left off a watch, so the switch would do
                    // nothing there.
                    if (!LocalWatch.current) {
                        item {
                            SegmentedListItem(
                                centerSlots = true,
                                leadingContent = { SettingsIcon(Icons.Outlined.KeyboardArrowUp) },
                                headlineContent = {
                                    Text(stringResource(R.string.settings_show_scroll_to_top))
                                },
                                supportingContent = {
                                    Text(stringResource(R.string.settings_show_scroll_to_top_summary))
                                },
                                switchState = showScrollToTop,
                                onSwitchChange = {
                                    ShizukuSettings.setShowScrollToTop(it)
                                    showScrollToTop = it
                                }
                            )
                        }
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Translate) },
                            headlineContent = { Text(stringResource(R.string.settings_language)) },
                            // The row says which language is in force, because the choice is now
                            // made here and there is nowhere else to look it up.
                            supportingContent = {
                                Text(
                                    if (language == AppLocale.SYSTEM) stringResource(R.string.settings_language_system)
                                    else AppLocale.label(language)
                                )
                            },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { languageDialog = true }
                        )
                    }
                }
            }
            }

            if (currentSection == null) {
            item {
                SegmentedColumn(modifier = Modifier.fillMaxWidth()) {
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Info) },
                            headlineContent = { Text(stringResource(R.string.app_name)) },
                            supportingContent = { Text(BuildConfig.VERSION_NAME) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Code) },
                            headlineContent = { Text(stringResource(R.string.about_package)) },
                            supportingContent = { Text(context.packageName) }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.SystemUpdate) },
                            headlineContent = { Text(stringResource(R.string.check_for_updates)) },
                            supportingContent = {
                                Text(
                                    when (updateMode) {
                                        ShizukuSettings.UpdateMode.OFF -> stringResource(R.string.off)
                                        ShizukuSettings.UpdateMode.BETA -> stringResource(R.string.settings_update_beta)
                                        else -> stringResource(R.string.settings_update_stable)
                                    }
                                )
                            },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = { updateDialog = true }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.MenuBook) },
                            headlineContent = { Text(stringResource(R.string.settings_help)) },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = {
                                CustomTabsHelper.launchUrlOrCopy(context, context.getString(R.string.help_url))
                            }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.BugReport) },
                            headlineContent = { Text(stringResource(R.string.settings_report_bug)) },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = {
                                context.startActivity(Intent(context, BugReportDialogActivity::class.java))
                            }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Translate) },
                            headlineContent = {
                                Text(stringResource(R.string.settings_translate))
                            },
                            // The note says where the translating happens, because the row leads
                            // out of the app rather than to another screen of it.
                            supportingContent = {
                                Text(stringResource(R.string.settings_translate_note))
                            },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = {
                                CustomTabsHelper.launchUrlOrCopy(
                                    context,
                                    context.getString(R.string.crowdin_url)
                                )
                            }
                        )
                    }
                    item {
                        SegmentedListItem(
                            centerSlots = true,
                            leadingContent = { SettingsIcon(Icons.Outlined.Coffee) },
                            headlineContent = {
                                Text(stringResource(R.string.settings_support_coffee))
                            },
                            // Says what the tap does, because the row is a link out of the app
                            // rather than another screen of it.
                            supportingContent = {
                                Text(stringResource(R.string.settings_support_coffee_note))
                            },
                            trailingContent = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            },
                            onClick = {
                                CustomTabsHelper.launchUrlOrCopy(
                                    context,
                                    context.getString(R.string.buymeacoffee_url)
                                )
                            }
                        )
                    }
                }
            }
            // Nothing to credit is better than an empty card: a build with no snapshot at all - an
            // asset that failed to make it in - simply has no credits section.
            if (contributors.isNotEmpty()) {
                // The heading and the card are separate items so the list's own spacing sits
                // between them; inside one item the badge came to rest on the card's edge.
                //
                // The heading is also what opens the card, so the wall is not composed at all until
                // it is asked for: folding it away is what keeps it out of scrolling somebody else
                // came here to do. The badge carries the number either way, so a closed section
                // still says who is being credited.
                item {
                    SettingsSectionHeader(
                        titleRes = R.string.settings_contributors,
                        badge = contributors.size.toString(),
                        expanded = creditsOpen,
                        onClick = { creditsOpen = !creditsOpen }
                    )
                }
                if (creditsOpen) {
                    item {
                        SegmentedCard {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                ContributorWall(
                                    contributors = contributors,
                                    onSelect = { selectedContributor = it }
                                )
                                Text(
                                    text = stringResource(R.string.settings_contributors_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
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

    selectedContributor?.let { contributor ->
        ContributorDetailsDialog(
            contributor = contributor,
            onDismiss = { selectedContributor = null }
        )
    }

    restartAction?.let { action ->
        AppAlertDialog(
            onDismissRequest = { restartAction = null },
            title = { Text(stringResource(R.string.settings_restart_dialog_title)) },
            text = {
                // Two paragraphs, the second in bold. The string carries <br><br><b> for the
                // View UI's sake, and Compose does not parse markup: it drew the tags and the
                // sentence arrived glued to the one above it. The emphasis is the point of the
                // second string, so it is put on by hand instead of being stripped, and the
                // break between them is this column's.
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.settings_restart_dialog_message))
                    if (restartWifiNote) {
                        Text(
                            stringResource(R.string.settings_restart_dialog_message_wifi_required)
                                .stripHtmlTags(),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            },
            confirmButton = {
                PillButton(onClick = {
                    action()
                    restartAction = null
                    ShizukuReceiverStarter.start(context, forceStart = true, userInitiated = true, reason = "settings")
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { restartAction = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    if (closeTcpDialog) {
        AppAlertDialog(
            onDismissRequest = { closeTcpDialog = false },
            title = { Text(stringResource(android.R.string.dialog_alert_title)) },
            text = { Text(stringResource(R.string.settings_tcp_mode_dialog_close_port)) },
            confirmButton = {
                PillButton(onClick = {
                    closeTcpDialog = false
                    scope.launch {
                        val port = EnvironmentUtils.getAdbTcpPort()
                        val outcome = if (port > 0) AdbStarter.stopTcp(port) else null
                        ShizukuSettings.setTcpMode(false)
                        tcpMode = false

                        // Said rather than assumed: the port is not always closed, and a switch
                        // that goes off while the port stays open has to say so.
                        outcome?.takeIf { it != AdbStarter.CloseOutcome.CLOSED }?.let { result ->
                            Toast.makeText(
                                context,
                                closePortMessage(context, result),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { closeTcpDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    if (adbWithoutDeveloperOptionsPrompt) {
        AppAlertDialog(
            onDismissRequest = { adbWithoutDeveloperOptionsPrompt = false },
            title = {
                Text(stringResource(R.string.settings_adb_without_developer_options_confirm_title))
            },
            text = {
                Text(stringResource(R.string.settings_adb_without_developer_options_confirm_message))
            },
            confirmButton = {
                PillButton(onClick = {
                    adbWithoutDeveloperOptionsPrompt = false
                    setAdbWithoutDeveloperOptions(true)
                }) { Text(stringResource(R.string.settings_adb_without_developer_options_confirm)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { adbWithoutDeveloperOptionsPrompt = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    batteryPrompt?.let { action ->
        AppAlertDialog(
            onDismissRequest = { batteryPrompt = null },
            title = { Text(stringResource(R.string.tools_battery)) },
            text = { Text(stringResource(R.string.snackbar_battery_optimization_settings)) },
            confirmButton = {
                PillButton(onClick = {
                    SettingsHelper.requestIgnoreBatteryOptimizationsPrivileged(context)
                    action()
                    batteryPrompt = null
                }) { Text(stringResource(R.string.snackbar_action_fix)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { batteryPrompt = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    restorePending?.let { backup ->
        AppAlertDialog(
            onDismissRequest = { restorePending = null },
            title = { Text(stringResource(R.string.settings_backup_restore_title)) },
            text = { Text(stringResource(R.string.settings_backup_restore_message, backup.count)) },
            confirmButton = {
                PillButton(onClick = {
                    restorePending = null
                    val oldLanguage = ShizukuSettings.getLanguageTag()
                    val oldNightMode = ShizukuSettings.getNightMode()
                    scope.launch {
                        val count = withContext(Dispatchers.IO) {
                            SettingsBackup.apply(context, backup)
                        }
                        if (count == null) {
                            Toast.makeText(
                                context,
                                R.string.settings_backup_restore_failed,
                                Toast.LENGTH_LONG
                            ).show()
                            return@launch
                        }

                        Toast.makeText(
                            context,
                            context.getString(R.string.settings_backup_restored, count),
                            Toast.LENGTH_LONG
                        ).show()

                        val newLanguage = ShizukuSettings.getLanguageTag()
                        val newNightMode = ShizukuSettings.getNightMode()
                        val languageChanged = oldLanguage != newLanguage
                        val themeChanged = oldNightMode != newNightMode

                        AppCompatDelegate.setDefaultNightMode(newNightMode)
                        ThemeState.refresh()
                        AppLocale.select(context, newLanguage)

                        val activity = AppLocale.activityOf(context)
                        val needsRecreate =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                !languageChanged && !themeChanged
                            } else {
                                !themeChanged
                            }
                        if (needsRecreate) activity?.recreate()
                    }
                }) { Text(stringResource(R.string.settings_backup_restore_action)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { restorePending = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    if (themeDialog) {
        ChoiceDialog(
            title = stringResource(R.string.settings_theme),
            options = listOf(
                AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM.toString() to stringResource(R.string.settings_theme_system),
                AppCompatDelegate.MODE_NIGHT_NO.toString() to stringResource(R.string.settings_theme_light),
                AppCompatDelegate.MODE_NIGHT_YES.toString() to stringResource(R.string.settings_theme_dark),
            ),
            selected = nightMode.toString(),
            onDismiss = { themeDialog = false },
            onSelect = {
                val value = it.toIntOrNull() ?: AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                ShizukuSettings.getPreferences().edit()
                    .putInt(ShizukuSettings.Keys.KEY_NIGHT_MODE, value).apply()
                AppCompatDelegate.setDefaultNightMode(value)
                nightMode = value
                ThemeState.refresh()
                themeDialog = false
            }
        )
    }

    if (accentDialog) {
        ChoiceDialog(
            title = stringResource(R.string.settings_accent_color),
            options = AccentChoices.map { (hex, label) -> hex to stringResource(label) } +
                (CUSTOM_ACCENT to stringResource(R.string.settings_accent_custom)),
            selected = if (AccentChoices.any { it.first == accentColor }) accentColor else CUSTOM_ACCENT,
            onDismiss = { accentDialog = false },
            onSelect = { value ->
                if (value == CUSTOM_ACCENT) {
                    accentDialog = false
                    customAccentDraft = accentColor
                    customAccentDialog = true
                } else {
                    setAccentColor(value)
                    accentDialog = false
                }
            }
        )
    }

    if (paletteDialog) {
        ChoiceDialog(
            title = stringResource(R.string.settings_palette_style),
            options = PaletteStyles.map { it.name to stringResource(paletteLabelRes(it)) },
            selected = paletteStyle.name,
            onDismiss = { paletteDialog = false },
            onSelect = { name ->
                runCatching { PaletteStyle.valueOf(name) }.getOrNull()?.let { setPaletteStyle(it) }
                paletteDialog = false
            }
        )
    }

    if (customAccentDialog) {
        val normalized = normalizedAccentHex(customAccentDraft)
        AppAlertDialog(
            onDismissRequest = { customAccentDialog = false },
            title = { Text(stringResource(R.string.settings_accent_custom_title)) },
            text = {
                OutlinedTextField(
                    value = customAccentDraft,
                    onValueChange = { input ->
                        val digits = input.filter {
                            it.isDigit() || it in 'a'..'f' || it in 'A'..'F'
                        }.take(6)
                        customAccentDraft = if (digits.isEmpty()) "" else "#$digits"
                    },
                    singleLine = true,
                    isError = customAccentDraft.isNotEmpty() && normalized == null,
                    supportingText = {
                        Text(
                            stringResource(
                                if (customAccentDraft.isNotEmpty() && normalized == null) {
                                    R.string.settings_accent_custom_invalid
                                } else {
                                    R.string.settings_accent_custom_hint
                                }
                            )
                        )
                    },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = KeyboardType.Ascii
                    )
                )
            },
            confirmButton = {
                PillButton(
                    enabled = normalized != null,
                    onClick = {
                        normalized?.let { setAccentColor(it) }
                        customAccentDialog = false
                    }
                ) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { customAccentDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    if (languageDialog) {
        val systemLabel = stringResource(R.string.settings_language_system)
        ChoiceDialog(
            title = stringResource(R.string.settings_language),
            options = ShizukuLocales.LOCALES.map { tag ->
                tag to if (tag == AppLocale.SYSTEM) systemLabel else AppLocale.label(tag)
            },
            selected = language,
            onDismiss = { languageDialog = false },
            onSelect = { tag ->
                languageDialog = false
                language = tag
                AppLocale.select(context, tag)
                // Android 13+ rebuilds the activities itself when the per-app locale changes.
                // Below that nothing does, so the context wrapped in attachBaseContext would go
                // on being the old language until the next launch.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    AppLocale.activityOf(context)?.recreate()
                }
            }
        )
    }

    if (tcpPortDialog) {
        var draft by remember { mutableStateOf(tcpPort) }
        AppAlertDialog(
            onDismissRequest = { tcpPortDialog = false },
            title = { Text(stringResource(R.string.settings_tcp_port)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { s -> draft = s.filter { it.isDigit() }.take(5) },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = KeyboardType.Number
                    )
                )
            },
            confirmButton = {
                PillButton(onClick = {
                    val value = draft.toIntOrNull()?.takeIf { it in 1..65535 }
                    tcpPortDialog = false
                    if (value != null) {
                        if (ShizukuStateMachine.isRunning() &&
                            needsRestart(ShizukuSettings.Keys.KEY_TCP_PORT, value)
                        ) {
                            restartAction = {
                                ShizukuSettings.setTcpPort(value)
                                tcpPort = value.toString()
                            }
                            restartWifiNote = false
                        } else {
                            ShizukuSettings.setTcpPort(value)
                            tcpPort = value.toString()
                        }
                    }
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { tcpPortDialog = false }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }

    if (startMethodDialog) {
        val rootValue = ShizukuSettings.StartMethod.ROOT.toString()
        // The row shows the method resolve() picked, which is Root when fallback is off and
        // there is no root. The list has to show the same choice, even though it cannot run,
        // rather than opening with nothing selected.
        val rootUnavailable = startMethod == ShizukuSettings.StartMethod.ROOT && !rootAvailable
        ChoiceDialog(
            title = stringResource(R.string.settings_start_method),
            options = buildList {
                // Wireless debugging starts at Android 11, so the two wireless methods are
                // offered only where the platform has something for them to connect to.
                if (wirelessSupported) {
                    add(ShizukuSettings.StartMethod.WIRELESS.toString() to stringResource(R.string.start_method_wireless))
                }
                add(ShizukuSettings.StartMethod.USB.toString() to stringResource(R.string.start_method_usb))
                add(ShizukuSettings.StartMethod.SYSTEM.toString() to stringResource(R.string.start_method_system))
                // Offered only where it can work the same rule the home screen's root
                // row follows.
                if (rootAvailable || rootUnavailable) {
                    add(rootValue to stringResource(R.string.start_method_root))
                }
                // Offered only while the experiment behind it is on, which is what it is: the
                // wireless start with that fight switched on. Turning the experiment off takes
                // the default back to wireless debugging, so this cannot be chosen and then
                // left meaning something else.
                if (wirelessSupported && forceWireless) {
                    add(
                        ShizukuSettings.StartMethod.WIRELESS_NO_NETWORK.toString() to
                            stringResource(R.string.start_method_wireless_no_network)
                    )
                }
            },
            selected = startMethod.toString(),
            unavailable = if (rootUnavailable) setOf(rootValue) else emptySet(),
            supporting = if (rootUnavailable) {
                mapOf(rootValue to stringResource(R.string.start_method_root_unavailable_detail))
            } else {
                emptyMap()
            },
            onDismiss = { startMethodDialog = false },
            onSelect = {
                val value = it.toIntOrNull() ?: ShizukuSettings.StartMethod.USB
                ShizukuSettings.setStartMethod(value)
                startMethod = value
                startMethodDialog = false
            }
        )
    }

    if (systemStartDialog) {
        ChoiceDialog(
            title = stringResource(R.string.settings_system_start_method),
            options = listOf(
                ShizukuSettings.SYSTEM_START_EXPLOIT to stringResource(R.string.settings_system_start_method_exploit),
                ShizukuSettings.SYSTEM_START_CUSTOM to stringResource(R.string.settings_system_start_method_custom),
            ),
            selected = systemStartMethod,
            onDismiss = { systemStartDialog = false },
            onSelect = {
                ShizukuSettings.setSystemStartMethod(it)
                systemStartMethod = it
                systemStartDialog = false
            }
        )
    }

    if (updateDialog) {
        ChoiceDialog(
            title = stringResource(R.string.check_for_updates),
            options = listOf(
                ShizukuSettings.UpdateMode.OFF.toString() to stringResource(R.string.off),
                ShizukuSettings.UpdateMode.STABLE.toString() to stringResource(R.string.settings_update_stable),
                ShizukuSettings.UpdateMode.BETA.toString() to stringResource(R.string.settings_update_beta),
            ),
            selected = updateMode.toString(),
            onDismiss = { updateDialog = false },
            onSelect = {
                val value = it.toIntOrNull() ?: ShizukuSettings.UpdateMode.STABLE
                ShizukuSettings.getPreferences().edit()
                    .putInt(ShizukuSettings.Keys.KEY_UPDATE_MODE, value).apply()
                updateMode = value
                UpdateCheckWorker.schedule(context)
                updateDialog = false
            },
            // Picking a mode only says when to look; this is the "look now" that
            // the About screen used to offer.
            confirmButton = {
                PillButton(onClick = {
                    updateDialog = false
                    scope.launch {
                        runCatching {
                            when (val result = UpdateHelper.checkNow()) {
                                is UpdateHelper.CheckResult.Available ->
                                    pendingUpdate = result.release
                                is UpdateHelper.CheckResult.UpToDate -> Toast.makeText(
                                    context,
                                    R.string.update_latest_installed,
                                    Toast.LENGTH_SHORT
                                ).show()
                                is UpdateHelper.CheckResult.Failed -> Toast.makeText(
                                    context,
                                    result.message,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                }) { Text(stringResource(R.string.check_for_updates_now)) }
            }
        )
    }

    pendingUpdate?.let { release ->
        AppAlertDialog(
            onDismissRequest = { pendingUpdate = null },
            title = {
                Text(
                    stringResource(
                        R.string.update_available_version,
                        release.version.toString()
                    )
                )
            },
            text = {
                val notes = releaseNotesText(release.notes)
                if (notes.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = notes,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                PillButton(onClick = {
                    pendingUpdate = null
                    scope.launch { runCatching { UpdateHelper.update() } }
                }) { Text(stringResource(R.string.snackbar_action_update)) }
            },
            dismissButton = {
                PillButtonQuiet(onClick = { pendingUpdate = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

private fun needsRestart(setting: String, newValue: Any? = null): Boolean {
    val currentPort = EnvironmentUtils.getAdbTcpPort()
    return when (setting) {
        ShizukuSettings.Keys.KEY_TCP_MODE ->
            (currentPort > 0) != (newValue as? Boolean ?: ShizukuSettings.getTcpMode())

        ShizukuSettings.Keys.KEY_TCP_PORT ->
            currentPort > 0 && currentPort != (newValue as? Int ?: ShizukuSettings.getTcpPort())

        else -> false
    }
}

/**
 * What to say about a port that was asked to close and did not.
 *
 * Every answer names something the person can act on rather than the mechanism: the mode that is
 * in the way, or the toggle the platform wants on first.
 */
private fun closePortMessage(context: Context, outcome: AdbStarter.CloseOutcome): String =
    when (outcome) {
        AdbStarter.CloseOutcome.WIRELESS_IN_USE ->
            context.getString(R.string.settings_tcp_mode_close_wireless)

        AdbStarter.CloseOutcome.USB_DEBUGGING_OFF ->
            context.getString(R.string.settings_tcp_mode_close_usb_off)

        AdbStarter.CloseOutcome.KEY_STORE -> context.getString(R.string.adb_error_key_store)

        AdbStarter.CloseOutcome.NOT_LISTENING ->
            context.getString(R.string.settings_tcp_mode_close_nothing)

        else -> context.getString(R.string.adb_error_stop_tcp)
    }

/**
 * Section title above a settings card, so the list reads as deliberate groups.
 *
 * With [onClick] the title is also the control that opens the card it belongs to, and [expanded]
 * says which way it is: the two go together, because a card that is worth keeping closed has to say
 * what it is and how to open it without being drawn. The label names the action rather than the
 * state - "Collapse" while it is open is what the tap will do - so a reader who cannot see the
 * chevron still knows.
 */
@Composable
private fun SettingsSectionHeader(
    @StringRes titleRes: Int,
    badge: String? = null,
    expanded: Boolean? = null,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick == null) {
                    Modifier
                } else {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(
                            if (expanded == true) R.string.shell_collapse else R.string.shell_expand
                        ),
                        onClick = onClick
                    )
                }
            )
            .padding(start = 16.dp, top = 12.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        // How many people the wall is holding, beside the title, so the number is read rather than
        // counted off the faces.
        badge?.let {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest
            ) {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        if (expanded != null) {
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = if (expanded) {
                    Icons.Outlined.KeyboardArrowUp
                } else {
                    Icons.Outlined.KeyboardArrowDown
                },
                // Nothing of its own to say: the label above already names the action.
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * The icon every settings row leads with.
 *
 * The word already says what the row is, so the icon is not there to be read: it is an
 * outline to run an eye down, which is what makes a long list of switches scannable. Tinted
 * as secondary content for the same reason, so the titles stay the first thing seen.
 */
@Composable
private fun SettingsIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(24.dp)
    )
}

/**
 * The credits to draw, and the fetch that keeps them current.
 *
 * The shipped snapshot is read synchronously, so the wall is never empty on the frame it first
 * appears; the published copy is fetched behind it - at most once a day - and the wall redraws if
 * it arrives. A failed fetch leaves the wall exactly as it was, which is why nothing here reports
 * an error: a credits screen is not worth interrupting anyone over.
 */
@Composable
private fun rememberContributors(): List<Contributor> {
    val context = LocalContext.current
    var contributors by remember(context) {
        mutableStateOf(ContributorCredits.initial(context))
    }
    LaunchedEffect(context) {
        ContributorCredits.refresh(context)?.let { contributors = it }
    }
    return contributors
}

private fun needsBatteryPrompt(context: android.content.Context): Boolean =
    !EnvironmentUtils.isTelevision() && !SettingsHelper.isIgnoringBatteryOptimizations(context)

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    confirmButton: (@Composable () -> Unit)? = null,
    unavailable: Set<String> = emptySet(),
    supporting: Map<String, String> = emptyMap()
) {
    if (LocalWatch.current) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            // A full-height panel, because a watch dialog window otherwise measures itself to
            // its content: a short height left the language list showing one row. The title is
            // centred, so it stays inside the circle where the screen is narrowest.
            val watchHeight = LocalConfiguration.current.screenHeightDp.dp
            Surface(
                modifier = Modifier.fillMaxWidth().height(watchHeight),
                color = MaterialTheme.colorScheme.background
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 16.dp)
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(4.dp))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        options.forEach { (value, label) ->
                            ChoiceRow(
                                selected = value == selected,
                                label = label,
                                supporting = supporting[value],
                                enabled = value !in unavailable,
                                onClick = { onSelect(value) }
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        confirmButton?.invoke()
                        PillButtonQuiet(onClick = onDismiss) {
                            Text(stringResource(android.R.string.cancel))
                        }
                    }
                }
            }
        }
        return
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            // The row is the radio and the tint, defined once for the whole app: a tick glued
            // to the front of a label was doing a radio button's job badly here - it shifted the
            // text along, said nothing to a screen reader, and left the choice looking like a row
            // of buttons.
            // The list is as long as the setting is: three themes do not need this, but the
            // language dialog has one entry per translation, and a plain Column silently cuts
            // the rest off with no way to reach them.
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                options.forEach { (value, label) ->
                    ChoiceRow(
                        selected = value == selected,
                        label = label,
                        supporting = supporting[value],
                        enabled = value !in unavailable,
                        onClick = { onSelect(value) }
                    )
                }
            }
        },
        confirmButton = { confirmButton?.invoke() },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}
