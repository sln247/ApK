package com.example.webview

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.customer.ActiveMonitoringEntry
import com.example.customer.AutoSyncSnapshot
import com.example.customer.MainPanelDomBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

/**
 * Loads a Main Panel URL (such as [UrlPolicy.CLIENT_LIST_URL] or [UrlPolicy.ACTIVE_MONITORING_URL])
 * in an offscreen WebView using the authenticated [CookieManager] session so JS-rendered tables
 * and DataTables AJAX endpoints evaluate fully without disrupting the user's visible tab.
 */
object HeadlessPanelExtractor {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun extractSnapshot(
        context: Context,
        targetUrl: String,
        preferredClientListUrl: String = UrlPolicy.CLIENT_LIST_URL,
        preferredMonitoringUrl: String = UrlPolicy.ACTIVE_MONITORING_URL,
        timeoutMillis: Long = 16_000L
    ): AutoSyncSnapshot? {
        if (!UrlPolicy.isAllowedHttpsUrl(targetUrl)) return null
        val host = runCatching { Uri.parse(targetUrl).host.orEmpty() }.getOrDefault("")
        if (!UrlPolicy.isTrustedHost(host)) return null

        val appContext = context.applicationContext
        val pageFinishedDeferred = CompletableDeferred<String>()
        val payloadDeferred = CompletableDeferred<String>()
        val latestJsonRef = AtomicReference("")
        var offscreenWebView: WebView? = null

        return try {
            val resultSnapshot = withTimeoutOrNull(timeoutMillis) {
                withContext(Dispatchers.Main) {
                    runCatching { CookieManager.getInstance()?.setAcceptCookie(true) }
                    val wv = WebView(appContext).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        settings.loadsImagesAutomatically = false
                        settings.blockNetworkImage = true
                    }
                    offscreenWebView = wv

                    wv.addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onAutoSyncPayload(rawJson: String) {
                                if (rawJson.isBlank()) return
                                latestJsonRef.set(rawJson)
                                val isPartial = rawJson.contains("\"isPartial\":true")
                                if (!isPartial && !payloadDeferred.isCompleted) {
                                    payloadDeferred.complete(rawJson)
                                }
                            }
                        },
                        "RocketAutoSyncBridge"
                    )

                    wv.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            val current = url.orEmpty()
                            if (current.isBlank() || current == "about:blank") return
                            if (!pageFinishedDeferred.isCompleted) {
                                pageFinishedDeferred.complete(current)
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (request?.isForMainFrame == true && !pageFinishedDeferred.isCompleted) {
                                pageFinishedDeferred.complete("")
                            }
                        }
                    }

                    wv.loadUrl(targetUrl)
                }

                val finishedUrl = pageFinishedDeferred.await()
                if (finishedUrl.isBlank() || UrlPolicy.isLoginPageUrl(finishedUrl)) {
                    return@withTimeoutOrNull null
                }

                // Expand DataTables page length if applicable and wait briefly for AJAX/DOM population.
                withContext(Dispatchers.Main) {
                    offscreenWebView?.evaluateJavascript(EXPAND_DATATABLES_JS, null)
                }
                delay(900L)

                var attempts = 0
                while (attempts < 7) {
                    val readyResult = withContext(Dispatchers.Main) {
                        val checkDeferred = CompletableDeferred<Boolean>()
                        val wv = offscreenWebView
                        if (wv == null) {
                            checkDeferred.complete(true)
                        } else {
                            wv.evaluateJavascript(HAS_POPULATED_ROWS_JS) { value ->
                                checkDeferred.complete(value == "true")
                            }
                        }
                        checkDeferred.await()
                    }
                    if (readyResult) break
                    delay(500L)
                    attempts++
                }

                // Re-apply DataTables expansion once table initialization finishes if length > 10.
                withContext(Dispatchers.Main) {
                    offscreenWebView?.evaluateJavascript(EXPAND_DATATABLES_JS, null)
                }
                delay(250L)

                val extractJs = MainPanelDomBridge.buildAutoSyncSnapshotJs(
                    includeSameOriginDiscovery = false,
                    forceRefetchCurrentUrl = false,
                    preferredClientListUrl = preferredClientListUrl,
                    preferredMonitoringUrl = preferredMonitoringUrl.ifBlank { UrlPolicy.ACTIVE_MONITORING_URL }
                )
                withContext(Dispatchers.Main) {
                    offscreenWebView?.evaluateJavascript(extractJs) { result ->
                        if ((result == "\"login_page\"" || result == "\"error\"" || result == "null") &&
                            !payloadDeferred.isCompleted
                        ) {
                            payloadDeferred.complete("")
                        }
                    }
                }

                val rawJson = payloadDeferred.await()
                runCatching { CookieManager.getInstance()?.flush() }
                MainPanelDomBridge.parseAutoSyncSnapshotJson(rawJson)
            }
            resultSnapshot ?: latestJsonRef.get().takeIf { it.isNotBlank() }?.let { fallbackJson ->
                MainPanelDomBridge.parseAutoSyncSnapshotJson(fallbackJson)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            latestJsonRef.get().takeIf { it.isNotBlank() }?.let { fallbackJson ->
                runCatching { MainPanelDomBridge.parseAutoSyncSnapshotJson(fallbackJson) }.getOrNull()
            }
        } finally {
            withContext(Dispatchers.Main) {
                offscreenWebView?.run {
                    stopLoading()
                    removeJavascriptInterface("RocketAutoSyncBridge")
                    destroy()
                }
                offscreenWebView = null
            }
        }
    }

    suspend fun extractMonitoringEntries(
        context: Context,
        monitoringUrl: String = UrlPolicy.ACTIVE_MONITORING_URL,
        timeoutMillis: Long = 30_000L
    ): List<ActiveMonitoringEntry> {
        val target = monitoringUrl.trim().ifBlank { UrlPolicy.ACTIVE_MONITORING_URL }
        val snap = extractSnapshot(
            context = context,
            targetUrl = target,
            preferredClientListUrl = "",
            preferredMonitoringUrl = target,
            timeoutMillis = timeoutMillis
        ) ?: return emptyList()
        return snap.activeMonitoringEntries
    }

    private val EXPAND_DATATABLES_JS = """
        (function() {
          try {
            if (typeof window.jQuery === 'function' && window.jQuery.fn && window.jQuery.fn.DataTable) {
              var tables = document.querySelectorAll('table');
              for (var i = 0; i < tables.length; i++) {
                if (window.jQuery.fn.DataTable.isDataTable(tables[i])) {
                  var dt = window.jQuery(tables[i]).DataTable();
                  if (dt && dt.page && typeof dt.page.len === 'function') {
                    dt.page.len(-1).draw(false);
                  }
                }
              }
            }
            var selects = document.querySelectorAll('.dataTables_length select, select[name$="_length"]');
            for (var s = 0; s < selects.length; s++) {
              var sel = selects[s];
              var bestVal = '';
              var bestNum = -1;
              for (var o = 0; o < sel.options.length; o++) {
                var val = (sel.options[o].value || '').trim();
                var label = (sel.options[o].text || '').trim().toLowerCase();
                if (val === '-1' || val.toLowerCase() === 'all' || label === 'all') {
                  bestVal = val;
                  break;
                }
                var parsed = parseInt(val, 10);
                if (!isNaN(parsed) && parsed > bestNum) {
                  bestNum = parsed;
                  bestVal = val;
                }
              }
              if (bestVal && sel.value !== bestVal) {
                sel.value = bestVal;
                sel.dispatchEvent(new Event('change', { bubbles: true }));
              }
            }
          } catch (_) {}
          return 'ok';
        })();
    """.trimIndent()

    private val HAS_POPULATED_ROWS_JS = """
        (function() {
          try {
            if (document.querySelector('input[type="password"]')) return true;
            var rows = document.querySelectorAll('table tbody tr');
            var count = 0;
            for (var i = 0; i < rows.length; i++) {
              var tds = rows[i].querySelectorAll('td');
              if (tds.length >= 2) {
                var txt = (rows[i].innerText || '').trim().toLowerCase();
                if (txt && txt.indexOf('loading') < 0 && txt.indexOf('processing') < 0) {
                  count++;
                }
              }
            }
            return count > 0;
          } catch (_) {
            return false;
          }
        })();
    """.trimIndent()
}
