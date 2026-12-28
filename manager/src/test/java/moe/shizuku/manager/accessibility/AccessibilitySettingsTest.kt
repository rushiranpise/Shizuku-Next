package moe.shizuku.manager.accessibility

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two forms an accessibility service can be written in.
 *
 * Android 17 stores some entries as `pkg/.Class` and others as `pkg/pkg.Class`. The page and the
 * keep-alive both compare these strings, so the same service has to come out of both forms as one
 * id.
 */
class AccessibilitySettingsTest {

    @Test
    fun `a short class is expanded to the long component form`() {
        assertEquals(
            "com.x8bit.bitwarden/com.x8bit.bitwarden.Accessibility.AccessibilityService",
            canonicalAccessibilityId(
                "com.x8bit.bitwarden/.Accessibility.AccessibilityService"
            )
        )
    }

    @Test
    fun `a long class is already canonical`() {
        assertEquals(
            "com.x8bit.bitwarden/com.x8bit.bitwarden.Accessibility.AccessibilityService",
            canonicalAccessibilityId(
                "com.x8bit.bitwarden/com.x8bit.bitwarden.Accessibility.AccessibilityService"
            )
        )
    }

    @Test
    fun `a value without a package and class is left alone`() {
        assertEquals("", canonicalAccessibilityId(""))
        assertEquals("not-a-component", canonicalAccessibilityId("not-a-component"))
        assertEquals("pkg/", canonicalAccessibilityId("pkg/"))
        assertEquals("/Class", canonicalAccessibilityId("/Class"))
        assertEquals("pkg/Other", canonicalAccessibilityId("pkg/Other"))
    }

    @Test
    fun `active call and ringtone audio modes pause accessibility restore`() {
        assertTrue(isCallAudioMode(AudioManager.MODE_IN_CALL))
        assertTrue(isCallAudioMode(AudioManager.MODE_IN_COMMUNICATION))
        assertTrue(isCallAudioMode(AudioManager.MODE_RINGTONE))
        assertFalse(isCallAudioMode(AudioManager.MODE_NORMAL))
        assertFalse(isCallAudioMode(AudioManager.MODE_CALL_SCREENING))
    }
}
