package moe.shizuku.manager.module

import android.os.Build
import android.os.SystemClock
import java.io.IOException
import java.io.InputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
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
import okhttp3.Dns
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
     * The search API is unauthenticated here and rate limited to ten calls a minute, so the three
     * searches run together and their answer is kept for a few minutes: reopening the screen
     * normally spends no call at all, and [refresh] asks GitHub again. The checks are not API
     * calls at all: a `module.prop` is read from the raw host, which is a file server with no such
     * limit, a few repositories at a time rather than all of them at once.
     *
     * A topic the search refuses - a rate limit, or no route to GitHub - is filled from the
     * community index at once, without waiting for the other searches: the index is a plain file
     * with no rate limit and tags its repositories with the same topics. Only when every search
     * and the index have nothing is a list from earlier in this run used, and only when that is
     * missing too is the failure shown.
     */
    suspend fun modules(
        topics: List<String> = MODULE_TOPICS,
        refresh: Boolean = false,
    ): List<ModuleRepo> =
        withContext(Dispatchers.IO) {
            val cacheApplies = topics == MODULE_TOPICS
            val cached = cachedModules
            if (cacheApplies && !refresh && cached != null &&
                cached.isFresh(SystemClock.elapsedRealtime())) {
                return@withContext cached.value
            }

            val answers = coroutineScope {
                topics.map { topic ->
                    async {
                        try {
                            Result.success(searchTopic(topic))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                }.awaitAll()
            }

            val allFailed = answers.all { it.isFailure }
            val allSucceeded = answers.all { it.isSuccess }
            val fromIndex = if (allSucceeded) {
                null
            } else {
                val missing = topics.filterIndexed { index, _ -> answers[index].isFailure }
                try {
                    indexModules(index(), missing)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }

            // The list can only be given up on when every search failed: one topic's answer is
            // still a list, and one failed topic is filled from the index above or simply left
            // out. A list from earlier answers before the failure is shown.
            if (allFailed && fromIndex.isNullOrEmpty()) {
                if (cacheApplies && cached != null) return@withContext cached.value
                throw answers.firstNotNullOfOrNull { it.exceptionOrNull() }
                    ?: ModuleCatalogException("The search could not be reached.")
            }

            val candidates = mergeModules(
                *answers.mapNotNull { it.getOrNull() }.toTypedArray(),
                fromIndex.orEmpty()
            )
            val (found, complete) = verifiedModules(candidates)
            if (candidates.isNotEmpty() && found.isEmpty() && !complete) {
                throw ModuleCatalogException("The module files could not be read. Try again in a little while.")
            }
            if (allFailed && found.isEmpty()) {
                throw answers.firstNotNullOfOrNull { it.exceptionOrNull() }
                    ?: ModuleCatalogException("The search could not be reached.")
            }

            // A complete answer is kept; one that had to fall back to the index is kept for less
            // time, so the next open spends a search again once the rate limit has passed.
            if (cacheApplies && complete) {
                cachedModules = Cached(
                    found,
                    SystemClock.elapsedRealtime(),
                    if (allSucceeded) MODULES_CACHE_MS else FALLBACK_CACHE_MS
                )
            }

            found
        }

    /**
     * The repositories in [index] tagged with one of [topics], case-insensitively.
     *
     * The community index is a plain file over https with no rate limit, so it fills in whatever
     * GitHub's search refuses. It lists only part of GitHub, so the answer can be shorter than a
     * search would give.
     */
    internal fun indexModules(index: List<ModuleRepo>, topics: List<String>): List<ModuleRepo> {
        val wanted = topics.map { it.lowercase() }.toSet()

        return index.filter { repo -> repo.topics.any { it.lowercase() in wanted } }
    }

    /**
     * The candidates that hold a module, and whether every candidate could be checked.
     *
     * A candidate that could not be read is left out, which is all this app can do with it; the
     * flag is what stops an unreadable host from turning into an empty list kept for five minutes.
     */
    private suspend fun verifiedModules(candidates: List<ModuleRepo>): Pair<List<ModuleRepo>, Boolean> {
        val checks = candidates.chunked(MODULE_CHECKS_AT_ONCE).flatMap { chunk ->
            coroutineScope {
                chunk.map { repo -> async { repo to isModule(repo) } }.awaitAll()
            }
        }

        return checks.mapNotNull { (repo, holds) -> repo.takeIf { holds == true } } to
            checks.all { (_, holds) -> holds != null }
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

    /** Whether [repo] holds a module at its root, or null when it could not be read. */
    private suspend fun isModule(repo: ModuleRepo): Boolean? {
        val key = repo.fullName.lowercase()
        verified[key]?.let { return it }

        // A repository that could not be read is not remembered either way: a network failure is
        // not the repository saying it has no module.
        val holds = holdsModule(repo) ?: return null

        verified[key] = holds
        return holds
    }

    /**
     * Whether a `module.prop` at the repository's root reads as a module, or null when the
     * repository could not be read.
     *
     * The file the format names, read by the format's own parser: an id that could have been a
     * directory name and a name to show are the whole of what a repository has to prove to be
     * listed. The branch is the repository's own, with the two conventions tried after it, because
     * a search answer does not always carry one.
     */
    private suspend fun holdsModule(repo: ModuleRepo): Boolean? {
        val branches = (listOf(repo.defaultBranch) + listOf("main", "master"))
            .filter { it.isNotBlank() }
            .distinct()
        var unread = false

        for (branch in branches) {
            val text = try {
                get("https://raw.githubusercontent.com/${repo.fullName}/$branch/module.prop")
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.code == 404) continue
                unread = true
                continue
            } catch (e: Exception) {
                unread = true
                continue
            }

            return ModuleProp.parse(text) != null
        }

        return if (unread) null else false
    }

    /**
     * The newest release of [repoFullName], or null when it has never published one.
     *
     * A release that was read is kept for the rest of the run: every card on the list asks for
     * one, and scrolling back or reopening the screen must not spend the API's hourly calls again.
     */
    suspend fun latestRelease(repoFullName: String): Release? =
        withContext(Dispatchers.IO) {
            val key = repoFullName.lowercase()
            releaseCache[key]?.let { return@withContext it }

            val release = try {
                json.decodeFromString<Release>(get("https://api.github.com/repos/$repoFullName/releases/latest"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            release?.also { releaseCache[key] = it }
        }

    /**
     * Resolves a host with its IPv4 addresses first.
     *
     * OkHttp tries a route's addresses one after another, each with the full connect timeout. On
     * a network whose IPv6 route drops packets, a host with four AAAA records
     * (raw.githubusercontent.com) held every request for the whole of that before IPv4 was even
     * tried, which is what left the Find modules screen on its spinner for a minute. IPv4 first
     * connects at once; an IPv6-only network still gets its IPv6 answer because then that is all
     * there is.
     */
    private val ipv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            Dns.SYSTEM.lookup(hostname).sortedBy { if (it is Inet6Address) 1 else 0 }
    }

    private val client = OkHttpClient.Builder()
        .dns(ipv4FirstDns)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** A metadata request is a small answer; a stalled one must not hold a screen. */
    private val metaClient = client.newBuilder()
        .callTimeout(META_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    /** The community index is a 2.7 MB file: a slower connection needs longer than a small answer. */
    private val indexClient = client.newBuilder()
        .callTimeout(INDEX_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    /** A mirror is only a second chance: a dead one must not hold a screen on its spinner. */
    private val mirrorClient = client.newBuilder()
        .callTimeout(MIRROR_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    private val httpsClient = client.newBuilder().followSslRedirects(false).build()
    private val appClient = httpsClient.newBuilder().callTimeout(8, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val url = chain.request().url
            if (!url.isHttps || url.host != "api.github.com" || url.port != 443) {
                throw IOException("Release lookup left the GitHub API")
            }
            chain.proceed(chain.request())
        }.build()

    private val json = Json { ignoreUnknownKeys = true }
    private val appReleaseJson = Json(json) { coerceInputValues = true }

    /**
     * The community index. Kept for a few minutes once read, so falling back to it on a rate
     * limit does not download the file again on every open.
     */
    suspend fun index(url: String = INDEX_URL): List<ModuleRepo> =
        withContext(Dispatchers.IO) {
            if (url == INDEX_URL) {
                val cached = cachedIndex
                if (cached != null && cached.isFresh(SystemClock.elapsedRealtime())) {
                    return@withContext cached.value
                }
            }
            val loaded = json.decodeFromString<List<ModuleRepo>>(get(url, indexClient))
            if (url == INDEX_URL) {
                cachedIndex = Cached(loaded, SystemClock.elapsedRealtime(), INDEX_CACHE_MS)
            }
            loaded
        }

    /** The releases of [repoFullName], newest first, as GitHub lists them. */
    suspend fun releases(repoFullName: String): List<Release> =
        withContext(Dispatchers.IO) {
            json.decodeFromString(get("https://api.github.com/repos/$repoFullName/releases"))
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
     * The manifest a module's `update.json` points at.
     *
     * Null for anything that is not one: a module whose update URL answers with an error, or with
     * something that is not an update, simply has no update to offer.
     */
    suspend fun updateManifest(url: String): ModuleUpdate? =
        withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString<ModuleUpdate>(get(url)) }.getOrNull()
        }

    /**
     * Hands the body of [release]'s APK to [consume] as it arrives, and answers what [consume] answered.
     *
     * [download] returns a module whole, which is a few hundred kilobytes and fine; an app's release
     * is tens of megabytes, and where it has to end up is not a file this app can open - a package
     * being installed is read by the shell, so it belongs in the shell's own directory. Streaming it
     * there through [consume] is what keeps a copy of it from existing at all.
     */
    internal suspend fun <T> stream(release: ModuleRepo.RepoRelease, consume: suspend (InputStream) -> T): T =
        withContext(Dispatchers.IO) {
            val httpClient = if (release.fromGitHub) httpsClient else client

            onCandidates(release.apkUrl, appDownloadUrls(release)) { candidate, _ ->
                open(candidate, httpClient)
            }.use { answer ->
                val body = answer.body
                    ?: throw ModuleCatalogException("The download came back empty.")
                body.byteStream().use { stream -> consume(stream) }
            }
        }

    /** The bytes of an asset. A module is a few hundred kilobytes at most, so it is held whole. */
    suspend fun download(url: String): ByteArray =
        withContext(Dispatchers.IO) {
            onCandidates(url) { candidate, _ ->
                open(candidate).use { response ->
                    response.body?.bytes()
                        ?: throw ModuleCatalogException("The download came back empty.")
                }
            }
        }

    private fun get(url: String, directClient: OkHttpClient = metaClient): String =
        onCandidates(url) { candidate, mirror ->
            getOnce(candidate, if (mirror) mirrorClient else directClient)
        }

    /**
     * Runs [block] on the direct URL first, then on each mirror not in cooldown, and answers the
     * first success.
     *
     * A mirror that cannot be reached goes into cooldown so the next request does not wait on it
     * again; one that answers with an HTTP error is reachable and is left alone.
     */
    private inline fun <T> onCandidates(
        url: String,
        candidates: List<String> = candidateUrls(url),
        block: (candidate: String, mirror: Boolean) -> T,
    ): T {
        var failure: Exception? = null

        for (candidate in candidates) {
            val mirror = candidate != url
            if (mirror && isMirrorDown(candidate)) continue

            try {
                val answer = block(candidate, mirror)
                if (mirror) markMirrorUp(candidate)
                return answer
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
                if (mirror && e !is HttpStatusException) markMirrorDown(candidate)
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
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        val response = httpClient.newCall(request).execute()

        if (!response.isSuccessful) {
            val code = response.code
            response.close()
            throw HttpStatusException(code, httpMessage(code))
        }

        return response
    }

    internal fun appDownloadUrls(release: ModuleRepo.RepoRelease): List<String> =
        if (release.fromGitHub) listOf(release.apkUrl) else candidateUrls(release.apkUrl)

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

    private fun mirrorHost(url: String): String? =
        runCatching { URI(url).host?.lowercase() }.getOrNull()

    /** A mirror that failed a moment ago is skipped, so no request waits on it again. */
    private fun isMirrorDown(candidate: String): Boolean {
        val until = mirrorHost(candidate)?.let { mirrorDownUntil[it] } ?: return false
        return SystemClock.elapsedRealtime() < until
    }

    private fun markMirrorDown(candidate: String) {
        val host = mirrorHost(candidate) ?: return
        mirrorDownUntil[host] = SystemClock.elapsedRealtime() + MIRROR_COOLDOWN_MS
    }

    private fun markMirrorUp(candidate: String) {
        mirrorHost(candidate)?.let { mirrorDownUntil.remove(it) }
    }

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

    /** A value kept for [ttl] milliseconds after [at], read and replaced as one record. */
    private class Cached<T>(val value: T, val at: Long, val ttl: Long) {
        fun isFresh(now: Long): Boolean = now - at < ttl
    }

    /** The last complete list found for the default topics. */
    @Volatile private var cachedModules: Cached<List<ModuleRepo>>? = null
    private const val MODULES_CACHE_MS = 5 * 60_000L

    /** How long a list that needed the index fallback is kept: short, so the search is asked again soon. */
    private const val FALLBACK_CACHE_MS = 60_000L

    /** The community index, kept for a few minutes for the fallbacks that need it. */
    @Volatile private var cachedIndex: Cached<List<ModuleRepo>>? = null
    private const val INDEX_CACHE_MS = 5 * 60_000L

    /** Releases that were read, by repository name in lower case. */
    private val releaseCache = ConcurrentHashMap<String, Release>()

    /** How long a mirror that failed is skipped before it is tried again. */
    private const val MIRROR_COOLDOWN_MS = 5 * 60_000L

    /** How long a metadata request through the direct host may take from start to finish. */
    private const val META_CALL_TIMEOUT_MS = 15_000L

    /** How long the community index download may take from start to finish. */
    private const val INDEX_CALL_TIMEOUT_MS = 45_000L

    /** How long a metadata request through a mirror may take from start to finish. */
    private const val MIRROR_CALL_TIMEOUT_MS = 6_000L

    /** When each mirror may be tried again, by host. */
    private val mirrorDownUntil = ConcurrentHashMap<String, Long>()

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
