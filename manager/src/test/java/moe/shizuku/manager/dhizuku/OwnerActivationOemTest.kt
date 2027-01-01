package moe.shizuku.manager.dhizuku

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ColorOS/OxygenOS/Realme UI report their signature whitelist rejection as precondition 99. */
class OwnerActivationOemTest {
    @Test
    fun oplusPrecondition99IsRecognised() {
        val output =
            "Exception occurred while executing 'set-device-owner':\n" +
                "java.lang.IllegalStateException: Unexpected @ProvisioningPreCondition: 99\n" +
                "\tat com.android.server.devicepolicy.DevicePolicyManagerService.enforceCanSetDeviceOwnerLocked"
        assertTrue(OwnerActivation.isOemOwnerRestricted(output))
    }

    @Test
    fun otherFailuresKeepTheirOwnDialog() {
        assertFalse(
            OwnerActivation.isOemOwnerRestricted(
                "Not allowed to set the device owner because there are already some accounts on the device."
            )
        )
    }
}
