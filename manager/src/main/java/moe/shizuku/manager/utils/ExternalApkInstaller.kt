package moe.shizuku.manager.utils

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileNotFoundException

/** Submits a single APK to Android's activity resolver and propagates launch errors. */
object ExternalApkInstaller {
    internal const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    fun open(context: Context, apk: File) {
        if (!apk.isFile || !apk.canRead()) throw FileNotFoundException(apk.name)
        open(context, FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk))
    }

    fun open(context: Context, uri: Uri) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "An APK requires a content URI" }

        // A chooser or an explicit target would skip the user's preferred handler.
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
