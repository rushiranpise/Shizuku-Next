@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.component

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.lerp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.ui.theme.LocalTelevision
import moe.shizuku.manager.ui.theme.LocalWatch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * The top app bar for the app's screens.
 *
 * On a phone or tablet it is Material's medium flexible bar: it opens tall, with the title below
 * the action row, and folds down to the normal bar height once the page scrolls. A watch or
 * television keeps the small bar: the round watch screen is too short for the tall one, and the
 * television layout is built around the compact row.
 *
 * Material's own flexible bar draws a small title in the top row and a large one in the bottom
 * row, each fading through the other while the bar folds. When the fold stops half way, both are
 * on screen and the same name reads twice. Here one title moves and changes size with the fold
 * instead, so only one copy is ever drawn. Its sizes, insets and timings follow Material's medium
 * flexible bar.
 *
 * The Apps, Modules, Find modules and Labs screens keep the small bar on purpose, as do the
 * detail screens opened from them: their titles do not fold on scroll. The module web view keeps
 * the small bar as well: its WebView scrolls itself, not the Compose page, so a flexible bar
 * there would never fold.
 *
 * A screen asks [rememberExpressiveTopAppBarFlexible] once, passes the answer to both
 * [ExpressiveTopAppBar] and [expressiveTopAppBarScroll], and so keeps the bar and its scroll
 * connection in step when the bar changes kind.
 */

/** Insets of the flexible bar's top row, matching Material's medium flexible bar. */
private val TopAppBarRowPadding = 4.dp

/** Where the title starts when the bar is open, and the smaller inset before the nav icon. */
private val TopAppBarTitleStart = 16.dp
private val TopAppBarTitleInset = 12.dp

/** Gap the open title keeps from the end edge, and the gap between title and actions folded. */
private val TopAppBarTitleEnd = 8.dp
private val TopAppBarTitleGap = 4.dp

/**
 * Whether the screen's top app bar is the flexible kind here.
 *
 * False on a watch or television. A screen that keeps the small bar passes flexible = false to
 * [ExpressiveTopAppBar] instead of asking for the flexible kind.
 */
@Composable
fun rememberExpressiveTopAppBarFlexible(): Boolean =
    !LocalWatch.current && !LocalTelevision.current

/**
 * Remembers the scroll behavior that folds a flexible top app bar.
 *
 * Exit-until-collapsed is the behavior Material builds the flexible bar for: the bar follows the
 * page down to its collapsed height and opens again when the page is back at the top.
 */
@Composable
fun rememberExpressiveTopAppBarScrollBehavior(): TopAppBarScrollBehavior =
    TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

/** Attaches the flexible bar's scroll connection to the page, only when the bar is flexible. */
fun Modifier.expressiveTopAppBarScroll(
    scrollBehavior: TopAppBarScrollBehavior,
    flexible: Boolean
): Modifier =
    if (flexible) nestedScroll(scrollBehavior.nestedScrollConnection) else this

/** The app's top app bar: the medium flexible bar when [flexible] is true, else the small bar. */
@Composable
fun ExpressiveTopAppBar(
    title: @Composable () -> Unit,
    flexible: Boolean,
    modifier: Modifier = Modifier,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors()
) {
    if (!flexible || scrollBehavior == null) {
        TopAppBar(
            title = title,
            modifier = modifier,
            navigationIcon = navigationIcon,
            actions = actions,
            windowInsets = windowInsets,
            colors = colors
        )
    } else {
        FlexibleTopAppBar(
            title = title,
            modifier = modifier,
            scrollBehavior = scrollBehavior,
            navigationIcon = navigationIcon,
            actions = actions,
            windowInsets = windowInsets,
            colors = colors
        )
    }
}

/**
 * The medium flexible bar with a single title.
 *
 * The top row (navigation icon, actions) keeps its place while the bar folds. The title sits
 * under it when the bar is tall and moves toward the top row while its text style goes from the
 * large headline to the small title, so the two never share the screen.
 */
@Composable
private fun FlexibleTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier,
    scrollBehavior: TopAppBarScrollBehavior,
    navigationIcon: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    windowInsets: WindowInsets,
    colors: TopAppBarColors
) {
    val state = scrollBehavior.state
    val collapsedHeight = TopAppBarDefaults.MediumAppBarCollapsedHeight
    val expandedHeight = TopAppBarDefaults.MediumFlexibleAppBarWithoutSubtitleExpandedHeight
    val density = LocalDensity.current
    SideEffect {
        state.heightOffsetLimit =
            -with(density) { (expandedHeight - collapsedHeight).roundToPx() }.toFloat()
    }

    val dragState = rememberDraggableState { delta -> state.heightOffset += delta }
    val dragModifier = Modifier.draggable(
        orientation = Orientation.Vertical,
        state = dragState,
        onDragStopped = { velocity ->
            settleFlexibleTopBar(state, scrollBehavior, velocity)
        }
    )

    Layout(
        modifier = modifier
            .then(dragModifier)
            .clipToBounds()
            .drawBehind {
                val fraction = state.collapsedFraction.coerceIn(0f, 1f)
                val containerColor = lerp(
                    colors.containerColor,
                    colors.scrolledContainerColor,
                    FastOutLinearInEasing.transform(fraction)
                )
                if (containerColor != Color.Unspecified) {
                    drawRect(containerColor)
                }
            }
            .semantics { isTraversalGroup = true }
            .pointerInput(Unit) {}
            .consumeWindowInsets(windowInsets),
        content = {
            // Composed in reading order: leading icon, title, actions. The layout measures them
            // by these slots, whatever order it needs.
            CompositionLocalProvider(
                LocalContentColor provides colors.navigationIconContentColor
            ) {
                Box(Modifier.padding(start = TopAppBarRowPadding)) {
                    navigationIcon()
                }
            }
            Box {
                FlexibleTopAppBarTitle(
                    title = title,
                    state = state,
                    contentColor = colors.titleContentColor
                )
            }
            CompositionLocalProvider(
                LocalContentColor provides colors.actionIconContentColor
            ) {
                Row(
                    modifier = Modifier.padding(end = TopAppBarRowPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions
                )
            }
        }
    ) { measurables, constraints ->
        val topInset = windowInsets.getTop(this)
        val leftInset = windowInsets.getLeft(this, layoutDirection)
        val rightInset = windowInsets.getRight(this, layoutDirection)
        val startInset = if (layoutDirection == LayoutDirection.Ltr) leftInset else rightInset
        val endInset = if (layoutDirection == LayoutDirection.Ltr) rightInset else leftInset
        val expandedPx = expandedHeight.roundToPx()
        val collapsedPx = collapsedHeight.roundToPx()
        val fullHeight = topInset + expandedPx
        val currentHeight =
            (fullHeight + state.heightOffset).roundToInt().coerceIn(0, fullHeight)
        val width = constraints.maxWidth
        val contentWidth = (width - leftInset - rightInset).coerceAtLeast(0)

        val rowPadding = TopAppBarRowPadding.roundToPx()
        val navigation = measurables[0].measure(Constraints(maxWidth = contentWidth))
        val actionRow = measurables[2].measure(Constraints(maxWidth = contentWidth))

        val fraction = state.collapsedFraction.coerceIn(0f, 1f)
        val titleStart = TopAppBarTitleStart.roundToPx()
        val collapsedTitleX = max(TopAppBarTitleInset.roundToPx(), navigation.width) + rowPadding
        val titleX = titleStart + (collapsedTitleX - titleStart) * fraction
        val expandedTitleMax =
            (contentWidth - titleStart - TopAppBarTitleEnd.roundToPx()).coerceAtLeast(0)
        val collapsedTitleMax =
            (contentWidth - collapsedTitleX - actionRow.width - TopAppBarTitleGap.roundToPx())
                .coerceAtLeast(0)
        val titleMax =
            (expandedTitleMax + (collapsedTitleMax - expandedTitleMax) * fraction)
                .roundToInt()
                .coerceAtLeast(0)
        val title = measurables[1].measure(
            Constraints(maxWidth = titleMax, maxHeight = Constraints.Infinity)
        )

        val collapsedTitleY = ((collapsedPx - title.height) / 2f).coerceAtLeast(0f)
        val titleY = collapsedPx + (collapsedTitleY - collapsedPx) * fraction

        layout(width, currentHeight.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            navigation.placeRelative(
                startInset,
                topInset + (collapsedPx - navigation.height) / 2
            )
            title.placeRelative(
                (startInset + titleX).roundToInt(),
                (topInset + titleY).roundToInt()
            )
            actionRow.placeRelative(
                width - endInset - actionRow.width,
                topInset + (collapsedPx - actionRow.height) / 2
            )
        }
    }
}

/**
 * The one title of the flexible bar. Its text style blends from the small title (folded) to the
 * large headline (open) with the fold, and the bar places it between the two rows.
 */
@Composable
private fun FlexibleTopAppBarTitle(
    title: @Composable () -> Unit,
    state: TopAppBarState,
    contentColor: Color
) {
    val fraction = state.collapsedFraction.coerceIn(0f, 1f)
    val typography = MaterialTheme.typography
    val titleStyle = lerp(typography.titleLarge, typography.headlineMedium, 1f - fraction)
    CompositionLocalProvider(
        LocalContentColor provides contentColor,
        LocalTextStyle provides LocalTextStyle.current.merge(titleStyle),
        content = title
    )
}

/**
 * Settles the bar after a drag on the bar itself, the way Material settles it: the fling decays
 * with the scroll behavior's fling spec, then the bar snaps to the nearer end.
 */
private suspend fun settleFlexibleTopBar(
    state: TopAppBarState,
    scrollBehavior: TopAppBarScrollBehavior,
    velocity: Float
) {
    if (state.collapsedFraction <= 0.01f || state.collapsedFraction >= 0.99f) return
    var remainingVelocity = velocity
    scrollBehavior.flingAnimationSpec?.let { fling ->
        if (abs(remainingVelocity) > 1f) {
            var lastValue = 0f
            AnimationState(
                initialValue = 0f,
                initialVelocity = remainingVelocity
            ).animateDecay(fling) {
                val delta = value - lastValue
                val before = state.heightOffset
                state.heightOffset = before + delta
                val consumed = abs(before - state.heightOffset)
                lastValue = value
                remainingVelocity = this.velocity
                if (abs(delta - consumed) > 0.5f) cancelAnimation()
            }
        }
    }
    val snap = scrollBehavior.snapAnimationSpec ?: return
    val fraction = state.collapsedFraction
    if (fraction <= 0.01f || fraction >= 0.99f) return
    val target = if (fraction < 0.5f) 0f else state.heightOffsetLimit
    animate(
        initialValue = state.heightOffset,
        targetValue = target,
        animationSpec = snap
    ) { value, _ ->
        state.heightOffset = value
    }
}
