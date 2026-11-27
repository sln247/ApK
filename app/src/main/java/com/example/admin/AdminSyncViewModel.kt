package com.example.admin

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.customer.AdminSyncRepository
import com.example.customer.ComplaintStatus
import com.example.customer.ConnectionStatus
import com.example.customer.CustomerComplaint
import com.example.customer.ExtractedMainPanelSubscriber
import com.example.customer.IspPublicConfig
import com.example.customer.MainPanelDomBridge
import com.example.customer.MfsPayment
import com.example.customer.PppoeEndpointSyncResult
import com.example.customer.ScreenShareSession
import com.example.customer.SupportChatMessage
import com.example.customer.SupportChatThread
import com.example.customer.SyncedSubscriber
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AdminSyncViewModel(
    private val repository: AdminSyncRepository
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
            _isAdminVerified.value = repository.verifyAdminStatus(user)
            _isCheckingAdmin.value = false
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

    fun unlinkCustomerGoogleAccount(subscriber: SyncedSubscriber) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.adminUnlinkSubscriberDevice(subscriber)
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Device link reset for ${subscriber.subscriberId}. Customer can log in on any Google account now.")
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
                val deleteResult = repository.adminDeleteAllSubscribers()
                deleteResult.fold(
                    onSuccess = { clearedCount ->
                        if (onFreshResync != null) {
                            val syncResult = onFreshResync()
                            when {
                                syncResult.success -> {
                                    _feedback.tryEmit(
                                        "Cleared $clearedCount old record(s) and freshly synced ${syncResult.syncedCount} subscriber(s)."
                                    )
                                }
                                syncResult.needsPanelLogin -> {
                                    _feedback.tryEmit(
                                        "Cleared $clearedCount old record(s). Log into Cloud Panel to run Fresh Sync."
                                    )
                                }
                                else -> {
                                    _feedback.tryEmit(
                                        syncResult.errorMessage
                                            ?: "Cleared $clearedCount old record(s), but fresh sync could not complete."
                                    )
                                }
                            }
                        } else {
                            _feedback.tryEmit("Cleared $clearedCount subscriber(s) from Cloud & local cache.")
                        }
                    },
                    onFailure = { e ->
                        _feedback.tryEmit(e.message ?: "Failed to clear synced subscribers.")
                    }
                )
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
