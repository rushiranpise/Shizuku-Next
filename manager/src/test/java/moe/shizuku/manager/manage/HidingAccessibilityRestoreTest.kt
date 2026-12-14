package moe.shizuku.manager.manage

import moe.shizuku.manager.manage.Hiding.restoredServicesMatch
import moe.shizuku.manager.manage.Hiding.restoredShellServicesMatch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HidingAccessibilityRestoreTest {

    @Test
    fun `equivalent lists can be reordered shortened and deduplicated`() {
        val saved = ":pkg/.One::other.app/other.app.Two:pkg/pkg.One:"
        val actual = "other.app/.Two:pkg/pkg.One"
        assertTrue(restoredServicesMatch(saved, actual))
        assertTrue(restoredShellServicesMatch(actual, "[$saved\n]"))
    }

    @Test
    fun `missing extra or different services fail verification`() {
        val saved = "pkg/.One:pkg/.Two"
        assertFalse(restoredServicesMatch(saved, "pkg/.One"))
        assertFalse(restoredServicesMatch(saved, "$saved:pkg/.Three"))
        assertFalse(restoredServicesMatch(saved, "pkg/.One:other/.Two"))
        assertFalse(restoredServicesMatch(saved, ""))
        assertFalse(restoredServicesMatch(saved, null))
    }

    @Test
    fun `malformed entries fail even when present on both sides`() {
        for (bad in listOf("bad", "/Class", "pkg/", "pkg/.", "pkg/.A/B", "pkg/..A", " ")) {
            val malformed = "pkg/.One:$bad"
            assertFalse(bad, restoredServicesMatch("pkg/.One", malformed))
            assertFalse(bad, restoredServicesMatch(malformed, malformed))
        }
    }

    @Test
    fun `an empty list and an unset key are distinct`() {
        assertTrue(restoredServicesMatch("::", ""))
        assertFalse(restoredServicesMatch("", null))
        assertFalse(restoredServicesMatch(null, ""))
        assertTrue(restoredShellServicesMatch("::", "[\n]"))
        assertTrue(restoredShellServicesMatch(null, "[null\n]"))
        assertFalse(restoredShellServicesMatch(null, "[\n]"))
        assertFalse(restoredShellServicesMatch("", "[null\n]"))
    }

    @Test
    fun `a failed or incomplete shell read confirms neither an empty list nor deletion`() {
        for (output in listOf(null, "[", "[]", "[null\n")) {
            assertFalse(restoredShellServicesMatch("", output))
            assertFalse(restoredShellServicesMatch(null, output))
        }
    }
}
