package moe.shizuku.manager.utils

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

/**
 * Puts a secret on the clipboard, marked sensitive.
 *
 * Written out rather than handed to the usual helper because of the flag: a plain text clip is
 * previewed by the system at the top of the screen and kept in the clipboard's history, and a wifi
 * password or an automation token is the last thing that should be. The sensitive flag is the
 * platform's own way of saying that, and the one the Settings app marks its own copies with.
 */
fun putSensitive(context: Context, label: String, value: String): Boolean = runCatching {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return false

    val clip = ClipData.newPlainText(label, value)
    clip.description.extras = PersistableBundle().apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
    }
    clipboard.setPrimaryClip(clip)
    true
}.getOrDefault(false)
