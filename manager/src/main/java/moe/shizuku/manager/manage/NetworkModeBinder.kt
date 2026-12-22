package moe.shizuku.manager.manage

import android.os.Build
import android.os.IBinder
import java.lang.reflect.Method
import moe.shizuku.manager.utils.Diag
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/**
 * Hidden telephony interface access through Shizuku.
 *
 * Android has no public API to read or change the allowed network types per subscription. The
 * approach of calling ITelephony through a binder wrapped by ShizukuBinderWrapper, the method
 * names and the user reason code follow NetToggle by Dhangofa
 * (https://github.com/Dhangofa/NetToggle). The reflection code is a separate Kotlin
 * implementation for Shizuku Next and tries the method shapes that different Android versions
 * and ROMs declare.
 */
internal object NetworkModeBinder {

    private const val TAG = "NetworkModeBinder"
    private const val REASON_USER = 0

    private val INT = Int::class.javaPrimitiveType!!
    private val LONG = Long::class.javaPrimitiveType!!
    private val BOOL = Boolean::class.javaPrimitiveType!!
    private val STRING = String::class.java

    /**
     * Whether the Shizuku server is up.
     *
     * The manager app is allowed on the server as the manager UID, so checking the normal app
     * permission here reports denied while the server is running and usable.
     */
    fun isReady(): Boolean = runCatching {
        Shizuku.pingBinder()
    }.getOrDefault(false)

    /** Reads the mode on [subId], or null when the interface could not answer. */
    fun readMode(subId: Int, packageName: String): NetworkMode? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val value = withPhone { phone ->
                val method = findMethod(
                    telephonyApi(),
                    "getAllowedNetworkTypesForReason",
                    sig(INT, INT),
                    sig(INT, INT, STRING),
                    sig(INT)
                ) ?: return@withPhone null
                val args: Array<Any> = when (method.parameterCount) {
                    2 -> arrayOf(subId, REASON_USER)
                    3 -> arrayOf(subId, REASON_USER, packageName)
                    else -> arrayOf(subId)
                }
                method.invoke(phone, *args) as? Number
            } ?: return null
            return NetworkMode.fromMask(value.toLong()).takeIf { it != NetworkMode.UNKNOWN }
        }

        val legacy = withPhone { phone ->
            val method = findMethod(
                telephonyApi(),
                "getPreferredNetworkType",
                sig(INT),
                sig(INT, STRING)
            ) ?: return@withPhone null
            val result = if (method.parameterCount == 1) {
                method.invoke(phone, subId)
            } else {
                method.invoke(phone, subId, packageName)
            }
            result as? Number
        } ?: return null
        return NetworkMode.fromLegacyMode(legacy.toInt()).takeIf { it != NetworkMode.UNKNOWN }
    }

    /** Applies an allowed-network [bitmask] on Android 12 and newer. */
    fun setMask(subId: Int, bitmask: Long, packageName: String): Boolean =
        withPhone { phone ->
            val method = findMethod(
                telephonyApi(),
                "setAllowedNetworkTypesForReason",
                sig(INT, INT, LONG),
                sig(INT, INT, LONG, STRING),
                sig(INT, LONG)
            ) ?: return@withPhone false

            val args: Array<Any> = when (method.parameterCount) {
                3 -> arrayOf(subId, REASON_USER, bitmask)
                4 -> arrayOf(subId, REASON_USER, bitmask, packageName)
                else -> arrayOf(subId, bitmask)
            }
            val result = method.invoke(phone, *args)
            !(result is Boolean && !result)
        } ?: false

    /** Applies a legacy preferred-network mode below Android 12. */
    fun setLegacy(subId: Int, legacyMode: Int, packageName: String): Boolean =
        withPhone { phone ->
            val method = findMethod(
                telephonyApi(),
                "setPreferredNetworkType",
                sig(INT, INT),
                sig(INT, INT, STRING)
            ) ?: return@withPhone false

            val args: Array<Any> = if (method.parameterCount == 2) {
                arrayOf(subId, legacyMode)
            } else {
                arrayOf(subId, legacyMode, packageName)
            }
            val result = method.invoke(phone, *args)
            !(result is Boolean && !result)
        } ?: false

    /**
     * Asks the telephony registry to redraw the signal icon now.
     *
     * Some ROMs keep the old 4G/5G indicator for a while after the modem changes. This is best
     * effort only: a ROM that refuses the call still applied the mode.
     */
    fun nudgeUi(subId: Int) {
        runCatching {
            val raw = SystemServiceHelper.getSystemService("telephony.registry") ?: return@runCatching
            if (!raw.pingBinder()) return@runCatching
            val stub = Class.forName("com.android.internal.telephony.ITelephonyRegistry\$Stub")
            val registry = stub.getDeclaredMethod("asInterface", IBinder::class.java)
                .apply { isAccessible = true }
                .invoke(null, ShizukuBinderWrapper(raw)) ?: return@runCatching
            val api = Class.forName("com.android.internal.telephony.ITelephonyRegistry")
            val method = findMethod(api, "notifyCarrierNetworkChangeWithSubId", sig(INT, BOOL))
                ?: findMethod(api, "notifyCarrierNetworkChange", sig(BOOL))
                ?: return@runCatching
            if (method.parameterCount == 2) {
                method.invoke(registry, subId, true)
                Thread.sleep(50)
                method.invoke(registry, subId, false)
            } else {
                method.invoke(registry, true)
                Thread.sleep(50)
                method.invoke(registry, false)
            }
        }.onFailure { Diag.warn(TAG, "Could not nudge the telephony UI", it) }
    }

    private fun telephonyApi(): Class<*> =
        Class.forName("com.android.internal.telephony.ITelephony")

    private fun <T> withPhone(block: (Any) -> T): T? {
        if (!isReady()) return null
        return runCatching {
            val raw: IBinder = SystemServiceHelper.getSystemService("phone") ?: return null
            if (!raw.pingBinder()) return null
            val binder = ShizukuBinderWrapper(raw)
            if (!binder.pingBinder()) return null
            val stub = Class.forName("com.android.internal.telephony.ITelephony\$Stub")
            val phone = stub.getDeclaredMethod("asInterface", IBinder::class.java)
                .apply { isAccessible = true }
                .invoke(null, binder) ?: return null
            block(phone)
        }.onFailure { Diag.warn(TAG, "Phone interface call failed", it) }.getOrNull()
    }

    private fun sig(vararg types: Class<*>): Array<Class<*>> = arrayOf(*types)

    private fun findMethod(
        type: Class<*>,
        name: String,
        vararg signatures: Array<Class<*>>
    ): Method? {
        for (signature in signatures) {
            val method = type.declaredMethods.firstOrNull {
                it.name == name && it.parameterTypes.contentEquals(signature)
            } ?: continue
            runCatching { method.isAccessible = true }
            return method
        }
        return null
    }
}
