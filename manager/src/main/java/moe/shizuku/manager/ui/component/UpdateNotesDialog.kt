package moe.shizuku.manager.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.R
import moe.shizuku.manager.utils.UpdateHelper
import moe.shizuku.manager.utils.releaseNotesText

/**
 * The notes for [release], with the one action both callers offer: install it.
 *
 * The home card and the settings check show the same dialog from here, so the title, the scroll
 * limit and what Update does cannot drift apart.
 *
 * [onUpdate] runs in the caller's scope, not this dialog's: dismissing the dialog must not take
 * the download with it.
 */
@Composable
fun UpdateNotesDialog(
    release: UpdateHelper.Release,
    onDismiss: () -> Unit,
    onUpdate: () -> Unit,
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    R.string.update_whats_new_title,
                    release.version.toString()
                )
            )
        },
        text = {
            val notes = releaseNotesText(release.notes)
            if (notes.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(text = notes, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            PillButton(onClick = {
                onDismiss()
                onUpdate()
            }) { Text(stringResource(R.string.snackbar_action_update)) }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}
