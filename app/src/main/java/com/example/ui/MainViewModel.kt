package com.example.ui

import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.customer.AdminSyncRepository
import com.example.customer.AutoSyncApplyResult
import com.example.customer.AutoSyncSnapshot
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.MainPanelDomBridge
import com.example.customer.PaymentStatus
import com.example.customer.PppoeClientListSyncService
import com.example.customer.PppoeEndpointSyncResult
import com.example.customer.authStateFlow
import com.example.network.ConnectivityObserver
import com.example.webview.UrlPolicy
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class CloudPanelSyncStatus {
    IDLE,
    SYNCING,
    SYNCED,
    ADMIN_AUTH_REQUIRED,
    OFFLINE,
    ERROR
}

data class WebErrorState(
    val errorCode: Int,
    val description: String,
    val failingUrl: String,
    val isSslError: Boolean = false
)

sealed interface JsDialogState {
    val message: String

    data class Alert(
        override val message: String,
        val result: JsResult
    ) : JsDialogState

    data class Confirm(
        override val message: String,
        val result: JsResult
    ) : JsDialogState

    data class Prompt(
        override val message: String,
        val defaultValue: String,
        val result: JsPromptResult
    ) : JsDialogState
}

sealed interface WebCommand {
    data object Reload : WebCommand
    data object LoadHome : WebCommand
    data object GoBack : WebCommand
    data class SetDesktopMode(val enabled: Boolean) : WebCommand
}

data class SnackbarNotification(
    val id: Long = System.currentTimeMillis(),
    val message: String,
    val actionLabel: String? = null,
    val fileUriString: String? = null,
    val mimeType: String? = null
)

data class MainUiState(
    val isOnline: Boolean = true,
    val networkTransportLabel: String = "Connected",
    val cloudSyncStatus: CloudPanelSyncStatus = CloudPanelSyncStatus.IDLE,
    val cloudSyncError: String? = null,
    val lastSyncedAtMillis: Long? = null,
    val isAdminCloudConnected: Boolean = false,
    val isSplashVisible: Boolean = true,
    val isLoading: Boolean = true,
    val loadingProgress: Int = 0,
    val isRefreshing: Boolean = false,
    val currentUrl: String = UrlPolicy.BASE_URL,
    val pageTitle: String = "Rocket ISP Manager",
    val canGoBack: Boolean = false,
    val errorState: WebErrorState? = null,
    val jsDialog: JsDialogState? = null,
    val showExitDialog: Boolean = false,
    val popupWebView: WebView? = null,
    val isDesktopMode: Boolean = false,
    val autoSyncedCount: Int = 0,
    val pendingTxnCount: Int = 0,
    val unreadChatCount: Int = 0,
    val activeScreenShareCount: Int = 0,
    val lastClientListUrl: String = "",
    val lastActiveMonitoringUrl: String = "",
    val needsPanelLogin: Boolean = false
)

class MainViewModel(
    private val connectivityObserver: ConnectivityObserver,
    private val localBridgeStoreProvider: (() -> CustomerLocalBridgeStore)? = null,
    private val adminSyncRepositoryProvider: (() -> AdminSyncRepository)? = null,
    private val clientListSyncServiceProvider: (() -> PppoeClientListSyncService)? = null
) : ViewModel() {

    private val localBridgeStore: CustomerLocalBridgeStore? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        localBridgeStoreProvider?.invoke()
    }

    private val adminSyncRepository: AdminSyncRepository? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        adminSyncRepositoryProvider?.invoke()
    }

    private val clientListSyncService: PppoeClientListSyncService? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        clientListSyncServiceProvider?.invoke()
            ?: localBridgeStore?.let { store ->
                PppoeClientListSyncService(
                    localStore = store,
                    adminSyncRepository = adminSyncRepository
                )
            }
    }

    private val _uiState = MutableStateFlow(
        MainUiState(
            isOnline = connectivityObserver.isOnline.value,
            networkTransportLabel = connectivityObserver.transportLabel.value,
            cloudSyncStatus = if (connectivityObserver.isOnline.value) {
                CloudPanelSyncStatus.IDLE
            } else {
                CloudPanelSyncStatus.OFFLINE
            }
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _commands = MutableSharedFlow<WebCommand>(extraBufferCapacity = 8)
    val commands: SharedFlow<WebCommand> = _commands.asSharedFlow()

    private val _snackbarEvents = MutableSharedFlow<SnackbarNotification>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<SnackbarNotification> = _snackbarEvents.asSharedFlow()

    private val _autoSyncCompletedEvents = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val autoSyncCompletedEvents: SharedFlow<Int> = _autoSyncCompletedEvents.asSharedFlow()

    private val autoSyncMutex = Mutex()
    @Volatile
    private var pendingFallbackDeferred: CompletableDeferred<AutoSyncSnapshot?>? = null
    private var wasOffline = !connectivityObserver.isOnline.value
    private var minSplashElapsed = false
    private var initialPageSettled = false

    init {
        observeConnectivity()
        observeSyncedSubscriberCount()
        observePendingTxnRequests()
        observeSupportChatsAndScreenShares()
        observeCloudSyncReadiness()
        startSplashTimers()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observePendingTxnRequests() {
        if (adminSyncRepositoryProvider == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val repo = adminSyncRepository ?: return@launch
            var previousPendingCount: Int? = null
            Firebase.auth.authStateFlow()
                .flatMapLatest { user ->
                    if (user != null && repo.verifyAdminStatus(user)) {
                        repo.observeAllCustomerPayments()
                            .catch { emit(emptyList()) }
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collect { payments ->
                    val pending = payments.count { PaymentStatus.fromRaw(it.status) == PaymentStatus.SUBMITTED }
                    _uiState.update { it.copy(pendingTxnCount = pending) }
                    val prev = previousPendingCount
                    if (prev != null && pending > prev) {
                        emitSnackbar("New customer TxnID payment verification request ($pending pending)")
                    }
                    previousPendingCount = pending
                }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeSupportChatsAndScreenShares() {
        if (adminSyncRepositoryProvider == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val repo = adminSyncRepository ?: return@launch
            var prevUnread: Int? = null
            Firebase.auth.authStateFlow()
                .flatMapLatest { user ->
                    if (user != null && repo.verifyAdminStatus(user)) {
                        repo.observeSupportChatThreads().catch { emit(emptyList()) }
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collect { threads ->
                    val unread = threads.sumOf { it.unreadForAdmin.toInt().coerceAtLeast(0) }
                    _uiState.update { it.copy(unreadChatCount = unread) }
                    val prev = prevUnread
                    if (prev != null && unread > prev) {
                        emitSnackbar("New live support message from Rocket Care ($unread unread)")
                    }
                    prevUnread = unread
                }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val repo = adminSyncRepository ?: return@launch
            var prevSharing: Int? = null
            Firebase.auth.authStateFlow()
                .flatMapLatest { user ->
                    if (user != null && repo.verifyAdminStatus(user)) {
                        repo.observeAllScreenShareSessions().catch { emit(emptyList()) }
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collect { sessions ->
                    val sharing = sessions.count { it.status == "SHARING" }
                    _uiState.update { it.copy(activeScreenShareCount = sharing) }
                    val prev = prevSharing
                    if (prev != null && sharing > prev) {
                        emitSnackbar("Customer started Remote Screen Share in Rocket Care")
                    }
                    prevSharing = sharing
                }
        }
    }

    private fun observeCloudSyncReadiness() {
        if (adminSyncRepositoryProvider == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val repo = adminSyncRepository ?: return@launch
            val defaultPassword = MainPanelDomBridge.defaultPppoePortalPassword()
            combine(
                Firebase.auth.authStateFlow(),
                connectivityObserver.isOnline
            ) { user, online -> user to online }
                .collect { (user, online) ->
                    if (!online) {
                        _uiState.update {
                            it.copy(
                                cloudSyncStatus = CloudPanelSyncStatus.OFFLINE,
                                isAdminCloudConnected = false
                            )
                        }
                        return@collect
                    }
                    val isAdmin = user != null && repo.verifyAdminStatus(user)
                    _uiState.update { it.copy(isAdminCloudConnected = isAdmin) }
                    if (!isAdmin) {
                        val localCount = localBridgeStore?.getLocalSubscribersSnapshot()?.size ?: 0
                        _uiState.update {
                            it.copy(
                                cloudSyncStatus = if (localCount > 0 || it.autoSyncedCount > 0) {
                                    CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED
                                } else {
                                    CloudPanelSyncStatus.IDLE
                                },
                                cloudSyncError = null
                            )
                        }
                        return@collect
                    }
                    val localList = localBridgeStore?.getLocalSubscribersSnapshot().orEmpty()
                    if (localList.isNotEmpty()) {
                        _uiState.update {
                            it.copy(
                                cloudSyncStatus = CloudPanelSyncStatus.SYNCING,
                                cloudSyncError = null
                            )
                        }
                        val outcome = autoSyncMutex.withLock {
                            repo.syncLocalBridgeToCloud(defaultPassword)
                        }
                        _uiState.update {
                            when {
                                outcome.needsAdminAuth -> it.copy(
                                    cloudSyncStatus = CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED,
                                    isAdminCloudConnected = false
                                )
                                outcome.errorMessage != null -> it.copy(
                                    cloudSyncStatus = CloudPanelSyncStatus.ERROR,
                                    cloudSyncError = outcome.errorMessage
                                )
                                else -> it.copy(
                                    cloudSyncStatus = CloudPanelSyncStatus.SYNCED,
                                    cloudSyncError = null,
                                    lastSyncedAtMillis = System.currentTimeMillis()
                                )
                            }
                        }
                    } else if (_uiState.value.cloudSyncStatus == CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED ||
                        _uiState.value.cloudSyncStatus == CloudPanelSyncStatus.OFFLINE
                    ) {
                        _uiState.update {
                            it.copy(
                                cloudSyncStatus = CloudPanelSyncStatus.IDLE,
                                cloudSyncError = null
                            )
                        }
                    }
                }
        }
    }

    private fun observeSyncedSubscriberCount() {
        if (localBridgeStoreProvider == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val store = localBridgeStore ?: return@launch
            val defaultPassword = MainPanelDomBridge.defaultPppoePortalPassword()
            if (store.getLocalSubscribersSnapshot().any { it.claimToken.isBlank() }) {
                val repo = adminSyncRepository
                if (repo != null) {
                    repo.applyPortalPasswordToUnclaimed(defaultPassword)
                } else {
                    store.applyPortalPasswordToUnclaimed(defaultPassword)
                }
            }
            store.observeLocalSubscribers().collect { list ->
                _uiState.update { it.copy(autoSyncedCount = list.size) }
            }
        }
    }

    fun beginWebViewFallbackWaiter(): CompletableDeferred<AutoSyncSnapshot?> {
        pendingFallbackDeferred?.cancel()
        return CompletableDeferred<AutoSyncSnapshot?>().also { pendingFallbackDeferred = it }
    }

    fun cancelWebViewFallbackWaiter() {
        pendingFallbackDeferred?.let { deferred ->
            if (deferred.isActive) deferred.complete(null)
        }
        pendingFallbackDeferred = null
    }

    suspend fun synchronizeClientListEndpoint(
        webViewFallbackFetcher: (suspend () -> AutoSyncSnapshot?)? = null,
        monitoringWebViewFallback: (suspend () -> List<com.example.customer.ActiveMonitoringEntry>)? = null
    ): PppoeEndpointSyncResult = withContext(Dispatchers.IO) {
        val service = clientListSyncService
            ?: return@withContext PppoeEndpointSyncResult(
                success = false,
                errorMessage = "Synchronization service unavailable."
            )

        _uiState.update {
            it.copy(
                cloudSyncStatus = CloudPanelSyncStatus.SYNCING,
                cloudSyncError = null,
                lastClientListUrl = UrlPolicy.CLIENT_LIST_URL
            )
        }

        val syncResult = service.synchronizeFromEndpoint(
            endpointUrl = UrlPolicy.CLIENT_LIST_URL,
            fallbackPortalPassword = MainPanelDomBridge.defaultPppoePortalPassword(),
            webViewFallbackFetcher = webViewFallbackFetcher,
            monitoringWebViewFallback = monitoringWebViewFallback
        )

        _uiState.update { state ->
            when {
                !state.isOnline -> state.copy(
                    cloudSyncStatus = CloudPanelSyncStatus.OFFLINE
                )
                !syncResult.success -> state.copy(
                    cloudSyncStatus = if (state.lastSyncedAtMillis != null) CloudPanelSyncStatus.SYNCED else CloudPanelSyncStatus.IDLE,
                    cloudSyncError = syncResult.errorMessage,
                    needsPanelLogin = syncResult.needsPanelLogin
                )
                syncResult.needsAdminGoogleAuth -> state.copy(
                    cloudSyncStatus = CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED,
                    cloudSyncError = null,
                    isAdminCloudConnected = false,
                    needsPanelLogin = false
                )
                syncResult.errorMessage != null -> state.copy(
                    cloudSyncStatus = CloudPanelSyncStatus.ERROR,
                    cloudSyncError = syncResult.errorMessage,
                    needsPanelLogin = false
                )
                else -> state.copy(
                    cloudSyncStatus = CloudPanelSyncStatus.SYNCED,
                    cloudSyncError = null,
                    isAdminCloudConnected = adminSyncRepository != null,
                    lastSyncedAtMillis = System.currentTimeMillis(),
                    needsPanelLogin = false
                )
            }
        }

        if (syncResult.success) {
            _autoSyncCompletedEvents.tryEmit(syncResult.syncedCount)
        }
        syncResult
    }

    fun onMainPanelAutoSyncPayload(rawJson: String) {
        val waiter = pendingFallbackDeferred
        val snapshot = MainPanelDomBridge.parseAutoSyncSnapshotJson(rawJson)
        if (waiter != null && waiter.isActive) {
            if (rawJson.isBlank() ||
                (snapshot != null && (
                    snapshot.subscribers.isNotEmpty() ||
                        snapshot.sourceUrl.contains("macresellerclient", ignoreCase = true)
                    ))
            ) {
                pendingFallbackDeferred = null
                waiter.complete(snapshot)
                return
            }
        }

        if (localBridgeStoreProvider == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val store = localBridgeStore ?: return@launch
            if (snapshot == null) {
                _autoSyncCompletedEvents.tryEmit(0)
                return@launch
            }
            val hasUsefulData = snapshot.subscribers.isNotEmpty() ||
                (snapshot.hasActiveMonitoringSnapshot && snapshot.activeMonitoringEntries.isNotEmpty()) ||
                snapshot.bkashNumber.isNotBlank() ||
                snapshot.nagadNumber.isNotBlank() ||
                snapshot.rocketNumber.isNotBlank()
            if (!hasUsefulData) {
                _autoSyncCompletedEvents.tryEmit(0)
                return@launch
            }

            _uiState.update {
                it.copy(
                    cloudSyncStatus = CloudPanelSyncStatus.SYNCING,
                    cloudSyncError = null,
                    lastClientListUrl = snapshot.clientListUrl.ifBlank { it.lastClientListUrl },
                    lastActiveMonitoringUrl = snapshot.activeMonitoringUrl.ifBlank { it.lastActiveMonitoringUrl },
                    needsPanelLogin = false
                )
            }

            val defaultPassword = MainPanelDomBridge.defaultPppoePortalPassword()
            val authoritativeRows = if (snapshot.isAuthoritativeClientList) {
                snapshot.subscribers.filter { row ->
                    !MainPanelDomBridge.isJunkSubscriberIdentifier(row.subscriberId) &&
                        MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId).length >= 2
                }
            } else {
                emptyList()
            }
            val newAuthoritativeKeys = authoritativeRows
                .map { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
                .toSet()
            val cachedKeys = store.getLocalSubscribersSnapshot()
                .map { it.subscriberKey }
                .toSet()
            val shouldWipeAndReplace = snapshot.isAuthoritativeClientList &&
                authoritativeRows.isNotEmpty() &&
                clientListSyncService != null &&
                (!store.hasAuthoritativeSyncSnapshot() || cachedKeys != newAuthoritativeKeys)

            val (result, cloudOutcome) = autoSyncMutex.withLock {
                if (shouldWipeAndReplace) {
                    val endpointResult = clientListSyncService!!.synchronizeWithRetrievedRecords(
                        records = authoritativeRows,
                        ispName = snapshot.ispName,
                        bkashNumber = snapshot.bkashNumber,
                        nagadNumber = snapshot.nagadNumber,
                        rocketNumber = snapshot.rocketNumber,
                        fallbackPortalPassword = defaultPassword,
                        usedWebViewFallback = true
                    )
                    var monitoringOutcome: AdminSyncRepository.CloudAutoSyncOutcome? = null
                    var monitoringCount = 0
                    if (snapshot.hasActiveMonitoringSnapshot) {
                        val monOnlySnapshot = snapshot.copy(
                            subscribers = emptyList(),
                            isAuthoritativeClientList = false
                        )
                        val monApplied = store.applyAutoSyncSnapshot(monOnlySnapshot, defaultPassword)
                        monitoringCount = monApplied.activeMonitoringCount
                        monitoringOutcome = adminSyncRepository?.syncAutoCapturedSnapshotToCloud(
                            snapshot = monOnlySnapshot,
                            fallbackPortalPassword = defaultPassword
                        )
                    }
                    val combinedApply = AutoSyncApplyResult(
                        totalSubscribersSynced = endpointResult.syncedCount,
                        newSubscribersAdded = endpointResult.syncedCount,
                        prunedSubscribersCount = (cachedKeys - newAuthoritativeKeys).size.coerceAtLeast(0),
                        activeMonitoringCount = monitoringCount,
                        walletsUpdated = snapshot.bkashNumber.isNotBlank() ||
                            snapshot.nagadNumber.isNotBlank() ||
                            snapshot.rocketNumber.isNotBlank()
                    )
                    val combinedCloud = monitoringOutcome ?: AdminSyncRepository.CloudAutoSyncOutcome(
                        uploadedSubscribers = endpointResult.cloudUploadedCount,
                        needsAdminAuth = endpointResult.needsAdminGoogleAuth,
                        errorMessage = endpointResult.errorMessage
                    )
                    combinedApply to combinedCloud
                } else {
                    val applied = store.applyAutoSyncSnapshot(
                        snapshot = snapshot,
                        fallbackPortalPassword = defaultPassword
                    )
                    val outcome = adminSyncRepository?.syncAutoCapturedSnapshotToCloud(
                        snapshot = snapshot,
                        fallbackPortalPassword = defaultPassword
                    )
                    applied to outcome
                }
            }

            _uiState.update { state ->
                when {
                    !state.isOnline -> state.copy(
                        cloudSyncStatus = CloudPanelSyncStatus.OFFLINE
                    )
                    cloudOutcome == null -> state.copy(
                        cloudSyncStatus = CloudPanelSyncStatus.SYNCED,
                        cloudSyncError = null,
                        lastSyncedAtMillis = System.currentTimeMillis()
                    )
                    cloudOutcome.needsAdminAuth -> state.copy(
                        cloudSyncStatus = CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED,
                        cloudSyncError = null,
                        isAdminCloudConnected = false
                    )
                    cloudOutcome.errorMessage != null -> state.copy(
                        cloudSyncStatus = CloudPanelSyncStatus.ERROR,
                        cloudSyncError = cloudOutcome.errorMessage
                    )
                    else -> state.copy(
                        cloudSyncStatus = CloudPanelSyncStatus.SYNCED,
                        cloudSyncError = null,
                        isAdminCloudConnected = true,
                        lastSyncedAtMillis = System.currentTimeMillis()
                    )
                }
            }

            _autoSyncCompletedEvents.tryEmit(result.totalSubscribersSynced)

            if (result.newSubscribersAdded > 0 || result.prunedSubscribersCount > 0 || result.walletsUpdated) {
                val msg = buildString {
                    append("Auto-synced ")
                    if (result.totalSubscribersSynced > 0) {
                        append("${result.totalSubscribersSynced} Client List account(s)")
                    }
                    if (result.activeMonitoringCount > 0) {
                        if (result.totalSubscribersSynced > 0) append(" • ")
                        append("${result.activeMonitoringCount} Active Monitoring")
                    }
                    if (result.prunedSubscribersCount > 0) {
                        append(" (cleared ${result.prunedSubscribersCount} stale)")
                    }
                    if (result.walletsUpdated) {
                        append(" & MFS wallets")
                    }
                    if (cloudOutcome?.needsAdminAuth == true) {
                        append(" locally. Sign in as Admin to upload to Rocket Care Cloud.")
                    } else {
                        append(" to Rocket Care.")
                    }
                }
                emitSnackbar(msg)
            }
        }
    }

    fun syncLocalCapturedToCloudNow() {
        val online = connectivityObserver.checkNow()
        if (!online) {
            _uiState.update {
                it.copy(
                    isOnline = false,
                    networkTransportLabel = "Offline",
                    cloudSyncStatus = CloudPanelSyncStatus.OFFLINE
                )
            }
            emitSnackbar("Offline: connect to Wi-Fi or mobile data to sync with Cloud.")
            return
        }
        val repo = adminSyncRepository ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    cloudSyncStatus = CloudPanelSyncStatus.SYNCING,
                    cloudSyncError = null
                )
            }
            val outcome = autoSyncMutex.withLock {
                repo.syncLocalBridgeToCloud(MainPanelDomBridge.defaultPppoePortalPassword())
            }
            _uiState.update { state ->
                when {
                    outcome.needsAdminAuth -> state.copy(
                        cloudSyncStatus = CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED,
                        isAdminCloudConnected = false
                    )
                    outcome.errorMessage != null -> state.copy(
                        cloudSyncStatus = CloudPanelSyncStatus.ERROR,
                        cloudSyncError = outcome.errorMessage
                    )
                    else -> state.copy(
                        cloudSyncStatus = CloudPanelSyncStatus.SYNCED,
                        cloudSyncError = null,
                        isAdminCloudConnected = true,
                        lastSyncedAtMillis = System.currentTimeMillis()
                    )
                }
            }
            when {
                outcome.needsAdminAuth -> emitSnackbar("Admin Google Sign-In required to upload to Rocket Care Cloud.")
                outcome.errorMessage != null -> emitSnackbar(outcome.errorMessage)
                outcome.uploadedSubscribers > 0 -> emitSnackbar("Uploaded ${outcome.uploadedSubscribers} captured account(s) to Rocket Care Cloud.")
                else -> emitSnackbar("Cloud Panel is synced with Rocket Care.")
            }
        }
    }

    private fun observeConnectivity() {
        viewModelScope.launch {
            connectivityObserver.isOnline.collect { online ->
                _uiState.update { it.copy(isOnline = online) }
                if (!online) {
                    wasOffline = true
                    _uiState.update {
                        it.copy(
                            isRefreshing = false,
                            cloudSyncStatus = CloudPanelSyncStatus.OFFLINE
                        )
                    }
                } else if (wasOffline) {
                    wasOffline = false
                    _uiState.update { state ->
                        val recoveredStatus = when {
                            adminSyncRepositoryProvider != null && !state.isAdminCloudConnected && state.autoSyncedCount > 0 ->
                                CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED
                            state.lastSyncedAtMillis != null -> CloudPanelSyncStatus.SYNCED
                            else -> CloudPanelSyncStatus.IDLE
                        }
                        state.copy(
                            errorState = null,
                            cloudSyncStatus = recoveredStatus,
                            cloudSyncError = null
                        )
                    }
                    _commands.tryEmit(WebCommand.Reload)
                }
            }
        }
        viewModelScope.launch {
            connectivityObserver.transportLabel.collect { label ->
                _uiState.update { it.copy(networkTransportLabel = label) }
            }
        }
    }

    private fun startSplashTimers() {
        viewModelScope.launch {
            delay(1050L)
            minSplashElapsed = true
            maybeDismissSplash()
        }
        viewModelScope.launch {
            delay(4200L)
            initialPageSettled = true
            minSplashElapsed = true
            maybeDismissSplash()
        }
    }

    private fun maybeDismissSplash() {
        if (minSplashElapsed && (initialPageSettled || !_uiState.value.isOnline || _uiState.value.errorState != null)) {
            _uiState.update { it.copy(isSplashVisible = false) }
        }
    }

    fun onPageStarted(url: String?, canGoBack: Boolean) {
        _uiState.update {
            it.copy(
                isLoading = true,
                currentUrl = url ?: it.currentUrl,
                canGoBack = canGoBack,
                errorState = null
            )
        }
    }

    fun onProgressChanged(progress: Int) {
        _uiState.update {
            it.copy(
                loadingProgress = progress.coerceIn(0, 100),
                isLoading = progress < 100
            )
        }
        if (progress >= 95) {
            initialPageSettled = true
            maybeDismissSplash()
        }
    }

    fun onPageFinished(url: String?, title: String?, canGoBack: Boolean) {
        initialPageSettled = true
        val parsedHost = runCatching {
            android.net.Uri.parse(url.orEmpty()).host.orEmpty()
        }.getOrDefault("")
        val panelLoginRequired = if (parsedHost.isNotBlank() && UrlPolicy.isTrustedHost(parsedHost)) {
            UrlPolicy.isLoginPageUrl(url)
        } else {
            null
        }
        _uiState.update {
            val nextSyncStatus = if (it.isOnline && it.cloudSyncStatus == CloudPanelSyncStatus.SYNCING && adminSyncRepositoryProvider == null) {
                CloudPanelSyncStatus.SYNCED
            } else if (it.isOnline && it.cloudSyncStatus == CloudPanelSyncStatus.ERROR) {
                if (it.lastSyncedAtMillis != null) CloudPanelSyncStatus.SYNCED else CloudPanelSyncStatus.IDLE
            } else {
                it.cloudSyncStatus
            }
            it.copy(
                isLoading = false,
                isRefreshing = false,
                loadingProgress = 100,
                currentUrl = url ?: it.currentUrl,
                pageTitle = title?.takeIf { t -> t.isNotBlank() && !t.startsWith("http") } ?: it.pageTitle,
                canGoBack = canGoBack,
                cloudSyncStatus = nextSyncStatus,
                cloudSyncError = if (nextSyncStatus == CloudPanelSyncStatus.ERROR) it.cloudSyncError else null,
                needsPanelLogin = panelLoginRequired ?: it.needsPanelLogin
            )
        }
        maybeDismissSplash()
    }

    fun onTitleChanged(title: String?) {
        if (!title.isNullOrBlank() && !title.startsWith("http")) {
            _uiState.update { it.copy(pageTitle = title) }
        }
    }

    fun onMainFrameError(errorCode: Int, description: String, failingUrl: String, isSslError: Boolean = false) {
        initialPageSettled = true
        _uiState.update {
            it.copy(
                isLoading = false,
                isRefreshing = false,
                cloudSyncStatus = if (it.isOnline) CloudPanelSyncStatus.ERROR else CloudPanelSyncStatus.OFFLINE,
                cloudSyncError = description,
                errorState = WebErrorState(
                    errorCode = errorCode,
                    description = description,
                    failingUrl = failingUrl,
                    isSslError = isSslError
                )
            )
        }
        maybeDismissSplash()
    }

    fun triggerRefresh() {
        val online = connectivityObserver.checkNow()
        val transport = connectivityObserver.transportLabel.value
        if (!online) {
            _uiState.update {
                it.copy(
                    isOnline = false,
                    networkTransportLabel = "Offline",
                    isRefreshing = false,
                    cloudSyncStatus = CloudPanelSyncStatus.OFFLINE
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                isOnline = true,
                networkTransportLabel = transport,
                isRefreshing = true,
                errorState = null,
                cloudSyncStatus = CloudPanelSyncStatus.SYNCING,
                cloudSyncError = null
            )
        }
        _commands.tryEmit(WebCommand.Reload)
    }

    fun onSwipeRefreshTriggered() {
        triggerRefresh()
    }

    fun loadHome() {
        val online = connectivityObserver.checkNow()
        if (!online) {
            _uiState.update {
                it.copy(
                    isOnline = false,
                    networkTransportLabel = "Offline",
                    isRefreshing = false,
                    cloudSyncStatus = CloudPanelSyncStatus.OFFLINE
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                isOnline = true,
                networkTransportLabel = connectivityObserver.transportLabel.value,
                errorState = null,
                isLoading = true
            )
        }
        _commands.tryEmit(WebCommand.LoadHome)
    }

    fun toggleDesktopMode() {
        val nextMode = !_uiState.value.isDesktopMode
        _uiState.update {
            it.copy(
                isDesktopMode = nextMode,
                errorState = null,
                isLoading = true
            )
        }
        _commands.tryEmit(WebCommand.SetDesktopMode(nextMode))
        emitSnackbar(if (nextMode) "Desktop View enabled" else "Mobile View enabled")
    }

    fun retryConnection() {
        val online = connectivityObserver.checkNow()
        val transport = connectivityObserver.transportLabel.value
        _uiState.update {
            it.copy(
                isOnline = online,
                networkTransportLabel = transport,
                cloudSyncStatus = if (online) {
                    if (it.cloudSyncStatus == CloudPanelSyncStatus.OFFLINE || it.cloudSyncStatus == CloudPanelSyncStatus.ERROR) {
                        CloudPanelSyncStatus.SYNCING
                    } else {
                        it.cloudSyncStatus
                    }
                } else {
                    CloudPanelSyncStatus.OFFLINE
                }
            )
        }
        if (online) {
            wasOffline = false
            _uiState.update { it.copy(errorState = null, isLoading = true) }
            _commands.tryEmit(WebCommand.Reload)
        } else {
            emitSnackbar("Still offline. Check Wi-Fi or mobile data.")
        }
    }

    fun showJsDialog(dialog: JsDialogState) {
        _uiState.value.jsDialog?.let { existing ->
            when (existing) {
                is JsDialogState.Alert -> existing.result.cancel()
                is JsDialogState.Confirm -> existing.result.cancel()
                is JsDialogState.Prompt -> existing.result.cancel()
            }
        }
        _uiState.update { it.copy(jsDialog = dialog) }
    }

    fun dismissJsDialog(confirmed: Boolean, promptInput: String = "") {
        val current = _uiState.value.jsDialog ?: return
        when (current) {
            is JsDialogState.Alert -> if (confirmed) current.result.confirm() else current.result.cancel()
            is JsDialogState.Confirm -> if (confirmed) current.result.confirm() else current.result.cancel()
            is JsDialogState.Prompt -> if (confirmed) current.result.confirm(promptInput) else current.result.cancel()
        }
        _uiState.update { it.copy(jsDialog = null) }
    }

    fun openPopupWebView(webView: WebView) {
        _uiState.value.popupWebView?.destroy()
        _uiState.update { it.copy(popupWebView = webView) }
    }

    fun closePopupWebView() {
        _uiState.value.popupWebView?.let { popup ->
            runCatching {
                popup.stopLoading()
                popup.destroy()
            }
        }
        _uiState.update { it.copy(popupWebView = null) }
    }

    fun requestExitConfirmation() {
        _uiState.update { it.copy(showExitDialog = true) }
    }

    fun dismissExitConfirmation() {
        _uiState.update { it.copy(showExitDialog = false) }
    }

    fun emitSnackbar(
        message: String,
        actionLabel: String? = null,
        fileUriString: String? = null,
        mimeType: String? = null
    ) {
        _snackbarEvents.tryEmit(
            SnackbarNotification(
                message = message,
                actionLabel = actionLabel,
                fileUriString = fileUriString,
                mimeType = mimeType
            )
        )
    }

    override fun onCleared() {
        super.onCleared()
        closePopupWebView()
        connectivityObserver.unregister()
    }
}
