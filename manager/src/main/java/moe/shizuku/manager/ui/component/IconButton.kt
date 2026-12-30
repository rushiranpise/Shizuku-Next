@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.IconButton as MaterialIconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/*
 * The icon button this app uses everywhere.
 *
 * Material's plain icon button keeps its round outline while it is pressed. The shapes overload
 * morphs it into a rounded square under the finger, and this wrapper is the one place that
 * chooses that overload so every call site gets the same press feedback without passing
 * `shapes` each time. The arguments are the same as `androidx.compose.material3.IconButton`.
 */

/** The app's expressive icon button: a circle at rest and a rounded square while pressed. */
@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    interactionSource: MutableInteractionSource? = null,
    content: @Composable () -> Unit
) {
    MaterialIconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        interactionSource = interactionSource,
        content = content
    )
}
