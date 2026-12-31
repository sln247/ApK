package com.example.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.customer.AdminSyncRepository
import com.example.customer.ConnectionStatus
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.MainPanelDomBridge
import com.example.customer.ScreenShareSession
import com.example.customer.SupportChatMessage
import com.example.customer.SupportChatThread
import com.example.customer.SyncedSubscriber
import com.google.firebase.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

enum class AccountStatusFilter(val label: String) {
    ALL("All Accounts"),
    ACTIVE("Active"),
    DUE("Bill Due"),
    SUSPENDED("Suspended"),
    EXPIRED("Expired"),
    UNKNOWN("Unknown")
}

enum class MonitoringStatusFilter(val label: String) {
    ALL("All Monitoring"),
    ONLINE("Online"),
    OFFLINE("Offline"),
    UNKNOWN("Unknown"),
    UNMONITORED("Unmonitored")
}

enum class PppoeAccountFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    OFFLINE("Offline"),
    SUSPENDED("Suspended"),
    EXPIRED("Expired"),
    DUE("Bill Due")
}

data class PanelRefreshOutcome(
    val panelSyncedCount: Int = 0,
    val note: String? = null,
    val alreadySyncedAuthoritatively: Boolean = false
)

data class PppoeDashboardUiState(
    val searchQuery: String = "",
    val selectedFilter: PppoeAccountFilter = PppoeAccountFilter.ALL,
    val selectedAccountFilter: AccountStatusFilter = AccountStatusFilter.ALL,
    val selectedMonitoringFilter: MonitoringStatusFilter = MonitoringStatusFilter.ALL,
    val allSubscribers: List<SyncedSubscriber> = emptyList(),
    val filteredSubscribers: List<SyncedSubscriber> = emptyList(),
    val totalCount: Int = 0,
    val matchingCount: Int = 0,
    val accountActiveCount: Int = 0,
    val dueCount: Int = 0,
    val suspendedCount: Int = 0,
    val expiredCount: Int = 0,
    val accountUnknownCount: Int = 0,
    val activeCount: Int = 0,
    val onlineCount: Int = activeCount,
    val offlineCount: Int = 0,
    val unknownCount: Int = 0,
    val totalMonitoredCount: Int = 0,
    val unmonitoredCount: Int = 0,
    val staleCount: Int = 0,
    val unmonitoredTotalCount: Int = unmonitoredCount + staleCount,
    val monitoringUnknownCount: Int = unknownCount,
    val hasSubscriberSnapshot: Boolean = false,
    val isSnapshotAwaitingData: Boolean = true,
    val isSnapshotPartialOrStale: Boolean = false,
    val snapshotStatusNote: String = "",
    val panelLastSyncAtMs: Long = 0L,
    val lastSuccessfulSnapshotAtMs: Long = 0L,
    val snapshotAgeLabel: String = "",
    val diagnosticsSummary: String = "",
    val panelReportedSubscriberCount: Int = 0,
    val subscriberDataSource: AdminSyncRepository.SubscriberDataSource = AdminSyncRepository.SubscriberDataSource.UNAVAILABLE,
    val hasMonitoringData: Boolean = false,
    val lastMonitoringSyncAtMs: Long = 0L,
    val isMonitoringStale: Boolean = false,
    val totalDueBdt: Long = 0L,
    val monthlyRecurringTotalBdt: Long = 0L,
    val defaultPortalPassword: String = MainPanelDomBridge.defaultPppoePortalPassword()
)

class PppoeDashboardViewModel(
    private val localStore: CustomerLocalBridgeStore,
    private val adminSyncRepository: AdminSyncRepository? = null
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedFilter = MutableStateFlow(PppoeAccountFilter.ALL)
    val selectedFilter: StateFlow<PppoeAccountFilter> = _selectedFilter.asStateFlow()

    private val _selectedAccountFilter = MutableStateFlow(AccountStatusFilter.ALL)
    val selectedAccountFilter: StateFlow<AccountStatusFilter> = _selectedAccountFilter.asStateFlow()

    private val _selectedMonitoringFilter = MutableStateFlow(MonitoringStatusFilter.ALL)
    val selectedMonitoringFilter: StateFlow<MonitoringStatusFilter> = _selectedMonitoringFilter.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _feedback = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val feedback: SharedFlow<String> = _feedback.asSharedFlow()

    private val defaultPassword: String = MainPanelDomBridge.defaultPppoePortalPassword()

    private val panelSnapshotFlow: Flow<AdminSyncRepository.ActivePanelSnapshotState> =
        adminSyncRepository?.observeActivePanelSnapshotState()
            ?.catch { error ->
                if (error is CancellationException) throw error
                emit(
                    AdminSyncRepository.ActivePanelSnapshotState(
                        isStale = true,
                        lastSyncError = error.message.orEmpty(),
                        dataSource = AdminSyncRepository.SubscriberDataSource.UNAVAILABLE
                    )
                )
            }
            ?.let { rawFlow ->
                rawFlow.scan(AdminSyncRepository.ActivePanelSnapshotState()) { previous, incoming ->
                    preserveLastValidSnapshot(previous = previous, incoming = incoming)
                }
            }
            ?: flowOf(AdminSyncRepository.ActivePanelSnapshotState())

    val uiState: StateFlow<PppoeDashboardUiState> = combine(
        panelSnapshotFlow,
        _searchQuery,
        _selectedAccountFilter,
        _selectedMonitoringFilter,
        _selectedFilter
    ) { snapshotState, query, accountFilter, monitoringFilter, legacyFilter ->
        buildDashboardUiState(
            snapshotState = snapshotState,
            query = query,
            accountFilter = accountFilter,
            monitoringFilter = monitoringFilter,
            legacyFilter = legacyFilter,
            defaultPassword = defaultPassword,
            nowMillis = System.currentTimeMillis()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = PppoeDashboardUiState(defaultPortalPassword = defaultPassword)
    )

    val chatThreadsByKey: StateFlow<Map<String, SupportChatThread>> =
        (adminSyncRepository?.observeSupportChatThreads() ?: flowOf(emptyList()))
            .catch { error ->
                if (error is CancellationException) throw error
                emit(emptyList())
            }
            .map { list -> list.associateBy { it.subscriberKey } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val screenSessionsByKey: StateFlow<Map<String, ScreenShareSession>> =
        (adminSyncRepository?.observeAllScreenShareSessions() ?: flowOf(emptyList()))
            .catch { error ->
                if (error is CancellationException) throw error
                emit(emptyList())
            }
            .map { list -> list.associateBy { it.subscriberKey } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val _activeChatSubscriber = MutableStateFlow<SyncedSubscriber?>(null)
    val activeChatSubscriber: StateFlow<SyncedSubscriber?> = _activeChatSubscriber.asStateFlow()

    private val _isChatSending = MutableStateFlow(false)
    val isChatSending: StateFlow<Boolean> = _isChatSending.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val activeChatMessages: StateFlow<List<SupportChatMessage>> = _activeChatSubscriber
        .flatMapLatest { sub ->
            val repo = adminSyncRepository
            if (sub == null || repo == null) {
                flowOf(emptyList())
            } else {
                repo.observeSupportChatMessages(sub.subscriberKey)
                    .catch { error ->
                        if (error is CancellationException) throw error
                        emit(emptyList())
                    }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _activeScreenViewerKey = MutableStateFlow<String?>(null)
    val activeScreenViewerKey: StateFlow<String?> = _activeScreenViewerKey.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val activeScreenViewerSession: StateFlow<ScreenShareSession?> = _activeScreenViewerKey
        .flatMapLatest { key ->
            val repo = adminSyncRepository
            if (key.isNullOrBlank() || repo == null) {
                flowOf(null)
            } else {
                repo.observeScreenShareSession(key)
                    .catch { error ->
                        if (error is CancellationException) throw error
                        emit(null)
                    }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun openChat(subscriber: SyncedSubscriber) {
        _activeChatSubscriber.value = subscriber
        viewModelScope.launch(Dispatchers.IO) {
            adminSyncRepository?.markChatReadByAdmin(subscriber.subscriberKey)
        }
    }

    fun closeChat() {
        _activeChatSubscriber.value = null
    }

    fun sendAdminChatMessage(text: String) {
        val target = _activeChatSubscriber.value ?: return
        val repo = adminSyncRepository ?: run {
            _feedback.tryEmit("Admin sync is unavailable.")
            return
        }
        if (_isChatSending.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isChatSending.value = true
            val res = repo.sendAdminChatMessage(target, text)
            _isChatSending.value = false
            res.onFailure { err ->
                _feedback.tryEmit(err.message ?: "Failed to send message.")
            }
        }
    }

    fun requestScreenShare(subscriber: SyncedSubscriber) {
        val repo = adminSyncRepository ?: run {
            _feedback.tryEmit("Admin Google Sign-In required for remote screen sharing.")
            return
        }
        _activeScreenViewerKey.value = subscriber.subscriberKey
        viewModelScope.launch(Dispatchers.IO) {
            val res = repo.requestRemoteScreenShare(subscriber)
            res.fold(
                onSuccess = {
                    _feedback.tryEmit("Screen share request sent to ${subscriber.subscriberId} in Rocket Care.")
                },
                onFailure = { err ->
                    _feedback.tryEmit(err.message ?: "Could not request remote screen share.")
                }
            )
        }
    }

    fun openScreenViewer(subscriberKey: String) {
        _activeScreenViewerKey.value = subscriberKey
    }

    fun closeScreenViewer() {
        _activeScreenViewerKey.value = null
    }

    fun endScreenShare(subscriberKey: String) {
        val repo = adminSyncRepository ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val res = repo.endRemoteScreenShare(subscriberKey)
            res.onSuccess {
                _feedback.tryEmit("Remote screen share ended.")
            }.onFailure { err ->
                _feedback.tryEmit(err.message ?: "Failed to end screen share.")
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun clearSearch() {
        _searchQuery.value = ""
    }

    fun selectAccountFilter(filter: PppoeAccountFilter) {
        val next = if (filter != PppoeAccountFilter.ALL && _selectedFilter.value == filter) {
            PppoeAccountFilter.ALL
        } else {
            filter
        }
        _selectedFilter.value = next
        when (next) {
            PppoeAccountFilter.ALL -> {
                _selectedAccountFilter.value = AccountStatusFilter.ALL
                _selectedMonitoringFilter.value = MonitoringStatusFilter.ALL
            }
            PppoeAccountFilter.ACTIVE -> {
                _selectedAccountFilter.value = AccountStatusFilter.ALL
                _selectedMonitoringFilter.value = MonitoringStatusFilter.ONLINE
            }
            PppoeAccountFilter.OFFLINE -> {
                _selectedAccountFilter.value = AccountStatusFilter.ALL
                _selectedMonitoringFilter.value = MonitoringStatusFilter.OFFLINE
            }
            PppoeAccountFilter.SUSPENDED -> {
                _selectedAccountFilter.value = AccountStatusFilter.SUSPENDED
                _selectedMonitoringFilter.value = MonitoringStatusFilter.ALL
            }
            PppoeAccountFilter.EXPIRED -> {
                _selectedAccountFilter.value = AccountStatusFilter.EXPIRED
                _selectedMonitoringFilter.value = MonitoringStatusFilter.ALL
            }
            PppoeAccountFilter.DUE -> {
                _selectedAccountFilter.value = AccountStatusFilter.DUE
                _selectedMonitoringFilter.value = MonitoringStatusFilter.ALL
            }
        }
    }

    fun selectAccountStatusFilter(filter: AccountStatusFilter) {
        _selectedAccountFilter.value = if (filter != AccountStatusFilter.ALL && _selectedAccountFilter.value == filter) {
            AccountStatusFilter.ALL
        } else {
            filter
        }
    }

    fun selectMonitoringStatusFilter(filter: MonitoringStatusFilter) {
        _selectedMonitoringFilter.value = if (filter != MonitoringStatusFilter.ALL && _selectedMonitoringFilter.value == filter) {
            MonitoringStatusFilter.ALL
        } else {
            filter
        }
    }

    fun clearAllFilters() {
        _searchQuery.value = ""
        _selectedFilter.value = PppoeAccountFilter.ALL
        _selectedAccountFilter.value = AccountStatusFilter.ALL
        _selectedMonitoringFilter.value = MonitoringStatusFilter.ALL
    }

    fun refreshFromPanel(onRequestPanelSync: (suspend () -> PanelRefreshOutcome)? = null) {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val panelOutcome = onRequestPanelSync?.invoke()
                val cloudCount = if (panelOutcome?.alreadySyncedAuthoritatively == true) {
                    panelOutcome.panelSyncedCount
                } else {
                    withContext(Dispatchers.IO) {
                        adminSyncRepository?.refreshSubscribersFromCloud()?.getOrNull() ?: 0
                    }
                }
                val msg = when {
                    panelOutcome != null && panelOutcome.panelSyncedCount > 0 -> {
                        "Synced ${panelOutcome.panelSyncedCount} latest PPPoE account(s) from panel."
                    }
                    panelOutcome != null && !panelOutcome.note.isNullOrBlank() -> {
                        panelOutcome.note
                    }
                    cloudCount > 0 -> {
                        "Reloaded $cloudCount PPPoE account(s) from cloud."
                    }
                    else -> {
                        "Refreshed PPPoE user list (${uiState.value.totalCount} account(s))."
                    }
                }
                _feedback.tryEmit(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _feedback.tryEmit(e.message ?: "Could not reload PPPoE accounts from panel.")
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun markBillPaid(subscriber: SyncedSubscriber) {
        if (_isBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isBusy.value = true
            val result = adminSyncRepository?.adminMarkSubscriberPaid(subscriber)
                ?: runCatching {
                    localStore.markLocalSubscriberPaid(subscriber.subscriberKey)
                    Unit
                }
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Marked ${subscriber.subscriberId} as Paid & Active.")
                },
                onFailure = { err ->
                    _feedback.tryEmit(err.message ?: "Failed to update payment status.")
                }
            )
        }
    }

    fun updateConnectionStatus(subscriber: SyncedSubscriber, newStatus: ConnectionStatus) {
        if (_isBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isBusy.value = true
            val result = adminSyncRepository?.adminUpdateSubscriberStatus(subscriber, newStatus)
                ?: runCatching {
                    localStore.updateLocalSubscriberStatus(subscriber.subscriberKey, newStatus)
                    Unit
                }
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("${subscriber.subscriberId} status updated to ${newStatus.label}.")
                },
                onFailure = { err ->
                    _feedback.tryEmit(err.message ?: "Failed to update connection status.")
                }
            )
        }
    }

    fun unlinkCustomerGoogleAccount(subscriber: SyncedSubscriber) {
        if (_isBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isBusy.value = true
            val result = adminSyncRepository?.adminUnlinkSubscriberDevice(subscriber)
                ?: runCatching {
                    localStore.clearLocalSubscriberLink(subscriber.subscriberKey)
                    Unit
                }
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Device link reset for ${subscriber.subscriberId}. Customer can re-login on any phone now.")
                },
                onFailure = { err ->
                    _feedback.tryEmit(err.message ?: "Failed to reset customer link.")
                }
            )
        }
    }

    fun saveSubscriberFromDashboard(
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
        if (_isBusy.value) return
        val fee = monthlyFeeText.trim().toLongOrNull()
        val due = dueAmountText.trim().toLongOrNull()
        if (fee == null || due == null) {
            _feedback.tryEmit("Enter valid numeric BDT amounts.")
            return
        }
        val effectivePass = pppoePassword.trim().ifBlank { defaultPassword }
        viewModelScope.launch(Dispatchers.IO) {
            _isBusy.value = true
            val result = adminSyncRepository?.saveSubscriberFromDashboard(
                subscriberId = subscriberId,
                pppoePassword = effectivePass,
                customerName = customerName,
                phoneNumber = phoneNumber,
                packageName = packageName,
                monthlyFeeBdt = fee,
                dueAmountBdt = due,
                billingCycle = billingCycle.ifBlank { "Monthly • Due 10th" },
                connectionStatus = connectionStatus
            ) ?: localStore.upsertLocalSubscriber(
                subscriberId = subscriberId,
                pppoePassword = effectivePass,
                customerName = customerName,
                phoneNumber = phoneNumber,
                packageName = packageName,
                monthlyFeeBdt = fee,
                dueAmountBdt = due,
                billingCycle = billingCycle.ifBlank { "Monthly • Due 10th" },
                connectionStatus = connectionStatus
            )
            _isBusy.value = false
            result.fold(
                onSuccess = { saved ->
                    _feedback.tryEmit("Saved ${saved.subscriberId} to PPPoE Dashboard & Customer Portal.")
                    onSuccess()
                },
                onFailure = { err ->
                    _feedback.tryEmit(err.message ?: "Could not save PPPoE subscriber.")
                }
            )
        }
    }

    enum class MonitoringClassification {
        ONLINE,
        OFFLINE,
        UNKNOWN
    }

    enum class CardMonitoringState {
        ONLINE,
        OFFLINE,
        UNKNOWN,
        STALE,
        UNMONITORED
    }

    companion object {
        const val MONITORING_STALE_THRESHOLD_MS = 12L * 3600L * 1000L
        private val EXPLICIT_EXPIRED_REGEX = Regex("\\bexpired\\b", RegexOption.IGNORE_CASE)
        private val NEGATIVE_DAYS_REGEX = Regex("(?:^|\\s)(-\\d+)\\s*(?:days?|d)?\\b", RegexOption.IGNORE_CASE)
        private val REMAINING_DAYS_REGEX = Regex("^(\\d+)\\s*(?:days?|d)?$", RegexOption.IGNORE_CASE)
        private val DATE_CANDIDATE_REGEXES = listOf(
            Regex("\\b\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}\\b") to listOf("yyyy-MM-dd", "yyyy/MM/dd"),
            Regex("\\b\\d{1,2}[-/]\\d{1,2}[-/]\\d{4}\\b") to listOf("dd-MM-yyyy", "dd/MM/yyyy"),
            Regex("\\b\\d{1,2}[-\\s][A-Za-z]{3}[-\\s]\\d{4}\\b") to listOf("dd MMM yyyy", "dd-MMM-yyyy"),
            Regex("\\b[A-Za-z]{3}\\s+\\d{1,2},\\s*\\d{4}\\b") to listOf("MMM dd, yyyy")
        )

        fun isSubscriberExpired(
            subscriber: SyncedSubscriber,
            nowMillis: Long = System.currentTimeMillis()
        ): Boolean {
            if (subscriber.connectionStatus.equals("EXPIRED", ignoreCase = true) ||
                EXPLICIT_EXPIRED_REGEX.containsMatchIn(subscriber.rawPanelStatus)
            ) {
                return true
            }
            if (subscriber.remainingDaysCount != null && subscriber.remainingDaysCount < 0) {
                return true
            }
            if (subscriber.remainingDaysText.isNotBlank()) {
                val parsed = com.example.customer.SubscriberStatusClassifier.parseRemainingDays(subscriber.remainingDaysText, nowMillis)
                if (parsed.isExpired) return true
            }
            val cycle = subscriber.billingCycle.trim()
            if (cycle.isEmpty()) return false
            if (EXPLICIT_EXPIRED_REGEX.containsMatchIn(cycle)) {
                return true
            }
            if (NEGATIVE_DAYS_REGEX.containsMatchIn(cycle)) {
                return true
            }
            val parsedDateMillis = parseExpiryDateStartMillis(cycle)
            if (parsedDateMillis != null) {
                return parsedDateMillis < startOfDayMillis(nowMillis)
            }
            // If R.Days was stored raw (e.g. "0" or "5" without date suffix):
            // 0 = valid through today (NOT expired), > 0 = future days (NOT expired)
            val bareDays = REMAINING_DAYS_REGEX.find(cycle)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (bareDays != null) {
                return bareDays < 0
            }
            return false
        }

        private fun parseExpiryDateStartMillis(text: String): Long? {
            for ((regex, formats) in DATE_CANDIDATE_REGEXES) {
                val match = regex.find(text)?.value ?: continue
                for (pattern in formats) {
                    val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                        isLenient = false
                    }
                    val parsed = runCatching { sdf.parse(match) }.getOrNull()
                    if (parsed != null) {
                        return startOfDayMillis(parsed.time)
                    }
                }
            }
            return null
        }

        private fun startOfDayMillis(timeMillis: Long): Long {
            val cal = Calendar.getInstance()
            cal.timeInMillis = timeMillis
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            return cal.timeInMillis
        }

        fun isSubscriberSuspendedRaw(connectionStatus: String, rawPanelStatus: String): Boolean {
            val status = ConnectionStatus.fromRaw(connectionStatus)
            if (status == ConnectionStatus.EXPIRED) return false
            val raw = rawPanelStatus.trim()
            if (raw.contains("inactive", ignoreCase = true) ||
                raw.contains("suspend", ignoreCase = true) ||
                raw.contains("disable", ignoreCase = true) ||
                raw.contains("lock", ignoreCase = true) ||
                raw.contains("block", ignoreCase = true)
            ) {
                return true
            }
            return status == ConnectionStatus.SUSPENDED
        }

        fun isSubscriberSuspended(subscriber: SyncedSubscriber): Boolean =
            isSubscriberSuspendedRaw(subscriber.connectionStatus, subscriber.rawPanelStatus)

        fun normalizeMonitoringStatus(rawStatus: String?): String =
            (rawStatus ?: "")
                .trim()
                .lowercase(Locale.US)
                .replace(Regex("\\s+"), " ")

        fun classifyMonitoringStatus(rawStatus: String?): MonitoringClassification =
            when (normalizeMonitoringStatus(rawStatus)) {
                "online", "connected" -> MonitoringClassification.ONLINE
                "offline", "disconnected" -> MonitoringClassification.OFFLINE
                else -> MonitoringClassification.UNKNOWN
            }

        fun resolveCardMonitoringState(
            subscriber: SyncedSubscriber,
            nowMillis: Long = System.currentTimeMillis()
        ): CardMonitoringState {
            if (!subscriber.hasMonitoringSnapshot) return CardMonitoringState.UNMONITORED
            if (subscriber.monitoringUpdatedAtMs <= 0L ||
                (nowMillis - subscriber.monitoringUpdatedAtMs) > MONITORING_STALE_THRESHOLD_MS
            ) {
                return CardMonitoringState.STALE
            }
            return when (classifyMonitoringStatus(subscriber.monitoringStatus)) {
                MonitoringClassification.ONLINE -> CardMonitoringState.ONLINE
                MonitoringClassification.OFFLINE -> CardMonitoringState.OFFLINE
                MonitoringClassification.UNKNOWN -> CardMonitoringState.UNKNOWN
            }
        }

        fun isSubscriberActiveForDashboard(
            subscriber: SyncedSubscriber,
            hasMonitoringData: Boolean,
            nowMillis: Long = System.currentTimeMillis()
        ): Boolean {
            if (!hasMonitoringData) return false
            // Online filter must accept only exact normalized Online / Connected monitoring statuses
            // with a valid, non-stale monitoring snapshot (no boolean activeOnline fallback).
            return resolveCardMonitoringState(subscriber, nowMillis) == CardMonitoringState.ONLINE
        }

        fun isSubscriberOfflineForDashboard(
            subscriber: SyncedSubscriber,
            hasMonitoringData: Boolean,
            nowMillis: Long = System.currentTimeMillis()
        ): Boolean {
            if (!hasMonitoringData) return false
            // Offline filter must accept only exact normalized Offline / Disconnected monitoring statuses
            // with a valid, non-stale monitoring snapshot (no boolean activeOnline fallback).
            return resolveCardMonitoringState(subscriber, nowMillis) == CardMonitoringState.OFFLINE
        }

        fun filterSubscribers(
            subscribers: List<SyncedSubscriber>,
            query: String,
            statusFilter: ConnectionStatus?
        ): List<SyncedSubscriber> {
            val mappedAccount = when (statusFilter) {
                null -> AccountStatusFilter.ALL
                ConnectionStatus.ACTIVE -> AccountStatusFilter.ACTIVE
                ConnectionStatus.DUE -> AccountStatusFilter.DUE
                ConnectionStatus.SUSPENDED -> AccountStatusFilter.SUSPENDED
                ConnectionStatus.EXPIRED -> AccountStatusFilter.EXPIRED
                ConnectionStatus.UNKNOWN -> AccountStatusFilter.UNKNOWN
            }
            return filterSubscribers(
                subscribers = subscribers,
                query = query,
                accountFilter = mappedAccount,
                monitoringFilter = MonitoringStatusFilter.ALL
            )
        }

        fun filterSubscribers(
            subscribers: List<SyncedSubscriber>,
            query: String,
            filter: PppoeAccountFilter,
            nowMillis: Long = System.currentTimeMillis(),
            hasMonitoringData: Boolean = subscribers.any { it.hasMonitoringSnapshot }
        ): List<SyncedSubscriber> {
            val (acct, mon) = when (filter) {
                PppoeAccountFilter.ALL -> AccountStatusFilter.ALL to MonitoringStatusFilter.ALL
                PppoeAccountFilter.ACTIVE -> AccountStatusFilter.ALL to MonitoringStatusFilter.ONLINE
                PppoeAccountFilter.OFFLINE -> AccountStatusFilter.ALL to MonitoringStatusFilter.OFFLINE
                PppoeAccountFilter.SUSPENDED -> AccountStatusFilter.SUSPENDED to MonitoringStatusFilter.ALL
                PppoeAccountFilter.EXPIRED -> AccountStatusFilter.EXPIRED to MonitoringStatusFilter.ALL
                PppoeAccountFilter.DUE -> AccountStatusFilter.DUE to MonitoringStatusFilter.ALL
            }
            return filterSubscribers(
                subscribers = subscribers,
                query = query,
                accountFilter = acct,
                monitoringFilter = mon,
                nowMillis = nowMillis,
                hasMonitoringData = hasMonitoringData
            )
        }

        fun filterSubscribers(
            subscribers: List<SyncedSubscriber>,
            query: String,
            accountFilter: AccountStatusFilter = AccountStatusFilter.ALL,
            monitoringFilter: MonitoringStatusFilter = MonitoringStatusFilter.ALL,
            nowMillis: Long = System.currentTimeMillis(),
            hasMonitoringData: Boolean = subscribers.any { it.hasMonitoringSnapshot }
        ): List<SyncedSubscriber> {
            val trimmed = query.trim()
            val normalizedQueryKey = MainPanelDomBridge.normalizeSubscriberKey(trimmed)
            return subscribers.filter { sub ->
                val isExp = isSubscriberExpired(sub, nowMillis)
                val isSusp = isSubscriberSuspended(sub)
                val rawStatus = ConnectionStatus.fromRaw(sub.connectionStatus)

                val matchesAccount = when (accountFilter) {
                    AccountStatusFilter.ALL -> true
                    AccountStatusFilter.ACTIVE ->
                        !isExp && !isSusp && sub.dueAmountBdt == 0L && rawStatus == ConnectionStatus.ACTIVE
                    AccountStatusFilter.DUE ->
                        !isExp && !isSusp && (rawStatus == ConnectionStatus.DUE || sub.dueAmountBdt > 0L)
                    AccountStatusFilter.SUSPENDED ->
                        !isExp && isSusp
                    AccountStatusFilter.EXPIRED ->
                        isExp
                    AccountStatusFilter.UNKNOWN ->
                        !isExp && !isSusp && rawStatus == ConnectionStatus.UNKNOWN && sub.dueAmountBdt == 0L
                }
                if (!matchesAccount) return@filter false

                val monState = resolveCardMonitoringState(sub, nowMillis)
                val matchesMonitoring = when (monitoringFilter) {
                    MonitoringStatusFilter.ALL -> true
                    MonitoringStatusFilter.ONLINE -> hasMonitoringData && monState == CardMonitoringState.ONLINE
                    MonitoringStatusFilter.OFFLINE -> hasMonitoringData && monState == CardMonitoringState.OFFLINE
                    MonitoringStatusFilter.UNKNOWN -> monState == CardMonitoringState.UNKNOWN || monState == CardMonitoringState.STALE
                    MonitoringStatusFilter.UNMONITORED -> monState == CardMonitoringState.UNMONITORED
                }
                if (!matchesMonitoring) return@filter false

                if (trimmed.isEmpty()) return@filter true

                sub.subscriberId.contains(trimmed, ignoreCase = true) ||
                    sub.subscriberKey.contains(trimmed, ignoreCase = true) ||
                    (normalizedQueryKey.isNotEmpty() && sub.subscriberKey.contains(normalizedQueryKey, ignoreCase = true)) ||
                    sub.customerName.contains(trimmed, ignoreCase = true) ||
                    sub.phoneNumber.contains(trimmed, ignoreCase = true) ||
                    sub.packageName.contains(trimmed, ignoreCase = true) ||
                    sub.liveIp.contains(trimmed, ignoreCase = true) ||
                    sub.ipAddress.contains(trimmed, ignoreCase = true) ||
                    sub.zoneArea.contains(trimmed, ignoreCase = true) ||
                    sub.subZoneBox.contains(trimmed, ignoreCase = true) ||
                    sub.macAddress.contains(trimmed, ignoreCase = true) ||
                    sub.callerIdMac.contains(trimmed, ignoreCase = true)
            }
        }

        fun usesDefaultPortalPassword(
            subscriber: SyncedSubscriber,
            defaultPassword: String = MainPanelDomBridge.defaultPppoePortalPassword()
        ): Boolean {
            if (defaultPassword.isBlank() || subscriber.claimToken.isBlank()) return false
            val defaultToken = MainPanelDomBridge.computeClaimToken(
                subscriberKey = subscriber.subscriberKey,
                pppoePassword = defaultPassword
            )
            return subscriber.claimToken == defaultToken
        }

        internal fun preserveLastValidSnapshot(
            previous: AdminSyncRepository.ActivePanelSnapshotState,
            incoming: AdminSyncRepository.ActivePanelSnapshotState
        ): AdminSyncRepository.ActivePanelSnapshotState {
            // Reset cleanly when switching to a different panel.
            if (previous.activePanelId.isNotBlank() &&
                incoming.activePanelId.isNotBlank() &&
                previous.activePanelId != incoming.activePanelId
            ) {
                return incoming
            }
            val incomingLooksIncompleteOrEmpty = incoming.subscribers.isEmpty() &&
                (incoming.isStale ||
                    !incoming.monitoringComplete ||
                    incoming.dataSource == AdminSyncRepository.SubscriberDataSource.UNAVAILABLE ||
                    incoming.lastSyncStatus.equals("PARTIAL", ignoreCase = true) ||
                    incoming.reportedSubscriberCount > 0)
            return if (previous.subscribers.isNotEmpty() && incomingLooksIncompleteOrEmpty) {
                previous.copy(
                    activePanelId = incoming.activePanelId.ifBlank { previous.activePanelId },
                    lastSyncStatus = incoming.lastSyncStatus.ifBlank { previous.lastSyncStatus },
                    lastSyncError = incoming.lastSyncError.ifBlank { previous.lastSyncError },
                    lastSyncAtMs = maxOf(previous.lastSyncAtMs, incoming.lastSyncAtMs),
                    lastSuccessfulSnapshotAtMs = maxOf(
                        previous.lastSuccessfulSnapshotAtMs,
                        incoming.lastSuccessfulSnapshotAtMs
                    ),
                    reportedSubscriberCount = maxOf(previous.reportedSubscriberCount, incoming.reportedSubscriberCount),
                    isStale = true,
                    monitoringComplete = false,
                    isUsingFallback = true,
                    diagnostics = if (incoming.diagnostics.completenessReason.isNotBlank() ||
                        incoming.diagnostics.clientPagesFetched > 0 ||
                        incoming.diagnostics.clientRowsParsed > 0 ||
                        incoming.diagnostics.clientExpectedTotalEntries > 0 ||
                        incoming.diagnostics.clientUniqueSubscribers > 0 ||
                        incoming.diagnostics.clientRejectedRows > 0 ||
                        incoming.diagnostics.clientDuplicateRows > 0 ||
                        incoming.diagnostics.headerFound != null ||
                        incoming.diagnostics.usedAjaxFallback != null ||
                        incoming.diagnostics.monitoringPagesFetched > 0
                    ) {
                        previous.diagnostics.copy(
                            completenessReason = incoming.diagnostics.completenessReason,
                            clientExpectedPages = incoming.diagnostics.clientExpectedPages,
                            clientPagesFetched = incoming.diagnostics.clientPagesFetched,
                            clientRowsParsed = incoming.diagnostics.clientRowsParsed,
                            clientExpectedTotalEntries = incoming.diagnostics.clientExpectedTotalEntries,
                            clientUniqueSubscribers = incoming.diagnostics.clientUniqueSubscribers,
                            clientRejectedRows = incoming.diagnostics.clientRejectedRows,
                            clientDuplicateRows = incoming.diagnostics.clientDuplicateRows,
                            monitoringPagesFetched = incoming.diagnostics.monitoringPagesFetched,
                            headerFound = incoming.diagnostics.headerFound,
                            usedAjaxFallback = incoming.diagnostics.usedAjaxFallback
                        )
                    } else {
                        previous.diagnostics
                    }
                )
            } else {
                incoming
            }
        }

        internal fun formatSnapshotAge(
            lastSuccessfulAtMs: Long,
            nowMillis: Long = System.currentTimeMillis()
        ): String {
            if (lastSuccessfulAtMs <= 0L) return ""
            val ageMs = (nowMillis - lastSuccessfulAtMs).coerceAtLeast(0L)
            val minutes = ageMs / 60_000L
            val hours = minutes / 60L
            val days = hours / 24L
            return when {
                minutes < 1L -> "just now"
                minutes < 60L -> "${minutes}m ago"
                hours < 24L -> "${hours}h ago"
                else -> "${days}d ago"
            }
        }

        internal fun formatDiagnosticsSummary(
            diagnostics: AdminSyncRepository.SnapshotFilterDiagnostics
        ): String {
            val parts = mutableListOf<String>()
            val hasNonCompleteReason = diagnostics.completenessReason.isNotBlank() &&
                diagnostics.completenessReason != "COMPLETE"
            if (hasNonCompleteReason) {
                parts += diagnostics.completenessReason
            }
            if (diagnostics.clientPagesFetched > 0 || diagnostics.clientExpectedPages > 0) {
                parts += "Pages ${diagnostics.clientPagesFetched}/${diagnostics.clientExpectedPages}"
            }
            if (diagnostics.clientRowsParsed > 0 || diagnostics.clientPagesFetched > 0) {
                val expected = diagnostics.clientExpectedTotalEntries
                val unique = diagnostics.clientUniqueSubscribers
                parts += if (expected > 0) {
                    "Rows ${diagnostics.clientRowsParsed} • Unique ${unique}/${expected}"
                } else {
                    "Rows ${diagnostics.clientRowsParsed}"
                }
            }
            if (diagnostics.clientDuplicateRows > 0) {
                parts += "Duplicates ${diagnostics.clientDuplicateRows}"
            }
            diagnostics.headerFound?.let { found ->
                parts += "Header: ${if (found) "yes" else "no"}"
            }
            diagnostics.usedAjaxFallback?.let { used ->
                parts += "AJAX: ${if (used) "yes" else "no"}"
            }
            if (diagnostics.monitoringPagesFetched > 0) {
                parts += "MonPages ${diagnostics.monitoringPagesFetched}"
            }
            if (diagnostics.panelBatchCount > 0 || diagnostics.globalBatchCount > 0 || hasNonCompleteReason) {
                parts += "Mirror ${diagnostics.panelBatchCount}/${diagnostics.globalBatchCount}"
            }
            if (diagnostics.batchQueryCount > 0 || diagnostics.fallbackQueryCount > 0) {
                parts += "Filtered ${diagnostics.postFilterCount}"
            }
            if (diagnostics.clientRejectedRows > 0) {
                parts += "Rejected ${diagnostics.clientRejectedRows}"
            }
            return parts.joinToString(" • ")
        }

        internal fun buildDashboardUiState(
            snapshotState: AdminSyncRepository.ActivePanelSnapshotState,
            query: String,
            accountFilter: AccountStatusFilter = AccountStatusFilter.ALL,
            monitoringFilter: MonitoringStatusFilter = MonitoringStatusFilter.ALL,
            legacyFilter: PppoeAccountFilter = PppoeAccountFilter.ALL,
            defaultPassword: String = MainPanelDomBridge.defaultPppoePortalPassword(),
            nowMillis: Long = System.currentTimeMillis()
        ): PppoeDashboardUiState {
            val subscribers = snapshotState.subscribers
                .distinctBy { it.subscriberKey }
                .sortedByDescending { it.updatedAt ?: Timestamp(0, 0) }
            val hasSubscriberSnapshot = subscribers.isNotEmpty()
            val isSnapshotPartialOrStale = snapshotState.isUsingFallback ||
                snapshotState.isStale ||
                snapshotState.lastSyncStatus.equals("PARTIAL", ignoreCase = true) ||
                (snapshotState.activePanelId.isNotBlank() && !snapshotState.monitoringComplete)
            val isSnapshotAwaitingData = !hasSubscriberSnapshot && (
                snapshotState.dataSource == AdminSyncRepository.SubscriberDataSource.UNAVAILABLE ||
                    snapshotState.lastSyncBatchId.isBlank() ||
                    snapshotState.reportedSubscriberCount > 0 ||
                    isSnapshotPartialOrStale
                )
            val hasMonitoringData = subscribers.any { it.hasMonitoringSnapshot }
            val filtered = filterSubscribers(
                subscribers = subscribers,
                query = query,
                accountFilter = accountFilter,
                monitoringFilter = monitoringFilter,
                nowMillis = nowMillis,
                hasMonitoringData = hasMonitoringData
            )
            var active = 0
            var offline = 0
            var unknown = 0
            var unmonitored = 0
            var stale = 0
            var accountActive = 0
            var due = 0
            var suspended = 0
            var expired = 0
            var accountUnknown = 0
            var totalDue = 0L
            var monthlyRecurring = 0L
            var lastMonitoringSyncAtMs = 0L
            subscribers.forEach { sub ->
                if (sub.hasMonitoringSnapshot && sub.monitoringUpdatedAtMs > lastMonitoringSyncAtMs) {
                    lastMonitoringSyncAtMs = sub.monitoringUpdatedAtMs
                }

                val isExp = isSubscriberExpired(sub, nowMillis)
                val isSusp = isSubscriberSuspended(sub)
                val rawStatus = ConnectionStatus.fromRaw(sub.connectionStatus)

                when {
                    isExp -> expired++
                    isSusp -> suspended++
                    rawStatus == ConnectionStatus.DUE || sub.dueAmountBdt > 0L -> due++
                    rawStatus == ConnectionStatus.ACTIVE -> accountActive++
                    else -> accountUnknown++
                }

                when (resolveCardMonitoringState(sub, nowMillis)) {
                    CardMonitoringState.ONLINE -> if (hasMonitoringData) active++
                    CardMonitoringState.OFFLINE -> if (hasMonitoringData) offline++
                    CardMonitoringState.UNKNOWN -> unknown++
                    CardMonitoringState.STALE -> stale++
                    CardMonitoringState.UNMONITORED -> unmonitored++
                }

                totalDue += sub.dueAmountBdt.coerceAtLeast(0L)
                monthlyRecurring += sub.monthlyFeeBdt.coerceAtLeast(0L)
            }
            val totalMonitored = active + offline + unknown
            val isMonitoringStale = hasMonitoringData && (
                lastMonitoringSyncAtMs <= 0L ||
                    (nowMillis - lastMonitoringSyncAtMs) > MONITORING_STALE_THRESHOLD_MS
                )
            val effectiveLastSuccessMs = snapshotState.lastSuccessfulSnapshotAtMs
            val snapshotAgeLabel = formatSnapshotAge(effectiveLastSuccessMs, nowMillis)
            val diagnosticsSummary = formatDiagnosticsSummary(snapshotState.diagnostics)
            return PppoeDashboardUiState(
                searchQuery = query,
                selectedFilter = legacyFilter,
                selectedAccountFilter = accountFilter,
                selectedMonitoringFilter = monitoringFilter,
                allSubscribers = subscribers,
                filteredSubscribers = filtered,
                totalCount = subscribers.size,
                matchingCount = filtered.size,
                accountActiveCount = accountActive,
                dueCount = due,
                suspendedCount = suspended,
                expiredCount = expired,
                accountUnknownCount = accountUnknown,
                activeCount = active,
                onlineCount = active,
                offlineCount = offline,
                unknownCount = unknown,
                totalMonitoredCount = totalMonitored,
                unmonitoredCount = unmonitored,
                unmonitoredTotalCount = unmonitored + stale,
                monitoringUnknownCount = unknown,
                staleCount = stale,
                hasSubscriberSnapshot = hasSubscriberSnapshot,
                isSnapshotAwaitingData = isSnapshotAwaitingData,
                isSnapshotPartialOrStale = isSnapshotPartialOrStale,
                snapshotStatusNote = snapshotState.lastSyncError,
                panelLastSyncAtMs = snapshotState.lastSyncAtMs,
                lastSuccessfulSnapshotAtMs = effectiveLastSuccessMs,
                snapshotAgeLabel = snapshotAgeLabel,
                diagnosticsSummary = diagnosticsSummary,
                panelReportedSubscriberCount = snapshotState.reportedSubscriberCount,
                subscriberDataSource = snapshotState.dataSource,
                hasMonitoringData = hasMonitoringData,
                lastMonitoringSyncAtMs = lastMonitoringSyncAtMs,
                isMonitoringStale = isMonitoringStale,
                totalDueBdt = totalDue,
                monthlyRecurringTotalBdt = monthlyRecurring,
                defaultPortalPassword = defaultPassword
            )
        }
    }
}
