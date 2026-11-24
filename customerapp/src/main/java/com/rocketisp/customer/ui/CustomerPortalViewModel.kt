package com.rocketisp.customer.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ComplaintCategory
import com.rocketisp.customer.model.ComplaintPriority
import com.rocketisp.customer.model.ComplaintStatus
import com.rocketisp.customer.model.CustomerComplaint
import com.rocketisp.customer.model.IspPublicConfig
import com.rocketisp.customer.model.MfsGateway
import com.rocketisp.customer.model.MfsPayment
import com.rocketisp.customer.model.PaymentCategory
import com.rocketisp.customer.model.PaymentStatus
import com.rocketisp.customer.model.SyncedSubscriber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface CustomerUiState<out T> {
    data object Loading : CustomerUiState<Nothing>
    data class Success<T>(val data: T) : CustomerUiState<T>
    data class Error(val message: String) : CustomerUiState<Nothing>
}

@OptIn(ExperimentalCoroutinesApi::class)
class CustomerPortalViewModel(
    private val repository: CustomerPortalRepository,
    private val currentUserId: String
) : ViewModel() {

    private val rawBillingProfileState: StateFlow<CustomerUiState<BillingProfile?>> =
        repository.observeBillingProfile(currentUserId)
            .map<BillingProfile?, CustomerUiState<BillingProfile?>> { CustomerUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing billing profile", rootError)
                emit(CustomerUiState.Error(rootError.message ?: "Failed to load billing details"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CustomerUiState.Loading
            )

    val ispPublicConfig: StateFlow<IspPublicConfig?> =
        repository.observeIspPublicConfig()
            .catch { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Error observing ISP public config", error)
                emit(null)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null
            )

    private val syncedSubscriber: StateFlow<SyncedSubscriber?> =
        rawBillingProfileState
            .map { state ->
                (state as? CustomerUiState.Success)?.data?.linkedSubscriberKey.orEmpty()
            }
            .distinctUntilChanged()
            .flatMapLatest { linkedKey ->
                if (linkedKey.isBlank()) flowOf(null)
                else repository.observeSyncedSubscriber(linkedKey)
                    .catch { error ->
                        if (error is CancellationException) throw error
                        Log.w(TAG, "Error observing synced subscriber $linkedKey", error)
                        emit(null)
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null
            )

    val billingProfileState: StateFlow<CustomerUiState<BillingProfile?>> =
        combine(rawBillingProfileState, syncedSubscriber, ispPublicConfig) { rawState, synced, config ->
            when (rawState) {
                is CustomerUiState.Loading -> CustomerUiState.Loading
                is CustomerUiState.Error -> rawState
                is CustomerUiState.Success -> {
                    val base = rawState.data ?: return@combine CustomerUiState.Success(null)
                    CustomerUiState.Success(mergeSyncedBillingProfile(base, synced, config))
                }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = CustomerUiState.Loading
        )

    val paymentsState: StateFlow<CustomerUiState<List<MfsPayment>>> =
        repository.observePayments(currentUserId)
            .map<List<MfsPayment>, CustomerUiState<List<MfsPayment>>> { CustomerUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing payments", rootError)
                emit(CustomerUiState.Error(rootError.message ?: "Failed to load payment history"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CustomerUiState.Loading
            )

    val complaintsState: StateFlow<CustomerUiState<List<CustomerComplaint>>> =
        repository.observeComplaints(currentUserId)
            .map<List<CustomerComplaint>, CustomerUiState<List<CustomerComplaint>>> { CustomerUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing complaints", rootError)
                emit(CustomerUiState.Error(rootError.message ?: "Failed to load support tickets"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CustomerUiState.Loading
            )

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _selectedGateway = MutableStateFlow(MfsGateway.BKASH)
    val selectedGateway: StateFlow<MfsGateway> = _selectedGateway.asStateFlow()

    private val _gatewayFilter = MutableStateFlow<MfsGateway?>(null)
    val gatewayFilter: StateFlow<MfsGateway?> = _gatewayFilter.asStateFlow()

    private val _complaintFilter = MutableStateFlow<ComplaintStatus?>(null)
    val complaintFilter: StateFlow<ComplaintStatus?> = _complaintFilter.asStateFlow()

    private val _feedback = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val feedback: SharedFlow<String> = _feedback.asSharedFlow()

    fun selectGateway(gateway: MfsGateway) {
        _selectedGateway.value = gateway
    }

    fun setGatewayFilter(gateway: MfsGateway?) {
        _gatewayFilter.value = gateway
    }

    fun setComplaintFilter(status: ComplaintStatus?) {
        _complaintFilter.value = status
    }

    fun linkPppoeAccount(
        pppoeUsername: String,
        pppoePassword: String,
        existingProfile: BillingProfile?,
        onSuccess: (SyncedSubscriber) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.linkSubscriberWithPppoeCredentials(
                userId = currentUserId,
                pppoeUsername = pppoeUsername,
                pppoePassword = pppoePassword,
                existingProfile = existingProfile
            )
            _isBusy.value = false
            result.fold(
                onSuccess = { synced ->
                    _feedback.tryEmit("Connected PPPoE account: ${synced.subscriberId} (${synced.packageName})")
                    onSuccess(synced)
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Could not connect PPPoE account.")
                }
            )
        }
    }

    fun saveContactDetails(
        existingProfile: BillingProfile?,
        customerName: String,
        phoneNumber: String,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.saveBillingProfileContact(
                userId = currentUserId,
                existingProfile = existingProfile,
                customerName = customerName,
                phoneNumber = phoneNumber
            )
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Contact details updated.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to update contact details.")
                }
            )
        }
    }

    fun submitPayment(
        subscriberId: String,
        gateway: MfsGateway,
        amountText: String,
        transactionId: String,
        senderNumber: String,
        billingMonth: String,
        paymentType: PaymentCategory,
        note: String,
        onSuccess: () -> Unit
    ) {
        val amount = amountText.trim().toLongOrNull()
        if (amount == null || amount <= 0L) {
            _feedback.tryEmit("Enter a valid payment amount in BDT.")
            return
        }
        val normalizedTrx = CustomerPortalRepository.normalizeTrxId(transactionId)
        val existingPayments = (paymentsState.value as? CustomerUiState.Success)?.data.orEmpty()
        if (existingPayments.any {
                it.transactionId.equals(normalizedTrx, ignoreCase = true) &&
                    it.status != PaymentStatus.REJECTED.name
            }
        ) {
            _feedback.tryEmit("TxnID $normalizedTrx has already been submitted.")
            return
        }

        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.submitMfsPayment(
                userId = currentUserId,
                subscriberId = subscriberId,
                gateway = gateway,
                amountBdt = amount,
                transactionId = transactionId,
                senderNumber = senderNumber,
                billingMonth = billingMonth,
                paymentType = paymentType,
                note = note
            )
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit(
                        "${gateway.displayName} TxnID $normalizedTrx sent for Admin verification (৳$amount). Due will clear once Admin verifies."
                    )
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to submit TxnID for verification.")
                }
            )
        }
    }

    fun deleteSubmittedPayment(paymentId: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.deleteSubmittedPayment(currentUserId, paymentId)
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Payment request removed.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Could not remove payment request.")
                }
            )
        }
    }

    fun submitComplaint(
        subscriberId: String,
        phoneNumber: String,
        category: ComplaintCategory,
        priority: ComplaintPriority,
        subject: String,
        description: String,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.submitComplaint(
                userId = currentUserId,
                subscriberId = subscriberId,
                phoneNumber = phoneNumber,
                category = category,
                priority = priority,
                subject = subject,
                description = description
            )
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Support ticket submitted to Rocket ISP Admin.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to submit support ticket.")
                }
            )
        }
    }

    fun resolveComplaint(complaintId: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.resolveComplaint(currentUserId, complaintId)
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Support ticket marked as Resolved.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Could not update ticket.")
                }
            )
        }
    }

    fun deleteOpenComplaint(complaintId: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.deleteOpenComplaint(currentUserId, complaintId)
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("Support ticket removed.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Could not remove ticket.")
                }
            )
        }
    }

    companion object {
        private const val TAG = "RocketCareVM"
        private const val STOP_TIMEOUT_MILLIS = 5000L

        fun mergeSyncedBillingProfile(
            base: BillingProfile,
            synced: SyncedSubscriber?,
            config: IspPublicConfig?
        ): BillingProfile {
            val bkash = config?.bkashMerchantNumber?.takeIf { it.isNotBlank() } ?: base.bkashMerchantNumber
            val nagad = config?.nagadMerchantNumber?.takeIf { it.isNotBlank() } ?: base.nagadMerchantNumber
            val rocket = config?.rocketMerchantNumber?.takeIf { it.isNotBlank() } ?: base.rocketMerchantNumber

            if (synced == null) {
                return base.copy(
                    bkashMerchantNumber = bkash,
                    nagadMerchantNumber = nagad,
                    rocketMerchantNumber = rocket
                )
            }

            val adminUpdateIsNewer =
                (synced.updatedAt?.seconds ?: 0L) >= (base.updatedAt?.seconds ?: 0L)

            return base.copy(
                customerName = synced.customerName.ifBlank { base.customerName },
                subscriberId = synced.subscriberId.ifBlank { base.subscriberId },
                phoneNumber = synced.phoneNumber.ifBlank { base.phoneNumber },
                packageName = synced.packageName.ifBlank { base.packageName },
                monthlyFeeBdt = synced.monthlyFeeBdt,
                dueAmountBdt = if (adminUpdateIsNewer) synced.dueAmountBdt else base.dueAmountBdt,
                billingCycle = synced.billingCycle.ifBlank { base.billingCycle },
                connectionStatus = if (adminUpdateIsNewer) synced.connectionStatus else base.connectionStatus,
                bkashMerchantNumber = bkash,
                nagadMerchantNumber = nagad,
                rocketMerchantNumber = rocket
            )
        }
    }
}
