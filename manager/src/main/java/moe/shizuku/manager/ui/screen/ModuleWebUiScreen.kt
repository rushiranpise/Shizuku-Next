package moe.shizuku.manager.ui.screen

import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.shizuku.manager.module.AdbModule
import moe.shizuku.manager.module.AdbModuleManager
import moe.shizuku.manager.module.ModuleCommandRequest
import moe.shizuku.manager.module.ModuleJsBridge
import moe.shizuku.manager.module.ModuleProp
import moe.shizuku.manager.module.ModuleSettings
import moe.shizuku.manager.module.ModuleWebUi

/**
 * A module's own page, running inside this app.
 *
 * Two things about this WebView are the point of it. It has no internet - a page with a bridge back
 * into Shizuku does not also get a network this app cannot see - and its bridge is the whole of what
 * the page can reach: the information the format says it gets, commands that a person approves
 * unless they have marked that module trusted, and a way to ask for the module settings to be
 * opened - the page a person lands on to be told the access is wrong is the one place a shortcut
 * to the fix belongs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleWebUiScreen(
    module: AdbModule,
    active: Boolean = true,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val webRoot = module.webRoot ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingCommand by remember { mutableStateOf<ModuleCommandRequest?>(null) }
    var approval by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var disposed by remember { mutableStateOf(false) }
    val approvalMutex = remember { Mutex() }

    DisposableEffect(module.id) {
        onDispose {
            disposed = true
            pendingCommand = null
            approval?.complete(false)
            approval = null
            webView?.run {
                removeJavascriptInterface("Shizuku")
                stopLoading()
                destroy()
            }
            webView = null
        }
    }

    val approve: suspend (ModuleCommandRequest) -> Boolean = { request ->
        if (withContext(Dispatchers.IO) { ModuleSettings.verifyTrusted(request.module) }) {
            true
        } else {
            approvalMutex.withLock {
                if (disposed) {
                    false
                } else {
                    val answer = CompletableDeferred<Boolean>()
                    withContext(Dispatchers.Main.immediate) {
                        if (disposed) {
                            answer.complete(false)
                        } else {
                            approval = answer
                            pendingCommand = request
                        }
                    }
                    answer.await()
                }
            }
        }
    }

    // Android's back, and the page's own history first: a page that has gone somewhere inside
    // itself goes back a step, and only when there is nowhere left in it does back leave for the
    // module list - which the module screen's own back handler does. Switched off with the tab.
    BackHandler(enabled = active && canGoBack) { webView?.goBack() }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(module.name) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            }
        )

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            factory = { context ->
                WebView(context).apply {
                    webView = this

                    settings.javaScriptEnabled = true
                    settings.blockNetworkLoads = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.allowFileAccessFromFileURLs = false
                    settings.allowUniversalAccessFromFileURLs = false

                    // Pages that keep a little state expect to find it where they left it.
                    settings.domStorageEnabled = true

                    // The app is dark and a module's page often is not, and the page that cannot
                    // reach its own stylesheet - the internet is off, which is the point - is
                    // exactly the plainest one. Letting the platform darken a light page keeps it
                    // from glaring when everything around it is dark.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        settings.isAlgorithmicDarkeningAllowed = true
                    }

                    CookieManager.getInstance().setAcceptCookie(false)
                    refuseServiceWorkers()

                    val canonicalRoot = runCatching { webRoot.canonicalFile }.getOrNull()

                    // Serve the module purely from a virtual origin of its own, so its scripts cannot
                    // read app-private files over file://, reach what another module's page kept, or
                    // navigate to another origin while holding the Shizuku bridge.
                    fun isOwn(uri: Uri) =
                        ModuleWebUi.isOwnOrigin(module.id, uri.scheme, uri.host, uri.port)

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: WebResourceRequest,
                        ): Boolean = !isOwn(request.url)

                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest,
                        ): WebResourceResponse {
                            val uri = request.url
                            if (!isOwn(uri)) {
                                return forbiddenWebResponse()
                            }
                            val root = canonicalRoot ?: return notFoundWebResponse()
                            return serveModuleAsset(root, uri.path)
                        }

                        override fun doUpdateVisitedHistory(
                            view: WebView,
                            url: String?,
                            isReload: Boolean,
                        ) {
                            canGoBack = view.canGoBack()
                        }
                    }

                    addJavascriptInterface(
                        ModuleJsBridge(module, onOpenSettings) { command, timeoutSeconds ->
                            AdbModuleManager.runWebUiCommand(module, command, approve, timeoutSeconds)
                        },
                        "Shizuku"
                    )

                    loadUrl(
                        "${ModuleWebUi.SCHEME}://${ModuleWebUi.hostFor(module.id)}/" +
                            ModuleProp.WEB_UI_ENTRY
                    )
                }
            }
        )
    }

    pendingCommand?.let { request ->
        CommandReviewDialog(
            request = request,
            onApprove = { trust ->
                pendingCommand = null
                scope.answerApproved(context, request.module, trust, approval)
                approval = null
            },
            onReject = {
                pendingCommand = null
                approval?.complete(false)
                approval = null
            }
        )
    }
}

/**
 * Keeps a page from installing a service worker.
 *
 * A worker outlives the page that registered it and answers for its origin from then on, through
 * requests the page's own WebViewClient never sees. The controller is one for the whole app, which
 * is what is wanted: no page here has a use for one. Refusing the script is what makes the
 * registration fail, in the way a page without worker support already has to handle.
 */
private fun refuseServiceWorkers() {
    runCatching {
        ServiceWorkerController.getInstance().apply {
            serviceWorkerWebSettings.blockNetworkLoads = true
            serviceWorkerWebSettings.allowFileAccess = false
            serviceWorkerWebSettings.allowContentAccess = false
            setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse =
                    forbiddenWebResponse()
            })
        }
    }
}

private fun serveModuleAsset(canonicalRoot: File, rawPath: String?): WebResourceResponse {
    val relative = rawPath.orEmpty().trimStart('/').ifEmpty { ModuleProp.WEB_UI_ENTRY }
    if (relative.contains('\u0000')) return forbiddenWebResponse()

    val target = runCatching { File(canonicalRoot, relative).canonicalFile }.getOrNull()
        ?: return notFoundWebResponse()

    val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separatorChar
    if (!target.path.startsWith(rootPrefix) || !target.isFile) {
        return forbiddenWebResponse()
    }

    val mime = guessMimeType(target.name)
    val encoding = if (mime.startsWith("text/") || mime == "application/javascript" || mime == "application/json" || mime == "image/svg+xml") {
        "UTF-8"
    } else {
        null
    }
    return runCatching {
        WebResourceResponse(mime, encoding, FileInputStream(target))
    }.getOrElse { notFoundWebResponse() }
}

private fun guessMimeType(filename: String): String {
    val ext = filename.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "html", "htm" -> "text/html"
        "js", "mjs" -> "application/javascript"
        "css" -> "text/css"
        "json" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "ico" -> "image/x-icon"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "wasm" -> "application/wasm"
        "txt" -> "text/plain"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}

private fun forbiddenWebResponse(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "UTF-8",
    403,
    "Forbidden",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0))
)

private fun notFoundWebResponse(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "UTF-8",
    404,
    "Not Found",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0))
)
