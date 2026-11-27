package com.example.customer

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
    private val currentUserId: String,
    private val fallbackSubscriberKey: String = ""
) : ViewModel() {

    private val refreshTrigger = MutableStateFlow(0)
    private val normalizedFallbackKey: String = MainPanelDomBridge.normalizeSubscriberKey(fallbackSubscriberKey)
    private val useLocalBridge: Boolean = currentUserId.startsWith("pppoe_")
    private val lastKnownProfile = MutableStateFlow<BillingProfile?>(null)

    private val rawBillingProfileState: StateFlow<CustomerUiState<BillingProfile?>> =
        refreshTrigger.flatMapLatest {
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
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = CustomerUiState.Loading
        )

    val ispPublicConfig: StateFlow<IspPublicConfig?> =
        refreshTrigger.flatMapLatest {
            repository.observeIspPublicConfig(useLocalOnly = useLocalBridge)
                .catch { error ->
                    if (error is CancellationException) throw error
                    Log.w(TAG, "Error observing ISP public config", error)
                    emit(null)
                }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = null
        )

    private val effectiveSubscriberKey: StateFlow<String> =
        rawBillingProfileState
            .map { state ->
                val fromProfile = (state as? CustomerUiState.Success)?.data?.linkedSubscriberKey.orEmpty()
                fromProfile.ifBlank { normalizedFallbackKey }
            }
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = normalizedFallbackKey
            )

    private val syncedSubscriber: StateFlow<SyncedSubscriber?> =
        combine(effectiveSubscriberKey, refreshTrigger) { linkedKey, _ -> linkedKey }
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
                started = SharingStarted.Eagerly,
                initialValue = null
            )

    val billingProfileState: StateFlow<CustomerUiState<BillingProfile?>> =
        combine(rawBillingProfileState, syncedSubscriber, ispPublicConfig) { rawState, synced, config ->
            val cached = lastKnownProfile.value
            val resolved: CustomerUiState<BillingProfile?> = when (rawState) {
                is CustomerUiState.Loading -> {
                    when {
                        synced != null -> CustomerUiState.Success(synthesizeBillingProfile(currentUserId, synced, config))
                        cached != null -> CustomerUiState.Success(mergeSyncedBillingProfile(cached, null, config))
                        else -> CustomerUiState.Loading
                    }
                }
                is CustomerUiState.Error -> {
                    when {
                        synced != null -> CustomerUiState.Success(synthesizeBillingProfile(currentUserId, synced, config))
                        cached != null -> CustomerUiState.Success(mergeSyncedBillingProfile(cached, null, config))
                        else -> rawState
                    }
                }
                is CustomerUiState.Success -> {
                    val base = rawState.data
                    when {
                        base != null -> CustomerUiState.Success(mergeSyncedBillingProfile(base, synced, config))
                        synced != null -> CustomerUiState.Success(synthesizeBillingProfile(currentUserId, synced, config))
                        cached != null && normalizedFallbackKey.isNotBlank() ->
                            CustomerUiState.Success(mergeSyncedBillingProfile(cached, null, config))
                        else -> CustomerUiState.Success(null)
                    }
                }
            }
            if (resolved is CustomerUiState.Success && resolved.data != null) {
                lastKnownProfile.value = resolved.data
            }
            resolved
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = CustomerUiState.Loading
        )

    val paymentsState: StateFlow<CustomerUiState<List<MfsPayment>>> =
        refreshTrigger.flatMapLatest {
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
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = CustomerUiState.Loading
        )

    val complaintsState: StateFlow<CustomerUiState<List<CustomerComplaint>>> =
        refreshTrigger.flatMapLatest {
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
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = CustomerUiState.Loading
        )

    val supportChatThread: StateFlow<SupportChatThread?> =
        combine(effectiveSubscriberKey, refreshTrigger) { key, _ -> key }
            .flatMapLatest { key ->
                if (key.isBlank()) flowOf(null)
                else repository.observeSupportChatThread(key)
                    .catch { error ->
                        if (error is CancellationException) throw error
                        emit(null)
                    }
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val supportChatMessages: StateFlow<List<SupportChatMessage>> =
        combine(effectiveSubscriberKey, refreshTrigger) { key, _ -> key }
            .flatMapLatest { key ->
                if (key.isBlank()) flowOf(emptyList())
                else repository.observeSupportChatMessages(key)
                    .catch { error ->
                        if (error is CancellationException) throw error
                        emit(emptyList())
                    }
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _isChatSending = MutableStateFlow(false)
    val isChatSending: StateFlow<Boolean> = _isChatSending.asStateFlow()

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

    fun refreshBillingData() {
        refreshTrigger.value += 1
        _feedback.tryEmit("Refreshing billing & tariff details...")
    }

    fun sendSupportChatMessage(text: String) {
        if (_isChatSending.value) return
        val profile = (billingProfileState.value as? CustomerUiState.Success)?.data
        val synced = syncedSubscriber.value
        val key = effectiveSubscriberKey.value.ifBlank {
            MainPanelDomBridge.normalizeSubscriberKey(profile?.subscriberId.orEmpty())
        }
        val subId = profile?.subscriberId?.takeIf { it.isNotBlank() }
            ?: synced?.subscriberId?.takeIf { it.isNotBlank() }
            ?: key
        val name = profile?.customerName?.takeIf { it.isNotBlank() }
            ?: synced?.customerName?.takeIf { it.isNotBlank() }
            ?: subId
        viewModelScope.launch(Dispatchers.IO) {
            _isChatSending.value = true
            val res = repository.sendCustomerChatMessage(
                subscriberKey = key,
                subscriberId = subId,
                customerName = name,
                text = text
            )
            _isChatSending.value = false
            res.onFailure { err ->
                _feedback.tryEmit(err.message ?: "Failed to send chat message.")
            }
        }
    }

    fun markSupportChatRead() {
        val key = effectiveSubscriberKey.value
        if (key.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            repository.markChatReadByCustomer(key)
        }
    }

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
                    _feedback.tryEmit(e.message ?: "Failed to submit Send Money payment.")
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

        fun synthesizeBillingProfile(
            userId: String,
            synced: SyncedSubscriber,
            config: IspPublicConfig?
        ): BillingProfile {
            return BillingProfile(
                userId = userId,
                customerName = synced.customerName.ifBlank { synced.subscriberId },
                subscriberId = synced.subscriberId,
                linkedSubscriberKey = synced.subscriberKey,
                phoneNumber = synced.phoneNumber,
                packageName = synced.packageName.ifBlank { "Rocket Fiber Broadband" },
                monthlyFeeBdt = synced.monthlyFeeBdt,
                dueAmountBdt = synced.dueAmountBdt,
                billingCycle = synced.billingCycle.ifBlank { "Monthly • Due 10th" },
                connectionStatus = synced.connectionStatus.ifBlank { ConnectionStatus.ACTIVE.name },
                bkashMerchantNumber = config?.bkashMerchantNumber.orEmpty(),
                nagadMerchantNumber = config?.nagadMerchantNumber.orEmpty(),
                rocketMerchantNumber = config?.rocketMerchantNumber.orEmpty()
            )
        }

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

            val baseSeconds = base.updatedAt?.seconds ?: 0L
            val syncedSeconds = synced.updatedAt?.seconds ?: 0L
            val baseIsNewer = baseSeconds > 0L && syncedSeconds > 0L && baseSeconds > syncedSeconds + 2L
            val keepNewerClearedBase = baseIsNewer && base.dueAmountBdt < synced.dueAmountBdt

            return base.copy(
                customerName = synced.customerName.ifBlank { base.customerName },
                subscriberId = synced.subscriberId.ifBlank { base.subscriberId },
                linkedSubscriberKey = base.linkedSubscriberKey.ifBlank { synced.subscriberKey },
                phoneNumber = synced.phoneNumber.ifBlank { base.phoneNumber },
                packageName = synced.packageName.ifBlank { base.packageName },
                monthlyFeeBdt = if (synced.monthlyFeeBdt > 0L) synced.monthlyFeeBdt else base.monthlyFeeBdt,
                dueAmountBdt = if (keepNewerClearedBase) base.dueAmountBdt else synced.dueAmountBdt,
                billingCycle = if (keepNewerClearedBase) base.billingCycle.ifBlank { synced.billingCycle } else synced.billingCycle.ifBlank { base.billingCycle },
                connectionStatus = if (keepNewerClearedBase) base.connectionStatus.ifBlank { synced.connectionStatus } else synced.connectionStatus.ifBlank { base.connectionStatus },
                bkashMerchantNumber = bkash,
                nagadMerchantNumber = nagad,
                rocketMerchantNumber = rocket
            )
        }
    }
}
