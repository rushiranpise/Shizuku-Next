package moe.shizuku.manager.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The release body is Markdown plus material the workflow adds, and the update card shows it
 * as plain text. These are the pieces that would otherwise read as raw markup or noise.
 */
class ReleaseNotesTest {

    @Test
    fun `folded chores and the virus report are left out`() {
        val body = """
            ### Fixes

            - **start:** stop the retry loop

            <details>
            <summary>chores (1 change)</summary>

            ### Chores

            - **i18n:** new translations
            </details>

            **Full Changelog**: https://github.com/example/compare/a...b

            ### VirusTotal

            [Scan report](https://www.virustotal.com/example)

            0 malicious, 0 suspicious, 61 undetected
        """.trimIndent()

        assertEquals("Fixes\n\n• start: stop the retry loop", releaseNotesText(body))
    }

    @Test
    fun `markdown markers become plain text`() {
        assertEquals("New Features\n\n• firewall: add Hybrid policies", releaseNotesText("### New Features\r\n\r\n- **firewall:** add Hybrid policies"))
    }

    @Test
    fun `empty notes stay empty`() {
        assertEquals("", releaseNotesText(""))
        assertEquals("", releaseNotesText("\n\n"))
    }
}
