package moe.shizuku.manager.ui.component

import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import moe.shizuku.manager.R
import moe.shizuku.manager.utils.CustomTabsHelper

/**
 * What the update flow shows when a download or install did not finish.
 *
 * The failure can come from something the person cannot fix inside the app - a GitHub rate limit,
 * a blocked asset host, or a ROM refusing the installer. Keeping the release page one tap away
 * means the update is still reachable by downloading the APK manually.
 */
@Composable
fun UpdateFailureDialog(
    @StringRes messageRes: Int,
    releasePageUrl: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(messageRes)) },
        text = { Text(stringResource(R.string.update_failure_hint)) },
        confirmButton = {
            PillButton(onClick = {
                CustomTabsHelper.launchUrlOrCopy(context, releasePageUrl)
                onDismiss()
            }) {
                Text(stringResource(R.string.update_open_release_page))
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}
