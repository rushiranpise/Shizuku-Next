package moe.shizuku.manager.utils

import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.install.AppInstall
import moe.shizuku.manager.utils.ApkUtils.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/** The `pm install` command the server runs, limited to the user the app runs as. */
internal fun updateInstallCommand(apkSize: Long, userId: Int): String =
    "pm install --user $userId -r -d -S $apkSize"

private const val REPOSITORY = "rushiranpise/Shizuku-Next"

/**
 * The page for a release, falling back to the latest release when GitHub did not return one.
 *
 * This is where a manual download lives when the in-app update cannot finish, so it has to be an
 * address that can be opened in a browser rather than the API or asset URL.
 */
internal fun releasePageUrlFrom(htmlUrl: String?): String {
    val candidate = htmlUrl?.trim().orEmpty()
    return if (candidate.startsWith("https://") && candidate.length > "https://".length) {
        candidate
    } else {
        UpdateHelper.LATEST_RELEASE_URL
    }
}

/**
 * Delivers a failure to the UI when there is one, or to the fallback (a Toast) otherwise.
 *
 * Kept separate from [UpdateHelper] so the headless fallback is covered by a plain JVM test.
 */
internal fun reportUpdateFailure(
    failure: UpdateFailure,
    onFailure: ((UpdateFailure) -> Unit)?,
    fallback: (UpdateFailure) -> Unit
) {
    if (onFailure != null) {
        onFailure(failure)
    } else {
        fallback(failure)
    }
}

object UpdateHelper {
    const val LATEST_RELEASE_URL =
        "https://github.com/$REPOSITORY/releases/latest"
    private const val RELEASES_API_URL =
        "https://api.github.com/repos/$REPOSITORY/releases"

    private val app = ShizukuApplication.application
    private val appContext = ShizukuApplication.appContext

    private val client = OkHttpClient()
    private val json = Json { ignoreUnknownKeys = true }
    private val updateLock = Mutex()
    private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val updateRequest = AtomicLong()

    data class Version(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val commit: Int = 0,
    ) : Comparable<Version> {
        override fun compareTo(other: Version): Int =
            compareValuesBy(
                this,
                other,
                { it.major },
                { it.minor },
                { it.patch },
                { it.commit },
            )

        override fun toString(): String =
            if (commit == 0)  "$major.$minor.$patch" else "$major.$minor.$patch.r$commit"

        companion object {
            fun parse(tag: String): Version? {
                val regex = Regex("""(\d+)\.(\d+)\.(\d+)(?:\.r(\d+))?""")
                val match = regex.find(tag) ?: return null
                val (major, minor, patch, commit) = match.destructured
                return Version(
                    major.toInt(),
                    minor.toInt(),
                    patch.toInt(),
                    commit.toIntOrNull() ?: 0
                )
            }
        }
    }

    data class Release(
        val version: Version,
        val filename: String,
        val url: String,
        val digest: String,
        val notes: String = "",
        val releasePageUrl: String = LATEST_RELEASE_URL
    )

    @Serializable
    data class GitHubRelease(
        val tag_name: String,
        val prerelease: Boolean,
        val assets: List<GitHubAsset>,
        val body: String = "",
        val html_url: String? = null
    )

    @Serializable
    data class GitHubAsset(
        val name: String,
        val browser_download_url: String,
        val digest: String
    )

    private lateinit var latestRelease: Release
    private var fetchedAt = 0L

    /**
     * The outcome of one check. Keeping the failure separate from "nothing newer" is what
     * lets the UI say why a check did not happen - a rate-limited or offline check used to
     * report "You already have the latest version".
     */
    sealed interface CheckResult {
        data object UpToDate : CheckResult
        data class Available(val release: Release) : CheckResult
        data class Failed(val message: String) : CheckResult
    }

    /** A check that failed for a reason worth showing the user, unlike a plain [Exception]. */
    private class UpdateCheckException(message: String, cause: Throwable? = null) :
        Exception(message, cause)

    /**
     * The check without the install, for a screen that shows the notes before downloading.
     * Every failure comes back as [CheckResult.Failed], so the caller can say why nothing
     * happened instead of reporting a silent "up to date".
     */
    suspend fun checkNow(): CheckResult = check()

    fun isCheckForUpdatesEnabled(): Boolean = ShizukuSettings.getUpdateMode() != ShizukuSettings.UpdateMode.OFF

    /** A background check as well, used as [update]'s guard; failures are swallowed. */
    suspend fun isUpdateAvailable(): Boolean = check() is CheckResult.Available

    /**
     * The newer release, for a caller that wants to describe it before offering the install.
     * The home card shows its version and notes; null means there is nothing newer to offer.
     */
    suspend fun availableRelease(): Release? = (check() as? CheckResult.Available)?.release

    /**
     * Checks for a release and posts one notification about it.
     *
     * The notification keeps its own record, apart from the card on the home screen: opening the
     * app and seeing the card must not count as having seen a notification. The version is
     * recorded only after the post succeeds, so a denied notification permission can be granted
     * later and the next check will offer it again.
     */
    suspend fun checkAndNotify(): Boolean {
        if (!isCheckForUpdatesEnabled()) {
            UpdateNotifier.cancel(appContext)
            return false
        }

        val result = check()
        if (result !is CheckResult.Available) {
            if (result is CheckResult.UpToDate) UpdateNotifier.cancel(appContext)
            return false
        }

        val release = result.release
        val lastNotified = Version.parse(ShizukuSettings.getLastNotifiedUpdate())
        if (lastNotified != null && release.version <= lastNotified) return false
        if (!UpdateNotifier.notify(appContext, release.version.toString())) return false

        ShizukuSettings.setLastNotifiedUpdate(release.version.toString())
        return true
    }

    /**
     * Asks GitHub for the newest release and compares it with the running version. Every
     * failure is turned into a message instead of an exception so callers can tell a real
     * "up to date" apart from a check that never happened.
     */
    private suspend fun check(): CheckResult =
        try {
            val current = Version.parse(getVersionName())
            val latest = fetchLatestRelease()
            if (current == null || latest.version <= current) CheckResult.UpToDate
            else CheckResult.Available(latest)
        } catch (e: UpdateCheckException) {
            CheckResult.Failed(e.message ?: appContext.getString(R.string.update_check_failed))
        } catch (e: Exception) {
            CheckResult.Failed(appContext.getString(R.string.update_check_failed))
        }

    // Closing the notes dialog or rotating the device must not cancel a confirmed update.
    suspend fun update(
        release: Release? = null,
        onFailure: ((UpdateFailure) -> Unit)? = null
    ) {
        val target = release ?: run {
            if (!::latestRelease.isInitialized && !isUpdateAvailable()) return
            latestRelease
        }

        // Keep one confirmed update through the foreground handoff, including across rotation.
        if (!updateLock.tryLock()) return
        // The asynchronous installer can answer after this call has returned and the lock has been
        // released. Tag the request so a later update never receives an older request's result.
        val request = updateRequest.incrementAndGet()
        updateScope.launch {
            val source = ExternalApkInstaller.Source(target.filename)
            val patchDir = File(appContext.cacheDir, "patcher-update")
            var downloaded: File? = null
            try {
                Toast.makeText(appContext, R.string.update_downloading, Toast.LENGTH_SHORT).show()
                downloaded = target.download(source)
                val apk = downloaded.prepareUpdate(patchDir)
                if (apk == downloaded && app.packageName == ORIGINAL_PACKAGE_NAME && source.dispatch()) return@launch
                install(apk, target.releasePageUrl, request, onFailure)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.warn("UpdateHelper", "could not update the app", e)
                val message = if (downloaded == null) R.string.update_download_failed else R.string.update_failed
                reportFailure(UpdateFailure(message, target.releasePageUrl), onFailure)
            } finally {
                try {
                    withContext(Dispatchers.IO) {
                        source.release()
                        patchDir.deleteRecursively()
                    }
                } finally {
                    updateLock.unlock()
                }
            }
        }.join()
    }

    private suspend fun File.prepareUpdate(patchDir: File): File = withContext(Dispatchers.IO) {
        val apkPackageName = appContext.packageManager.getPackageArchiveInfo(path, 0)?.packageName
        if (app.packageName == apkPackageName) return@withContext this@prepareUpdate

        android.util.Log.d("UpdateHelper", "Changing package name from $apkPackageName to ${app.packageName}")

        // The name this copy is listed under goes with it: rebuilding the copy
        // rebuilds the label too, and an update that quietly put this app's name
        // back would undo what the user chose when they hid.
        changePackageName(
            app.packageName,
            patchDir,
            displayName = displayNameToKeep(
                currentLabel = getAppLabel(),
                appName = appContext.getString(R.string.app_name)
            )
        )
    }

    private suspend fun install(
        apk: File,
        releasePageUrl: String,
        request: Long,
        onFailure: ((UpdateFailure) -> Unit)?
    ) {
        // The server first: it installs the same file with no confirmation, because it runs as
        // shell. The session installer below is what a phone without a running server gets, and
        // for an app that cannot hold INSTALL_PACKAGES that one always stops at the system's
        // dialog - there is no version of it that does not.
        if (installWithShizuku(apk)) {
            Diag.info("UpdateHelper", "the update was installed through the server, with no prompt")
            UpdateNotifier.cancel(appContext)
            Toast.makeText(appContext, appContext.getString(R.string.update_success), Toast.LENGTH_SHORT).show()
            return
        }

        appContext.installPackage(apk) { isSuccess, _ ->
            if (isSuccess) {
                Toast.makeText(appContext, R.string.update_success, Toast.LENGTH_SHORT).show()
                UpdateNotifier.cancel(appContext)
            } else if (request == updateRequest.get()) {
                reportFailure(UpdateFailure(R.string.update_failed, releasePageUrl), onFailure)
            }
        }
    }

    /**
     * Tells the user an update did not happen.
     *
     * A UI caller passes [onFailure], which stores the failure at process scope so it survives a
     * rotation or a detail screen; a headless caller keeps the plain Toast.
     */
    private fun reportFailure(
        failure: UpdateFailure,
        onFailure: ((UpdateFailure) -> Unit)?
    ) {
        reportUpdateFailure(failure, onFailure) {
            Toast.makeText(appContext, it.messageRes, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Installs [apk] through the server, answering whether it did.
     *
     * The APK goes to `pm install` over stdin (`-S` takes the byte count), which is the one way to
     * hand it a file that leaves nothing behind: a copy in shared storage would be a second 36 MB
     * of the same APK sitting in the app's directory after every update. `-d` is there because a
     * downgrade is a legitimate update on a phone that has moved back to a release.
     *
     * `--user` keeps the install in the user this copy runs as. Without it `pm install` defaults
     * to all users, which adds a copy in every secondary profile on the phone - Dual Messenger or
     * Secure Folder on Samsung, for example - after every update (issue #398).
     *
     * False on any failure - no server, no permission, a refused install - and the caller falls
     * back to the session installer, which asks the user instead.
     */
    private suspend fun installWithShizuku(apk: File): Boolean = withContext(Dispatchers.IO) {
        try {
            val outcome = AppInstall.installStream(apk, updateInstallCommand(apk.length(), UserHandleCompat.myUserId()))
            if (outcome is AppInstall.Outcome.Failed) {
                Diag.warn("UpdateHelper", "the server did not install the update: ${outcome.message.takeLast(300)}")
            }
            outcome is AppInstall.Outcome.Done
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Diag.warn("UpdateHelper", "the server could not install the update", e)
            false
        }
    }

    /**
     * How long a successful response is reused for. The home screen asks on every visit and
     * GitHub allows 60 unauthenticated requests an hour per address, so without this a
     * handful of tab switches is enough to earn a rate limit.
     */
    private const val CACHE_TTL_MS = 5 * 60 * 1000L

    private suspend fun fetchLatestRelease(useCache: Boolean = true): Release =
        withContext(Dispatchers.IO) {
            if (useCache && ::latestRelease.isInitialized &&
                System.currentTimeMillis() - fetchedAt < CACHE_TTL_MS
            ) {
                return@withContext latestRelease
            }

            try {
                requestLatestRelease().also {
                    latestRelease = it
                    fetchedAt = System.currentTimeMillis()
                }
            } catch (e: UpdateCheckException) {
                throw e
            } catch (e: IOException) {
                // No network, DNS failure, TLS trouble: the check never reached GitHub.
                throw UpdateCheckException(appContext.getString(R.string.update_check_offline), e)
            }
        }

    private fun requestLatestRelease(): Release {
        val request =
            Request.Builder()
                .url(RELEASES_API_URL)
                .header("Accept", "application/vnd.github+json")
                .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()

            if (!response.isSuccessful) {
                // An exhausted rate limit comes back as 403 (or 429) with a JSON object
                // describing the limit rather than the release list, so the body cannot be
                // decoded as one. Say so instead of reporting a generic failure.
                if (response.code == 403 || response.code == 429) {
                    throw UpdateCheckException(rateLimitMessage(response))
                }
                throw UpdateCheckException(
                    appContext.getString(R.string.update_check_http_error, response.code)
                )
            }

            val releases =
                try {
                    json.decodeFromString<List<GitHubRelease>>(body)
                } catch (e: SerializationException) {
                    throw UpdateCheckException(
                        appContext.getString(R.string.update_check_failed), e
                    )
                }

            return chooseRelease(
                releases,
                includePrereleases =
                    ShizukuSettings.getUpdateMode() == ShizukuSettings.UpdateMode.BETA
            )
                ?: throw UpdateCheckException(
                    appContext.getString(R.string.update_check_no_release)
                )
        }
    }

    private fun rateLimitMessage(response: Response): String {
        val reset = response.header("X-RateLimit-Reset")?.toLongOrNull()
        if (reset != null) {
            val minutes = ((reset * 1000 - System.currentTimeMillis()) / 60_000L)
            if (minutes in 1L..120L) {
                return appContext.getString(R.string.update_check_rate_limited_minutes, minutes)
            }
        }
        return appContext.getString(R.string.update_check_rate_limited)
    }

    private suspend fun Release.download(source: ExternalApkInstaller.Source): File =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                val body = response.body ?: throw IOException("Empty update response")
                source.cache(appContext, body.byteStream())
            }
            val apk = checkNotNull(source.cached)
            val downloadedDigest = "sha256:" + apk.sha256()
            if (downloadedDigest != digest)
                throw SecurityException("Digest of downloaded file does not match the one reported by GitHub")
            apk
        }

    fun File.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        forEachBlock { bytes, count -> digest.update(bytes, 0, count) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

}

/**
 * Picks the release to offer from GitHub's list.
 *
 * Stable mode drops prereleases before choosing the highest version. Each release carries the
 * debug APK as well, and the API lists it first, so prefer the one that is not debug: it is the
 * only one signed with the release key and able to install over this build.
 */
internal fun chooseRelease(
    releases: List<UpdateHelper.GitHubRelease>,
    includePrereleases: Boolean
): UpdateHelper.Release? {
    val filtered = if (includePrereleases) releases else releases.filter { !it.prerelease }

    return filtered
        .mapNotNull { release ->
            val version = UpdateHelper.Version.parse(release.tag_name)
                ?: return@mapNotNull null
            val asset = release.assets.firstOrNull {
                it.name.endsWith(".apk") && !it.name.endsWith("-debug.apk")
            } ?: release.assets.firstOrNull { it.name.endsWith(".apk") }
                ?: return@mapNotNull null

            UpdateHelper.Release(
                version = version,
                filename = asset.name,
                url = asset.browser_download_url,
                digest = asset.digest,
                notes = release.body,
                releasePageUrl = releasePageUrlFrom(release.html_url)
            )
        }
        .maxByOrNull { it.version }
}
