@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package moe.shizuku.manager.legacy

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.ui.theme.ShizukuTheme

class LegacyIsNotSupportedActivity : AppActivity() {

    companion object {

        /**
         * Activity result: user denied request (only API pre-23).
         */
        private inline val RESULT_CANCELED get() = Activity.RESULT_CANCELED

        /**
         * Activity result: error, such as manager app itself not authorized.
         */
        private const val RESULT_ERROR = 1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val callingComponent = callingActivity
        if (callingComponent == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        val ai = try {
            packageManager.getApplicationInfo(callingComponent.packageName, PackageManager.GET_META_DATA)
        } catch (e: Throwable) {
            finish()
            return
        }

        val label = try {
            ai.loadLabel(packageManager)
        } catch (e: Exception) {
            ai.packageName
        }

        val v3Support = ai.metaData?.getBoolean("moe.shizuku.client.V3_SUPPORT") == true
        val title = if (v3Support) {
            getString(R.string.dialog_requesting_legacy_title, label)
        } else {
            getString(R.string.dialog_legacy_not_support_title, label)
        }
        val message = if (v3Support) {
            getString(R.string.dialog_requesting_legacy_message, label).stripHtmlTags()
        } else {
            getString(R.string.dialog_legacy_not_support_message, label).stripHtmlTags()
        }

        setContent {
            ShizukuTheme {
                AppAlertDialog(
                    onDismissRequest = {},
                    title = { Text(title) },
                    text = { Text(message) },
                    confirmButton = {
                        PillButton(onClick = { closeWithError() }) {
                            Text(stringResource(android.R.string.ok))
                        }
                    },
                    dismissButton = if (v3Support) {
                        {
                            PillButtonQuiet(onClick = {
                                startActivity(
                                    Intent(this@LegacyIsNotSupportedActivity, MainActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                                closeWithError()
                            }) {
                                Text(stringResource(R.string.dialog_requesting_legacy_button_open_shizuku))
                            }
                        }
                    } else {
                        null
                    },
                    properties = DialogProperties(
                        dismissOnBackPress = false,
                        dismissOnClickOutside = false
                    )
                )
            }
        }
    }

    private fun closeWithError() {
        setResult(RESULT_ERROR)
        finish()
    }
}
