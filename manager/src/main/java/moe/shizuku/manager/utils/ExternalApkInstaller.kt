package moe.shizuku.manager.utils

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.install.AppInstall

/** A successful handoff only means an external intent was dispatched. The handler may read later. */
internal object ExternalApkInstaller {
    private const val APK = "application/vnd.android.package-archive"
    private val apkActions = listOf(Intent.ACTION_INSTALL_PACKAGE, Intent.ACTION_VIEW)
    // Some installers distinguish split bundles only by path. Query the same MIME types
    // when looking for a reader that still holds a grant after dispatch.
    private val pathOnlyTypes = listOf(APK, "application/zip", "application/octet-stream")
    private val splitTypes = mapOf(
        "apks" to listOf("application/x-apks"),
        "apkm" to listOf("application/vnd.apkm", "application/x-apkm"),
        "xapk" to listOf("application/xapk-package-archive", "application/x-xapk")
    ).mapValues { (_, types) -> types + pathOnlyTypes }
    private val retained = ConcurrentHashMap.newKeySet<File>()

    private val resumed = MutableStateFlow<Set<Activity>>(emptySet())

    // Only the manager UI can resume a handoff. A permission prompt must not open the installer.
    fun setResumed(activity: Activity, active: Boolean) {
        if (active) resumed.value += activity else resumed.value -= activity
    }

    private suspend fun awaitResumedActivity(): Activity = resumed.mapNotNull { activities ->
        activities.lastOrNull { !it.isFinishing && !it.isDestroyed }
    }.first()

    fun pruneStaleHandoffs(context: Context) {
        val cutoff = System.currentTimeMillis() - 30 * 60 * 1000L
        context.cacheDir.listFiles()?.forEach { file ->
            // Each path is unique. Release publishes the refreshed timestamp by removing
            // the file from the concurrent set, so always check ownership before reading it.
            if (file.name.startsWith("installer-handoff-") && file !in retained &&
                file.lastModified() < cutoff && file.isFile
            ) {
                // A chooser or confirmation screen can outlive the grace period. Check the
                // actual grant, including after process restart, before removing the snapshot.
                runCatching { if (!hasReader(context, file)) file.delete() }
            }
        }
    }

    private fun hasReader(context: Context, file: File): Boolean {
        val types = if (file.extension == "apk") listOf(APK) else splitTypes[file.extension] ?: return false
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val pm = context.packageManager
        fun canRead(match: ResolveInfo?): Boolean {
            val uid = match?.activityInfo?.applicationInfo?.uid ?: return false
            return context.checkUriPermission(uri, -1, uid, Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
        }
        // Before a choice, the system chooser or implicit resolver can be the only URI grantee.
        if (canRead(pm.resolveActivity(Intent(Intent.ACTION_CHOOSER), PackageManager.MATCH_DEFAULT_ONLY))) return true
        return types.any { type ->
            val actions = if (file.extension == "apk") apkActions else listOf(Intent.ACTION_VIEW)
            actions.any { action ->
                val intent = Intent(action).setDataAndType(uri, type)
                canRead(pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)) ||
                    pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).any(::canRead)
            }
        }
    }

    // An APK can contain other APKs as assets. Check the entire directory for the outer
    // manifest, including after entry 256. getEntry may also match AndroidManifest.xml/.
    // An ordinary .apk download must never install an embedded package in its place.
    suspend fun format(zip: ZipFile, suffix: String, freeSpace: Long = Long.MAX_VALUE): String? {
        val job = currentCoroutineContext()
        var remaining = freeSpace
        var containsApk = false
        var bundletool = false
        for ((index, entry) in zip.entries().asSequence().withIndex()) {
            job.ensureActive()
            if (entry.isDirectory) continue
            if (entry.name == "AndroidManifest.xml") return "apk"
            if (entry.name == "toc.pb") bundletool = true
            // Extraction writes every file. The install session also stages each APK.
            // Keep looking for the outer manifest even when a bundle would not fit.
            val apk = entry.name.endsWith(".apk", ignoreCase = true)
            val copies = if (apk) 2 else 1
            remaining = if (entry.size in 0..remaining / copies) remaining - entry.size * copies else 0
            // Looking up the directory must not expand which unnamed archives may be unpacked.
            if (apk && (index < AppInstall.MAX_PROBE_ENTRIES || suffix in splitTypes)) containsApk = true
        }
        if (!containsApk || suffix == "apk" || remaining == 0L) return null
        // An unnamed bundle is safe to unpack locally, but has no reliable external MIME type.
        return if (bundletool) "apks" else suffix.takeIf(splitTypes::containsKey) ?: "bundle"
    }

    fun catalogSource(url: String): Source {
        // Query strings and fragments can name a different APK. Let the archive probe
        // identify downloads whose path has no package extension.
        val name = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        return Source(name.ifBlank { "package" })
    }

    // A picker selection and a catalog download own exactly one copy. Keep ownership here
    // even if the caller is cancelled while the provider returns to the main dispatcher.
    class Source(val name: String) {
        private val suffix = name.substringAfterLast('.', "").lowercase()
        private var staged: String? = null
        private var format: String? = null
        private var handedOff = false
        private var localArchive = false
        var cached: File? = null
            private set
        val target get() = staged ?: name
        // A single APK can have a split suffix. Apply the split preference to the detected format.
        val eligible get() = ShizukuSettings.getUseDefaultPackageHandler() &&
            (format == "apk" || (format in splitTypes && ShizukuSettings.getUseDefaultHandlerForSplits()))

        suspend fun prepare(context: Context, read: suspend (suspend (InputStream) -> Unit) -> Unit) {
            // Keep direct shell staging when disabled. A second copy can exhaust the data volume.
            if (ShizukuSettings.getUseDefaultPackageHandler()) {
                try {
                    read { cache(context, it) }
                    return
                } catch (_: CacheFailure) {
                    // Only a cache write failure warrants reopening the source in the shell workspace.
                    currentCoroutineContext().ensureActive()
                }
            }
            read { staged = AppInstall.stage(it, name) }
        }

        suspend fun cache(context: Context, input: InputStream, shellFileSize: Long? = null) {
            val dir = context.cacheDir
            pruneStaleHandoffs(context)
            if (shellFileSize != null && shellFileSize !in 1L until dir.usableSpace) throw IOException("Package does not fit in cache")
            val temp = write { File.createTempFile("installer-handoff-", ".tmp", dir) }
            retained.add(temp)
            try {
                write { temp.outputStream() }.use { out ->
                    AppInstall.copyPackage(input, shellFileSize) { bytes, count -> write { out.write(bytes, 0, count) } }
                }
                // Files can read a local bundle directly if keeping its snapshot would
                // crowd out extraction. The compressed archive size cannot predict that.
                val localBundle = shellFileSize != null && suffix in splitTypes &&
                    !ShizukuSettings.getUseDefaultHandlerForSplits()
                val kind = try {
                    val space = if (localBundle) dir.usableSpace else Long.MAX_VALUE
                    ZipFile(temp).use { format(it, suffix, space) }
                } catch (_: IOException) {
                    null
                }
                if (localBundle && kind == null) return
                // Preserve the original suffix for a damaged ZIP with readable local entries.
                val ext = when (kind) {
                    "bundle" -> "apks" // An unnamed bundle is only eligible for the built-in installer.
                    null -> suffix.takeIf { it == "apk" || it in splitTypes } ?: "bin"
                    else -> kind
                }
                val file = File(dir, "${temp.nameWithoutExtension}.$ext")
                currentCoroutineContext().ensureActive()
                retained.add(file)
                try {
                    if (!temp.renameTo(file)) throw CacheFailure(IOException("Could not name the cached package"))
                    cached = file
                    localArchive = shellFileSize != null
                } finally {
                    if (cached !== file) retained.remove(file)
                }
                format = kind
            } finally {
                retained.remove(temp)
                if (cached == null) temp.delete()
            }
        }

        suspend fun dispatch(): Boolean {
            if (!eligible) return false
            val activity = awaitResumedActivity()
            // Settings can change while an in-app update waits for the foreground.
            if (!eligible) return false
            val file = cached ?: return false
            return try {
                open(activity, file)
                handedOff = true
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }

        // Preview, external dispatch and the shell fallback all use the same bytes. Stage a
        // cached file only for a built-in install, removing the extra copy after that attempt.
        suspend fun install(options: AppInstall.Options, onOutput: (String) -> Unit = {}) =
            withContext(Dispatchers.IO) {
                val file = cached ?: return@withContext AppInstall.install(target, options, onOutput)
                if (file.extension in splitTypes) {
                    // After a failed handoff the built-in installer extracts the bundle. A
                    // local archive can stay in its shell path when the cache copy plus
                    // extraction would not fit, freeing that copy for extraction.
                    if (localArchive && !splitFits(file)) {
                        discardCache()
                        return@withContext AppInstall.install(target, options, onOutput)
                    }
                    return@withContext AppInstall.install(file.path, options, onOutput, file)
                }
                // Extract directly from the preview copy when a second copy would not fit.
                if (format == "apk" && file.usableSpace <= file.length()) {
                    return@withContext AppInstall.install(file.path, options, onOutput, file)
                }
                val path = file.inputStream().use { AppInstall.stage(it, file.name) }
                try {
                    AppInstall.install(path, options, onOutput)
                } finally {
                    AppInstall.removeStaged(path)
                }
            }

        private suspend fun splitFits(file: File): Boolean = try {
            ZipFile(file).use { format(it, file.extension, file.usableSpace) != null }
        } catch (_: IOException) {
            false
        }

        private fun discardCache() {
            cached?.let { file ->
                if (retained.remove(file) && !handedOff) file.delete()
            }
            cached = null
        }

        fun release() {
            discardCache()
            staged?.let(AppInstall::removeStaged)
        }
    }

    private class CacheFailure(cause: IOException) : IOException(cause)

    private inline fun <T> write(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw CacheFailure(e)
    }

    private fun open(activity: Activity, apk: File) {
        // Android can silently reject background launches. Wait for the manager UI and
        // restart the retention window immediately before granting temporary read access.
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
        val view = Intent(Intent.ACTION_VIEW).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val pm = activity.packageManager
        val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_RESOLVED_FILTER
        if (!apk.setLastModified(System.currentTimeMillis())) throw ActivityNotFoundException()
        if (apk.extension == "apk") {
            for (action in apkActions) {
                val intent = Intent(view).setAction(action).setDataAndType(uri, APK)
                val matches = pm.queryIntentActivities(intent, flags)
                val targets = matches.mapNotNull { match ->
                    val component = usableComponent(activity, match) ?: return@mapNotNull null
                    val filter = match.filter ?: return@mapNotNull null
                    // ACTION_VIEW needs an explicit APK MIME. ACTION_INSTALL_PACKAGE may use a
                    // package-installer action with a broader MIME declaration.
                    val installer = action == Intent.ACTION_INSTALL_PACKAGE && filter.hasAction(action)
                    if (!installer && !filter.declares(APK)) return@mapNotNull null
                    component to Intent(intent).setComponent(component)
                }.toMap()
                if (targets.isEmpty()) continue
                // Keep the implicit intent when every match declares APK handling so Android's
                // default installer applies directly without a chooser wrapper.
                if (targets.size == matches.size) return activity.startActivity(intent)
                val direct = targets[preferred(pm, intent, matches)] ?: targets.values.singleOrNull()
                if (direct != null) return activity.startActivity(direct)
                return startChooser(activity, targets.values.toList())
            }
            throw ActivityNotFoundException()
        }

        // Some APK installers declare only a wildcard for split archives. Offer the selected
        // installer in the chooser in that case, but never include generic wildcard viewers.
        val apkUri = uri.buildUpon().path("${uri.path?.substringBeforeLast('/')}/package.apk").build()
        val apkIntent = Intent(view).setAction(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(apkUri, APK)
        val installers = pm.queryIntentActivities(apkIntent, flags)
        val apkHandler = preferred(pm, apkIntent, installers)
        // INSTALL_PACKAGE and wildcard VIEW can live in separate filters on the same activity.
        val acceptsApk = apkHandler != null && installers.any { match ->
            usableComponent(activity, match) == apkHandler && match.filter?.declares(APK) == true
        }
        val choices = mutableMapOf<ComponentName, Intent>()
        val defaults = mutableSetOf<ComponentName>()
        var wildcard: Intent? = null
        for (type in splitTypes[apk.extension].orEmpty()) {
            val intent = Intent(view).setDataAndType(uri, type)
            val matches = pm.queryIntentActivities(intent, flags)
            val resolved = preferred(pm, intent, matches)
            for (match in matches) {
                val component = usableComponent(activity, match) ?: continue
                val filter = match.filter ?: continue
                val path = (0 until filter.countDataPaths()).any {
                    val pattern = filter.getDataPath(it)
                    pattern.path.replace("[.]", ".").endsWith(".${apk.extension}", true) &&
                        pattern.match(uri.path.orEmpty())
                }
                if (type in pathOnlyTypes && !path) continue
                val target = Intent(intent).setComponent(component)
                if (path || filter.declares(type)) {
                    choices.putIfAbsent(component, target)
                    if (component == resolved && matches.size > 1) defaults.add(component)
                } else if (component == apkHandler && acceptsApk) {
                    wildcard = target
                }
            }
        }
        val direct = choices[defaults.singleOrNull()] ?: choices[apkHandler]
        if (direct != null) return activity.startActivity(direct)
        wildcard?.let { choices.putIfAbsent(requireNotNull(it.component), it) }
        val candidates = choices.values.toList()
        if (candidates.isEmpty()) throw ActivityNotFoundException()
        if (candidates.size == 1 && wildcard == null) return activity.startActivity(candidates.first())
        startChooser(activity, candidates)
    }

    private fun IntentFilter.declares(type: String) = (0 until countDataTypes()).any { getDataType(it) == type }

    private fun usableComponent(activity: Activity, match: ResolveInfo) = match.activityInfo?.takeIf { info ->
        info.exported && info.packageName != activity.packageName &&
            (info.permission == null || activity.checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)
    }?.let { ComponentName(it.packageName, it.name) }

    private fun startChooser(activity: Activity, candidates: List<Intent>) {
        activity.startActivity(Intent.createChooser(candidates.first(), null)
            .putExtra(Intent.EXTRA_ALTERNATE_INTENTS, candidates.drop(1).toTypedArray()))
    }

    private fun preferred(pm: PackageManager, intent: Intent, matches: List<ResolveInfo>): ComponentName? {
        // A higher priority can win resolution without the user having chosen a default.
        val first = matches.firstOrNull() ?: return null
        val second = matches.getOrNull(1)
        if (second != null && (first.priority != second.priority ||
                first.preferredOrder != second.preferredOrder || first.isDefault != second.isDefault)
        ) return null
        return intent.resolveActivity(pm)
    }
}
