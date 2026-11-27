package com.example.customer

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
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
    private val htmlFetcher: suspend (String, String?) -> HttpFetchOutcome = ::defaultHttpsFetcher
) {
    constructor(
        context: Context,
        localStore: CustomerLocalBridgeStore = CustomerLocalBridgeStore.getInstance(context),
        adminSyncRepository: AdminSyncRepository? = AdminSyncRepository(context)
    ) : this(
        localStore = localStore,
        adminSyncRepository = adminSyncRepository,
        cacheClearer = { FirestoreCacheManager.clearLocalPersistenceCache(context.applicationContext) }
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
            val fallbackRows = if (fromAuthoritativeSource) {
                fallbackSnapshot!!.subscribers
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

        return EndpointFetchResult(
            needsPanelLogin = fetchOutcome.needsPanelLogin,
            errorMessage = if (fetchOutcome.needsPanelLogin) {
                "Main Panel login required before syncing $normalizedEndpoint."
            } else {
                fetchOutcome.errorMessage ?: "No PPPoE user records returned from $normalizedEndpoint."
            }
        )
    }

    suspend fun synchronizeFromEndpoint(
        endpointUrl: String = ENDPOINT_URL,
        fallbackPortalPassword: String = MainPanelDomBridge.defaultPppoePortalPassword(),
        webViewFallbackFetcher: (suspend () -> AutoSyncSnapshot?)? = null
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
        if (fetched.usedWebViewFallback && result.success && fallbackSnapshot != null && fallbackSnapshot.hasActiveMonitoringSnapshot) {
            val monOnly = fallbackSnapshot.copy(
                subscribers = emptyList(),
                isAuthoritativeClientList = false
            )
            localStore.applyAutoSyncSnapshot(monOnly, fallbackPortalPassword)
            adminSyncRepository?.syncAutoCapturedSnapshotToCloud(monOnly, fallbackPortalPassword)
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

        return PppoeEndpointSyncResult(
            success = true,
            syncedCount = applyResult.totalSubscribersSynced,
            clearedFirestoreCache = firestoreClearResult.isSuccess,
            clearedLocalCache = true,
            cloudUploadedCount = cloudOutcome?.uploadedSubscribers ?: 0,
            needsAdminGoogleAuth = cloudOutcome?.needsAdminAuth ?: false,
            usedWebViewFallback = usedWebViewFallback,
            errorMessage = cloudOutcome?.errorMessage
        )
    }

    private data class EndpointFetchSummary(
        val subscribers: List<ExtractedMainPanelSubscriber> = emptyList(),
        val needsPanelLogin: Boolean = false,
        val errorMessage: String? = null
    )

    private suspend fun fetchAllPagesFromEndpoint(endpointUrl: String): EndpointFetchSummary {
        val visited = linkedSetOf<String>()
        val queue = ArrayDeque<String>()
        queue.add(endpointUrl)

        val combinedByKey = linkedMapOf<String, ExtractedMainPanelSubscriber>()
        var anyLoginDetected = false
        var lastError: String? = null
        var pagesFetched = 0

        while (queue.isNotEmpty() && pagesFetched < MAX_PAGINATION_PAGES) {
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
                continue
            }
            if (outcome.errorMessage != null) {
                lastError = outcome.errorMessage
                continue
            }
            if (outcome.statusCode !in 200..299 || outcome.body.isBlank()) {
                lastError = "HTTP ${outcome.statusCode} while fetching $targetUrl"
                continue
            }

            val trimmed = outcome.body.trimStart()
            if (outcome.contentType.contains("json", ignoreCase = true) ||
                trimmed.startsWith("[") ||
                trimmed.startsWith("{")
            ) {
                val jsonRows = parseClientListJson(outcome.body)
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
                continue
            }
            parsedPage.subscribers.forEach { row ->
                val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                if (key.length >= 2 && !combinedByKey.containsKey(key)) {
                    combinedByKey[key] = row
                }
            }
            if (parsedPage.subscribers.isEmpty()) {
                extractDataTableAjaxUrls(outcome.body, outcome.finalUrl.ifBlank { targetUrl }).forEach { ajaxUrl ->
                    if (ajaxUrl !in visited && queue.size < MAX_PAGINATION_PAGES) {
                        queue.add(ajaxUrl)
                    }
                }
            }
            parsedPage.paginationUrls.forEach { nextUrl ->
                if (nextUrl !in visited && queue.size < MAX_PAGINATION_PAGES) {
                    queue.add(nextUrl)
                }
            }
        }

        return EndpointFetchSummary(
            subscribers = combinedByKey.values.toList(),
            needsPanelLogin = anyLoginDetected && combinedByKey.isEmpty(),
            errorMessage = lastError
        )
    }

    companion object {
        const val ENDPOINT_URL = UrlPolicy.CLIENT_LIST_URL
        private const val MAX_PAGINATION_PAGES = 20
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 20_000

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

        private fun defaultWebViewCookieProvider(url: String): String? = runCatching {
            CookieManager.getInstance()?.getCookie(url)
        }.getOrNull()

        private suspend fun defaultHttpsFetcher(url: String, cookieHeader: String?): HttpFetchOutcome =
            withContext(Dispatchers.IO) {
                var currentUrl = url
                var redirects = 0
                while (redirects <= 5) {
                    val conn = (URL(currentUrl).openConnection() as? HttpURLConnection)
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
                        conn.setRequestProperty("Cache-Control", "no-cache, no-store")
                        conn.setRequestProperty("Pragma", "no-cache")
                        conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                        conn.setRequestProperty("Referer", "${UrlPolicy.BASE_URL}/MacResellerDashboard/Index")
                        if (!cookieHeader.isNullOrBlank()) {
                            conn.setRequestProperty("Cookie", cookieHeader)
                        }

                        val status = conn.responseCode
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
                        return@withContext HttpFetchOutcome(
                            finalUrl = currentUrl,
                            statusCode = status,
                            contentType = conn.contentType.orEmpty(),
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
                    errorMessage = "Too many redirects while fetching $url"
                )
            }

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
                var idxExpiry = -1
                var idxZone = -1
                var idxBox = -1
                var idxConnType = -1
                var idxIp = -1
                var idxMac = -1

                headers.forEachIndexed { j, hCol ->
                    if (j == idxId || j == idxPass || isSerialHeader(hCol)) return@forEachIndexed
                    if (idxName < 0 && (hCol.contains("name") || hCol == "customer" || hCol == "client" || hCol.contains("subscriber"))) idxName = j
                    if (idxPhone < 0 && (hCol.contains("mobile") || hCol.contains("phone") || hCol.contains("contact") || hCol.contains("cell"))) idxPhone = j
                    if (idxPkg < 0 && (hCol.contains("package") || hCol.contains("plan") || hCol.contains("bandwidth") || hCol.contains("profile"))) idxPkg = j
                    if (idxFee < 0 && (hCol.contains("monthly") || hCol.contains("m.bill") || hCol == "bill" || hCol.contains("fee") || hCol.contains("amount") || hCol.contains("rate") || hCol.contains("tariff"))) idxFee = j
                    if (idxDue < 0 && (hCol.contains("due") || hCol.contains("balance") || hCol.contains("arrear"))) idxDue = j
                    if (idxExpiry < 0 && (hCol.contains("expir") || hCol.contains("valid") || hCol.contains("bill date") || hCol.contains("due date"))) idxExpiry = j
                    if (idxStatus < 0 && (hCol.contains("status") || hCol == "state")) idxStatus = j
                    if (idxZone < 0 && hCol.contains("zone") && !hCol.contains("sub")) idxZone = j
                    if (idxBox < 0 && (hCol.contains("sub zone") || hCol.contains("subzone") || hCol.contains("box") || hCol.contains("tj") || hCol.contains("olt"))) idxBox = j
                    if (idxConnType < 0 && (hCol.contains("conn") || hCol.contains("service type") || hCol == "type")) idxConnType = j
                    if (idxIp < 0 && (hCol == "ip" || hCol.contains("ip address") || hCol.includesRemoteAddress())) idxIp = j
                    if (idxMac < 0 && (hCol.contains("mac") || hCol.contains("caller"))) idxMac = j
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
                    rows = bodyRows
                )
            }

            val subscribersByKey = linkedMapOf<String, ExtractedMainPanelSubscriber>()
            for (cand in candidates) {
                if (anyStrongIdTable && (cand.idxId < 0 || cand.bestIdScore < 55 || cand.headersCount < 3)) {
                    continue
                }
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
                    val rawStatusText = (statusCell?.text.orEmpty().ifBlank { statusCell?.statusClue.orEmpty() }).take(40)
                    val expiryText = cells.getOrNull(cand.idxExpiry)?.text.orEmpty().take(40)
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
                            macAddress = macValue.take(32)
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

        private data class CellValue(
            val text: String,
            val inputValue: String = "",
            val statusClue: String = ""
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
                val statusClue = extractStatusClue(rawInner)
                CellValue(
                    text = cleanHtmlText(rawInner),
                    inputValue = decodeHtmlEntities(inputVal).trim(),
                    statusClue = statusClue
                )
            }.toList()
        }

        private fun extractStatusClue(rawInner: String): String {
            val attrMatch = Regex(
                "(?is)(?:data-status|title|data-original-title|aria-label)\\s*=\\s*[\"']([^\"']+)[\"']"
            ).find(rawInner)?.groupValues?.getOrNull(1).orEmpty().trim()
            if (attrMatch.isNotBlank()) return decodeHtmlEntities(attrMatch)
            val lower = rawInner.lowercase(Locale.US)
            return when {
                lower.contains("inactive") || lower.contains("suspend") || lower.contains("disable") ||
                    lower.contains("badge-danger") || lower.contains("label-danger") ||
                    lower.contains("text-danger") || lower.contains("btn-danger") ||
                    lower.contains("fa-times") || lower.contains("fa-ban") -> "Inactive"
                lower.contains("badge-success") || lower.contains("label-success") ||
                    lower.contains("text-success") || lower.contains("fa-check") -> "Active"
                else -> ""
            }
        }

        private fun extractDataTableAjaxUrls(rawHtml: String, baseUrl: String): List<String> {
            val base = runCatching { URL(baseUrl) }.getOrNull() ?: return emptyList()
            val found = linkedSetOf<String>()
            val ajaxPatterns = listOf(
                Regex("(?is)(?:ajax|url)\\s*:\\s*[\"']([^\"']*(?:macresellerclient|client|getclient|loadclient)[^\"']*)[\"']"),
                Regex("(?is)[\"']ajax[\"']\\s*:\\s*\\{\\s*[\"']url[\"']\\s*:\\s*[\"']([^\"']+)[\"']")
            )
            ajaxPatterns.forEach { regex ->
                regex.findAll(rawHtml).forEach { match ->
                    val rawPath = match.groupValues.getOrNull(1).orEmpty().trim()
                    if (rawPath.isBlank() || rawPath.startsWith("#")) return@forEach
                    val resolved = runCatching { URL(base, rawPath) }.getOrNull() ?: return@forEach
                    if (!resolved.protocol.equals("https", ignoreCase = true)) return@forEach
                    if (!resolved.host.equals(base.host, ignoreCase = true)) return@forEach
                    val lower = resolved.path.lowercase(Locale.US)
                    if (lower.contains("login") || lower.contains("delete") || lower.contains("logout")) return@forEach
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

        private fun extractPaginationUrls(html: String, baseUrl: String): List<String> {
            val base = runCatching { URL(baseUrl) }.getOrNull() ?: return emptyList()
            val results = linkedSetOf<String>()
            HREF_REGEX.findAll(html).forEach { match ->
                val attrsBefore = match.groupValues[1]
                val rawHref = decodeHtmlEntities(match.groupValues[2]).trim()
                val attrsAfter = match.groupValues[3]
                val combinedAttrs = "$attrsBefore $attrsAfter".lowercase(Locale.US)
                val looksLikePageLink = combinedAttrs.contains("page-link") ||
                    rawHref.contains("page=", ignoreCase = true) ||
                    rawHref.contains("pageindex", ignoreCase = true)
                if (!looksLikePageLink) return@forEach
                if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:", ignoreCase = true)) {
                    return@forEach
                }
                val resolved = runCatching { URL(base, rawHref) }.getOrNull() ?: return@forEach
                if (!resolved.protocol.equals("https", ignoreCase = true)) return@forEach
                if (!resolved.host.equals(base.host, ignoreCase = true)) return@forEach
                if (!resolved.path.equals(base.path, ignoreCase = true)) return@forEach
                val resolvedStr = resolved.toString()
                if (resolvedStr != base.toString()) {
                    results += resolvedStr
                }
            }
            return results.take(14)
        }
    }
}
