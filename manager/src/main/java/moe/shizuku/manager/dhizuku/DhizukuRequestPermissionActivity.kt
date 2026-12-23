package moe.shizuku.manager.dhizuku

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.view.WindowManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.rosan.dhizuku.aidl.IDhizukuRequestPermissionListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.utils.Diag
import rikka.html.text.HtmlCompat

/**
 * Answers Dhizuku.requestPermission() from Dhizuku-API 2.5+ clients, which start
 * `<owner>.action.REQUEST_DHIZUKU_PERMISSION` when this app is the Device Owner.
 *
 * Ported from ShizukuPlus but the Allow button stores only a Dhizuku grant. It does not create
 * a Shizuku grant, so the two access systems stay separate.
 */
class DhizukuRequestPermissionActivity : AppActivity() {
    private var listener: IBinder? = null
    private var answered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The library puts the values both in the extras and in a nested "bundle" (older form).
        val extras = intent.getBundleExtra("bundle") ?: intent.extras
        val uid = extras?.getInt(PARAM_CLIENT_UID, -1) ?: -1
        listener = extras?.getBinder(PARAM_CLIENT_REQUEST_PERMISSION_BINDER)
        val packageName = if (uid >= 0) packageManager.getPackagesForUid(uid)?.firstOrNull() else null

        // The uid is only what the request claims; see DhizukuProvider.rememberClient.
        if (!DhizukuMode.isActive(this) ||
            packageName == null ||
            listener == null ||
            !DhizukuProvider.hasConnected(uid)
        ) {
            reply(false)
            finish()
            return
        }
        lifecycleScope.launch {
            val alreadyGranted = withContext(Dispatchers.IO) { DhizukuGrants.isGranted(packageName, uid) }
            if (alreadyGranted) {
                reply(true)
                finish()
                return@launch
            }
            if (isFinishing || isDestroyed) return@launch
            showDialog(packageName, uid)
        }
    }

    private fun showDialog(packageName: String, uid: Int) {
        val label =
            try {
                packageManager.getApplicationInfo(packageName, 0).loadLabel(packageManager)
            } catch (_: PackageManager.NameNotFoundException) {
                packageName
            }
        val dialog =
            MaterialAlertDialogBuilder(this)
                .setTitle(HtmlCompat.fromHtml(getString(R.string.dhizuku_request_title, label)))
                .setMessage(R.string.dhizuku_request_message)
                .setPositiveButton(R.string.dhizuku_request_allow) { _, _ ->
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) { DhizukuGrants.grant(packageName, uid) }
                        Diag.info("Dhizuku", "Granted $packageName ($uid)")
                        reply(true)
                        finish()
                    }
                }.setNegativeButton(R.string.dhizuku_request_deny) { _, _ ->
                    Diag.info("Dhizuku", "Denied $packageName ($uid)")
                    reply(false)
                }.setOnDismissListener { if (answered) finish() }
                .setCancelable(false)
                .create()
        dialog.setCanceledOnTouchOutside(false)
        try {
            dialog.show()
            // Ignore taps that pass through another app's overlay (tapjacking). Only where the
            // system does not block those itself (Android 11 and older): on newer releases this
            // would also swallow taps under a screen dimmer or blue-light filter.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                dialog.window?.decorView?.filterTouchesWhenObscured = true
            }
        } catch (_: WindowManager.BadTokenException) {
            reply(false)
            finish()
        }
    }

    override fun onDestroy() {
        // Leaving without an answer must still unblock the caller (but not on rotation; the
        // recreated activity asks again).
        if (!isChangingConfigurations) reply(false)
        super.onDestroy()
    }

    private fun reply(granted: Boolean) {
        if (answered) return
        answered = true
        val binder = listener ?: return
        try {
            IDhizukuRequestPermissionListener.Stub.asInterface(binder)
                .onRequestPermission(
                    if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
                )
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val PARAM_CLIENT_UID = "uid"
        const val PARAM_CLIENT_REQUEST_PERMISSION_BINDER = "request_permission_binder"
    }
}
