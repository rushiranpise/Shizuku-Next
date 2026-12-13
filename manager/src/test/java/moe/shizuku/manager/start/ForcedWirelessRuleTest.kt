package moe.shizuku.manager.start

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForcedWirelessRuleTest {

    @Test
    fun `an already-on setting is bounced once after the grace period`() {
        assertFalse(
            ForcedWirelessRule.shouldBounceAlreadyOn(
                writes = 0, passes = ForcedWirelessRule.ALREADY_ON_GRACE_PASSES - 1, bounced = false
            )
        )
        assertTrue(
            ForcedWirelessRule.shouldBounceAlreadyOn(
                writes = 0, passes = ForcedWirelessRule.ALREADY_ON_GRACE_PASSES, bounced = false
            )
        )
        assertFalse(
            ForcedWirelessRule.shouldBounceAlreadyOn(writes = 0, passes = 2000, bounced = true)
        )
    }

    @Test
    fun `a setting the app had to write is left alone`() {
        assertFalse(
            ForcedWirelessRule.shouldBounceAlreadyOn(writes = 1, passes = 2000, bounced = false)
        )
    }
}
