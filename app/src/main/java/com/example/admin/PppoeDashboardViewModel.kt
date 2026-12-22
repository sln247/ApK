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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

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
    val allSubscribers: List<SyncedSubscriber> = emptyList(),
    val filteredSubscribers: List<SyncedSubscriber> = emptyList(),
    val totalCount: Int = 0,
    val activeCount: Int = 0,
    val offlineCount: Int = 0,
    val unknownCount: Int = 0,
    val totalMonitoredCount: Int = 0,
    val unmonitoredCount: Int = 0,
    val staleCount: Int = 0,
    val dueCount: Int = 0,
    val suspendedCount: Int = 0,
    val expiredCount: Int = 0,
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

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _feedback = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val feedback: SharedFlow<String> = _feedback.asSharedFlow()

    private val defaultPassword: String = MainPanelDomBridge.defaultPppoePortalPassword()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            if (localStore.getLocalSubscribersSnapshot().any { it.claimToken.isBlank() }) {
                val repo = adminSyncRepository
                if (repo != null) {
                    repo.applyPortalPasswordToUnclaimed(defaultPassword)
                } else {
                    localStore.applyPortalPasswordToUnclaimed(defaultPassword)
                }
            }
        }
    }

    private val mergedSubscribersFlow: Flow<List<SyncedSubscriber>> = run {
        val localFlow = localStore.observeLocalSubscribers()
        val cloudFlow = adminSyncRepository?.observeSyncedSubscribers()
            ?.catch { error ->
                if (error is CancellationException) throw error
                emit(emptyList())
            }
            ?: flowOf(emptyList())

        combine(localFlow, cloudFlow) { local, cloud ->
            val allowed = if (localStore.hasAuthoritativeSyncSnapshot()) {
                localStore.getAuthoritativeKeysSnapshot()
            } else {
                null
            }
            val mergedByKey = linkedMapOf<String, SyncedSubscriber>()
            local.forEach { sub ->
                if (allowed == null || sub.subscriberKey in allowed) {
                    mergedByKey[sub.subscriberKey] = sub
                }
            }
            cloud.forEach { c ->
                if (allowed != null && c.subscriberKey !in allowed) return@forEach
                val existing = mergedByKey[c.subscriberKey]
                val cloudHasNoMonitoringRecord = !c.hasMonitoringSnapshot &&
                    c.monitoringStatus.isBlank() &&
                    c.monitoringUpdatedAtMs <= 0L
                val cloudHasOlderMonitoring = existing != null &&
                    existing.hasMonitoringSnapshot &&
                    c.monitoringUpdatedAtMs > 0L &&
                    existing.monitoringUpdatedAtMs > c.monitoringUpdatedAtMs
                mergedByKey[c.subscriberKey] = if (existing != null) {
                    val mergedProfile = c.copy(
                        clientCode = c.clientCode.ifBlank { existing.clientCode },
                        panelCustomerId = c.panelCustomerId.ifBlank { existing.panelCustomerId },
                        customerName = c.customerName.ifBlank { existing.customerName },
                        phoneNumber = c.phoneNumber.ifBlank { existing.phoneNumber },
                        packageName = c.packageName.ifBlank { existing.packageName },
                        billingCycle = c.billingCycle.ifBlank { existing.billingCycle },
                        connectionDate = c.connectionDate.ifBlank { existing.connectionDate },
                        address = c.address.ifBlank { existing.address },
                        zoneArea = c.zoneArea.ifBlank { existing.zoneArea },
                        subZoneBox = c.subZoneBox.ifBlank { existing.subZoneBox },
                        connectionType = c.connectionType.ifBlank { existing.connectionType },
                        ipAddress = c.ipAddress.ifBlank { existing.ipAddress },
                        macAddress = c.macAddress.ifBlank { existing.macAddress }
                    )
                    if (existing.hasMonitoringSnapshot && (cloudHasNoMonitoringRecord || cloudHasOlderMonitoring)) mergedProfile.copy(
                        activeOnline = existing.activeOnline,
                        hasMonitoringSnapshot = true,
                        monitoringStatus = existing.monitoringStatus,
                        liveIp = c.liveIp.ifBlank { existing.liveIp },
                        uptime = c.uptime.ifBlank { existing.uptime },
                        callerIdMac = c.callerIdMac.ifBlank { existing.callerIdMac },
                        rxRate = c.rxRate.ifBlank { existing.rxRate },
                        txRate = c.txRate.ifBlank { existing.txRate },
                        rxTotal = c.rxTotal.ifBlank { existing.rxTotal },
                        txTotal = c.txTotal.ifBlank { existing.txTotal },
                        nasInterface = c.nasInterface.ifBlank { existing.nasInterface },
                        pingDetails = c.pingDetails.ifBlank { existing.pingDetails },
                        peakRxRate = com.example.customer.IspRateUtils.pickHigherRate(c.peakRxRate, existing.peakRxRate),
                        peakTxRate = com.example.customer.IspRateUtils.pickHigherRate(c.peakTxRate, existing.peakTxRate),
                        monitoringUpdatedAtMs = maxOf(c.monitoringUpdatedAtMs, existing.monitoringUpdatedAtMs),
                        trafficSamplesCsv = if (c.monitoringUpdatedAtMs >= existing.monitoringUpdatedAtMs && c.trafficSamplesCsv.isNotBlank()) {
                            c.trafficSamplesCsv
                        } else {
                            existing.trafficSamplesCsv.ifBlank { c.trafficSamplesCsv }
                        }
                    ) else mergedProfile
                } else {
                    c
                }
            }
            mergedByKey.values.sortedByDescending { it.updatedAt ?: Timestamp(0, 0) }
        }
    }

    val uiState: StateFlow<PppoeDashboardUiState> = combine(
        mergedSubscribersFlow,
        _searchQuery,
        _selectedFilter
    ) { subscribers, query, accountFilter ->
        val nowMillis = System.currentTimeMillis()
        val hasMonitoringData = subscribers.any { it.hasMonitoringSnapshot }
        val filtered = filterSubscribers(
            subscribers = subscribers,
            query = query,
            filter = accountFilter,
            nowMillis = nowMillis,
            hasMonitoringData = hasMonitoringData
        )
        var active = 0
        var offline = 0
        var unknown = 0
        var unmonitored = 0
        var stale = 0
        var due = 0
        var suspended = 0
        var expired = 0
        var totalDue = 0L
        var monthlyRecurring = 0L
        var lastMonitoringSyncAtMs = 0L
        subscribers.forEach { sub ->
            if (sub.hasMonitoringSnapshot && sub.monitoringUpdatedAtMs > lastMonitoringSyncAtMs) {
                lastMonitoringSyncAtMs = sub.monitoringUpdatedAtMs
            }
            val subExpired = isSubscriberExpired(sub, nowMillis)
            if (subExpired) {
                expired++
            }
            when (resolveCardMonitoringState(sub, nowMillis)) {
                CardMonitoringState.ONLINE -> if (hasMonitoringData) active++
                CardMonitoringState.OFFLINE -> if (hasMonitoringData) offline++
                CardMonitoringState.UNKNOWN -> unknown++
                CardMonitoringState.STALE -> stale++
                CardMonitoringState.UNMONITORED -> unmonitored++
            }
            if (isSubscriberSuspended(sub)) {
                suspended++
            }
            if (ConnectionStatus.fromRaw(sub.connectionStatus) == ConnectionStatus.DUE) {
                due++
            }
            totalDue += sub.dueAmountBdt.coerceAtLeast(0L)
            monthlyRecurring += sub.monthlyFeeBdt.coerceAtLeast(0L)
        }
        val totalMonitored = active + offline + unknown
        val isMonitoringStale = hasMonitoringData && (
            lastMonitoringSyncAtMs <= 0L ||
                (nowMillis - lastMonitoringSyncAtMs) > MONITORING_STALE_THRESHOLD_MS
            )
        PppoeDashboardUiState(
            searchQuery = query,
            selectedFilter = accountFilter,
            allSubscribers = subscribers,
            filteredSubscribers = filtered,
            totalCount = subscribers.size,
            activeCount = active,
            offlineCount = offline,
            unknownCount = unknown,
            totalMonitoredCount = totalMonitored,
            unmonitoredCount = unmonitored,
            staleCount = stale,
            dueCount = due,
            suspendedCount = suspended,
            expiredCount = expired,
            hasMonitoringData = hasMonitoringData,
            lastMonitoringSyncAtMs = lastMonitoringSyncAtMs,
            isMonitoringStale = isMonitoringStale,
            totalDueBdt = totalDue,
            monthlyRecurringTotalBdt = monthlyRecurring,
            defaultPortalPassword = defaultPassword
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
        _selectedFilter.value = if (filter != PppoeAccountFilter.ALL && _selectedFilter.value == filter) {
            PppoeAccountFilter.ALL
        } else {
            filter
        }
    }

    fun clearAllFilters() {
        _searchQuery.value = ""
        _selectedFilter.value = PppoeAccountFilter.ALL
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
                        val repo = adminSyncRepository
                        if (localStore.getLocalSubscribersSnapshot().any { it.claimToken.isBlank() }) {
                            if (repo != null) {
                                repo.applyPortalPasswordToUnclaimed(defaultPassword)
                            } else {
                                localStore.applyPortalPasswordToUnclaimed(defaultPassword)
                            }
                        }
                        repo?.syncLocalBridgeToCloud(defaultPassword)
                        repo?.refreshSubscribersFromCloud()?.getOrNull() ?: 0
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
            val raw = rawPanelStatus.trim()
            if (raw.contains("inactive", ignoreCase = true) ||
                raw.contains("suspend", ignoreCase = true) ||
                raw.contains("disable", ignoreCase = true) ||
                raw.contains("lock", ignoreCase = true)
            ) {
                return true
            }
            return ConnectionStatus.fromRaw(connectionStatus) == ConnectionStatus.SUSPENDED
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
            val mapped = when (statusFilter) {
                null -> PppoeAccountFilter.ALL
                ConnectionStatus.ACTIVE -> PppoeAccountFilter.ACTIVE
                ConnectionStatus.DUE -> PppoeAccountFilter.DUE
                ConnectionStatus.SUSPENDED -> PppoeAccountFilter.SUSPENDED
            }
            return filterSubscribers(subscribers = subscribers, query = query, filter = mapped)
        }

        fun filterSubscribers(
            subscribers: List<SyncedSubscriber>,
            query: String,
            filter: PppoeAccountFilter = PppoeAccountFilter.ALL,
            nowMillis: Long = System.currentTimeMillis(),
            hasMonitoringData: Boolean = subscribers.any { it.hasMonitoringSnapshot }
        ): List<SyncedSubscriber> {
            val trimmed = query.trim()
            val normalizedQueryKey = MainPanelDomBridge.normalizeSubscriberKey(trimmed)
            return subscribers.filter { sub ->
                val matchesFilter = when (filter) {
                    PppoeAccountFilter.ALL -> true
                    PppoeAccountFilter.ACTIVE ->
                        isSubscriberActiveForDashboard(sub, hasMonitoringData, nowMillis)
                    PppoeAccountFilter.OFFLINE ->
                        isSubscriberOfflineForDashboard(sub, hasMonitoringData, nowMillis)
                    PppoeAccountFilter.SUSPENDED ->
                        isSubscriberSuspended(sub)
                    PppoeAccountFilter.EXPIRED ->
                        isSubscriberExpired(sub, nowMillis)
                    PppoeAccountFilter.DUE ->
                        ConnectionStatus.fromRaw(sub.connectionStatus) == ConnectionStatus.DUE
                }
                if (!matchesFilter) return@filter false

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
            if (subscriber.claimToken.isBlank()) return true
            val defaultToken = MainPanelDomBridge.computeClaimToken(
                subscriberKey = subscriber.subscriberKey,
                pppoePassword = defaultPassword
            )
            return subscriber.claimToken == defaultToken
        }
    }
}
