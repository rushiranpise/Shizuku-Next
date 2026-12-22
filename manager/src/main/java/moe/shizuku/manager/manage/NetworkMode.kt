package moe.shizuku.manager.manage

import java.util.Locale

/**
 * Cellular network modes and the identifiers Android uses for them.
 *
 * The supported modes, their allowed-network masks and legacy preferred-network IDs are the
 * telephony values the NetToggle project by Dhangofa uses
 * (https://github.com/Dhangofa/NetToggle). The behavior of this feature is credited to that
 * project; this file is an independent Kotlin implementation for Shizuku Next.
 */
enum class NetworkMode(
    val binaryMask: String?,
    val legacyMode: Int,
    val iconText: String
) {
    UNKNOWN(null, -1, "?"),
    FOUR_G_ONLY("1000000000000", 11, "4G"),
    FIVE_G_ONLY("10000000000000000000", 23, "5G"),
    PREFERRED_5G("11011111101111111111", 33, "P5G"),
    PREFERRED_4G("1011111101111111111", 9, "P4G"),
    PREFERRED_3G("11110101111111111", 0, "P3G"),
    TWO_G_ONLY("1000000000000011", 1, "2G");

    /** The allowed-network bitmask for Android 12 and newer, or null for [UNKNOWN]. */
    val mask: Long? = binaryMask?.toLong(2)

    companion object {
        /**
         * The mode a platform bitmask stands for.
         *
         * An exact match to one of the supported masks is the common case. A ROM that allows a
         * slightly different set of technologies still gets an answer from the presence of 5G
         * and LTE: 5G with LTE is preferred 5G, and LTE with older fallbacks is preferred 4G.
         */
        fun fromMask(bitmask: Long): NetworkMode {
            if (bitmask == 0L) return UNKNOWN
            entries.firstOrNull { it.mask != null && it.mask == bitmask }?.let { return it }

            if ((bitmask and (1L shl 19)) != 0L) {
                return if ((bitmask and (1L shl 12)) == 0L) FIVE_G_ONLY else PREFERRED_5G
            }
            if ((bitmask and (1L shl 12)) != 0L) {
                return if ((bitmask and (1L shl 13)) == 0L && (bitmask and (1L shl 9)) == 0L) {
                    FOUR_G_ONLY
                } else {
                    PREFERRED_4G
                }
            }
            return PREFERRED_3G
        }

        /** The mode a legacy `preferred_network_mode` value stands for. */
        fun fromLegacyMode(legacyMode: Int?): NetworkMode = when (legacyMode) {
            null -> UNKNOWN
            1, 16 -> TWO_G_ONLY
            0, 2, 3, 4, 5, 6, 7, 13, 14, 18, 21 -> PREFERRED_3G
            11 -> FOUR_G_ONLY
            23 -> FIVE_G_ONLY
            33 -> PREFERRED_5G
            8, 9, 10, 12, 15, 17, 19, 20, 22 -> PREFERRED_4G
            in 24..32 -> PREFERRED_5G
            else -> UNKNOWN
        }

        /** Reads a stored mode name, ignoring case and surrounding space. */
        fun fromName(name: String?): NetworkMode {
            val clean = name?.trim()?.uppercase(Locale.ROOT) ?: return UNKNOWN
            return entries.firstOrNull { it.name == clean } ?: UNKNOWN
        }
    }
}

/** Which SIM slot the mode change targets. [value] is the value kept in preferences. */
enum class TargetSim(val value: Int, val slotIndex: Int = -1) {
    AUTO(0),
    SIM_1(1, 0),
    SIM_2(2, 1),
    BOTH(3);

    companion object {
        fun fromValue(value: Int): TargetSim =
            entries.firstOrNull { it.value == value } ?: AUTO
    }
}

/**
 * The modes the quick settings tile steps through, in the order the screen lists them.
 *
 * The default cycle is the safe 4G/5G pair: preferred 5G moves to preferred 4G and back. The
 * screen can add a third mode. At least two and at most three modes are kept, the same limit the
 * tile cycle has in NetToggle.
 */
object NetworkModeCycle {
    const val MIN_MODES = 2
    const val MAX_MODES = 3

    val DEFAULT: List<NetworkMode> = listOf(NetworkMode.PREFERRED_5G, NetworkMode.PREFERRED_4G)

    /** The order the screen shows the switches in, and the order the tile steps through. */
    val selectable: List<NetworkMode> = listOf(
        NetworkMode.FOUR_G_ONLY,
        NetworkMode.FIVE_G_ONLY,
        NetworkMode.PREFERRED_5G,
        NetworkMode.PREFERRED_4G,
        NetworkMode.PREFERRED_3G,
        NetworkMode.TWO_G_ONLY
    )

    enum class Change {
        CHANGED,
        MINIMUM_REACHED,
        MAXIMUM_REACHED,
        INVALID_MODE,
        NO_CHANGE
    }

    data class ChangeResult(val cycle: List<NetworkMode>, val change: Change)

    /** A usable, screen-ordered cycle from [raw], or the default when it is not valid. */
    fun sanitize(raw: List<NetworkMode>?): List<NetworkMode> {
        if (raw == null) return DEFAULT
        val clean = raw
            .filter { it != NetworkMode.UNKNOWN }
            .distinct()
            .sortedBy { mode -> selectable.indexOf(mode).let { if (it < 0) Int.MAX_VALUE else it } }
        return if (clean.size in MIN_MODES..MAX_MODES) clean else DEFAULT
    }

    fun decode(raw: String?): List<NetworkMode> {
        if (raw.isNullOrBlank()) return DEFAULT
        val parsed = raw.split(',').map { NetworkMode.fromName(it) }
        return sanitize(parsed)
    }

    fun encode(cycle: List<NetworkMode>): String =
        sanitize(cycle).joinToString(",") { it.name }

    /** The next mode after [current], starting over at the first mode when it is not in the cycle. */
    fun next(current: NetworkMode, cycle: List<NetworkMode>): NetworkMode {
        val clean = sanitize(cycle)
        val index = clean.indexOf(current)
        return if (index >= 0) clean[(index + 1) % clean.size] else clean.first()
    }

    /** Adds or removes [mode], keeping the cycle within its limits and in screen order. */
    fun setSelected(cycle: List<NetworkMode>, mode: NetworkMode, selected: Boolean): ChangeResult {
        val clean = sanitize(cycle)
        if (mode == NetworkMode.UNKNOWN) return ChangeResult(clean, Change.INVALID_MODE)

        val present = mode in clean
        if (selected == present) return ChangeResult(clean, Change.NO_CHANGE)

        return if (selected) {
            if (clean.size >= MAX_MODES) {
                ChangeResult(clean, Change.MAXIMUM_REACHED)
            } else {
                ChangeResult(sanitize(clean + mode), Change.CHANGED)
            }
        } else {
            if (clean.size <= MIN_MODES) {
                ChangeResult(clean, Change.MINIMUM_REACHED)
            } else {
                ChangeResult(sanitize(clean - mode), Change.CHANGED)
            }
        }
    }
}

/** One subscription row read from `dumpsys isub`. */
data class SimEntry(val subId: Int, val slotIndex: Int)

private val SIM_ID = Regex("""\bid=(-?\d+)""")
private val SIM_SLOT = Regex("""\bsimSlotIndex=(-?\d+)""")

/** Parses the subscription rows from `dumpsys isub` output. */
fun parseSimDump(output: String?): List<SimEntry> {
    if (output.isNullOrBlank()) return emptyList()
    return output.lineSequence()
        .filter { it.contains("simSlotIndex=") && SIM_ID.containsMatchIn(it) }
        .mapNotNull { line ->
            val id = SIM_ID.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            val slot = SIM_SLOT.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            SimEntry(id, slot)
        }
        .distinctBy { it.subId }
        .toList()
}
