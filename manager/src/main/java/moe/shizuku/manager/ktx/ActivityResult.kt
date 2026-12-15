package moe.shizuku.manager.ktx

import android.content.Context
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import moe.shizuku.manager.R
import moe.shizuku.manager.utils.Diag

/**
 * Launches [input], or says that nothing on the device can answer it.
 *
 * Televisions, watches and stripped ROMs ship without the documents UI, and launching the system
 * file picker there throws on the main thread instead of returning no file.
 */
fun <I> ActivityResultLauncher<I>.launchOrToast(context: Context, input: I): Boolean =
    runCatching { launch(input) }
        .onFailure {
            Diag.warn("ActivityResult", "nothing on this device answers the request", it)
            Toast.makeText(context, R.string.toast_no_app_for_action, Toast.LENGTH_LONG).show()
        }
        .isSuccess
