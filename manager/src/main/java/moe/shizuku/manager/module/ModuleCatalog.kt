package moe.shizuku.manager.module

import android.os.Build
import android.os.SystemClock
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** A repository in the community's module index, as the index lists it. */
@Serializable
data class ModuleRepo(
    @SerialName("full_name") val fullName: String,
    @SerialName("html_url") val htmlUrl: String = "",
    val description: String = "",
    @SerialName("stargazers_count") val stars: Int = 0,
    val language: String? = null,
    @SerialName("updated_at") val updatedAt: String = "",
    val owner: Owner? = null,
    /** The branch a module's `module.prop` is read from when the repository is checked. */
    @SerialName("default_branch") val defaultBranch: String = "",
    // The rest is what the directory publishes beyond GitHub's own fields, and it is what its
    // filters and sort orders are built from: a category, when the app was added, and its topics.
    val category: String = "",
    @SerialName("added_at") val addedAt: String = "",
    val topics: List<String> = emptyList(),
    val release: RepoRelease? = null,
) {
    @Serializable
    data class Owner(
        val login: String = "",
        @SerialName("avatar_url") val avatarUrl: String = "",
    )

    @Serializable
    data class RepoRelease(
        val tag: String = "",
        val name: String = "",
        @SerialName("published_at") val publishedAt: String = "",
        /** The apk of that release, when it has one: what an app is installed from. */
        @SerialName("apk_url") val apkUrl: String = "",
        @kotlinx.serialization.Transient internal val fromGitHub: Boolean = false,
    )

    /** The half of a `owner/name` a list shows, the owner being the less interesting one. */
    val name: String get() = fullName.substringAfter('/')

    val avatarUrl: String? get() = owner?.avatarUrl?.takeIf { it.isNotEmpty() }

    /** When the newest release was published, which is what the site sorts "Latest release" by. */
    val releasedAt: String get() = release?.publishedAt.orEmpty()
}

/** The shape GitHub's repository search answers in. */
@Serializable
private data class RepoSearch(val items: List<ModuleRepo> = emptyList())

/** One file of a release. A module is the one among them that is a zip. */
@Serializable
data class ReleaseAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val size: Long = 0,
    /** GitHub's own `sha256:` digest of the file, when it has one. See [ModuleCatalog.download]. */
    val digest: String? = null,
    val state: String = "uploaded",
)

@Serializable
data class Release(
    @SerialName("tag_name") val tag: String = "",
    val name: String = "",
    val assets: List<ReleaseAsset> = emptyList(),
    @SerialName("published_at") val publishedAt: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("url") val apiUrl: String = "",
) {
    /** The module zip this release offers, when it offers one. */
    val moduleZip: ReleaseAsset?
        get() = assets.firstOrNull { it.name.endsWith(".zip", ignoreCase = true) }

    /** What a row calls this release: its name if it has one, its tag otherwise. */
    val label: String get() = name.ifEmpty { tag }
}

/**
 * Where modules to install are found.
 *
 * Two sources, and neither of them needs a GitHub token. The list of repositories is a plain file
 * over https - the community's own index - so reading it costs nothing and never runs into a rate
 * limit. A repository's releases do come from the GitHub API, which without a token is rate limited
 * to sixty calls an hour: that is a limit on *browsing*, which a person does slowly, and it is
 * reported as what it is rather than hidden behind a token nobody asked for.
 */
object ModuleCatalog {

    /** The community index: repositories worth looking at, in the shape the index publishes. */
    const val INDEX_URL =
        "https://raw.githubusercontent.com/rushiranpise/shizuku-modules/main/data/repos.json"

    /**
     * Public GitHub proxies, tried only after a direct request fails.
     *
     * Whoever runs one can answer with whatever they like, so nothing is installed on a proxy's
     * word: what one says is for reading, and a file that will be run or installed comes from GitHub
     * itself, or matches a digest that did. See [download] and [vouched].
     *
     * gh-proxy serves the REST API as well as files; the other two refuse API requests, so they
     * are only used for raw files and release assets. No token or other credential is sent to
     * any of them, and only public GitHub URLs are ever proxied.
     */
    private const val GH_PROXY = "https://gh-proxy.com/"
    private val API_MIRRORS = listOf(GH_PROXY)
    private val FILE_MIRRORS = listOf(
        GH_PROXY,
        "https://ghfast.top/",
        "https://ghproxy.net/"
    )

    /**
     * What a module is, as far as anything on the internet can tell: a repository whose owner put
     * the modules' topic on it.
     *
     * The format's own name for the topic, and the same way the format's own implementations find
     * modules. A topic search is a claim by the author rather than a proof - anyone can add a topic
     * - which is why every answer is checked before it is offered; see [modules].
     */
    const val MODULE_TOPIC = "shevery-modules"

    /**
     * Every topic a module repository is tagged with.
     *
     * The format's own name and this app's two, because an author tags their repository with
     * whichever implementation they wrote it against - a module for one of these is a module for
     * the others, and a list that knew only one of the names would not show the rest at all.
     */
    val MODULE_TOPICS = listOf(MODULE_TOPIC, "shizuku-modules", "shizuku-next-modules")

    /**
     * The modules written for this format, most starred first.
     *
     * Every topic is searched and the answers are merged, because one repository is one module
     * however many of these names are on it ([mergeModules]).
     *
     * Then each answer is checked, and that is the part worth being plain about: a topic is a claim
     * anyone can make, and the claims are wrong often enough to matter - the community's own apps
     * directory carries `shizuku-modules` and holds no module at all. What settles it is the file a
     * module *is*, `module.prop` at the repository's root, read by the same parser the installer
     * uses. A repository that does not answer with one is not a module and is not listed.
     *
     * The search API is unauthenticated here and rate limited to ten calls a minute, which a person
     * browsing a list will never reach. The checks are not API calls at all: a `module.prop` is
     * read from the raw host, which is a file server with no such limit, a few repositories at a
     * time rather than all of them at once.
     */
    suspend fun modules(topics: List<String> = MODULE_TOPICS): List<ModuleRepo> =
        withContext(Dispatchers.IO) {
            val answers = topics.map { topic -> runCatching { searchTopic(topic) } }

            // One topic failing is one topic's worth of modules missing; every one of them failing
            // is the search being unavailable, and that is worth saying rather than showing an
            // empty list.
            if (answers.all { it.isFailure }) throw answers.first().exceptionOrNull() ?: return@withContext emptyList()

            val candidates = mergeModules(*answers.mapNotNull { it.getOrNull() }.toTypedArray())

            candidates.chunked(MODULE_CHECKS_AT_ONCE).flatMap { chunk ->
                coroutineScope {
                    chunk.map { repo -> async { repo.takeIf { isModule(it) } } }.awaitAll()
                }
            }.filterNotNull()
        }

    /**
     * The repositories of [lists], one entry per repository.
     *
     * The same repository carries a topic per platform it was written against, so searching each
     * topic and adding the answers up would otherwise show one module once per topic it happens to
     * be tagged with. The first answer for a repository is the one kept, and a name differing only
     * in case is the same repository: GitHub spells a repository's name one way, but an answer from
     * a search does not have to agree with it.
     */
    internal fun mergeModules(vararg lists: List<ModuleRepo>): List<ModuleRepo> {
        val seen = HashSet<String>()

        return lists.flatMap { it }.filter { repo -> seen.add(repo.fullName.lowercase()) }
    }

    private suspend fun searchTopic(topic: String): List<ModuleRepo> =
        json.decodeFromString<RepoSearch>(
            get("https://api.github.com/search/repositories?q=topic:$topic&sort=stars&per_page=50")
        ).items

    /** Whether [repo] holds a module at its root, asked once per repository per run. */
    private suspend fun isModule(repo: ModuleRepo): Boolean {
        val key = repo.fullName.lowercase()
        verified[key]?.let { return it }

        val holds = holdsModule(repo)
        verified[key] = holds

        return holds
    }

    /**
     * Whether a `module.prop` at the repository's root reads as a module.
     *
     * The file the format names, read by the format's own parser: an id that could have been a
     * directory name and a name to show are the whole of what a repository has to prove to be
     * listed. The branch is the repository's own, with the two conventions tried after it, because
     * a search answer does not always carry one.
     */
    private suspend fun holdsModule(repo: ModuleRepo): Boolean {
        val branches = (listOf(repo.defaultBranch) + listOf("main", "master"))
            .filter { it.isNotBlank() }
            .distinct()

        for (branch in branches) {
            val text = runCatching {
                get("https://raw.githubusercontent.com/${repo.fullName}/$branch/module.prop")
            }.getOrNull() ?: continue

            return ModuleProp.parse(text) != null
        }

        return false
    }

    /** The newest release of [repoFullName], or null when it has never published one. */
    suspend fun latestRelease(repoFullName: String): Release? =
        withContext(Dispatchers.IO) {
            runCatching {
                val answer = getAnswer("https://api.github.com/repos/$repoFullName/releases/latest")
                json.decodeFromString<Release>(answer.text).vouched(repoFullName, answer.direct)
            }.getOrNull()
        }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // Every address is checked to be https before it is asked, and a redirect must not undo that.
        .followSslRedirects(false)
        .build()
    private val appClient = client.newBuilder().callTimeout(8, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val url = chain.request().url
            if (!url.isHttps || url.host != "api.github.com" || url.port != 443) {
                throw IOException("Release lookup left the GitHub API")
            }
            chain.proceed(chain.request())
        }.build()

    private val json = Json { ignoreUnknownKeys = true }
    private val appReleaseJson = Json(json) { coerceInputValues = true }

    suspend fun index(url: String = INDEX_URL): List<ModuleRepo> =
        withContext(Dispatchers.IO) {
            val answer = getAnswer(url)
            json.decodeFromString<List<ModuleRepo>>(answer.text).map { repo ->
                val release = repo.release
                if (answer.direct || release == null || isReleaseFile(repo.fullName, release.apkUrl)) {
                    repo
                } else {
                    repo.copy(release = release.copy(apkUrl = ""))
                }
            }
        }

    /** The releases of [repoFullName], newest first, as GitHub lists them. */
    suspend fun releases(repoFullName: String): List<Release> =
        withContext(Dispatchers.IO) {
            val answer = getAnswer("https://api.github.com/repos/$repoFullName/releases")
            json.decodeFromString<List<Release>>(answer.text)
                .map { it.vouched(repoFullName, answer.direct) }
        }

    private val appChecks = Mutex()
    private data class AppAttempt(val repo: String, val at: Long, val refresh: Boolean)
    private val appAttempts = ArrayDeque<AppAttempt>()
    private var limitedUntil = 0L
    private val checkedApps = MutableStateFlow<Map<String, ModuleRepo.RepoRelease>>(emptyMap())
    internal val appReleases = checkedApps.asStateFlow()
    private const val APP_RELEASE_PAGE_SIZE = 20
    private val repoName = Regex("[A-Za-z0-9-]+/(?!\\.{1,2}$)[A-Za-z0-9_.-]+")
    private val releaseApiUrl = Regex("""https://api\.github\.com/repos/([^/]+/[^/]+)/releases/\d+""")

    internal suspend fun checkAppRelease(repo: String, explicit: Boolean = false, refresh: Boolean = false) = withContext(Dispatchers.IO) {
        if (!repoName.matches(repo)) return@withContext
        appChecks.withLock {
            val key = repo.lowercase()
            val now = SystemClock.elapsedRealtime()
            if (now < limitedUntil) return@withLock
            appAttempts.removeAll { now - it.at >= 3_600_000 }
            val last = appAttempts.lastOrNull { it.repo == key }
            val cooldown = if (refresh) 60_000 else 900_000
            if (last != null && (!refresh || last.refresh) && now - last.at < cooldown) return@withLock
            // Leave room in the anonymous GitHub quota for deliberate checks and other screens.
            if (appAttempts.size >= if (explicit) 45 else 20) return@withLock
            appAttempts.addLast(AppAttempt(key, now, refresh))
            try {
                val releases = appReleaseJson.decodeFromString<List<Release>>(
                    getOnce("https://api.github.com/repos/$repo/releases?per_page=$APP_RELEASE_PAGE_SIZE", appClient)
                )
                val selected = appRelease(releases, Build.SUPPORTED_ABIS.orEmpty().toList(), repo)
                // Older pages may still contain the last compatible release we saw.
                if (selected == null && releases.size >= APP_RELEASE_PAGE_SIZE) return@withLock
                checkedApps.value = if (selected == null) checkedApps.value - key else checkedApps.value + (key to selected)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is HttpStatusException && e.code in setOf(403, 429)) {
                    limitedUntil = SystemClock.elapsedRealtime() + 300_000
                }
            }
        }
    }

    internal fun effectiveAppRelease(
        repo: ModuleRepo,
        selected: ModuleRepo.RepoRelease?,
        supported: List<String> = Build.SUPPORTED_ABIS.orEmpty().toList(),
    ): ModuleRepo.RepoRelease? {
        val fallback = repo.release ?: return selected
        val url = fallback.apkUrl.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return selected
        val source = url.releaseRepo()
        val sameRepo = source != null && (source.equals(repo.fullName, true) ||
            source.equals(selected?.apkUrl?.toHttpUrlOrNull()?.releaseRepo(), true))
        val filename = url.pathSegments.last()
        if (isConfigSplit(filename) || abiRank(filename, supported) == null) return selected.takeIf { sameRepo }
        // A release lookup says nothing about a directory download from another project.
        if (!sameRepo || selected == null) return fallback
        return if (filename.isSplitBundle() && fallback.publishedAt > selected.publishedAt) fallback else selected
    }

    private fun HttpUrl.releaseRepo(): String? = pathSegments.takeIf {
        isHttps && host == "github.com" && port == 443 &&
            it.size >= 6 && it[2] == "releases" && it[3] == "download"
    }?.take(2)?.joinToString("/")

    internal fun appRelease(releases: List<Release>, supported: List<String>, repo: String): ModuleRepo.RepoRelease? =
        releases.filter { !it.draft && it.tag.isNotBlank() && !it.publishedAt.isNullOrBlank() }
            .sortedWith(compareBy<Release> { it.prerelease }.thenByDescending { it.publishedAt })
            .firstNotNullOfOrNull { release ->
                // Renamed repositories can redirect to /repositories/{id}; release metadata has the current name.
                val canonicalRepo = releaseApiUrl.matchEntire(release.apiUrl)?.groupValues?.get(1)
                    ?.takeIf(repoName::matches) ?: repo
                val asset = release.assets.asSequence()
                    .filter { it.state == "uploaded" && it.name.endsWith(".apk", true) && !isConfigSplit(it.name) }
                    .filter { asset ->
                        val url = asset.url.toHttpUrlOrNull() ?: return@filter false
                        url.pathSegments.last() == asset.name &&
                            url.releaseRepo().equals(canonicalRepo, true)
                    }
                    .mapNotNull { asset -> abiRank(asset.name, supported)?.let { asset to it } }
                    .minWithOrNull(compareBy({ it.first.name.contains("debug", true) }, { it.second }))
                    ?.first ?: return@firstNotNullOfOrNull null
                ModuleRepo.RepoRelease(release.tag, release.name, release.publishedAt.orEmpty(), asset.url, fromGitHub = true)
            }

    private fun String.isSplitBundle(): Boolean = substringAfterLast('.').lowercase() in setOf("apks", "apkm", "xapk")

    private fun isConfigSplit(name: String): Boolean = name.contains("split_config", true)

    private val abiTokens = Regex(
        "(?<![a-z0-9])(?:arm[-_]?all|arm64(?:[-_]?v8a)?|aarch64|armeabi(?:[-_]?v7a)?|" +
            "armv7a?|arm|x86[-_]64|x86|riscv[-_]?64|mips64|mips|loongarch64|universal)(?![a-z0-9])"
    )

    private fun abiRank(filename: String, supported: List<String>): Int? {
        if (supported.isEmpty() || filename.isSplitBundle()) return 0
        fun normalize(abi: String): String = when (val name = abi.replace('-', '_').lowercase()) {
            "arm64_v8a", "arm64v8a", "aarch64" -> "arm64"
            "armeabi_v7a", "armeabiv7a", "armeabi", "armv7", "armv7a" -> "arm"
            "arm_all", "armall" -> "arm_all"
            "riscv_64" -> "riscv64"
            else -> name
        }
        val tags = abiTokens.findAll(filename.substringBeforeLast('.').lowercase()).map { normalize(it.value) }.toSet()
        val device = supported.map(::normalize)
        return device.indexOfFirst(tags::contains).takeIf { it >= 0 } ?: when {
            "arm_all" in tags && device.any { it == "arm64" || it == "arm" } -> device.size
            "universal" in tags -> device.size + 1
            tags.isEmpty() -> device.size + 2
            else -> null
        }
    }

    /**
     * This release with only what may be acted on, given who said it.
     *
     * GitHub's own answer is taken as it is. One that came through a proxy keeps the files that are
     * this repository's on GitHub, where they are then downloaded from, and loses the digests: a
     * digest from the party it is meant to check proves nothing.
     */
    internal fun Release.vouched(repoFullName: String, direct: Boolean): Release =
        if (direct) {
            this
        } else {
            copy(assets = assets.filter { isReleaseFile(repoFullName, it.url) }
                .map { it.copy(digest = null) })
        }

    /** Read as it will be asked for: an escaped `..` only becomes one when the address is parsed. */
    private fun isReleaseFile(repoFullName: String, url: String): Boolean =
        url.toHttpUrlOrNull()?.releaseRepo().equals(repoFullName, ignoreCase = true)

    /**
     * The manifest a module's `update.json` points at.
     *
     * Null for anything that is not one: a module whose update URL answers with an error, or with
     * something that is not an update, simply has no update to offer.
     *
     * Never asked of a proxy: the answer is the address of a package to install.
     */
    suspend fun updateManifest(url: String): ModuleUpdate? =
        withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString<ModuleUpdate>(getOnce(url)) }.getOrNull()
        }

    /**
     * Hands the body of [release]'s APK to [consume] as it arrives, and answers what [consume] answered.
     *
     * [download] returns a module whole, which is a few hundred kilobytes and fine; an app's release
     * is tens of megabytes, and where it has to end up is not a file this app can open - a package
     * being installed is read by the shell, so it belongs in the shell's own directory. Streaming it
     * there through [consume] is what keeps a copy of it from existing at all.
     *
     * From the address the release names and nowhere else: nothing says what the file should be, and it is installed.
     */
    internal suspend fun <T> stream(release: ModuleRepo.RepoRelease, consume: suspend (InputStream) -> T): T =
        withContext(Dispatchers.IO) {
            open(release.apkUrl).use { answer ->
                val body = answer.body
                    ?: throw ModuleCatalogException("The download came back empty.")
                body.byteStream().use { stream -> consume(stream) }
            }
        }

    /**
     * The bytes of a file to install, capped to [ModulePackage.MAX_TOTAL_BYTES].
     *
     * With a [digest] from GitHub the file may come from a proxy, since it is then checked to be
     * the one GitHub has. Without one it comes from [url] or not at all.
     */
    suspend fun download(url: String, digest: String? = null): ByteArray {
        val expected = digest?.lowercase()?.takeIf { SHA256.matches(it) }?.substringAfter(':')
        val bytes = fetch(if (expected == null) listOf(url) else candidateUrls(url)) { bytes ->
            expected == null || MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) } == expected
        }
        return bytes
    }

    private val SHA256 = Regex("^sha256:[0-9a-f]{64}$")

    /** The bytes of a picture, which is only ever drawn and so may come from anywhere. */
    suspend fun picture(url: String): ByteArray = fetch(candidateUrls(url)) { true }

    private suspend fun fetch(candidates: List<String>, accept: (ByteArray) -> Boolean): ByteArray =
        withContext(Dispatchers.IO) {
            var failure: Exception? = null

            for (candidate in candidates) {
                try {
                    val bytes = open(candidate).use { response ->
                        val body = response.body
                            ?: throw ModuleCatalogException("The download came back empty.")
                        val contentLength = body.contentLength()
                        if (contentLength > ModulePackage.MAX_TOTAL_BYTES) {
                            throw ModuleCatalogException("The download is too large.")
                        }
                        body.byteStream().use { stream ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val read = stream.read(buffer)
                                if (read <= 0) break
                                total += read
                                if (total > ModulePackage.MAX_TOTAL_BYTES) {
                                    throw ModuleCatalogException("The download is too large.")
                                }
                                out.write(buffer, 0, read)
                            }
                            out.toByteArray()
                        }
                    }
                    if (accept(bytes)) return@withContext bytes
                    throw ModuleCatalogException("The download is not the file that was published.")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                    if (!canTryAnother(e)) break
                }
            }

            throw failure ?: ModuleCatalogException("The download could not be reached.")
        }

    private fun get(url: String): String = getAnswer(url).text

    /** What an address answered, and whether it was the one asked rather than a proxy for it. */
    private class Answer(val text: String, val direct: Boolean)

    private fun getAnswer(url: String): Answer {
        var failure: Exception? = null

        for (candidate in candidateUrls(url)) {
            try {
                return Answer(getOnce(candidate), direct = candidate == url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
                if (!canTryAnother(e)) break
            }
        }

        throw failure ?: ModuleCatalogException("The request could not be reached.")
    }

    private fun getOnce(url: String, httpClient: OkHttpClient = client): String =
        open(url, httpClient).use { response ->
            response.body?.string() ?: throw ModuleCatalogException("The answer came back empty.")
        }

    private fun open(url: String, httpClient: OkHttpClient = client): Response {
        val scheme = runCatching { URI(url).scheme?.lowercase() }.getOrNull()
        if (scheme != "https") {
            throw ModuleCatalogException("Only HTTPS URLs are allowed.")
        }
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        val response = httpClient.newCall(request).execute()

        if (!response.isSuccessful) {
            val code = response.code
            response.close()
            throw HttpStatusException(code, httpMessage(code))
        }

        return response
    }

    /**
     * The direct GitHub URL followed by its mirrors, for a public GitHub URL.
     *
     * The API and file mirrors are separate: ghfast and ghproxy.net serve raw files and release
     * assets but refuse API requests, so an API call is never sent to them.
     */
    internal fun candidateUrls(url: String): List<String> {
        if (!isGitHub(url)) return listOf(url)

        val mirrors = if (isGitHubApi(url)) API_MIRRORS else FILE_MIRRORS
        return listOf(url) + mirrors.map { mirror -> mirror + url }
    }

    private fun isGitHub(url: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return false
        return host == "api.github.com" ||
            host == "github.com" ||
            host == "codeload.github.com" ||
            host.endsWith(".githubusercontent.com")
    }

    private fun isGitHubApi(url: String): Boolean =
        runCatching { URI(url).host?.lowercase() }.getOrNull() == "api.github.com"

    /**
     * A 403 is both a rate limit and a refusal, and this app only asks for public resources, so
     * trying a mirror is worthwhile. A 404 or a bad request will be the same everywhere.
     */
    private fun canTryAnother(e: Exception): Boolean =
        e !is HttpStatusException || e.code !in setOf(400, 401, 404, 422)

    private class HttpStatusException(val code: Int, message: String) :
        ModuleCatalogException(message)

    /** How many repositories are checked at once: enough to be quick, few enough to be polite. */
    private const val MODULE_CHECKS_AT_ONCE = 6

    /** What each repository turned out to hold, so a refresh does not ask the same question twice. */
    private val verified = ConcurrentHashMap<String, Boolean>()

    private const val USER_AGENT = "Shizuku-Next"

    /**
     * What a failed call means to the person who made it.
     *
     * The one worth spelling out is 403: the API says that both for a token that is not good enough
     * and for having asked too often without one, and only the second can happen here.
     */
    private fun httpMessage(code: Int): String = when (code) {
        403, 429 -> "GitHub or its mirror is rate limiting this device. Try again in a little while."
        404 -> "That repository is not there any more."
        else -> "GitHub answered $code."
    }
}

open class ModuleCatalogException(message: String) : Exception(message)
