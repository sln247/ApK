package com.rocketisp.customer.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
import com.rocketisp.customer.data.CachedIspTelemetrySnapshot
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.data.IspTelemetryResolver
import com.rocketisp.customer.data.IspTelemetrySnapshot
import com.rocketisp.customer.data.PppoeClaimUtils
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ComplaintCategory
import com.rocketisp.customer.model.ComplaintPriority
import com.rocketisp.customer.model.ComplaintStatus
import com.rocketisp.customer.model.ConnectionStatus
import com.rocketisp.customer.model.CustomerComplaint
import com.rocketisp.customer.model.IspNotice
import com.rocketisp.customer.model.IspPublicConfig
import com.rocketisp.customer.model.MfsGateway
import com.rocketisp.customer.model.MfsPayment
import com.rocketisp.customer.model.PaymentCategory
import com.rocketisp.customer.model.PaymentStatus
import com.rocketisp.customer.model.ScreenShareSession
import com.rocketisp.customer.model.SupportChatMessage
import com.rocketisp.customer.model.SupportChatThread
import com.rocketisp.customer.model.SyncedSubscriber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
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
    private val fallbackSubscriberKey: String = "",
    private val appContext: Context? = null
) : ViewModel() {

    private val refreshTrigger = MutableStateFlow(0)
    private val normalizedFallbackKey: String = PppoeClaimUtils.normalizeSubscriberKey(fallbackSubscriberKey)
    private val lastKnownProfile = MutableStateFlow<BillingProfile?>(
        appContext?.let { CustomerSessionPrefs.loadCachedBillingProfile(it, currentUserId) }
    )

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
            repository.observeIspPublicConfig()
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

    private val cachedNotices = MutableStateFlow<List<IspNotice>>(
        appContext?.let { CustomerSessionPrefs.loadCachedNotices(it) }.orEmpty()
    )
    private val _hasLiveNoticeSnapshot = MutableStateFlow(false)
    val hasLiveNoticeSnapshot: StateFlow<Boolean> = _hasLiveNoticeSnapshot.asStateFlow()

    val activeNotices: StateFlow<List<IspNotice>> =
        refreshTrigger.flatMapLatest {
            repository.observeNotices()
                .onEach { allNotices ->
                    cachedNotices.value = allNotices
                    _hasLiveNoticeSnapshot.value = true
                    appContext?.let { CustomerSessionPrefs.saveCachedNotices(it, allNotices) }
                }
                .map { allNotices ->
                    allNotices.filter { it.active && it.title.isNotBlank() }
                }
                .catch { error ->
                    if (error is CancellationException) throw error
                    Log.w(TAG, "Error observing notices", error)
                    emit(cachedNotices.value.filter { it.active && it.title.isNotBlank() })
                }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = cachedNotices.value.filter { it.active && it.title.isNotBlank() }
        )

    val effectiveSubscriberKey: StateFlow<String> =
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

    val syncedSubscriber: StateFlow<SyncedSubscriber?> =
        combine(effectiveSubscriberKey, refreshTrigger) { linkedKey, _ -> linkedKey }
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
                started = SharingStarted.Eagerly,
                initialValue = null
            )

    private val cachedTelemetryByKey = MutableStateFlow<CachedIspTelemetrySnapshot?>(
        appContext?.let { ctx ->
            val key = normalizedFallbackKey
            if (key.isNotBlank()) CustomerSessionPrefs.loadCachedIspTelemetry(ctx, currentUserId, key) else null
        }
    )

    private val telemetryTicker = flow {
        emit(System.currentTimeMillis())
        while (currentCoroutineContext().isActive) {
            delay(10_000L)
            emit(System.currentTimeMillis())
        }
    }

    val ispTelemetryState: StateFlow<IspTelemetrySnapshot> =
        combine(effectiveSubscriberKey, syncedSubscriber, telemetryTicker) { key, synced, nowMs ->
            val activeKey = synced?.subscriberKey?.takeIf { it.isNotBlank() } ?: key
            var currentCached = cachedTelemetryByKey.value
            if (appContext != null && activeKey.isNotBlank() &&
                (currentCached == null || currentCached.subscriberKey != activeKey)
            ) {
                currentCached = CustomerSessionPrefs.loadCachedIspTelemetry(appContext, currentUserId, activeKey)
                cachedTelemetryByKey.value = currentCached
            }
            if (synced != null && activeKey.isNotBlank()) {
                val updatedCache = IspTelemetryResolver.updateCachedSnapshot(currentCached, synced, nowMs)
                if (updatedCache != null && updatedCache != currentCached) {
                    cachedTelemetryByKey.value = updatedCache
                    appContext?.let { ctx ->
                        CustomerSessionPrefs.saveCachedIspTelemetry(ctx, currentUserId, activeKey, updatedCache)
                    }
                    currentCached = updatedCache
                }
            }
            IspTelemetryResolver.resolve(synced = synced, cached = currentCached, nowMs = nowMs)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = IspTelemetryResolver.resolve(
                synced = null,
                cached = cachedTelemetryByKey.value,
                nowMs = System.currentTimeMillis()
            )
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
                appContext?.let { CustomerSessionPrefs.saveCachedBillingProfile(it, currentUserId, resolved.data) }
            }
            resolved
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = lastKnownProfile.value?.let { CustomerUiState.Success(it) } ?: CustomerUiState.Loading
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
                    emit(CustomerUiState.Error(rootError.message ?: "Failed to load support tickets"))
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

    val screenShareSession: StateFlow<ScreenShareSession?> =
        combine(effectiveSubscriberKey, refreshTrigger) { key, _ -> key }
            .flatMapLatest { key ->
                if (key.isBlank()) flowOf(null)
                else repository.observeScreenShareSession(key)
                    .catch { error ->
                        if (error is CancellationException) throw error
                        emit(null)
                    }
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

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

    fun syncFcmToken(token: String, subscriberKey: String, appVersionCode: Int) {
        val clean = token.trim()
        if (clean.length < 20) return
        viewModelScope.launch(Dispatchers.IO) {
            repository.registerFcmToken(
                userId = currentUserId,
                subscriberKey = subscriberKey,
                token = clean,
                appVersionCode = appVersionCode
            )
        }
    }

    fun sendSupportChatMessage(text: String) {
        if (_isChatSending.value) return
        val profile = (billingProfileState.value as? CustomerUiState.Success)?.data
        val synced = syncedSubscriber.value
        val key = effectiveSubscriberKey.value.ifBlank {
            PppoeClaimUtils.normalizeSubscriberKey(profile?.subscriberId.orEmpty())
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

    fun declineOrEndScreenShare() {
        val profile = (billingProfileState.value as? CustomerUiState.Success)?.data
        val synced = syncedSubscriber.value
        val key = effectiveSubscriberKey.value
        if (key.isBlank()) return
        val subId = profile?.subscriberId?.takeIf { it.isNotBlank() }
            ?: synced?.subscriberId?.takeIf { it.isNotBlank() }
            ?: key
        val name = profile?.customerName?.takeIf { it.isNotBlank() }
            ?: synced?.customerName?.takeIf { it.isNotBlank() }
            ?: subId
        viewModelScope.launch(Dispatchers.IO) {
            repository.endScreenShareSession(
                subscriberKey = key,
                subscriberId = subId,
                customerName = name
            )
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
