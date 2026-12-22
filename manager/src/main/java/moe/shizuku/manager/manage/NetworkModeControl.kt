package moe.shizuku.manager.manage

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.TileService
import android.telephony.SubscriptionManager
import java.util.Locale
import moe.shizuku.manager.service.NetworkModeTileService
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.newShellProcess
import moe.shizuku.manager.utils.runShellCommand

/**
 * Reads and changes the cellular network mode through Shizuku.
 *
 * The feature is a port of the 4G/5G tile in NetToggle by Dhangofa
 * (https://github.com/Dhangofa/NetToggle). This controller resolves the target SIM, keeps a
 * short optimistic state so the tile does not jump back while the modem catches up, and uses the
 * hidden telephony interface in [NetworkModeBinder] with a shell fallback on Android 12 and
 * newer. The implementation is independent Kotlin for Shizuku Next.
 */
object NetworkModeControl {

    private const val TAG = "NetworkMode"
    private const val OPTIMISTIC_TTL_MS = 15_000L
    const val INVALID_SLOT = -1

    data class SimInfo(val subId: Int, val slotIndex: Int) {
        val hasSlot: Boolean get() = slotIndex == 0 || slotIndex == 1
    }

    data class Status(
        val mode: NetworkMode,
        val sims: List<SimInfo>,
        val target: TargetSim,
        val shizukuReady: Boolean
    )

    enum class ApplyOutcome {
        SUCCESS,
        SHIZUKU_UNAVAILABLE,
        NO_SIM,
        FAILED
    }

    private data class Optimistic(
        val mode: NetworkMode,
        val target: TargetSim,
        val subIds: List<Int>,
        val expiresAt: Long
    )

    @Volatile
    private var optimistic: Optimistic? = null

    fun isShizukuReady(): Boolean = NetworkModeBinder.isReady()

    /** The current mode and resolved target for the screen and the tile. */
    fun readStatus(
        context: Context,
        target: TargetSim = NetworkModePrefs.target()
    ): Status {
        val ready = isShizukuReady()
        if (!ready) return Status(NetworkMode.UNKNOWN, emptyList(), target, false)

        val sims = resolveSims(target)
        val actual = when {
            sims.isEmpty() -> NetworkMode.UNKNOWN
            target == TargetSim.BOTH && sims.size < 2 -> NetworkMode.UNKNOWN
            else -> readMode(context, target, sims)
        }
        return Status(settleOptimistic(actual, target, sims), sims, target, true)
    }

    /**
     * Keeps a just-applied mode for a short time when the modem has not caught up with the write.
     * Once the readback agrees, the cache is dropped; after the timeout the platform wins.
     */
    private fun settleOptimistic(
        actual: NetworkMode,
        target: TargetSim,
        sims: List<SimInfo>
    ): NetworkMode {
        val pending = optimistic ?: return actual
        if (pending.expiresAt <= System.currentTimeMillis()) {
            optimistic = null
            return actual
        }
        if (pending.target != target || pending.subIds != sims.map { it.subId }) return actual
        if (actual == pending.mode) {
            optimistic = null
            return actual
        }
        return pending.mode
    }

    private fun readMode(context: Context, target: TargetSim, sims: List<SimInfo>): NetworkMode {
        if (target == TargetSim.BOTH) {
            val first = readSingle(context, sims[0].subId)
            val second = readSingle(context, sims[1].subId)
            return if (first != NetworkMode.UNKNOWN && first == second) first else NetworkMode.UNKNOWN
        }
        return readSingle(context, sims[0].subId)
    }

    private fun readSingle(context: Context, subId: Int): NetworkMode {
        if (!isShizukuReady() || !isValidSubId(subId)) return NetworkMode.UNKNOWN
        val viaBinder = NetworkModeBinder.readMode(subId, context.packageName)
        if (viaBinder != null && viaBinder != NetworkMode.UNKNOWN) return viaBinder
        return readLegacySetting(context, subId)
    }

    private fun readLegacySetting(context: Context, subId: Int): NetworkMode {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val native = runCatching {
                Settings.Global.getString(context.contentResolver, "preferred_network_mode$subId")
            }.getOrNull()
            native?.trim()?.toIntOrNull()?.let { return NetworkMode.fromLegacyMode(it) }
        }
        val raw = runShellCommand("settings get global preferred_network_mode$subId")
            ?.trim()
            ?.takeUnless { it.isEmpty() || it.equals("null", ignoreCase = true) }
            ?: return NetworkMode.UNKNOWN
        return NetworkMode.fromLegacyMode(raw.toIntOrNull())
    }

    /** Changes the mode on the selected SIM, or on both SIMs when asked. */
    fun applyMode(
        context: Context,
        mode: NetworkMode,
        target: TargetSim = NetworkModePrefs.target()
    ): ApplyOutcome {
        if (mode == NetworkMode.UNKNOWN) return ApplyOutcome.FAILED
        if (!isShizukuReady()) return ApplyOutcome.SHIZUKU_UNAVAILABLE

        val sims = resolveSims(target)
        val outcome = if (target == TargetSim.BOTH) {
            if (sims.size < 2) return ApplyOutcome.NO_SIM
            val first = applyToSim(context, sims[0], mode)
            val second = applyToSim(context, sims[1], mode)
            when {
                first == ApplyOutcome.SUCCESS && second == ApplyOutcome.SUCCESS -> ApplyOutcome.SUCCESS
                first == ApplyOutcome.SHIZUKU_UNAVAILABLE ||
                    second == ApplyOutcome.SHIZUKU_UNAVAILABLE -> ApplyOutcome.SHIZUKU_UNAVAILABLE

                else -> ApplyOutcome.FAILED
            }
        } else {
            val sim = sims.firstOrNull() ?: return ApplyOutcome.NO_SIM
            applyToSim(context, sim, mode)
        }

        if (outcome == ApplyOutcome.SUCCESS) {
            optimistic = Optimistic(
                mode = mode,
                target = target,
                subIds = sims.map { it.subId },
                expiresAt = System.currentTimeMillis() + OPTIMISTIC_TTL_MS
            )
            updateTile(context)
        }
        return outcome
    }

    private fun applyToSim(context: Context, sim: SimInfo, mode: NetworkMode): ApplyOutcome {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val mask = mode.mask ?: return ApplyOutcome.FAILED
            if (NetworkModeBinder.setMask(sim.subId, mask, context.packageName)) {
                NetworkModeBinder.nudgeUi(sim.subId)
                return ApplyOutcome.SUCCESS
            }
            // The shell verb takes the slot rather than the subscription, and only exists on 12+.
            if (sim.hasSlot) {
                val outputCheck = runShellForSuccess(
                    networkModeShellCommand(sim.slotIndex, mode.binaryMask ?: return ApplyOutcome.FAILED)
                )
                if (outputCheck) {
                    NetworkModeBinder.nudgeUi(sim.subId)
                    return ApplyOutcome.SUCCESS
                }
            }
        } else if (mode.legacyMode >= 0) {
            if (NetworkModeBinder.setLegacy(sim.subId, mode.legacyMode, context.packageName)) {
                NetworkModeBinder.nudgeUi(sim.subId)
                return ApplyOutcome.SUCCESS
            }
        }
        return ApplyOutcome.FAILED
    }

    /** Resolves the target SIMs: the active data SIM for Auto, a slot, or both slots. */
    fun resolveSims(target: TargetSim): List<SimInfo> = when (target) {
        TargetSim.BOTH -> listOfNotNull(resolveSlot(0), resolveSlot(1))
        TargetSim.SIM_1 -> listOfNotNull(resolveSlot(0))
        TargetSim.SIM_2 -> listOfNotNull(resolveSlot(1))
        TargetSim.AUTO -> listOfNotNull(resolveAuto())
    }

    private fun resolveAuto(): SimInfo? {
        var subId = SubscriptionManager.getDefaultDataSubscriptionId()
        var slot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isValidSubId(subId)) {
            runCatching { SubscriptionManager.getSlotIndex(subId) }.getOrDefault(INVALID_SLOT)
        } else {
            INVALID_SLOT
        }

        if (!isValidSlot(slot) || !isValidSubId(subId)) {
            val dump = readSimDump()
            if (!isValidSubId(subId)) {
                val fromSetting = runShellCommand("settings get global multi_sim_data_call")
                    ?.trim()
                    ?.toIntOrNull()
                if (fromSetting != null && isValidSubId(fromSetting)) subId = fromSetting
            }
            val entry = when {
                isValidSubId(subId) -> dump.firstOrNull { it.subId == subId }
                    ?: dump.singleOrNull()?.takeIf { !isValidSlot(slot) }

                dump.size == 1 -> dump.first()
                else -> null
            }
            if (entry != null) {
                subId = entry.subId
                if (!isValidSlot(slot)) slot = entry.slotIndex
            }
        }

        if (!isValidSubId(subId)) return null
        return SimInfo(subId, if (isValidSlot(slot)) slot else INVALID_SLOT)
    }

    private fun resolveSlot(slot: Int): SimInfo? {
        val entry = readSimDump().firstOrNull { it.slotIndex == slot } ?: return null
        return SimInfo(entry.subId, slot)
    }

    private fun readSimDump(): List<SimEntry> = runCatching {
        parseSimDump(runShellCommand("dumpsys isub | grep simSlotIndex="))
    }.getOrDefault(emptyList())

    private fun runShellForSuccess(command: String): Boolean {
        val process = newShellProcess(command) ?: return false
        return try {
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val exit = process.waitFor()
            val ok = shellApplySucceeded(exit, output)
            if (!ok) Diag.warn(TAG, "Shell command failed ($exit): $command: ${output.trim()}")
            ok
        } catch (e: Throwable) {
            Diag.warn(TAG, "Shell command could not run: $command", e)
            false
        } finally {
            runCatching { process.destroy() }
        }
    }

    private fun isValidSubId(subId: Int): Boolean =
        subId >= 0 && subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID

    private fun isValidSlot(slotIndex: Int): Boolean = slotIndex == 0 || slotIndex == 1

    /** Asks the system to draw the network mode tile again after a change. */
    fun updateTile(context: Context) {
        runCatching {
            TileService.requestListeningState(
                context,
                ComponentName(context, NetworkModeTileService::class.java)
            )
        }
    }
}

internal fun networkModeShellCommand(slot: Int, mask: String): String =
    "cmd phone set-allowed-network-types-for-users -s $slot $mask 2>&1"

/**
 * Whether the modern shell fallback really applied the mode.
 *
 * The `cmd phone` verb can print a failure line and still exit with 0, so an exit code alone is
 * not enough. Any failure word in the output is treated as a failed change.
 */
internal fun shellApplySucceeded(exitCode: Int, output: String): Boolean {
    if (exitCode != 0) return false
    val text = output.trim().lowercase(Locale.ROOT)
    if (text.isEmpty()) return true
    return listOf("fail", "error", "exception", "denied", "unknown").none { text.contains(it) }
}
