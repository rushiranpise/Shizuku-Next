package moe.shizuku.manager.manage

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
}
