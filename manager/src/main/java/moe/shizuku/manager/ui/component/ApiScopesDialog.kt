package moe.shizuku.manager.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.authorization.ApiScopes

private fun scopeLabel(scope: String): Int = when (scope) {
    ApiScopes.SHELL -> R.string.api_scope_shell
    ApiScopes.PACKAGE_MANAGER -> R.string.api_scope_package_manager
    ApiScopes.ACTIVITY_MANAGER -> R.string.api_scope_activity_manager
    ApiScopes.APPOPS -> R.string.api_scope_appops
    ApiScopes.SYSTEM_SETTINGS -> R.string.api_scope_system_settings
    else -> R.string.api_scope_shell
}

/**
 * Lets the user choose which API scopes an app may use. The rules are adapted from ShizukuPlus:
 * unchecked scopes are disabled, and shell also falls under tool scopes unless kept.
 */
@Composable
fun ApiScopesDialog(
    packageName: String,
    appLabel: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit
) {
    val initialDisabled = remember(packageName) { ShizukuSettings.getAppDisabledScopes(packageName) }
    var allowed by remember(packageName) {
        mutableStateOf(ApiScopes.all.filter { it !in initialDisabled }.toSet())
    }
    var keepShell by remember(packageName) {
        mutableStateOf(ShizukuSettings.isShellAllowedForApp(packageName))
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.api_scopes_dialog_title, appLabel), maxLines = 2) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                ApiScopes.all.forEach { scope ->
                    val checked = scope in allowed
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                allowed = if (checked) allowed - scope else allowed + scope
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { value ->
                                allowed = if (value) allowed + scope else allowed - scope
                            }
                        )
                        Text(
                            text = stringResource(scopeLabel(scope)),
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 4.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.api_scopes_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { keepShell = !keepShell }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.api_scopes_keep_shell),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    ExpressiveSwitch(
                        checked = keepShell,
                        onCheckedChange = { keepShell = it }
                    )
                }
                Text(
                    text = stringResource(R.string.api_scopes_keep_shell_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            PillButton(onClick = {
                val disabled = ApiScopes.all.filter { it !in allowed }.toSet()
                ShizukuSettings.setAppScopeRules(packageName, disabled, keepShell)
                onSaved()
                onDismiss()
            }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}
