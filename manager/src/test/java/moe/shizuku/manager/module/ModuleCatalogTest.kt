package moe.shizuku.manager.module

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How the module list is put together out of GitHub's answers.
 *
 * One repository is one module however many topics it carries, and each topic is a separate search -
 * so the same module arrives more than once, and a list that added the answers up would show it once
 * per topic. These hold the merge to one entry per repository, and hold the topics to the names
 * GitHub actually matches.
 */
class ModuleCatalogTest {

    private fun repo(fullName: String, stars: Int = 0) = ModuleRepo(fullName = fullName, stars = stars)

    @Test
    fun `one repository tagged for two platforms is listed once`() {
        val merged = ModuleCatalog.mergeModules(
            listOf(repo("author/module", stars = 5), repo("other/one")),
            listOf(repo("author/module", stars = 5), repo("other/two"))
        )

        assertEquals(
            listOf("author/module", "other/one", "other/two"),
            merged.map { it.fullName }
        )
    }

    @Test
    fun `a name differing only in case is the same repository`() {
        val merged = ModuleCatalog.mergeModules(
            listOf(repo("Author/Module")),
            listOf(repo("author/module"))
        )

        assertEquals(1, merged.size)
        assertEquals("Author/Module", merged.first().fullName)
    }

    @Test
    fun `the first answer for a repository is the one kept`() {
        val merged = ModuleCatalog.mergeModules(
            listOf(repo("author/module", stars = 3)),
            listOf(repo("author/module", stars = 99))
        )

        assertEquals(3, merged.single().stars)
    }

    @Test
    fun `finding nothing is an empty list rather than a failure`() {
        assertTrue(ModuleCatalog.mergeModules(emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `the topics are the format's name and this app's, spelled the way GitHub matches`() {
        assertTrue(ModuleCatalog.MODULE_TOPICS.contains(ModuleCatalog.MODULE_TOPIC))
        assertTrue(ModuleCatalog.MODULE_TOPICS.contains("shizuku-modules"))
        assertTrue(ModuleCatalog.MODULE_TOPICS.contains("shizuku-next-modules"))

        // A topic is lower case with hyphens on GitHub: a name typed with a capital, or with a
        // space in it, finds nothing at all and would look like a list that had no modules.
        assertTrue(ModuleCatalog.MODULE_TOPICS.all { topic -> topic == topic.lowercase() })
        assertTrue(ModuleCatalog.MODULE_TOPICS.none { topic -> topic.contains(' ') })
    }

    @Test
    fun `GitHub API calls add only an API capable mirror`() {
        val url = "https://api.github.com/search/repositories?q=shizuku&per_page=1"

        assertEquals(
            listOf(url, "https://gh-proxy.com/$url"),
            ModuleCatalog.candidateUrls(url)
        )
    }

    @Test
    fun `GitHub files add the file mirrors`() {
        val url = "https://raw.githubusercontent.com/author/module/main/module.prop"

        assertEquals(
            listOf(
                url,
                "https://gh-proxy.com/$url",
                "https://ghfast.top/$url",
                "https://ghproxy.net/$url"
            ),
            ModuleCatalog.candidateUrls(url)
        )
    }

    @Test
    fun `non GitHub URLs are left alone`() {
        val url = "https://example.com/module.prop"

        assertEquals(listOf(url), ModuleCatalog.candidateUrls(url))
    }

    @Test
    fun `reviewed dsh Go release replaces the directory date version and download together`() {
        val repository = "ccch1mneyyy/dsh-Go"
        val downloads = "https://github.com/$repository/releases/download"
        val snapshot = ModuleRepo(
            fullName = repository,
            updatedAt = "2026-12-05T11:12:07Z",
            release = ModuleRepo.RepoRelease(
                tag = "v1.6.1",
                publishedAt = "2026-12-01T02:23:37Z",
                apkUrl = "$downloads/v1.6.1/dsh-go-1.6.1-arm64.apk",
            )
        )
        val official = ModuleCatalog.decodeAppRelease(
            """
            [
              {
                "tag_name": "source-only",
                "name": null,
                "published_at": "2026-12-06T08:00:00Z",
                "assets": [{
                  "name": "source.zip",
                  "browser_download_url": "$downloads/source-only/source.zip"
                }]
              },
              {
                "tag_name": "v1.7.0-run.1",
                "prerelease": true,
                "published_at": "2026-12-06T06:37:42Z",
                "assets": [{
                  "name": "dsh-run-1.7.0-run.1-arm64.apk",
                  "browser_download_url": "$downloads/v1.7.0-run.1/dsh-run-1.7.0-run.1-arm64.apk"
                }]
              },
              {
                "tag_name": "v1.7.0",
                "name": "DSH Go 1.7.0",
                "created_at": "2026-12-05T16:57:04Z",
                "published_at": "2026-12-05T17:22:01Z",
                "assets": [{
                  "name": "dsh-go-1.7.0-arm64.apk",
                  "browser_download_url": "$downloads/v1.7.0/dsh-go-1.7.0-arm64.apk"
                }]
              }
            ]
            """.trimIndent()
        )

        val displayed = snapshot.withAppRelease(mapOf(repository.lowercase() to official))

        assertEquals("2026-12-01T02:23:37Z", snapshot.withAppRelease(emptyMap()).releasedAt)
        assertEquals("2026-12-05T17:22:01Z", displayed.releasedAt)
        assertEquals("v1.7.0", displayed.release?.tag)
        assertEquals("$downloads/v1.7.0/dsh-go-1.7.0-arm64.apk", displayed.release?.apkUrl)

        val noGitHubRelease = mapOf(repository.lowercase() to ModuleCatalog.decodeAppRelease("[]"))
        val storeOnly = snapshot.copy(release = ModuleRepo.RepoRelease(apkUrl = "https://store.example/app.apk"))
        assertNull(snapshot.withAppRelease(noGitHubRelease).release)
        assertEquals(storeOnly.release, storeOnly.withAppRelease(noGitHubRelease).release)
    }
}
