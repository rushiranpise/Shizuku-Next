package moe.shizuku.manager.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.Hiding
import moe.shizuku.manager.ui.component.AppIcon
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.SegmentedCard

/**
 * One app, its grace in minutes, and the label and icon to tell it apart.
 */
private data class GraceRow(
    val packageName: String,
    val label: String,
    val minutes: Int
)

/**
 * A minute each, per app, for how long the settings stay hidden after the app leaves the front.
 *
 * The list is every app named on any hiding list, because the grace only means anything for an app
 * whose settings are being hidden in the first place. Zero is the old behaviour - restore the moment
 * the app is no longer in front - and is the default, so this screen changes nothing until a number
 * is put against an app by hand.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GraceScreen(
    bottomPadding: Dp,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var rows by remember { mutableStateOf<List<GraceRow>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(refresh) {
        rows = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            Hiding.appsOnAnyList()
                .map { pkg ->
                    val label = runCatching {
                        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
                    GraceRow(pkg, label, Hiding.graceMinutesFor(pkg))
                }
                .sortedBy { it.label.lowercase() }
        }
    }

    // Move one app's grace, show it at once, and write it off the main thread. The read on the next
    // pass is what settles it; a tap that outran a write still lands on the stored number.
    fun setMinutes(packageName: String, minutes: Int) {
        val clamped = minutes.coerceIn(0, Hiding.GRACE_MINUTES_MAX)
        rows = rows.map { if (it.packageName == packageName) it.copy(minutes = clamped) else it }
        scope.launch {
            withContext(Dispatchers.IO) { Hiding.setGraceMinutesFor(packageName, clamped) }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.hiding_grace_screen_title)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            }
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 4.dp,
                    end = 16.dp,
                    bottom = bottomPadding
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Text(
                        text = stringResource(R.string.hiding_grace_screen_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                    )
                }

                if (rows.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.hiding_grace_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 24.dp)
                        )
                    }
                }

                items(rows, key = { it.packageName }) { row ->
                    SegmentedCard {
                        ListItem(
                            leadingContent = { AppIcon(row.packageName) },
                            headlineContent = { Text(row.label) },
                            supportingContent = {
                                Text(
                                    text = if (row.minutes <= 0) {
                                        stringResource(R.string.hiding_grace_off)
                                    } else {
                                        stringResource(R.string.hiding_grace_minutes, row.minutes)
                                    }
                                )
                            },
                            trailingContent = {
                                MinuteStepper(
                                    minutes = row.minutes,
                                    onChange = { setMinutes(row.packageName, it) }
                                )
                            }
                        )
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
}

/**
 * Minus, the number, plus - clamped at both ends so the buttons dim where they would do nothing.
 */
@Composable
private fun MinuteStepper(
    minutes: Int,
    onChange: (Int) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = { onChange(minutes - 1) },
            enabled = minutes > 0
        ) {
            Icon(
                Icons.Filled.Remove,
                contentDescription = stringResource(R.string.hiding_grace_decrease)
            )
        }
        Text(
            text = if (minutes <= 0) {
                stringResource(R.string.hiding_grace_off)
            } else {
                stringResource(R.string.hiding_grace_minutes, minutes)
            },
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 44.dp)
        )
        IconButton(
            onClick = { onChange(minutes + 1) },
            enabled = minutes < Hiding.GRACE_MINUTES_MAX
        ) {
            Icon(
                Icons.Filled.Add,
                contentDescription = stringResource(R.string.hiding_grace_increase)
            )
        }
    }
}
