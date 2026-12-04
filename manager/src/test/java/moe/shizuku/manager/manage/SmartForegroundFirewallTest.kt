package moe.shizuku.manager.manage

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartForegroundFirewallTest {
    private val header = "ACTIVITY MANAGER TOP-RESUMED (dumpsys activity top-resumed)"

    @Test
    fun `the activity belongs to the resumed user's copy of the package`() {
        val output = """
            $header
            packageName=com.example.browser processName=com.example.browser:private
            launchedFromUid=1000 launchedFromPackage=android launchedFromFeature=null userId=10
            app=ProcessRecord{692a2b 3210:com.example.browser:private/u10a72}
        """.trimIndent()
        assertEquals(
            SmartForegroundFirewall.ForegroundApp(10, "com.example.browser"),
            SmartForegroundFirewall.foregroundApp(output)
        )
    }

    @Test
    fun `missing or malformed task state never falls back to the owner`() {
        assertNull(SmartForegroundFirewall.foregroundApp(null))
        assertNull(SmartForegroundFirewall.foregroundApp(header))
        assertNull(
            SmartForegroundFirewall.foregroundApp(
                "$header\npackageName=com.example.browser processName=com.example.browser\n" +
                    "launchedFromUid=1000 launchedFromPackage=android userId=unknown"
            )
        )
    }

    @Test
    fun `an activity mentioned later in the dump cannot become the foreground target`() {
        val output = """
            $header
            packageName=com.example.reader processName=com.example.reader
            launchedFromUid=1000 launchedFromPackage=android launchedFromFeature=null userId=0
            packageName=com.example.browser processName=com.example.browser
            launchedFromUid=1000 launchedFromPackage=android launchedFromFeature=null userId=10
        """.trimIndent()
        assertEquals(
            SmartForegroundFirewall.ForegroundApp(0, "com.example.reader"),
            SmartForegroundFirewall.foregroundApp(output)
        )
    }

    @Test
    fun `hybrid applies each policy independently and matches the exact profile`() {
        val selected = mapOf(
            "com.example.blocked" to FirewallAppMode.ALWAYS_BLOCK,
            "10:com.example.focus" to FirewallAppMode.FOREGROUND_ONLY,
            "com.example.other" to FirewallAppMode.FOREGROUND_ONLY
        )
        assertEquals(
            "10:com.example.focus",
            SmartForegroundFirewall.exceptionKey(selected, "10:com.example.focus", unlocked = true)
        )
        for (focus in listOf("com.example.focus", "com.example.blocked", null)) {
            assertNull(SmartForegroundFirewall.exceptionKey(selected, focus, unlocked = true))
        }
        assertNull(SmartForegroundFirewall.exceptionKey(selected, "10:com.example.focus", unlocked = false))
    }

    @Test
    fun `a saved screen-lock policy falls back to always block`() {
        assertEquals(FirewallAppMode.ALWAYS_BLOCK, SmartForegroundFirewall.decodeAppMode("SCREEN_LOCK"))
        assertEquals(
            FirewallAppMode.FOREGROUND_ONLY,
            SmartForegroundFirewall.decodeAppMode("FOREGROUND_ONLY")
        )
    }

    @Test
    fun `recovery reads a single exception and an older hybrid batch`() {
        val first = listOf("com.example.screen", "10123", "9")
        val second = listOf("10:com.example.focus", "1010123", "12")
        val firstRule = SmartForegroundFirewall.ExceptionRule("com.example.screen", 10123, 9)
        val secondRule = SmartForegroundFirewall.ExceptionRule("10:com.example.focus", 1010123, 12)

        assertEquals(setOf(firstRule), SmartForegroundFirewall.decodeRules(first))
        assertEquals(setOf(firstRule, secondRule), SmartForegroundFirewall.decodeRules(first + second))
    }

    @Test(expected = IOException::class)
    fun `a truncated hybrid record cannot be treated as restored`() {
        SmartForegroundFirewall.decodeRules(listOf("com.example.screen", "10123", "9", "10:com.example.focus"))
    }
}
