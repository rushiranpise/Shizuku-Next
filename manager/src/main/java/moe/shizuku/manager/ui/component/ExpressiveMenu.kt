package moe.shizuku.manager.ui.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CheckableDropdownMenuItem
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.SelectableMenuItemColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/*
 * Material 3 Expressive menus.
 *
 * An Expressive menu is a rounded group whose items have rounded outer corners on the first and
 * last item and square sides where they meet. The menu sits in [DropdownMenuPopup], its items in
 * [DropdownMenuGroup]. The item wrappers below take the item's place in its group ([index] of
 * [count]) and pick the matching shape, so the call sites keep the same parameters they had with
 * the standard menu.
 *
 * The group scrolls: [DropdownMenuPopup] and [DropdownMenuGroup] do not scroll their own content,
 * and a watch menu with eight entries does not fit its screen. The height cap keeps the popup
 * inside the screen margins; a short menu takes only the height it needs.
 */

/** The corner shape of a plain menu item at [index] in a group of [count]. */
@Composable
private fun menuItemShape(index: Int, count: Int): Shape = when {
    count <= 1 -> MenuDefaults.standaloneItemShape
    index == 0 -> MenuDefaults.leadingItemShape
    index == count - 1 -> MenuDefaults.trailingItemShape
    else -> MenuDefaults.middleItemShape
}

/** A Material 3 Expressive menu: a popup with one rounded group of items. */
@Composable
fun ExpressiveDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp.dp - 96.dp).coerceAtLeast(120.dp)
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier
    ) {
        DropdownMenuGroup(
            shapes = MenuDefaults.groupShape(0, 1),
            modifier = Modifier
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState()),
            interactionSource = remember { MutableInteractionSource() }
        ) {
            content()
        }
    }
}

/** An action in an [ExpressiveDropdownMenu]. */
@Composable
fun ExpressiveDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: MenuItemColors = MenuDefaults.itemColors()
) {
    DropdownMenuItem(
        onClick = onClick,
        text = text,
        shape = menuItemShape(index, count),
        modifier = modifier,
        leadingIcon = leadingIcon,
        trailingContent = trailingIcon,
        supportingText = supportingText,
        enabled = enabled,
        colors = colors
    )
}

/**
 * The colours of a selectable or checkable menu item.
 *
 * Material's default paints the picked item with the tertiary container, a different hue from
 * the accent the rest of the app marks a chosen thing with. The selected roles come from the
 * secondary container every chip, choice row and selected list row uses, so a picked menu item
 * reads as the same choice as the rest of the app.
 */
@Composable
private fun selectedMenuItemColors(): SelectableMenuItemColors {
    val scheme = MaterialTheme.colorScheme
    return MenuDefaults.selectableItemColors().copy(
        selectedContainerColor = scheme.secondaryContainer,
        selectedTextColor = scheme.onSecondaryContainer,
        selectedLeadingIconColor = scheme.onSecondaryContainer,
        selectedTrailingContentColor = scheme.onSecondaryContainer
    )
}

/** A single-choice item in an [ExpressiveDropdownMenu]. Its selected state picks the highlighted style. */
@Composable
fun ExpressiveSelectableMenuItem(
    selected: Boolean,
    onClick: () -> Unit,
    text: @Composable () -> Unit,
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: SelectableMenuItemColors = selectedMenuItemColors()
) {
    SelectableDropdownMenuItem(
        selected = selected,
        onClick = onClick,
        text = text,
        shapes = MenuDefaults.itemShape(index, count),
        modifier = modifier,
        leadingIcon = leadingIcon,
        trailingContent = trailingContent,
        supportingText = supportingText,
        enabled = enabled,
        colors = colors
    )
}

/** An on/off item in an [ExpressiveDropdownMenu]. Its checked state picks the highlighted style. */
@Composable
fun ExpressiveCheckableMenuItem(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    text: @Composable () -> Unit,
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    checkedLeadingIcon: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: SelectableMenuItemColors = selectedMenuItemColors()
) {
    CheckableDropdownMenuItem(
        checked = checked,
        onCheckedChange = onCheckedChange,
        text = text,
        shapes = MenuDefaults.itemShape(index, count),
        modifier = modifier,
        leadingIcon = leadingIcon,
        checkedLeadingIcon = checkedLeadingIcon,
        trailingContent = trailingContent,
        supportingText = supportingText,
        enabled = enabled,
        colors = colors
    )
}
