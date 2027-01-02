@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package moe.shizuku.manager.authorization

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.shizuku.manager.Helps
import moe.shizuku.manager.R
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.PermissionDialog
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.ui.theme.ShizukuTheme
import moe.shizuku.manager.utils.Logger.LOGGER
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuApiConstants.REQUEST_PERMISSION_REPLY_ALLOWED
import rikka.shizuku.ShizukuApiConstants.REQUEST_PERMISSION_REPLY_IS_ONETIME

class RequestPermissionActivity : AppActivity() {

    private sealed interface Screen {
        data class Request(val title: String) : Screen
        data object AdbLimited : Screen
    }

    private var screen by mutableStateOf<Screen?>(null)
    private var requestUid = -1
    private var requestPid = -1
    private var requestCode = -1
    private var requestPackage: String? = null

    private fun setResult(requestUid: Int, requestPid: Int, requestCode: Int, allowed: Boolean, onetime: Boolean) {
        val data = Bundle()
        data.putBoolean(REQUEST_PERMISSION_REPLY_ALLOWED, allowed)
        data.putBoolean(REQUEST_PERMISSION_REPLY_IS_ONETIME, onetime)
        try {
            Shizuku.dispatchPermissionConfirmationResult(requestUid, requestPid, requestCode, data)
        } catch (e: Throwable) {
            LOGGER.e("dispatchPermissionConfirmationResult")
        }
    }

    private fun canGrantRuntimePermissions(): Boolean {
        // A server that is not the adb shell is not limited the way adb is: a root or
        // system one can grant runtime permissions itself, whatever this check answers.
        val notAdbShell = runCatching { Shizuku.getUid() }.getOrDefault(2000) != 2000
        val permission = Shizuku.checkRemotePermission("android.permission.GRANT_RUNTIME_PERMISSIONS") == PackageManager.PERMISSION_GRANTED
        return permission || notAdbShell
    }

    private fun waitForBinder(): Boolean {
        return runBlocking {
            try {
                withTimeout(5000) {
                    ShizukuStateMachine.asFlow().first { it == ShizukuStateMachine.State.RUNNING }
                }
                true
            } catch (e: TimeoutCancellationException) {
                LOGGER.e(e, "Binder not received in 5s")
                false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!waitForBinder()) {
            finish()
            return
        }

        val uid = intent.getIntExtra("uid", -1)
        val pid = intent.getIntExtra("pid", -1)
        val requestCode = intent.getIntExtra("requestCode", -1)
        val ai = intent.getParcelableExtra<ApplicationInfo>("applicationInfo")
        if (uid == -1 || pid == -1 || ai == null) {
            finish()
            return
        }
        requestUid = uid
        requestPid = pid
        this.requestCode = requestCode
        requestPackage = ai.packageName

        if (!canGrantRuntimePermissions()) {
            setResult(uid, pid, requestCode, allowed = false, onetime = true)
            screen = Screen.AdbLimited
            showScreen()
            return
        }

        val label = try {
            ai.loadLabel(packageManager)
        } catch (e: Exception) {
            ai.packageName
        }

        screen = Screen.Request(
            getString(
                R.string.permission_warning_template,
                label,
                getString(R.string.permission_group_description)
            ).stripHtmlTags()
        )
        showScreen()
    }

    private fun showScreen() {
        setContent {
            ShizukuTheme {
                when (val current = screen) {
                    is Screen.Request -> PermissionDialog(
                        title = current.title,
                        message = stringResource(R.string.grant_dialog_deny_remembered),
                        showIcon = true
                    ) {
                        PillButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                lifecycleScope.launch {
                                    if (GrantAuthenticator.authenticate(this@RequestPermissionActivity)) {
                                        setResult(requestUid, requestPid, requestCode, allowed = true, onetime = false)
                                        PermissionHistoryLog.record(requestUid, requestPackage.orEmpty(), PermissionAction.GRANTED)
                                        finish()
                                    }
                                }
                            }
                        ) {
                            Text(stringResource(R.string.grant_dialog_button_allow_always))
                        }
                        // This grant lasts only as long as the requesting process, but it still
                        // lets another app borrow the shell, so it asks for the same confirmation
                        // as a permanent grant. A failed prompt leaves the dialog open to try again.
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            shapes = ButtonDefaults.shapes(shape = CircleShape),
                            colors = ButtonDefaults.filledTonalButtonColors(),
                            onClick = {
                                lifecycleScope.launch {
                                    if (GrantAuthenticator.authenticate(this@RequestPermissionActivity)) {
                                        setResult(requestUid, requestPid, requestCode, allowed = true, onetime = true)
                                        PermissionHistoryLog.record(requestUid, requestPackage.orEmpty(), PermissionAction.GRANTED_ONCE)
                                        finish()
                                    }
                                }
                            }
                        ) {
                            Text(stringResource(R.string.grant_dialog_button_allow_once))
                        }
                        // A denial is remembered: the server stores it for the app, answers
                        // later requests with a refusal, and stops opening this dialog, which
                        // an app that keeps asking would otherwise throw over the screen again
                        // and again. Granting the app access in the Apps screen clears it.
                        PillButtonQuiet(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                setResult(requestUid, requestPid, requestCode, allowed = false, onetime = false)
                                PermissionHistoryLog.record(requestUid, requestPackage.orEmpty(), PermissionAction.DENIED)
                                finish()
                            }
                        ) {
                            Text(stringResource(R.string.grant_dialog_button_deny))
                        }
                    }

                    Screen.AdbLimited -> AppAlertDialog(
                        onDismissRequest = { finish() },
                        title = {
                            Text("Shizuku: " + stringResource(R.string.app_management_dialog_adb_is_limited_title))
                        },
                        text = {
                            val message = stringResource(
                                R.string.app_management_dialog_adb_is_limited_message,
                                Helps.ADB.get()
                            )
                            // Keep the help link in the message clickable, as the old dialog did
                            // with LinkMovementMethod.
                            val linkStyles = TextLinkStyles(
                                style = SpanStyle(
                                    color = MaterialTheme.colorScheme.primary,
                                    textDecoration = TextDecoration.Underline
                                )
                            )
                            val html = remember(message, linkStyles) {
                                AnnotatedString.fromHtml(message, linkStyles)
                            }
                            Text(html)
                        },
                        confirmButton = {
                            PillButton(onClick = { finish() }) {
                                Text(stringResource(android.R.string.ok))
                            }
                        },
                        properties = DialogProperties(
                            dismissOnBackPress = false,
                            dismissOnClickOutside = false
                        )
                    )

                    null -> Unit
                }
            }
        }
    }
}
