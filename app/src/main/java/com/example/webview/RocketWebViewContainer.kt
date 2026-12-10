package com.example.webview

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Message
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.JavascriptInterface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WebAssetOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.R
import com.example.customer.MainPanelDomBridge
import com.example.ui.JsDialogState

@Composable
fun RocketWebViewContainer(
    webViewHolder: WebViewHolder,
    isRefreshing: Boolean,
    isRefreshEnabled: Boolean,
    isDesktopMode: Boolean,
    isVisible: Boolean,
    onSwipeRefresh: () -> Unit,
    onPageStarted: (url: String?, canGoBack: Boolean) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onPageFinished: (url: String?, title: String?, canGoBack: Boolean) -> Unit,
    onTitleChanged: (String?) -> Unit,
    onMainFrameError: (errorCode: Int, description: String, failingUrl: String, isSslError: Boolean) -> Unit,
    onShowJsDialog: (JsDialogState) -> Unit,
    onOpenFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams?) -> Boolean,
    onCreatePopupWindow: (WebView) -> Unit,
    onClosePopupWindow: () -> Unit,
    onDownloadStarted: (fileName: String) -> Unit,
    onBlobSaved: (DownloadedFileInfo) -> Unit,
    onDownloadFailed: () -> Unit,
    onExternalIntentError: (String) -> Unit,
    modifier: Modifier = Modifier,
    containerTestTag: String = "rocket_webview_container",
    onHttpError: ((statusCode: Int, failingUrl: String) -> Unit)? = null,
    onAutoSyncPayload: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    var retryTick by remember { mutableIntStateOf(0) }
    var webViewFailed by remember { mutableStateOf(false) }
    var webViewErrorMessage by remember { mutableStateOf<String?>(null) }

    val preparedWebView = remember(webViewHolder, retryTick) {
        val created = webViewHolder.getOrCreateWebViewOrNull(context) { createdWebView ->
            configureWebView(
                context = context,
                webView = createdWebView,
                isPopup = false,
                isDesktopModeProvider = { webViewHolder.isDesktopMode },
                onPageStarted = onPageStarted,
                onProgressChanged = onProgressChanged,
                onPageFinished = onPageFinished,
                onTitleChanged = onTitleChanged,
                onMainFrameError = onMainFrameError,
                onHttpError = onHttpError,
                onShowJsDialog = onShowJsDialog,
                onOpenFileChooser = onOpenFileChooser,
                onCreatePopupWindow = { resultMsg ->
                    val popupWebView = runCatching {
                        SafeActionModeWebView(context).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    }.getOrNull()
                    if (popupWebView == null) {
                        onExternalIntentError(context.getString(R.string.webview_unavailable_title))
                        return@configureWebView false
                    }
                    configureWebView(
                        context = context,
                        webView = popupWebView,
                        isPopup = true,
                        isDesktopModeProvider = { webViewHolder.isDesktopMode },
                        onPageStarted = { _, _ -> },
                        onProgressChanged = {},
                        onPageFinished = { _, _, _ -> },
                        onTitleChanged = {},
                        onMainFrameError = { _, _, _, _ -> },
                        onHttpError = null,
                        onShowJsDialog = onShowJsDialog,
                        onOpenFileChooser = onOpenFileChooser,
                        onCreatePopupWindow = { _ -> false },
                        onClosePopupWindow = onClosePopupWindow,
                        onDownloadStarted = onDownloadStarted,
                        onBlobSaved = onBlobSaved,
                        onDownloadFailed = onDownloadFailed,
                        onExternalIntentError = onExternalIntentError,
                        onPopupExternalNavigation = onClosePopupWindow
                    )
                    onCreatePopupWindow(popupWebView)
                    val transport = resultMsg?.obj as? WebView.WebViewTransport
                    if (transport != null) {
                        transport.webView = popupWebView
                        resultMsg.sendToTarget()
                        true
                    } else {
                        onClosePopupWindow()
                        false
                    }
                },
                onClosePopupWindow = onClosePopupWindow,
                onDownloadStarted = onDownloadStarted,
                onBlobSaved = onBlobSaved,
                onDownloadFailed = onDownloadFailed,
                onExternalIntentError = onExternalIntentError,
                onAutoSyncPayload = onAutoSyncPayload,
                autoSyncState = webViewHolder,
                onPopupExternalNavigation = {}
            )
            createdWebView.post {
                if (createdWebView.url.isNullOrBlank()) {
                    createdWebView.loadUrl(webViewHolder.initialUrl)
                }
            }
        }
        webViewFailed = (created == null)
        webViewErrorMessage = webViewHolder.lastCreationError
        created
    }

    if (preparedWebView == null || webViewFailed) {
        if (isVisible) {
            WebViewUnavailableFallback(
                detailMessage = webViewErrorMessage,
                onRetry = { retryTick++ },
                onOpenExternal = {
                    launchExternalUri(context, Uri.parse(webViewHolder.initialUrl), onExternalIntentError)
                },
                modifier = modifier.testTag("${containerTestTag}_fallback")
            )
        }
        return
    }

    AndroidView(
        factory = { viewContext ->
            val webView = preparedWebView
            (webView.parent as? ViewGroup)?.removeView(webView)

            SwipeRefreshLayout(viewContext).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setColorSchemeColors(0xFF1D63ED.toInt(), 0xFF38BDF8.toInt())
                setProgressBackgroundColorSchemeColor(0xFF0F294A.toInt())
                setOnChildScrollUpCallback { _, _ ->
                    webView.scrollY > 0 || webView.canScrollVertically(-1)
                }
                setOnRefreshListener {
                    onSwipeRefresh()
                }
                addView(
                    webView,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
        },
        update = { swipeRefresh ->
            val targetVisibility = if (isVisible) View.VISIBLE else View.GONE
            if (swipeRefresh.visibility != targetVisibility) {
                if (targetVisibility == View.GONE) {
                    (webViewHolder.webView as? SafeActionModeWebView)?.finishActiveFloatingActionMode()
                }
                swipeRefresh.visibility = targetVisibility
            }
            val targetRefreshing = isRefreshing && isVisible
            if (swipeRefresh.isRefreshing != targetRefreshing) {
                swipeRefresh.isRefreshing = targetRefreshing
            }
            val targetEnabled = isRefreshEnabled && isVisible
            if (swipeRefresh.isEnabled != targetEnabled) {
                swipeRefresh.isEnabled = targetEnabled
            }
            webViewHolder.syncDesktopModeState(isDesktopMode)
        },
        modifier = modifier.testTag(containerTestTag)
    )
}

@Composable
internal fun WebViewUnavailableFallback(
    detailMessage: String?,
    onRetry: () -> Unit,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WebAssetOff,
                    contentDescription = stringResource(R.string.webview_unavailable_title),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(44.dp)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.webview_unavailable_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.webview_unavailable_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (!detailMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = detailMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(modifier = Modifier.height(18.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onRetry,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.webview_retry_button))
                    }
                    Button(
                        onClick = onOpenExternal,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.webview_open_external_button))
                    }
                }
            }
        }
    }
}

class WebViewHolder(
    val initialUrl: String = UrlPolicy.BASE_URL
) {
    var webView: WebView? = null
        private set

    var lastCreationError: String? = null
        private set

    var isDesktopMode: Boolean = false
        private set

    internal var hasAttemptedAutoLogin: Boolean = false
    internal var hasCompletedInitialDiscovery: Boolean = false

    private var defaultUserAgent: String? = null

    fun getOrCreateWebViewOrNull(context: Context, onCreated: (WebView) -> Unit): WebView? {
        val existing = webView
        if (existing != null) return existing

        return try {
            val created = SafeActionModeWebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(0xFF0A1C32.toInt())
            }
            defaultUserAgent = runCatching { created.settings.userAgentString }.getOrNull()
            webView = created
            lastCreationError = null
            onCreated(created)
            created
        } catch (err: Throwable) {
            lastCreationError = err.localizedMessage ?: err::class.java.simpleName
            null
        }
    }

    fun getOrCreateWebView(context: Context, onCreated: (WebView) -> Unit): WebView {
        return getOrCreateWebViewOrNull(context, onCreated)
            ?: throw IllegalStateException(lastCreationError ?: "WebView unavailable")
    }

    fun syncDesktopModeState(enabled: Boolean) {
        isDesktopMode = enabled
    }

    fun setDesktopMode(enabled: Boolean) {
        isDesktopMode = enabled
        val current = webView ?: return
        val mobileUa = defaultUserAgent ?: current.settings.userAgentString
        if (defaultUserAgent == null) {
            defaultUserAgent = mobileUa
        }
        current.settings.apply {
            userAgentString = if (enabled) DESKTOP_USER_AGENT else mobileUa
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        current.setInitialScale(0)
        reloadOrLoadHome()
    }

    companion object {
        internal const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }

    fun reloadOrLoadHome() {
        val current = webView ?: return
        val currentUrl = current.url
        if (currentUrl.isNullOrBlank() || currentUrl == "about:blank") {
            current.loadUrl(initialUrl)
        } else {
            current.reload()
        }
    }

    fun loadHome() {
        webView?.loadUrl(initialUrl)
    }

    fun loadUrl(url: String) {
        if (!UrlPolicy.isAllowedHttpsUrl(url)) return
        webView?.loadUrl(url)
    }

    fun evaluateJs(script: String, onResult: ((String?) -> Unit)? = null) {
        val current = webView ?: return
        current.evaluateJavascript(script) { value ->
            onResult?.invoke(value)
        }
    }

    fun resetSessionAndLoad(url: String) {
        if (!UrlPolicy.isAllowedHttpsUrl(url)) return
        val cm = runCatching { CookieManager.getInstance() }.getOrNull()
        if (cm == null) {
            webView?.post { webView?.loadUrl(url) }
            return
        }
        runCatching {
            cm.removeAllCookies {
                runCatching { cm.flush() }
                webView?.post {
                    webView?.loadUrl(url)
                }
            }
        }.onFailure {
            webView?.post { webView?.loadUrl(url) }
        }
    }

    fun canGoBack(): Boolean = webView?.canGoBack() == true

    fun goBack() {
        webView?.goBack()
    }

    fun onResume() {
        runCatching { webView?.onResume() }
    }

    fun onPause() {
        val current = webView ?: return
        (current as? SafeActionModeWebView)?.finishActiveFloatingActionMode()
        runCatching { CookieManager.getInstance()?.flush() }
        runCatching { current.onPause() }
    }

    fun destroy() {
        val wv = webView ?: return
        (wv as? SafeActionModeWebView)?.finishActiveFloatingActionMode()
        runCatching { CookieManager.getInstance()?.flush() }
        (wv.parent as? ViewGroup)?.removeView(wv)
        runCatching { wv.stopLoading() }
        runCatching { wv.destroy() }
        webView = null
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun configureWebView(
    context: Context,
    webView: WebView,
    isPopup: Boolean,
    isDesktopModeProvider: () -> Boolean,
    onPageStarted: (url: String?, canGoBack: Boolean) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onPageFinished: (url: String?, title: String?, canGoBack: Boolean) -> Unit,
    onTitleChanged: (String?) -> Unit,
    onMainFrameError: (errorCode: Int, description: String, failingUrl: String, isSslError: Boolean) -> Unit,
    onHttpError: ((statusCode: Int, failingUrl: String) -> Unit)?,
    onShowJsDialog: (JsDialogState) -> Unit,
    onOpenFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams?) -> Boolean,
    onCreatePopupWindow: (Message?) -> Boolean,
    onClosePopupWindow: () -> Unit,
    onDownloadStarted: (fileName: String) -> Unit,
    onBlobSaved: (DownloadedFileInfo) -> Unit,
    onDownloadFailed: () -> Unit,
    onExternalIntentError: (String) -> Unit,
    onAutoSyncPayload: ((String) -> Unit)? = null,
    autoSyncState: WebViewHolder? = null,
    onPopupExternalNavigation: () -> Unit
) {
    runCatching {
        CookieManager.getInstance()?.apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
    }

    webView.settings.apply {
        if (isDesktopModeProvider()) {
            userAgentString = WebViewHolder.DESKTOP_USER_AGENT
        }
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        useWideViewPort = true
        loadWithOverviewMode = true
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        allowContentAccess = true
        allowFileAccess = false
        @Suppress("DEPRECATION")
        allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        allowUniversalAccessFromFileURLs = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        cacheMode = WebSettings.LOAD_DEFAULT
        javaScriptCanOpenWindowsAutomatically = true
        setSupportMultipleWindows(!isPopup)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            safeBrowsingEnabled = true
        }
    }

    webView.addJavascriptInterface(
        BlobDownloadBridge(
            context = context,
            onSaved = onBlobSaved,
            onError = onDownloadFailed
        ),
        "RocketBlobBridge"
    )

    if (!isPopup && onAutoSyncPayload != null) {
        webView.addJavascriptInterface(
            AutoSyncJsBridge(onAutoSyncPayload),
            "RocketAutoSyncBridge"
        )
    }

    webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
        if (url.startsWith("blob:", ignoreCase = true)) {
            DownloadHelper.triggerBlobDownload(webView, url, mimeType)
            return@setDownloadListener
        }
        val enqueued = DownloadHelper.enqueueHttpsDownload(
            context = context,
            url = url,
            userAgent = userAgent,
            contentDisposition = contentDisposition,
            mimeType = mimeType
        )
        if (enqueued != null) {
            onDownloadStarted(enqueued.second)
        } else {
            onExternalIntentError(context.getString(R.string.blocked_unsafe_url))
        }
    }

    webView.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?
        ): Boolean {
            val uri = request?.url ?: return false
            return when (val action = UrlPolicy.classifyUri(uri)) {
                is UriAction.LoadInWebView -> false
                is UriAction.OpenExternalApp -> {
                    launchExternalUri(context, action.uri, onExternalIntentError)
                    if (isPopup) onPopupExternalNavigation()
                    true
                }
                is UriAction.OpenExternalBrowser -> {
                    launchExternalUri(context, action.uri, onExternalIntentError)
                    if (isPopup) onPopupExternalNavigation()
                    true
                }
                is UriAction.BlockUnsafe -> {
                    onExternalIntentError(context.getString(R.string.blocked_unsafe_url))
                    if (isPopup) onPopupExternalNavigation()
                    true
                }
            }
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            (view as? SafeActionModeWebView)?.finishActiveFloatingActionMode()
            onPageStarted(url, view?.canGoBack() == true)
        }

        override fun onPageCommitVisible(view: WebView?, url: String?) {
            super.onPageCommitVisible(view, url)
            view?.setBackgroundColor(0xFFFFFFFF.toInt())
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            runCatching { CookieManager.getInstance()?.flush() }
            if (isDesktopModeProvider() && view != null) {
                applyDesktopViewport(view)
            }
            if (!isPopup && view != null && !url.isNullOrBlank()) {
                val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
                if (UrlPolicy.isTrustedHost(host)) {
                    if (UrlPolicy.isLoginPageUrl(url)) {
                        val creds = MainPanelDomBridge.configuredMainPanelCredentials()
                        if (creds != null && autoSyncState?.hasAttemptedAutoLogin == false) {
                            autoSyncState.hasAttemptedAutoLogin = true
                            view.postDelayed({
                                view.evaluateJavascript(
                                    MainPanelDomBridge.buildAutoLoginJs(creds.first, creds.second),
                                    null
                                )
                            }, 450L)
                        }
                    } else if (onAutoSyncPayload != null) {
                        val isClientOrMonitoring = url.contains("client", ignoreCase = true) ||
                            url.contains("monitor", ignoreCase = true) ||
                            url.contains("active", ignoreCase = true) ||
                            url.contains("pppoe", ignoreCase = true) ||
                            url.contains("dashboard", ignoreCase = true) ||
                            url.contains("home", ignoreCase = true)
                        val discoverLinks = (autoSyncState?.hasCompletedInitialDiscovery == false) || isClientOrMonitoring
                        if (autoSyncState != null && !autoSyncState.hasCompletedInitialDiscovery) {
                            autoSyncState.hasCompletedInitialDiscovery = true
                        }
                        view.postDelayed({
                            view.evaluateJavascript(
                                MainPanelDomBridge.buildAutoSyncSnapshotJs(
                                    includeSameOriginDiscovery = discoverLinks,
                                    preferredClientListUrl = if (discoverLinks) UrlPolicy.CLIENT_LIST_URL else "",
                                    preferredMonitoringUrl = if (discoverLinks) UrlPolicy.ACTIVE_MONITORING_URL else ""
                                ),
                                null
                            )
                        }, 900L)
                        view.postDelayed({
                            view.evaluateJavascript(
                                MainPanelDomBridge.buildAutoSyncSnapshotJs(
                                    includeSameOriginDiscovery = false,
                                    preferredClientListUrl = UrlPolicy.CLIENT_LIST_URL,
                                    preferredMonitoringUrl = UrlPolicy.ACTIVE_MONITORING_URL
                                ),
                                null
                            )
                        }, 2800L)
                    }
                }
            }
            onPageFinished(url, view?.title, view?.canGoBack() == true)
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?
        ) {
            super.onReceivedError(view, request, error)
            if (request?.isForMainFrame == true) {
                onMainFrameError(
                    error?.errorCode ?: -1,
                    error?.description?.toString().orEmpty(),
                    request.url?.toString().orEmpty(),
                    false
                )
            }
        }

        override fun onReceivedHttpError(
            view: WebView?,
            request: WebResourceRequest?,
            errorResponse: WebResourceResponse?
        ) {
            super.onReceivedHttpError(view, request, errorResponse)
            if (request?.isForMainFrame == true) {
                onHttpError?.invoke(
                    errorResponse?.statusCode ?: 0,
                    request.url?.toString().orEmpty()
                )
            }
        }

        override fun onReceivedSslError(
            view: WebView?,
            handler: SslErrorHandler?,
            error: SslError?
        ) {
            // Never bypass SSL validation
            handler?.cancel()
            val errorHost = runCatching { Uri.parse(error?.url.orEmpty()).host.orEmpty() }.getOrDefault("")
            if (errorHost.isEmpty() || UrlPolicy.isTrustedHost(errorHost)) {
                onMainFrameError(
                    error?.primaryError ?: -1,
                    "Untrusted or expired SSL certificate.",
                    error?.url.orEmpty(),
                    true
                )
            }
        }
    }

    webView.webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            onProgressChanged(newProgress)
        }

        override fun onReceivedTitle(view: WebView?, title: String?) {
            onTitleChanged(title)
        }

        override fun onJsAlert(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult?
        ): Boolean {
            if (result == null) return false
            onShowJsDialog(JsDialogState.Alert(message.orEmpty(), result))
            return true
        }

        override fun onJsConfirm(
            view: WebView?,
            url: String?,
            message: String?,
            result: JsResult?
        ): Boolean {
            if (result == null) return false
            onShowJsDialog(JsDialogState.Confirm(message.orEmpty(), result))
            return true
        }

        override fun onJsPrompt(
            view: WebView?,
            url: String?,
            message: String?,
            defaultValue: String?,
            result: JsPromptResult?
        ): Boolean {
            if (result == null) return false
            onShowJsDialog(
                JsDialogState.Prompt(
                    message = message.orEmpty(),
                    defaultValue = defaultValue.orEmpty(),
                    result = result
                )
            )
            return true
        }

        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: FileChooserParams?
        ): Boolean {
            if (filePathCallback == null) return false
            return onOpenFileChooser(filePathCallback, fileChooserParams)
        }

        override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?
        ): Boolean {
            return onCreatePopupWindow(resultMsg)
        }

        override fun onCloseWindow(window: WebView?) {
            if (isPopup) {
                onClosePopupWindow()
            }
        }
    }
}

private fun applyDesktopViewport(webView: WebView) {
    val js = """
        (function() {
            var meta = document.querySelector('meta[name="viewport"]');
            if (!meta) {
                meta = document.createElement('meta');
                meta.name = 'viewport';
                if (document.head) {
                    document.head.appendChild(meta);
                }
            }
            if (meta) {
                meta.setAttribute('content', 'width=1280, user-scalable=yes');
            }
            window.dispatchEvent(new Event('resize'));
        })();
    """.trimIndent()
    webView.evaluateJavascript(js, null)
}

private fun launchExternalUri(
    context: Context,
    uri: Uri,
    onError: (String) -> Unit
) {
    val scheme = uri.scheme?.lowercase().orEmpty()
    val intent = when (scheme) {
        "tel" -> Intent(Intent.ACTION_DIAL, uri)
        "mailto", "sms", "smsto" -> Intent(Intent.ACTION_SENDTO, uri)
        else -> Intent(Intent.ACTION_VIEW, uri)
    }.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        onError(context.getString(R.string.external_app_unavailable))
    } catch (_: SecurityException) {
        onError(context.getString(R.string.external_app_unavailable))
    }
}

private class AutoSyncJsBridge(
    private val onPayload: (String) -> Unit
) {
    @JavascriptInterface
    fun onAutoSyncPayload(jsonPayload: String?) {
        if (!jsonPayload.isNullOrBlank()) {
            onPayload(jsonPayload)
        }
    }
}

internal class SafeActionModeWebView(context: Context) : WebView(context) {
    private var activeFloatingMode: ActionMode? = null
    private var activeFloatingDestroyed: Boolean = false

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? {
        if (type != ActionMode.TYPE_FLOATING || callback == null) {
            return super.startActionMode(callback, type)
        }
        finishActiveFloatingActionMode()
        val wrapped = if (callback is ActionMode.Callback2) {
            object : ActionMode.Callback2() {
                override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean =
                    callback.onCreateActionMode(mode, menu)

                override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean =
                    callback.onPrepareActionMode(mode, menu)

                override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean =
                    callback.onActionItemClicked(mode, item)

                override fun onDestroyActionMode(mode: ActionMode?) {
                    activeFloatingDestroyed = true
                    if (activeFloatingMode === mode) {
                        activeFloatingMode = null
                    }
                    callback.onDestroyActionMode(mode)
                }

                override fun onGetContentRect(mode: ActionMode?, view: View?, outRect: Rect?) {
                    callback.onGetContentRect(mode, view, outRect)
                }
            }
        } else {
            object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean =
                    callback.onCreateActionMode(mode, menu)

                override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean =
                    callback.onPrepareActionMode(mode, menu)

                override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean =
                    callback.onActionItemClicked(mode, item)

                override fun onDestroyActionMode(mode: ActionMode?) {
                    activeFloatingDestroyed = true
                    if (activeFloatingMode === mode) {
                        activeFloatingMode = null
                    }
                    callback.onDestroyActionMode(mode)
                }
            }
        }
        val started = super.startActionMode(wrapped, type)
        activeFloatingMode = started
        activeFloatingDestroyed = (started == null)
        return started
    }

    fun finishActiveFloatingActionMode() {
        val current = activeFloatingMode
        activeFloatingMode = null
        if (current != null && !activeFloatingDestroyed) {
            activeFloatingDestroyed = true
            if (isAttachedToWindow) {
                runCatching { current.finish() }
            }
        }
    }
}
