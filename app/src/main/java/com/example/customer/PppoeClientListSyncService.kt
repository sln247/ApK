package com.example.customer

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebSettings
import com.example.webview.UrlPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class ParsedClientListPage(
    val subscribers: List<ExtractedMainPanelSubscriber> = emptyList(),
    val paginationUrls: List<String> = emptyList(),
    val isLoginPage: Boolean = false,
    val expectedTotalEntries: Int = 0
)

data class DataTableAjaxSpec(
    val url: String,
    val method: String = "GET"
)

data class HttpFetchOutcome(
    val finalUrl: String,
    val statusCode: Int,
    val contentType: String = "",
    val body: String = "",
    val redirectedToLogin: Boolean = false,
    val hitRedirectLoop: Boolean = false,
    val errorMessage: String? = null
)

internal data class EndpointFetchResult(
    val subscribers: List<ExtractedMainPanelSubscriber> = emptyList(),
    val ispName: String = "",
    val bkashNumber: String = "",
    val nagadNumber: String = "",
    val rocketNumber: String = "",
    val fallbackSnapshot: AutoSyncSnapshot? = null,
    val needsPanelLogin: Boolean = false,
    val usedWebViewFallback: Boolean = false,
    val errorMessage: String? = null
)

data class PppoeEndpointSyncResult(
    val success: Boolean,
    val syncedCount: Int = 0,
    val clearedFirestoreCache: Boolean = false,
    val clearedLocalCache: Boolean = false,
    val cloudUploadedCount: Int = 0,
    val needsPanelLogin: Boolean = false,
    val needsAdminGoogleAuth: Boolean = false,
    val usedWebViewFallback: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Synchronization service that fetches authoritative PPPoE user records from
 * [UrlPolicy.CLIENT_LIST_URL] (`https://rocketinternet.ispdigital.cloud/MACResellerClient/Index`),
 * clears existing caches in the app's local Firestore database and local bridge store,
 * and persists only the retrieved records so the dashboard displays the exact count.
 */
class PppoeClientListSyncService(
    private val localStore: CustomerLocalBridgeStore,
    private val adminSyncRepository: AdminSyncRepository? = null,
    private val cacheClearer: suspend () -> Result<Unit> = { Result.success(Unit) },
    private val cookieProvider: (String) -> String? = ::defaultWebViewCookieProvider,
    private val htmlFetcher: suspend (String, String?) -> HttpFetchOutcome = ::defaultHttpsFetcher,
    private val monitoringEndpointUrl: String = "",
    private val httpRequester: (suspend (method: String, url: String, cookieHeader: String?, formBody: String?, headers: Map<String, String>) -> HttpFetchOutcome)? = null
) {
    constructor(
        context: Context,
        localStore: CustomerLocalBridgeStore = CustomerLocalBridgeStore.getInstance(context),
        adminSyncRepository: AdminSyncRepository? = AdminSyncRepository(context)
    ) : this(
        localStore = localStore,
        adminSyncRepository = adminSyncRepository,
        cacheClearer = { FirestoreCacheManager.clearLocalPersistenceCache(context.applicationContext) },
        cookieProvider = ::defaultWebViewCookieProvider,
        htmlFetcher = { targetUrl, cookieHeader ->
            val webUa = runCatching { WebSettings.getDefaultUserAgent(context.applicationContext) }
                .getOrNull()
                .orEmpty()
                .ifBlank { DEFAULT_BROWSER_USER_AGENT }
            executeHttpsGetWithRedirects(
                url = targetUrl,
                initialCookieHeader = cookieHeader,
                userAgent = webUa,
                cookieProvider = ::defaultWebViewCookieProvider,
                cookieSaver = ::defaultWebViewCookieSaver
            )
        },
        monitoringEndpointUrl = UrlPolicy.ACTIVE_MONITORING_URL,
        httpRequester = { method, targetUrl, cookieHeader, formBody, extraHeaders ->
            val webUa = runCatching { WebSettings.getDefaultUserAgent(context.applicationContext) }
                .getOrNull()
                .orEmpty()
                .ifBlank { DEFAULT_BROWSER_USER_AGENT }
            executeHttpsRequestWithRedirects(
                method = method,
                url = targetUrl,
                initialCookieHeader = cookieHeader,
                formBody = formBody,
                extraHeaders = extraHeaders,
                userAgent = webUa,
                cookieProvider = ::defaultWebViewCookieProvider,
                cookieSaver = ::defaultWebViewCookieSaver
            )
        }
    )

    private val syncMutex = Mutex()

    internal suspend fun fetchRecordsFromEndpoint(
        endpointUrl: String = ENDPOINT_URL,
        webViewFallbackFetcher: (suspend () -> AutoSyncSnapshot?)? = null
    ): EndpointFetchResult {
        val normalizedEndpoint = endpointUrl.trim().ifBlank { ENDPOINT_URL }
        val fetchOutcome = runCatching {
            fetchAllPagesFromEndpoint(normalizedEndpoint)
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            EndpointFetchSummary(errorMessage = err.message ?: "Failed to connect to $normalizedEndpoint")
        }

        if (fetchOutcome.subscribers.isNotEmpty()) {
            val incompleteReason = resolveIncompleteEndpointSnapshotReason(
                isComplete = fetchOutcome.isComplete,
                completenessReason = fetchOutcome.completenessReason,
                subscriberCount = fetchOutcome.subscribers.size
            )
            if (incompleteReason != null) {
                val combinedErr = fetchOutcome.errorMessage
                    ?.takeIf { it.isNotBlank() && !it.equals(incompleteReason, ignoreCase = true) }
                    ?.let { "$incompleteReason ($it)" }
                    ?: incompleteReason
                return EndpointFetchResult(
                    needsPanelLogin = fetchOutcome.sessionExpiredMidPagination,
                    errorMessage = combinedErr
                )
            }
            return EndpointFetchResult(
                subscribers = fetchOutcome.subscribers,
                usedWebViewFallback = false
            )
        }

        // If direct HTML has no rows (e.g. DataTables AJAX-loaded tbody) or session cookie needs WebView context,
        // try extracting from the authenticated WebView when available.
        if (webViewFallbackFetcher != null) {
            val fallbackSnapshot = runCatching { webViewFallbackFetcher() }.getOrElse { err ->
                if (err is CancellationException) throw err
                null
            }
            val fromAuthoritativeSource = fallbackSnapshot != null && (
                fallbackSnapshot.isAuthoritativeClientList ||
                    fallbackSnapshot.clientListUrl.contains("macresellerclient", ignoreCase = true) ||
                    fallbackSnapshot.sourceUrl.contains("macresellerclient", ignoreCase = true)
                )
            val fallbackRows = if (fromAuthoritativeSource && fallbackSnapshot != null) {
                fallbackSnapshot.subscribers
                    .filter { row ->
                        !MainPanelDomBridge.isJunkSubscriberIdentifier(row.subscriberId) &&
                            MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId).length >= 2
                    }
                    .distinctBy { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
            } else {
                emptyList()
            }

            if (fallbackRows.isNotEmpty()) {
                return EndpointFetchResult(
                    subscribers = fallbackRows,
                    ispName = fallbackSnapshot?.ispName.orEmpty(),
                    bkashNumber = fallbackSnapshot?.bkashNumber.orEmpty(),
                    nagadNumber = fallbackSnapshot?.nagadNumber.orEmpty(),
                    rocketNumber = fallbackSnapshot?.rocketNumber.orEmpty(),
                    fallbackSnapshot = fallbackSnapshot,
                    usedWebViewFallback = true
                )
            }
        }

        val resolvedNeedsLogin = fetchOutcome.needsPanelLogin || fetchOutcome.hitRedirectLoop
        return EndpointFetchResult(
            needsPanelLogin = resolvedNeedsLogin,
            errorMessage = when {
                fetchOutcome.needsPanelLogin ->
                    "Main Panel login required before syncing $normalizedEndpoint."
                fetchOutcome.hitRedirectLoop ->
                    "Cloud Panel session redirected repeatedly. Open Cloud Panel tab, log in again, then tap Sync."
                else ->
                    fetchOutcome.errorMessage ?: "No PPPoE user records returned from $normalizedEndpoint."
            }
        )
    }

    suspend fun synchronizeFromEndpoint(
        endpointUrl: String = ENDPOINT_URL,
        fallbackPortalPassword: String = MainPanelDomBridge.defaultPppoePortalPassword(),
        webViewFallbackFetcher: (suspend () -> AutoSyncSnapshot?)? = null,
        monitoringWebViewFallback: (suspend () -> List<ActiveMonitoringEntry>)? = null
    ): PppoeEndpointSyncResult = syncMutex.withLock {
        val fetched = fetchRecordsFromEndpoint(
            endpointUrl = endpointUrl,
            webViewFallbackFetcher = webViewFallbackFetcher
        )
        if (fetched.subscribers.isEmpty()) {
            return@withLock PppoeEndpointSyncResult(
                success = false,
                needsPanelLogin = fetched.needsPanelLogin,
                errorMessage = fetched.errorMessage
            )
        }

        val result = clearCachesAndSaveRetrievedRecordsLocked(
            records = fetched.subscribers,
            ispName = fetched.ispName,
            bkashNumber = fetched.bkashNumber,
            nagadNumber = fetched.nagadNumber,
            rocketNumber = fetched.rocketNumber,
            fallbackPortalPassword = fallbackPortalPassword,
            usedWebViewFallback = fetched.usedWebViewFallback
        )
        val fallbackSnapshot = fetched.fallbackSnapshot
        val hasUsableFallbackMonitoring = fetched.usedWebViewFallback &&
            fallbackSnapshot != null &&
            fallbackSnapshot.hasActiveMonitoringSnapshot &&
            fallbackSnapshot.activeMonitoringEntries.isNotEmpty()
        if (result.syncedCount > 0 && hasUsableFallbackMonitoring && fallbackSnapshot != null) {
            val monOnly = fallbackSnapshot.copy(
                subscribers = emptyList(),
                isAuthoritativeClientList = false
            )
            localStore.applyAutoSyncSnapshot(monOnly, fallbackPortalPassword)
            adminSyncRepository?.syncAutoCapturedSnapshotToCloud(monOnly, fallbackPortalPassword)
        } else if (result.syncedCount > 0 && monitoringEndpointUrl.isNotBlank()) {
            var monEntries = runCatching {
                fetchMonitoringEntriesFromEndpoint(monitoringEndpointUrl)
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                emptyList()
            }
            val needsTelemetryEnrichment = monEntries.isEmpty() ||
                monEntries.any {
                    com.example.admin.PppoeDashboardViewModel.classifyMonitoringStatus(it.monitoringStatus) ==
                        com.example.admin.PppoeDashboardViewModel.MonitoringClassification.ONLINE &&
                        (it.pingDetails.isBlank() || (it.rxRate.isBlank() && it.txRate.isBlank()))
                }
            if (needsTelemetryEnrichment && monitoringWebViewFallback != null) {
                val webEntries = runCatching {
                    monitoringWebViewFallback()
                }.getOrElse { err ->
                    if (err is CancellationException) throw err
                    emptyList()
                }
                if (webEntries.isNotEmpty()) {
                    monEntries = if (monEntries.isEmpty()) {
                        webEntries
                    } else {
                        val webByKey = webEntries.associateBy {
                            MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId)
                        }
                        val merged = monEntries.map { httpEntry ->
                            val k = MainPanelDomBridge.normalizeSubscriberKey(httpEntry.subscriberId)
                            val w = webByKey[k] ?: return@map httpEntry
                            val mergedStatus = w.monitoringStatus.ifBlank { httpEntry.monitoringStatus }
                            val mergedConnected =
                                com.example.admin.PppoeDashboardViewModel.classifyMonitoringStatus(mergedStatus) ==
                                    com.example.admin.PppoeDashboardViewModel.MonitoringClassification.ONLINE
                            httpEntry.copy(
                                customerName = httpEntry.customerName.ifBlank { w.customerName },
                                packageName = httpEntry.packageName.ifBlank { w.packageName },
                                liveIp = w.liveIp.ifBlank { httpEntry.liveIp },
                                uptime = w.uptime.ifBlank { httpEntry.uptime },
                                callerIdMac = w.callerIdMac.ifBlank { httpEntry.callerIdMac },
                                rxRate = w.rxRate.ifBlank { httpEntry.rxRate },
                                txRate = w.txRate.ifBlank { httpEntry.txRate },
                                rxTotal = w.rxTotal.ifBlank { httpEntry.rxTotal },
                                txTotal = w.txTotal.ifBlank { httpEntry.txTotal },
                                nasInterface = w.nasInterface.ifBlank { httpEntry.nasInterface },
                                isConnected = mergedConnected,
                                monitoringStatus = mergedStatus,
                                pingDetails = w.pingDetails.ifBlank { httpEntry.pingDetails }
                            )
                        }.toMutableList()
                        val seenKeys = merged.map {
                            MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId)
                        }.toSet()
                        webEntries.forEach { w ->
                            val k = MainPanelDomBridge.normalizeSubscriberKey(w.subscriberId)
                            if (k !in seenKeys) merged += w
                        }
                        merged
                    }
                }
            }
            if (monEntries.isNotEmpty()) {
                val monSnap = AutoSyncSnapshot(
                    hasActiveMonitoringSnapshot = true,
                    activeMonitoringEntries = monEntries,
                    activeMonitoringUrl = monitoringEndpointUrl,
                    sourceUrl = monitoringEndpointUrl
                )
                localStore.applyAutoSyncSnapshot(monSnap, fallbackPortalPassword)
                adminSyncRepository?.syncAutoCapturedSnapshotToCloud(monSnap, fallbackPortalPassword)
            }
        }
        result
    }

    suspend fun synchronizeWithRetrievedRecords(
        records: List<ExtractedMainPanelSubscriber>,
        ispName: String = "",
        bkashNumber: String = "",
        nagadNumber: String = "",
        rocketNumber: String = "",
        fallbackPortalPassword: String = MainPanelDomBridge.defaultPppoePortalPassword(),
        usedWebViewFallback: Boolean = false,
        syncPppoeUsersCollection: Boolean = true
    ): PppoeEndpointSyncResult = syncMutex.withLock {
        clearCachesAndSaveRetrievedRecordsLocked(
            records = records,
            ispName = ispName,
            bkashNumber = bkashNumber,
            nagadNumber = nagadNumber,
            rocketNumber = rocketNumber,
            fallbackPortalPassword = fallbackPortalPassword,
            usedWebViewFallback = usedWebViewFallback,
            syncPppoeUsersCollection = syncPppoeUsersCollection
        )
    }

    private suspend fun clearCachesAndSaveRetrievedRecordsLocked(
        records: List<ExtractedMainPanelSubscriber>,
        ispName: String = "",
        bkashNumber: String = "",
        nagadNumber: String = "",
        rocketNumber: String = "",
        fallbackPortalPassword: String,
        usedWebViewFallback: Boolean,
        syncPppoeUsersCollection: Boolean = true
    ): PppoeEndpointSyncResult {
        val validRows = records
            .filter { row ->
                !MainPanelDomBridge.isJunkSubscriberIdentifier(row.subscriberId) &&
                    MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId).length >= 2
            }
            .distinctBy { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }

        if (validRows.isEmpty()) {
            return PppoeEndpointSyncResult(
                success = false,
                usedWebViewFallback = usedWebViewFallback,
                errorMessage = "Retrieved PPPoE user list was empty; existing cache preserved."
            )
        }

        val retrievedKeys = validRows
            .map { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
            .toSet()

        // Preserve customer-specific link / custom claimToken / live monitoring metadata ONLY for keys
        // present in the newly retrieved endpoint list; stale keys are never retained.
        val preservedForRetrievedKeys = localStore.captureSubscriberMetadataSnapshot()
            .filterKeys { it in retrievedKeys }

        // 1. Clear cached PPPoE subscribers & profiles in local store
        localStore.clearCachedSubscribersAndProfiles()

        // 2. Clear existing cache in the app's local Firestore database
        val firestoreClearResult = cacheClearer()

        // 3. Save ONLY the retrieved records to local store and cloud Firestore
        val applyResult = localStore.saveAuthoritativeRetrievedSubscribers(
            rows = validRows,
            preservedByKey = preservedForRetrievedKeys,
            ispName = ispName,
            bkashNumber = bkashNumber,
            nagadNumber = nagadNumber,
            rocketNumber = rocketNumber,
            fallbackPortalPassword = fallbackPortalPassword
        )

        val cloudOutcome = adminSyncRepository?.replaceSubscribersWithRetrieved(
            rows = validRows,
            preservedByKey = preservedForRetrievedKeys,
            ispName = ispName,
            bkashNumber = bkashNumber,
            nagadNumber = nagadNumber,
            rocketNumber = rocketNumber,
            fallbackPortalPassword = fallbackPortalPassword,
            includeAtomicPppoeUsers = syncPppoeUsersCollection
        )

        val cloudError = resolveCustomerCloudSyncError(
            adminSyncRepositoryPresent = adminSyncRepository != null,
            cloudOutcome = cloudOutcome
        )

        return PppoeEndpointSyncResult(
            success = cloudError == null,
            syncedCount = applyResult.totalSubscribersSynced,
            clearedFirestoreCache = firestoreClearResult.isSuccess,
            clearedLocalCache = true,
            cloudUploadedCount = cloudOutcome?.uploadedSubscribers ?: 0,
            needsAdminGoogleAuth = cloudOutcome?.needsAdminAuth ?: false,
            usedWebViewFallback = usedWebViewFallback,
            errorMessage = cloudError
        )
    }

    private data class EndpointFetchSummary(
        val subscribers: List<ExtractedMainPanelSubscriber> = emptyList(),
        val needsPanelLogin: Boolean = false,
        val hitRedirectLoop: Boolean = false,
        val errorMessage: String? = null,
        val isComplete: Boolean = true,
        val completenessReason: String = "COMPLETE",
        val pagesFetched: Int = 0,
        val expectedPages: Int = 0,
        val rowsParsed: Int = 0,
        val uniqueSubscribers: Int = 0,
        val truncatedAtPageLimit: Boolean = false,
        val sessionExpiredMidPagination: Boolean = false
    )

    private data class DataTableAjaxQueueItem(
        val url: String,
        val isAjax: Boolean = false,
        val method: String = "GET",
        val refererUrl: String = ENDPOINT_URL,
        val csrfToken: String = "",
        val draw: Int = 1,
        val start: Int = 0,
        val length: Int = 100,
        val cumulativeRawRows: Int = 0,
        val visitedKey: String = url
    )

    private data class DataTableAjaxFetchResult(
        val outcome: HttpFetchOutcome,
        val usedMethod: String
    )

    private suspend fun fetchDataTableAjaxPage(
        url: String,
        method: String,
        refererUrl: String,
        csrfToken: String,
        draw: Int,
        start: Int,
        length: Int,
        isMonitoring: Boolean
    ): DataTableAjaxFetchResult {
        val targetParsed = runCatching { URL(url) }.getOrNull()
            ?: return DataTableAjaxFetchResult(
                HttpFetchOutcome(finalUrl = url, statusCode = -1, errorMessage = "Invalid AJAX URL"),
                "GET"
            )
        val refererParsed = runCatching { URL(refererUrl) }.getOrNull()
        val sameHost = refererParsed != null && targetParsed.host.equals(refererParsed.host, ignoreCase = true)
        if (!UrlPolicy.isAllowedHttpsUrl(url) || !UrlPolicy.isTrustedHost(targetParsed.host) || !sameHost) {
            return DataTableAjaxFetchResult(
                HttpFetchOutcome(finalUrl = url, statusCode = -1, errorMessage = "Blocked cross-origin AJAX URL"),
                "GET"
            )
        }
        val pathSafe = if (isMonitoring) {
            isSafeReadOnlyMonitoringPath(targetParsed.path)
        } else {
            isSafeReadOnlyClientPath(targetParsed.path)
        }
        if (!pathSafe) {
            return DataTableAjaxFetchResult(
                HttpFetchOutcome(finalUrl = url, statusCode = -1, errorMessage = "Blocked non-read-only AJAX path"),
                "GET"
            )
        }

        val origin = "${refererParsed!!.protocol}://${refererParsed.authority}"
        val pairs = mutableListOf(
            "draw" to draw.toString(),
            "start" to start.toString(),
            "length" to length.toString(),
            "search[value]" to "",
            "search[regex]" to "false",
            "sEcho" to draw.toString(),
            "iDisplayStart" to start.toString(),
            "iDisplayLength" to length.toString(),
            "sSearch" to ""
        )
        fun encodePairs(extraPairs: List<Pair<String, String>>): String =
            (pairs + extraPairs).joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }

        val urlWithParams = buildString {
            append(url)
            append(if (url.contains("?")) "&" else "?")
            append(encodePairs(emptyList()))
        }
        val postBody = encodePairs(
            if (csrfToken.isNotBlank()) listOf("__RequestVerificationToken" to csrfToken) else emptyList()
        )
        val extraHeaders = buildMap {
            put("X-Requested-With", "XMLHttpRequest")
            put("Referer", refererUrl)
            put("Origin", origin)
            put("Accept", "application/json, text/javascript, text/html;q=0.8, */*;q=0.1")
            if (csrfToken.isNotBlank()) {
                put("RequestVerificationToken", csrfToken)
            }
        }

        val dispatchRequest: suspend (String, String, String?) -> HttpFetchOutcome = { reqMethod, reqUrl, body ->
            val cookies = runCatching { cookieProvider(reqUrl) }.getOrNull()
            val requester = httpRequester
            if (requester != null) {
                requester(reqMethod, reqUrl, cookies, body, extraHeaders)
            } else if (reqMethod.equals("GET", ignoreCase = true)) {
                htmlFetcher(reqUrl, cookies)
            } else {
                // Unit tests that supply only htmlFetcher without httpRequester cannot execute POST;
                // return 405 so fallback tries GET with DataTables params cleanly.
                HttpFetchOutcome(finalUrl = reqUrl, statusCode = 405, errorMessage = "POST not handled by GET fetcher")
            }
        }

        val attempts: List<Pair<String, suspend () -> HttpFetchOutcome>> = buildList {
            if (method.equals("POST", ignoreCase = true)) {
                add("POST" to suspend { dispatchRequest("POST", url, postBody) })
                add("GET" to suspend { dispatchRequest("GET", urlWithParams, null) })
            } else {
                add("GET" to suspend { dispatchRequest("GET", urlWithParams, null) })
                add("POST" to suspend { dispatchRequest("POST", url, postBody) })
            }
            if (start == 0) {
                add("GET" to suspend { dispatchRequest("GET", url, null) })
            }
        }

        var lastResult: DataTableAjaxFetchResult? = null
        for ((usedMethod, runner) in attempts) {
            val outcome = runner()
            val cleaned = SCRIPT_STYLE_COMMENT_REGEX.replace(outcome.body, " ")
            val isLoginHtml = !outcome.contentType.contains("json", ignoreCase = true) &&
                PASSWORD_INPUT_REGEX.containsMatchIn(cleaned)
            if (outcome.redirectedToLogin || isLoginHtml) {
                return DataTableAjaxFetchResult(outcome.copy(redirectedToLogin = true), usedMethod)
            }
            lastResult = DataTableAjaxFetchResult(outcome, usedMethod)
            if (outcome.errorMessage == null && outcome.statusCode in 200..299 && outcome.body.isNotBlank()) {
                return lastResult
            }
        }
        return lastResult ?: DataTableAjaxFetchResult(
            HttpFetchOutcome(finalUrl = url, statusCode = -1, errorMessage = "AJAX request failed"),
            method
        )
    }

    private suspend fun fetchAllPagesFromEndpoint(endpointUrl: String): EndpointFetchSummary {
        val visited = linkedSetOf<String>()
        val discovered = linkedSetOf<String>()
        val queue = ArrayDeque<DataTableAjaxQueueItem>()
        discovered.add(endpointUrl)
        queue.add(DataTableAjaxQueueItem(url = endpointUrl, visitedKey = endpointUrl))

        val combinedByKey = linkedMapOf<String, ExtractedMainPanelSubscriber>()
        var anyLoginDetected = false
        var anyRedirectLoop = false
        var anyPageError = false
        var sessionExpiredMidPagination = false
        var truncatedAtPageLimit = false
        var lastError: String? = null
        var pagesFetched = 0
        var rowsParsed = 0
        var expectedTotalEntries = 0
        var fallbackClientHeaders: List<String> = emptyList()
        var page1CsrfToken = ""

        while (queue.isNotEmpty()) {
            if (pagesFetched >= MAX_PAGINATION_PAGES) {
                truncatedAtPageLimit = true
                lastError = lastError ?: "Client list pagination truncated at $MAX_PAGINATION_PAGES pages."
                break
            }
            val item = queue.removeFirst()
            if (!visited.add(item.visitedKey)) continue
            if (!UrlPolicy.isAllowedHttpsUrl(item.url)) continue
            val host = runCatching { Uri.parse(item.url).host.orEmpty() }.getOrDefault("")
            if (!UrlPolicy.isTrustedHost(host)) continue

            val (outcome, resolvedMethod) = if (item.isAjax) {
                val ajaxRes = fetchDataTableAjaxPage(
                    url = item.url,
                    method = item.method,
                    refererUrl = item.refererUrl,
                    csrfToken = item.csrfToken,
                    draw = item.draw,
                    start = item.start,
                    length = item.length,
                    isMonitoring = false
                )
                ajaxRes.outcome to ajaxRes.usedMethod
            } else {
                val cookies = runCatching { cookieProvider(item.url) }.getOrNull()
                htmlFetcher(item.url, cookies) to "GET"
            }
            pagesFetched++

            if (outcome.redirectedToLogin) {
                anyLoginDetected = true
                if (combinedByKey.isNotEmpty()) {
                    sessionExpiredMidPagination = true
                }
                break
            }
            if (outcome.hitRedirectLoop) {
                anyRedirectLoop = true
                anyPageError = true
                lastError = outcome.errorMessage
                continue
            }
            if (outcome.errorMessage != null) {
                anyPageError = true
                lastError = outcome.errorMessage
                continue
            }
            if (outcome.statusCode !in 200..299 || outcome.body.isBlank()) {
                anyPageError = true
                lastError = "HTTP ${outcome.statusCode} while fetching ${item.url}"
                continue
            }

            val trimmed = outcome.body.trimStart()
            if (outcome.contentType.contains("json", ignoreCase = true) ||
                trimmed.startsWith("[") ||
                trimmed.startsWith("{")
            ) {
                val jsonRes = parseClientListJsonWithDiagnostics(outcome.body, fallbackClientHeaders)
                rowsParsed += jsonRes.rowsParsed
                if (jsonRes.expectedTotalEntries > expectedTotalEntries) {
                    expectedTotalEntries = jsonRes.expectedTotalEntries
                }
                var newUniqueAdded = 0
                jsonRes.subscribers.forEach { row ->
                    val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                    if (key.length >= 2 && !combinedByKey.containsKey(key)) {
                        combinedByKey[key] = row
                        newUniqueAdded++
                    }
                }
                if (item.isAjax) {
                    val nextCumulative = item.cumulativeRawRows + jsonRes.rowsParsed
                    val endpointExpected = maxOf(jsonRes.expectedTotalEntries, expectedTotalEntries)
                    if (jsonRes.rowsParsed > 0 &&
                        endpointExpected > nextCumulative &&
                        (item.start == 0 || newUniqueAdded > 0)
                    ) {
                        val nextStart = item.start + jsonRes.rowsParsed
                        val nextKey = "${item.url}#start=$nextStart"
                        if (nextKey !in visited && discovered.add(nextKey)) {
                            queue.add(
                                DataTableAjaxQueueItem(
                                    url = item.url,
                                    isAjax = true,
                                    method = resolvedMethod,
                                    refererUrl = item.refererUrl,
                                    csrfToken = item.csrfToken,
                                    draw = item.draw + 1,
                                    start = nextStart,
                                    length = jsonRes.rowsParsed,
                                    cumulativeRawRows = nextCumulative,
                                    visitedKey = nextKey
                                )
                            )
                        }
                    }
                }
                continue
            }

            val resolvedBaseUrl = outcome.finalUrl.ifBlank { item.url }
            if (fallbackClientHeaders.isEmpty()) {
                fallbackClientHeaders = extractTableHeaderLabels(outcome.body, CLIENT_TABLE_IDS)
            }
            val pageCsrf = extractRequestVerificationToken(outcome.body)
            if (pageCsrf.isNotBlank() && page1CsrfToken.isBlank()) {
                page1CsrfToken = pageCsrf
            }

            val parsedPage = parseClientListHtml(outcome.body, resolvedBaseUrl)
            if (parsedPage.isLoginPage) {
                anyLoginDetected = true
                if (combinedByKey.isNotEmpty()) {
                    sessionExpiredMidPagination = true
                }
                break
            }
            if (parsedPage.expectedTotalEntries > expectedTotalEntries) {
                expectedTotalEntries = parsedPage.expectedTotalEntries
            }
            rowsParsed += parsedPage.subscribers.size
            parsedPage.subscribers.forEach { row ->
                val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                if (key.length >= 2 && !combinedByKey.containsKey(key)) {
                    combinedByKey[key] = row
                }
            }
            if (parsedPage.subscribers.isEmpty() ||
                (parsedPage.expectedTotalEntries > parsedPage.subscribers.size && parsedPage.paginationUrls.isEmpty())
            ) {
                extractDataTableAjaxRequests(outcome.body, resolvedBaseUrl, isMonitoring = false).forEach { spec ->
                    val ajaxKey = "${spec.url}#start=0"
                    if (ajaxKey !in visited && discovered.add(ajaxKey)) {
                        queue.add(
                            DataTableAjaxQueueItem(
                                url = spec.url,
                                isAjax = true,
                                method = spec.method,
                                refererUrl = resolvedBaseUrl,
                                csrfToken = pageCsrf.ifBlank { page1CsrfToken },
                                draw = 1,
                                start = 0,
                                length = 100,
                                cumulativeRawRows = 0,
                                visitedKey = ajaxKey
                            )
                        )
                    }
                }
            }
            parsedPage.paginationUrls.forEach { nextUrl ->
                if (nextUrl !in visited && discovered.add(nextUrl)) {
                    queue.add(DataTableAjaxQueueItem(url = nextUrl, visitedKey = nextUrl))
                }
            }
        }

        val completenessReason = when {
            sessionExpiredMidPagination -> "SESSION_EXPIRED_MID_PAGINATION"
            anyLoginDetected && combinedByKey.isEmpty() -> "PANEL_LOGIN_REQUIRED"
            truncatedAtPageLimit -> "CLIENT_PAGINATION_TRUNCATED"
            anyPageError -> "CLIENT_PAGE_FETCH_ERROR"
            combinedByKey.isEmpty() -> "EMPTY_CLIENT_LIST"
            expectedTotalEntries > combinedByKey.size -> "ENTRY_COUNT_BELOW_EXPECTED"
            else -> "COMPLETE"
        }
        val isComplete = completenessReason == "COMPLETE"

        return EndpointFetchSummary(
            subscribers = combinedByKey.values.toList(),
            needsPanelLogin = anyLoginDetected && combinedByKey.isEmpty(),
            hitRedirectLoop = anyRedirectLoop && combinedByKey.isEmpty(),
            errorMessage = lastError ?: if (completenessReason == "ENTRY_COUNT_BELOW_EXPECTED") {
                "Parsed ${combinedByKey.size} subscribers, fewer than panel total $expectedTotalEntries."
            } else null,
            isComplete = isComplete,
            completenessReason = completenessReason,
            pagesFetched = pagesFetched,
            expectedPages = discovered.size,
            rowsParsed = rowsParsed,
            uniqueSubscribers = combinedByKey.size,
            truncatedAtPageLimit = truncatedAtPageLimit,
            sessionExpiredMidPagination = sessionExpiredMidPagination
        )
    }

    internal suspend fun fetchMonitoringEntriesFromEndpoint(
        monitoringUrl: String = UrlPolicy.ACTIVE_MONITORING_URL
    ): List<ActiveMonitoringEntry> {
        val targetUrl = monitoringUrl.trim()
        if (!UrlPolicy.isAllowedHttpsUrl(targetUrl)) return emptyList()
        val host = runCatching { Uri.parse(targetUrl).host.orEmpty() }.getOrDefault("")
        if (!UrlPolicy.isTrustedHost(host)) return emptyList()

        val visited = linkedSetOf<String>()
        val queue = ArrayDeque<DataTableAjaxQueueItem>()
        queue.add(DataTableAjaxQueueItem(url = targetUrl, refererUrl = targetUrl, visitedKey = targetUrl))
        val combinedByKey = linkedMapOf<String, ActiveMonitoringEntry>()
        var pages = 0
        var monHeaders: List<String> = emptyList()
        var monCsrfToken = ""

        while (queue.isNotEmpty() && pages < MAX_PAGINATION_PAGES) {
            val item = queue.removeFirst()
            if (!visited.add(item.visitedKey)) continue
            if (!UrlPolicy.isAllowedHttpsUrl(item.url)) continue
            val uHost = runCatching { Uri.parse(item.url).host.orEmpty() }.getOrDefault("")
            if (!UrlPolicy.isTrustedHost(uHost)) continue

            val (outcome, resolvedMethod) = if (item.isAjax) {
                val res = fetchDataTableAjaxPage(
                    url = item.url,
                    method = item.method,
                    refererUrl = item.refererUrl,
                    csrfToken = item.csrfToken,
                    draw = item.draw,
                    start = item.start,
                    length = item.length,
                    isMonitoring = true
                )
                res.outcome to res.usedMethod
            } else {
                val cookies = runCatching { cookieProvider(item.url) }.getOrNull()
                htmlFetcher(item.url, cookies) to "GET"
            }
            pages++
            if (outcome.redirectedToLogin || outcome.errorMessage != null) continue
            if (outcome.statusCode !in 200..299 || outcome.body.isBlank()) continue

            val trimmed = outcome.body.trimStart()
            if (outcome.contentType.contains("json", ignoreCase = true) ||
                trimmed.startsWith("[") ||
                trimmed.startsWith("{")
            ) {
                val monPage = parseMonitoringJsonPage(outcome.body, monHeaders)
                var newAdded = 0
                monPage.entries.forEach { entry ->
                    val key = MainPanelDomBridge.normalizeSubscriberKey(entry.subscriberId)
                    if (key.length >= 2 && !combinedByKey.containsKey(key)) {
                        combinedByKey[key] = entry
                        newAdded++
                    }
                }
                if (item.isAjax) {
                    val nextCumul = item.cumulativeRawRows + monPage.rowsParsed
                    if (monPage.rowsParsed > 0 &&
                        monPage.expectedTotalEntries > nextCumul &&
                        (item.start == 0 || newAdded > 0) &&
                        queue.size < MAX_PAGINATION_PAGES
                    ) {
                        val nextStart = item.start + monPage.rowsParsed
                        val nextKey = "${item.url}#start=$nextStart"
                        if (nextKey !in visited) {
                            queue.add(
                                DataTableAjaxQueueItem(
                                    url = item.url,
                                    isAjax = true,
                                    method = resolvedMethod,
                                    refererUrl = item.refererUrl,
                                    csrfToken = item.csrfToken,
                                    draw = item.draw + 1,
                                    start = nextStart,
                                    length = monPage.rowsParsed,
                                    cumulativeRawRows = nextCumul,
                                    visitedKey = nextKey
                                )
                            )
                        }
                    }
                }
                continue
            }

            val resolvedUrl = outcome.finalUrl.ifBlank { item.url }
            if (monHeaders.isEmpty()) {
                monHeaders = extractTableHeaderLabels(outcome.body, MONITORING_TABLE_IDS)
            }
            val csrf = extractRequestVerificationToken(outcome.body)
            if (csrf.isNotBlank() && monCsrfToken.isBlank()) {
                monCsrfToken = csrf
            }

            val parsedMon = parseMonitoringHtml(outcome.body, resolvedUrl)
            if (parsedMon.isLoginPage) continue
            parsedMon.entries.forEach { entry ->
                val key = MainPanelDomBridge.normalizeSubscriberKey(entry.subscriberId)
                if (key.length >= 2 && !combinedByKey.containsKey(key)) {
                    combinedByKey[key] = entry
                }
            }
            if (parsedMon.entries.isEmpty()) {
                extractDataTableAjaxRequests(outcome.body, resolvedUrl, isMonitoring = true).forEach { spec ->
                    val ajaxKey = "${spec.url}#start=0"
                    if (ajaxKey !in visited && queue.size < MAX_PAGINATION_PAGES) {
                        queue.add(
                            DataTableAjaxQueueItem(
                                url = spec.url,
                                isAjax = true,
                                method = spec.method,
                                refererUrl = resolvedUrl,
                                csrfToken = csrf.ifBlank { monCsrfToken },
                                draw = 1,
                                start = 0,
                                length = 200,
                                cumulativeRawRows = 0,
                                visitedKey = ajaxKey
                            )
                        )
                    }
                }
            }
            parsedMon.paginationUrls.forEach { nextUrl ->
                if (nextUrl !in visited && queue.size < MAX_PAGINATION_PAGES) {
                    queue.add(DataTableAjaxQueueItem(url = nextUrl, refererUrl = resolvedUrl, visitedKey = nextUrl))
                }
            }
        }
        return combinedByKey.values.toList()
    }

    data class MonitoringOnlySyncResult(
        val success: Boolean,
        val capturedCount: Int = 0,
        val onlineCount: Int = 0,
        val pushedToCloud: Boolean = false,
        val usedWebViewFallback: Boolean = false,
        val needsPanelLogin: Boolean = false,
        val needsAdminAuth: Boolean = false,
        val errorMessage: String? = null
    )

    suspend fun synchronizeMonitoringOnly(
        monitoringUrl: String = monitoringEndpointUrl.ifBlank { UrlPolicy.ACTIVE_MONITORING_URL },
        fallbackPortalPassword: String = MainPanelDomBridge.defaultPppoePortalPassword(),
        webViewMonitoringFetcher: (suspend () -> List<ActiveMonitoringEntry>)? = null
    ): MonitoringOnlySyncResult = syncMutex.withLock {
        val targetUrl = monitoringUrl.trim().ifBlank { UrlPolicy.ACTIVE_MONITORING_URL }
        var entries = runCatching {
            fetchMonitoringEntriesFromEndpoint(targetUrl)
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            emptyList()
        }
        var usedWebView = false
        val needsTelemetryEnrichment = entries.isEmpty() ||
            entries.any {
                com.example.admin.PppoeDashboardViewModel.classifyMonitoringStatus(it.monitoringStatus) ==
                    com.example.admin.PppoeDashboardViewModel.MonitoringClassification.ONLINE &&
                    (it.pingDetails.isBlank() || (it.rxRate.isBlank() && it.txRate.isBlank()))
            }
        if (needsTelemetryEnrichment && webViewMonitoringFetcher != null) {
            val webEntries = runCatching {
                webViewMonitoringFetcher()
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                emptyList()
            }
            if (webEntries.isNotEmpty()) {
                usedWebView = true
                entries = if (entries.isEmpty()) {
                    webEntries
                } else {
                    val webByKey = webEntries.associateBy {
                        MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId)
                    }
                    val merged = entries.map { httpEntry ->
                        val k = MainPanelDomBridge.normalizeSubscriberKey(httpEntry.subscriberId)
                        val w = webByKey[k] ?: return@map httpEntry
                        val mergedStatus = w.monitoringStatus.ifBlank { httpEntry.monitoringStatus }
                        val mergedConnected =
                            com.example.admin.PppoeDashboardViewModel.classifyMonitoringStatus(mergedStatus) ==
                                com.example.admin.PppoeDashboardViewModel.MonitoringClassification.ONLINE
                        httpEntry.copy(
                            customerName = httpEntry.customerName.ifBlank { w.customerName },
                            packageName = httpEntry.packageName.ifBlank { w.packageName },
                            liveIp = w.liveIp.ifBlank { httpEntry.liveIp },
                            uptime = w.uptime.ifBlank { httpEntry.uptime },
                            callerIdMac = w.callerIdMac.ifBlank { httpEntry.callerIdMac },
                            rxRate = w.rxRate.ifBlank { httpEntry.rxRate },
                            txRate = w.txRate.ifBlank { httpEntry.txRate },
                            rxTotal = w.rxTotal.ifBlank { httpEntry.rxTotal },
                            txTotal = w.txTotal.ifBlank { httpEntry.txTotal },
                            nasInterface = w.nasInterface.ifBlank { httpEntry.nasInterface },
                            isConnected = mergedConnected,
                            monitoringStatus = mergedStatus,
                            pingDetails = w.pingDetails.ifBlank { httpEntry.pingDetails }
                        )
                    }.toMutableList()
                    val seenKeys = merged.map {
                        MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId)
                    }.toSet()
                    webEntries.forEach { w ->
                        val k = MainPanelDomBridge.normalizeSubscriberKey(w.subscriberId)
                        if (k !in seenKeys) merged += w
                    }
                    merged
                }
            }
        }
        if (entries.isEmpty()) {
            return@withLock MonitoringOnlySyncResult(
                success = false,
                usedWebViewFallback = usedWebView,
                errorMessage = "No monitoring entries captured from $targetUrl"
            )
        }
        val monSnap = AutoSyncSnapshot(
            hasActiveMonitoringSnapshot = true,
            activeMonitoringEntries = entries,
            activeMonitoringUrl = targetUrl,
            sourceUrl = targetUrl
        )
        val applyResult = localStore.applyAutoSyncSnapshot(monSnap, fallbackPortalPassword)
        val cloudOutcome = adminSyncRepository?.syncAutoCapturedSnapshotToCloud(monSnap, fallbackPortalPassword)
        MonitoringOnlySyncResult(
            success = true,
            capturedCount = entries.size,
            onlineCount = applyResult.activeMonitoringCount,
            pushedToCloud = (cloudOutcome?.uploadedSubscribers ?: 0) > 0,
            usedWebViewFallback = usedWebView,
            needsAdminAuth = cloudOutcome?.needsAdminAuth ?: false,
            errorMessage = cloudOutcome?.errorMessage
        )
    }

    companion object {
        const val ENDPOINT_URL = UrlPolicy.CLIENT_LIST_URL
        private const val MAX_PAGINATION_PAGES = 20
        private const val MAX_HTTP_REDIRECTS = 10
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val DEFAULT_BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val SCRIPT_STYLE_COMMENT_REGEX = Regex(
            "(?is)<script\\b[^>]*>.*?</script>|<style\\b[^>]*>.*?</style>|<!--.*?-->"
        )
        private val PASSWORD_INPUT_REGEX = Regex(
            "(?is)<input\\b[^>]*type\\s*=\\s*[\"']?password[\"']?"
        )
        private val TAG_REGEX = Regex("(?is)<[^>]+>")
        private val THEAD_REGEX = Regex("(?is)<thead\\b[^>]*>(.*?)</thead>")
        private val TBODY_REGEX = Regex("(?is)<tbody\\b[^>]*>(.*?)</tbody>")
        private val TFOOT_REGEX = Regex("(?is)<tfoot\\b[^>]*>.*?</tfoot>")
        private val CELL_REGEX = Regex("(?is)<(td|th)\\b([^>]*)>(.*?)</\\1>")
        private val ATTR_VALUE_REGEX = Regex("(?is)<input\\b[^>]*value\\s*=\\s*[\"']([^\"']*)[\"']")
        private val HREF_REGEX = Regex("(?is)<a\\b([^>]*?)href\\s*=\\s*[\"']([^\"']+)[\"']([^>]*)>")
        private val NUMBER_REGEX = Regex("\\d+")
        private val TRAILING_SUMMARY_PREFIX = Regex(
            "^(total\\s|grand\\s*total|showing\\s+\\d+|no\\s+data\\s+available|no\\s+matching\\s+records)",
            RegexOption.IGNORE_CASE
        )
        private val BLOCKED_PANEL_ACTION_REGEX = Regex(
            "(?i)(?:^|/)(?:individualmacaddresscheck|macaddresscheck|maccheck|details|edit|update|delete|remove|create|add|reset|disable|enable|suspend|activate|changepackage|packagechange|sendsms|scheduler|monthlybill(?:generation(?:async)?)?|fixer|export|print|invoice|checkduplicate|validation|verify|kick|disconnect|login|logout|logoff|logon)(?:/|$)"
        )

        internal fun resolveIncompleteEndpointSnapshotReason(
            isComplete: Boolean,
            completenessReason: String,
            subscriberCount: Int
        ): String? {
            if (subscriberCount <= 0 || isComplete) return null
            return when (completenessReason.trim().uppercase(Locale.US)) {
                "SESSION_EXPIRED_MID_PAGINATION" ->
                    "ISP Panel session expired mid-pagination ($subscriberCount partial rows); previous valid snapshot preserved."
                "CLIENT_PAGINATION_TRUNCATED" ->
                    "ISP Panel client pagination exceeded limit ($subscriberCount partial rows); previous valid snapshot preserved."
                "CLIENT_PAGE_FETCH_ERROR" ->
                    "ISP Panel page fetch failed mid-pagination ($subscriberCount partial rows); previous valid snapshot preserved."
                "ENTRY_COUNT_BELOW_EXPECTED" ->
                    "ISP Panel returned fewer rows ($subscriberCount) than reported panel total; previous valid snapshot preserved."
                else ->
                    "Incomplete ISP Panel snapshot (${completenessReason.ifBlank { "PARTIAL" }}, $subscriberCount partial rows); previous valid snapshot preserved."
            }
        }

        internal fun resolveCustomerCloudSyncError(
            adminSyncRepositoryPresent: Boolean,
            cloudOutcome: AdminSyncRepository.CloudAutoSyncOutcome?
        ): String? = when {
            !adminSyncRepositoryPresent || cloudOutcome == null ->
                "Customer cloud sync repository is unavailable; records were not synced to Rocket Care."
            cloudOutcome.needsAdminAuth ->
                cloudOutcome.errorMessage?.takeIf { it.isNotBlank() }
                    ?: "Admin Google Sign-In required before syncing subscribers to Rocket Care."
            !cloudOutcome.errorMessage.isNullOrBlank() ->
                cloudOutcome.errorMessage
            else -> null
        }

        internal fun isSafeReadOnlyClientPath(pathname: String): Boolean {
            val lower = pathname.trim().lowercase(Locale.US)
            if (lower.isBlank() || BLOCKED_PANEL_ACTION_REGEX.containsMatchIn(lower)) return false
            if (lower.contains("login") || lower.contains("logout") || lower.contains("logoff")) return false
            return lower == "/macresellerclient" ||
                lower == "/macresellerclient/" ||
                lower == "/client" ||
                lower == "/client/" ||
                Regex("^/(?:macresellerclient|client)/(?:index|list|clientlist|clients|allclients|getclient[a-z0-9_-]*|loadclient[a-z0-9_-]*|getlegacyclients[a-z0-9_-]*|fetchclient[a-z0-9_-]*|ajax[a-z0-9_-]*|data[a-z0-9_-]*)/?$", RegexOption.IGNORE_CASE)
                    .matches(lower) ||
                Regex("(?:^|/)(?:getclient[a-z0-9_-]*|loadclient[a-z0-9_-]*|clientlist|getlegacyclients[a-z0-9_-]*|ajaxcustomer[a-z0-9_-]*|ajaxclient[a-z0-9_-]*)/?$", RegexOption.IGNORE_CASE)
                    .containsMatchIn(lower)
        }

        internal fun isSafeReadOnlyMonitoringPath(pathname: String): Boolean {
            val lower = pathname.trim().lowercase(Locale.US)
            if (lower.isBlank() || BLOCKED_PANEL_ACTION_REGEX.containsMatchIn(lower)) return false
            if (lower.contains("login") || lower.contains("logout") || lower.contains("logoff")) return false
            return lower == "/macresellermonitoring" ||
                lower == "/macresellermonitoring/" ||
                Regex("^/macresellermonitoring/(?:index|list|monitoring|active|online|getonline[a-z0-9_-]*|getactive[a-z0-9_-]*|loadmonitoring[a-z0-9_-]*|getmonitoring[a-z0-9_-]*|ajax[a-z0-9_-]*|data[a-z0-9_-]*)/?$", RegexOption.IGNORE_CASE)
                    .matches(lower) ||
                Regex("(?:^|/)(?:getonline[a-z0-9_-]*|getactive[a-z0-9_-]*|loadmonitoring[a-z0-9_-]*|getmonitoring[a-z0-9_-]*|ajaxmonitoring[a-z0-9_-]*|ajaxonline[a-z0-9_-]*)/?$", RegexOption.IGNORE_CASE)
                    .containsMatchIn(lower)
        }

        private fun defaultWebViewCookieProvider(url: String): String? = runCatching {
            CookieManager.getInstance()?.getCookie(url)
        }.getOrNull()

        private fun defaultWebViewCookieSaver(url: String, setCookieValue: String) {
            runCatching {
                CookieManager.getInstance()?.apply {
                    setAcceptCookie(true)
                    setCookie(url, setCookieValue)
                }
            }
        }

        private fun parseCookieHeaderIntoMap(header: String?, target: MutableMap<String, String>) {
            if (header.isNullOrBlank()) return
            header.split(';').forEach { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val name = trimmed.substring(0, eq).trim()
                    val value = trimmed.substring(eq + 1).trim()
                    if (name.isNotEmpty()) {
                        target[name] = value
                    }
                }
            }
        }

        private fun mergeSetCookieHeaders(
            headerFields: Map<String, List<String>>?,
            cookieJar: MutableMap<String, String>,
            requestUrl: String,
            cookieSaver: (String, String) -> Unit
        ) {
            if (headerFields == null) return
            val setCookieValues = headerFields.entries
                .filter { (key, _) ->
                    key != null && (key.equals("Set-Cookie", ignoreCase = true) || key.equals("Set-Cookie2", ignoreCase = true))
                }
                .flatMap { it.value }
            setCookieValues.forEach { rawSetCookie ->
                val trimmed = rawSetCookie.trim()
                if (trimmed.isEmpty()) return@forEach
                cookieSaver(requestUrl, trimmed)
                val firstSemi = trimmed.indexOf(';')
                val nameValue = (if (firstSemi >= 0) trimmed.substring(0, firstSemi) else trimmed).trim()
                val eq = nameValue.indexOf('=')
                if (eq > 0) {
                    val name = nameValue.substring(0, eq).trim()
                    val value = nameValue.substring(eq + 1).trim()
                    val attrsLower = if (firstSemi >= 0) trimmed.substring(firstSemi + 1).lowercase(Locale.US) else ""
                    if (attrsLower.contains("max-age=0") || attrsLower.contains("expires=thu, 01 jan 1970")) {
                        cookieJar.remove(name)
                    } else if (name.isNotEmpty()) {
                        cookieJar[name] = value
                    }
                }
            }
        }

        internal suspend fun executeHttpsGetWithRedirects(
            url: String,
            initialCookieHeader: String?,
            userAgent: String = DEFAULT_BROWSER_USER_AGENT,
            cookieProvider: (String) -> String? = ::defaultWebViewCookieProvider,
            cookieSaver: (String, String) -> Unit = ::defaultWebViewCookieSaver,
            openConnection: (String) -> HttpURLConnection = { target -> URL(target).openConnection() as HttpURLConnection }
        ): HttpFetchOutcome = executeHttpsRequestWithRedirects(
            method = "GET",
            url = url,
            initialCookieHeader = initialCookieHeader,
            formBody = null,
            extraHeaders = emptyMap(),
            userAgent = userAgent,
            cookieProvider = cookieProvider,
            cookieSaver = cookieSaver,
            openConnection = openConnection
        )

        internal suspend fun executeHttpsRequestWithRedirects(
            method: String,
            url: String,
            initialCookieHeader: String?,
            formBody: String? = null,
            extraHeaders: Map<String, String> = emptyMap(),
            userAgent: String = DEFAULT_BROWSER_USER_AGENT,
            cookieProvider: (String) -> String? = ::defaultWebViewCookieProvider,
            cookieSaver: (String, String) -> Unit = ::defaultWebViewCookieSaver,
            openConnection: (String) -> HttpURLConnection = { target -> URL(target).openConnection() as HttpURLConnection }
        ): HttpFetchOutcome = withContext(Dispatchers.IO) {
            val cookieJar = linkedMapOf<String, String>()
            parseCookieHeaderIntoMap(initialCookieHeader, cookieJar)

            var currentUrl = url
            var currentMethod = method.uppercase(Locale.US).ifBlank { "GET" }
            var currentBody = if (currentMethod == "POST") formBody else null
            var redirects = 0
            val visitedStates = hashSetOf<String>()

            while (redirects <= MAX_HTTP_REDIRECTS) {
                // Merge any domain cookies for currentUrl without overwriting freshly updated Set-Cookie pairs
                val hopCookies = linkedMapOf<String, String>()
                parseCookieHeaderIntoMap(cookieProvider(currentUrl), hopCookies)
                hopCookies.putAll(cookieJar)
                val effectiveCookieHeader = hopCookies.entries.joinToString("; ") { (k, v) -> "$k=$v" }

                val hopSignature = "$currentMethod|$currentUrl|$effectiveCookieHeader"
                if (!visitedStates.add(hopSignature)) {
                    return@withContext HttpFetchOutcome(
                        finalUrl = currentUrl,
                        statusCode = -1,
                        hitRedirectLoop = true,
                        errorMessage = "Redirect loop while fetching $url"
                    )
                }

                val conn = runCatching { openConnection(currentUrl) }.getOrNull()
                    ?: return@withContext HttpFetchOutcome(
                        finalUrl = currentUrl,
                        statusCode = -1,
                        errorMessage = "Unsupported connection type."
                    )
                try {
                    conn.instanceFollowRedirects = false
                    conn.requestMethod = currentMethod
                    conn.connectTimeout = CONNECT_TIMEOUT_MS
                    conn.readTimeout = READ_TIMEOUT_MS
                    conn.useCaches = false
                    conn.setRequestProperty("User-Agent", userAgent.ifBlank { DEFAULT_BROWSER_USER_AGENT })
                    conn.setRequestProperty("Cache-Control", "no-cache, no-store")
                    conn.setRequestProperty("Pragma", "no-cache")
                    conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                    conn.setRequestProperty("Referer", "${UrlPolicy.BASE_URL}/MacResellerDashboard/Index")
                    if (currentUrl.contains("get", ignoreCase = true) ||
                        currentUrl.contains("load", ignoreCase = true) ||
                        currentUrl.contains("ajax", ignoreCase = true)
                    ) {
                        conn.setRequestProperty("X-Requested-With", "XMLHttpRequest")
                    }
                    extraHeaders.forEach { (key, value) ->
                        if (key.isNotBlank() && value.isNotBlank()) {
                            conn.setRequestProperty(key, value)
                        }
                    }
                    if (effectiveCookieHeader.isNotBlank()) {
                        conn.setRequestProperty("Cookie", effectiveCookieHeader)
                    }
                    if (currentMethod == "POST") {
                        val payloadBytes = (currentBody ?: "").toByteArray(Charsets.UTF_8)
                        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                        conn.doOutput = true
                        conn.outputStream.use { os ->
                            os.write(payloadBytes)
                            os.flush()
                        }
                    }

                    val status = conn.responseCode
                    mergeSetCookieHeaders(conn.headerFields, cookieJar, currentUrl, cookieSaver)

                    if (status in 300..399) {
                        val location = conn.getHeaderField("Location").orEmpty().trim()
                        if (location.isBlank()) {
                            return@withContext HttpFetchOutcome(finalUrl = currentUrl, statusCode = status)
                        }
                        val resolved = URL(URL(currentUrl), location).toString()
                        if (UrlPolicy.isLoginPageUrl(resolved)) {
                            return@withContext HttpFetchOutcome(
                                finalUrl = resolved,
                                statusCode = status,
                                redirectedToLogin = true
                            )
                        }
                        val host = runCatching { Uri.parse(resolved).host.orEmpty() }.getOrDefault("")
                        if (!UrlPolicy.isAllowedHttpsUrl(resolved) || !UrlPolicy.isTrustedHost(host)) {
                            return@withContext HttpFetchOutcome(
                                finalUrl = resolved,
                                statusCode = status,
                                errorMessage = "Untrusted redirect target."
                            )
                        }
                        currentUrl = resolved
                        if (status != 307 && status != 308) {
                            currentMethod = "GET"
                            currentBody = null
                        }
                        redirects++
                        continue
                    }

                    val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    val contentType = conn.contentType.orEmpty()
                    val isHtmlLoginBody = status in 200..299 &&
                        !contentType.contains("json", ignoreCase = true) &&
                        PASSWORD_INPUT_REGEX.containsMatchIn(SCRIPT_STYLE_COMMENT_REGEX.replace(body, " "))
                    if (isHtmlLoginBody) {
                        return@withContext HttpFetchOutcome(
                            finalUrl = currentUrl,
                            statusCode = status,
                            contentType = contentType,
                            body = body,
                            redirectedToLogin = true
                        )
                    }
                    return@withContext HttpFetchOutcome(
                        finalUrl = currentUrl,
                        statusCode = status,
                        contentType = contentType,
                        body = body
                    )
                } catch (e: Exception) {
                    return@withContext HttpFetchOutcome(
                        finalUrl = currentUrl,
                        statusCode = -1,
                        errorMessage = e.message ?: "Network error while fetching $currentUrl"
                    )
                } finally {
                    conn.disconnect()
                }
            }
            HttpFetchOutcome(
                finalUrl = currentUrl,
                statusCode = -1,
                hitRedirectLoop = true,
                errorMessage = "Too many redirects while fetching $url"
            )
        }

        private suspend fun defaultHttpsFetcher(url: String, cookieHeader: String?): HttpFetchOutcome =
            executeHttpsGetWithRedirects(
                url = url,
                initialCookieHeader = cookieHeader,
                userAgent = DEFAULT_BROWSER_USER_AGENT,
                cookieProvider = ::defaultWebViewCookieProvider,
                cookieSaver = ::defaultWebViewCookieSaver
            )

        internal data class ClientListJsonParseOutcome(
            val subscribers: List<ExtractedMainPanelSubscriber> = emptyList(),
            val rowsParsed: Int = 0,
            val expectedTotalEntries: Int = 0,
            val headerFound: Boolean = false
        )

        internal data class MonitoringJsonParseOutcome(
            val entries: List<ActiveMonitoringEntry> = emptyList(),
            val rowsParsed: Int = 0,
            val expectedTotalEntries: Int = 0
        )

        private val CLIENT_TABLE_IDS = listOf(
            "tblMACResellerClients",
            "tblClients",
            "clientListTable",
            "macResellerClientList",
            "clientTable"
        )

        private val MONITORING_TABLE_IDS = listOf(
            "adminOnlineClientMonitoringList",
            "tblMACResellerMonitoring",
            "macResellerMonitoringList",
            "onlineClientMonitoringList",
            "monitoringTable",
            "example"
        )

        private fun normalizeHeaderKey(raw: String): String =
            raw.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")

        internal fun extractRequestVerificationToken(html: String): String {
            Regex("(?is)<input\\b([^>]*)>").findAll(html).forEach { match ->
                val attrs = match.groupValues[1]
                val name = Regex("(?is)\\bname\\s*=\\s*[\"']([^\"']+)[\"']").find(attrs)?.groupValues?.getOrNull(1).orEmpty()
                if (name.equals("__RequestVerificationToken", ignoreCase = true)) {
                    val value = Regex("(?is)\\bvalue\\s*=\\s*[\"']([^\"']*)[\"']").find(attrs)?.groupValues?.getOrNull(1).orEmpty()
                    if (value.isNotBlank()) return value
                }
            }
            return ""
        }

        internal fun extractExpectedTotalEntriesFromHtml(html: String): Int {
            val showing = Regex("(?i)Showing\\s+\\d+\\s+to\\s+\\d+\\s+of\\s+([\\d,]+)\\s+entries")
                .find(html)?.groupValues?.getOrNull(1)?.replace(",", "")?.toIntOrNull()
            if (showing != null && showing > 0) return showing
            val total = Regex("(?i)(?:Total\\s+Records|Total\\s+Clients|Total)\\s*[:=]\\s*([\\d,]+)")
                .find(html)?.groupValues?.getOrNull(1)?.replace(",", "")?.toIntOrNull()
            return total?.takeIf { it > 0 } ?: 0
        }

        internal fun extractTableHeaderLabels(
            html: String,
            expectedTableIds: List<String>
        ): List<String> {
            val tables = extractTopLevelTables(html)
            val targetTable = tables.firstOrNull { tbl ->
                val openTag = tbl.substringBefore('>')
                val id = Regex("(?is)\\bid\\s*=\\s*[\"']([^\"']+)[\"']").find(openTag)?.groupValues?.getOrNull(1).orEmpty()
                expectedTableIds.any { it.equals(id, ignoreCase = true) }
            } ?: if (tables.any { Regex("(?is)\\bid\\s*=\\s*[\"'][^\"']+[\"']").containsMatchIn(it.substringBefore('>')) }) {
                return emptyList()
            } else {
                tables.firstOrNull() ?: return emptyList()
            }
            val headers = extractHeaderCells(targetTable)
            return headers.map { normalizeHeaderKey(it) }
        }

        private fun extractJsonColumnHeaders(
            obj: JSONObject?,
            fallbackHeaders: List<String>
        ): List<String> {
            val rawCols = obj?.optJSONArray("aoColumns") ?: obj?.optJSONArray("columns")
            if (rawCols != null && rawCols.length() > 0) {
                val labels = (0 until rawCols.length()).map { idx ->
                    val col = rawCols.opt(idx)
                    when (col) {
                        is String -> normalizeHeaderKey(col)
                        is JSONObject -> {
                            val title = listOf("sTitle", "title", "header", "label", "mData", "data", "name")
                                .firstNotNullOfOrNull { key -> col.optString(key).takeIf { it.isNotBlank() } }
                                .orEmpty()
                            normalizeHeaderKey(cleanHtmlText(title))
                        }
                        else -> ""
                    }
                }
                if (labels.any { it.isNotBlank() }) return labels
            }
            return fallbackHeaders.map { normalizeHeaderKey(it) }
        }

        private fun extractExpectedTotalFromJson(obj: JSONObject?): Int {
            if (obj == null) return 0
            return listOf("recordsTotal", "iTotalRecords", "iTotalDisplayRecords", "recordsFiltered", "totalCount", "total")
                .map { key -> obj.optInt(key, 0) }
                .firstOrNull { it > 0 } ?: 0
        }

        private fun findNormalizedHeaderIndex(headers: List<String>, aliases: List<String>): Int {
            for (alias in aliases) {
                val idx = headers.indexOfFirst { it == alias }
                if (idx >= 0) return idx
            }
            return -1
        }

        @JvmOverloads
        fun parseClientListJson(
            rawJson: String,
            fallbackHeaders: List<String> = emptyList()
        ): List<ExtractedMainPanelSubscriber> =
            parseClientListJsonWithDiagnostics(rawJson, fallbackHeaders).subscribers

        internal fun parseClientListJsonWithDiagnostics(
            rawJson: String,
            fallbackHeaders: List<String> = emptyList()
        ): ClientListJsonParseOutcome {
            val trimmed = rawJson.trim()
            val rootObj = if (trimmed.startsWith("{")) runCatching { JSONObject(trimmed) }.getOrNull() else null
            val arr = when {
                trimmed.startsWith("[") -> runCatching { JSONArray(trimmed) }.getOrNull()
                rootObj != null -> {
                    rootObj.optJSONArray("data")
                        ?: rootObj.optJSONArray("aaData")
                        ?: rootObj.optJSONArray("rows")
                        ?: rootObj.optJSONArray("clients")
                        ?: rootObj.optJSONArray("subscribers")
                }
                else -> null
            } ?: return ClientListJsonParseOutcome(expectedTotalEntries = extractExpectedTotalFromJson(rootObj))

            val expectedTotal = extractExpectedTotalFromJson(rootObj)
            val resolvedHeaders = extractJsonColumnHeaders(rootObj, fallbackHeaders)
            val results = linkedMapOf<String, ExtractedMainPanelSubscriber>()
            var headerFound = false
            var rowsParsed = 0

            val firstArrRow = (0 until arr.length()).firstNotNullOfOrNull { idx -> arr.optJSONArray(idx) }
            if (firstArrRow != null) {
                if (resolvedHeaders.isEmpty()) {
                    return ClientListJsonParseOutcome(
                        expectedTotalEntries = expectedTotal,
                        headerFound = false
                    )
                }
                val idxPass = resolvedHeaders.indexOfFirst {
                    it.contains("pass") || it.contains("secret") || it == "pwd"
                }
                val idCandidates = resolvedHeaders.mapIndexed { idx, h -> if (idx == idxPass) "" else h }
                val idxId = findNormalizedHeaderIndex(
                    idCandidates,
                    listOf("useridip", "usernameip", "useridandip", "pppoeidip", "pppoeid", "pppoeusername", "pppoeuser", "username", "userid", "idip", "loginid", "clientid", "id")
                )
                val idxName = findNormalizedHeaderIndex(
                    resolvedHeaders,
                    listOf("customername", "clientname", "fullname", "subscribername", "name", "customer", "client")
                )
                if (idxId < 0 && idxName < 0) {
                    return ClientListJsonParseOutcome(expectedTotalEntries = expectedTotal, headerFound = false)
                }
                headerFound = true
                val idxPhone = findNormalizedHeaderIndex(
                    resolvedHeaders,
                    listOf("phone", "mobile", "mobilenumber", "mobileno", "phonenumber", "contact", "contactnumber", "contactno", "cell", "cellno", "tel", "telephone")
                )
                val idxPkg = findNormalizedHeaderIndex(
                    resolvedHeaders,
                    listOf("package", "packagename", "plan", "bandwidth", "profile")
                )
                val idxFee = findNormalizedHeaderIndex(
                    resolvedHeaders,
                    listOf("monthlybill", "monthlyfee", "monthlyfeebdt", "mbill", "bill", "fee", "amount", "rate", "tariff")
                )
                val idxDue = findNormalizedHeaderIndex(
                    resolvedHeaders,
                    listOf("due", "dueamount", "dueamountbdt", "balance", "arrear")
                )
                val idxStatus = findNormalizedHeaderIndex(
                    resolvedHeaders,
                    listOf("mstatus", "mikrotikstatus", "status", "connectionstatus", "state")
                )
                val idxExpiry = findNormalizedHeaderIndex(
                    resolvedHeaders,
                    listOf("rdays", "rday", "remdays", "remainingday", "expirydate", "expiredate", "billingcycle", "validtill")
                )
                val idxZone = findNormalizedHeaderIndex(resolvedHeaders, listOf("zone", "zonearea", "area"))
                val idxBox = findNormalizedHeaderIndex(resolvedHeaders, listOf("subzone", "subzonebox", "box", "tj", "olt"))
                val idxConn = findNormalizedHeaderIndex(resolvedHeaders, listOf("connectiontype", "conntype", "servicetype", "type"))
                val idxIp = findNormalizedHeaderIndex(resolvedHeaders, listOf("ipaddress", "ip", "remoteaddress"))
                val idxMac = findNormalizedHeaderIndex(resolvedHeaders, listOf("macaddress", "mac", "callerid", "calleridmac"))
                val idxDate = findNormalizedHeaderIndex(resolvedHeaders, listOf("connectiondate", "joindate", "registrationdate", "installdate", "createddate"))
                val idxAddr = findNormalizedHeaderIndex(resolvedHeaders, listOf("address", "location"))

                for (i in 0 until arr.length()) {
                    val rowArr = arr.optJSONArray(i) ?: continue
                    rowsParsed++
                    fun cellAt(colIdx: Int): String =
                        if (colIdx in 0 until rowArr.length()) cleanHtmlText(rowArr.optString(colIdx)) else ""
                    val rawId = cellAt(if (idxId >= 0) idxId else idxName)
                    val subscriberId = MainPanelDomBridge.extractCleanIdIpToken(rawId)
                    val key = MainPanelDomBridge.normalizeSubscriberKey(subscriberId)
                    if (subscriberId.length < 2 || key.length < 2 || MainPanelDomBridge.isJunkSubscriberIdentifier(subscriberId)) {
                        continue
                    }
                    val nameRaw = cellAt(idxName)
                    val customerName = if (nameRaw.isNotBlank() && !MainPanelDomBridge.isJunkSubscriberIdentifier(nameRaw)) {
                        nameRaw.take(80)
                    } else {
                        subscriberId
                    }
                    val phone = cellAt(idxPhone).take(20)
                    val pkg = cellAt(idxPkg).ifBlank { "Rocket Fiber Broadband" }.take(60)
                    val fee = parseNumber(cellAt(idxFee))
                    val due = parseNumber(cellAt(idxDue))
                    val rawStatus = cellAt(idxStatus).take(40)
                    val rawRDays = cellAt(idxExpiry)
                    val (status, parsedRDays) = SubscriberStatusClassifier.classifySubscriberAccountStatus(
                        rawStatus = rawStatus,
                        dueAmount = due,
                        rDaysRaw = rawRDays
                    )
                    val passRaw = cellAt(idxPass)
                    val cleanPass = if (
                        passRaw.length in 4..64 &&
                        !passRaw.all { it == '*' || it == '•' || it == '.' || it == '-' || it == 'x' || it == 'X' } &&
                        !passRaw.equals("hidden", ignoreCase = true) &&
                        !passRaw.equals("masked", ignoreCase = true) &&
                        !passRaw.equals("n/a", ignoreCase = true) &&
                        !passRaw.equals("none", ignoreCase = true)
                    ) passRaw else ""
                    val ipValue = extractIpv4(cellAt(idxIp)).ifBlank { extractIpv4(rawId) }
                    val macValue = extractMac(cellAt(idxMac))
                    val expiry = formatExpiryFromRDays(rawRDays).take(40)

                    if (!results.containsKey(key)) {
                        results[key] = ExtractedMainPanelSubscriber(
                            subscriberId = subscriberId,
                            customerName = customerName,
                            phoneNumber = phone,
                            packageName = pkg,
                            monthlyFeeBdt = fee,
                            dueAmountBdt = due,
                            connectionStatus = status,
                            pppoePassword = cleanPass,
                            billingCycle = expiry,
                            rawPanelStatus = rawStatus,
                            remainingDaysText = parsedRDays.remainingDaysText.take(40),
                            remainingDaysCount = parsedRDays.remainingDaysCount,
                            zoneArea = cellAt(idxZone).take(60),
                            subZoneBox = cellAt(idxBox).take(60),
                            connectionType = cellAt(idxConn).take(30),
                            ipAddress = ipValue.take(64),
                            macAddress = macValue.take(32),
                            connectionDate = cellAt(idxDate).take(48),
                            address = cellAt(idxAddr).take(180)
                        )
                    }
                }
                return ClientListJsonParseOutcome(
                    subscribers = results.values.toList(),
                    rowsParsed = rowsParsed,
                    expectedTotalEntries = expectedTotal,
                    headerFound = headerFound
                )
            }

            fun pickObjText(obj: JSONObject, vararg keys: String): String {
                for (k in keys) {
                    if (obj.has(k) && !obj.isNull(k)) {
                        val cleaned = cleanHtmlText(obj.optString(k))
                        if (cleaned.isNotBlank()) return cleaned
                    }
                }
                return ""
            }
            fun pickObjLong(obj: JSONObject, vararg keys: String): Long {
                for (k in keys) {
                    if (obj.has(k) && !obj.isNull(k)) {
                        val num = obj.optLong(k, -1L)
                        if (num >= 0L) return num.coerceIn(0L, 1_000_000L)
                        val asText = obj.optString(k)
                        if (asText.isNotBlank()) return parseNumber(asText)
                    }
                }
                return 0L
            }

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                rowsParsed++
                headerFound = true
                val rawId = pickObjText(
                    obj,
                    "subscriberId", "pppoeUsername", "pppoe_user", "pppoeUser",
                    "username", "userName", "UserName", "user_name",
                    "username_ip", "userIdIp", "ClientID", "clientId", "client_id", "idIp", "ID_IP"
                )
                val subscriberId = MainPanelDomBridge.extractCleanIdIpToken(rawId)
                val key = MainPanelDomBridge.normalizeSubscriberKey(subscriberId)
                if (subscriberId.length < 2 || key.length < 2 || MainPanelDomBridge.isJunkSubscriberIdentifier(subscriberId)) {
                    continue
                }
                val rawName = pickObjText(
                    obj,
                    "customerName", "clientName", "ClientName", "fullName", "full_name",
                    "client_name", "name", "Name", "client"
                )
                val name = if (rawName.isNotBlank() && !MainPanelDomBridge.isJunkSubscriberIdentifier(rawName)) {
                    rawName.take(80)
                } else {
                    subscriberId
                }
                val phone = pickObjText(
                    obj,
                    "phoneNumber", "mobile", "Mobile", "phone", "Phone",
                    "contact_no", "contactNo", "mobile_no", "mobileNo"
                ).take(20)
                val pkg = pickObjText(
                    obj,
                    "packageName", "PackageName", "package_name", "package", "Package", "plan", "profile"
                ).ifBlank { "Rocket Fiber Broadband" }.take(60)
                val monthlyFee = pickObjLong(
                    obj,
                    "monthlyFeeBdt", "monthlyFee", "MonthlyBill", "monthly_bill", "bill", "fee"
                )
                val dueAmount = pickObjLong(
                    obj,
                    "dueAmountBdt", "dueAmount", "DueAmount", "due", "Due", "balance"
                )
                val rawRDays = pickObjText(obj, "rDays", "r_days", "remainingDays", "remaining_days", "expiryDate", "billingCycle")
                val rawBStatus = pickObjText(obj, "bStatus", "b_status", "billingStatus")
                val rawMStatus = pickObjText(obj, "mStatus", "m_status", "monitoringStatus")
                val rawStatus = pickObjText(
                    obj,
                    "rawPanelStatus", "status", "Status", "connectionStatus"
                ).take(40)
                val (status, parsedRDays) = SubscriberStatusClassifier.classifySubscriberAccountStatus(
                    rawStatus = rawStatus,
                    bStatus = rawBStatus,
                    mStatus = rawMStatus,
                    dueAmount = dueAmount,
                    rDaysRaw = rawRDays
                )
                val pass = listOf(
                    obj.optString("pppoePassword"),
                    obj.optString("password"),
                    obj.optString("Password"),
                    obj.optString("secret")
                ).firstOrNull { it.length in 4..64 }.orEmpty()
                    .takeIf { p -> !p.all { ch -> ch == '*' || ch == '•' || ch == '.' } }.orEmpty()

                if (!results.containsKey(key)) {
                    results[key] = ExtractedMainPanelSubscriber(
                        subscriberId = subscriberId,
                        customerName = name,
                        phoneNumber = phone,
                        packageName = pkg,
                        monthlyFeeBdt = monthlyFee,
                        dueAmountBdt = dueAmount,
                        connectionStatus = status,
                        pppoePassword = pass,
                        billingCycle = formatExpiryFromRDays(rawRDays).take(40),
                        rawPanelStatus = rawStatus,
                        remainingDaysText = parsedRDays.remainingDaysText.take(40),
                        remainingDaysCount = parsedRDays.remainingDaysCount,
                        zoneArea = pickObjText(obj, "zoneArea", "zone", "area").take(60),
                        subZoneBox = pickObjText(obj, "subZoneBox", "subZone", "box").take(60),
                        connectionType = pickObjText(obj, "connectionType", "connType").take(30),
                        ipAddress = pickObjText(obj, "ipAddress", "ip").let { extractIpv4(it).ifBlank { it } }.take(64),
                        macAddress = pickObjText(obj, "macAddress", "mac").let { extractMac(it).ifBlank { it } }.take(32),
                        connectionDate = pickObjText(obj, "connectionDate", "joinDate").take(48),
                        address = pickObjText(obj, "address", "Address").take(180)
                    )
                }
            }
            return ClientListJsonParseOutcome(
                subscribers = results.values.toList(),
                rowsParsed = rowsParsed,
                expectedTotalEntries = expectedTotal,
                headerFound = headerFound
            )
        }

        fun parseClientListHtml(
            html: String,
            baseUrl: String = ENDPOINT_URL
        ): ParsedClientListPage {
            if (html.isBlank()) return ParsedClientListPage()
            val cleanedHtml = SCRIPT_STYLE_COMMENT_REGEX.replace(html, " ")
            if (PASSWORD_INPUT_REGEX.containsMatchIn(cleanedHtml)) {
                return ParsedClientListPage(isLoginPage = true)
            }

            val tableBlocks = extractTopLevelTables(cleanedHtml)
            val candidates = mutableListOf<TableCandidate>()
            var anyStrongIdTable = false

            for (tableHtml in tableBlocks) {
                if (isScrollHeadCloneTable(tableHtml)) continue
                val headerCells = extractHeaderCells(tableHtml)
                if (headerCells.size < 2) continue

                val headers = headerCells.map { it.lowercase(Locale.US) }
                var idxPass = -1
                headers.forEachIndexed { idx, col ->
                    if (idxPass < 0 && (col.contains("pass") || col.contains("secret") || col.contains("pwd"))) {
                        idxPass = idx
                    }
                }
                val idxId = MainPanelDomBridge.selectIdColumnIndex(
                    headers.mapIndexed { idx, col -> if (idx == idxPass) "" else col }
                )
                val bestIdScore = if (idxId >= 0) scoreHeaderForCandidate(headers[idxId]) else -1

                var idxName = -1
                var idxPhone = -1
                var idxPkg = -1
                var idxFee = -1
                var idxDue = -1
                var idxStatus = -1
                var bestStatusScore = -1
                var idxExpiry = -1
                var bestExpiryScore = -1
                var idxZone = -1
                var idxBox = -1
                var idxConnType = -1
                var idxIp = -1
                var idxMac = -1
                var idxConnectionDate = -1
                var idxAddress = -1

                headers.forEachIndexed { j, hCol ->
                    if (j == idxId || j == idxPass || isSerialHeader(hCol)) return@forEachIndexed
                    if (idxName < 0 && (hCol.contains("name") || hCol == "customer" || hCol == "client" || hCol.contains("subscriber"))) idxName = j
                    if (idxPhone < 0 && (hCol.contains("mobile") || hCol.contains("phone") || hCol.contains("contact") || hCol.contains("cell"))) idxPhone = j
                    if (idxPkg < 0 && (hCol.contains("package") || hCol.contains("plan") || hCol.contains("bandwidth") || hCol.contains("profile"))) idxPkg = j
                    if (idxFee < 0 && (hCol.contains("monthly") || hCol.contains("m.bill") || hCol == "bill" || hCol.contains("fee") || hCol.contains("amount") || hCol.contains("rate") || hCol.includesTariff())) idxFee = j
                    if (idxDue < 0 && (hCol.contains("due") || hCol.contains("balance") || hCol.contains("arrear"))) idxDue = j
                    val eScore = scoreExpiryHeader(hCol)
                    if (eScore > bestExpiryScore) {
                        bestExpiryScore = eScore
                        idxExpiry = j
                    }
                    val sScore = scoreStatusHeader(hCol)
                    if (sScore > bestStatusScore) {
                        bestStatusScore = sScore
                        idxStatus = j
                    }
                    if (idxZone < 0 && hCol.contains("zone") && !hCol.contains("sub")) idxZone = j
                    if (idxBox < 0 && (hCol.contains("sub zone") || hCol.contains("subzone") || hCol.contains("box") || hCol.contains("tj") || hCol.contains("olt"))) idxBox = j
                    if (idxConnType < 0 && (hCol.contains("conn") || hCol.contains("service type") || hCol == "type")) idxConnType = j
                    if (idxIp < 0 && (hCol == "ip" || hCol.contains("ip address") || hCol.includesRemoteAddress())) idxIp = j
                    if (idxMac < 0 && (hCol.contains("mac") || hCol.contains("caller"))) idxMac = j
                    if (idxConnectionDate < 0 && (
                            hCol.contains("connection date") || hCol.contains("join date") ||
                                hCol.contains("registration date") || hCol.contains("install date") ||
                                hCol.contains("created date")
                        )
                    ) idxConnectionDate = j
                    if (idxAddress < 0 && hCol.contains("address") &&
                        !hCol.contains("ip address") && !hCol.contains("remote address")
                    ) idxAddress = j
                }

                if (idxId < 0 && idxName < 0) continue

                val bodyRows = extractBodyRows(tableHtml)
                if (bodyRows.isEmpty()) continue

                if (bestIdScore >= 55 && headers.size >= 3) {
                    anyStrongIdTable = true
                }
                candidates += TableCandidate(
                    headersCount = headers.size,
                    bestIdScore = bestIdScore,
                    idxId = idxId,
                    idxName = idxName,
                    idxPhone = idxPhone,
                    idxPkg = idxPkg,
                    idxFee = idxFee,
                    idxDue = idxDue,
                    idxStatus = idxStatus,
                    idxPass = idxPass,
                    idxExpiry = idxExpiry,
                    idxZone = idxZone,
                    idxBox = idxBox,
                    idxConnType = idxConnType,
                    idxIp = idxIp,
                    idxMac = idxMac,
                    idxConnectionDate = idxConnectionDate,
                    idxAddress = idxAddress,
                    rows = bodyRows
                )
            }

            // A page can contain unrelated tables (summary widgets, hidden fragments, or
            // auxiliary lists). Combining every ID-like table inflates the customer count.
            // Select the strongest actual client-list table; pagination pages are merged later
            // by normalized PPPoE username in fetchAllPagesFromEndpoint().
            val eligibleCandidates = candidates.filter { cand ->
                !anyStrongIdTable || (cand.idxId >= 0 && cand.bestIdScore >= 55 && cand.headersCount >= 3)
            }
            val selectedCandidate = eligibleCandidates.maxWithOrNull(
                compareBy<TableCandidate> { cand ->
                    listOf(
                        cand.idxPhone, cand.idxPkg, cand.idxZone, cand.idxConnType,
                        cand.idxMac, cand.idxStatus, cand.idxDue, cand.idxFee
                    ).count { it >= 0 }
                }.thenBy { it.rows.size }
                    .thenBy { it.bestIdScore }
                    .thenBy { it.headersCount }
            )
            val subscribersByKey = linkedMapOf<String, ExtractedMainPanelSubscriber>()
            selectedCandidate?.let { cand ->
                for (rowHtml in cand.rows) {
                    val cells = extractDirectCells(rowHtml)
                    if (cells.size < 2) continue
                    val rowTextSummary = cells.joinToString(" ") { it.text }.trim()
                    if (TRAILING_SUMMARY_PREFIX.containsMatchIn(rowTextSummary)) continue

                    val idIndex = if (cand.idxId >= 0) cand.idxId else cand.idxName
                    val idCell = cells.getOrNull(idIndex) ?: continue
                    val subscriberId = MainPanelDomBridge.extractCleanIdIpToken(idCell.text)
                    val key = MainPanelDomBridge.normalizeSubscriberKey(subscriberId)
                    if (subscriberId.length < 2 || key.length < 2 || MainPanelDomBridge.isJunkSubscriberIdentifier(subscriberId)) {
                        continue
                    }

                    val nameRaw = cells.getOrNull(cand.idxName)?.text.orEmpty()
                    val customerName = if (nameRaw.isNotBlank() && !MainPanelDomBridge.isJunkSubscriberIdentifier(nameRaw)) {
                        nameRaw.take(80)
                    } else {
                        subscriberId
                    }
                    val phoneNumber = cells.getOrNull(cand.idxPhone)?.text.orEmpty().take(20)
                    val packageName = cells.getOrNull(cand.idxPkg)?.text.orEmpty()
                        .ifBlank { "Rocket Fiber Broadband" }
                        .take(60)
                    val monthlyFee = parseNumber(cells.getOrNull(cand.idxFee)?.text.orEmpty())
                    val dueAmount = parseNumber(cells.getOrNull(cand.idxDue)?.text.orEmpty())
                    val statusCell = cells.getOrNull(cand.idxStatus)
                    val rawStatusText = when {
                        statusCell == null -> ""
                        statusCell.isToggleControl && statusCell.statusClue.isNotBlank() -> statusCell.statusClue
                        statusCell.text.isNotBlank() -> statusCell.text
                        else -> statusCell.statusClue
                    }.take(40)
                    val rawExpiryText = cells.getOrNull(cand.idxExpiry)?.text.orEmpty()
                    val expiryText = formatExpiryFromRDays(rawExpiryText).take(40)
                    val passRaw = cells.getOrNull(cand.idxPass)?.let { cell ->
                        cell.inputValue.ifBlank { cell.text }
                    }.orEmpty().trim()
                    val cleanPass = if (
                        passRaw.length in 4..64 &&
                        !passRaw.all { it == '*' || it == '•' || it == '.' || it == '-' || it == 'x' || it == 'X' } &&
                        !passRaw.equals("hidden", ignoreCase = true) &&
                        !passRaw.equals("masked", ignoreCase = true) &&
                        !passRaw.equals("n/a", ignoreCase = true) &&
                        !passRaw.equals("none", ignoreCase = true)
                    ) {
                        passRaw
                    } else {
                        ""
                    }

                    val ipValue = cells.getOrNull(cand.idxIp)?.text.orEmpty().let { extractIpv4(it) }
                        .ifBlank { extractIpv4(idCell.text) }
                    val macValue = cells.getOrNull(cand.idxMac)?.text.orEmpty().let { extractMac(it) }
                    val connectionDate = cells.getOrNull(cand.idxConnectionDate)?.text.orEmpty().trim().take(48)
                    val address = cells.getOrNull(cand.idxAddress)?.text.orEmpty().trim().take(180)
                    val (connectionStatus, parsedRDays) = SubscriberStatusClassifier.classifySubscriberAccountStatus(
                        rawStatus = rawStatusText,
                        dueAmount = dueAmount,
                        rDaysRaw = rawExpiryText
                    )

                    if (!subscribersByKey.containsKey(key)) {
                        subscribersByKey[key] = ExtractedMainPanelSubscriber(
                            subscriberId = subscriberId,
                            customerName = customerName,
                            phoneNumber = phoneNumber,
                            packageName = packageName,
                            monthlyFeeBdt = monthlyFee,
                            dueAmountBdt = dueAmount,
                            connectionStatus = connectionStatus,
                            pppoePassword = cleanPass,
                            billingCycle = expiryText,
                            rawPanelStatus = rawStatusText,
                            remainingDaysText = parsedRDays.remainingDaysText.take(40),
                            remainingDaysCount = parsedRDays.remainingDaysCount,
                            zoneArea = cells.getOrNull(cand.idxZone)?.text.orEmpty().take(60),
                            subZoneBox = cells.getOrNull(cand.idxBox)?.text.orEmpty().take(60),
                            connectionType = cells.getOrNull(cand.idxConnType)?.text.orEmpty().take(30),
                            ipAddress = ipValue.take(64),
                            macAddress = macValue.take(32),
                            connectionDate = connectionDate,
                            address = address
                        )
                    }
                }
            }

            val paginationUrls = extractPaginationUrls(cleanedHtml, baseUrl)
            return ParsedClientListPage(
                subscribers = subscribersByKey.values.toList(),
                paginationUrls = paginationUrls,
                isLoginPage = false,
                expectedTotalEntries = extractExpectedTotalEntriesFromHtml(cleanedHtml)
            )
        }

        private fun String.includesRemoteAddress(): Boolean =
            contains("remote address")

        private fun String.includesTariff(): Boolean =
            contains("tariff")

        private data class CellValue(
            val text: String,
            val inputValue: String = "",
            val statusClue: String = "",
            val isToggleControl: Boolean = false
        )

        private data class TableCandidate(
            val headersCount: Int,
            val bestIdScore: Int,
            val idxId: Int,
            val idxName: Int,
            val idxPhone: Int,
            val idxPkg: Int,
            val idxFee: Int,
            val idxDue: Int,
            val idxStatus: Int,
            val idxPass: Int,
            val idxExpiry: Int,
            val idxZone: Int,
            val idxBox: Int,
            val idxConnType: Int,
            val idxIp: Int,
            val idxMac: Int,
            val idxConnectionDate: Int,
            val idxAddress: Int,
            val rows: List<String>
        )

        private fun isScrollHeadCloneTable(tableHtml: String): Boolean {
            val openTagEnd = tableHtml.indexOf('>')
            if (openTagEnd < 0) return false
            val openTag = tableHtml.substring(0, openTagEnd)
            return openTag.contains("dataTables_scrollHead", ignoreCase = true)
        }

        private fun isSerialHeader(col: String): Boolean =
            col.matches(Regex("^(s\\.?l\\.?|s/l|sl\\s*no\\.?|serial|#|no\\.?)$"))

        private fun scoreHeaderForCandidate(col: String): Int = when {
            isSerialHeader(col) -> -1
            col.contains("id/ip") || col.contains("id / ip") || col.contains("pppoe") ||
                col == "username" || col == "user name" || col.contains("user id") ||
                col == "userid" || col.contains("login id") -> 100
            col.contains("user") && !col.contains("type") && !col.contains("status") -> 85
            col.contains("client id") || col.contains("customer id") ||
                col.contains("subscriber id") || col.contains("account id") -> 70
            col == "id" || col == "ip" || col == "ip address" -> 55
            col.contains("code") && !col.contains("zip") && !col.contains("postal") -> 20
            else -> -1
        }

        private fun scoreStatusHeader(col: String): Int = when {
            col == "m. status" || col == "m.status" || col == "m status" || col.contains("mikrotik status") -> 100
            col == "state" || col == "m. state" || col == "m.state" -> 85
            col.contains("status") && !col.contains("conn") && !col.contains("online") -> 70
            col.contains("status") || col.contains("state") -> 50
            else -> -1
        }

        private fun scoreExpiryHeader(col: String): Int = when {
            col == "r.days" || col == "r. days" || col == "r days" || col == "rdays" ||
                col.contains("rem. days") || col.contains("remaining day") -> 100
            col.contains("r.day") || col.contains("r day") -> 95
            col.contains("expir") || col.contains("valid") || col.contains("bill date") || col.contains("due date") -> 70
            else -> -1
        }

        fun formatExpiryFromRDays(
            rawText: String,
            nowMillis: Long = System.currentTimeMillis()
        ): String {
            val cleaned = rawText.trim()
            if (cleaned.isBlank() || cleaned.matches(Regex("^[-n/a]+$", RegexOption.IGNORE_CASE))) {
                return ""
            }
            if (cleaned.contains("expire", ignoreCase = true)) {
                return cleaned.take(40)
            }
            if (Regex("\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}|\\d{1,2}[-/]\\d{1,2}[-/]\\d{4}|\\d{1,2}[-\\s][A-Za-z]{3}[-\\s]\\d{4}").containsMatchIn(cleaned)) {
                return "Exp: $cleaned".take(40)
            }
            val rDaysMatch = Regex("^(-?\\d+)\\s*(?:days?|d)?$", RegexOption.IGNORE_CASE).find(cleaned)
                ?: Regex("(-?\\d+)\\s*(?:days?|d)\\b", RegexOption.IGNORE_CASE).find(cleaned)
            if (rDaysMatch != null) {
                val remDays = rDaysMatch.groupValues[1].toIntOrNull()
                if (remDays != null) {
                    val cal = java.util.Calendar.getInstance().apply {
                        timeInMillis = nowMillis
                        set(java.util.Calendar.HOUR_OF_DAY, 0)
                        set(java.util.Calendar.MINUTE, 0)
                        set(java.util.Calendar.SECOND, 0)
                        set(java.util.Calendar.MILLISECOND, 0)
                        add(java.util.Calendar.DAY_OF_YEAR, remDays)
                    }
                    val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
                    val dateIso = sdf.format(cal.time)
                    return when {
                        remDays < 0 -> "Expired (${kotlin.math.abs(remDays)}d) • Exp: $dateIso"
                        remDays == 0 -> "Today (0 Days) • Exp: $dateIso"
                        else -> "$remDays Days • Exp: $dateIso"
                    }.take(40)
                }
            }
            return if (cleaned.length >= 2) "Exp: $cleaned".take(40) else ""
        }

        private fun resolveConnectionStatus(rawStatus: String, dueAmount: Long, rDays: String = ""): ConnectionStatus {
            return SubscriberStatusClassifier.classifySubscriberAccountStatus(
                rawStatus = rawStatus,
                dueAmount = dueAmount,
                rDaysRaw = rDays
            ).first
        }

        private fun parseNumber(text: String): Long {
            val cleaned = text.replace(",", "")
            val match = NUMBER_REGEX.find(cleaned) ?: return 0L
            return match.value.toLongOrNull()?.coerceIn(0L, 1_000_000L) ?: 0L
        }

        private fun extractIpv4(text: String): String =
            Regex("\\b(\\d{1,3}(?:\\.\\d{1,3}){3})\\b").find(text)?.groupValues?.getOrNull(1).orEmpty()

        private fun extractMac(text: String): String =
            Regex("\\b([0-9A-Fa-f]{2}(?::|-)[0-9A-Fa-f]{2}(?::|-)[0-9A-Fa-f]{2}(?::|-)[0-9A-Fa-f]{2}(?::|-)[0-9A-Fa-f]{2}(?::|-)[0-9A-Fa-f]{2})\\b")
                .find(text)?.groupValues?.getOrNull(1)?.uppercase(Locale.US).orEmpty()

        private fun extractTopLevelTables(html: String): List<String> {
            val tables = mutableListOf<String>()
            val openPattern = Regex("(?is)<table\\b[^>]*>")
            val closePattern = Regex("(?is)</table>")
            var index = 0
            while (index < html.length) {
                val openMatch = openPattern.find(html, index) ?: break
                var depth = 1
                var cursor = openMatch.range.last + 1
                while (depth > 0 && cursor < html.length) {
                    val nextOpen = openPattern.find(html, cursor)
                    val nextClose = closePattern.find(html, cursor) ?: break
                    if (nextOpen != null && nextOpen.range.first < nextClose.range.first) {
                        depth++
                        cursor = nextOpen.range.last + 1
                    } else {
                        depth--
                        cursor = nextClose.range.last + 1
                    }
                }
                if (depth == 0) {
                    tables += html.substring(openMatch.range.first, cursor)
                    index = cursor
                } else {
                    break
                }
            }
            return tables
        }

        private fun extractHeaderCells(tableHtml: String): List<String> {
            val withoutInnerTables = stripInnerTables(tableHtml)
            val theadMatch = THEAD_REGEX.find(withoutInnerTables)
            val headerSource = theadMatch?.groupValues?.getOrNull(1)
                ?: Regex("(?is)<tr\\b[^>]*>(.*?)</tr>").find(withoutInnerTables)?.groupValues?.getOrNull(1).orEmpty()
            if (headerSource.isBlank()) return emptyList()
            val thCells = Regex("(?is)<th\\b[^>]*>(.*?)</th>").findAll(headerSource)
                .map { cleanHtmlText(it.groupValues[1]) }
                .toList()
            if (thCells.isNotEmpty()) return thCells
            return emptyList()
        }

        private fun extractBodyRows(tableHtml: String): List<String> {
            val withoutInnerTables = stripInnerTables(tableHtml)
            val withoutTfoot = TFOOT_REGEX.replace(withoutInnerTables, " ")
            val tbodyMatches = TBODY_REGEX.findAll(withoutTfoot).toList()
            val rowSource = if (tbodyMatches.isNotEmpty()) {
                tbodyMatches.joinToString("\n") { it.groupValues[1] }
            } else {
                THEAD_REGEX.replace(withoutTfoot, " ")
            }
            return Regex("(?is)<tr\\b[^>]*>(.*?)</tr>").findAll(rowSource)
                .map { it.groupValues[1] }
                .filter { rowInner ->
                    // Skip header rows containing <th> when table had no <thead>/<tbody>
                    rowInner.contains("<td", ignoreCase = true)
                }
                .toList()
        }

        private fun extractDirectCells(rowInnerHtml: String): List<CellValue> {
            return CELL_REGEX.findAll(rowInnerHtml).map { match ->
                val rawInner = match.groupValues[3]
                val inputVal = ATTR_VALUE_REGEX.find(rawInner)?.groupValues?.getOrNull(1).orEmpty()
                val (statusClue, isToggle) = extractStatusClueWithToggleFlag(rawInner)
                CellValue(
                    text = cleanHtmlText(rawInner),
                    inputValue = decodeHtmlEntities(inputVal).trim(),
                    statusClue = statusClue,
                    isToggleControl = isToggle
                )
            }.toList()
        }

        private fun extractStatusClueWithToggleFlag(rawInner: String): Pair<String, Boolean> {
            val lower = rawInner.lowercase(Locale.US)
            val checkboxTag = Regex("(?is)<input\\b[^>]*type\\s*=\\s*[\"']?(?:checkbox|radio)[\"']?[^>]*>").find(rawInner)?.value
            val hasToggleClasses = lower.contains("toggle") ||
                lower.contains("bootstrap-switch") ||
                lower.contains("switchery") ||
                lower.contains("role=\"switch\"") ||
                lower.contains("role='switch'") ||
                lower.contains("fa-toggle") ||
                lower.contains("switch-handle") ||
                lower.contains("knob")

            val knobLeftZero = Regex(
                "(?is)style\\s*=\\s*[\"'][^\"']*(?:left\\s*:\\s*0(?:px|%|em|rem)?(?:\\s|;|$)|translatex\\(\\s*0(?:px)?\\s*\\)|translate3d\\(\\s*0(?:px)?)"
            ).containsMatchIn(lower)

            val hasToggleOffClass = Regex(
                "class\\s*=\\s*[\"'][^\"']*(?:(?:^|\\s)toggle\\s+[^\"']*?(?:\\s)off(?:\\s|$)|(?:^|\\s)off\\s+[^\"']*?(?:\\s)toggle(?:\\s|$)|(?:^|\\s)(?:bootstrap-switch-off|switch-off|btn-off|fa-toggle-off)(?:\\s|$))[^\"']*[\"']"
            ).containsMatchIn(lower)

            val isToggleOff = hasToggleOffClass ||
                lower.contains("aria-checked=\"false\"") ||
                lower.contains("aria-checked='false'") ||
                lower.contains("aria-pressed=\"false\"") ||
                lower.contains("aria-pressed='false'") ||
                (checkboxTag != null && !checkboxTag.contains("checked", ignoreCase = true)) ||
                (hasToggleClasses && knobLeftZero)

            if (isToggleOff) {
                return "Suspended" to true
            }

            val isToggleOn = lower.contains("bootstrap-switch-on") ||
                lower.contains("switch-on") ||
                lower.contains("fa-toggle-on") ||
                lower.contains("aria-checked=\"true\"") ||
                lower.contains("aria-checked='true'") ||
                lower.contains("aria-pressed=\"true\"") ||
                lower.contains("aria-pressed='true'") ||
                (checkboxTag != null && checkboxTag.contains("checked", ignoreCase = true)) ||
                (lower.contains("class=\"") && Regex("class\\s*=\\s*[\"'][^\"']*\\btoggle\\b[^\"']*[\"']").containsMatchIn(lower) && !lower.contains(" off"))

            val attrMatch = Regex(
                "(?is)(?:data-status|title|data-original-title|aria-label)\\s*=\\s*[\"']([^\"']+)[\"']"
            ).find(rawInner)?.groupValues?.getOrNull(1).orEmpty().trim()
            if (attrMatch.isNotBlank()) return decodeHtmlEntities(attrMatch) to (hasToggleClasses || checkboxTag != null)

            if (isToggleOn) {
                return "Active" to true
            }

            return when {
                lower.contains("inactive") || lower.contains("suspend") || lower.contains("disable") ||
                    lower.contains("badge-danger") || lower.contains("label-danger") ||
                    lower.contains("text-danger") || lower.contains("btn-danger") ||
                    lower.contains("fa-times") || lower.contains("fa-ban") -> "Suspended" to (hasToggleClasses || checkboxTag != null)
                lower.contains("badge-success") || lower.contains("label-success") ||
                    lower.contains("text-success") || lower.contains("fa-check") -> "Active" to (hasToggleClasses || checkboxTag != null)
                else -> "" to (hasToggleClasses || checkboxTag != null)
            }
        }

        private fun detectAjaxMethodNearIndex(rawHtml: String, matchStart: Int, matchText: String): String {
            val from = (matchStart - 260).coerceAtLeast(0)
            val to = (matchStart + matchText.length + 260).coerceAtMost(rawHtml.length)
            val window = rawHtml.substring(from, to)
            return if (Regex("(?i)[\"']?(?:type|method|sServerMethod)[\"']?\\s*:\\s*[\"']POST[\"']").containsMatchIn(window) ||
                Regex("(?i)\\$\\.post\\s*\\(").containsMatchIn(matchText)
            ) {
                "POST"
            } else {
                "GET"
            }
        }

        internal fun extractDataTableAjaxRequests(
            rawHtml: String,
            baseUrl: String,
            isMonitoring: Boolean = false
        ): List<DataTableAjaxSpec> {
            val base = runCatching { URL(baseUrl) }.getOrNull() ?: return emptyList()
            val byUrl = linkedMapOf<String, DataTableAjaxSpec>()
            val ajaxPatterns = listOf(
                Regex("(?is)[\"']?(?:ajax|url|sAjaxSource)[\"']?\\s*:\\s*[\"']([^\"']*(?:macresellerclient|macresellermonitoring|getclient|loadclient|clientlist|getlegacyclients|getactive|getonline|loadmonitoring|getmonitoring|ajax[a-z0-9_-]*|client/index|client/list)[^\"']*)[\"']"),
                Regex("(?is)[\"']sAjaxSource[\"']\\s*:\\s*[\"']([^\"']+)[\"']"),
                Regex("(?is)[\"']?ajax[\"']?\\s*:\\s*\\{[^}]{0,400}?[\"']?url[\"']?\\s*:\\s*[\"']([^\"']+)[\"']"),
                Regex("(?is)\\$\\.post\\(\\s*[\"']([^\"']+)[\"']")
            )
            ajaxPatterns.forEach { regex ->
                regex.findAll(rawHtml).forEach { match ->
                    val rawPath = match.groupValues.getOrNull(1).orEmpty().trim().replace("&amp;", "&", ignoreCase = true)
                    if (rawPath.isBlank() || rawPath.startsWith("#")) return@forEach
                    val resolved = runCatching { URL(base, rawPath) }.getOrNull() ?: return@forEach
                    if (!resolved.protocol.equals("https", ignoreCase = true)) return@forEach
                    if (!resolved.host.equals(base.host, ignoreCase = true)) return@forEach
                    val safe = if (isMonitoring) {
                        isSafeReadOnlyMonitoringPath(resolved.path)
                    } else {
                        isSafeReadOnlyClientPath(resolved.path)
                    }
                    if (!safe) return@forEach
                    val finalUrl = resolved.toString()
                    val method = detectAjaxMethodNearIndex(rawHtml, match.range.first, match.value)
                    val existing = byUrl[finalUrl]
                    if (existing == null || method == "POST") {
                        byUrl[finalUrl] = DataTableAjaxSpec(url = finalUrl, method = method)
                    }
                }
            }
            return byUrl.values.take(3)
        }

        internal fun extractDataTableAjaxUrls(
            rawHtml: String,
            baseUrl: String,
            isMonitoring: Boolean = false
        ): List<String> = extractDataTableAjaxRequests(rawHtml, baseUrl, isMonitoring).map { it.url }

        private fun stripInnerTables(tableHtml: String): String {
            val firstTagEnd = tableHtml.indexOf('>')
            if (firstTagEnd < 0) return tableHtml
            val innerStart = firstTagEnd + 1
            val lastClose = tableHtml.lastIndexOf("</table>", ignoreCase = true)
            if (lastClose <= innerStart) return tableHtml
            val inner = tableHtml.substring(innerStart, lastClose)
            val nested = extractTopLevelTables(inner)
            if (nested.isEmpty()) return tableHtml
            var stripped = inner
            nested.forEach { child ->
                stripped = stripped.replace(child, " ")
            }
            return stripped
        }

        private fun cleanHtmlText(fragment: String): String {
            val withBreaks = fragment
                .replace(Regex("(?is)<br\\s*/?>|</p>|</div>|</li>"), "\n")
            val withoutTags = TAG_REGEX.replace(withBreaks, " ")
            return decodeHtmlEntities(withoutTags)
                .replace(Regex("[ \\t\\r]+"), " ")
                .replace(Regex("\\s*\\n\\s*"), "\n")
                .trim()
        }

        private fun decodeHtmlEntities(text: String): String {
            var res = text
                .replace("&nbsp;", " ", ignoreCase = true)
                .replace("&amp;", "&", ignoreCase = true)
                .replace("&lt;", "<", ignoreCase = true)
                .replace("&gt;", ">", ignoreCase = true)
                .replace("&quot;", "\"", ignoreCase = true)
                .replace("&#39;", "'", ignoreCase = true)
                .replace("&apos;", "'", ignoreCase = true)
            res = Regex("&#(\\d+);").replace(res) { m ->
                val code = m.groupValues[1].toIntOrNull()
                if (code != null && code in 32..65535) code.toChar().toString() else " "
            }
            res = Regex("&#x([0-9a-fA-F]+);").replace(res) { m ->
                val code = m.groupValues[1].toIntOrNull(16)
                if (code != null && code in 32..65535) code.toChar().toString() else " "
            }
            return res
        }

        internal fun extractPaginationUrls(
            html: String,
            baseUrl: String,
            isMonitoring: Boolean = false
        ): List<String> {
            val base = runCatching { URL(baseUrl) }.getOrNull() ?: return emptyList()
            val urls = linkedSetOf<String>()
            HREF_REGEX.findAll(html).forEach { match ->
                val attrsBefore = match.groupValues[1]
                val rawHref = match.groupValues[2].trim().replace("&amp;", "&", ignoreCase = true)
                val attrsAfter = match.groupValues[3]
                val attrsLower = "$attrsBefore $attrsAfter".lowercase(Locale.US)
                val hrefLower = rawHref.lowercase(Locale.US)

                if (rawHref.isBlank() ||
                    hrefLower.startsWith("#") ||
                    hrefLower.startsWith("javascript:") ||
                    hrefLower.startsWith("mailto:") ||
                    hrefLower.startsWith("tel:")
                ) {
                    return@forEach
                }

                val isPaginationLink = attrsLower.contains("page") ||
                    attrsLower.contains("pagination") ||
                    attrsLower.contains("paginate") ||
                    attrsLower.contains("next") ||
                    hrefLower.contains("page=") ||
                    hrefLower.contains("pagenum=") ||
                    hrefLower.contains("pageno=") ||
                    hrefLower.contains("p=") ||
                    hrefLower.contains("/page/") ||
                    hrefLower.contains("offset=") ||
                    hrefLower.contains("start=")
                if (!isPaginationLink) return@forEach

                val resolved = runCatching { URL(base, rawHref) }.getOrNull() ?: return@forEach
                if (!resolved.protocol.equals("https", ignoreCase = true)) return@forEach
                if (!resolved.host.equals(base.host, ignoreCase = true)) return@forEach

                val safe = if (isMonitoring) {
                    isSafeReadOnlyMonitoringPath(resolved.path)
                } else {
                    isSafeReadOnlyClientPath(resolved.path)
                }
                if (!safe) return@forEach
                urls += resolved.toString()
            }
            return urls.take(MAX_PAGINATION_PAGES)
        }

        data class ParsedMonitoringPage(
            val entries: List<ActiveMonitoringEntry> = emptyList(),
            val paginationUrls: List<String> = emptyList(),
            val isLoginPage: Boolean = false
        )

        private fun scoreMonitoringStatusHeader(col: String): Int = when {
            col == "status" || col == "online status" || col == "conn status" ||
                col == "conn. status" || col == "connection status" || col == "connect status" ||
                col == "live status" || col == "monitoring status" -> 100
            col == "connection" || col == "online" || col == "connected" ||
                col.contains("online") || col.contains("connect") -> 85
            col.contains("status") && !col.contains("m. status") && !col.contains("m.status") -> 70
            col.contains("status") || col == "state" -> 50
            else -> -1
        }

        private fun resolveMonitoringConnectedState(
            rawStatus: String,
            @Suppress("UNUSED_PARAMETER") hasStatusColumn: Boolean,
            @Suppress("UNUSED_PARAMETER") liveIp: String,
            @Suppress("UNUSED_PARAMETER") uptime: String
        ): Boolean {
            return com.example.admin.PppoeDashboardViewModel.classifyMonitoringStatus(rawStatus) ==
                com.example.admin.PppoeDashboardViewModel.MonitoringClassification.ONLINE
        }

        @JvmOverloads
        fun parseMonitoringJson(
            rawJson: String,
            fallbackHeaders: List<String> = emptyList()
        ): List<ActiveMonitoringEntry> = parseMonitoringJsonPage(rawJson, fallbackHeaders).entries

        internal fun parseMonitoringJsonPage(
            rawJson: String,
            fallbackHeaders: List<String> = emptyList()
        ): MonitoringJsonParseOutcome {
            val trimmed = rawJson.trim()
            val rootObj = if (trimmed.startsWith("{")) runCatching { JSONObject(trimmed) }.getOrNull() else null
            val arr = when {
                trimmed.startsWith("[") -> runCatching { JSONArray(trimmed) }.getOrNull()
                rootObj != null -> {
                    rootObj.optJSONArray("data")
                        ?: rootObj.optJSONArray("aaData")
                        ?: rootObj.optJSONArray("rows")
                        ?: rootObj.optJSONArray("activeUsers")
                        ?: rootObj.optJSONArray("entries")
                        ?: rootObj.optJSONArray("monitoring")
                        ?: rootObj.optJSONArray("active")
                }
                else -> null
            } ?: return MonitoringJsonParseOutcome(expectedTotalEntries = extractExpectedTotalFromJson(rootObj))

            val expectedTotal = extractExpectedTotalFromJson(rootObj)
            val resolvedHeaders = extractJsonColumnHeaders(rootObj, fallbackHeaders)
            val results = linkedMapOf<String, ActiveMonitoringEntry>()
            var rowsParsed = 0

            val firstArrRow = (0 until arr.length()).firstNotNullOfOrNull { idx -> arr.optJSONArray(idx) }
            if (firstArrRow != null) {
                if (resolvedHeaders.isEmpty()) {
                    return MonitoringJsonParseOutcome(expectedTotalEntries = expectedTotal)
                }
                val idxId = findNormalizedHeaderIndex(
                    resolvedHeaders,
                    listOf("userid", "useridip", "usernameip", "useridandip", "pppoeid", "pppoeusername", "username", "user", "idip", "clientcode", "clientname", "name")
                )
                if (idxId < 0) {
                    return MonitoringJsonParseOutcome(expectedTotalEntries = expectedTotal)
                }
                val idxName = findNormalizedHeaderIndex(resolvedHeaders, listOf("customername", "clientname", "fullname", "name", "customer", "client"))
                val idxPkg = findNormalizedHeaderIndex(resolvedHeaders, listOf("package", "packagename", "plan", "profile", "bandwidth"))
                val idxStatus = findNormalizedHeaderIndex(resolvedHeaders, listOf("monitoringstatus", "connectionstatus", "onlinestatus", "connstatus", "livestatus", "status", "state"))
                val idxLiveIp = findNormalizedHeaderIndex(resolvedHeaders, listOf("liveip", "ipaddress", "ip", "address", "framedip"))
                val idxUptime = findNormalizedHeaderIndex(resolvedHeaders, listOf("uptime", "session", "duration", "onlinetime"))
                val idxCaller = findNormalizedHeaderIndex(resolvedHeaders, listOf("callerid", "calleridmac", "mac", "macaddress"))
                val idxRx = findNormalizedHeaderIndex(resolvedHeaders, listOf("rxrate", "rxspeed", "rx", "download", "down"))
                val idxTx = findNormalizedHeaderIndex(resolvedHeaders, listOf("txrate", "txspeed", "tx", "upload", "up"))
                val idxTraffic = findNormalizedHeaderIndex(resolvedHeaders, listOf("traffic", "throughput", "speed"))
                val idxRxTotal = findNormalizedHeaderIndex(resolvedHeaders, listOf("rxtotal", "totalrx", "usedrx"))
                val idxTxTotal = findNormalizedHeaderIndex(resolvedHeaders, listOf("txtotal", "totaltx", "usedtx"))
                val idxNas = findNormalizedHeaderIndex(resolvedHeaders, listOf("nasinterface", "nas", "router", "mikrotik", "interface", "server"))
                val idxPing = findNormalizedHeaderIndex(resolvedHeaders, listOf("pingdetails", "pingsummary", "ping", "latency", "rtt"))

                for (i in 0 until arr.length()) {
                    val rowArr = arr.optJSONArray(i) ?: continue
                    rowsParsed++
                    fun cellAt(colIdx: Int): String =
                        if (colIdx in 0 until rowArr.length()) cleanHtmlText(rowArr.optString(colIdx)) else ""
                    val rawId = cellAt(idxId)
                    val subscriberId = MainPanelDomBridge.extractCleanIdIpToken(rawId)
                    val key = MainPanelDomBridge.normalizeSubscriberKey(subscriberId)
                    if (subscriberId.length < 2 || key.length < 2 || MainPanelDomBridge.isJunkSubscriberIdentifier(subscriberId)) {
                        continue
                    }
                    val liveIp = cellAt(idxLiveIp).let { extractIpv4(it).ifBlank { it } }
                        .ifBlank { extractIpv4(rawId) }
                    val uptime = cellAt(idxUptime).take(48)
                    val monStatusRaw = cellAt(idxStatus).trim()
                    val isConnected = resolveMonitoringConnectedState(monStatusRaw, idxStatus >= 0, liveIp, uptime)
                    val mac = cellAt(idxCaller).let { extractMac(it).ifBlank { it } }
                    var rxRate = cellAt(idxRx)
                    var txRate = cellAt(idxTx)
                    if (idxTraffic >= 0 && (rxRate.isBlank() || txRate.isBlank())) {
                        val (cRx, cTx) = splitCombinedTraffic(cellAt(idxTraffic))
                        if (rxRate.isBlank()) rxRate = cRx
                        if (txRate.isBlank()) txRate = cTx
                    }
                    if (!results.containsKey(key)) {
                        results[key] = ActiveMonitoringEntry(
                            subscriberId = subscriberId.take(40),
                            customerName = cellAt(idxName).take(80),
                            packageName = cellAt(idxPkg).take(60),
                            liveIp = liveIp.take(64),
                            uptime = uptime,
                            callerIdMac = mac.take(32),
                            rxRate = rxRate.take(32),
                            txRate = txRate.take(32),
                            rxTotal = cellAt(idxRxTotal).take(32),
                            txTotal = cellAt(idxTxTotal).take(32),
                            nasInterface = cellAt(idxNas).take(40),
                            isConnected = isConnected,
                            monitoringStatus = monStatusRaw.take(32),
                            pingDetails = cellAt(idxPing).take(120)
                        )
                    }
                }
                return MonitoringJsonParseOutcome(
                    entries = results.values.toList(),
                    rowsParsed = rowsParsed,
                    expectedTotalEntries = expectedTotal
                )
            }

            fun pickMonObjText(obj: JSONObject, vararg keys: String): String {
                for (k in keys) {
                    if (obj.has(k) && !obj.isNull(k)) {
                        val cleaned = cleanHtmlText(obj.optString(k))
                        if (cleaned.isNotBlank()) return cleaned
                    }
                }
                return ""
            }

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                rowsParsed++
                val rawId = pickMonObjText(
                    obj,
                    "subscriberId", "pppoeUsername", "username", "userName", "UserName", "ClientID", "idIp"
                )
                val subscriberId = MainPanelDomBridge.extractCleanIdIpToken(rawId)
                val key = MainPanelDomBridge.normalizeSubscriberKey(subscriberId)
                if (subscriberId.length < 2 || key.length < 2 || MainPanelDomBridge.isJunkSubscriberIdentifier(subscriberId)) {
                    continue
                }
                val liveIp = pickMonObjText(obj, "liveIp", "ipAddress", "address", "ip")
                    .let { extractIpv4(it).ifBlank { it } }
                val uptime = pickMonObjText(obj, "uptime").take(48)
                val monStatusRaw = pickMonObjText(obj, "monitoringStatus", "status", "Status").trim()
                val isConnected = resolveMonitoringConnectedState(
                    rawStatus = monStatusRaw,
                    hasStatusColumn = obj.has("status") || obj.has("Status") || obj.has("monitoringStatus"),
                    liveIp = liveIp,
                    uptime = uptime
                )
                val mac = pickMonObjText(obj, "callerIdMac", "callerId", "mac")
                    .let { extractMac(it).ifBlank { it } }

                val pingDetails = pickMonObjText(obj, "pingDetails", "pingSummary", "ping", "latency", "rtt").take(120)
                val rxRateRaw = pickMonObjText(obj, "rxRate", "rxSpeed", "rx")
                val txRateRaw = pickMonObjText(obj, "txRate", "txSpeed", "tx")

                if (!results.containsKey(key)) {
                    results[key] = ActiveMonitoringEntry(
                        subscriberId = subscriberId.take(40),
                        customerName = pickMonObjText(obj, "customerName", "name").take(80),
                        packageName = pickMonObjText(obj, "packageName", "package").take(60),
                        liveIp = liveIp.take(64),
                        uptime = uptime,
                        callerIdMac = mac.take(32),
                        rxRate = rxRateRaw.take(32),
                        txRate = txRateRaw.take(32),
                        rxTotal = pickMonObjText(obj, "rxTotal").take(32),
                        txTotal = pickMonObjText(obj, "txTotal").take(32),
                        nasInterface = pickMonObjText(obj, "nasInterface", "interface").take(40),
                        isConnected = isConnected,
                        monitoringStatus = monStatusRaw.take(32),
                        pingDetails = pingDetails
                    )
                }
            }
            return MonitoringJsonParseOutcome(
                entries = results.values.toList(),
                rowsParsed = rowsParsed,
                expectedTotalEntries = expectedTotal
            )
        }

        private fun splitCombinedTraffic(rawTraffic: String): Pair<String, String> {
            val cleaned = rawTraffic.trim()
            if (cleaned.isBlank()) return "" to ""
            val parts = cleaned.split(Regex("\\s*[\\/|]\\s*|\\n+")).filter { it.isNotBlank() }
            if (parts.size >= 2) {
                val stripPrefix = Regex("^(?:rx|tx|down(?:load)?|up(?:load)?|↓|↑)\\s*:?\\s*", RegexOption.IGNORE_CASE)
                val rx = parts[0].replace(stripPrefix, "").trim().take(32)
                val tx = parts[1].replace(stripPrefix, "").trim().take(32)
                return rx to tx
            }
            return cleaned.take(32) to ""
        }

        fun parseMonitoringHtml(
            html: String,
            baseUrl: String = UrlPolicy.ACTIVE_MONITORING_URL
        ): ParsedMonitoringPage {
            if (html.isBlank()) return ParsedMonitoringPage()
            val cleanedHtml = SCRIPT_STYLE_COMMENT_REGEX.replace(html, " ")
            if (PASSWORD_INPUT_REGEX.containsMatchIn(cleanedHtml)) {
                return ParsedMonitoringPage(isLoginPage = true)
            }
            val tableBlocks = extractTopLevelTables(cleanedHtml)
            val entriesByKey = linkedMapOf<String, ActiveMonitoringEntry>()

            for (tableHtml in tableBlocks) {
                if (isScrollHeadCloneTable(tableHtml)) continue
                val headerCells = extractHeaderCells(tableHtml)
                if (headerCells.size < 2) continue
                val headers = headerCells.map { it.lowercase(Locale.US) }

                val idxId = MainPanelDomBridge.selectIdColumnIndex(headers)
                var idxName = -1
                var idxPkg = -1
                var idxStatus = -1
                var bestStatusScore = -1
                var idxLiveIp = -1
                var idxUptime = -1
                var idxCaller = -1
                var idxRx = -1
                var idxTx = -1
                var idxTraffic = -1
                var idxRxTotal = -1
                var idxTxTotal = -1
                var idxPing = -1
                var idxNas = -1

                headers.forEachIndexed { j, hCol ->
                    if (j == idxId || isSerialHeader(hCol)) return@forEachIndexed
                    if (idxName < 0 && (hCol.contains("name") || hCol == "customer" || hCol == "client" || hCol.contains("subscriber"))) idxName = j
                    if (idxPkg < 0 && (hCol.contains("package") || hCol.contains("plan") || hCol.contains("profile") || hCol.contains("bandwidth"))) idxPkg = j
                    val stScore = scoreMonitoringStatusHeader(hCol)
                    if (stScore > bestStatusScore) {
                        bestStatusScore = stScore
                        idxStatus = j
                    }
                    if (idxLiveIp < 0 && (hCol.contains("address") || hCol == "ip" || hCol.contains("ip address") || hCol.contains("live ip") || hCol.contains("framed"))) idxLiveIp = j
                    if (idxUptime < 0 && (hCol.contains("uptime") || hCol.contains("session") || hCol.contains("duration") || hCol.contains("online time"))) idxUptime = j
                    if (idxCaller < 0 && (hCol.contains("caller") || hCol.contains("mac"))) idxCaller = j
                    if (idxRxTotal < 0 && (hCol.contains("total rx") || hCol.contains("rx byte") || hCol.contains("download mb") || hCol.contains("download gb") || hCol.contains("used rx"))) {
                        idxRxTotal = j
                    } else if (idxRx < 0 && (hCol.contains("rx") || hCol.contains("download") || hCol == "down")) {
                        idxRx = j
                    }
                    if (idxTxTotal < 0 && (hCol.contains("total tx") || hCol.contains("tx byte") || hCol.contains("upload mb") || hCol.contains("upload gb") || hCol.contains("used tx"))) {
                        idxTxTotal = j
                    } else if (idxTx < 0 && (hCol.contains("tx") || hCol.contains("upload") || hCol == "up")) {
                        idxTx = j
                    }
                    if (idxTraffic < 0 && (hCol.contains("traffic") || hCol.contains("throughput") || hCol == "speed")) idxTraffic = j
                    if (idxPing < 0 && (hCol.contains("ping") || hCol.contains("latency") || hCol.contains("rtt"))) idxPing = j
                    if (idxNas < 0 && (hCol.contains("nas") || hCol.contains("router") || hCol.contains("mikrotik") || hCol.contains("iface") || hCol.contains("interface") || hCol.contains("server"))) idxNas = j
                }

                if (idxId < 0 && idxName < 0) continue
                val rows = extractBodyRows(tableHtml)
                for (rowHtml in rows) {
                    val cells = extractDirectCells(rowHtml)
                    if (cells.size < 2) continue
                    val rowTextSummary = cells.joinToString(" ") { it.text }.trim()
                    if (TRAILING_SUMMARY_PREFIX.containsMatchIn(rowTextSummary)) continue

                    val idIndex = if (idxId >= 0) idxId else idxName
                    val idCell = cells.getOrNull(idIndex) ?: continue
                    val subscriberId = MainPanelDomBridge.extractCleanIdIpToken(idCell.text)
                    val key = MainPanelDomBridge.normalizeSubscriberKey(subscriberId)
                    if (subscriberId.length < 2 || key.length < 2 || MainPanelDomBridge.isJunkSubscriberIdentifier(subscriberId)) {
                        continue
                    }

                    val liveIp = cells.getOrNull(idxLiveIp)?.text.orEmpty()
                        .let { extractIpv4(it).ifBlank { it } }
                        .ifBlank { extractIpv4(idCell.text) }
                    val uptimeText = cells.getOrNull(idxUptime)?.text.orEmpty().trim().take(48)
                    val statusCell = cells.getOrNull(idxStatus)
                    val statusText = statusCell?.text.orEmpty()
                        .ifBlank { statusCell?.statusClue.orEmpty() }
                        .trim()
                    val isConnected = resolveMonitoringConnectedState(
                        rawStatus = statusText.ifBlank { statusCell?.statusClue.orEmpty() },
                        hasStatusColumn = idxStatus >= 0,
                        liveIp = liveIp,
                        uptime = uptimeText
                    )

                    val callerMac = cells.getOrNull(idxCaller)?.text.orEmpty()
                        .let { extractMac(it).ifBlank { it } }
                    val custName = cells.getOrNull(idxName)?.text.orEmpty().trim()
                    var rxRateText = cells.getOrNull(idxRx)?.text.orEmpty().trim()
                    var txRateText = cells.getOrNull(idxTx)?.text.orEmpty().trim()
                    if (idxTraffic >= 0 && (rxRateText.isBlank() || txRateText.isBlank())) {
                        val (combRx, combTx) = splitCombinedTraffic(cells.getOrNull(idxTraffic)?.text.orEmpty())
                        if (rxRateText.isBlank()) rxRateText = combRx
                        if (txRateText.isBlank()) txRateText = combTx
                    }
                    val pingText = cells.getOrNull(idxPing)?.text.orEmpty().trim().take(120)

                    if (!entriesByKey.containsKey(key)) {
                        entriesByKey[key] = ActiveMonitoringEntry(
                            subscriberId = subscriberId.take(40),
                            customerName = if (!MainPanelDomBridge.isJunkSubscriberIdentifier(custName)) custName.take(80) else "",
                            packageName = cells.getOrNull(idxPkg)?.text.orEmpty().take(60),
                            liveIp = liveIp.take(64),
                            uptime = uptimeText,
                            callerIdMac = callerMac.take(32),
                            rxRate = rxRateText.take(32),
                            txRate = txRateText.take(32),
                            rxTotal = cells.getOrNull(idxRxTotal)?.text.orEmpty().trim().take(32),
                            txTotal = cells.getOrNull(idxTxTotal)?.text.orEmpty().trim().take(32),
                            nasInterface = cells.getOrNull(idxNas)?.text.orEmpty().take(40),
                            isConnected = isConnected,
                            monitoringStatus = statusText.take(32),
                            pingDetails = pingText
                        )
                    }
                }
            }

            return ParsedMonitoringPage(
                entries = entriesByKey.values.toList(),
                paginationUrls = extractPaginationUrls(cleanedHtml, baseUrl, isMonitoring = true),
                isLoginPage = false
            )
        }
    }
}
