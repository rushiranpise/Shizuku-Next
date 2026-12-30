package moe.shizuku.manager.dhizuku

import android.Manifest
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import androidx.annotation.RequiresApi
import org.xmlpull.v1.XmlPullParser

/**
 * Finds apps that can take over ownership from this app, and hands Device Owner or Profile Owner
 * ownership to one of them.
 *
 * An app offers itself as a target through `<support-transfer-ownership />` in the XML file named
 * by its `DeviceAdminReceiver` metadata. Android reads that tag itself and refuses a target
 * without it, so the picker asks the same question of every device admin receiver on the phone.
 */
object OwnershipTransfer {
    data class Target(val component: ComponentName, val label: String)

    /** Every enabled device admin receiver, except this app's, whose admin XML allows transfer. */
    fun targets(context: Context): List<Target> {
        val pm = context.packageManager
        val receivers =
            pm.queryBroadcastReceivers(
                Intent(DeviceAdminReceiver.ACTION_DEVICE_ADMIN_ENABLED),
                PackageManager.GET_META_DATA
            )
        return receivers
            .mapNotNull { info ->
                val activityInfo = info.activityInfo ?: return@mapNotNull null
                // One broken receiver must not hide every other target.
                runCatching { targetFor(context.packageName, pm, activityInfo) }.getOrNull()
            }
            .distinctBy { it.component }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    @RequiresApi(Build.VERSION_CODES.P)
    fun transfer(context: Context, target: ComponentName) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        dpm.transferOwnership(OwnerActivation.component(context), target, PersistableBundle())
    }

    private fun targetFor(
        ownPackage: String,
        pm: PackageManager,
        activityInfo: ActivityInfo
    ): Target? {
        if (activityInfo.packageName == ownPackage) return null
        // Android only accepts a target receiver that requires BIND_DEVICE_ADMIN.
        if (activityInfo.permission != Manifest.permission.BIND_DEVICE_ADMIN) return null
        if (!activityInfo.enabled || !activityInfo.applicationInfo.enabled) return null
        val resId =
            activityInfo.metaData?.getInt(DeviceAdminReceiver.DEVICE_ADMIN_META_DATA, 0) ?: 0
        if (resId == 0 || !supportsTransfer(pm, activityInfo, resId)) return null
        val label =
            runCatching { activityInfo.applicationInfo.loadLabel(pm).toString() }
                .getOrNull()
                ?.trim()
                .orEmpty()
                .ifEmpty { activityInfo.packageName }
        return Target(ComponentName(activityInfo.packageName, activityInfo.name), label)
    }

    private fun supportsTransfer(
        pm: PackageManager,
        activityInfo: ActivityInfo,
        resId: Int
    ): Boolean =
        runCatching {
            val parser =
                pm.getResourcesForApplication(activityInfo.applicationInfo).getXml(resId)
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG &&
                    parser.name == "support-transfer-ownership"
                ) {
                    return@runCatching true
                }
                event = parser.next()
            }
            false
        }.getOrDefault(false)
}
