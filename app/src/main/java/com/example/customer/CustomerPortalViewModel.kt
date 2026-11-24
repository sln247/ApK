package com.example.customer

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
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

    private val useLocalBridge: Boolean = currentUserId.startsWith("pppoe_")

    val ispPublicConfig: StateFlow<IspPublicConfig?> =
        repository.observeIspPublicConfig(useLocalOnly = useLocalBridge)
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
                else repository.observeSyncedSubscriber(linkedKey, useLocalOnly = useLocalBridge)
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
                    val merged = mergeSyncedBillingProfile(base, synced, config)
                    CustomerUiState.Success(merged)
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
                emit(CustomerUiState.Error(rootError.message ?: "Failed to load complaints"))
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
        onSuccess: () -> Unit = {}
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
                    _feedback.tryEmit("Connected Main Panel account: ${synced.subscriberId} (${synced.packageName})")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Could not connect PPPoE account.")
                }
            )
        }
    }

    fun saveBillingProfile(
        existingProfile: BillingProfile?,
        customerName: String,
        subscriberId: String,
        phoneNumber: String,
        packageName: String,
        monthlyFeeText: String,
        dueAmountText: String,
        billingCycle: String,
        connectionStatus: ConnectionStatus,
        bkashMerchantNumber: String,
        nagadMerchantNumber: String,
        rocketMerchantNumber: String,
        onSuccess: () -> Unit
    ) {
        val monthlyFee = monthlyFeeText.trim().toLongOrNull()
        val dueAmount = dueAmountText.trim().toLongOrNull()
        if (monthlyFee == null || monthlyFee < 0L || dueAmount == null || dueAmount < 0L) {
            _feedback.tryEmit("Enter valid BDT numbers for monthly fee and due amount.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.saveBillingProfile(
                userId = currentUserId,
                existingProfile = existingProfile,
                customerName = customerName,
                subscriberId = subscriberId,
                phoneNumber = phoneNumber,
                packageName = packageName,
                monthlyFeeBdt = monthlyFee,
                dueAmountBdt = dueAmount,
                billingCycle = billingCycle,
                connectionStatus = connectionStatus,
                bkashMerchantNumber = bkashMerchantNumber,
                nagadMerchantNumber = nagadMerchantNumber,
                rocketMerchantNumber = rocketMerchantNumber
            )
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("PPPoE billing profile saved.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to save billing profile.")
                }
            )
        }
    }

    fun submitPayment(
        currentProfile: BillingProfile?,
        subscriberId: String,
        gateway: MfsGateway,
        amountText: String,
        transactionId: String,
        senderNumber: String,
        billingMonth: String,
        paymentType: PaymentCategory,
        note: String,
        verifyImmediately: Boolean,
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
                    it.status == PaymentStatus.VERIFIED.name
            }
        ) {
            _feedback.tryEmit("TxnID $normalizedTrx is already verified on a paid bill.")
            return
        }

        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.submitMfsPayment(
                userId = currentUserId,
                currentProfile = currentProfile,
                subscriberId = subscriberId,
                gateway = gateway,
                amountBdt = amount,
                transactionId = transactionId,
                senderNumber = senderNumber,
                billingMonth = billingMonth,
                paymentType = paymentType,
                note = note,
                verifyImmediately = verifyImmediately
            )
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    val statusMsg = if (verifyImmediately) {
                        "${gateway.displayName} TxnID $normalizedTrx verified. Bill marked Paid (৳$amount)!"
                    } else {
                        "${gateway.displayName} Send Money submitted (৳$amount). Verify TxnID & Account No. to mark Paid."
                    }
                    _feedback.tryEmit(statusMsg)
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to submit Send Money payment.")
                }
            )
        }
    }

    fun verifyPaymentWithTxnAndAccount(
        payment: MfsPayment,
        enteredTrxId: String,
        enteredAccountNumber: String,
        currentProfile: BillingProfile?,
        onSuccess: () -> Unit = {}
    ) {
        val normalizedTrx = CustomerPortalRepository.normalizeTrxId(enteredTrxId)
        val existingPayments = (paymentsState.value as? CustomerUiState.Success)?.data.orEmpty()
        if (existingPayments.any {
                it.id != payment.id &&
                    it.transactionId.equals(normalizedTrx, ignoreCase = true) &&
                    it.status == PaymentStatus.VERIFIED.name
            }
        ) {
            _feedback.tryEmit("TxnID $normalizedTrx is already verified on another payment.")
            return
        }

        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.verifyPaymentWithTxnAndAccount(
                userId = currentUserId,
                payment = payment,
                enteredTrxId = enteredTrxId,
                enteredAccountNumber = enteredAccountNumber,
                currentProfile = currentProfile
            )
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _feedback.tryEmit("TxnID & Account No. verified. Bill marked Paid (৳${payment.amountBdt})!")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "TxnID / Account Number verification failed.")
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
                    _feedback.tryEmit("Pending payment record removed.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Could not remove payment.")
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
                    _feedback.tryEmit("Complaint submitted to Rocket ISP support.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Failed to submit complaint.")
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
                    _feedback.tryEmit("Complaint marked as Resolved.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Could not update complaint.")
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
                    _feedback.tryEmit("Complaint ticket removed.")
                    onSuccess()
                },
                onFailure = { e ->
                    _feedback.tryEmit(e.message ?: "Could not remove complaint.")
                }
            )
        }
    }

    companion object {
        private const val TAG = "CustomerPortalVM"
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
