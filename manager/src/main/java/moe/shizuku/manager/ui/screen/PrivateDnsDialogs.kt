package moe.shizuku.manager.ui.screen

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.R
import moe.shizuku.manager.manage.PrivateDns
import moe.shizuku.manager.manage.PrivateDnsPresets
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.ExpressiveDropdownMenu
import moe.shizuku.manager.ui.component.ExpressiveDropdownMenuItem
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.televisionTextInput

@Composable
internal fun PrivateDnsEditorDialog(
    editor: PrivateDnsEditorState,
    profiles: List<PrivateDns.Profile>,
    busy: Boolean,
    onNameChange: (String) -> Unit,
    onHostnameChange: (String) -> Unit,
    onPresetMenuOpen: () -> Unit,
    onPresetMenuDismiss: () -> Unit,
    onPresetPick: (PrivateDnsPresets.Preset) -> Unit,
    onTest: () -> Unit,
    onClose: () -> Unit,
    onSave: () -> Unit
) {
    val isEdit = editor.editing != null
    val nameOk = editor.name.trim().isNotEmpty()
    val hostCheck = checkPrivateDnsHost(
        profiles,
        editor.hostname,
        exceptId = editor.editing?.id
    )
    val hostOk = hostCheck.ok

    AppAlertDialog(
        onDismissRequest = onClose,
        title = {
            Text(
                stringResource(
                    if (isEdit) R.string.private_dns_edit else R.string.private_dns_add
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    PillButtonQuiet(
                        onClick = onPresetMenuOpen,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.private_dns_choose_preset))
                    }
                    ExpressiveDropdownMenu(
                        expanded = editor.presetMenuOpen,
                        onDismissRequest = onPresetMenuDismiss
                    ) {
                        val count = PrivateDnsPresets.all.size
                        PrivateDnsPresets.all.forEachIndexed { index, preset ->
                            ExpressiveDropdownMenuItem(
                                text = { Text(preset.name) },
                                supportingText = {
                                    Text(
                                        preset.hostname,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                onClick = { onPresetPick(preset) },
                                index = index,
                                count = count
                            )
                        }
                    }
                }
                OutlinedTextField(
                    shape = OutlinedTextFieldDefaults.roundedShape,
                    value = editor.name,
                    onValueChange = onNameChange,
                    singleLine = true,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.private_dns_name)) },
                    isError = editor.showErrors && !nameOk,
                    supportingText = if (editor.showErrors && !nameOk) {
                        { Text(stringResource(R.string.private_dns_name_required)) }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .televisionTextInput(OutlinedTextFieldDefaults.roundedShape)
                )
                OutlinedTextField(
                    shape = OutlinedTextFieldDefaults.roundedShape,
                    value = editor.hostname,
                    onValueChange = onHostnameChange,
                    singleLine = true,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.private_dns_hostname)) },
                    isError = editor.showErrors && !hostOk,
                    supportingText = {
                        Text(
                            when {
                                editor.showErrors && hostCheck.duplicate -> stringResource(
                                    R.string.private_dns_hostname_duplicate
                                )

                                editor.showErrors &&
                                    hostCheck.problem != PrivateDns.HostnameProblem.NONE ->
                                    stringResource(hostnameProblemRes(hostCheck.problem))

                                else -> stringResource(R.string.private_dns_hostname_hint)
                            }
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .televisionTextInput(OutlinedTextFieldDefaults.roundedShape)
                )
                PillButtonQuiet(
                    onClick = onTest,
                    enabled = !busy && !editor.testing && hostOk,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.private_dns_test))
                }
                when {
                    editor.testing -> Text(
                        text = stringResource(R.string.private_dns_testing),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    editor.testResult != null -> Text(
                        text = stringResource(
                            if (editor.testResult == true) {
                                R.string.private_dns_test_reachable
                            } else {
                                R.string.private_dns_test_unreachable
                            }
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (editor.testResult == true) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                }
            }
        },
        confirmButton = {
            PillButton(
                enabled = !busy,
                onClick = onSave
            ) {
                Text(stringResource(R.string.private_dns_save))
            }
        },
        dismissButton = {
            PillButtonQuiet(
                enabled = !busy,
                onClick = onClose
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}

@Composable
internal fun PrivateDnsDeleteDialog(
    profile: PrivateDns.Profile,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.private_dns_delete)) },
        text = {
            Text(
                stringResource(R.string.private_dns_delete_message, profile.name),
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            PillButton(
                enabled = !busy,
                onClick = onConfirm
            ) {
                Text(stringResource(R.string.private_dns_delete))
            }
        },
        dismissButton = {
            PillButtonQuiet(
                enabled = !busy,
                onClick = onDismiss
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}

@Composable
internal fun PrivateDnsReplaceDialog(
    currentCount: Int,
    replacementCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.private_dns_import_replace_title)) },
        text = {
            Text(
                stringResource(
                    R.string.private_dns_import_replace_message,
                    currentCount,
                    replacementCount
                ),
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            PillButton(onClick = onConfirm) {
                Text(stringResource(R.string.private_dns_import))
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}

@StringRes
private fun hostnameProblemRes(problem: PrivateDns.HostnameProblem): Int = when (problem) {
    PrivateDns.HostnameProblem.EMPTY -> R.string.private_dns_hostname_empty
    PrivateDns.HostnameProblem.IP_ADDRESS -> R.string.private_dns_hostname_ip
    PrivateDns.HostnameProblem.URL_SCHEME -> R.string.private_dns_hostname_scheme
    PrivateDns.HostnameProblem.URL_PATH -> R.string.private_dns_hostname_path
    PrivateDns.HostnameProblem.PORT -> R.string.private_dns_hostname_port
    PrivateDns.HostnameProblem.INVALID, PrivateDns.HostnameProblem.NONE ->
        R.string.private_dns_hostname_invalid
}
