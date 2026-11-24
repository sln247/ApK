package com.example.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.customer.AdminSyncRepository
import com.example.customer.ConnectionStatus
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.MainPanelDomBridge
import com.example.customer.SyncedSubscriber
import com.google.firebase.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PanelRefreshOutcome(
    val panelSyncedCount: Int = 0,
    val note: String? = null
)

data class PppoeDashboardUiState(
    val searchQuery: String = "",
    val selectedStatus: ConnectionStatus? = null,
    val allSubscribers: List<SyncedSubscriber> = emptyList(),
    val filteredSubscribers: List<SyncedSubscriber> = emptyList(),
    val totalCount: Int = 0,
    val activeCount: Int = 0,
    val dueCount: Int = 0,
    val suspendedCount: Int = 0,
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

    private val _selectedStatus = MutableStateFlow<ConnectionStatus?>(null)
    val selectedStatus: StateFlow<ConnectionStatus?> = _selectedStatus.asStateFlow()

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
            (local + cloud)
                .distinctBy { it.subscriberKey }
                .sortedByDescending { it.updatedAt ?: Timestamp(0, 0) }
        }
    }

    val uiState: StateFlow<PppoeDashboardUiState> = combine(
        mergedSubscribersFlow,
        _searchQuery,
        _selectedStatus
    ) { subscribers, query, statusFilter ->
        val filtered = filterSubscribers(
            subscribers = subscribers,
            query = query,
            statusFilter = statusFilter
        )
        var active = 0
        var due = 0
        var suspended = 0
        var totalDue = 0L
        var monthlyRecurring = 0L
        subscribers.forEach { sub ->
            when (ConnectionStatus.fromRaw(sub.connectionStatus)) {
                ConnectionStatus.ACTIVE -> active++
                ConnectionStatus.DUE -> due++
                ConnectionStatus.SUSPENDED -> suspended++
            }
            totalDue += sub.dueAmountBdt.coerceAtLeast(0L)
            monthlyRecurring += sub.monthlyFeeBdt.coerceAtLeast(0L)
        }
        PppoeDashboardUiState(
            searchQuery = query,
            selectedStatus = statusFilter,
            allSubscribers = subscribers,
            filteredSubscribers = filtered,
            totalCount = subscribers.size,
            activeCount = active,
            dueCount = due,
            suspendedCount = suspended,
            totalDueBdt = totalDue,
            monthlyRecurringTotalBdt = monthlyRecurring,
            defaultPortalPassword = defaultPassword
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = PppoeDashboardUiState(defaultPortalPassword = defaultPassword)
    )

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun clearSearch() {
        _searchQuery.value = ""
    }

    fun selectStatusFilter(status: ConnectionStatus?) {
        _selectedStatus.value = if (_selectedStatus.value == status) null else status
    }

    fun clearAllFilters() {
        _searchQuery.value = ""
        _selectedStatus.value = null
    }

    fun refreshFromPanel(onRequestPanelSync: (suspend () -> PanelRefreshOutcome)? = null) {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val cloudCount = withContext(Dispatchers.IO) {
                    val repo = adminSyncRepository
                    if (localStore.getLocalSubscribersSnapshot().any { it.claimToken.isBlank() }) {
                        if (repo != null) {
                            repo.applyPortalPasswordToUnclaimed(defaultPassword)
                        } else {
                            localStore.applyPortalPasswordToUnclaimed(defaultPassword)
                        }
                    }
                    repo?.refreshSubscribersFromCloud()?.getOrNull() ?: 0
                }
                val panelOutcome = onRequestPanelSync?.invoke()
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

    companion object {
        fun filterSubscribers(
            subscribers: List<SyncedSubscriber>,
            query: String,
            statusFilter: ConnectionStatus? = null
        ): List<SyncedSubscriber> {
            val trimmed = query.trim()
            val normalizedQueryKey = MainPanelDomBridge.normalizeSubscriberKey(trimmed)
            return subscribers.filter { sub ->
                val matchesStatus = statusFilter == null ||
                    ConnectionStatus.fromRaw(sub.connectionStatus) == statusFilter
                if (!matchesStatus) return@filter false

                if (trimmed.isEmpty()) return@filter true

                sub.subscriberId.contains(trimmed, ignoreCase = true) ||
                    sub.subscriberKey.contains(trimmed, ignoreCase = true) ||
                    (normalizedQueryKey.isNotEmpty() && sub.subscriberKey.contains(normalizedQueryKey, ignoreCase = true)) ||
                    sub.customerName.contains(trimmed, ignoreCase = true) ||
                    sub.phoneNumber.contains(trimmed, ignoreCase = true) ||
                    sub.packageName.contains(trimmed, ignoreCase = true)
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
