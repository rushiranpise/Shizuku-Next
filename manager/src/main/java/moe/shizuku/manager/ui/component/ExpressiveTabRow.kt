@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package moe.shizuku.manager.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/*
 * The tab row used by the screens that have tabs.
 *
 * It keeps Material's primary tab row as it is - fixed, equal-width tabs that do not scroll - and
 * draws an Expressive pill behind the selected tab instead of the underline. The pill uses the
 * same secondary container fill as the floating tab bar, and slides between tabs with the same
 * spring. It is drawn behind the row rather than in the indicator slot, because Material places
 * the indicator above the tabs where a pill that tall would cover the labels.
 */

/** Gap between the pill and the edges of its tab slot. */
private val PillInset = 8.dp

/** Height of the pill inside the 48dp tab row. */
private val PillHeight = 40.dp

@Composable
fun ExpressiveTabRow(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val pillPosition = remember { Animatable(selectedIndex.toFloat()) }
    LaunchedEffect(selectedIndex) {
        pillPosition.animateTo(
            targetValue = selectedIndex.toFloat(),
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessLow
            )
        )
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surface)
            .drawBehind {
                if (labels.isEmpty()) return@drawBehind
                val inset = PillInset.toPx()
                val slot = size.width / labels.size
                val pillWidth = (slot - inset * 2).coerceAtLeast(0f)
                val pillHeight = PillHeight.toPx().coerceAtMost(size.height)
                if (pillWidth <= 0f || pillHeight <= 0f) return@drawBehind
                val position = pillPosition.value.coerceIn(0f, labels.lastIndex.toFloat())
                val visualIndex = if (layoutDirection == LayoutDirection.Ltr) {
                    position
                } else {
                    labels.lastIndex - position
                }
                val left = slot * visualIndex + (slot - pillWidth) / 2f
                drawRoundRect(
                    color = colors.secondaryContainer,
                    topLeft = Offset(left, (size.height - pillHeight) / 2f),
                    size = Size(pillWidth, pillHeight),
                    cornerRadius = CornerRadius(pillHeight / 2f)
                )
            }
    ) {
        PrimaryTabRow(
            selectedTabIndex = selectedIndex,
            containerColor = Color.Transparent,
            contentColor = colors.onSurfaceVariant,
            indicator = {},
            divider = {}
        ) {
            labels.forEachIndexed { index, label ->
                Tab(
                    selected = index == selectedIndex,
                    onClick = { onSelect(index) },
                    text = { Text(label) },
                    selectedContentColor = colors.onSecondaryContainer,
                    unselectedContentColor = colors.onSurfaceVariant
                )
            }
        }
    }
}
