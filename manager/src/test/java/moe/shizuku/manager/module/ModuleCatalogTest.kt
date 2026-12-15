package moe.shizuku.manager.module

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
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
    fun `the release date follows the compatible APK and an empty lookup keeps the directory source`() {
        val url = "https://github.com/current/app/releases/download/v1/"
        fun asset(name: String) = ReleaseAsset(name, url + name)
        val incompatible = Release("v2", assets = listOf(asset("app-x86.apk")), publishedAt = "2026-01-02",
            apiUrl = "https://api.github.com/repos/current/app/releases/2")
        val otherRepo = ReleaseAsset("app-arm64.apk", url.replace("/current/", "/other/") + "app-arm64.apk")
        val apks = listOf("split_config.arm64.apk", "app-universal.apk", "app-arm64-debug.apk").map(::asset) + otherRepo
        val compatible = Release("v1", assets = apks, publishedAt = "2026-01-01",
            apiUrl = "https://api.github.com/repos/current/app/releases/1")
        val selected = ModuleCatalog.appRelease(listOf(incompatible, compatible), listOf("arm64-v8a"), "author/app")
        val apkUrl = url + "app-universal.apk"
        assertEquals(ModuleRepo.RepoRelease("v1", "", "2026-01-01", apkUrl, fromGitHub = true), selected)
        val payload = """{"apk_url":"$apkUrl","fromGitHub":true}"""
        val indexed = Json { ignoreUnknownKeys = true }.decodeFromString<ModuleRepo.RepoRelease>(payload)
        val lookup = ModuleCatalog.appRelease(listOf(incompatible), listOf("arm64-v8a"), "author/app")
        val entry = repo("author/app")
        for (externalUrl in listOf("https://example.com/app.apk", url.replace("/current/", "/other/") + "app.apk")) {
            val pinned = ModuleRepo.RepoRelease(apkUrl = externalUrl)
            assertEquals(pinned, ModuleCatalog.effectiveAppRelease(entry.copy(release = pinned), lookup, emptyList()))
            assertEquals(pinned, ModuleCatalog.effectiveAppRelease(entry.copy(release = pinned), selected, emptyList()))
        }
        for (owner in listOf("author", "current")) {
            val indexedApk = indexed.copy(apkUrl = apkUrl.replace("/current/", "/$owner/"))
            assertEquals(selected, ModuleCatalog.effectiveAppRelease(entry.copy(release = indexedApk), selected, emptyList()))
        }
        val bundle = indexed.copy(apkUrl = "${url}app.apks", publishedAt = "2026-01-02")
        assertEquals(bundle, ModuleCatalog.effectiveAppRelease(entry.copy(release = bundle), selected, emptyList()))
    }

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
    fun `a proxy can list a repository's own files but not vouch for them`() {
        val own = ReleaseAsset("m.zip", "https://github.com/a/b/releases/download/v1/m.zip", digest = "sha256:x")
        val other = ReleaseAsset("m.zip", "https://github.com/evil/b/releases/download/v1/m.zip")
        // Escaped, so that only reading it as an address shows where it leads.
        val up = "%2e%2e/".repeat(4)
        val hidden = ReleaseAsset("m.zip", "https://github.com/a/b/releases/download/${up}evil/b/releases/download/v1/m.zip")
        val release = Release(tag = "v1", assets = listOf(own, other, hidden))

        with(ModuleCatalog) {
            assertEquals(release, release.vouched("a/b", direct = true))
            assertEquals(listOf(own.copy(digest = null)), release.vouched("a/b", direct = false).assets)
        }
    }
}
