package moe.shizuku.manager.authorization

import android.app.Dialog
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.method.LinkMovementMethod
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.manager.Helps
import moe.shizuku.manager.R
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.databinding.ConfirmationDialogBinding
import moe.shizuku.manager.ktx.asHtmlAppLabel
import moe.shizuku.manager.ktx.toHtml
import moe.shizuku.manager.utils.Logger.LOGGER
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.core.res.resolveColor
import rikka.html.text.HtmlCompat
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuApiConstants.REQUEST_PERMISSION_REPLY_ALLOWED
import rikka.shizuku.ShizukuApiConstants.REQUEST_PERMISSION_REPLY_IS_ONETIME

class RequestPermissionActivity : AppActivity() {

    private var dialog: Dialog? = null
    private var requestUid: Int = -1
    private var requestPid: Int = -1
    private var requestCode: Int = -1
    private var replied = false
    private var authenticating = false

    private fun setResult(requestUid: Int, requestPid: Int, requestCode: Int, allowed: Boolean, onetime: Boolean) {
        if (replied) return
        replied = true
        val data = Bundle()
        data.putBoolean(REQUEST_PERMISSION_REPLY_ALLOWED, allowed)
        data.putBoolean(REQUEST_PERMISSION_REPLY_IS_ONETIME, onetime)
        try {
            Shizuku.dispatchPermissionConfirmationResult(requestUid, requestPid, requestCode, data)
        } catch (e: Throwable) {
            LOGGER.e("dispatchPermissionConfirmationResult")
        }
    }

    private fun checkSelfPermission(): Boolean {
        // A server that is not the adb shell is not limited the way adb is: a root or
        // system one can grant runtime permissions itself, whatever this check answers.
        val notAdbShell = runCatching { Shizuku.getUid() }.getOrDefault(2000) != 2000
        val permission = try {
            Shizuku.checkRemotePermission("android.permission.GRANT_RUNTIME_PERMISSIONS") == PackageManager.PERMISSION_GRANTED
        } catch (e: Throwable) {
            // The server went away after it was waited for, so there is nobody left to answer.
            LOGGER.w(e, "checkRemotePermission")
            finish()
            return false
        }
        if (permission || notAdbShell) return true

        val icon = getDrawable(R.drawable.ic_system_icon)
        icon?.setTint(theme.resolveColor(android.R.attr.colorAccent))

        val dialog = MaterialAlertDialogBuilder(this)
                .setIcon(icon)
                .setTitle("Shizuku: ${getString(R.string.app_management_dialog_adb_is_limited_title)}")
                .setMessage(getString(R.string.app_management_dialog_adb_is_limited_message, Helps.ADB.get()).toHtml(HtmlCompat.FROM_HTML_OPTION_TRIM_WHITESPACE))
                .setPositiveButton(android.R.string.ok, null)
                .setOnDismissListener { finish() }
                .create()
        dialog.setOnShowListener {
            (it as AlertDialog).findViewById<TextView>(android.R.id.message)?.movementMethod = LinkMovementMethod.getInstance()
        }
        try {
            dialog.show()
        } catch (ignored: Throwable) {
        }
        return false
    }

    private suspend fun waitForBinder(): Boolean {
        val state = withTimeoutOrNull(5000) {
            ShizukuStateMachine.asFlow().first { it == ShizukuStateMachine.State.RUNNING }
        }
        if (state == null) {
            LOGGER.e("Binder not received in 5s")
            return false
        }
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
        }

        val uid = intent.getIntExtra("uid", -1)
        val pid = intent.getIntExtra("pid", -1)
        val code = intent.getIntExtra("requestCode", -1)
        val ai = intent.getParcelableExtra<ApplicationInfo>("applicationInfo")
        if (uid == -1 || pid == -1 || ai == null) {
            finish()
            return
        }
        requestUid = uid
        requestPid = pid
        requestCode = code

        lifecycleScope.launch {
            if (!waitForBinder()) {
                finish()
                return@launch
            }
            if (isFinishing || isDestroyed) return@launch

            if (!checkSelfPermission()) {
                setResult(uid, pid, code, allowed = false, onetime = true)
                return@launch
            }

            val label = try {
                ai.loadLabel(packageManager)
            } catch (e: Exception) {
                ai.packageName
            }

            lateinit var shownDialog: Dialog
            val binding = ConfirmationDialogBinding.inflate(layoutInflater).apply {
                root.filterTouchesWhenObscured = true
                button1.filterTouchesWhenObscured = true
                button2.filterTouchesWhenObscured = true

                fun confirmAndReply(onetime: Boolean) {
                    if (authenticating || replied) return
                    authenticating = true
                    button1.isEnabled = false
                    button2.isEnabled = false
                    lifecycleScope.launch {
                        try {
                            if (GrantAuthenticator.authenticate(this@RequestPermissionActivity)) {
                                setResult(uid, pid, code, allowed = true, onetime = onetime)
                                shownDialog.dismiss()
                            }
                        } finally {
                            authenticating = false
                            button1.isEnabled = true
                            button2.isEnabled = true
                        }
                    }
                }

                button1.setOnClickListener { confirmAndReply(onetime = false) }
                button2.setOnClickListener {
                    // This grant lasts only as long as the requesting process, but it still lets
                    // another app borrow the shell, so it asks for the same confirmation as a
                    // permanent grant. A failed prompt leaves the dialog open to try again.
                    confirmAndReply(onetime = true)
                }
                button3.setOnClickListener {
                    setResult(uid, pid, code, allowed = false, onetime = true)
                    shownDialog.dismiss()
                }
                title.text = HtmlCompat.fromHtml(getString(R.string.permission_warning_template,
                        label.asHtmlAppLabel(ai.packageName), getString(R.string.permission_group_description)))
            }

            shownDialog = MaterialAlertDialogBuilder(this@RequestPermissionActivity)
                    .setView(binding.root)
                    .setCancelable(false)
                    .setOnDismissListener { finish() }
                    .create()
            dialog = shownDialog
            shownDialog.setCanceledOnTouchOutside(false)
            shownDialog.show()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                shownDialog.window?.setHideOverlayWindows(true)
            }
        }
    }

    override fun onDestroy() {
        dialog?.let {
            it.setOnDismissListener(null)
            runCatching { it.dismiss() }
            dialog = null
        }
        // Not when the screen is only being made again, for a rotation: the next one asks on.
        if (!replied && !isChangingConfigurations && requestUid != -1 && requestPid != -1 && Shizuku.pingBinder()) {
            setResult(requestUid, requestPid, requestCode, allowed = false, onetime = true)
        }
        super.onDestroy()
    }
}
