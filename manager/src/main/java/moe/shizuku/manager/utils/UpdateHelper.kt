package moe.shizuku.manager.utils

import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.ApkUtils.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest

object UpdateHelper {
    private val app = ShizukuApplication.application
    private val appContext = ShizukuApplication.appContext

    // A redirect from https to http is followed unless told otherwise.
    private val client = OkHttpClient.Builder().followSslRedirects(false).build()
    private val downloadClient = client.newBuilder().followRedirects(false).build()
    private val json = Json { ignoreUnknownKeys = true }

    /** Held by the update under way: Home and Settings can both start one. */
    private val updating = Mutex()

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
        val notes: String = ""
    )

    @Serializable
    data class GitHubRelease(
        val tag_name: String,
        val prerelease: Boolean,
        val assets: List<GitHubAsset>,
        val body: String = ""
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

    suspend fun update() {
        if (!updating.tryLock()) return
        val workspace = File(appContext.cacheDir, UPDATES_DIRECTORY)
        try {
            update(workspace)
        } finally {
            // Both installers have taken their own copy by now, whatever comes of it, and two of
            // these are most of what the cache would ever hold. The whole directory, because an
            // update that was cancelled never learned what was already in it.
            withContext(NonCancellable + Dispatchers.IO) { workspace.deleteRecursively() }
            updating.unlock()
        }
    }

    private suspend fun update(workspace: File) {
        if (!::latestRelease.isInitialized && !isUpdateAvailable()) return

        Toast
            .makeText(
                appContext,
                appContext.getString(R.string.update_downloading),
                Toast.LENGTH_SHORT,
            ).show()

        val downloaded = try {
            withContext(Dispatchers.IO) { latestRelease.download(workspace) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.warn("UpdateHelper", "the update download failed", e)
            Toast
                .makeText(
                    appContext,
                    appContext.getString(R.string.update_download_failed),
                    Toast.LENGTH_SHORT,
                ).show()
            return
        }

        try {
            val apk = withContext(Dispatchers.IO) { downloaded.prepare(workspace) }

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

            withContext(Dispatchers.IO) {
                appContext.installPackage(apk) { isSuccess, _ ->
                    val toastMsg =
                        if (isSuccess) appContext.getString(R.string.update_success)
                        else appContext.getString(R.string.update_failed)
                    Toast.makeText(appContext, toastMsg, Toast.LENGTH_SHORT).show()
                    if (isSuccess) UpdateNotifier.cancel(appContext)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.warn("UpdateHelper", "the update package could not be prepared", e)
            val message = (e as? CannotUpdateCopyException)?.message
                ?: appContext.getString(R.string.update_failed)
            Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
        }
    }

    /** A hidden copy that has no safe way to update itself, said in words for whoever holds it. */
    private class CannotUpdateCopyException :
        Exception(appContext.getString(R.string.stealth_update_not_possible))

    /**
     * The downloaded package as this app can install it: itself, or, for a hidden copy, the same
     * package under the copy's name and signed with the copy's key.
     *
     * Signing it is vouching for it, so it has to be shown to come from whoever signed the app this
     * copy was made from first - GitHub's own digest only says that it is what is on GitHub.
     */
    private fun File.prepare(workspace: File): File {
        val pm = appContext.packageManager
        val apkPackageName = pm.getPackageArchiveInfo(path, 0)?.packageName
        if (app.packageName == apkPackageName) return this

        val signer = UpdateSigner.expected() ?: throw CannotUpdateCopyException()
        if (apkPackageName != ORIGINAL_PACKAGE_NAME || !UpdateSigner.signed(this, signer)) {
            throw SecurityException("The update is not signed by whoever signed this app")
        }
        if (!ApkSigner.hasOwnKey() && !StealthKey.claim()) throw CannotUpdateCopyException()

        // The name this copy is listed under goes with it: rebuilding the copy rebuilds the label
        // too, and an update that quietly put this app's name back would undo what the user chose
        // when they hid.
        return changePackageName(
            app.packageName,
            forSelf = true,
            directory = workspace,
            displayName = displayNameToKeep(
                currentLabel = app.applicationInfo.loadLabel(pm).toString(),
                appName = appContext.getString(R.string.app_name)
            )
        )
    }

    /**
     * Installs [apk] through the server, answering whether it did.
     *
     * The APK goes to `pm install` over stdin (`-S` takes the byte count), which is the one way to
     * hand it a file that leaves nothing behind: a copy in shared storage would be a second 36 MB
     * of the same APK sitting in the app's directory after every update. `-d` is there because a
     * downgrade is a legitimate update on a phone that has moved back to a release.
     *
     * False on any failure - no server, no permission, a refused install - and the caller falls
     * back to the session installer, which asks the user instead.
     */
    private suspend fun installWithShizuku(apk: File): Boolean = withContext(Dispatchers.IO) {
        val process = newShellProcess("pm install -r -d -S ${apk.length()}")
            ?: return@withContext false

        try {
            process.outputStream.use { out -> apk.inputStream().use { it.copyTo(out) } }
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()

            val installed = output.contains("Success")
            if (!installed) {
                Diag.warn(
                    "UpdateHelper",
                    "the server did not install the update: ${output.trim().takeLast(300)}"
                )
            }
            installed
        } catch (e: Throwable) {
            Diag.warn("UpdateHelper", "the server could not install the update", e)
            false
        } finally {
            runCatching { process.destroy() }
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
        val url = "https://api.github.com/repos/rushiranpise/Shizuku-Next/releases"
        val request =
            Request.Builder()
                .url(url)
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

            val filtered =
                if (ShizukuSettings.getUpdateMode() == ShizukuSettings.UpdateMode.BETA) {
                    releases
                } else {
                    releases.filter { !it.prerelease }
                }

            return filtered
                .mapNotNull { release ->
                    val version =
                        Version.parse(release.tag_name)
                            ?: return@mapNotNull null
                    // Each release carries the debug APK as well, and the API lists it
                    // first, so prefer the one that is not debug: it is the only one
                    // signed with the release key and able to install over this build.
                    val asset =
                        release.assets.firstOrNull {
                            it.name.endsWith(".apk") && !it.name.endsWith("-debug.apk")
                        } ?: release.assets.firstOrNull { it.name.endsWith(".apk") }
                            ?: return@mapNotNull null

                    Release(
                        version = version,
                        filename = asset.name,
                        url = asset.browser_download_url,
                        digest = asset.digest,
                        notes = release.body
                    )
                }.maxByOrNull { it.version }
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

    private suspend fun Release.download(workspace: File): File =
        withContext(Dispatchers.IO) {
            val safeName = filename.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trimStart('.')
                .ifBlank { "update.apk" }
            // Emptied first: a download cut off by the process ending has nobody else to remove it.
            val cacheRoot = workspace.canonicalFile
            cacheRoot.deleteRecursively()
            if (!cacheRoot.mkdirs()) throw IOException("Cannot create ${cacheRoot.name}")
            val apkFile = File(cacheRoot, safeName).canonicalFile
            if (apkFile.parentFile != cacheRoot) {
                throw SecurityException("Invalid update filename")
            }

            try {
                openDownload(url).use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IOException("Empty update response")
                    apkFile.outputStream().use { out ->
                        body.byteStream().copyTo(out)
                    }
                }
            } catch (e: Throwable) {
                apkFile.delete()
                throw e
            }

            val downloadedDigest = "sha256:" + apkFile.sha256()
            if (downloadedDigest != digest) {
                apkFile.delete()
                throw SecurityException("Digest of downloaded file does not match the one reported by GitHub")
            }

            apkFile
        }

    /** Follows the redirects of a download itself, so that each address is checked before it is asked. */
    private fun openDownload(url: String): Response {
        var next = url.toHttpUrl()
        repeat(MAX_REDIRECTS) {
            if (!isDownloadHost(next)) throw SecurityException("The download led away from GitHub")
            val response = downloadClient.newCall(Request.Builder().url(next).build()).execute()
            if (!response.isRedirect) return response
            next = response.use { it.header("Location")?.let(next::resolve) }
                ?: throw IOException("HTTP ${response.code} with no address")
        }
        throw IOException("Too many redirects")
    }

    private const val MAX_REDIRECTS = 6
    private const val UPDATES_DIRECTORY = "updates"

    /** Where GitHub serves a release's files from: its own address, then where it redirects to. */
    private val DOWNLOAD_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    internal fun isDownloadHost(url: HttpUrl): Boolean = url.isHttps && url.host in DOWNLOAD_HOSTS

    fun File.sha256(): String {
        val messageDigest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                messageDigest.update(buffer, 0, read)
            }
        }
        return messageDigest.digest().joinToString("") { "%02x".format(it) }
    }

}
