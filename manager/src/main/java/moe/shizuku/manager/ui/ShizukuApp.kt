package moe.shizuku.manager.ui

import android.app.Activity
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FlexibleBottomAppBar
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.ui.component.TelevisionFocusOutline
import moe.shizuku.manager.ui.component.UpdateFailureDialog
import moe.shizuku.manager.ui.component.televisionFocusShape
import moe.shizuku.manager.utils.UpdateFailures
import moe.shizuku.manager.ui.screen.AccessibilityScreen
import moe.shizuku.manager.ui.screen.AppsScreen
import moe.shizuku.manager.ui.screen.ActivitiesScreen
import moe.shizuku.manager.ui.screen.FilesScreen
import moe.shizuku.manager.ui.screen.ForceDarkScreen
import moe.shizuku.manager.ui.screen.HidingScreen
import moe.shizuku.manager.ui.screen.HomeScreen
import moe.shizuku.manager.ui.screen.AppToggleFeature
import moe.shizuku.manager.ui.screen.InstallerScreen
import moe.shizuku.manager.ui.screen.PowerScreen
import moe.shizuku.manager.ui.screen.QuickTilesScreen
import moe.shizuku.manager.ui.screen.RingerLockScreen
import moe.shizuku.manager.ui.screen.RotationScreen
import moe.shizuku.manager.ui.screen.IntentsScreen
import moe.shizuku.manager.ui.screen.DeviceInfoScreen
import moe.shizuku.manager.ui.screen.DhizukuGrantsScreen
import moe.shizuku.manager.ui.screen.DhizukuLabsScreen
import moe.shizuku.manager.ui.screen.DhizukuScreen
import moe.shizuku.manager.ui.screen.DhizukuSuspendScreen
import moe.shizuku.manager.ui.screen.DisplayScreen
import moe.shizuku.manager.ui.screen.LabsScreen
import moe.shizuku.manager.ui.screen.LogScreen
import moe.shizuku.manager.ui.screen.PermissionHistoryScreen
import moe.shizuku.manager.ui.screen.LabsToggleScreen
import moe.shizuku.manager.ui.screen.ManageScreen
import moe.shizuku.manager.ui.screen.NetworkModeScreen
import moe.shizuku.manager.ui.screen.CatalogKind
import moe.shizuku.manager.ui.screen.CatalogScreen
import moe.shizuku.manager.ui.screen.PermissionsScreen
import moe.shizuku.manager.ui.screen.PrivateDnsScreen
import moe.shizuku.manager.ui.screen.SettingsScreen
import moe.shizuku.manager.ui.screen.ShellScreen
import moe.shizuku.manager.ui.screen.ModulesScreen
import moe.shizuku.manager.ui.screen.StealthScreen
import moe.shizuku.manager.ui.screen.TerminalScreen
import moe.shizuku.manager.ui.screen.WifiPasswordsScreen
import moe.shizuku.manager.ui.theme.LocalAmoledTheme
import moe.shizuku.manager.ui.theme.LocalTelevision
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.ui.theme.ShizukuTheme
import kotlin.math.abs

/**
 * A secondary screen shown on top of the tab pager.
 *
 * The first two are what the Labs tab opens, and they are the reason it exists: an app's ops
 * and a shell are things you go to, not places you live, and giving each of them a tab meant
 * the bar spent its whole width on five icons while the two screens behind two of them were
 * mostly empty when you arrived.
 */
enum class Detail(
    /** The list this screen opens, for the six that are one list with one switch per app. */
    val feature: AppToggleFeature? = null,
    /**
     * The detail Back returns to, or null for the tab grid.
     *
     * The six hiding lists are opened from [HIDING] rather than from the grid, so Back has to
     * put that screen back instead of dropping out of the detail stack.
     */
    val backTo: Detail? = null
) {
    APP_OPS,
    SHELL,
    FIREWALL(AppToggleFeature.FIREWALL),
    AUTOSTART(AppToggleFeature.AUTOSTART),

    /**
     * The six hiding modes, as one tile. Each mode still has its own detail below, which is what
     * the list screens are addressed by, but the grid offers this one and the modes are reached
     * through the screen it opens.
     */
    HIDING,
    HIDE_DEVELOPER_OPTIONS(AppToggleFeature.HIDE_DEVELOPER_OPTIONS, HIDING),
    HIDE_USB_DEBUGGING(AppToggleFeature.HIDE_USB_DEBUGGING, HIDING),
    HIDE_WIRELESS_DEBUGGING(AppToggleFeature.HIDE_WIRELESS_DEBUGGING, HIDING),
    HIDE_ACCESSIBILITY(AppToggleFeature.HIDE_ACCESSIBILITY, HIDING),
    HIDE_PRIVATE_DNS(AppToggleFeature.HIDE_PRIVATE_DNS, HIDING),
    HIDE_VPN(AppToggleFeature.HIDE_VPN, HIDING),
    LOG,

    /** A local record of which apps were allowed, denied or revoked, and when. */
    PERMISSION_HISTORY,
    DEVICE_INFO,
    FORCE_DARK,

    /** Holds the ringer mode while the keyguard is up, through the audio service's shell command. */
    RINGER_LOCK,
    ACTIVITIES,

    /** Reboot, recovery, bootloader, power off and the sleep key, through the shell. */
    POWER,

    /** Resolution, density and refresh rate, as the shell changes them. */
    DISPLAY,

    /** Per-app override for apps that force themselves into landscape. */
    ROTATION,

    /** The saved wifi networks and their keys, read as the shell. */
    WIFI_PASSWORDS,

    /** The filesystem, as the shell sees it: Android/data and what an app cannot open itself. */
    FILES,

    /** Installing a package with the flags a terminal would need a cable for. */
    INSTALL,
    STEALTH,
    TERMINAL,
    INTENTS,
    PERMISSIONS,

    /** Every accessibility service, with the switch the system screen owns and a keep-alive pin. */
    ACCESSIBILITY,

    /** Which of the app's quick settings tiles the system's tile picker offers. */
    QUICK_TILES,

    /** Private DNS mode and saved hostname profiles, with the matching quick settings tile. */
    PRIVATE_DNS,

    /** Cellular network mode and the quick settings tile that cycles it, ported from NetToggle. */
    NETWORK_MODE,

    /** Device Owner sharing for Dhizuku apps, with its own separate grant list. */
    DHIZUKU_MODE,

    /** App grant list for Dhizuku access, opened from Dhizuku. */
    DHIZUKU_GRANTS(backTo = DHIZUKU_MODE),

    /** Device Owner controls opened from Dhizuku. */
    DHIZUKU_LABS(backTo = DHIZUKU_MODE),

    /** App picker for Device Owner suspended apps, opened from Dhizuku Labs. */
    DHIZUKU_SUSPEND(backTo = DHIZUKU_LABS),

    /** The community's module index, shown here only when there was no browser to open it in. */
    MORE_APPS;

    companion object {
        /** The detail that opens [feature]'s list. Every feature has exactly one. */
        fun of(feature: AppToggleFeature): Detail? = entries.firstOrNull { it.feature == feature }
    }
}

/**
 * On wide windows (tablets, foldables, desktop mode, mirrored displays) a
 * single-column layout stretched edge to edge looks sparse, so the content is
 * capped at this width and centred. On a phone the window is narrower than the
 * cap, so this has no effect.
 */
private val MaxContentWidth = 600.dp



private data class Tab(
    val label: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

/**
 * The key the tab pages' saveable state is filed under, so it survives while a detail screen is
 * the one on screen. One key rather than one per tab: the pager keeps every page it has already
 * visited, so the pages are all inside this one provider and none of them needs its own.
 */
private const val TAB_PAGES = "tab-pages"

private val tabs = listOf(
    Tab(R.string.tab_home, Icons.Filled.Home, Icons.Outlined.Home),
    // The two icons their own app uses for these two screens: the panel for what an app is
    // allowed to do, the stacked layers for the modules that add to it.
    Tab(R.string.tab_apps, Icons.Filled.AdminPanelSettings, Icons.Outlined.AdminPanelSettings),
    Tab(R.string.tab_modules, Icons.Filled.Layers, Icons.Outlined.Layers),
    // Labs holds the things that are gone to rather than lived in: the app-ops list and the
    // shell to begin with, and whatever else turns out to belong there. Each was a tab of its
    // own before, which is a lot of the bar for two screens that are mostly a list you read
    // once, and it also made the shell's own session the price of switching to Settings.
    Tab(R.string.tab_labs, Icons.Filled.Science, Icons.Outlined.Science),
    Tab(R.string.tab_settings, Icons.Filled.Settings, Icons.Outlined.Settings),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShizukuApp(
    onRunSetup: () -> Unit,
    openShell: Boolean = false,
    onShellOpened: () -> Unit = {},
    openPrivateDns: Boolean = false,
    onPrivateDnsOpened: () -> Unit = {}
) {
    ShizukuTheme {
        // Kept at the root rather than in HomeScreen or SettingsScreen: the update runs in
        // UpdateHelper's own scope and the install can answer after a rotation or after a detail
        // screen has replaced the tabs. Whoever started it, the failure is shown exactly once.
        val updateFailure by UpdateFailures.current.collectAsState()
        var alwaysShowNavigationBar by remember {
            mutableStateOf(ShizukuSettings.getAlwaysShowNavigationBar())
        }
        // Detail screens are shown outside the Scaffold, so wrap everything in a
        // Surface otherwise LocalContentColor falls back to black and plain
        // Text becomes unreadable in dark themes.
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            TelevisionFocusOutline {
            // Apply the status bar inset exactly once for every screen: the app
            // bars themselves have no insets, and the Scaffold opts out too.
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            ) {
                // Both the open detail and the pager live here, above the switch between
                // the two, for two reasons: the pager used to be remembered inside the tab
                // layout, so opening a detail threw it away and closing the detail started
                // again on the first tab (back from a Settings screen landed on Home). And
                // neither was saveable, so a rotation dropped both and did the same thing.
                var detail by rememberSaveable { mutableStateOf<Detail?>(null) }
                // A tile click starts the activity with the flag set. The screen is opened
                // here rather than in the activity so the pager exists first, and the flag
                // is cleared so a rotation does not open it again.
                LaunchedEffect(openShell) {
                    if (openShell) {
                        detail = Detail.SHELL
                        onShellOpened()
                    }
                }
                LaunchedEffect(openPrivateDns) {
                    if (openPrivateDns) {
                        detail = Detail.PRIVATE_DNS
                        onPrivateDnsOpened()
                    }
                }
                val pagerState = rememberPagerState(pageCount = { tabs.size })
                // The bar's selected position lives above the switch that shows a detail screen,
                // because the bar leaves the composition while a detail is open. When it owned
                // this state, returning from Intents made the pill slide from the bar's zero at
                // Home to Settings even though the selected tab had never changed. It was the
                // same bug as the pager's one level down: the state needed on the way back was
                // remembered by the thing that went away.
                //
                // This is an Animatable rather than animateFloatAsState so its first position can
                // be seeded from the current page instead of travelled to. Later selection changes
                // animate from there, and tab units let the pill follow the bar as it resizes.
                val pillPosition = remember { Animatable(pagerState.currentPage.toFloat()) }
                // The pages leave the composition while a detail is open, and where a list is
                // scrolled to is saveable state - which is discarded when the composable holding
                // it goes away. So going back from Intents landed at the top of Settings rather
                // than where it was left, and the pager alone could not fix that: this holds the
                // state of the pages while they are gone, which is the same thing a navigation
                // library does, and for the same reason.
                val pages = rememberSaveableStateHolder()
                // The tab a TV is on. Kept up here beside the pager for the same reason the
                // pager is: a detail screen takes the tabs out of the composition, and the way
                // back should land on the tab it left.
                var tvTab by rememberSaveable { mutableIntStateOf(0) }
                // Whether a detail screen has been open, so the TV's tabs coming back after it
                // put the focus on the page it was opened from rather than on the rail.
                var tvDetailWasOpen by remember { mutableStateOf(false) }
                val tvReturn = remember { TelevisionReturn() }
                val current = detail

                if (current != null) {
                    SideEffect { tvDetailWasOpen = true }
                    // A text field's keyboard is dismissed by Back before the screen it is on
                    // is: without this, typing in the shell and pressing Back to put the
                    // keyboard away also left the shell for Labs.
                    val keyboardController = LocalSoftwareKeyboardController.current
                    val imeVisible = LocalWatch.current && WindowInsets.isImeVisible
                    BackHandler {
                        if (imeVisible) {
                            keyboardController?.hide()
                        } else {
                            detail = current.backTo
                        }
                    }
                    CenteredContent(
                        // A detail screen has no tab bar under it, so it is the one that has
                        // to keep clear of the navigation bar itself. The tab layout adds
                        // that inset to its own bottom padding; a detail had none, which on
                        // a device with navigation buttons put the shell's input row under
                        // them.
                        //
                        // A watch is round and has no navigation bar inset to give that
                        // band: the last row of a list, and the install button under it,
                        // were cut by the curve. Keep the same band clear of the edge.
                        modifier = Modifier
                            .windowInsetsPadding(
                                WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                            )
                            .padding(bottom = if (LocalWatch.current) 24.dp else 0.dp)
                    ) {
                        when (current) {
                            // Both get the bar's padding of zero: a detail has no floating
                            // bar under it to keep clear of, and this wrapper already keeps
                            // them off the navigation bar.
                            Detail.APP_OPS -> ManageScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.SHELL -> ShellScreen(bottomPadding = 0.dp, onBack = { detail = null })
                            // The six hiding modes are one tile in the grid, and this is what
                            // it opens: all of them, what each covers and whether it is on.
                            Detail.HIDING -> HidingScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null },
                                onOpenDetail = { detail = it }
                            )

                            Detail.FIREWALL,
                            Detail.AUTOSTART,
                            Detail.HIDE_DEVELOPER_OPTIONS,
                            Detail.HIDE_USB_DEBUGGING,
                            Detail.HIDE_WIRELESS_DEBUGGING,
                            Detail.HIDE_ACCESSIBILITY,
                            Detail.HIDE_PRIVATE_DNS,
                            Detail.HIDE_VPN -> LabsToggleScreen(
                                // Every one of these is a list with a switch per app, so the
                                // feature comes with the screen rather than beside it.
                                feature = requireNotNull(current.feature),
                                bottomPadding = 0.dp,
                                onBack = { detail = current.backTo }
                            )

                            Detail.PERMISSION_HISTORY -> PermissionHistoryScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.DEVICE_INFO -> DeviceInfoScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.FORCE_DARK -> ForceDarkScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.RINGER_LOCK -> RingerLockScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.ACTIVITIES -> ActivitiesScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.QUICK_TILES -> QuickTilesScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.PRIVATE_DNS -> PrivateDnsScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.NETWORK_MODE -> NetworkModeScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.DHIZUKU_MODE -> DhizukuScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null },
                                onOpenLabs = { detail = Detail.DHIZUKU_LABS },
                                onOpenGrants = { detail = Detail.DHIZUKU_GRANTS }
                            )

                            Detail.DHIZUKU_GRANTS -> DhizukuGrantsScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = current.backTo }
                            )

                            Detail.DHIZUKU_LABS -> DhizukuLabsScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = current.backTo },
                                onOpenSuspend = { detail = Detail.DHIZUKU_SUSPEND }
                            )

                            Detail.DHIZUKU_SUSPEND -> DhizukuSuspendScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = current.backTo }
                            )

                            Detail.WIFI_PASSWORDS -> WifiPasswordsScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.FILES -> FilesScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.INSTALL -> InstallerScreen(
                                initial = null,
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )


                            Detail.DISPLAY -> DisplayScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.ROTATION -> RotationScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.POWER -> PowerScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.LOG -> LogScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )

                            Detail.MORE_APPS -> CatalogScreen(
                                kind = CatalogKind.APPS,
                                // The apps list is not modules, so nothing here can be
                                // already installed as one.
                                installedKeys = emptySet(),
                                onBack = { detail = null },
                                onInstalled = {}
                            )

                            Detail.STEALTH -> StealthScreen(onBack = { detail = null })
                            Detail.TERMINAL -> TerminalScreen(onBack = { detail = null })
                            Detail.INTENTS -> IntentsScreen(onBack = { detail = null })
                            Detail.PERMISSIONS -> PermissionsScreen(onBack = { detail = null })
                            Detail.ACCESSIBILITY -> AccessibilityScreen(
                                bottomPadding = 0.dp,
                                onBack = { detail = null }
                            )
                        }
                    }
                } else if (LocalTelevision.current) {
                    TelevisionTabs(
                        selected = tvTab,
                        onSelect = { tvTab = it },
                        pages = pages,
                        focusPageFirst = tvDetailWasOpen,
                        returnFocus = tvReturn,
                        onOpenDetail = {
                            tvReturn.detail = it
                            detail = it
                        },
                        onRunSetup = onRunSetup
                    )
                } else {
                    pages.SaveableStateProvider(TAB_PAGES) {
                        MainTabs(
                            pagerState = pagerState,
                            pillPosition = pillPosition,
                            alwaysShowNavigationBar = alwaysShowNavigationBar,
                            onAlwaysShowNavigationBarChange = {
                                ShizukuSettings.setAlwaysShowNavigationBar(it)
                                alwaysShowNavigationBar = it
                            },
                            onOpenDetail = { detail = it },
                            onRunSetup = onRunSetup
                        )
                    }
                }
            }
            }
        }
        updateFailure?.let { failure ->
            UpdateFailureDialog(
                messageRes = failure.messageRes,
                releasePageUrl = failure.releasePageUrl,
                onDismiss = { UpdateFailures.consume(failure) }
            )
        }
    }
}

@Composable
private fun CenteredContent(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                // widthIn must come first: fillMaxWidth sets min == max, which
                // would defeat a later widthIn cap.
                .widthIn(max = MaxContentWidth)
                .fillMaxWidth()
                .fillMaxHeight()
        ) {
            content()
        }
    }
}

internal enum class BackAction { GO_HOME, EXIT, SHOW_HINT }

/**
 * What a back press means, from the tab it was pressed on and the one before it.
 *
 * Back is not a history: it takes any tab to Home, the app's root. From Home, a second press
 * within [windowMs] leaves the app, and a first press explains that. Keeping the decision here
 * rather than in the handler is what lets the test state it without a device.
 */
internal fun backAction(
    page: Int,
    lastBackAt: Long,
    now: Long,
    windowMs: Long = 2_000L
): BackAction = when {
    page != 0 -> BackAction.GO_HOME
    lastBackAt != 0L && now - lastBackAt in 0L..windowMs -> BackAction.EXIT
    else -> BackAction.SHOW_HINT
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MainTabs(
    pagerState: PagerState,
    pillPosition: Animatable<Float, AnimationVector1D>,
    alwaysShowNavigationBar: Boolean,
    onAlwaysShowNavigationBarChange: (Boolean) -> Unit,
    onOpenDetail: (Detail) -> Unit,
    onRunSetup: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val activity = context as? Activity

    // Back is not a tab history. Any tab goes Home without claiming to be the exit press; the
    // hint belongs to Home, where a second press within two seconds leaves. A page's own back -
    // the Activities launcher's app list, a module's full screen, a Settings category - is
    // composed inside this one, so its handler answers first.
    var lastBackAt by remember { mutableLongStateOf(0L) }

    // A move between tabs starts the count again. The Home press that shows the hint changes no
    // page, so its timestamp stays until the next press or a tab change.
    LaunchedEffect(pagerState.settledPage) {
        lastBackAt = 0L
    }

    // The same rule on a tab: a search field's keyboard is what Back dismisses first, not the
    // tab. The pages' own handlers still answer before this one.
    val keyboardController = LocalSoftwareKeyboardController.current
    val watch = LocalWatch.current
    val watchImeVisible = watch && WindowInsets.isImeVisible
    BackHandler {
        if (watchImeVisible) {
            keyboardController?.hide()
            return@BackHandler
        }
        val now = SystemClock.elapsedRealtime()
        when (backAction(pagerState.currentPage, lastBackAt, now)) {
            BackAction.GO_HOME -> {
                lastBackAt = 0L
                scope.launch { pagerState.animateScrollToPage(0) }
            }
            BackAction.EXIT -> activity?.finish()
            BackAction.SHOW_HINT -> {
                lastBackAt = now
                Toast.makeText(context, R.string.toast_press_back_again, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Whether the app has settled enough to read the lists nobody is looking at yet. Both app
    // lists are expensive to read - six hundred packages each - and a pager composes the page
    // being dragged in, so reading on composition spent swipes on them. Reading when the tab
    // is landed on fixed the swipe and made the first visit wait instead, which is what this
    // takes back: shortly after launch, while nobody is touching anything, the two lists read
    // themselves, so the swipe is still cheap and the tab is already full when it is opened.
    var warmUp by remember { mutableStateOf(false) }

    // Whether the module screen has one of its own full screens up - a module's page, its
    // action console or the catalog. Those take the whole tab, and a horizontal swipe there
    // belongs to what is on screen rather than to the app's tabs, so the pager stops dragging
    // while one of them is up.
    var modulesFullscreen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(1500)
        warmUp = true
    }

    // The number of apps Shizuku's permission is granted to, as last reported by the Apps page.
    // That page owns the read - it is the one with the list - and this is where its answer is
    // kept so the tab bar can show it without a second pass over the same packages.
    var grantedCount by remember { mutableIntStateOf(0) }

    // Keep search results above the IME without putting the phone bar in the keyboard's space.
    val navigationInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val imeOverlapsBar by remember(ime, navigationInsets, density) {
        derivedStateOf { ime.getBottom(density) > navigationInsets.getBottom(density) }
    }
    val showPhoneBar = !watch && !modulesFullscreen && !imeOverlapsBar
    // The old bar slid out of the way of long lists by its own height and left a strip showing
    // above the gesture inset unless its container clipped it. The bar now compacts in place.
    // Keep the full bar during touch exploration so its targets stay put under the finger.
    val touchExploration = !watch && touchExplorationEnabled()
    val compactScroll = if (showPhoneBar && !alwaysShowNavigationBar && !touchExploration) {
        val threshold = with(density) { 12.dp.toPx() }
        remember(pagerState.settledPage, threshold) { CompactTabBarScroll(threshold) }
    } else {
        null
    }
    val backdrop = if (showPhoneBar) rememberNavigationBarBackdrop() else null

    // The bar's height as a constant, rather than as something it reports back. Measuring it
    // and feeding that measurement into every page as bottom padding made the pages re-lay out
    // whenever the bar re-measured mid-animation — a scroll, a tab change — which is what read
    // as the content bouncing and left a gap the size of the bar's largest frame.
    // The watch reserves its own 48dp bar plus the 24dp lift above the round display's bottom edge.
    val navigationBottom = navigationInsets.asPaddingValues().calculateBottomPadding()
    val bottomPadding = when {
        watch -> 72.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        imeOverlapsBar && !modulesFullscreen -> 0.dp
        else -> FloatingToolbarDefaults.ContainerSize +
            FloatingToolbarDefaults.ScreenOffset +
            navigationBottom
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (compactScroll != null) Modifier.nestedScroll(compactScroll)
                else Modifier
            )
    ) {
        CenteredContent(
            // Reserve the watch bar's band instead of letting the pager run underneath it.
            // The pages still keep their own bottom padding for the scrollable end, but the
            // viewport now stops above the pill, so a button at the bottom of a page is never
            // hidden behind it.
            modifier = when {
                modulesFullscreen -> Modifier
                watch -> Modifier.padding(bottom = bottomPadding)
                else -> Modifier
                    .windowInsetsPadding(navigationInsets.only(WindowInsetsSides.Horizontal))
                    .then(
                        if (imeOverlapsBar) {
                            Modifier.windowInsetsPadding(
                                navigationInsets
                                    .union(ime)
                                    .only(WindowInsetsSides.Bottom)
                            )
                        } else {
                            Modifier
                        }
                    )
            }
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !(pagerState.currentPage == 2 && modulesFullscreen),
                modifier = Modifier.fillMaxSize().then(backdrop?.source() ?: Modifier),
                // Every page stays composed. The pager otherwise builds a page only as it is
                // dragged in, which is what the app lists were reading on; keeping them all
                // alive is what lets the warm-up below reach them before anyone opens them,
                // and it is also what keeps a tab's contents across a visit - the android
                // tab bar's own pages are cheap to hold, and only the rows on screen are
                // ever built.
                beyondViewportPageCount = tabs.size
            ) { page ->
                // Each page is told whether it is the one on screen, because the pager
                // composes the page being dragged in as well. The two that read every
                // installed package - six hundred of them, twice over in Manage's case -
                // started that the moment they were half on screen, which is what made
                // swiping towards the shell stutter: the swipe passes straight through both
                // app lists on its way there. A page that is not the settled one now waits,
                // and loads when it is landed on.
                val active = page == pagerState.settledPage
                when (page) {
                    0 -> HomeScreen(bottomPadding = bottomPadding)
                    1 -> AppsScreen(
                        bottomPadding = bottomPadding,
                        active = active,
                        warmUp = warmUp,
                        onGrantedCount = { grantedCount = it }
                    )
                    2 -> ModulesScreen(
                        bottomPadding = bottomPadding,
                        active = active,
                        onFullscreenChange = { modulesFullscreen = it }
                    )
                    3 -> LabsScreen(bottomPadding = bottomPadding, onOpenDetail = onOpenDetail)
                    4 -> SettingsScreen(
                        bottomPadding = bottomPadding,
                        onOpenDetail = onOpenDetail,
                        onRunSetup = onRunSetup,
                        showNavigationBarSetting = !watch,
                        touchExplorationEnabled = touchExploration,
                        alwaysShowNavigationBar = alwaysShowNavigationBar,
                        onAlwaysShowNavigationBarChange = onAlwaysShowNavigationBarChange
                    )
                }
            }
        }

        // A module's own page, its action console and the catalog take the whole tab, and the
        // bar leaves with them: a floating bar sitting over somebody else's page is this app's
        // own furniture showing through. Its back arrow - or the back gesture - brings it back.
        if (!modulesFullscreen && watch) {
            WatchTabBar(
                pagerState = pagerState,
                grantedCount = grantedCount,
                onSelect = { index ->
                    if (index != pagerState.currentPage) {
                        scope.launch { pagerState.scrollToPage(index) }
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        } else if (showPhoneBar) {
            val background = MaterialTheme.colorScheme.background
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(1f)
                    .fillMaxWidth()
                    // Draw the fade with the bar from the first frame so a long list has no
                    // hard edge beneath the bar before anyone scrolls. The fade leaves with it.
                    // Apply it before the insets so it reaches the bottom of the gesture area.
                    // The theme's page background lets it blend there, including in AMOLED.
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.65f to background.copy(alpha = 0.32f),
                            1f to background
                        )
                    )
                    .windowInsetsPadding(
                        navigationInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                    )
                    .padding(start = 8.dp, end = 8.dp, bottom = FloatingToolbarDefaults.ScreenOffset),
                contentAlignment = Alignment.Center
            ) {
                PhoneTabBar(
                    selectedTab = pagerState.currentPage,
                    compact = compactScroll?.compact == true,
                    pillPosition = pillPosition,
                    grantedCount = grantedCount,
                    backdrop = backdrop,
                    onSelect = { index ->
                        // The pager composes what it scrolls past. Animating a jump from
                        // Settings to Home used to start loading the Manage tab's six hundred
                        // apps on the way. A direct jump avoids that while swiping still animates.
                        if (index != pagerState.currentPage) {
                            scope.launch { pagerState.scrollToPage(index) }
                        }
                    }
                )
            }
        }
    }
}

private class CompactTabBarScroll(private val threshold: Float) : NestedScrollConnection {
    var compact by mutableStateOf(false)
        private set
    private var distance = 0f

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        val gesture = consumed + available
        if (source != NestedScrollSource.UserInput || abs(gesture.x) > abs(gesture.y)) {
            return Offset.Zero
        }

        // Positive y is downward content movement. Only movement the list actually consumed may
        // compact the bar: a top overscroll leaves the list still and must not toggle it. Only
        // upward movement can compact the bar, and only downward movement can expand it.
        // Resetting on the opposite direction stops a continuing scroll from toggling the bar
        // straight back after the first threshold.
        val progress = if (compact) consumed.y else -consumed.y
        if (progress <= 0f) {
            distance = 0f
            return Offset.Zero
        }
        distance += progress
        if (distance >= threshold) {
            compact = !compact
            distance = 0f
        }
        return Offset.Zero
    }
}

@Composable
private fun touchExplorationEnabled(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
        ?: return false
    var enabled by remember(manager) { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled = it }
        manager.addTouchExplorationStateChangeListener(listener)
        enabled = manager.isTouchExplorationEnabled
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabled
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PhoneTabBar(
    selectedTab: Int,
    compact: Boolean,
    pillPosition: Animatable<Float, AnimationVector1D>,
    grantedCount: Int,
    backdrop: NavigationBarBackdrop?,
    onSelect: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val expandedHeight = FloatingToolbarDefaults.ContainerSize
    val height by animateDpAsState(
        targetValue = if (compact) 52.dp else expandedHeight,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "tabBarHeight"
    )
    val horizontalPadding by animateDpAsState(
        targetValue = if (compact) 4.dp else 8.dp,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "tabBarPadding"
    )
    val tabSpacing by animateDpAsState(
        targetValue = if (compact) 0.dp else 4.dp,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "tabBarSpacing"
    )
    val tabSize = 48.dp
    val width = tabSize * tabs.size + tabSpacing * (tabs.size - 1) + horizontalPadding * 2
    val tint = Brush.verticalGradient(
        0f to lerp(colors.surfaceContainerHigh, colors.primary, 0.08f)
            .copy(alpha = if (backdrop != null) 0.68f else 0.84f),
        1f to colors.surfaceContainer.copy(alpha = if (backdrop != null) 0.78f else 0.92f)
    )
    val rim = Brush.verticalGradient(
        0f to lerp(colors.surfaceBright, Color.White, 0.6f).copy(alpha = 0.72f),
        // AMOLED loses the tonal elevation that separates the glass from the background, so keep
        // the rim stronger there instead of letting the bar dissolve into black.
        1f to colors.outlineVariant.copy(alpha = if (LocalAmoledTheme.current) 0.9f else 0.66f)
    )

    LaunchedEffect(selectedTab) {
        pillPosition.animateTo(
            targetValue = selectedTab.toFloat(),
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessLow
            )
        )
    }
    LaunchedEffect(Unit) {
        // The bar leaves composition while the keyboard is open. The pager can still move, so
        // seed a returning bar from the page that is selected now instead of animating from the
        // position it had before it disappeared. Even when both round to the same tab, the old
        // value may be between slots because the bar disappeared in the middle of a pill move.
        pillPosition.snapTo(selectedTab.toFloat())
    }

    val pillBrush = Brush.verticalGradient(
        0f to colors.secondaryContainer,
        1f to lerp(colors.secondaryContainer, colors.secondary, 0.12f)
    )
    FlexibleBottomAppBar(
        modifier = Modifier
            .width(width)
            .height(height)
            .shadow(4.dp, CircleShape, clip = false)
            .clip(CircleShape)
            .then(backdrop?.sample(colors.background) ?: Modifier)
            .background(tint)
            .border(1.dp, rim, CircleShape)
            .padding(horizontal = horizontalPadding)
            // Draw inside the horizontal padding so the pill shares the tabs' content bounds
            // as their spacing changes or their order is mirrored.
            .drawWithContent {
                val gap = tabSpacing.roundToPx().toFloat()
                val pillWidth = (size.width - gap * tabs.lastIndex) / tabs.size
                val pillHeight = tabSize.roundToPx().toFloat().coerceAtMost(size.height)
                val position = pillPosition.value.coerceIn(0f, tabs.lastIndex.toFloat())
                val left = (pillWidth + gap) *
                    if (layoutDirection == LayoutDirection.Ltr) position else tabs.lastIndex - position
                if (pillWidth > 0f && pillHeight > 0f) {
                    drawRoundRect(
                        brush = pillBrush,
                        topLeft = Offset(left, (size.height - pillHeight) / 2f),
                        size = Size(pillWidth, pillHeight),
                        cornerRadius = CornerRadius(pillHeight / 2f)
                    )
                }
                drawContent()
            },
        // The glass pill draws its own container, so the bar inside it stays transparent and
        // keeps the same height animation as the bar compacts while scrolling.
        containerColor = Color.Transparent,
        contentColor = colors.onSurface,
        contentPadding = PaddingValues(0.dp),
        horizontalArrangement = Arrangement.spacedBy(tabSpacing),
        expandedHeight = height,
        windowInsets = WindowInsets(0, 0, 0, 0)
    ) {
        val visualSelected = pillPosition.value.roundToInt().coerceIn(0, tabs.lastIndex)
        tabs.forEachIndexed { index, tab ->
            val selected = selectedTab == index
            val iconSelected = visualSelected == index
            val label = stringResource(tab.label)
            // The pill is still travelling when the checked state flips. Following the pill's
            // current nearest slot keeps its icon legible until the pill actually arrives.
            val iconColor by animateColorAsState(
                targetValue = if (iconSelected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>(),
                label = "tabIconColor"
            )
            ToggleButton(
                checked = selected,
                onCheckedChange = { onSelect(index) },
                modifier = Modifier
                    .weight(1f)
                    .height(tabSize)
                    // Keep the spoken name. A visible label on the selected tab would resize
                    // the bar and move the page beneath it.
                    .semantics { contentDescription = label },
                contentPadding = PaddingValues(0.dp),
                shapes = ToggleButtonShapes(
                    shape = CircleShape,
                    pressedShape = CircleShape,
                    checkedShape = CircleShape
                ),
                // The bar draws one pill for the whole move. A checked fill here would draw
                // a second highlight before that pill arrives.
                colors = ToggleButtonDefaults.colors(
                    containerColor = Color.Transparent,
                    contentColor = iconColor,
                    checkedContainerColor = Color.Transparent,
                    checkedContentColor = iconColor
                )
            ) {
                // Overlay the count so its number of digits cannot change the bar's width.
                // The accent container keeps this informational count out of the error palette.
                BadgedBox(
                    badge = {
                        if (index == 1 && grantedCount > 0) {
                            Badge(containerColor = colors.primaryContainer) {
                                Text(grantedCount.toString())
                            }
                        }
                    }
                ) {
                    Crossfade(
                        targetState = iconSelected,
                        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>(),
                        label = "tabIcon"
                    ) { isSelected ->
                        Icon(
                            if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                            contentDescription = null
                        )
                    }
                }
            }
        }
    }
}

/**
 * The phone's floating toolbar is a five-item bar wide enough to outgrow a round watch.
 *
 * This is the same five destinations in a 216dp pill, with 36dp targets and no scroll hiding:
 * it stays visible, sits above the curved bottom edge, and every tab can be reached without a
 * swipe. The phone and TV keep their own bars.
 */
@Composable
private fun WatchTabBar(
    pagerState: PagerState,
    grantedCount: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            // The pager is a full-screen scrolling sibling. Keep the bar above it in the hit
            // test as well as in the drawing order, or a tap on a tab can land on the page row
            // sitting underneath the pill.
            .zIndex(1f)
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
            .padding(bottom = 24.dp)
            .width(216.dp)
            .height(48.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, tab ->
                val selected = pagerState.currentPage == index
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.secondaryContainer
                            else Color.Transparent
                        )
                        .clickable { if (!selected) onSelect(index) },
                    contentAlignment = Alignment.Center
                ) {
                    BadgedBox(
                        badge = {
                            if (index == 1 && grantedCount > 0) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(grantedCount.toString())
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                            contentDescription = stringResource(tab.label),
                            modifier = Modifier.size(20.dp),
                            tint = if (selected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * The overscan a TV may cut from every edge. Televisions are free to crop the picture, and the
 * guidance for what is always safe to draw in is about five percent of the screen: 48dp at the
 * sides and 27dp at the top and bottom of a 960 x 540dp screen.
 */
private val TelevisionSafeHorizontal = 48.dp
private val TelevisionSafeVertical = 27.dp

/**
 * The tabs on a TV: the same five pages, with the bar as a column down the left edge instead
 * of a row floating along the bottom.
 *
 * The floating bar is a thumb's bar. It hides as a page scrolls, which a remote has no gesture
 * to undo, and it can only be reached by walking the focus down past everything on the page.
 * A rail on the left is always there and always one press away: left from anywhere on a page.
 *
 * Only the selected page is composed. The phone keeps every page alive in the pager so that
 * swiping is cheap, but a page that is composed is also a page the D-pad can move focus into,
 * and on a TV it did: focus walked off the page on screen into one that was not, the pager
 * followed it, and once it was stranded there the remote appeared to do nothing at all. With
 * one page there is nowhere for focus to go but what is visible. Each page's scroll position
 * is filed under its own key in [pages], so leaving a tab and coming back still lands where it
 * was left.
 */
@Composable
private fun TelevisionTabs(
    selected: Int,
    onSelect: (Int) -> Unit,
    pages: SaveableStateHolder,
    focusPageFirst: Boolean,
    returnFocus: TelevisionReturn,
    onOpenDetail: (Detail) -> Unit,
    onRunSetup: () -> Unit
) {
    var grantedCount by remember { mutableIntStateOf(0) }
    val railItems = remember { List(tabs.size) { FocusRequester() } }
    val page = remember { FocusRequester() }

    // Back from a page goes to the rail first, the way a TV app's back does: left only gets
    // there once nothing on the page is further left, which on a wide page can be a while.
    // From the rail, back leaves the app as it always has. A page's own back - a module's full
    // screen - is composed after this one, so it still comes first.
    var pageFocused by remember { mutableStateOf(false) }

    // The tab follows the focus, so walking the rail from Home to Labs passes through Apps on
    // the way - and Apps reads every installed package the moment it is active, a binder call
    // that cannot be called back once it has started. It is let go only once the focus has
    // stayed on Apps for a moment, the same way the phone's pager waits for the swipe to settle.
    var appsActive by remember { mutableStateOf(false) }
    LaunchedEffect(selected) {
        appsActive = false
        if (selected == 1) {
            delay(300)
            appsActive = true
        }
    }

    // Whether the focus was last on the page rather than the rail, and whether it is leaving
    // the page because it was sent - left, or back. A page can take away the thing that held
    // the focus: Find modules opens over the Modules list, and the button that opened it is
    // gone. The platform then gives the focus to the first thing it finds, which is the rail,
    // and the next press down moved on from the open tab to the next one. So focus that turns
    // up on the rail without having been sent there is given back to the page, once the frame
    // that changed the page is over, at whatever is now first on it.
    var focusOnPage by remember { mutableStateOf(false) }
    var leavingPage by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val returnToPage: () -> Unit = {
        scope.launch {
            // Two frames: one for the old item to go, one for what replaces it.
            withFrameNanos {}
            withFrameNanos {}
            // A page with nothing on it to focus gives the rail the focus for good, or every
            // move along the rail would be taken for the page handing focus away again.
            if (focusOnPage && !pageFocused && !page.requestFocus()) focusOnPage = false
        }
    }

    // Somewhere for the focus to start. With nothing focused the first press only found the
    // rail on its way somewhere else - down from nowhere landed on Apps - so the open tab takes
    // the focus as the tabs appear; or the page does, when they appear again because a detail
    // screen opened from it has closed, which is where the focus was when it opened.
    LaunchedEffect(Unit) {
        withFrameNanos {}
        if (focusPageFirst) {
            focusOnPage = true
            // A frame for the item that opened the detail to take the focus back itself (see
            // televisionReturnFocus); the page's first item only if it could not. Either way the
            // claim is over after this, so an item scrolled into view later cannot take it.
            withFrameNanos {}
            returnFocus.detail = null
            if (!pageFocused && !page.requestFocus()) railItems[selected].requestFocus()
        } else {
            railItems[selected].requestFocus()
        }
    }

    BackHandler(enabled = pageFocused) {
        leavingPage = true
        railItems[selected].requestFocus()
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = TelevisionSafeVertical)
    ) {
        NavigationRail(
            modifier = Modifier
                .fillMaxHeight()
                .padding(start = TelevisionSafeHorizontal - 24.dp)
                // The rail and the page are two groups, and only left and right cross between
                // them. The rail is close beside everything on the page, so without this a
                // press down on the page could land on whichever tab sat level with it rather
                // than on the next thing below; and coming back to the rail lands on the tab
                // that is open, not on whichever tab was level with the focus.
                //
                // Going right lands on the page's first item rather than on whatever sat level
                // with the tab: from Settings, the fifth tab, that was the fourth setting down.
                .focusProperties {
                    onEnter = {
                        if (requestedFocusDirection == FocusDirection.Left) leavingPage = true
                        railItems[selected].requestFocus()
                    }
                    onExit = {
                        when {
                            requestedFocusDirection.isVertical -> cancelFocusChange()
                            requestedFocusDirection == FocusDirection.Right -> page.requestFocus()
                        }
                    }
                }
                .focusGroup(),
            containerColor = Color.Transparent
        ) {
            Spacer(modifier = Modifier.weight(1f))
            tabs.forEachIndexed { index, tab ->
                val isSelected = selected == index
                NavigationRailItem(
                    selected = isSelected,
                    onClick = { onSelect(index) },
                    // A tab opens as the focus reaches it, the way a TV app's tabs do: moving
                    // through the rail is already the choice, and OK on top of it was a second
                    // press for nothing.
                    // No outline on the rail: the selected tab's pill already marks it, and with
                    // the tab following the focus the two are always the same tab.
                    modifier = Modifier
                        .focusRequester(railItems[index])
                        .onFocusChanged {
                            if (!it.isFocused) return@onFocusChanged
                            if (focusOnPage && !leavingPage) {
                                // Taken by the rail rather than sent to it: see focusOnPage.
                                returnToPage()
                            } else {
                                focusOnPage = false
                                onSelect(index)
                            }
                            leavingPage = false
                        }
                        .televisionFocusShape(null),
                    icon = {
                        BadgedBox(
                            badge = {
                                if (index == 1 && grantedCount > 0) {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme
                                            .primaryContainer
                                    ) { Text(grantedCount.toString()) }
                                }
                            }
                        ) {
                            Icon(
                                if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = null
                            )
                        }
                    },
                    label = { Text(stringResource(tab.label)) }
                )
            }
            Spacer(modifier = Modifier.weight(1f))
        }

        CenteredContent(
            modifier = Modifier
                .weight(1f)
                .padding(end = TelevisionSafeHorizontal)
                .onFocusChanged {
                    pageFocused = it.hasFocus
                    if (it.hasFocus) {
                        focusOnPage = true
                    } else if (focusOnPage) {
                        // Lost to nothing at all, which a page can also do: given back the same
                        // way. Focus that went to the rail on purpose has cleared focusOnPage by
                        // the time this looks.
                        returnToPage()
                    }
                }
                // Asked for as a whole, a group hands focus to its first item.
                .focusRequester(page)
                .focusProperties {
                    onExit = { if (requestedFocusDirection.isVertical) cancelFocusChange() }
                }
                .focusGroup()
        ) {
            pages.SaveableStateProvider("$TAB_PAGES-$selected") {
                CompositionLocalProvider(LocalTelevisionReturn provides returnFocus) {
                when (selected) {
                    0 -> HomeScreen(bottomPadding = 0.dp)
                    1 -> AppsScreen(
                        bottomPadding = 0.dp,
                        active = appsActive,
                        warmUp = false,
                        onGrantedCount = { grantedCount = it }
                    )
                    // The rail stays when a module opens one of its full screens: on a TV it
                    // is the way to the other tabs, and it covers nothing of the module's.
                    2 -> ModulesScreen(
                        bottomPadding = 0.dp,
                        active = true,
                        onFullscreenChange = {}
                    )
                    3 -> LabsScreen(bottomPadding = 0.dp, onOpenDetail = onOpenDetail)
                    4 -> SettingsScreen(
                        bottomPadding = 0.dp,
                        onOpenDetail = onOpenDetail,
                        onRunSetup = onRunSetup
                    )
                }
                }
            }
        }
    }
}

/**
 * The detail screen the TV tabs last opened, until the tabs are back and the item that opened it
 * has had its chance to take the focus again.
 */
class TelevisionReturn {
    var detail: Detail? = null
}

private val LocalTelevisionReturn = staticCompositionLocalOf<TelevisionReturn?> { null }

/**
 * On a TV, the focus comes back to this item when the detail screen it opened closes.
 *
 * A detail screen takes the whole window, so the tab it was opened from leaves the composition
 * and is built again on the way back. The page's first item taking the focus then is better than
 * nothing taking it, but it is not where anyone was: back from Log landed on Activities Launcher,
 * a row and four tiles away. Put this on the item that opens [detail], before its clickable.
 * Off a TV it is nothing.
 */
@Composable
fun Modifier.televisionReturnFocus(detail: Detail): Modifier {
    val target = LocalTelevisionReturn.current ?: return this
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // A frame for the page to be laid out, so the item is in place to be focused.
        withFrameNanos {}
        if (target.detail == detail) {
            target.detail = null
            requester.requestFocus()
        }
    }
    return focusRequester(requester)
}

private val FocusDirection.isVertical: Boolean
    get() = this == FocusDirection.Up || this == FocusDirection.Down
