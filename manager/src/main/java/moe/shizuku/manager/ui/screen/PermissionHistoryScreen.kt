package moe.shizuku.manager.ui.screen

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.authorization.PermissionAction
import moe.shizuku.manager.authorization.PermissionEvent
import moe.shizuku.manager.authorization.PermissionHistoryLog
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.CenteredMessage
import moe.shizuku.manager.ui.component.SegmentedCard
import moe.shizuku.manager.ui.component.SegmentedColumn
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.component.otherUserId
import moe.shizuku.manager.utils.UserHandleCompat

/**
 * Which apps were let into Shizuku, which were turned away and which had access taken back, and
 * when, newest first.
 *
 * It is a record and nothing more: it is written after the person decides, read only here, and
 * nothing in the app consults it to allow or refuse access. It lives in the app's private
 * storage, is not backed up, and holds only package names, user ids and times.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionHistoryScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    var events by remember { mutableStateOf<List<PermissionEvent>?>(null) }
    var labels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var version by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val myUserId = remember { UserHandleCompat.myUserId() }

    // A decision can be made while this screen is out of sight, in the request dialog or after
    // switching to another app, so the list is read again each time the screen comes back. The
    // first resume is also what loads it the first time.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { version++ }

    LaunchedEffect(version) {
        // Labels are looked up on IO, but both values are published back on the effect's own
        // context, so a reload that was cancelled by a newer one cannot put old rows back.
        val (read, loadedLabels) = withContext(Dispatchers.IO) {
            val read = PermissionHistoryLog.read()
            val pm = context.packageManager
            // An app that has since been uninstalled keeps its line, under its package name.
            val loadedLabels = read.map { it.packageName }.distinct().associateWith { name ->
                runCatching {
                    pm.getApplicationLabel(pm.getApplicationInfo(name, 0)).toString()
                }.getOrElse { name }
            }
            read to loadedLabels
        }
        labels = loadedLabels
        events = read
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.tab_permission_history)) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
            actions = {
                if (!events.isNullOrEmpty()) {
                    IconButton(onClick = { confirmClear = true }) {
                        Icon(
                            Icons.Outlined.DeleteSweep,
                            contentDescription = stringResource(R.string.permission_history_clear)
                        )
                    }
                }
            }
        )

        val shown = events
        when {
            shown == null -> CenteredMessage { LoadingIndicator() }

            shown.isEmpty() -> CenteredMessage {
                Text(
                    stringResource(R.string.permission_history_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            else -> Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    item {
                        Text(
                            stringResource(R.string.permission_history_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                    item {
                        SegmentedCard {
                            SegmentedColumn {
                                shown.forEach { event ->
                                    item {
                                        SegmentedListItem(
                                            headlineContent = {
                                                Text(labels[event.packageName] ?: event.packageName)
                                            },
                                            supportingContent = {
                                                // The same app can be granted separately in a
                                                // work profile, so a row says which user it is
                                                // about whenever that is not the person's own,
                                                // as the app rows do.
                                                val user = otherUserId(event.uid, myUserId)
                                                val who = if (user == null) event.packageName else
                                                    event.packageName + "  ·  " +
                                                        stringResource(R.string.app_row_user, user)
                                                Text(
                                                    DateUtils.getRelativeTimeSpanString(
                                                        event.timeMillis,
                                                        System.currentTimeMillis(),
                                                        DateUtils.MINUTE_IN_MILLIS
                                                    ).toString() + " · " + who
                                                )
                                            },
                                            trailingContent = {
                                                Text(
                                                    stringResource(event.action.labelRes()),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = event.action.color()
                                                )
                                            },
                                            centerSlots = true
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AppAlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.permission_history_clear)) },
            text = { Text(stringResource(R.string.permission_history_clear_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    // The clear is submitted to the history's own scope before this screen can
                    // go away, so leaving the screen cannot cancel it. The list is read again
                    // only once the clear has finished.
                    val cleared = PermissionHistoryLog.clear()
                    scope.launch {
                        cleared.join()
                        version++
                    }
                }) { Text(stringResource(R.string.permission_history_clear)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

private fun PermissionAction.labelRes(): Int = when (this) {
    PermissionAction.GRANTED -> R.string.permission_history_granted
    PermissionAction.GRANTED_ONCE -> R.string.permission_history_granted_once
    PermissionAction.DENIED -> R.string.permission_history_denied
    PermissionAction.REVOKED -> R.string.permission_history_revoked
}

@Composable
private fun PermissionAction.color() = when (this) {
    PermissionAction.GRANTED, PermissionAction.GRANTED_ONCE -> MaterialTheme.colorScheme.primary
    PermissionAction.DENIED, PermissionAction.REVOKED -> MaterialTheme.colorScheme.error
}
