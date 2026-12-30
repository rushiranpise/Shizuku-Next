@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shizuku.manager.ui.component

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.ui.theme.LocalWatch
import moe.shizuku.manager.ui.theme.ShizukuTheme
import moe.shizuku.manager.utils.EnvironmentUtils

/** One button of a dialog shown by [showComposeDialog]. */
class DialogAction(val label: String, val onClick: () -> Unit)

/**
 * Shows a Compose dialog from plain Context code, such as a pairing helper.
 *
 * The screen's Compose tree is not involved: the dialog holds its own ComposeView and borrows
 * the activity's lifecycle owners, so the expressive theme, the motion scheme and the watch
 * scaling apply to it exactly as they do to a screen. The panel is a rounded Material surface
 * on a phone and a square panel on a watch.
 */
fun Context.showComposeDialog(
    title: String,
    message: String,
    positive: DialogAction,
    negative: DialogAction? = null,
    neutral: DialogAction? = null,
    monospace: String? = null
): Boolean {
    val activity = findComponentActivity() ?: return false
    // A ComponentDialog installs the lifecycle and saved-state owners on its decor view, so
    // the ComposeView inside it finds everything Compose needs without extra wiring.
    val dialog = ComponentDialog(activity)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.setCanceledOnTouchOutside(false)

    fun wrapped(action: DialogAction?) = action?.let {
        DialogAction(it.label) {
            dialog.dismiss()
            it.onClick()
        }
    }

    val composeView = ComposeView(activity).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
        setContent {
            ShizukuTheme {
                ContextDialogPanel(
                    title = title,
                    message = message,
                    monospace = monospace,
                    positive = wrapped(positive)!!,
                    negative = wrapped(negative),
                    neutral = wrapped(neutral)
                )
            }
        }
    }
    dialog.setContentView(composeView)
    if (!runCatching { dialog.show() }.isSuccess) return false

    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (EnvironmentUtils.isWatch()) {
            val metrics = resources.displayMetrics
            val side = (minOf(metrics.widthPixels, metrics.heightPixels) - 48 * metrics.density).toInt()
            setGravity(Gravity.CENTER)
            setLayout(side, side)
        } else {
            setDimAmount(0.32f)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }
    return true
}

private fun Context.findComponentActivity(): ComponentActivity? {
    var context: Context = this
    while (context is ContextWrapper) {
        if (context is ComponentActivity) return context
        context = context.baseContext
    }
    return context as? ComponentActivity
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContextDialogPanel(
    title: String,
    message: String,
    monospace: String?,
    positive: DialogAction,
    negative: DialogAction?,
    neutral: DialogAction?
) {
    val watch = LocalWatch.current
    val body = remember(message, monospace) {
        buildAnnotatedString {
            val start = monospace?.let { message.indexOf(it) } ?: -1
            if (monospace != null && start >= 0) {
                append(message.substring(0, start))
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(monospace) }
                append(message.substring(start + monospace.length))
            } else {
                append(message)
            }
        }
    }

    if (watch) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = MaterialTheme.shapes.largeIncreased,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PillButton(onClick = positive.onClick, modifier = Modifier.fillMaxWidth()) {
                        Text(positive.label)
                    }
                    neutral?.let {
                        PillButtonQuiet(onClick = it.onClick, modifier = Modifier.fillMaxWidth()) {
                            Text(it.label)
                        }
                    }
                    negative?.let {
                        PillButtonQuiet(onClick = it.onClick, modifier = Modifier.fillMaxWidth()) {
                            Text(it.label)
                        }
                    }
                }
            }
        }
        return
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
            Column(modifier = Modifier.padding(24.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(24.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    negative?.let {
                        PillButtonQuiet(onClick = it.onClick) { Text(it.label) }
                    }
                    neutral?.let {
                        PillButtonQuiet(onClick = it.onClick) { Text(it.label) }
                    }
                    PillButton(onClick = positive.onClick) { Text(positive.label) }
                }
            }
        }
    }
}
