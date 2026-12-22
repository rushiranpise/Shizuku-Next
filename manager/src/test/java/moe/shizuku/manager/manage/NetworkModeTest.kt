package moe.shizuku.manager.manage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkModeTest {

    @Test
    fun `mode masks and legacy ids match the reference values`() {
        assertEquals(1L shl 12, NetworkMode.FOUR_G_ONLY.mask)
        assertEquals(1L shl 19, NetworkMode.FIVE_G_ONLY.mask)
        assertEquals(0b11011111101111111111L, NetworkMode.PREFERRED_5G.mask)
        assertEquals(0b1011111101111111111L, NetworkMode.PREFERRED_4G.mask)
        assertEquals(0b11110101111111111L, NetworkMode.PREFERRED_3G.mask)
        assertEquals(0b1000000000000011L, NetworkMode.TWO_G_ONLY.mask)

        assertEquals(11, NetworkMode.FOUR_G_ONLY.legacyMode)
        assertEquals(23, NetworkMode.FIVE_G_ONLY.legacyMode)
        assertEquals(33, NetworkMode.PREFERRED_5G.legacyMode)
        assertEquals(9, NetworkMode.PREFERRED_4G.legacyMode)
        assertEquals(0, NetworkMode.PREFERRED_3G.legacyMode)
        assertEquals(1, NetworkMode.TWO_G_ONLY.legacyMode)
        assertEquals(-1, NetworkMode.UNKNOWN.legacyMode)
        assertEquals(null, NetworkMode.UNKNOWN.mask)
    }

    @Test
    fun `a platform bitmask maps to a mode by exact match then by its technologies`() {
        assertEquals(NetworkMode.FOUR_G_ONLY, NetworkMode.fromMask(NetworkMode.FOUR_G_ONLY.mask!!))
        assertEquals(NetworkMode.FIVE_G_ONLY, NetworkMode.fromMask(NetworkMode.FIVE_G_ONLY.mask!!))
        assertEquals(NetworkMode.PREFERRED_5G, NetworkMode.fromMask(NetworkMode.PREFERRED_5G.mask!!))
        assertEquals(NetworkMode.PREFERRED_4G, NetworkMode.fromMask(NetworkMode.PREFERRED_4G.mask!!))
        assertEquals(NetworkMode.PREFERRED_3G, NetworkMode.fromMask(NetworkMode.PREFERRED_3G.mask!!))
        assertEquals(NetworkMode.TWO_G_ONLY, NetworkMode.fromMask(NetworkMode.TWO_G_ONLY.mask!!))

        // 5G without LTE is 5G only; 5G with LTE is preferred 5G.
        assertEquals(
            NetworkMode.FIVE_G_ONLY,
            NetworkMode.fromMask((1L shl 19) or (1L shl 14))
        )
        assertEquals(
            NetworkMode.PREFERRED_5G,
            NetworkMode.fromMask((1L shl 19) or (1L shl 12) or (1L shl 14))
        )

        // LTE without UMTS or CDMA fallback is 4G only; with a fallback it is preferred 4G.
        assertEquals(
            NetworkMode.FOUR_G_ONLY,
            NetworkMode.fromMask((1L shl 12) or (1L shl 14))
        )
        assertEquals(
            NetworkMode.PREFERRED_4G,
            NetworkMode.fromMask((1L shl 12) or (1L shl 13))
        )
        assertEquals(
            NetworkMode.PREFERRED_4G,
            NetworkMode.fromMask((1L shl 12) or (1L shl 9))
        )

        assertEquals(NetworkMode.PREFERRED_3G, NetworkMode.fromMask(1L shl 10))
        assertEquals(NetworkMode.UNKNOWN, NetworkMode.fromMask(0L))
    }

    @Test
    fun `legacy preferred network ids map to the same modes`() {
        assertEquals(NetworkMode.TWO_G_ONLY, NetworkMode.fromLegacyMode(1))
        assertEquals(NetworkMode.TWO_G_ONLY, NetworkMode.fromLegacyMode(16))
        assertEquals(NetworkMode.PREFERRED_3G, NetworkMode.fromLegacyMode(0))
        assertEquals(NetworkMode.PREFERRED_3G, NetworkMode.fromLegacyMode(2))
        assertEquals(NetworkMode.PREFERRED_3G, NetworkMode.fromLegacyMode(21))
        assertEquals(NetworkMode.FOUR_G_ONLY, NetworkMode.fromLegacyMode(11))
        assertEquals(NetworkMode.FIVE_G_ONLY, NetworkMode.fromLegacyMode(23))
        assertEquals(NetworkMode.PREFERRED_5G, NetworkMode.fromLegacyMode(33))
        assertEquals(NetworkMode.PREFERRED_4G, NetworkMode.fromLegacyMode(9))
        assertEquals(NetworkMode.PREFERRED_4G, NetworkMode.fromLegacyMode(22))
        assertEquals(NetworkMode.PREFERRED_5G, NetworkMode.fromLegacyMode(24))
        assertEquals(NetworkMode.PREFERRED_5G, NetworkMode.fromLegacyMode(32))
        assertEquals(NetworkMode.UNKNOWN, NetworkMode.fromLegacyMode(99))
        assertEquals(NetworkMode.UNKNOWN, NetworkMode.fromLegacyMode(null))
    }

    @Test
    fun `a stored name reads back ignoring case and space`() {
        assertEquals(NetworkMode.PREFERRED_5G, NetworkMode.fromName(" preferred_5g "))
        assertEquals(NetworkMode.TWO_G_ONLY, NetworkMode.fromName("two_g_only"))
        assertEquals(NetworkMode.UNKNOWN, NetworkMode.fromName("bogus"))
        assertEquals(NetworkMode.UNKNOWN, NetworkMode.fromName(null))
    }

    @Test
    fun `the default cycle toggles between preferred 5g and preferred 4g`() {
        assertEquals(
            listOf(NetworkMode.PREFERRED_5G, NetworkMode.PREFERRED_4G),
            NetworkModeCycle.DEFAULT
        )
        assertEquals(
            NetworkMode.PREFERRED_4G,
            NetworkModeCycle.next(NetworkMode.PREFERRED_5G, NetworkModeCycle.DEFAULT)
        )
        assertEquals(
            NetworkMode.PREFERRED_5G,
            NetworkModeCycle.next(NetworkMode.PREFERRED_4G, NetworkModeCycle.DEFAULT)
        )
        // A mode outside the cycle starts the cycle from its first entry.
        assertEquals(
            NetworkMode.PREFERRED_5G,
            NetworkModeCycle.next(NetworkMode.FIVE_G_ONLY, NetworkModeCycle.DEFAULT)
        )
    }

    @Test
    fun `a three mode cycle wraps in screen order`() {
        val cycle = listOf(
            NetworkMode.FIVE_G_ONLY,
            NetworkMode.PREFERRED_5G,
            NetworkMode.PREFERRED_4G
        )
        assertEquals(NetworkMode.PREFERRED_5G, NetworkModeCycle.next(NetworkMode.FIVE_G_ONLY, cycle))
        assertEquals(NetworkMode.PREFERRED_4G, NetworkModeCycle.next(NetworkMode.PREFERRED_5G, cycle))
        assertEquals(NetworkMode.FIVE_G_ONLY, NetworkModeCycle.next(NetworkMode.PREFERRED_4G, cycle))
    }

    @Test
    fun `an invalid cycle falls back to the default`() {
        assertEquals(NetworkModeCycle.DEFAULT, NetworkModeCycle.sanitize(null))
        assertEquals(
            NetworkModeCycle.DEFAULT,
            NetworkModeCycle.sanitize(listOf(NetworkMode.PREFERRED_5G))
        )
        assertEquals(
            NetworkModeCycle.DEFAULT,
            NetworkModeCycle.sanitize(
                listOf(NetworkMode.PREFERRED_5G, NetworkMode.PREFERRED_5G)
            )
        )
        assertEquals(
            NetworkModeCycle.DEFAULT,
            NetworkModeCycle.sanitize(
                listOf(
                    NetworkMode.FOUR_G_ONLY,
                    NetworkMode.FIVE_G_ONLY,
                    NetworkMode.PREFERRED_5G,
                    NetworkMode.PREFERRED_4G
                )
            )
        )
        assertEquals(
            NetworkModeCycle.DEFAULT,
            NetworkModeCycle.sanitize(
                listOf(NetworkMode.PREFERRED_5G, NetworkMode.UNKNOWN)
            )
        )
        val custom = listOf(NetworkMode.FOUR_G_ONLY, NetworkMode.FIVE_G_ONLY)
        assertEquals(custom, NetworkModeCycle.sanitize(custom))
        assertEquals(custom, NetworkModeCycle.decode(NetworkModeCycle.encode(custom)))
        assertTrue(NetworkModeCycle.decode("").isNotEmpty())
    }

    @Test
    fun `a cycle is kept in the same order the screen shows`() {
        assertEquals(
            listOf(NetworkMode.FOUR_G_ONLY, NetworkMode.TWO_G_ONLY),
            NetworkModeCycle.sanitize(
                listOf(NetworkMode.TWO_G_ONLY, NetworkMode.FOUR_G_ONLY)
            )
        )
    }

    @Test
    fun `cycle selection enforces the two to three mode limit in screen order`() {
        val two = NetworkModeCycle.DEFAULT

        val added = NetworkModeCycle.setSelected(two, NetworkMode.FIVE_G_ONLY, true)
        assertEquals(NetworkModeCycle.Change.CHANGED, added.change)
        assertEquals(
            listOf(
                NetworkMode.FIVE_G_ONLY,
                NetworkMode.PREFERRED_5G,
                NetworkMode.PREFERRED_4G
            ),
            added.cycle
        )

        val full = NetworkModeCycle.setSelected(added.cycle, NetworkMode.FOUR_G_ONLY, true)
        assertEquals(NetworkModeCycle.Change.MAXIMUM_REACHED, full.change)
        assertEquals(added.cycle, full.cycle)

        val removed = NetworkModeCycle.setSelected(added.cycle, NetworkMode.FIVE_G_ONLY, false)
        assertEquals(NetworkModeCycle.Change.CHANGED, removed.change)
        assertEquals(two, removed.cycle)

        val minimum = NetworkModeCycle.setSelected(two, NetworkMode.PREFERRED_4G, false)
        assertEquals(NetworkModeCycle.Change.MINIMUM_REACHED, minimum.change)
        assertEquals(two, minimum.cycle)

        val same = NetworkModeCycle.setSelected(two, NetworkMode.PREFERRED_4G, true)
        assertEquals(NetworkModeCycle.Change.NO_CHANGE, same.change)
        assertEquals(two, same.cycle)

        val invalid = NetworkModeCycle.setSelected(two, NetworkMode.UNKNOWN, true)
        assertEquals(NetworkModeCycle.Change.INVALID_MODE, invalid.change)
        assertEquals(two, invalid.cycle)
    }

    @Test
    fun `a target sim value reads back with auto as the default`() {
        assertEquals(TargetSim.AUTO, TargetSim.fromValue(0))
        assertEquals(TargetSim.SIM_1, TargetSim.fromValue(1))
        assertEquals(TargetSim.SIM_2, TargetSim.fromValue(2))
        assertEquals(TargetSim.BOTH, TargetSim.fromValue(3))
        assertEquals(TargetSim.AUTO, TargetSim.fromValue(42))
        assertEquals(0, TargetSim.SIM_1.slotIndex)
        assertEquals(1, TargetSim.SIM_2.slotIndex)
    }

    @Test
    fun `dumpsys isub rows parse into subscriptions`() {
        val dump = """
            SubscriptionInfoInternal:
            [SubscriptionInfoInternal: id=1 iccid=8914 simSlotIndex=0 displayName=Verizon carrierName=Verizon  isOpportunistic=0]
            [SubscriptionInfoInternal: id=3 iccid=8901 simSlotIndex=1 displayName=T-Mobile Wi-Fi Calling carrierName=T-Mobile Wi-Fi Calling  isOpportunistic=0]
            [SubscriptionInfoInternal: id=4 iccid=null simSlotIndex=-1 displayName=null carrierName=null  isOpportunistic=0]
            no subscription fields here
            [SubscriptionInfoInternal: id=1 iccid=8914 simSlotIndex=0 displayName=Verizon carrierName=Verizon  isOpportunistic=0]
        """.trimIndent()

        val entries = parseSimDump(dump)
        assertEquals(3, entries.size)
        assertEquals(SimEntry(1, 0), entries[0])
        assertEquals(SimEntry(3, 1), entries[1])
        assertEquals(SimEntry(4, -1), entries[2])
        assertTrue(parseSimDump(null).isEmpty())
        assertTrue(parseSimDump("").isEmpty())
        assertTrue(parseSimDump("nothing useful").isEmpty())
    }

    @Test
    fun `the shell fallback command and its result are checked`() {
        assertEquals(
            "cmd phone set-allowed-network-types-for-users -s 1 1011111101111111111 2>&1",
            networkModeShellCommand(1, "1011111101111111111")
        )
        assertTrue(shellApplySucceeded(0, ""))
        assertTrue(shellApplySucceeded(0, "completed"))
        assertFalse(shellApplySucceeded(0, "set-allowed-network-types-for-users failed"))
        assertFalse(shellApplySucceeded(1, "completed"))
        assertFalse(shellApplySucceeded(0, "SecurityException: denied"))
        assertFalse(shellApplySucceeded(0, "unknown command"))
    }
}
