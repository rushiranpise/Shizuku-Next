package moe.shizuku.manager.ui.screen

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import moe.shizuku.manager.ui.component.AppAlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.files.PrivilegedFiles
import moe.shizuku.manager.install.AppInstall
import moe.shizuku.manager.module.ModuleCatalog
import moe.shizuku.manager.module.ModuleCatalogException
import moe.shizuku.manager.module.ModuleRepo
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.cardOutline
import moe.shizuku.manager.utils.CustomTabsHelper
import moe.shizuku.manager.utils.ExternalApkInstaller

/** What a catalog lists. */
enum class CatalogKind {
    /** Modules, found by the topic their authors put on them. */
    MODULES,

    /** Everything in the community's index of repositories. */
    APPS,
}

/** Their order options, in their order, each with the comparison it means. */
private enum class CatalogSort(val label: Int, val order: Comparator<ModuleRepo>) {
    RELEASED(R.string.catalog_sort_released, latestFirst { it.releasedAt }),
    STARS(R.string.catalog_sort_stars, compareByDescending { it.stars }),
    NAME(R.string.catalog_sort_name, compareBy { it.name.lowercase() }),
    ADDED(R.string.catalog_sort_added, latestFirst { it.addedAt }),
}

/** The publication window for the release that supplies the app's installable package. */
private enum class UpdatedWithin(val label: Int, val days: Int) {
    ANY(R.string.catalog_updated_any, 0),
    LAST_7(R.string.catalog_updated_last_7, 7),
    LAST_30(R.string.catalog_updated_last_30, 30),
    LAST_90(R.string.catalog_updated_last_90, 90),
}

/** Newest first, with an app that has no such date at all last rather than first. */
private fun latestFirst(date: (ModuleRepo) -> String): Comparator<ModuleRepo> =
    compareBy<ModuleRepo> { date(it).isEmpty() }.thenByDescending { date(it) }

/**
 * Whether a release was published within the last [days] days, where none means any time.
 *
 * The stamp is parsed by hand: the app runs on Android 7, where java.time is not available without
 * desugaring, and SimpleDateFormat is what the rest of this app reads dates with anyway.
 */
private fun withinDays(timestamp: String, days: Int, now: Long): Boolean {
    if (days <= 0) return true

    val at = isoMillis(timestamp) ?: return false

    return now - at in 0..TimeUnit.DAYS.toMillis(days.toLong())
}

/** An ISO 8601 UTC stamp in milliseconds, or null when it is empty or not one. */
private fun isoMillis(timestamp: String): Long? {
    if (timestamp.isBlank()) return null

    return runCatching {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply {
                timeZone = TimeZone.getTimeZone("UTC")
                isLenient = false
            }
            .parse(timestamp)
            ?.time
    }.getOrNull()
}

/**
 * One of the site's three controls: a button carrying the value in force, and its options behind it.
 *
 * A menu rather than a row of chips, because that is what the site has: the chips this screen used
 * to show were its own invention, and there are nine options between the three of these.
 */
@Composable
private fun <T> CatalogFilter(
    label: String,
    text: @Composable (T) -> String,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }

    Box {
        FilledTonalButton(onClick = { open = true }) {
            // The name of the control rather than the value in force: three of these sit in a row,
            // and three answers spelled out do not fit. What each is set to is in its menu.
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(text(option)) },
                    trailingIcon = { Checkbox(checked = option == selected, onCheckedChange = null) },
                    onClick = {
                        onSelect(option)
                        open = false
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun CatalogScreen(
    kind: CatalogKind,
    installedKeys: Set<String>,
    onBack: () -> Unit,
    onInstalled: () -> Unit,
) {
    // The modules list is their Module Repo screen; this screen is only the apps list now. The
    // kind is kept so both callers read the same either way.
    if (kind == CatalogKind.MODULES) {
        ModuleRepoScreen(
            installedKeys = installedKeys,
            onBack = onBack,
            onInstalled = onInstalled
        )
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val checkedReleases by ModuleCatalog.appReleases.collectAsState()

    var repos by remember { mutableStateOf<List<ModuleRepo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // The newest installable releases come first when the catalog opens.
    var sort by remember { mutableStateOf(CatalogSort.RELEASED) }
    var category by remember { mutableStateOf<String?>(null) }
    var updatedWithin by remember { mutableStateOf(UpdatedWithin.ANY) }

    var searching by remember { mutableStateOf(false) }
    var openRepo by remember { mutableStateOf<String?>(null) }
    var installing by remember { mutableStateOf<String?>(null) }
    var installError by remember { mutableStateOf<String?>(null) }

    suspend fun loadIndex() {
        try {
            repos = ModuleCatalog.index()
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
        }
    }

    LaunchedEffect(kind) { loadIndex() }

    val all = repos ?: emptyList()

    // Every category the list carries, which is what the site's own category menu offers. The
    // few languages this screen used to filter by were this app's invention, not the site's.
    val categories = remember(all) {
        all.map { it.category }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }

    val matches = remember(all, query, category) {
        all.filter { repo ->
            // Their search box matches what theirs does: what the app is called, what it says
            // about itself, the topics on it, its language, and who wrote it.
            val matchesQuery = query.isBlank() ||
                repo.fullName.contains(query, ignoreCase = true) ||
                repo.description.contains(query, ignoreCase = true) ||
                repo.language.orEmpty().contains(query, ignoreCase = true) ||
                repo.owner?.login.orEmpty().contains(query, ignoreCase = true) ||
                repo.topics.any { it.contains(query, ignoreCase = true) }

            matchesQuery && (category == null || repo.category == category)
        }
    }

    // More Apps used the repository's last update for recency. Apply the effective release first
    // so the card, date filter, sort order and install action refer to the same package.
    val candidates = remember(matches, checkedReleases, sort) {
        matches.map { it.withAppRelease(checkedReleases) }.sortedWith(sort.order)
    }
    val shown = remember(candidates, updatedWithin) {
        val now = System.currentTimeMillis()
        candidates.filter { withinDays(it.releasedAt, updatedWithin.days, now) }
    }

    fun visibleRepos(): List<String> = listState.layoutInfo.visibleItemsInfo
        .mapNotNull { it.key as? String }
        .take(RELEASE_CHECK_BATCH_SIZE)

    // The index can populate the list immediately. Verify visible releases once scrolling settles
    // so passing through a long list does not spend the GitHub request budget.
    LaunchedEffect(listState) {
        snapshotFlow { if (listState.isScrollInProgress) emptyList() else visibleRepos() }
            .debounce(300)
            .collect { visible -> ModuleCatalog.checkAppReleases(visible) }
    }

    LaunchedEffect(openRepo) {
        openRepo?.let {
            ModuleCatalog.checkAppReleases(listOf(it), ModuleCatalog.AppReleaseCheck.EXPANDED)
        }
    }

    fun refreshReleases() {
        if (refreshing || (repos == null && error == null)) return
        val expanded = openRepo?.takeIf { name -> shown.any { it.fullName == name } }
        val targets = expanded?.let { listOf(it) } ?: visibleRepos().ifEmpty {
            // A stale snapshot may hide every search match under the publication-date filter.
            candidates.take(RELEASE_CHECK_BATCH_SIZE).map { it.fullName }
        }
        refreshing = true
        scope.launch {
            try {
                if (repos == null) loadIndex()
                ModuleCatalog.checkAppReleases(targets.distinct(), ModuleCatalog.AppReleaseCheck.REFRESH)
            } finally {
                refreshing = false
            }
        }
    }

    fun installApp(repo: ModuleRepo, release: ModuleRepo.RepoRelease) {
        if (installing != null) return
        val extension = release.packageExtension ?: return
        installing = repo.fullName

        scope.launch {
            var cached: File? = null
            var handedOff = false
            var staged: String? = null
            val genericError = context.getString(R.string.catalog_install_failed)

            try {
                if (extension == "apk") {
                    val apk = ModuleCatalog.stream(release.apkUrl) { body ->
                        val directory = File(context.cacheDir, "catalog-apks").apply { mkdirs() }
                        // Android reads the granted URI after launch, so keep recent handoffs.
                        val oldest = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
                        directory.listFiles()?.forEach {
                            if (it.isFile && it.lastModified() < oldest) it.delete()
                        }
                        File.createTempFile("catalog-", ".apk", directory).also { file ->
                            cached = file
                            file.outputStream().use { output ->
                                if (body.copyTo(output) == 0L) throw ModuleCatalogException(genericError)
                            }
                        }
                    }
                    ExternalApkInstaller.open(context, apk)
                    handedOff = true
                } else {
                    // Stream bundles straight into the shell's own directory, the same staging
                    // the Installer screen uses for a file somebody picked.
                    val path = ModuleCatalog.stream(release.apkUrl) { body ->
                        AppInstall.stage(body, "catalog-${UUID.randomUUID()}.$extension")
                            ?.also { staged = it }
                    } ?: throw ModuleCatalogException(genericError)
                    val outcome = AppInstall.install(path, AppInstall.Options())
                    if (outcome is AppInstall.Outcome.Failed) {
                        // A package the platform refused can say why in its own words.
                        installError = outcome.message.ifBlank { genericError }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                installError = e.message?.takeIf { it.isNotBlank() } ?: genericError
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    // The completed shell install no longer needs its copy. A dispatched APK
                    // stays in cache for the handler to read under the read grant.
                    if (!handedOff) cached?.delete()
                    staged?.let { runCatching { PrivilegedFiles.delete(it) } }
                }
                installing = null
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                // The search the module screens have: the title itself becomes the field when the
                // magnifier is pressed, rather than a field sitting in the list under it.
                if (searching) {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth().televisionTextInput(TextFieldDefaults.shape),
                        placeholder = { Text(stringResource(R.string.catalog_search)) },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        )
                    )
                } else {
                    Text(stringResource(R.string.catalog_apps_title))
                }
            },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            },
            actions = {
                IconButton(onClick = { refreshReleases() }) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.device_refresh)
                    )
                }
                if (searching) {
                    IconButton(onClick = { searching = false; query = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = null)
                    }
                } else {
                    IconButton(onClick = { searching = true }) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = stringResource(R.string.catalog_search)
                        )
                    }
                }
            }
        )

        if (refreshing || (repos == null && error == null)) {
            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            item {
                // The site's three controls, one row: what each is set to is inside its menu, so
                // the buttons carry the name of the control and nothing else.
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        CatalogFilter(
                            label = stringResource(R.string.catalog_filter_sort),
                            text = { stringResource(it.label) },
                            options = CatalogSort.entries,
                            selected = sort,
                            onSelect = { sort = it }
                        )
                    }

                    item {
                        CatalogFilter(
                            label = stringResource(R.string.catalog_filter_category),
                            text = { it ?: stringResource(R.string.catalog_filter_all_categories) },
                            options = listOf(null) + categories,
                            selected = category,
                            onSelect = { category = it }
                        )
                    }

                    item {
                        CatalogFilter(
                            label = stringResource(R.string.catalog_filter_updated),
                            text = { stringResource(it.label) },
                            options = UpdatedWithin.entries,
                            selected = updatedWithin,
                            onSelect = { updatedWithin = it }
                        )
                    }
                }
            }

            error?.let { message ->
                item {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            items(shown, key = { it.fullName }) { repo ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        // Invisible on the black theme without it: see Modifier.cardOutline.
                        .cardOutline(),
                    onClick = {
                        openRepo = if (openRepo == repo.fullName) null else repo.fullName
                    }
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Avatar(url = repo.avatarUrl)

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 14.dp)
                            ) {
                                Text(
                                    text = repo.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = repo.owner?.login.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }

                            Icon(
                                imageVector = if (openRepo == repo.fullName) {
                                    Icons.Filled.KeyboardArrowUp
                                } else {
                                    Icons.Filled.KeyboardArrowDown
                                },
                                contentDescription = null
                            )
                        }

                        if (repo.description.isNotEmpty()) {
                            Text(
                                text = repo.description,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 10.dp),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Star,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(text = " ${repo.stars}", style = MaterialTheme.typography.labelMedium)
                            repo.language?.let { language ->
                                Text(text = "  -  $language", style = MaterialTheme.typography.labelMedium)
                            }
                            repo.releasedAt.take(10).takeIf { it.isNotEmpty() }?.let { published ->
                                Text(text = "  -  $published", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        if (openRepo == repo.fullName) {
                            val release = repo.release

                            Text(
                                text = stringResource(
                                    R.string.catalog_latest_release,
                                    release?.let { it.tag.ifEmpty { it.name } }
                                        ?.ifEmpty { stringResource(R.string.catalog_no_release) }
                                        ?: stringResource(R.string.catalog_no_release)
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 12.dp)
                            )

                            Text(
                                text = release?.fileName
                                    ?: stringResource(R.string.catalog_no_apk),
                                style = MaterialTheme.typography.bodySmall
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (release != null) {
                                    PillButton(
                                        enabled = installing == null,
                                        onClick = { installApp(repo, release) }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Download,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = stringResource(
                                                if (installing == repo.fullName) {
                                                    R.string.modules_catalog_installing
                                                } else {
                                                    R.string.modules_catalog_install
                                                }
                                            ),
                                            modifier = Modifier.padding(start = 8.dp)
                                        )
                                    }
                                }

                                PillButtonQuiet(onClick = {
                                    CustomTabsHelper.launchUrlOrCopy(context, repo.htmlUrl)
                                }) {
                                    Icon(
                                        imageVector = Icons.Outlined.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.catalog_view_github),
                                        modifier = Modifier.padding(start = 8.dp)
                                    )
                                }
                            }

                        }
                    }
                }
            }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = 16.dp,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }
    }

    installError?.let { message ->
        AppAlertDialog(
            onDismissRequest = { installError = null },
            title = { Text(stringResource(R.string.catalog_apps_title)) },
            text = { Text(message) },
            confirmButton = {
                PillButton(onClick = { installError = null }) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        )
    }
}

private const val RELEASE_CHECK_BATCH_SIZE = 8

/** A repository's avatar, fetched once and kept for as long as the row is. */
@Composable
private fun Avatar(url: String?) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect

        bitmap = runCatching {
            val bytes = ModuleCatalog.download(url)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }

    val image = bitmap

    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Crop
        )
    } else {
        // A placeholder of the same size, so the row does not move when the image lands.
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
    }
}
