package com.example.browser

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusError
import com.example.webview.UrlPolicy

object BrowserUrlHelper {
    const val HOME_URL = UrlPolicy.BASE_URL

    private val BLOCKED_SCHEMES = setOf(
        "javascript",
        "file",
        "content",
        "data",
        "vbscript",
        "about",
        "intent"
    )

    sealed interface Resolution {
        data class Navigate(val url: String) : Resolution
        data class Blocked(val reason: String) : Resolution
    }

    fun resolveInput(raw: String): Resolution {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Resolution.Navigate(HOME_URL)

        val schemeMatch = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):").find(trimmed)
        if (schemeMatch != null) {
            val scheme = schemeMatch.groupValues[1].lowercase()
            if (scheme in BLOCKED_SCHEMES) {
                return Resolution.Blocked("Blocked unsafe URL scheme ($scheme:)")
            }
            if (scheme == "http" || scheme == "https") {
                val parsed = runCatching { Uri.parse(trimmed) }.getOrNull()
                if (parsed?.host.isNullOrBlank()) {
                    return Resolution.Blocked("Invalid web address")
                }
                val upgraded = if (scheme == "http") {
                    trimmed.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
                } else {
                    trimmed
                }
                return Resolution.Navigate(upgraded)
            }
            return Resolution.Blocked("Unsupported URL scheme ($scheme:)")
        }

        val hasWhitespace = trimmed.any { it.isWhitespace() }
        val looksLikeDomain = !hasWhitespace &&
            trimmed.contains('.') &&
            !trimmed.startsWith('.') &&
            !trimmed.endsWith('.')
        if (looksLikeDomain) {
            val candidate = "https://$trimmed"
            val parsed = runCatching { Uri.parse(candidate) }.getOrNull()
            if (!parsed?.host.isNullOrBlank()) {
                return Resolution.Navigate(candidate)
            }
        }

        val encoded = Uri.encode(trimmed)
        return Resolution.Navigate("https://www.google.com/search?q=$encoded")
    }

    fun isAllowedWebUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase().orEmpty()
        return (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
    }

    fun buildChromeViewFallbackIntent(url: String): Intent {
        return Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
    }

    fun openInChromeCustomTab(context: Context, rawUrl: String): Boolean {
        val url = when (val res = resolveInput(rawUrl)) {
            is Resolution.Navigate -> res.url
            is Resolution.Blocked -> return false
        }
        return try {
            val customTabs = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            customTabs.launchUrl(context, Uri.parse(url))
            true
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(buildChromeViewFallbackIntent(url))
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        }
    }
}

/**
 * Isolated WebView holder for the general-purpose Admin Browser tab.
 * NEVER registers RocketAutoSyncBridge or RocketBlobBridge JS interfaces.
 */
class BrowserWebViewHolder(initialUrl: String = BrowserUrlHelper.HOME_URL) {
    var webView: WebView? = null
        private set
    var currentUrl: String = initialUrl
        private set
    var desktopMode: Boolean = false
        private set

    var onInitialPageReady: (() -> Unit)? = null

    fun attach(view: WebView) {
        webView = view
    }

    fun notifyInitialPageReady() {
        onInitialPageReady?.invoke()
    }

    fun canGoBack(): Boolean = webView?.canGoBack() == true

    fun canGoForward(): Boolean = webView?.canGoForward() == true

    fun goBack() {
        webView?.takeIf { it.canGoBack() }?.goBack()
    }

    fun goForward() {
        webView?.takeIf { it.canGoForward() }?.goForward()
    }

    fun reloadOrLoadHome() {
        val wv = webView ?: return
        if (wv.url.isNullOrBlank()) {
            wv.loadUrl(BrowserUrlHelper.HOME_URL)
        } else {
            wv.reload()
        }
    }

    fun stopLoading() {
        webView?.stopLoading()
    }

    fun loadHome() {
        currentUrl = BrowserUrlHelper.HOME_URL
        webView?.loadUrl(BrowserUrlHelper.HOME_URL)
    }

    fun loadUrl(url: String) {
        if (!BrowserUrlHelper.isAllowedWebUrl(url)) return
        currentUrl = url
        webView?.loadUrl(url)
    }

    fun setDesktopMode(enabled: Boolean) {
        desktopMode = enabled
        val wv = webView ?: return
        applyDesktopSettings(wv.settings, enabled)
        wv.reload()
    }

    fun onResume() {
        runCatching { webView?.onResume() }
    }

    fun onPause() {
        runCatching { webView?.onPause() }
    }

    fun destroy() {
        webView?.let { wv ->
            runCatching {
                wv.stopLoading()
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            }
        }
        webView = null
    }

    companion object {
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

        fun applyDesktopSettings(settings: WebSettings, desktop: Boolean) {
            settings.userAgentString = if (desktop) DESKTOP_USER_AGENT else null
            settings.useWideViewPort = desktop
            settings.loadWithOverviewMode = desktop
        }
    }
}

private data class BrowserBookmark(
    val label: String,
    val url: String
)

private val DEFAULT_BOOKMARKS = listOf(
    BrowserBookmark("Cloud Panel", UrlPolicy.BASE_URL),
    BrowserBookmark("Client List", UrlPolicy.CLIENT_LIST_URL),
    BrowserBookmark("Online Monitoring", UrlPolicy.ACTIVE_MONITORING_URL)
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun IspBrowserScreen(
    browserHolder: BrowserWebViewHolder,
    onShowMessage: (String) -> Unit,
    onInitialPageReady: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val colorScheme = MaterialTheme.colorScheme

    SideEffect { browserHolder.onInitialPageReady = onInitialPageReady }
    DisposableEffect(browserHolder) {
        onDispose { browserHolder.onInitialPageReady = null }
    }

    var urlBarText by remember { mutableStateOf(browserHolder.currentUrl) }
    var activeUrl by remember { mutableStateOf(browserHolder.currentUrl) }
    var progress by remember { mutableIntStateOf(100) }
    var isLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var isDesktopMode by remember { mutableStateOf(browserHolder.desktopMode) }
    var errorDescription by remember { mutableStateOf<String?>(null) }
    var webViewCreationError by remember { mutableStateOf<String?>(null) }
    var retryNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(webViewCreationError) {
        if (webViewCreationError != null) onInitialPageReady()
    }

    fun submitUrl(rawInput: String) {
        focusManager.clearFocus(force = true)
        when (val resolution = BrowserUrlHelper.resolveInput(rawInput)) {
            is BrowserUrlHelper.Resolution.Blocked -> {
                onShowMessage(resolution.reason)
            }
            is BrowserUrlHelper.Resolution.Navigate -> {
                errorDescription = null
                urlBarText = resolution.url
                activeUrl = resolution.url
                browserHolder.loadUrl(resolution.url)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colorScheme.background)
            .testTag("isp_browser_screen")
    ) {
        Surface(
            color = RoyalBlue,
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(DeepNavy, RoyalBlue, ElectricBlue)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        color = PureWhite.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, PureWhite.copy(alpha = 0.25f)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = if (activeUrl.startsWith("https://", ignoreCase = true)) {
                                    Icons.Rounded.Lock
                                } else {
                                    Icons.Rounded.Public
                                },
                                contentDescription = null,
                                tint = CyanAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            BasicTextField(
                                value = urlBarText,
                                onValueChange = { urlBarText = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = PureWhite
                                ),
                                cursorBrush = SolidColor(CyanAccent),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Go
                                ),
                                keyboardActions = KeyboardActions(
                                    onGo = { submitUrl(urlBarText) }
                                ),
                                decorationBox = { innerTextField ->
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        if (urlBarText.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.browser_url_placeholder),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = PureWhite.copy(alpha = 0.65f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        innerTextField()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("browser_url_input")
                            )
                            if (urlBarText.isNotEmpty()) {
                                IconButton(
                                    onClick = { urlBarText = "" },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.browser_cd_clear),
                                        tint = PureWhite.copy(alpha = 0.85f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    Button(
                        onClick = { submitUrl(urlBarText) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanAccent,
                            contentColor = DeepNavy
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("browser_go_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.browser_cd_go),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(
                        onClick = { browserHolder.goBack() },
                        enabled = canGoBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.browser_cd_back),
                            tint = if (canGoBack) PureWhite else PureWhite.copy(alpha = 0.35f)
                        )
                    }
                    IconButton(
                        onClick = { browserHolder.goForward() },
                        enabled = canGoForward,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_forward_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = stringResource(R.string.browser_cd_forward),
                            tint = if (canGoForward) PureWhite else PureWhite.copy(alpha = 0.35f)
                        )
                    }
                    IconButton(
                        onClick = {
                            if (isLoading) {
                                browserHolder.stopLoading()
                            } else {
                                errorDescription = null
                                browserHolder.reloadOrLoadHome()
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_refresh_button")
                    ) {
                        Icon(
                            imageVector = if (isLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.browser_cd_refresh),
                            tint = PureWhite
                        )
                    }
                    IconButton(
                        onClick = {
                            errorDescription = null
                            urlBarText = BrowserUrlHelper.HOME_URL
                            browserHolder.loadHome()
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_home_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Home,
                            contentDescription = stringResource(R.string.browser_cd_home),
                            tint = PureWhite
                        )
                    }
                    IconButton(
                        onClick = {
                            val next = !isDesktopMode
                            isDesktopMode = next
                            browserHolder.setDesktopMode(next)
                            onShowMessage(
                                if (next) "Browser Desktop View enabled"
                                else "Browser Mobile View enabled"
                            )
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_desktop_button")
                    ) {
                        Icon(
                            imageVector = if (isDesktopMode) Icons.Rounded.DesktopWindows else Icons.Rounded.PhoneAndroid,
                            contentDescription = stringResource(R.string.browser_cd_desktop),
                            tint = if (isDesktopMode) CyanAccent else PureWhite
                        )
                    }
                    IconButton(
                        onClick = {
                            val target = activeUrl.ifBlank { BrowserUrlHelper.HOME_URL }
                            if (!BrowserUrlHelper.openInChromeCustomTab(context, target)) {
                                onShowMessage(context.getString(R.string.browser_chrome_unavailable))
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_open_chrome_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInBrowser,
                            contentDescription = stringResource(R.string.browser_cd_chrome),
                            tint = CyanAccent
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    DEFAULT_BOOKMARKS.forEach { bookmark ->
                        Surface(
                            color = PureWhite.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, PureWhite.copy(alpha = 0.22f)),
                            onClick = { submitUrl(bookmark.url) },
                            modifier = Modifier.testTag("browser_bookmark_${bookmark.label.lowercase().replace(' ', '_')}")
                        ) {
                            Text(
                                text = bookmark.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = PureWhite,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        if (isLoading && progress in 1..99) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                color = CyanAccent,
                trackColor = colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            val preparedWebView = remember(context, retryNonce, browserHolder) {
                runCatching {
                    browserHolder.webView?.also { existing ->
                        (existing.parent as? ViewGroup)?.removeView(existing)
                    } ?: WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            setSupportZoom(true)
                            builtInZoomControls = true
                            displayZoomControls = false
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                safeBrowsingEnabled = true
                            }
                            BrowserWebViewHolder.applyDesktopSettings(this, browserHolder.desktopMode)
                        }
                        val targetWebView = this
                        runCatching {
                            CookieManager.getInstance()?.let { cm ->
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(targetWebView, true)
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                                isLoading = newProgress < 100
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val uri = request?.url ?: return true
                                val scheme = uri.scheme?.lowercase().orEmpty()
                                if (scheme == "https" || scheme == "http") {
                                    return false
                                }
                                if (scheme == "tel" || scheme == "mailto" || scheme == "sms" || scheme == "smsto") {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                    }
                                }
                                return true
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                errorDescription = null
                                isLoading = true
                                if (!url.isNullOrBlank()) {
                                    activeUrl = url
                                    urlBarText = url
                                }
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                isLoading = false
                                progress = 100
                                if (!url.isNullOrBlank()) {
                                    activeUrl = url
                                    urlBarText = url
                                }
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                                browserHolder.notifyInitialPageReady()
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    isLoading = false
                                    errorDescription = error?.description?.toString()
                                        ?.ifBlank { "Unable to load this page." }
                                        ?: "Unable to load this page."
                                    browserHolder.notifyInitialPageReady()
                                }
                            }
                        }
                        browserHolder.attach(this)
                        loadUrl(browserHolder.currentUrl)
                    }
                }.onFailure { err ->
                    webViewCreationError = err.message ?: err::class.java.simpleName
                }.getOrNull()
            }

            if (preparedWebView != null) {
                webViewCreationError = null
                AndroidView(
                    factory = { preparedWebView },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                com.example.webview.WebViewUnavailableFallback(
                    detailMessage = webViewCreationError,
                    onRetry = {
                        webViewCreationError = null
                        retryNonce++
                    },
                    onOpenExternal = {
                        val target = activeUrl.ifBlank { BrowserUrlHelper.HOME_URL }
                        if (!BrowserUrlHelper.openInChromeCustomTab(context, target)) {
                            onShowMessage(context.getString(R.string.browser_chrome_unavailable))
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            errorDescription?.let { errMsg ->
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colorScheme.background)
                        .padding(24.dp)
                        .testTag("browser_error_state")
                ) {
                    Surface(
                        color = colorScheme.surface,
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(1.dp, colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(20.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = StatusError,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = stringResource(R.string.browser_error_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = errMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        errorDescription = null
                                        browserHolder.loadHome()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Text("Home")
                                }
                                Button(
                                    onClick = {
                                        errorDescription = null
                                        browserHolder.reloadOrLoadHome()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = RoyalBlue,
                                        contentColor = PureWhite
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
