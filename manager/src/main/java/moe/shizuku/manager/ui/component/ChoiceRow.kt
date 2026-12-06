package moe.shizuku.manager.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private val RowHorizontalPadding = 12.dp
private val RowVerticalPadding = 10.dp
private val LeadingSlotSize = 24.dp
private val LabelSpacing = 12.dp

/**
 * One row of a single-choice list: a radio, what the choice is, and - when it is the one in force -
 * the tinted container that says so.
 *
 * All three parts are on purpose. A radio on its own is a small mark to find on a long list, and it
 * says the state to a screen reader without saying it at a glance; the tint is what the eye finds
 * first. A tick used to stand in for the radio on some of these lists, which shifted every label
 * along by its own width and read as a set rather than as a choice.
 *
 * Every dialog in the app that offers a set of mutually exclusive options draws them with this row,
 * so picking a default start method, a theme, an app op or the app hiding is run as all look like
 * the same question being asked.
 *
 * [leading] is for the lists whose options are apps rather than words, where the icon is what makes
 * a row findable; it sits after the radio so the radios line up down the list whichever way the
 * icons fall.
 *
 * [enabled] false keeps a stored choice visible without offering it again. The start method list
 * uses it when the saved Root choice cannot run, so the dialog still shows what is in force.
 */
@Composable
fun ChoiceRow(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    supporting: String? = null,
    leading: (@Composable () -> Unit)? = null,
    enabled: Boolean = true
) {
    val alpha = if (enabled) 1f else 0.38f
    val content = (if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }).copy(alpha = alpha)
    val container = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = alpha)
    } else {
        Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Clipped before the click and painted after it, so the ripple is inside the rounded
            // container rather than a rectangle behind it.
            .clip(MaterialTheme.shapes.small)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick
            )
            .background(container)
            .padding(horizontal = RowHorizontalPadding, vertical = RowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(LeadingSlotSize),
            contentAlignment = Alignment.Center
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
        }
        Spacer(modifier = Modifier.width(LabelSpacing))
        if (leading != null) {
            leading()
            Spacer(modifier = Modifier.width(LabelSpacing))
        }
        Column {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = content
            )
            if (supporting != null) {
                Text(
                    supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = content
                )
            }
        }
    }
}

/**
 * A button-shaped row that shares the label and leading-slot geometry of [ChoiceRow].
 *
 * The icon and the radio occupy the same slot so the labels line up. Activating the row opens
 * another surface, so it has button semantics.
 */
@Composable
fun ChoiceActionRow(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = RowHorizontalPadding, vertical = RowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(LeadingSlotSize),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(LeadingSlotSize)
            )
        }
        Spacer(modifier = Modifier.width(LabelSpacing))
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null
        )
    }
}
