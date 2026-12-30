@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.component

import android.os.Build
import android.view.Gravity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import moe.shizuku.manager.R
import moe.shizuku.manager.ui.theme.LocalWatch

/**
 * A permission decision dialog that the user has to answer: it cannot be dismissed by a tap
 * outside or by Back, so the caller always gets an explicit allow or deny.
 */
@Composable
fun PermissionDialog(
    title: String,
    message: String? = null,
    showIcon: Boolean = false,
    filterTouchesWhenObscured: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    // The dialog opens its own window, whose Compose view resets LocalDensity to the raw
    // display density. Carry the theme's density (scaled down on a watch) into the dialog so
    // its controls match the rest of the screen and fit the round display.
    val dialogDensity = LocalDensity.current
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        CompositionLocalProvider(LocalDensity provides dialogDensity) {
            val view = LocalView.current
            val watch = LocalWatch.current
            LaunchedEffect(view, filterTouchesWhenObscured, watch) {
                val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
                // Ignore taps that pass through another app's overlay (tapjacking). Only where the
                // system does not block those itself (Android 11 and older).
                if (filterTouchesWhenObscured && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    window.decorView.filterTouchesWhenObscured = true
                }
                if (watch) {
                    // A square panel inside the round display, the same inset the context dialogs
                    // use, so the title and the buttons are never cut off by the bezel.
                    val metrics = view.context.resources.displayMetrics
                    val side = (minOf(metrics.widthPixels, metrics.heightPixels) -
                        48 * metrics.density).toInt()
                    window.setGravity(Gravity.CENTER)
                    window.setLayout(side, side)
                }
            }
            if (watch) {
                // A phone dialog measures its height from the content, and three full-width buttons
                // under a long title push the choices off the watch screen. The title area takes the
                // height that is left and scrolls; the buttons stay visible at the bottom.
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (showIcon) {
                                Icon(
                                    painterResource(R.drawable.ic_system_icon),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(Modifier.height(4.dp))
                            }
                            Text(
                                title,
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center
                            )
                            if (message != null) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            content = content
                        )
                    }
                }
                return@CompositionLocalProvider
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (showIcon) {
                            Icon(
                                painterResource(R.drawable.ic_system_icon),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        Text(
                            title,
                            style = MaterialTheme.typography.titleLarge,
                            textAlign = TextAlign.Center
                        )
                        if (message != null) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                        Spacer(Modifier.height(20.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            content = content
                        )
                    }
                }
            }
        }
    }
}
