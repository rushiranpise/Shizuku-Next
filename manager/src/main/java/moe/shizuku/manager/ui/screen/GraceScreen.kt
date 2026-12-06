package moe.shizuku.manager.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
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

/** The app a dialog or menu is open for, and - for the custom dialog - what has been typed so far. */
private data class CustomTarget(val packageName: String, val text: String)

/**
 * A grace each, per app, for how long the settings stay hidden after the app leaves the front.
 *
 * The list is every app named on any hiding list, because the grace only means anything for an app
 * whose settings are being hidden in the first place. Off is the old behaviour - restore the moment
 * the app is no longer in front - and is the default, so this screen changes nothing until a grace
 * is put against an app by hand.
 *
 * Each app's control is a small picker: Off, 5 min, 10 min, the last custom value the user typed
 * (shown only once there is one), and Custom, which asks for any number of minutes. A one-off value
 * is remembered as "last used" so it need not be retyped for the next app.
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
    var lastCustom by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }

    // Which app's drop-down is open, and which app's custom dialog is open with its typed text.
    var menuFor by remember { mutableStateOf<String?>(null) }
    var customFor by remember { mutableStateOf<CustomTarget?>(null) }

    LaunchedEffect(refresh) {
        val loaded = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val last = Hiding.lastCustomGraceMinutes()
            val list = Hiding.appsOnAnyList()
                .map { pkg ->
                    val label = runCatching {
                        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
                    GraceRow(pkg, label, Hiding.graceMinutesFor(pkg))
                }
                .sortedBy { it.label.lowercase() }
            last to list
        }
        lastCustom = loaded.first
        rows = loaded.second
    }

    // Set one app's grace, show it at once, and write it off the main thread. The read on the next
    // pass is what settles it; a tap that outran a write still lands on the stored number.
    fun setMinutes(packageName: String, minutes: Int) {
        val clamped = minutes.coerceIn(0, Hiding.GRACE_MINUTES_MAX)
        rows = rows.map { if (it.packageName == packageName) it.copy(minutes = clamped) else it }
        scope.launch {
            withContext(Dispatchers.IO) { Hiding.setGraceMinutesFor(packageName, clamped) }
        }
    }

    // A value the user typed by hand: store it, keep it as "last used", and offer it again at once.
    fun setCustom(packageName: String, minutes: Int) {
        val clamped = minutes.coerceIn(1, Hiding.GRACE_MINUTES_MAX)
        setMinutes(packageName, clamped)
        scope.launch {
            withContext(Dispatchers.IO) { Hiding.setLastCustomGraceMinutes(clamped) }
        }
        lastCustom = Hiding.run { if (clamped in GRACE_PRESETS) 0 else clamped }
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
                                Text(text = graceLabel(row.minutes))
                            },
                            trailingContent = {
                                GracePicker(
                                    minutes = row.minutes,
                                    lastCustom = lastCustom,
                                    expanded = menuFor == row.packageName,
                                    onExpand = { menuFor = row.packageName },
                                    onDismiss = { if (menuFor == row.packageName) menuFor = null },
                                    onPick = { picked ->
                                        menuFor = null
                                        setMinutes(row.packageName, picked)
                                    },
                                    onCustom = {
                                        menuFor = null
                                        val start = row.minutes.takeIf { it > 0 }?.toString().orEmpty()
                                        customFor = CustomTarget(row.packageName, start)
                                    }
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

    customFor?.let { target ->
        CustomGraceDialog(
            target = target,
            onTextChange = { customFor = target.copy(text = it) },
            onDismiss = { customFor = null },
            onConfirm = { minutes ->
                customFor = null
                setCustom(target.packageName, minutes)
            }
        )
    }
}

/** "Off", or the minutes with their unit - the one wording used on the row and in the menu. */
@Composable
private fun graceLabel(minutes: Int): String =
    if (minutes <= 0) {
        stringResource(R.string.hiding_grace_off)
    } else {
        stringResource(R.string.hiding_grace_minutes, minutes)
    }

/**
 * The per-app value, tapped to open a drop-down of Off, the two presets, the last custom value
 * (only once there is one and it is not already a preset), and Custom.
 */
@Composable
private fun GracePicker(
    minutes: Int,
    lastCustom: Int,
    expanded: Boolean,
    onExpand: () -> Unit,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit,
    onCustom: () -> Unit
) {
    Box {
        TextButton(onClick = onExpand) {
            Text(graceLabel(minutes))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
            GraceMenuItem(
                text = stringResource(R.string.hiding_grace_off),
                selected = minutes <= 0,
                onClick = { onPick(0) }
            )
            Hiding.GRACE_PRESETS.forEach { preset ->
                GraceMenuItem(
                    text = stringResource(R.string.hiding_grace_minutes, preset),
                    selected = minutes == preset,
                    onClick = { onPick(preset) }
                )
            }
            if (lastCustom > 0) {
                GraceMenuItem(
                    text = stringResource(R.string.hiding_grace_last_used, lastCustom),
                    selected = minutes == lastCustom,
                    onClick = { onPick(lastCustom) }
                )
            }
            GraceMenuItem(
                text = stringResource(R.string.hiding_grace_custom),
                // Highlighted when the value is one the user typed rather than any offered choice.
                selected = minutes > 0 && minutes != lastCustom && minutes !in Hiding.GRACE_PRESETS,
                onClick = onCustom
            )
        }
    }
}

@Composable
private fun GraceMenuItem(text: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        onClick = onClick,
        trailingIcon = if (selected) {
            { Icon(Icons.Filled.Check, contentDescription = null) }
        } else {
            null
        }
    )
}

/** Asks for any number of minutes, 1..max; empty or out of range leaves the confirm disabled. */
@Composable
private fun CustomGraceDialog(
    target: CustomTarget,
    onTextChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val parsed = target.text.trim().toIntOrNull()
    val valid = parsed != null && parsed in 1..Hiding.GRACE_MINUTES_MAX

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hiding_grace_custom_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(
                        R.string.hiding_grace_custom_message,
                        Hiding.GRACE_MINUTES_MAX
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = target.text,
                    onValueChange = { input -> onTextChange(input.filter { it.isDigit() }.take(2)) },
                    singleLine = true,
                    isError = target.text.isNotEmpty() && !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    suffix = { Text(stringResource(R.string.hiding_grace_custom_suffix)) },
                    modifier = Modifier.padding(top = 12.dp)
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (valid && parsed != null) onConfirm(parsed) },
                enabled = valid
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}
