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
import java.util.Locale

data class ParsedClientListPage(
    val subscribers: List<ExtractedMainPanelSubscriber> = emptyList(),
    val paginationUrls: List<String> = emptyList(),
    val isLoginPage: Boolean = false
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
    private val monitoringEndpointUrl: String = ""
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
        monitoringEndpointUrl = UrlPolicy.ACTIVE_MONITORING_URL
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
            val rejectionReason = resolveIncompleteEndpointSnapshotReason(
                isComplete = fetchOutcome.isComplete,
                completenessReason = fetchOutcome.completenessReason,
                subscriberCount = fetchOutcome.subscribers.size
            )
            if (rejectionReason != null) {
                // Never pass a partial page set to the cache-replacement path below.
                // The caller treats an empty result as failure and preserves the prior snapshot.
                return EndpointFetchResult(errorMessage = rejectionReason)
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

    private suspend fun fetchAllPagesFromEndpoint(endpointUrl: String): EndpointFetchSummary {
        val visited = linkedSetOf<String>()
        val discovered = linkedSetOf<String>()
        val queue = ArrayDeque<String>()
        discovered.add(endpointUrl)
        queue.add(endpointUrl)

        val combinedByKey = linkedMapOf<String, ExtractedMainPanelSubscriber>()
        var anyLoginDetected = false
        var anyRedirectLoop = false
        var anyPageError = false
        var sessionExpiredMidPagination = false
        var truncatedAtPageLimit = false
        var lastError: String? = null
        var pagesFetched = 0
        var rowsParsed = 0

        while (queue.isNotEmpty()) {
            if (pagesFetched >= MAX_PAGINATION_PAGES) {
                truncatedAtPageLimit = true
                lastError = lastError ?: "Client list pagination truncated at $MAX_PAGINATION_PAGES pages."
                break
            }
            val targetUrl = queue.removeFirst()
            if (!visited.add(targetUrl)) continue
            if (!UrlPolicy.isAllowedHttpsUrl(targetUrl)) continue
            val host = runCatching { Uri.parse(targetUrl).host.orEmpty() }.getOrDefault("")
            if (!UrlPolicy.isTrustedHost(host)) continue

            val cookies = runCatching { cookieProvider(targetUrl) }.getOrNull()
            val outcome = htmlFetcher(targetUrl, cookies)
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
                lastError = "HTTP ${outcome.statusCode} while fetching $targetUrl"
                continue
            }

            val trimmed = outcome.body.trimStart()
            if (outcome.contentType.contains("json", ignoreCase = true) ||
                trimmed.startsWith("[") ||
                trimmed.startsWith("{")
            ) {
                val jsonRows = parseClientListJson(outcome.body)
                rowsParsed += jsonRows.size
                jsonRows.forEach { row ->
                    val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                    if (key.length >= 2 && !combinedByKey.containsKey(key)) {
                        combinedByKey[key] = row
                    }
                }
                continue
            }

            val parsedPage = parseClientListHtml(outcome.body, outcome.finalUrl.ifBlank { targetUrl })
            if (parsedPage.isLoginPage) {
                anyLoginDetected = true
                if (combinedByKey.isNotEmpty()) {
                    sessionExpiredMidPagination = true
                }
                break
            }
            rowsParsed += parsedPage.subscribers.size
            parsedPage.subscribers.forEach { row ->
                val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                if (key.length >= 2 && !combinedByKey.containsKey(key)) {
                    combinedByKey[key] = row
                }
            }
            if (parsedPage.subscribers.isEmpty()) {
                extractDataTableAjaxUrls(outcome.body, outcome.finalUrl.ifBlank { targetUrl }).forEach { ajaxUrl ->
                    if (ajaxUrl !in visited && discovered.add(ajaxUrl)) {
                        queue.add(ajaxUrl)
                    }
                }
            }
            parsedPage.paginationUrls.forEach { nextUrl ->
                if (nextUrl !in visited && discovered.add(nextUrl)) {
                    queue.add(nextUrl)
                }
            }
        }

        val completenessReason = when {
            sessionExpiredMidPagination -> "SESSION_EXPIRED_MID_PAGINATION"
            anyLoginDetected && combinedByKey.isEmpty() -> "PANEL_LOGIN_REQUIRED"
            truncatedAtPageLimit -> "CLIENT_PAGINATION_TRUNCATED"
            anyPageError -> "CLIENT_PAGE_FETCH_ERROR"
            combinedByKey.isEmpty() -> "EMPTY_CLIENT_LIST"
            else -> "COMPLETE"
        }
        val isComplete = completenessReason == "COMPLETE"

        return EndpointFetchSummary(
            subscribers = combinedByKey.values.toList(),
            needsPanelLogin = anyLoginDetected && combinedByKey.isEmpty(),
            hitRedirectLoop = anyRedirectLoop && combinedByKey.isEmpty(),
            errorMessage = lastError,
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
        val queue = ArrayDeque<String>()
        queue.add(targetUrl)
        val combinedByKey = linkedMapOf<String, ActiveMonitoringEntry>()
        var pages = 0

        while (queue.isNotEmpty() && pages < MAX_PAGINATION_PAGES) {
            val url = queue.removeFirst()
            if (!visited.add(url)) continue
            if (!UrlPolicy.isAllowedHttpsUrl(url)) continue
            val uHost = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
            if (!UrlPolicy.isTrustedHost(uHost)) continue

            val cookies = runCatching { cookieProvider(url) }.getOrNull()
            val outcome = htmlFetcher(url, cookies)
            pages++
            if (outcome.redirectedToLogin || outcome.errorMessage != null) continue
            if (outcome.statusCode !in 200..299 || outcome.body.isBlank()) continue

            val trimmed = outcome.body.trimStart()
            if (outcome.contentType.contains("json", ignoreCase = true) ||
                trimmed.startsWith("[") ||
                trimmed.startsWith("{")
            ) {
                parseMonitoringJson(outcome.body).forEach { entry ->
                    val key = MainPanelDomBridge.normalizeSubscriberKey(entry.subscriberId)
                    if (key.length >= 2 && !combinedByKey.containsKey(key)) {
                        combinedByKey[key] = entry
                    }
                }
                continue
            }

            val parsedMon = parseMonitoringHtml(outcome.body, outcome.finalUrl.ifBlank { url })
            if (parsedMon.isLoginPage) continue
            parsedMon.entries.forEach { entry ->
                val key = MainPanelDomBridge.normalizeSubscriberKey(entry.subscriberId)
                if (key.length >= 2 && !combinedByKey.containsKey(key)) {
                    combinedByKey[key] = entry
                }
            }
            if (parsedMon.entries.isEmpty()) {
                extractDataTableAjaxUrls(outcome.body, outcome.finalUrl.ifBlank { url }, isMonitoring = true).forEach { ajaxUrl ->
                    if (ajaxUrl !in visited && queue.size < MAX_PAGINATION_PAGES) {
                        queue.add(ajaxUrl)
                    }
                }
            }
            parsedMon.paginationUrls.forEach { nextUrl ->
                if (nextUrl !in visited && queue.size < MAX_PAGINATION_PAGES) {
                    queue.add(nextUrl)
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
            val reason = completenessReason.ifBlank { "UNKNOWN_INCOMPLETE_STATE" }
            return "Client list snapshot incomplete ($reason); existing subscriber cache preserved."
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
                Regex("(?:^|/)(?:getclient[a-z0-9_-]*|loadclient[a-z0-9_-]*|clientlist|getlegacyclients[a-z0-9_-]*)/?$", RegexOption.IGNORE_CASE)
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
                Regex("(?:^|/)(?:getonline[a-z0-9_-]*|getactive[a-z0-9_-]*|loadmonitoring[a-z0-9_-]*|getmonitoring[a-z0-9_-]*)/?$", RegexOption.IGNORE_CASE)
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
        ): HttpFetchOutcome = withContext(Dispatchers.IO) {
            val cookieJar = linkedMapOf<String, String>()
            parseCookieHeaderIntoMap(initialCookieHeader, cookieJar)

            var currentUrl = url
            var redirects = 0
            val visitedStates = hashSetOf<String>()

            while (redirects <= MAX_HTTP_REDIRECTS) {
                // Merge any domain cookies for currentUrl without overwriting freshly updated Set-Cookie pairs
                val hopCookies = linkedMapOf<String, String>()
                parseCookieHeaderIntoMap(cookieProvider(currentUrl), hopCookies)
                hopCookies.putAll(cookieJar)
                val effectiveCookieHeader = hopCookies.entries.joinToString("; ") { (k, v) -> "$k=$v" }

                val hopSignature = "$currentUrl|$effectiveCookieHeader"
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
                    conn.requestMethod = "GET"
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
                    if (effectiveCookieHeader.isNotBlank()) {
                        conn.setRequestProperty("Cookie", effectiveCookieHeader)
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

        fun parseClientListJson(rawJson: String): List<ExtractedMainPanelSubscriber> {
            val trimmed = rawJson.trim()
            val arr = when {
                trimmed.startsWith("[") -> runCatching { JSONArray(trimmed) }.getOrNull()
                trimmed.startsWith("{") -> {
                    val obj = runCatching { JSONObject(trimmed) }.getOrNull()
                    obj?.optJSONArray("data")
                        ?: obj?.optJSONArray("rows")
                        ?: obj?.optJSONArray("clients")
                        ?: obj?.optJSONArray("subscribers")
                }
                else -> null
            } ?: return emptyList()

            val results = linkedMapOf<String, ExtractedMainPanelSubscriber>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawId = listOf(
                    obj.optString("subscriberId"),
                    obj.optString("pppoeUsername"),
                    obj.optString("username"),
                    obj.optString("userName"),
                    obj.optString("UserName"),
                    obj.optString("ClientID"),
                    obj.optString("clientId"),
                    obj.optString("idIp"),
                    obj.optString("ID_IP")
                ).firstOrNull { it.isNotBlank() }.orEmpty()
                val subscriberId = MainPanelDomBridge.extractCleanIdIpToken(rawId)
                val key = MainPanelDomBridge.normalizeSubscriberKey(subscriberId)
                if (subscriberId.length < 2 || key.length < 2 || MainPanelDomBridge.isJunkSubscriberIdentifier(subscriberId)) {
                    continue
                }
                val rawName = listOf(
                    obj.optString("customerName"),
                    obj.optString("clientName"),
                    obj.optString("ClientName"),
                    obj.optString("name"),
                    obj.optString("Name")
                ).firstOrNull { it.isNotBlank() }.orEmpty().trim()
                val name = if (rawName.isNotBlank() && !MainPanelDomBridge.isJunkSubscriberIdentifier(rawName)) {
                    rawName.take(80)
                } else {
                    subscriberId
                }
                val phone = listOf(
                    obj.optString("phoneNumber"),
                    obj.optString("mobile"),
                    obj.optString("Mobile"),
                    obj.optString("phone"),
                    obj.optString("Phone")
                ).firstOrNull { it.isNotBlank() }.orEmpty().trim().take(20)
                val pkg = listOf(
                    obj.optString("packageName"),
                    obj.optString("PackageName"),
                    obj.optString("package"),
                    obj.optString("Package"),
                    obj.optString("profile")
                ).firstOrNull { it.isNotBlank() }.orEmpty().trim().ifBlank { "Rocket Fiber Broadband" }.take(60)
                val monthlyFee = listOf(
                    obj.optLong("monthlyFeeBdt", -1L),
                    obj.optLong("monthlyFee", -1L),
                    obj.optLong("MonthlyBill", -1L),
                    obj.optLong("bill", -1L),
                    obj.optLong("fee", -1L)
                ).firstOrNull { it >= 0L }?.coerceIn(0L, 1_000_000L) ?: 0L
                val dueAmount = listOf(
                    obj.optLong("dueAmountBdt", -1L),
                    obj.optLong("dueAmount", -1L),
                    obj.optLong("DueAmount", -1L),
                    obj.optLong("due", -1L),
                    obj.optLong("Due", -1L)
                ).firstOrNull { it >= 0L }?.coerceIn(0L, 1_000_000L) ?: 0L
                val rawStatus = listOf(
                    obj.optString("rawPanelStatus"),
                    obj.optString("status"),
                    obj.optString("Status"),
                    obj.optString("connectionStatus")
                ).firstOrNull { it.isNotBlank() }.orEmpty().trim().take(40)
                val status = resolveConnectionStatus(rawStatus, dueAmount)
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
                        billingCycle = obj.optString("billingCycle").ifBlank { obj.optString("expiryDate") }.trim().take(40),
                        rawPanelStatus = rawStatus,
                        zoneArea = obj.optString("zoneArea").ifBlank { obj.optString("zone") }.trim().take(60),
                        subZoneBox = obj.optString("subZoneBox").ifBlank { obj.optString("subZone") }.trim().take(60),
                        connectionType = obj.optString("connectionType").trim().take(30),
                        ipAddress = obj.optString("ipAddress").ifBlank { obj.optString("ip") }.trim().take(64),
                        macAddress = obj.optString("macAddress").ifBlank { obj.optString("mac") }.trim().take(32)
                    )
                }
            }
            return results.values.toList()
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
                    val connectionStatus = resolveConnectionStatus(rawStatusText, dueAmount)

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
                isLoginPage = false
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

        private fun resolveConnectionStatus(rawStatus: String, dueAmount: Long): ConnectionStatus {
            val lower = rawStatus.lowercase(Locale.US)
            return when {
                lower.contains("suspend") || lower.contains("inactive") ||
                    lower.contains("disable") || lower.contains("disconnect") ||
                    lower.contains("lock") || lower.contains("off") -> ConnectionStatus.SUSPENDED
                lower.contains("due") || lower.contains("unpaid") ||
                    lower.contains("pending") || lower.contains("overdue") ||
                    dueAmount > 0L -> ConnectionStatus.DUE
                else -> ConnectionStatus.ACTIVE
            }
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

        internal fun extractDataTableAjaxUrls(
            rawHtml: String,
            baseUrl: String,
            isMonitoring: Boolean = false
        ): List<String> {
            val base = runCatching { URL(baseUrl) }.getOrNull() ?: return emptyList()
            val found = linkedSetOf<String>()
            val ajaxPatterns = listOf(
                Regex("(?is)[\"']?(?:ajax|url|sAjaxSource)[\"']?\\s*:\\s*[\"']([^\"']*(?:macresellerclient|macresellermonitoring|getclient|loadclient|clientlist|getlegacyclients|getactive|getonline|loadmonitoring|getmonitoring|client/index|client/list)[^\"']*)[\"']"),
                Regex("(?is)[\"']sAjaxSource[\"']\\s*:\\s*[\"']([^\"']+)[\"']"),
                Regex("(?is)[\"']?ajax[\"']?\\s*:\\s*\\{\\s*[\"']?url[\"']?\\s*:\\s*[\"']([^\"']+)[\"']")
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
                    found += resolved.toString()
                }
            }
            return found.take(3)
        }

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

        fun parseMonitoringJson(rawJson: String): List<ActiveMonitoringEntry> {
            val trimmed = rawJson.trim()
            val arr = when {
                trimmed.startsWith("[") -> runCatching { JSONArray(trimmed) }.getOrNull()
                trimmed.startsWith("{") -> {
                    val obj = runCatching { JSONObject(trimmed) }.getOrNull()
                    obj?.optJSONArray("data")
                        ?: obj?.optJSONArray("rows")
                        ?: obj?.optJSONArray("activeUsers")
                        ?: obj?.optJSONArray("entries")
                }
                else -> null
            } ?: return emptyList()

            val results = linkedMapOf<String, ActiveMonitoringEntry>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawId = listOf(
                    obj.optString("subscriberId"),
                    obj.optString("pppoeUsername"),
                    obj.optString("username"),
                    obj.optString("userName"),
                    obj.optString("UserName"),
                    obj.optString("ClientID"),
                    obj.optString("idIp")
                ).firstOrNull { it.isNotBlank() }.orEmpty()
                val subscriberId = MainPanelDomBridge.extractCleanIdIpToken(rawId)
                val key = MainPanelDomBridge.normalizeSubscriberKey(subscriberId)
                if (subscriberId.length < 2 || key.length < 2 || MainPanelDomBridge.isJunkSubscriberIdentifier(subscriberId)) {
                    continue
                }
                val liveIp = listOf(
                    obj.optString("liveIp"),
                    obj.optString("ipAddress"),
                    obj.optString("address"),
                    obj.optString("ip")
                ).firstOrNull { it.isNotBlank() }.orEmpty().let { extractIpv4(it).ifBlank { it } }
                val uptime = obj.optString("uptime").trim().take(48)
                val monStatusRaw = listOf(
                    obj.optString("monitoringStatus"),
                    obj.optString("status"),
                    obj.optString("Status")
                ).firstOrNull { it.isNotBlank() }.orEmpty().trim()
                val isConnected = resolveMonitoringConnectedState(
                    rawStatus = monStatusRaw,
                    hasStatusColumn = obj.has("status") || obj.has("Status") || obj.has("monitoringStatus"),
                    liveIp = liveIp,
                    uptime = uptime
                )
                val mac = listOf(
                    obj.optString("callerIdMac"),
                    obj.optString("callerId"),
                    obj.optString("mac")
                ).firstOrNull { it.isNotBlank() }.orEmpty().let { extractMac(it).ifBlank { it } }

                val pingDetails = listOf(
                    obj.optString("pingDetails"),
                    obj.optString("pingSummary"),
                    obj.optString("ping"),
                    obj.optString("latency"),
                    obj.optString("rtt")
                ).firstOrNull { it.isNotBlank() }.orEmpty().trim().take(120)
                val rxRateRaw = obj.optString("rxRate").ifBlank { obj.optString("rxSpeed") }.ifBlank { obj.optString("rx") }.trim()
                val txRateRaw = obj.optString("txRate").ifBlank { obj.optString("txSpeed") }.ifBlank { obj.optString("tx") }.trim()

                if (!results.containsKey(key)) {
                    results[key] = ActiveMonitoringEntry(
                        subscriberId = subscriberId.take(40),
                        customerName = obj.optString("customerName").ifBlank { obj.optString("name") }.trim().take(80),
                        packageName = obj.optString("packageName").ifBlank { obj.optString("package") }.trim().take(60),
                        liveIp = liveIp.take(64),
                        uptime = uptime,
                        callerIdMac = mac.take(32),
                        rxRate = rxRateRaw.take(32),
                        txRate = txRateRaw.take(32),
                        rxTotal = obj.optString("rxTotal").trim().take(32),
                        txTotal = obj.optString("txTotal").trim().take(32),
                        nasInterface = obj.optString("nasInterface").ifBlank { obj.optString("interface") }.trim().take(40),
                        isConnected = isConnected,
                        monitoringStatus = monStatusRaw.take(32),
                        pingDetails = pingDetails
                    )
                }
            }
            return results.values.toList()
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
