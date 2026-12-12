package moe.shizuku.manager.manage

import org.junit.Assert.assertEquals
import org.junit.Test

class RotationRestoreTest {

    @Test
    fun `a locked rotation is put back as the two words it is`() {
        assertEquals(
            listOf(
                "wm fixed-to-user-rotation default",
                "settings put system accelerometer_rotation 0",
                "settings put system user_rotation 1",
                "wm user-rotation lock 1"
            ),
            RotationOverride.restoreCommands("default", "0", "1", "lock 1")
        )
    }

    @Test
    fun `anything those commands do not print is not put back`() {
        assertEquals(
            emptyList<String>(),
            RotationOverride.restoreCommands("a; reboot", "0; reboot", "$(id)", "lock 1; reboot")
        )
    }
}
