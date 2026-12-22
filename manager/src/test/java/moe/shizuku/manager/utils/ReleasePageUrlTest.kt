package moe.shizuku.manager.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/** The page a failed in-app update sends the user to for a manual download. */
class ReleasePageUrlTest {

    @Test
    fun `the release page is the html url GitHub reports`() {
        val page = "https://github.com/rushiranpise/Shizuku-Next/releases/tag/v14.0.47-next"
        assertEquals(page, releasePageUrlFrom(page))
    }

    @Test
    fun `a release without a page falls back to the latest release`() {
        assertEquals(UpdateHelper.LATEST_RELEASE_URL, releasePageUrlFrom(null))
        assertEquals(UpdateHelper.LATEST_RELEASE_URL, releasePageUrlFrom(""))
        assertEquals(UpdateHelper.LATEST_RELEASE_URL, releasePageUrlFrom("   "))
    }

    @Test
    fun `only an https page is followed`() {
        assertEquals(
            UpdateHelper.LATEST_RELEASE_URL,
            releasePageUrlFrom("http://github.com/rushiranpise/Shizuku-Next/releases/latest")
        )
        assertEquals(
            UpdateHelper.LATEST_RELEASE_URL,
            releasePageUrlFrom("javascript:alert(1)")
        )
        assertEquals(
            "https://github.com/rushiranpise/Shizuku-Next/releases/tag/v14.0.47-next",
            releasePageUrlFrom("  https://github.com/rushiranpise/Shizuku-Next/releases/tag/v14.0.47-next  ")
        )
    }
}
