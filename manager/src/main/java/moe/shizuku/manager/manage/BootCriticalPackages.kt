package moe.shizuku.manager.manage

import android.content.pm.ApplicationInfo

/**
 * Packages that suspending or disabling can turn into a boot loop: the system UI, settings,
 * telephony and the permission/package plumbing, plus any app the system keeps persistent.
 *
 * Ported from ShizukuPlus. Both the Device Owner suspend control and the app picker refuse
 * these packages, so a restored or tampered list cannot suspend them.
 */
object BootCriticalPackages {
    private val NAMES = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.shell",
        "com.android.providers.settings",
        "com.android.providers.telephony",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.networkstack",
        "com.google.android.networkstack",
        "com.android.keychain",
        "com.android.se",
        "com.android.server.telecom",
        "com.android.inputdevices",
        "com.android.location.fused"
    )

    /** Pure check, for tests and callers that already read the flags. */
    internal fun isBootCritical(packageName: String, persistent: Boolean): Boolean =
        packageName in NAMES || persistent

    fun isBootCritical(packageName: String, info: ApplicationInfo?): Boolean =
        isBootCritical(packageName, info != null && (info.flags and ApplicationInfo.FLAG_PERSISTENT) != 0)
}
