@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package moe.shizuku.manager.dhizuku

import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import com.rosan.dhizuku.aidl.IDhizukuRequestPermissionListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.ui.component.PermissionDialog
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.stripHtmlTags
import moe.shizuku.manager.ui.theme.ShizukuTheme
import moe.shizuku.manager.utils.Diag

/**
 * Answers Dhizuku.requestPermission() from Dhizuku-API 2.5+ clients, which start
 * `<owner>.action.REQUEST_DHIZUKU_PERMISSION` when this app is the Device Owner.
 *
 * Ported from ShizukuPlus but the Allow button stores only a Dhizuku grant. It does not create
 * a Shizuku grant, so the two access systems stay separate.
 */
class DhizukuRequestPermissionActivity : AppActivity() {
    private data class PermissionRequest(val packageName: String, val uid: Int, val label: String)

    private var listener: IBinder? = null
    private var answered = false
    private var request by mutableStateOf<PermissionRequest?>(null)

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
        setContent {
            ShizukuTheme {
                request?.let { current ->
                    PermissionDialog(
                        title = stringResource(R.string.dhizuku_request_title, current.label).stripHtmlTags(),
                        message = stringResource(R.string.dhizuku_request_message),
                        filterTouchesWhenObscured = true
                    ) {
                        PillButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                lifecycleScope.launch {
                                    withContext(Dispatchers.IO) {
                                        DhizukuGrants.grant(current.packageName, current.uid)
                                    }
                                    Diag.info("Dhizuku", "Granted ${current.packageName} (${current.uid})")
                                    reply(true)
                                    finish()
                                }
                            }
                        ) {
                            Text(stringResource(R.string.dhizuku_request_allow))
                        }
                        PillButtonQuiet(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                Diag.info("Dhizuku", "Denied ${current.packageName} (${current.uid})")
                                reply(false)
                                finish()
                            }
                        ) {
                            Text(stringResource(R.string.dhizuku_request_deny))
                        }
                    }
                }
            }
        }
        lifecycleScope.launch {
            val alreadyGranted = withContext(Dispatchers.IO) { DhizukuGrants.isGranted(packageName, uid) }
            if (alreadyGranted) {
                reply(true)
                finish()
                return@launch
            }
            if (isFinishing || isDestroyed) return@launch
            val label =
                try {
                    packageManager.getApplicationInfo(packageName, 0).loadLabel(packageManager)
                } catch (_: PackageManager.NameNotFoundException) {
                    packageName
                }
            request = PermissionRequest(packageName, uid, label.toString())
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
