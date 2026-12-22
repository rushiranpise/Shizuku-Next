package moe.shizuku.manager.utils

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How a GitHub release list becomes the release the app offers to install. */
class UpdateReleaseSelectionTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun releases(payload: String) =
        json.decodeFromString<List<UpdateHelper.GitHubRelease>>(payload.trimIndent())

    private val payload = """
        [
          {
            "tag_name": "v14.0.47-next",
            "prerelease": false,
            "html_url": "https://github.com/rushiranpise/Shizuku-Next/releases/tag/v14.0.47-next",
            "body": "release notes",
            "assets": [
              {
                "name": "shizuku-v14.0.47-next-debug.apk",
                "browser_download_url": "https://example.test/debug.apk",
                "digest": "sha256:debug"
              },
              {
                "name": "shizuku-next.apk",
                "browser_download_url": "https://example.test/next.apk",
                "digest": "sha256:release"
              }
            ]
          },
          {
            "tag_name": "v14.0.48-beta-next",
            "prerelease": true,
            "assets": [
              {
                "name": "shizuku-next.apk",
                "browser_download_url": "https://example.test/beta.apk",
                "digest": "sha256:beta"
              }
            ]
          },
          {
            "tag_name": "v14.0.46-next",
            "prerelease": false,
            "html_url": null,
            "assets": [
              {
                "name": "shizuku-next.apk",
                "browser_download_url": "https://example.test/old.apk",
                "digest": "sha256:old"
              }
            ]
          }
        ]
    """

    @Test
    fun `stable picks the highest non-prerelease and the non-debug apk`() {
        val release = chooseRelease(releases(payload), includePrereleases = false)
        assertEquals("14.0.47", release?.version?.toString())
        assertEquals("shizuku-next.apk", release?.filename)
        assertEquals("https://example.test/next.apk", release?.url)
        assertEquals("sha256:release", release?.digest)
        assertEquals("release notes", release?.notes)
        assertEquals(
            "https://github.com/rushiranpise/Shizuku-Next/releases/tag/v14.0.47-next",
            release?.releasePageUrl
        )
    }

    @Test
    fun `dev also considers prereleases`() {
        val release = chooseRelease(releases(payload), includePrereleases = true)
        assertEquals("14.0.48", release?.version?.toString())
        assertEquals("https://example.test/beta.apk", release?.url)
    }

    @Test
    fun `a null or missing html url falls back to the latest release page`() {
        val release = chooseRelease(
            releases(payload).filter { it.tag_name == "v14.0.46-next" },
            includePrereleases = false
        )
        assertEquals("14.0.46", release?.version?.toString())
        assertEquals(UpdateHelper.LATEST_RELEASE_URL, release?.releasePageUrl)
    }

    @Test
    fun `a release with no apk is skipped`() {
        val noApk = releases(
            """
            [
              {
                "tag_name": "v14.0.49-next",
                "prerelease": false,
                "html_url": "https://github.com/rushiranpise/Shizuku-Next/releases/tag/v14.0.49-next",
                "assets": []
              }
            ]
            """
        )
        assertNull(chooseRelease(noApk, includePrereleases = false))
    }
}
