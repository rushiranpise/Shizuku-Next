package moe.shizuku.manager.stealth

import moe.shizuku.manager.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The rules a package name typed in the stealth screen has to follow. */
class PackageNameTest {

    @Test
    fun `a valid package name is accepted`() {
        assertNull("com.example.app".validatePackageName())
        assertNull("com.example.app2".validatePackageName())
    }

    @Test
    fun `spaces around a package name are ignored`() {
        assertNull("  com.example.app  ".validatePackageName())
        assertNull("\tcom.example.app\n".validatePackageName())

        assertEquals(
            R.string.stealth_error_empty_segment,
            "  com..app  ".validatePackageName()
        )
    }

    @Test
    fun `an empty or blank package name is not a mistake`() {
        assertNull("".validatePackageName())
        assertNull("   ".validatePackageName())
    }

    @Test
    fun `empty segments are rejected`() {
        assertEquals(
            R.string.stealth_error_empty_segment,
            "com..app".validatePackageName()
        )
        assertEquals(
            R.string.stealth_error_empty_segment,
            ".com.app".validatePackageName()
        )
        assertEquals(
            R.string.stealth_error_empty_segment,
            "com...app".validatePackageName()
        )
    }

    @Test
    fun `a trailing period is still rejected as ending with a period`() {
        assertEquals(
            R.string.stealth_error_ends_with_period,
            "com.app.".validatePackageName()
        )
        assertEquals(
            R.string.stealth_error_ends_with_period,
            "  com.app.  ".validatePackageName()
        )
    }

    @Test
    fun `the other package name rules still apply`() {
        assertEquals(
            R.string.stealth_error_invalid_characters,
            "com.example app".validatePackageName()
        )
        assertEquals(
            R.string.stealth_error_invalid_characters,
            "com.example-app".validatePackageName()
        )
        assertEquals(
            R.string.stealth_error_segment_starts_with_number,
            "com.1example.app".validatePackageName()
        )
        assertEquals(
            R.string.stealth_error_needs_two_segments,
            "shizuku".validatePackageName()
        )
    }
}
