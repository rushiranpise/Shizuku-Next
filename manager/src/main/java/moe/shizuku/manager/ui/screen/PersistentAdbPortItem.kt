package moe.shizuku.manager.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.shell.ShellBackend
import moe.shizuku.manager.start.AdbPortPersistence
import moe.shizuku.manager.start.PortOutcome
import moe.shizuku.manager.start.PortReview
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.SegmentedListItem
import moe.shizuku.manager.ui.theme.LocalWatch

@Composable
private fun portDescription(port: Int?): String = when (port) {
    null -> stringResource(R.string.adb_persist_unknown)
    0 -> stringResource(R.string.adb_persist_off)
    else -> stringResource(R.string.adb_persist_value, port)
}

@Composable
internal fun PersistentAdbPortItem(configuredPort: Int?, icon: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val wanted = configuredPort?.takeIf { it in 1..65535 }
    var current by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(true) }
    var open by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<PortReview?>(null) }
    var unknownTarget by remember { mutableStateOf<Int?>(null) }
    var message by remember { mutableStateOf<Int?>(null) }

    fun dismiss() {
        if (busy) return
        review = null
        unknownTarget = null
        message = null
        open = false
    }

    fun inspect(backend: ShellBackend?) {
        if (busy) return
        busy = true
        message = null
        review = null
        scope.launch {
            try {
                if (backend == null) {
                    current = AdbPortPersistence.inspect()
                } else {
                    val checked = AdbPortPersistence.review(backend)
                    review = checked
                    if (checked == null) message = R.string.adb_persist_unavailable
                    else current = checked.reading.port
                }
            } finally {
                busy = false
            }
        }
    }

    fun confirm(checked: PortReview, target: Int, overwriteUnknown: Boolean = false) {
        if (busy || review !== checked) return
        if (checked.reading.port == null && !overwriteUnknown) {
            unknownTarget = target
            return
        }
        if (overwriteUnknown && unknownTarget != target) return
        busy = true
        unknownTarget = null
        review = null
        scope.launch {
            try {
                val result = AdbPortPersistence.setByUser(checked, target, overwriteUnknown)
                current = result.port
                message = when (result.outcome) {
                    PortOutcome.VERIFIED -> R.string.adb_persist_verified
                    PortOutcome.REFUSED -> R.string.adb_persist_refused
                    PortOutcome.UNKNOWN -> R.string.adb_persist_unverified
                    PortOutcome.CHANGED -> R.string.adb_persist_changed
                    PortOutcome.UNAVAILABLE -> R.string.adb_persist_unavailable
                    PortOutcome.INVALID, PortOutcome.CONSUMED -> R.string.adb_persist_cancelled
                }
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        try {
            current = AdbPortPersistence.inspect()
        } finally {
            busy = false
        }
    }

    val title = stringResource(R.string.settings_persist_adb_port)
    val status = portDescription(current)
    SegmentedListItem(
        centerSlots = true,
        leadingContent = icon,
        headlineContent = { Text(title) },
        supportingContent = {
            Column {
                Text(if (busy) stringResource(R.string.adb_persist_busy) else status)
                if (!busy && current == null) {
                    val last = ShizukuSettings.getLastVerifiedAdbPort()
                    if (last >= 0) Text(stringResource(R.string.adb_persist_previous, portDescription(last)))
                }
                if (wanted != null && wanted != current) Text(stringResource(R.string.adb_persist_target, wanted))
            }
        },
        enabled = !busy,
        switchState = current?.let { it > 0 },
        trailingContent = {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        },
        onClick = { open = true }
    )

    if (!open) return
    val checked = review
    val extra = unknownTarget
    AppAlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = if (LocalWatch.current) Modifier else Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (busy) {
                    Text(stringResource(R.string.adb_persist_busy))
                } else {
                    Text(status)
                    message?.let { Text(stringResource(it)) }
                    if (checked == null) {
                        Text(stringResource(R.string.adb_persist_choose))
                        PillButtonQuiet(onClick = { inspect(ShellBackend.ROOT) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.adb_persist_root))
                        }
                        PillButtonQuiet(onClick = { inspect(ShellBackend.SHIZUKU) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.adb_persist_server))
                        }
                    } else {
                        Text(stringResource(if (checked.backend == ShellBackend.ROOT)
                            R.string.adb_persist_via_root else R.string.adb_persist_via_server))
                        if (extra != null) {
                            Text(stringResource(R.string.adb_persist_overwrite, portDescription(extra)))
                        } else {
                            Text(stringResource(R.string.adb_persist_warning))
                            if (wanted != null && wanted != current) {
                                PillButton(onClick = { confirm(checked, wanted) }, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.adb_persist_save, wanted))
                                }
                            }
                            if (current != 0) {
                                PillButtonQuiet(onClick = { confirm(checked, 0) }, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.adb_persist_disable))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!busy && checked != null && extra != null) {
                PillButton(onClick = { confirm(checked, extra, overwriteUnknown = true) }) {
                    Text(stringResource(R.string.adb_persist_anyway))
                }
            } else if (!busy && checked == null) {
                PillButtonQuiet(onClick = { inspect(null) }) {
                    Text(stringResource(R.string.adb_persist_refresh))
                }
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = ::dismiss, enabled = !busy) {
                Text(stringResource(if (checked == null) android.R.string.ok else android.R.string.cancel))
            }
        }
    )
}
