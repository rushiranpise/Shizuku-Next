@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package moe.shizuku.manager.settings

import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import moe.shizuku.manager.R
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.theme.ShizukuTheme
import moe.shizuku.manager.utils.AppLocale
import moe.shizuku.manager.utils.CustomTabsHelper
import moe.shizuku.manager.utils.UpdateHelper
import moe.shizuku.manager.utils.shareAppLog
import moe.shizuku.manager.worker.AdbStartWorker

class BugReportDialogActivity : AppActivity() {

    /** The dialog is shown from the settings screen, so it has to speak the same language. */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ShizukuTheme {
                BugReportAlert(
                    onCancel = {
                        cancelNotification()
                        finish()
                    },
                    onDismiss = { finish() },
                    onShareLog = { shareLog() }
                )
            }
        }
    }

    private fun cancelNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(AdbStartWorker.NOTIFICATION_ID)
    }

    /**
     * The whole log, handed to whatever the reporter picks so they can attach it.
     *
     * [shareAppLog] does the writing and the sharing, and the same call is behind the Log screen's
     * own Share - one implementation, so what a report attaches and what the screen sends cannot
     * be two different things. A button that appears to do nothing is worse than one that says
     * it could not.
     */
    private fun shareLog() {
        lifecycleScope.launch {
            if (!shareAppLog(this@BugReportDialogActivity)) {
                Toast.makeText(
                    this@BugReportDialogActivity,
                    R.string.log_share_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private companion object {
        /** The repository's issue templates, which is where a report should start. */
        const val ISSUES_NEW = "https://github.com/rushiranpise/Shizuku-Next/issues/new/choose"
    }
}

@Composable
private fun BugReportAlert(
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onShareLog: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.settings_report_bug)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    stringResource(R.string.bug_report_dialog_before_reporting),
                    style = MaterialTheme.typography.titleMedium
                )
                LinkLine(
                    templateRes = R.string.bug_report_dialog_update,
                    linkRes = R.string.bug_report_dialog_link_update,
                    url = UpdateHelper.LATEST_RELEASE_URL
                )
                LinkLine(
                    templateRes = R.string.bug_report_dialog_wiki,
                    linkRes = R.string.bug_report_dialog_link_wiki,
                    // The wiki belongs to the fork this is based on, because it documents
                    // the behaviour that came from there.
                    url = "https://github.com/thedjchi/Shizuku/wiki#troubleshooting"
                )
                LinkLine(
                    templateRes = R.string.bug_report_dialog_issues,
                    linkRes = R.string.bug_report_dialog_link_issues,
                    url = "https://github.com/rushiranpise/Shizuku-Next/issues"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Text(
                    stringResource(R.string.bug_report_dialog_method).replace("^1", "GitHub"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    stringResource(R.string.bug_report_dialog_log_note),
                    style = MaterialTheme.typography.bodySmall
                )
                TextButton(onClick = onShareLog, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.bug_report_dialog_share_log))
                }
            }
        },
        confirmButton = {
            val context = LocalContext.current
            PillButton(onClick = {
                // The chooser, not the blank composer: the repository's own templates ask for
                // the things a report needs, in the order they are needed.
                CustomTabsHelper.launchUrlOrCopy(context, "https://github.com/rushiranpise/Shizuku-Next/issues/new/choose")
                onDismiss()
            }) {
                Text("GitHub")
            }
        },
        dismissButton = {
            PillButtonQuiet(onClick = onCancel) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}

/**
 * One line of the report checklist with its link. The whole line is the tap target, and the
 * link words are drawn in the accent colour with an underline so they still read as a link.
 */
@Composable
private fun LinkLine(
    templateRes: Int,
    linkRes: Int,
    url: String
) {
    val context = LocalContext.current
    val template = stringResource(templateRes)
    val link = stringResource(linkRes)
    val text = template.replace("^1", link)
    val linkStart = text.indexOf(link)
    val styled = buildAnnotatedString {
        if (linkStart >= 0) {
            append(text.substring(0, linkStart))
            withStyle(
                SpanStyle(
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline
                )
            ) {
                append(link)
            }
            append(text.substring(linkStart + link.length))
        } else {
            append(text)
        }
    }
    Text(
        styled,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { CustomTabsHelper.launchUrlOrCopy(context, url) },
        style = MaterialTheme.typography.bodyMedium
    )
}
