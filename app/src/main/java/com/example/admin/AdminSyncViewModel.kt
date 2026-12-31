package com.example.admin

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.FirebaseSafety
import com.example.cloudconnect.BackendHealthReport
import com.example.cloudconnect.CloudAccountProfile
import com.example.cloudconnect.CloudBackupRecord
import com.example.cloudconnect.CloudBackendStateSnapshot
import com.example.cloudconnect.CloudConnectRepository
import com.example.cloudconnect.CloudConnectivityDiagnostic
import com.example.cloudconnect.CloudDeviceInfo
import com.example.cloudconnect.CloudSyncLogEntry
import com.example.cloudconnect.IspPanelConfig
import com.example.cloudconnect.PanelConnectOutcome
import com.example.cloudconnect.PanelTestOutcome
import com.example.cloudconnect.PanelTestUiState
import com.example.customer.LinkRequest
import com.example.customer.AdminSyncRepository
import com.example.customer.ComplaintStatus
import com.example.customer.ConnectionStatus
import com.example.customer.CustomerComplaint
import com.example.customer.ExtractedMainPanelSubscriber
import com.example.customer.FirestoreCacheManager
import com.example.customer.IspNotice
import com.example.customer.IspPublicConfig
import com.example.customer.MainPanelDomBridge
import com.example.customer.MfsPayment
import com.example.customer.PppoeEndpointSyncResult
import com.example.customer.ScreenShareSession
import com.example.customer.SupportChatMessage
import com.example.customer.SupportChatThread
import com.example.customer.SyncedSubscriber
import com.example.updater.ApkFileInspection
import com.example.updater.ApkUploadProgress
import com.example.updater.AppReleaseInfo
import com.example.updater.AppUpdateConstants
import com.example.updater.CentralAppReleaseStatus
import com.example.updater.CentralUpdateAdminClient
import com.example.updater.GitHubReleaseSnapshot
import com.example.updater.GitHubReleaseUpdater
import kotlinx.coroutines.async
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine

class AdminSyncViewModel(
    private val repository: AdminSyncRepository,
    private val cloudConnectRepository: CloudConnectRepository? = null
) : ViewModel() {

    private val _isAdminVerified = MutableStateFlow(false)
    val isAdminVerified: StateFlow<Boolean> = _isAdminVerified.asStateFlow()

    private val _isCheckingAdmin = MutableStateFlow(true)
    val isCheckingAdmin: StateFlow<Boolean> = _isCheckingAdmin.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _extractedRows = MutableStateFlow<List<ExtractedMainPanelSubscriber>>(emptyList())
    val extractedRows: StateFlow<List<ExtractedMainPanelSubscriber>> = _extractedRows.asStateFlow()

    private val _feedback = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val feedback: SharedFlow<String> = _feedback.asSharedFlow()

    val ispConfig: StateFlow<IspPublicConfig?> =
        repository.observeIspPublicConfig()
            .catch { error ->
                unwrapError("ispConfig", error)
                emit(null)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val syncedSubscribers: StateFlow<List<SyncedSubscriber>> =
        repository.observeSyncedSubscribers()
            .distinctUntilChanged()
            .catch { error ->
                unwrapError("subscribers", error)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val customerPayments: StateFlow<List<MfsPayment>> =
        repository.observeAllCustomerPayments()
            .catch { error ->
                unwrapError("payments", error)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val customerComplaints: StateFlow<List<CustomerComplaint>> =
        repository.observeAllCustomerComplaints()
            .catch { error ->
                unwrapError("complaints", error)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val supportChatThreads: StateFlow<List<SupportChatThread>> =
        repository.observeSupportChatThreads()
            .catch { error ->
                unwrapError("supportChats", error)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val screenShareSessions: StateFlow<List<ScreenShareSession>> =
        repository.observeAllScreenShareSessions()
            .catch { error ->
                unwrapError("screenShareSessions", error)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val appReleases: StateFlow<List<AppReleaseInfo>> =
        repository.observeAppReleases()
            .catch { error ->
                unwrapError("appReleases", error)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val notices: StateFlow<List<IspNotice>> =
        repository.observeNotices()
            .catch { error ->
                unwrapError("notices", error)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    private val verifiedAdminUidFlow = combine(
        FirebaseSafety.safeAuthStateFlow(),
        _isAdminVerified
    ) { user, isAdmin ->
        if (user != null && isAdmin) user.uid else ""
    }.distinctUntilChanged()

    private data class TimestampedCloudAccount(
        val account: CloudAccountProfile?,
        val observedAtMs: Long = 0L
    )

    private data class TimestampedCloudPanels(
        val panels: List<IspPanelConfig>?,
        val observedAtMs: Long = 0L
    )

    private val _serverCloudAccount = MutableStateFlow(TimestampedCloudAccount(null, 0L))
    private val _serverCloudPanels = MutableStateFlow(TimestampedCloudPanels(null, 0L))

    private val _isCloudSyncing = MutableStateFlow(false)
    val isCloudSyncing: StateFlow<Boolean> = _isCloudSyncing.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val firestoreCloudAccount = verifiedAdminUidFlow
        .flatMapLatest { uid ->
            if (uid.isBlank() || cloudConnectRepository == null) {
                flowOf(TimestampedCloudAccount(null, 0L))
            } else {
                cloudConnectRepository.observeCloudAccount(uid)
                    .map { acc -> TimestampedCloudAccount(acc, System.currentTimeMillis()) }
                    .onStart { emit(TimestampedCloudAccount(null, 0L)) }
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    val cloudAccount: StateFlow<CloudAccountProfile?> = combine(
        verifiedAdminUidFlow,
        firestoreCloudAccount,
        _serverCloudAccount
    ) { uid, fsState, srvState ->
        if (uid.isBlank()) null
        else mergeCloudAccount(fsState, srvState)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val firestoreCloudPanels = verifiedAdminUidFlow
        .flatMapLatest { uid ->
            if (uid.isBlank() || cloudConnectRepository == null) {
                flowOf(TimestampedCloudPanels(null, 0L))
            } else {
                cloudConnectRepository.observePanels(uid)
                    .map { list -> TimestampedCloudPanels(list, System.currentTimeMillis()) }
                    .onStart { emit(TimestampedCloudPanels(null, 0L)) }
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    val cloudPanels: StateFlow<List<IspPanelConfig>> = combine(
        verifiedAdminUidFlow,
        firestoreCloudPanels,
        _serverCloudPanels
    ) { uid, fsState, srvState ->
        if (uid.isBlank()) emptyList()
        else mergeCloudPanels(fsState, srvState)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val cloudDevices: StateFlow<List<CloudDeviceInfo>> = verifiedAdminUidFlow
        .flatMapLatest { uid ->
            if (uid.isBlank() || cloudConnectRepository == null) flowOf(emptyList())
            else cloudConnectRepository.observeDevices(uid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val cloudBackups: StateFlow<List<CloudBackupRecord>> = combine(
        verifiedAdminUidFlow,
        cloudAccount
    ) { uid, acc ->
        uid to acc?.activePanelId.orEmpty()
    }.distinctUntilChanged()
        .flatMapLatest { (uid, panelId) ->
            if (uid.isBlank() || panelId.isBlank() || cloudConnectRepository == null) flowOf(emptyList())
            else cloudConnectRepository.observeBackups(uid, panelId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val cloudSyncLogs: StateFlow<List<CloudSyncLogEntry>> = verifiedAdminUidFlow
        .flatMapLatest { uid ->
            if (uid.isBlank() || cloudConnectRepository == null) flowOf(emptyList())
            else cloudConnectRepository.observeSyncLogs(uid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _cloudBackendUrl = MutableStateFlow(cloudConnectRepository?.backendBaseUrl.orEmpty())
    val cloudBackendUrl: StateFlow<String> = _cloudBackendUrl.asStateFlow()

    private val _cloudBackendHealth = MutableStateFlow<BackendHealthReport?>(null)
    val cloudBackendHealth: StateFlow<BackendHealthReport?> = _cloudBackendHealth.asStateFlow()

    private val _cloudConnectivityDiagnostic = MutableStateFlow<CloudConnectivityDiagnostic?>(null)
    val cloudConnectivityDiagnostic: StateFlow<CloudConnectivityDiagnostic?> = _cloudConnectivityDiagnostic.asStateFlow()

    private val _panelTestState = MutableStateFlow<PanelTestUiState>(PanelTestUiState.Idle)
    val panelTestState: StateFlow<PanelTestUiState> = _panelTestState.asStateFlow()

    private val _panelConnectionError = MutableStateFlow<String?>(null)
    val panelConnectionError: StateFlow<String?> = _panelConnectionError.asStateFlow()

    val isCloudBackendConfigured: Boolean
        get() = cloudConnectRepository?.isBackendConfigured() == true

    val currentCloudDeviceId: String
        get() = cloudConnectRepository?.resolveCurrentDeviceId().orEmpty()

    private val _apkUploadProgress = MutableStateFlow<ApkUploadProgress?>(null)
    val apkUploadProgress: StateFlow<ApkUploadProgress?> = _apkUploadProgress.asStateFlow()

    private val _apkUploadError = MutableStateFlow<String?>(null)
    val apkUploadError: StateFlow<String?> = _apkUploadError.asStateFlow()

    private val _apkUploadSuccess = MutableStateFlow<String?>(null)
    val apkUploadSuccess: StateFlow<String?> = _apkUploadSuccess.asStateFlow()

    private val _inspectedApk = MutableStateFlow<ApkFileInspection?>(null)
    val inspectedApk: StateFlow<ApkFileInspection?> = _inspectedApk.asStateFlow()

    private val _githubSnapshot = MutableStateFlow<GitHubReleaseSnapshot?>(null)
    val githubSnapshot: StateFlow<GitHubReleaseSnapshot?> = _githubSnapshot.asStateFlow()

    private val _managerReleaseHistory = MutableStateFlow<CentralAppReleaseStatus?>(null)
    val managerReleaseHistory: StateFlow<CentralAppReleaseStatus?> = _managerReleaseHistory.asStateFlow()

    private val _careReleaseHistory = MutableStateFlow<CentralAppReleaseStatus?>(null)
    val careReleaseHistory: StateFlow<CentralAppReleaseStatus?> = _careReleaseHistory.asStateFlow()

    private val _activeChatThread = MutableStateFlow<SupportChatThread?>(null)
    val activeChatThread: StateFlow<SupportChatThread?> = _activeChatThread.asStateFlow()

    private val _isChatSending = MutableStateFlow(false)
    val isChatSending: StateFlow<Boolean> = _isChatSending.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val activeChatMessages: StateFlow<List<SupportChatMessage>> = _activeChatThread
        .flatMapLatest { thread ->
            if (thread == null) flowOf(emptyList())
            else repository.observeSupportChatMessages(thread.subscriberKey)
                .catch { error ->
                    unwrapError("chatMessages", error)
                    emit(emptyList())
                }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _activeScreenViewerKey = MutableStateFlow<String?>(null)
    val activeScreenViewerKey: StateFlow<String?> = _activeScreenViewerKey.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val activeScreenViewerSession: StateFlow<ScreenShareSession?> = _activeScreenViewerKey
        .flatMapLatest { key ->
            if (key.isNullOrBlank()) flowOf(null)
            else repository.observeScreenShareSession(key)
                .catch { error ->
                    unwrapError("screenViewer", error)
                    emit(null)
                }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun openSupportChat(thread: SupportChatThread) {
        _activeChatThread.value = thread
        viewModelScope.launch(Dispatchers.IO) {
            repository.markChatReadByAdmin(thread.subscriberKey)
        }
    }

    fun closeSupportChat() {
        _activeChatThread.value = null
    }

    fun sendAdminChatReply(text: String) {
        val thread = _activeChatThread.value ?: return
        if (_isChatSending.value) return
        val subscriber = SyncedSubscriber(
            subscriberKey = thread.subscriberKey,
            subscriberId = thread.subscriberId,
            customerName = thread.customerName,
            linkedUserId = thread.linkedUserId
        )
        viewModelScope.launch(Dispatchers.IO) {
            _isChatSending.value = true
            val res = repository.sendAdminChatMessage(subscriber, text)
            _isChatSending.value = false
            res.onFailure { err ->
                _feedback.tryEmit(err.message ?: "Failed to send message.")
            }
        }
    }

    fun openScreenViewer(subscriberKey: String) {
        _activeScreenViewerKey.value = subscriberKey
    }

    fun closeScreenViewer() {
        _activeScreenViewerKey.value = null
    }

    fun requestScreenShareFromThread(subscriberKey: String, subscriberId: String, customerName: String, linkedUserId: String) {
        val subscriber = SyncedSubscriber(
            subscriberKey = subscriberKey,
            subscriberId = subscriberId,
            customerName = customerName,
            linkedUserId = linkedUserId
        )
        _activeScreenViewerKey.value = subscriberKey
        viewModelScope.launch(Dispatchers.IO) {
            repository.requestRemoteScreenShare(subscriber)
                .onSuccess { _feedback.tryEmit("Screen share request sent to $subscriberId.") }
                .onFailure { err -> _feedback.tryEmit(err.message ?: "Failed to request screen share.") }
        }
    }

    fun endScreenShare(subscriberKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.endRemoteScreenShare(subscriberKey)
                .onSuccess { _feedback.tryEmit("Remote screen share ended.") }
                .onFailure { err -> _feedback.tryEmit(err.message ?: "Failed to end screen share.") }
        }
    }

    fun refreshAdminStatus(user: FirebaseUser?) {
        viewModelScope.launch {
            _isCheckingAdmin.value = true
            val verified = repository.verifyAdminStatus(user)
            _isAdminVerified.value = verified
            _isCheckingAdmin.value = false
            val ccRepo = cloudConnectRepository
            if (verified && user != null && ccRepo != null) {
                _cloudBackendUrl.value = ccRepo.backendBaseUrl
                val fsBootstrapRes = ccRepo.bootstrapAccountAndRegisterDevice(user)
                if (fsBootstrapRes.isFailure) {
                    val errText = fsBootstrapRes.exceptionOrNull()?.message ?: "Firestore account setup failed."
                    Log.w("AdminSyncViewModel", "Firestore bootstrapAccountAndRegisterDevice failed: $errText")
                    if (!ccRepo.isBackendConfigured()) {
                        _feedback.tryEmit("Cloud account setup failed: $errText")
                    }
                }
                if (ccRepo.isBackendConfigured()) {
                    refreshCloudStateFromBackendInternal(
                        ccRepo = ccRepo,
                        bootstrapIfNeeded = true,
                        surfaceFailure = true
                    )
                }
            } else {
                _serverCloudAccount.value = TimestampedCloudAccount(null, 0L)
                _serverCloudPanels.value = TimestampedCloudPanels(null, 0L)
                _cloudConnectivityDiagnostic.value = null
            }
        }
    }

    fun refreshCloudStateFromBackend(bootstrapIfNeeded: Boolean = false) {
        val ccRepo = cloudConnectRepository ?: return
        if (!ccRepo.isBackendConfigured()) return
        viewModelScope.launch {
            refreshCloudStateFromBackendInternal(
                ccRepo = ccRepo,
                bootstrapIfNeeded = bootstrapIfNeeded,
                surfaceFailure = true
            )
        }
    }

    private suspend fun refreshCloudStateFromBackendInternal(
        ccRepo: CloudConnectRepository,
        bootstrapIfNeeded: Boolean,
        surfaceFailure: Boolean = false
    ) {
        ccRepo.fetchLiveBackendCloudState(bootstrapIfNeeded = bootstrapIfNeeded)
            .onSuccess { snapshot ->
                applyBackendStateSnapshot(snapshot)
            }
            .onFailure { err ->
                val message = err.message?.takeIf { it.isNotBlank() }
                    ?: "Cloud Connect status check failed."
                Log.w("AdminSyncViewModel", "refreshCloudStateFromBackend failed: $message")
                if (surfaceFailure) {
                    val prev = _cloudConnectivityDiagnostic.value
                    _cloudConnectivityDiagnostic.value = CloudConnectivityDiagnostic(
                        urlConfigured = ccRepo.isBackendConfigured(),
                        backendUrl = ccRepo.backendBaseUrl,
                        healthReachable = prev?.healthReachable ?: false,
                        vaultConfigured = prev?.vaultConfigured ?: false,
                        authVerified = false,
                        statusApiReachable = false,
                        adminAuthorized = false,
                        role = prev?.role.orEmpty(),
                        activePanelId = prev?.activePanelId.orEmpty(),
                        syncStatus = prev?.syncStatus ?: "DISCONNECTED",
                        connectionStatus = prev?.connectionStatus ?: "DISCONNECTED",
                        lastSyncStatus = prev?.lastSyncStatus ?: "IDLE",
                        errorMessage = message
                    )
                    _feedback.tryEmit("Cloud Connect error: $message")
                }
            }
    }

    private fun applyBackendStateSnapshot(snapshot: CloudBackendStateSnapshot) {
        val nowMs = System.currentTimeMillis()
        _serverCloudAccount.value = TimestampedCloudAccount(snapshot.account, nowMs)
        _serverCloudPanels.value = TimestampedCloudPanels(snapshot.panels, nowMs)
        _cloudConnectivityDiagnostic.value = snapshot.diagnostic
    }

    private fun mergeCloudAccount(
        fsState: TimestampedCloudAccount,
        srvState: TimestampedCloudAccount
    ): CloudAccountProfile? {
        val fs = fsState.account
        val srv = srvState.account
        if (fs == null) return srv
        if (srv == null) return fs
        if (fs.activePanelId == srv.activePanelId) {
            val preferSrv = srvState.observedAtMs >= fsState.observedAtMs
            val primary = if (preferSrv) srv else fs
            val secondary = if (preferSrv) fs else srv
            return primary.copy(
                displayName = primary.displayName.ifBlank { secondary.displayName },
                connectionStatus = primary.connectionStatus.ifBlank { secondary.connectionStatus },
                lastSyncStatus = primary.lastSyncStatus.ifBlank { secondary.lastSyncStatus },
                cloudConnectState = primary.cloudConnectState.ifBlank { secondary.cloudConnectState },
                dataHealth = primary.dataHealth.ifBlank { secondary.dataHealth },
                sessionState = primary.sessionState.ifBlank { secondary.sessionState },
                syncErrorMessage = primary.syncErrorMessage.ifBlank { secondary.syncErrorMessage },
                lastSyncAtMs = maxOf(primary.lastSyncAtMs, secondary.lastSyncAtMs),
                lastBackupAtMs = maxOf(primary.lastBackupAtMs, secondary.lastBackupAtMs)
            )
        }
        return if (srvState.observedAtMs >= fsState.observedAtMs) srv else fs
    }

    private fun mergeCloudPanels(
        fsState: TimestampedCloudPanels,
        srvState: TimestampedCloudPanels
    ): List<IspPanelConfig> {
        val fs = fsState.panels
        val srv = srvState.panels
        if (fs == null) return srv.orEmpty()
        if (srv == null) return fs
        if (fs.isEmpty() && srv.isNotEmpty() && srvState.observedAtMs >= fsState.observedAtMs) {
            return srv
        }
        return if (srvState.observedAtMs >= fsState.observedAtMs) srv else fs
    }

    fun verifyAndSaveCloudBackendUrl(rawUrl: String) {
        val ccRepo = cloudConnectRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                ccRepo.verifyAndSaveBackendUrl(rawUrl).fold(
                    onSuccess = { report ->
                        _cloudBackendUrl.value = report.baseUrl
                        _cloudBackendHealth.value = report
                        val diag = ccRepo.runLiveConnectivityDiagnostic().getOrNull()
                        if (diag != null) _cloudConnectivityDiagnostic.value = diag
                        refreshCloudStateFromBackendInternal(ccRepo, bootstrapIfNeeded = true)
                        val fullyVerified = diag != null &&
                            diag.healthReachable &&
                            diag.authVerified &&
                            diag.statusApiReachable &&
                            diag.adminAuthorized &&
                            diag.vaultConfigured
                        if (fullyVerified) {
                            _feedback.tryEmit(
                                "Cloud Backend, Status API, Admin Auth & AES-256-GCM Vault verified (${report.region})."
                            )
                        } else {
                            val detail = diag?.errorMessage?.takeIf { it.isNotBlank() }
                                ?: "Health=${diag?.healthReachable ?: report.ok}, Status API=${diag?.statusApiReachable ?: false}, Admin=${diag?.adminAuthorized ?: false}, Vault=${diag?.vaultConfigured ?: report.vaultConfigured}"
                            _feedback.tryEmit(
                                "Backend health checked, but full Cloud Connect verification is incomplete. $detail"
                            )
                        }
                    },
                    onFailure = { err ->
                        _cloudBackendHealth.value = null
                        _feedback.tryEmit(err.message ?: "Cloud Backend verification failed.")
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearCloudBackendUrl() {
        val ccRepo = cloudConnectRepository ?: return
        ccRepo.clearCustomBackendUrl()
        _cloudBackendUrl.value = ccRepo.backendBaseUrl
        _cloudBackendHealth.value = null
        _cloudConnectivityDiagnostic.value = null
        _feedback.tryEmit("Cleared custom Cloud Backend URL.")
    }

    fun runCloudConnectivityDiagnostic() {
        val ccRepo = cloudConnectRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                ccRepo.runLiveConnectivityDiagnostic().fold(
                    onSuccess = { diag ->
                        _cloudConnectivityDiagnostic.value = diag
                        refreshCloudStateFromBackendInternal(ccRepo, bootstrapIfNeeded = false)
                        if (diag.healthReachable && diag.authVerified && diag.statusApiReachable && diag.adminAuthorized && diag.vaultConfigured) {
                            _feedback.tryEmit("Cloud Backend, Admin Auth & AES-256-GCM Vault verified.")
                        } else {
                            _feedback.tryEmit(
                                diag.errorMessage.ifBlank {
                                    "Cloud check incomplete: Health=${diag.healthReachable}, Vault=${diag.vaultConfigured}, Auth=${diag.authVerified}"
                                }
                            )
                        }
                    },
                    onFailure = { err ->
                        _feedback.tryEmit(err.message ?: "Connectivity check failed.")
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearPanelTestState() {
        _panelTestState.value = PanelTestUiState.Idle
    }

    fun clearPanelConnectionError() {
        _panelConnectionError.value = null
    }

    fun testCloudPanelConnection(
        panelUrl: String,
        username: String,
        password: String,
        apiKey: String
    ) {
        val ccRepo = cloudConnectRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            _panelTestState.value = PanelTestUiState.Testing(panelUrl.trim())
            try {
                val outcome: PanelTestOutcome = ccRepo.testPanelConnection(panelUrl, username, password, apiKey)
                _panelTestState.value = PanelTestUiState.Result(outcome)
                _feedback.tryEmit("${outcome.statusLabel}: ${outcome.message}")
            } catch (e: CancellationException) {
                _panelTestState.value = PanelTestUiState.Idle
                throw e
            } catch (e: Exception) {
                val fallback = PanelTestOutcome(
                    authenticated = false,
                    code = "BACKEND_API_ERROR",
                    statusLabel = "Backend/API Error",
                    failedStep = "CLIENT_REQUEST",
                    message = e.message ?: "Panel connection test failed."
                )
                _panelTestState.value = PanelTestUiState.Result(fallback)
                _feedback.tryEmit("${fallback.statusLabel}: ${fallback.message}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun connectOrReplaceCloudPanel(
        panelName: String,
        panelUrl: String,
        username: String,
        password: String,
        apiKey: String,
        onSuccess: () -> Unit
    ) {
        val ccRepo = cloudConnectRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            _panelConnectionError.value = null
            try {
                ccRepo.connectOrReplacePanel(panelName, panelUrl, username, password, apiKey).fold(
                    onSuccess = { outcome: PanelConnectOutcome ->
                        // Always refresh backend status so Cloud Connect UI updates immediately even if Firestore cache lags.
                        refreshCloudStateFromBackendInternal(ccRepo, bootstrapIfNeeded = false)
                        if (outcome.connectionStatus == "AUTH_REQUIRED" ||
                            outcome.cloudConnectState == "SESSION_EXPIRED" ||
                            outcome.cloudConnectState == "AUTH_REQUIRED"
                        ) {
                            _panelConnectionError.value = outcome.initialSyncError.ifBlank {
                                if (outcome.cloudConnectState == "SESSION_EXPIRED") {
                                    "ISP Panel session expired. Re-enter credentials to establish a new session."
                                } else {
                                    "Panel saved in vault, but ISP Panel authentication is required."
                                }
                            }
                        } else {
                            _panelConnectionError.value = null
                        }
                        val message = when {
                            outcome.cloudConnectState == "SESSION_EXPIRED" ->
                                "ISP Panel session expired during initial sync: ${outcome.initialSyncError}"
                            outcome.connectionStatus == "AUTH_REQUIRED" ->
                                "Panel connected in vault, but panel authentication is required: ${outcome.initialSyncError}"
                            outcome.initialSyncStatus == "FAILED" ->
                                "ISP Panel connected & encrypted in Cloud Vault (${outcome.syncedCount} subscribers probed). Initial sync failed: ${outcome.initialSyncError.ifBlank { "Transient sync error; tap Cloud Sync Now to retry." }}"
                            outcome.initialSyncStatus == "PARTIAL" ->
                                "ISP Panel connected & encrypted in Cloud Vault (${outcome.syncedCount} subscribers, ${outcome.onlineCount} online). Initial sync was PARTIAL: ${outcome.initialSyncError.ifBlank { "Monitoring data incomplete; previous valid state preserved." }}"
                            else ->
                                "${outcome.verificationMessage} (${outcome.syncedCount} synced, ${outcome.onlineCount} online)"
                        }
                        _feedback.tryEmit(message)
                        onSuccess()
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "Failed to verify & connect ISP Panel."
                        _panelConnectionError.value = msg
                        refreshCloudStateFromBackendInternal(ccRepo, bootstrapIfNeeded = false)
                        _feedback.tryEmit(msg)
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun switchCloudPanel(panelId: String) {
        val ccRepo = cloudConnectRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                ccRepo.switchActivePanel(panelId).fold(
                    onSuccess = {
                        refreshCloudStateFromBackendInternal(ccRepo, bootstrapIfNeeded = false)
                        _feedback.tryEmit("Switched active Cloud Connect panel.")
                    },
                    onFailure = { err -> _feedback.tryEmit(err.message ?: "Failed to switch panel.") }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun disconnectCloudPanel(panelId: String) {
        val ccRepo = cloudConnectRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                ccRepo.disconnectPanel(panelId).fold(
                    onSuccess = {
                        refreshCloudStateFromBackendInternal(ccRepo, bootstrapIfNeeded = false)
                        _feedback.tryEmit("ISP Panel disconnected and vault entry wiped.")
                    },
                    onFailure = { err -> _feedback.tryEmit(err.message ?: "Failed to disconnect panel.") }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun triggerCloudServerSync() {
        val ccRepo = cloudConnectRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            _isCloudSyncing.value = true
            try {
                ccRepo.triggerServerSync(cloudAccount.value?.activePanelId).fold(
                    onSuccess = { msg ->
                        refreshCloudStateFromBackendInternal(ccRepo, bootstrapIfNeeded = false)
                        _feedback.tryEmit(msg)
                    },
                    onFailure = { err ->
                        refreshCloudStateFromBackendInternal(ccRepo, bootstrapIfNeeded = false)
                        _feedback.tryEmit(err.message ?: "Cloud worker sync failed.")
                    }
                )
            } finally {
                _isCloudSyncing.value = false
                _isBusy.value = false
            }
        }
    }

    fun createCloudBackup() {
        val ccRepo = cloudConnectRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                ccRepo.createCloudBackup(cloudAccount.value?.activePanelId).fold(
                    onSuccess = { msg ->
                        refreshCloudStateFromBackendInternal(ccRepo, bootstrapIfNeeded = false)
                        _feedback.tryEmit(msg)
                    },
                    onFailure = { err -> _feedback.tryEmit(err.message ?: "Cloud backup failed.") }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun restoreCloudBackup(panelId: String, backupId: String) {
        val ccRepo = cloudConnectRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                ccRepo.restoreCloudBackup(panelId, backupId).fold(
                    onSuccess = { msg ->
                        refreshCloudStateFromBackendInternal(ccRepo, bootstrapIfNeeded = false)
                        _feedback.tryEmit(msg)
                    },
                    onFailure = { err -> _feedback.tryEmit(err.message ?: "Cloud backup restore failed.") }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun revokeCloudDevice(deviceId: String) {
        val ccRepo = cloudConnectRepository ?: return
        val uid = FirebaseSafety.safeCurrentUser()?.uid ?: return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                ccRepo.revokeDevice(uid, deviceId).fold(
                    onSuccess = { _feedback.tryEmit("Device revoked. It will sign out automatically.") },
                    onFailure = { err -> _feedback.tryEmit(err.message ?: "Failed to revoke device.") }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun deleteCloudAccountData(onDeleted: () -> Unit = {}) {
        val ccRepo = cloudConnectRepository ?: return
        val uid = FirebaseSafety.safeCurrentUser()?.uid ?: return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                ccRepo.deleteAllCloudAccountData(uid).fold(
                    onSuccess = {
                        _serverCloudAccount.value = TimestampedCloudAccount(null, System.currentTimeMillis())
                        _serverCloudPanels.value = TimestampedCloudPanels(emptyList(), System.currentTimeMillis())
                        _feedback.tryEmit("All Cloud Connect account data, backups, and vault entries deleted.")
                        onDeleted()
                    },
                    onFailure = { err ->
                        _feedback.tryEmit(err.message ?: "Failed to delete cloud account data.")
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun onWebExtractionResult(rawJson: String?) {
        val parsed = MainPanelDomBridge.parseExtractedSubscribersJson(rawJson)
        _extractedRows.value = parsed
        if (parsed.isEmpty()) {
            _feedback.tryEmit("No subscriber table detected on this page. Open your Main Panel Clients / Billing list first, then tap Capture.")
        } else {
            _feedback.tryEmit("Captured ${parsed.size} subscriber(s) from the open Main Panel table.")
        }
    }

    fun clearExtractedRows() {
        _extractedRows.value = emptyList()
    }

    fun syncCapturedRows(defaultPassword: String) {
        val rows = _extractedRows.value
        if (rows.isEmpty()) {
            _feedback.tryEmit("Capture subscribers from the Main Panel page first.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val result = repository.syncExtractedSubscribersSmartBatch(rows, defaultPassword)
                result.fold(
                    onSuccess = { summary ->
                        _extractedRows.value = emptyList()
                        val message = when {
                            summary.updatedExisting > 0 && summary.addedNew > 0 ->
                                "Synced ${summary.totalSynced} subscriber(s): ${summary.updatedExisting} updated, ${summary.addedNew} new."
                            summary.updatedExisting > 0 ->
                                "Updated ${summary.updatedExisting} existing subscriber(s) in-place."
                            else ->
                                "Synced ${summary.totalSynced} subscriber(s) to Customer Portal cloud directory."
                        }
                        _feedback.tryEmit(message)
                    },
                    onFailure = { e ->
                        _feedback.tryEmit(e.message ?: "Failed to sync captured subscribers.")
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun applyPortalPasswordToUnclaimed(password: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.applyPortalPasswordToUnclaimed(password)
            _isBusy.value = false
            result.fold(
                onSuccess = { count ->
                    _feedback.tryEmit("Applied portal password to $count auto-synced subscriber(s).")
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to apply portal password.")
                }
            )
        }
    }

    fun saveSingleSubscriber(
        subscriberId: String,
        pppoePassword: String,
        customerName: String,
        phoneNumber: String,
        packageName: String,
        monthlyFeeText: String,
        dueAmountText: String,
        billingCycle: String,
        connectionStatus: ConnectionStatus,
        onSuccess: () -> Unit
    ) {
        val monthly = monthlyFeeText.trim().toLongOrNull()
        val due = dueAmountText.trim().toLongOrNull()
        if (monthly == null || due == null) {
            _feedback.tryEmit("Enter valid numeric monthly fee and due amount.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.upsertSyncedSubscriber(
                subscriberId = subscriberId,
                pppoePassword = pppoePassword,
                customerName = customerName,
                phoneNumber = phoneNumber,
                packageName = packageName,
                monthlyFeeBdt = monthly,
                dueAmountBdt = due,
                billingCycle = billingCycle,
                connectionStatus = connectionStatus
            )
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Synced $subscriberId to Customer Portal.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to sync subscriber.")
                }
            )
        }
    }

    fun saveIspConfig(
        existing: IspPublicConfig?,
        ispName: String,
        bkashNumber: String,
        nagadNumber: String,
        rocketNumber: String,
        supportNotice: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.saveIspPublicConfig(
                existing = existing,
                ispName = ispName,
                bkashNumber = bkashNumber,
                nagadNumber = nagadNumber,
                rocketNumber = rocketNumber,
                supportNotice = supportNotice
            )
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Published ISP bKash/Nagad/Rocket wallet numbers to all customers.")
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to save ISP wallet settings.")
                }
            )
        }
    }

    fun approveCustomerPayment(payment: MfsPayment) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.adminVerifyCustomerPayment(payment)
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Verified TxnID ${payment.transactionId} & cleared subscriber due balance.")
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to verify payment.")
                }
            )
        }
    }

    fun rejectCustomerPayment(payment: MfsPayment, reason: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.adminRejectCustomerPayment(payment, reason)
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Rejected TxnID ${payment.transactionId}; customer due balance remains unchanged.")
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to reject payment.")
                }
            )
        }
    }

    fun updateComplaintStatus(complaint: CustomerComplaint, newStatus: ComplaintStatus) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.adminUpdateComplaintStatus(complaint, newStatus)
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Ticket updated to ${newStatus.label}.")
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to update complaint status.")
                }
            )
        }
    }

    fun observeLinkRequests(isAdmin: Boolean) =
        if (isAdmin) repository.observeLinkRequests() else flowOf(emptyList<LinkRequest>())

    fun approveLinkRequest(request: LinkRequest) = decideLinkRequest("Account linked.") {
        repository.adminApproveLinkRequest(request)
    }

    fun rejectLinkRequest(request: LinkRequest) = decideLinkRequest("Request rejected.") {
        repository.adminRejectLinkRequest(request)
    }

    private fun decideLinkRequest(done: String, action: suspend () -> Result<Unit>) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = action()
            _isBusy.value = false
            _feedback.tryEmit(result.fold({ done }, { it.message ?: "Could not update the request." }))
        }
    }

    fun unlinkCustomerGoogleAccount(subscriber: SyncedSubscriber) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.adminUnlinkSubscriberDevice(subscriber)
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Device link reset for ${subscriber.subscriberId}. The customer can now send a new link request.")
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to reset customer link.")
                }
            )
        }
    }

    fun deleteSingleSubscriber(subscriber: SyncedSubscriber) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val result = repository.adminDeleteSingleSubscriber(subscriber.subscriberKey)
                result.fold(
                    onSuccess = {
                        _feedback.tryEmit("Deleted ${subscriber.subscriberId} from Cloud Sync & local cache.")
                    },
                    onFailure = { e ->
                        _feedback.tryEmit(e.message ?: "Failed to delete ${subscriber.subscriberId}.")
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearAllSubscribersAndOptionalResync(
        onFreshResync: (suspend () -> PppoeEndpointSyncResult)? = null
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val message = executeClearAllOrSafeResync(
                    deleteAllSubscribers = { repository.adminDeleteAllSubscribers() },
                    onFreshResync = onFreshResync
                )
                _feedback.tryEmit(message)
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun syncLocalCapturedToCloud() {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val outcome = repository.syncLocalBridgeToCloud()
                when {
                    outcome.needsAdminAuth -> {
                        _feedback.tryEmit("Sign in with Admin Google Account to upload captured subscribers.")
                    }
                    outcome.errorMessage != null -> {
                        _feedback.tryEmit(outcome.errorMessage)
                    }
                    outcome.uploadedSubscribers > 0 -> {
                        _feedback.tryEmit("Uploaded ${outcome.uploadedSubscribers} captured subscriber(s) to Rocket Care Cloud.")
                    }
                    else -> {
                        _feedback.tryEmit("All captured subscribers are already up to date in Cloud.")
                    }
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun setInspectedApk(inspection: ApkFileInspection?) {
        _inspectedApk.value = inspection
        if (inspection != null) {
            _apkUploadError.value = null
            _apkUploadSuccess.value = null
        }
    }

    fun clearApkUploadFeedback() {
        _apkUploadError.value = null
        _apkUploadSuccess.value = null
    }

    fun resetUploadQueueCache(context: Context) {
        if (_apkUploadProgress.value != null) return
        viewModelScope.launch {
            _isBusy.value = true
            _apkUploadError.value = null
            _apkUploadSuccess.value = null
            try {
                val res = FirestoreCacheManager.clearLocalPersistenceCache(context)
                res.fold(
                    onSuccess = {
                        val msg = "Cleared local Firestore upload queue. You can retry Push Cloud Update cleanly now."
                        _apkUploadSuccess.value = msg
                        _feedback.tryEmit(msg)
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "Could not reset local cache queue."
                        _apkUploadError.value = msg
                        _feedback.tryEmit(msg)
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun publishChunkedApkRelease(
        appId: String,
        appName: String,
        packageName: String,
        versionCodeText: String,
        versionName: String,
        releaseNotes: String,
        isMandatory: Boolean,
        apkFile: File,
        apkSha256: String,
        onSuccess: () -> Unit
    ) {
        val versionCode = versionCodeText.trim().toIntOrNull()
        if (versionCode == null || versionCode < 1) {
            val msg = "Enter a valid numeric Version Code (e.g., 2)."
            _apkUploadError.value = msg
            _feedback.tryEmit(msg)
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _apkUploadError.value = null
            _apkUploadSuccess.value = null
            _apkUploadProgress.value = ApkUploadProgress(0, 1, "Preparing cloud package…")
            try {
                val res = repository.publishChunkedApkRelease(
                    appId = appId,
                    appName = appName,
                    packageName = packageName,
                    versionCode = versionCode,
                    versionName = versionName,
                    releaseNotes = releaseNotes,
                    isMandatory = isMandatory,
                    apkFile = apkFile,
                    apkSha256 = apkSha256,
                    onProgress = { progress -> _apkUploadProgress.value = progress }
                )
                res.fold(
                    onSuccess = { published ->
                        _inspectedApk.value = null
                        CentralUpdateAdminClient.publishMetadataToCentralBackend(published)
                        val msg = "Cloud update pushed for ${published.appName} v${published.versionName} (Code ${published.versionCode})! All previously installed lower-version apps will now show the update popup and Updates section."
                        _apkUploadSuccess.value = msg
                        _feedback.tryEmit(msg)
                        onSuccess()
                    },
                    onFailure = { e ->
                        val msg = e.message ?: "Failed to push cloud APK update."
                        _apkUploadError.value = msg
                        _feedback.tryEmit(msg)
                    }
                )
            } finally {
                _apkUploadProgress.value = null
                _isBusy.value = false
            }
        }
    }

    fun publishDirectHttpsRelease(
        appId: String,
        appName: String,
        packageName: String,
        versionCodeText: String,
        versionName: String,
        releaseNotes: String,
        apkDownloadUrl: String,
        apkSizeMbText: String,
        apkSha256: String,
        isMandatory: Boolean,
        onSuccess: () -> Unit
    ) {
        val versionCode = versionCodeText.trim().toIntOrNull()
        if (versionCode == null || versionCode < 1) {
            val msg = "Enter a valid numeric Version Code (e.g., 2)."
            _apkUploadError.value = msg
            _feedback.tryEmit(msg)
            return
        }
        val sizeBytes = apkSizeMbText.trim().toDoubleOrNull()?.let { (it * 1024.0 * 1024.0).toLong() } ?: 0L
        viewModelScope.launch {
            _isBusy.value = true
            _apkUploadError.value = null
            _apkUploadSuccess.value = null
            try {
                val res = repository.publishDirectHttpsRelease(
                    appId = appId,
                    appName = appName,
                    packageName = packageName,
                    versionCode = versionCode,
                    versionName = versionName,
                    releaseNotes = releaseNotes,
                    apkDownloadUrl = apkDownloadUrl,
                    apkSizeBytes = sizeBytes,
                    apkSha256 = apkSha256,
                    isMandatory = isMandatory
                )
                res.fold(
                    onSuccess = { published ->
                        CentralUpdateAdminClient.publishMetadataToCentralBackend(published)
                        val msg = "In-app update published for ${published.appName} v${published.versionName} (Code ${published.versionCode})."
                        _apkUploadSuccess.value = msg
                        _feedback.tryEmit(msg)
                        onSuccess()
                    },
                    onFailure = { e ->
                        val msg = e.message ?: "Failed to publish release."
                        _apkUploadError.value = msg
                        _feedback.tryEmit(msg)
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun syncFromGitHubReleases(
        context: Context,
        rawRepo: String,
        pushToCloud: Boolean,
        forceMandatory: Boolean
    ) {
        val normalized = GitHubReleaseUpdater.normalizeGitHubRepo(rawRepo)
        if (normalized == null) {
            val msg = "Enter a valid GitHub repository (e.g. username/rocket-isp or https://github.com/username/rocket-isp)."
            _apkUploadError.value = msg
            _feedback.tryEmit(msg)
            return
        }
        GitHubReleaseUpdater.saveGitHubRepo(context, normalized)
        viewModelScope.launch {
            _isBusy.value = true
            _apkUploadError.value = null
            _apkUploadSuccess.value = null
            try {
                val trackedCare = _careReleaseHistory.value?.current
                val res = GitHubReleaseUpdater.fetchLatestGitHubSnapshot(
                    repo = normalized,
                    currentCareCode = trackedCare?.versionCode ?: 0,
                    currentCareName = trackedCare?.versionName?.ifBlank { "1.0.0" } ?: "1.0.0",
                    currentManagerCode = com.example.BuildConfig.VERSION_CODE,
                    currentManagerName = com.example.BuildConfig.VERSION_NAME
                )
                val snapshot = res.getOrElse { err ->
                    val msg = err.message ?: "Failed to read latest release from github.com/$normalized."
                    _apkUploadError.value = msg
                    _feedback.tryEmit(msg)
                    return@launch
                }
                _githubSnapshot.value = snapshot
                val foundApps = listOfNotNull(snapshot.careRelease, snapshot.managerRelease)
                if (foundApps.isEmpty()) {
                    val msg = "GitHub release '${snapshot.tagName}' has no matching RocketCare.apk or RocketISPManager.apk assets yet."
                    _apkUploadError.value = msg
                    _feedback.tryEmit(msg)
                    return@launch
                }

                if (!pushToCloud) {
                    val summary = foundApps.joinToString(", ") {
                        "${it.appName} v${it.versionName} (${it.versionCode})"
                    }
                    val msg = "Found GitHub Release ${snapshot.tagName}: $summary"
                    _apkUploadSuccess.value = msg
                    _feedback.tryEmit(msg)
                    return@launch
                }

                val bundleTag = GitHubReleaseUpdater.encodeGitHubBundleId(normalized)
                val publishedLabels = mutableListOf<String>()
                for (release in foundApps) {
                    val pushRes = repository.publishDirectHttpsRelease(
                        appId = release.appId,
                        appName = release.appName,
                        packageName = release.packageName,
                        versionCode = release.versionCode,
                        versionName = release.versionName,
                        releaseNotes = release.releaseNotes,
                        apkDownloadUrl = release.apkDownloadUrl,
                        apkSizeBytes = release.apkSizeBytes,
                        apkSha256 = release.apkSha256,
                        isMandatory = forceMandatory || release.isMandatory,
                        packageBundleId = bundleTag
                    )
                    pushRes.onSuccess { pushed ->
                        CentralUpdateAdminClient.publishMetadataToCentralBackend(
                            release = release.copy(isMandatory = forceMandatory || release.isMandatory),
                            releaseTag = release.releaseTag,
                            minSupportedVersionCode = release.minSupportedVersionCode,
                            context = context
                        )
                        publishedLabels += "${pushed.appName} v${pushed.versionName} (${pushed.versionCode})"
                    }.onFailure { err ->
                        val msg = err.message ?: "Failed to publish ${release.appName} release to cloud."
                        _apkUploadError.value = msg
                        _feedback.tryEmit(msg)
                        return@launch
                    }
                }
                refreshCentralReleaseHistory(context)
                val msg = "Synced GitHub ($normalized) -> Cloud! Pushed: ${publishedLabels.joinToString(" & ")}. All installed apps will update automatically inside the app."
                _apkUploadSuccess.value = msg
                _feedback.tryEmit(msg)
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun refreshCentralReleaseHistory(context: Context) {
        viewModelScope.launch {
            val db = FirestoreCacheManager.getFirestoreOrNull(context)
            val mgrDeferred = async {
                CentralUpdateAdminClient.fetchReleaseHistory(AppUpdateConstants.APP_ID_MANAGER, db, context)
            }
            val careDeferred = async {
                CentralUpdateAdminClient.fetchReleaseHistory(AppUpdateConstants.APP_ID_CARE, db, context)
            }
            mgrDeferred.await().onSuccess { _managerReleaseHistory.value = it }
            careDeferred.await().onSuccess { _careReleaseHistory.value = it }
        }
    }

    fun updateCentralReleaseStatus(
        context: Context,
        appId: String,
        enabled: Boolean? = null,
        mandatory: Boolean? = null,
        minSupportedVersionCode: Int? = null
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _apkUploadError.value = null
            _apkUploadSuccess.value = null
            try {
                val db = FirestoreCacheManager.getFirestoreOrNull(context)
                CentralUpdateAdminClient.updateReleaseStatus(
                    appId = appId,
                    db = db,
                    enabled = enabled,
                    mandatory = mandatory,
                    minSupportedVersionCode = minSupportedVersionCode,
                    context = context
                ).fold(
                    onSuccess = { msg ->
                        _apkUploadSuccess.value = msg
                        _feedback.tryEmit(msg)
                        refreshCentralReleaseHistory(context)
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "Failed to update release status."
                        _apkUploadError.value = msg
                        _feedback.tryEmit(msg)
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun rollbackCentralRelease(
        context: Context,
        appId: String,
        targetVersionId: String,
        newVersionCodeText: String = "",
        newVersionName: String = "",
        reason: String = "Admin rollback"
    ) {
        val parsedNewCode = newVersionCodeText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
        viewModelScope.launch {
            _isBusy.value = true
            _apkUploadError.value = null
            _apkUploadSuccess.value = null
            try {
                val db = FirestoreCacheManager.getFirestoreOrNull(context)
                CentralUpdateAdminClient.rollbackRelease(
                    appId = appId,
                    db = db,
                    targetVersionId = targetVersionId,
                    newVersionCode = parsedNewCode,
                    newVersionName = newVersionName.takeIf { it.isNotBlank() },
                    reason = reason.ifBlank { "Admin rollback" },
                    context = context
                ).fold(
                    onSuccess = { outcome ->
                        val msg = "${outcome.mode}: ${outcome.guidance}"
                        _apkUploadSuccess.value = msg
                        _feedback.tryEmit(msg)
                        refreshCentralReleaseHistory(context)
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "Rollback failed."
                        _apkUploadError.value = msg
                        _feedback.tryEmit(msg)
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun deleteAppRelease(appId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            _apkUploadError.value = null
            _apkUploadSuccess.value = null
            try {
                repository.deleteAppRelease(appId).fold(
                    onSuccess = {
                        val msg = "Removed cloud release notice for $appId."
                        _apkUploadSuccess.value = msg
                        _feedback.tryEmit(msg)
                    },
                    onFailure = { e ->
                        val msg = e.message ?: "Failed to remove release."
                        _apkUploadError.value = msg
                        _feedback.tryEmit(msg)
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun saveNotice(
        existingNotice: IspNotice? = null,
        title: String,
        description: String,
        publishedDateLabel: String,
        active: Boolean,
        bumpPushSequence: Boolean = true,
        onSaved: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.saveNotice(
                    existingNotice = existingNotice,
                    title = title,
                    description = description,
                    publishedDateLabel = publishedDateLabel,
                    active = active,
                    bumpPushSequence = bumpPushSequence
                ).fold(
                    onSuccess = { saved ->
                        val msg = if (saved.active) {
                            "Notice published & synced to Rocket Care (${saved.title})."
                        } else {
                            "Notice saved as inactive (${saved.title})."
                        }
                        _feedback.tryEmit(msg)
                        onSaved()
                    },
                    onFailure = { err ->
                        _feedback.tryEmit(err.message ?: "Failed to save notice.")
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun toggleNoticeActive(notice: IspNotice, active: Boolean) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.setNoticeActive(notice, active).fold(
                    onSuccess = { updated ->
                        _feedback.tryEmit(
                            if (updated.active) {
                                "Notice activated & shown in Rocket Care."
                            } else {
                                "Notice deactivated & removed from Rocket Care banner."
                            }
                        )
                    },
                    onFailure = { err ->
                        _feedback.tryEmit(err.message ?: "Failed to update notice status.")
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun pushNoticeNotification(notice: IspNotice) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.pushNoticeNotification(notice).fold(
                    onSuccess = { pushed ->
                        _feedback.tryEmit("Alert #${pushed.pushSequence} pushed for \"${pushed.title}\".")
                    },
                    onFailure = { err ->
                        _feedback.tryEmit(err.message ?: "Failed to push notice alert.")
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun deleteNotice(notice: IspNotice) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.deleteNotice(notice.id).fold(
                    onSuccess = {
                        _feedback.tryEmit("Deleted notice \"${notice.title}\".")
                    },
                    onFailure = { err ->
                        _feedback.tryEmit(err.message ?: "Failed to delete notice.")
                    }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    private fun unwrapError(label: String, error: Throwable) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        Log.w(TAG, "Admin observer ($label) error", firestoreError ?: error)
    }

    private companion object {
        const val TAG = "AdminSyncVM"
    }
}

internal suspend fun executeClearAllOrSafeResync(
    deleteAllSubscribers: suspend () -> Result<Int>,
    onFreshResync: (suspend () -> PppoeEndpointSyncResult)?
): String {
    if (onFreshResync != null) {
        // Never clear existing valid subscribers before a fresh sync is validated complete.
        // A PARTIAL, failed, login-required, or throwing resync must preserve prior valid data.
        val syncResult = try {
            onFreshResync()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PppoeEndpointSyncResult(
                success = false,
                errorMessage = e.message ?: "Fresh sync failed."
            )
        }
        return when {
            syncResult.success -> {
                syncResult.errorMessage?.takeIf { it.isNotBlank() }
                    ?: if (syncResult.syncedCount > 0) {
                        "Freshly synced ${syncResult.syncedCount} subscriber(s)."
                    } else {
                        "Fresh cloud sync completed."
                    }
            }
            syncResult.needsPanelLogin -> {
                "Existing subscribers preserved. Log into Cloud Panel to run Fresh Sync."
            }
            else -> {
                val reason = syncResult.errorMessage?.takeIf { it.isNotBlank() }
                    ?: "Fresh sync did not return a complete snapshot."
                "Existing subscribers preserved. $reason"
            }
        }
    }

    return deleteAllSubscribers().fold(
        onSuccess = { clearedCount ->
            "Cleared $clearedCount subscriber(s) from Cloud & local cache."
        },
        onFailure = { e ->
            e.message ?: "Failed to clear synced subscribers."
        }
    )
}
