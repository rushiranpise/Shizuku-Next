package moe.shizuku.manager.manage

import android.content.AttributionSource
import android.net.wifi.WifiConfiguration
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import moe.shizuku.manager.utils.Diag
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/**
 * Saves an imported network as the shell, for the platform that will not run `cmd wifi
 * add-network` as the shell.
 *
 * Android 13's WifiShellCommand allows that command only for root, so a manual Shizuku start
 * cannot use it. The service behind it accepts the same shell UID, which holds NETWORK_SETTINGS,
 * and the password read already reaches that service this way. This is the write half.
 */
internal object WifiNetworkWriter {

    private const val TAG = "WifiNetworkWriter"

    /**
     * The package the call is attributed to. It has to be the shell's, because the permission
     * being borrowed is the shell's and the service checks the name against the uid.
     */
    private const val SHELL_PACKAGE = "com.android.shell"

    private const val IWIFI_MANAGER_STUB = "android.net.wifi.IWifiManager\$Stub"
    private const val ADD_OR_UPDATE = "addOrUpdateNetwork"
    private const val ATTRIBUTION_KEY = "EXTRA_PARAM_KEY_ATTRIBUTION_SOURCE"

    fun add(network: WifiBackup.Network): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false

        return runCatching { addAsShell(network) }
            .onFailure {
                Diag.warn(TAG, "adding ${network.ssid} through the wifi service failed", it)
            }
            .getOrDefault(false)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun addAsShell(network: WifiBackup.Network): Boolean {
        val config = configuration(network) ?: return false
        val service = service()
        val extras = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) extras() else null

        val attempts = mutableListOf<Pair<Array<out Class<*>>, Array<Any?>>>()
        // The three argument shape arrived with Android 13. The two argument shape is what came
        // before it, and the one argument shape before that; asking which is declared is more
        // reliable than deciding from the SDK level.
        attempts.add(
            arrayOf<Class<*>>(
                WifiConfiguration::class.java,
                String::class.java,
                Bundle::class.java
            ) to arrayOf<Any?>(config, SHELL_PACKAGE, extras ?: Bundle())
        )
        attempts.add(
            arrayOf<Class<*>>(
                WifiConfiguration::class.java,
                String::class.java
            ) to arrayOf<Any?>(config, SHELL_PACKAGE)
        )
        attempts.add(
            arrayOf<Class<*>>(WifiConfiguration::class.java) to arrayOf<Any?>(config)
        )

        for ((parameters, arguments) in attempts) {
            val declared = runCatching {
                HiddenApiBypass.getDeclaredMethod(
                    service.javaClass,
                    ADD_OR_UPDATE,
                    *parameters
                )
            }.isSuccess
            if (!declared) continue

            val result = HiddenApiBypass.invoke(
                service.javaClass,
                service,
                ADD_OR_UPDATE,
                *arguments
            )
            val id = result as? Int ?: return false
            Diag.info(TAG, "adding ${network.ssid} through the wifi service answered $id")
            return id != -1
        }

        Diag.warn(TAG, "the wifi service declares no $ADD_OR_UPDATE this app can call")
        return false
    }

    /**
     * The network as the platform's own configuration object.
     *
     * The SSID and the key keep the quotes the field's syntax uses; the quotes are not part of
     * either value. A security type that did not exist on this Android release, or a secured
     * network with no key, is not something to add at all.
     */
    private fun configuration(network: WifiBackup.Network): WifiConfiguration? {
        val type = WifiControl.type(network.security)
        if (type != "open" && type != "owe" && network.password.isEmpty()) return null

        val config = WifiConfiguration()
        config.SSID = quoted(network.ssid)
        config.hiddenSSID = network.hidden
        applySecurity(config, type)

        when (type) {
            "wpa3" -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
                config.preSharedKey = quoted(network.password)
            }

            "owe" -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            }

            "wpa2" -> config.preSharedKey = quoted(network.password)

            "wep" -> {
                config.wepKeys[0] = quoted(network.password)
                config.wepTxKeyIndex = 0
            }
        }

        if (!network.autojoin) autojoinOff(config)
        return config
    }

    /**
     * The security bits every write needs, as the platform's own builder sets them.
     *
     * `setSecurityParams` arrived with Android 11 and fills in the fields that go with a type
     * beyond key management - SAE's PMF requirement is the one that matters here. Older releases
     * get the subset this app can set directly.
     */
    private fun applySecurity(config: WifiConfiguration, type: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            config.setSecurityParams(
                when (type) {
                    "wpa3" -> WifiConfiguration.SECURITY_TYPE_SAE
                    "owe" -> WifiConfiguration.SECURITY_TYPE_OWE
                    "wpa2" -> WifiConfiguration.SECURITY_TYPE_PSK
                    "wep" -> WifiConfiguration.SECURITY_TYPE_WEP
                    else -> WifiConfiguration.SECURITY_TYPE_OPEN
                }
            )
            return
        }

        when (type) {
            "wpa3" -> config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.SAE)
            "owe" -> config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.OWE)
            "wpa2" -> config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
            "wep" -> {
                config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                config.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.OPEN)
                config.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.SHARED)
            }

            else -> config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
        }
    }

    /**
     * The export's no-auto-join flag, on the release where the field is not public yet.
     *
     * Android 10 added the field but not to the SDK this app compiles against, so it is set by
     * name. A phone that will not open the field still gets the network, with the default.
     */
    private fun autojoinOff(config: WifiConfiguration) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return

        runCatching {
            val field = WifiConfiguration::class.java.getDeclaredField("allowAutojoin")
            field.isAccessible = true
            field.setBoolean(config, false)
        }.onFailure {
            Diag.warn(TAG, "could not turn autojoin off for ${config.SSID}", it)
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun service(): Any {
        val binder = ShizukuBinderWrapper(SystemServiceHelper.getSystemService("wifi"))
        val stub = Class.forName(IWIFI_MANAGER_STUB)
        return requireNotNull(HiddenApiBypass.invoke(stub, null, "asInterface", binder)) {
            "the wifi service has no binder"
        }
    }

    /**
     * The attribution source the Android 13+ shape of the call carries. The builder is used for
     * the same reason as the read: the platform's constructor is not something to reach for.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun extras(): Bundle {
        val source = AttributionSource.Builder(Shizuku.getUid())
            .setPackageName(SHELL_PACKAGE)
            .setAttributionTag(SHELL_PACKAGE)
            .build()
        return Bundle().apply { putParcelable(ATTRIBUTION_KEY, source) }
    }

    /** A `WifiConfiguration` string field, which is quoted and escaped. */
    internal fun quoted(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
