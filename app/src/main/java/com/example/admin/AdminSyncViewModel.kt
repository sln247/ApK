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
import com.example.customer.SyncedSubscriber
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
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
            .catch { error ->
                unwrapError("subscribers", error)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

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
            val result = repository.syncExtractedSubscribersBatch(rows, defaultPassword)
            _isBusy.value = false
            result.fold(
                onSuccess = { count ->
                    _extractedRows.value = emptyList()
                    _feedback.tryEmit("Synced $count subscriber(s) to Customer Portal cloud directory.")
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to sync captured subscribers.")
                }
            )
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

    fun syncLocalCapturedToCloud() {
        viewModelScope.launch {
            _isBusy.value = true
            val outcome = repository.syncLocalBridgeToCloud()
            _isBusy.value = false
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
