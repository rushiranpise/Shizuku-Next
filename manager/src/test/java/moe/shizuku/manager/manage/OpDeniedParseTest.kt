package moe.shizuku.manager.manage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What `cmd appops query-op` printed, read as package names.
 *
 * Issue #51 is why this exists. A screen said "1 blocked" over an empty list, and a tile grew a
 * dot for a feature that had never been used: `query-op` had answered with a *message* rather
 * than a name - a platform with no such op prints one - and every non-empty line was taken for
 * a package, which is a name that no list can show.
 */
class OpDeniedParseTest {

    @Test
    fun `autostart dump distinguishes a secondary user UID override from package modes and query errors`() {
        val header = "Current AppOps Service state:\n  Settings:\n"
        val uid = AutoStartGate.appOpsUidLabel(1_001_000)
        assertEquals("u10s1000", uid)
        assertEquals(
            mapOf((uid to null) to "ignore", (uid to "android") to "allow"),
            AutoStartGate.parseDump(header + "  Uid $uid:\n    RUN_ANY_IN_BACKGROUND: mode=ignore\n" +
                "    Package android:\n      RUN_ANY_IN_BACKGROUND (allow):\n" +
                "        RUN_ANY_IN_BACKGROUND=[\n          Access: cached\n        ]")
        )
        assertEquals(emptyMap<Pair<String, String?>, String>(), AutoStartGate.parseDump(header))
        assertNull(AutoStartGate.parseDump(header + "  Uid $uid:\n    70: mode=deny"))
    }

    @Test
    fun `the Android 17 autostart dump header is understood`() {
        val dump = "AppOps Service state:\n  Settings:\n    top_state_settle_time=+5s0ms\n\n" +
            "  Uid u0a123:\n    state=cch\n    Package com.example.one:\n" +
            "      RUN_ANY_IN_BACKGROUND (ignore):"
        assertEquals(
            mapOf(("u0a123" to "com.example.one") to "ignore"), AutoStartGate.parseDump(dump)
        )
        assertNull(AutoStartGate.parseDump("Some other state:\n  Settings:\n"))
    }

    @Test
    fun `the mode an app was restricted with is kept for arming again`() {
        fun mode(value: String?) = AutoStartGate.Mode(value, uidWide = false)
        assertEquals(
            // The first was already allowed by an interrupted disarm, so only the record knows it.
            mapOf("a.one" to "ignore", "a.two" to "foreground"),
            AutoStartGate.modesToKeep(
                mapOf("a.one" to "ignore", "a.three" to "ignore"),
                mapOf(
                    "a.one" to mode("allow"), "a.two" to mode("foreground"),
                    "a.three" to mode("deny"), "a.four" to mode(null)
                )
            )
        )
    }

    @Test
    fun `only allow or an absent mode permits background autostart`() {
        assertTrue(AutoStartGate.Mode("foreground", uidWide = true).blocked)
        assertTrue(AutoStartGate.Mode("foreground", uidWide = false).blocked)
        assertTrue(AutoStartGate.Mode("default", uidWide = false).blocked)
        assertFalse(AutoStartGate.Mode("allow", uidWide = false).blocked)
        assertFalse(AutoStartGate.Mode(null, uidWide = false).blocked)
    }

    @Test
    fun `package names come back as themselves`() {
        assertEquals(
            setOf("com.example.one", "com.example.two"),
            PackageTools.parseOpDenied("com.example.one\ncom.example.two\n")
        )
    }

    @Test
    fun `a message is not a package`() {
        assertTrue(
            PackageTools.parseOpDenied("Error: Unknown operation string: RUN_ANY_IN_BACKGROUND")
                .isEmpty()
        )
    }

    @Test
    fun `a line that is only part of a sentence is not a package`() {
        assertTrue(PackageTools.parseOpDenied("No operations.").isEmpty())
    }

    @Test
    fun `surrounding whitespace is trimmed and blank lines dropped`() {
        assertEquals(
            setOf("com.example.one"),
            PackageTools.parseOpDenied("\n  com.example.one  \n\n")
        )
    }

    @Test
    fun `an interior tab is not a package name`() {
        assertTrue(PackageTools.parseOpDenied("com.example\tone").isEmpty())
    }

    @Test
    fun `nothing printed is nothing denied`() {
        assertTrue(PackageTools.parseOpDenied(null).isEmpty())
        assertTrue(PackageTools.parseOpDenied("").isEmpty())
    }
}
