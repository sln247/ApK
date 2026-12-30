package com.example.customer

import android.content.Context
import com.example.FirebaseSafety
import com.example.R
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.tasks.await

class CustomerPortalRepository(
    private val db: FirebaseFirestore?,
    private val auth: FirebaseAuth? = FirebaseSafety.safeAuthOrNull(),
    private val localStore: CustomerLocalBridgeStore? = null,
    private val appContext: Context? = null
) {
    constructor(context: Context) : this(
        db = FirestoreCacheManager.getFirestoreOrNull(context),
        auth = FirebaseSafety.safeAuthOrNull(context),
        localStore = CustomerLocalBridgeStore.getInstance(context),
        appContext = context.applicationContext
    )

    private fun currentDb(): FirebaseFirestore? =
        appContext?.let { FirestoreCacheManager.getFirestoreOrNull(it) } ?: db

    private fun requireDb(): FirebaseFirestore =
        currentDb() ?: throw IllegalStateException("Firebase Cloud Sync is not configured in this build.")

    private fun currentAuth(): FirebaseAuth? =
        auth ?: FirebaseSafety.safeAuthOrNull(appContext)

    private fun isLocalSession(userId: String): Boolean =
        localStore != null && userId.startsWith("pppoe_")

    private fun requireUserId(): String {
        return currentAuth()?.currentUser?.uid
            ?: throw IllegalStateException("Please log in with your PPPoE Username and Password.")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeBillingProfile(userId: String): Flow<BillingProfile?> {
        if (isLocalSession(userId)) {
            return localStore!!.observeBillingProfile(userId)
        }
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(null)
                    return@flow
                }
                val docRef = firestore.collection("users").document(userId)
                    .collection("billing_profile").document(PROFILE_DOC_ID)
                emitAll(
                    docRef.snapshots()
                        .map { snapshot ->
                            if (!snapshot.exists()) null else snapshot.toSafeBillingProfile()
                        }
                        .retryTransientFirestore()
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            val exceptionToLog = firestoreError ?: (error as? Exception)
                            if (exceptionToLog != null && currentAuth()?.currentUser?.uid == userId) {
                                handleFirestoreError(exceptionToLog, OperationType.GET, docRef.path)
                            }
                            throw error
                        }
                )
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observePayments(userId: String): Flow<List<MfsPayment>> {
        if (isLocalSession(userId)) {
            return localStore!!.observePayments(userId)
        }
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(emptyList())
                    return@flow
                }
                val colRef = firestore.collection("users").document(userId).collection("payments")
                emitAll(
                    colRef.snapshots()
                        .map { snapshot ->
                            snapshot.documents.mapNotNull { it.toSafeMfsPayment() }
                                .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                        }
                        .retryTransientFirestore()
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            val exceptionToLog = firestoreError ?: (error as? Exception)
                            if (exceptionToLog != null && currentAuth()?.currentUser?.uid == userId) {
                                handleFirestoreError(exceptionToLog, OperationType.LIST, colRef.path)
                            }
                            throw error
                        }
                )
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeComplaints(userId: String): Flow<List<CustomerComplaint>> {
        if (isLocalSession(userId)) {
            return localStore!!.observeComplaints(userId)
        }
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(emptyList())
                    return@flow
                }
                val colRef = firestore.collection("users").document(userId).collection("complaints")
                emitAll(
                    colRef.snapshots()
                        .map { snapshot ->
                            snapshot.documents.mapNotNull { it.toSafeCustomerComplaint() }
                                .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                        }
                        .retryTransientFirestore()
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            val exceptionToLog = firestoreError ?: (error as? Exception)
                            if (exceptionToLog != null && currentAuth()?.currentUser?.uid == userId) {
                                handleFirestoreError(exceptionToLog, OperationType.LIST, colRef.path)
                            }
                            throw error
                        }
                )
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeIspPublicConfig(useLocalOnly: Boolean = false): Flow<IspPublicConfig?> {
        if (useLocalOnly && localStore != null) {
            return localStore.observeIspPublicConfig()
        }
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(null)
                    return@flow
                }
                val docRef = firestore.collection("isp_config").document(AdminSyncRepository.PUBLIC_CONFIG_DOC_ID)
                emitAll(
                    docRef.snapshots()
                        .map { snapshot ->
                            if (!snapshot.exists()) null else snapshot.toSafeIspPublicConfig()
                        }
                        .retryTransientFirestore()
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            emit(null)
                        }
                )
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSyncedSubscriber(
        subscriberKey: String,
        useLocalOnly: Boolean = false
    ): Flow<SyncedSubscriber?> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (useLocalOnly && localStore != null) {
            return localStore.observeSyncedSubscriber(cleanKey)
        }
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (cleanKey.length < 2 || firestore == null) {
                    emit(null)
                    return@flow
                }
                val docRef = firestore.collection("subscribers").document(cleanKey)
                emitAll(
                    docRef.snapshots()
                        .map { snapshot ->
                            if (!snapshot.exists()) null else snapshot.toSafeSyncedSubscriber()
                        }
                        .retryTransientFirestore()
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            val exceptionToLog = firestoreError ?: (error as? Exception)
                            if (exceptionToLog != null && currentAuth()?.currentUser != null) {
                                handleFirestoreError(exceptionToLog, OperationType.GET, docRef.path)
                            }
                            emit(null)
                        }
                )
            }
        }
    }

    suspend fun linkSubscriberWithPppoeCredentials(
        userId: String,
        pppoeUsername: String,
        pppoePassword: String,
        existingProfile: BillingProfile?
    ): Result<SyncedSubscriber> {
        val trimmedUser = pppoeUsername.trim()
        val key = MainPanelDomBridge.normalizeSubscriberKey(trimmedUser)
        var docPath = "subscriber_claims"
        return try {
            if (isLocalSession(userId)) {
                val session = localStore!!.authenticateWithPppoe(trimmedUser, pppoePassword).getOrThrow()
                val synced = localStore.observeSyncedSubscriber(session.subscriberKey).firstOrNull()
                    ?: throw IllegalStateException("Synced subscriber record could not be found.")
                return Result.success(synced)
            }

            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch; refusing cross-user write." }
            require(trimmedUser.length in 2..40 && key.length >= 2) {
                "Enter your valid PPPoE Username / Customer ID."
            }
            require(pppoePassword.trim().length in 4..64) {
                "Enter your PPPoE / Portal Password (at least 4 characters)."
            }

            val firestore = requireDb()
            val claimToken = MainPanelDomBridge.computeClaimToken(key, pppoePassword)
            val claimRef = firestore.collection("subscriber_claims").document(claimToken)
            docPath = claimRef.path
            val claimSnap = claimRef.get().await()
            if (!claimSnap.exists()) {
                throw IllegalArgumentException(
                    "Invalid PPPoE Username or Password, or your ISP Admin has not synced this account from the Main Panel yet."
                )
            }

            val claimedUid = claimSnap.getString("linkedUserId").orEmpty()
            if (claimedUid.isNotBlank() && claimedUid != uid) {
                throw IllegalStateException(
                    "This PPPoE account is already linked to another customer session. Ask your ISP Admin to tap 'Reset Link' first."
                )
            }

            if (claimedUid.isBlank()) {
                // Linking needs admin approval: record a request and stop here.
                val requestRef = firestore.collection("link_requests").document(uid)
                docPath = requestRef.path
                requestRef.set(
                    mapOf(
                        "userId" to uid,
                        "email" to currentAuth()?.currentUser?.email.orEmpty(),
                        "subscriberKey" to claimSnap.getString("subscriberKey").orEmpty(),
                        "claimToken" to claimToken,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                throw IllegalStateException(
                    "Request sent to your ISP Admin. Sign in again after approval. / আপনার অনুরোধ পাঠানো হয়েছে, অনুমোদনের পর আবার login করুন।"
                )
            }

            val subKey = claimSnap.getString("subscriberKey").orEmpty().ifBlank { key }
            val subRef = firestore.collection("subscribers").document(subKey)
            docPath = subRef.path
            val subSnap = subRef.get().await()
            val synced = subSnap.toObject(
                SyncedSubscriber::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: throw IllegalStateException("Synced subscriber record could not be found.")

            if (synced.linkedUserId.isNotBlank() && synced.linkedUserId != uid) {
                throw IllegalStateException(
                    "This PPPoE subscriber record is already linked to another customer session. Ask your ISP Admin to tap 'Reset Link' first."
                )
            }

            check(synced.linkedUserId == uid) {
                "Account link is incomplete. Ask your ISP Admin to tap 'Reset Link', then sign in again."
            }

            val ispConfig = runCatching {
                firestore.collection("isp_config")
                    .document(AdminSyncRepository.PUBLIC_CONFIG_DOC_ID)
                    .get().await()
                    .toObject(IspPublicConfig::class.java)
            }.getOrNull()

            val profileRef = firestore.collection("users").document(uid)
                .collection("billing_profile").document(PROFILE_DOC_ID)
            docPath = profileRef.path
            val profileSnap = profileRef.get().await()

            val bkash = (ispConfig?.bkashMerchantNumber?.takeIf { it.isNotBlank() }
                ?: profileSnap.getString("bkashMerchantNumber")?.takeIf { it.isNotBlank() }
                ?: existingProfile?.bkashMerchantNumber.orEmpty()).trim().take(24)
            val nagad = (ispConfig?.nagadMerchantNumber?.takeIf { it.isNotBlank() }
                ?: profileSnap.getString("nagadMerchantNumber")?.takeIf { it.isNotBlank() }
                ?: existingProfile?.nagadMerchantNumber.orEmpty()).trim().take(24)
            val rocket = (ispConfig?.rocketMerchantNumber?.takeIf { it.isNotBlank() }
                ?: profileSnap.getString("rocketMerchantNumber")?.takeIf { it.isNotBlank() }
                ?: existingProfile?.rocketMerchantNumber.orEmpty()).trim().take(24)

            val safeSubId = synced.subscriberId.trim().take(40).takeIf { it.length >= 2 }
                ?: trimmedUser.take(40)
            val safeLinkedKey = synced.subscriberKey.trim().take(40).ifBlank { subKey }
            val safeName = synced.customerName.trim().take(80).takeIf { it.length >= 2 }
                ?: safeSubId
            val safePhone = synced.phoneNumber.trim().take(20)
            val safePkg = synced.packageName.trim().take(60).takeIf { it.length >= 2 }
                ?: "Rocket Fiber Broadband"
            val safeCycle = synced.billingCycle.trim().take(40).ifBlank { "Monthly • Due 10th" }
            val safeMonthly = synced.monthlyFeeBdt.coerceIn(0L, 1_000_000L)
            val safeDue = synced.dueAmountBdt.coerceIn(0L, 1_000_000L)
            val safeStatus = ConnectionStatus.fromRaw(synced.connectionStatus).name

            if (!profileSnap.exists()) {
                profileRef.set(
                    mapOf(
                        "userId" to uid,
                        "customerName" to safeName,
                        "subscriberId" to safeSubId,
                        "linkedSubscriberKey" to safeLinkedKey,
                        "phoneNumber" to safePhone,
                        "packageName" to safePkg,
                        "monthlyFeeBdt" to safeMonthly,
                        "dueAmountBdt" to safeDue,
                        "billingCycle" to safeCycle,
                        "connectionStatus" to safeStatus,
                        "bkashMerchantNumber" to bkash,
                        "nagadMerchantNumber" to nagad,
                        "rocketMerchantNumber" to rocket,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                profileRef.update(
                    mapOf(
                        "customerName" to safeName,
                        "subscriberId" to safeSubId,
                        "linkedSubscriberKey" to safeLinkedKey,
                        "phoneNumber" to safePhone,
                        "packageName" to safePkg,
                        "monthlyFeeBdt" to safeMonthly,
                        "dueAmountBdt" to safeDue,
                        "billingCycle" to safeCycle,
                        "connectionStatus" to safeStatus,
                        "bkashMerchantNumber" to bkash,
                        "nagadMerchantNumber" to nagad,
                        "rocketMerchantNumber" to rocket,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            Result.success(
                synced.copy(
                    subscriberKey = safeLinkedKey,
                    subscriberId = safeSubId,
                    customerName = safeName,
                    phoneNumber = safePhone,
                    packageName = safePkg,
                    monthlyFeeBdt = safeMonthly,
                    dueAmountBdt = safeDue,
                    billingCycle = safeCycle,
                    connectionStatus = safeStatus,
                    linkedUserId = uid
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            val friendly = when ((e as? FirebaseFirestoreException)?.code) {
                FirebaseFirestoreException.Code.UNAVAILABLE,
                FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                    IllegalStateException("Network unavailable. Check your internet connection and try again.", e)
                FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    IllegalStateException("Account verification blocked by cloud security rules. Ask your ISP Admin to re-sync $trimmedUser or tap Reset Link.", e)
                else -> e
            }
            Result.failure(friendly)
        }
    }

    suspend fun saveBillingProfile(
        userId: String,
        existingProfile: BillingProfile?,
        customerName: String,
        subscriberId: String,
        phoneNumber: String,
        packageName: String,
        monthlyFeeBdt: Long,
        dueAmountBdt: Long,
        billingCycle: String,
        connectionStatus: ConnectionStatus,
        bkashMerchantNumber: String,
        nagadMerchantNumber: String,
        rocketMerchantNumber: String
    ): Result<Unit> {
        val docPath = "users/$userId/billing_profile/$PROFILE_DOC_ID"
        if (isLocalSession(userId)) {
            return localStore!!.saveBillingProfile(
                userId = userId,
                customerName = customerName,
                subscriberId = subscriberId,
                phoneNumber = phoneNumber,
                packageName = packageName,
                monthlyFeeBdt = monthlyFeeBdt,
                dueAmountBdt = dueAmountBdt,
                billingCycle = billingCycle,
                connectionStatus = connectionStatus,
                bkashMerchantNumber = bkashMerchantNumber,
                nagadMerchantNumber = nagadMerchantNumber,
                rocketMerchantNumber = rocketMerchantNumber
            )
        }
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch; refusing cross-user write." }

            val trimmedName = customerName.trim()
            val trimmedSubId = subscriberId.trim()
            val trimmedPkg = packageName.trim()
            val trimmedCycle = billingCycle.trim()

            require(trimmedName.length in 2..80) { "Customer name must be 2–80 characters." }
            require(trimmedSubId.length in 2..40) { "PPPoE Username / Customer ID must be 2–40 characters." }
            require(trimmedPkg.length in 2..60) { "Package name must be 2–60 characters." }
            require(trimmedCycle.length in 1..40) { "Billing cycle must be 1–40 characters." }
            require(monthlyFeeBdt in 0L..1_000_000L) { "Monthly fee must be 0–1,000,000 BDT." }
            require(dueAmountBdt in 0L..1_000_000L) { "Due amount must be 0–1,000,000 BDT." }
            require(phoneNumber.trim().length <= 20) { "Phone number is too long." }
            require(bkashMerchantNumber.trim().length <= 24) { "bKash number is too long." }
            require(nagadMerchantNumber.trim().length <= 24) { "Nagad number is too long." }
            require(rocketMerchantNumber.trim().length <= 24) { "Rocket number is too long." }

            val docRef = requireDb().collection("users").document(uid)
                .collection("billing_profile").document(PROFILE_DOC_ID)

            val preservedLinkedKey = existingProfile?.linkedSubscriberKey.orEmpty()

            if (existingProfile == null) {
                val createPayload = mapOf(
                    "userId" to uid,
                    "customerName" to trimmedName,
                    "subscriberId" to trimmedSubId,
                    "linkedSubscriberKey" to preservedLinkedKey,
                    "phoneNumber" to phoneNumber.trim(),
                    "packageName" to trimmedPkg,
                    "monthlyFeeBdt" to monthlyFeeBdt,
                    "dueAmountBdt" to dueAmountBdt,
                    "billingCycle" to trimmedCycle,
                    "connectionStatus" to connectionStatus.name,
                    "bkashMerchantNumber" to bkashMerchantNumber.trim(),
                    "nagadMerchantNumber" to nagadMerchantNumber.trim(),
                    "rocketMerchantNumber" to rocketMerchantNumber.trim(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(createPayload).await()
            } else {
                val updatePayload = mapOf(
                    "customerName" to trimmedName,
                    "subscriberId" to trimmedSubId,
                    "linkedSubscriberKey" to preservedLinkedKey,
                    "phoneNumber" to phoneNumber.trim(),
                    "packageName" to trimmedPkg,
                    "monthlyFeeBdt" to monthlyFeeBdt,
                    "dueAmountBdt" to dueAmountBdt,
                    "billingCycle" to trimmedCycle,
                    "connectionStatus" to connectionStatus.name,
                    "bkashMerchantNumber" to bkashMerchantNumber.trim(),
                    "nagadMerchantNumber" to nagadMerchantNumber.trim(),
                    "rocketMerchantNumber" to rocketMerchantNumber.trim(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updatePayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(
                e,
                if (existingProfile == null) OperationType.CREATE else OperationType.UPDATE,
                docPath
            )
            Result.failure(e)
        }
    }

    suspend fun submitMfsPayment(
        userId: String,
        subscriberId: String,
        gateway: MfsGateway,
        amountBdt: Long,
        transactionId: String,
        senderNumber: String,
        billingMonth: String,
        paymentType: PaymentCategory,
        note: String
    ): Result<Unit> {
        var docPath = "users/$userId/payments"
        if (isLocalSession(userId)) {
            return localStore!!.submitMfsPayment(
                userId = userId,
                subscriberId = subscriberId,
                gateway = gateway,
                amountBdt = amountBdt,
                transactionId = transactionId,
                senderNumber = senderNumber,
                billingMonth = billingMonth,
                paymentType = paymentType,
                note = note
            )
        }
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch; refusing cross-user write." }

            val trimmedSubId = subscriberId.trim()
            val trimmedTrx = normalizeTrxId(transactionId)
            val trimmedSender = senderNumber.trim()
            val senderDigits = normalizeAccountNumber(trimmedSender)
            val trimmedMonth = billingMonth.trim()
            val trimmedNote = note.trim()

            require(trimmedSubId.length in 2..40) { "PPPoE Username / Customer ID must be 2–40 characters." }
            require(amountBdt in 1L..1_000_000L) { "Payment amount must be at least 1 BDT." }
            require(trimmedTrx.length in 6..40 && trimmedTrx.all { it.isLetterOrDigit() || it == '-' }) {
                "Enter a valid ${gateway.displayName} TxnID (at least 6 alphanumeric characters)."
            }
            require(trimmedSender.length in 6..20 && senderDigits.length in 10..15) {
                "Enter a valid Send Money Account Number (10–15 digits)."
            }
            require(trimmedMonth.length in 3..32) { "Billing month must be 3–32 characters." }
            require(trimmedNote.length <= 200) { "Note must be 200 characters or fewer." }

            val paymentRef = requireDb().collection("users").document(uid).collection("payments").document()
            docPath = paymentRef.path

            val paymentPayload = mapOf(
                "userId" to uid,
                "subscriberId" to trimmedSubId,
                "gateway" to gateway.name,
                "amountBdt" to amountBdt,
                "transactionId" to trimmedTrx,
                "senderNumber" to trimmedSender,
                "billingMonth" to trimmedMonth,
                "paymentType" to paymentType.name,
                "status" to PaymentStatus.SUBMITTED.name,
                "note" to trimmedNote,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            paymentRef.set(paymentPayload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteSubmittedPayment(userId: String, paymentId: String): Result<Unit> {
        val docPath = "users/$userId/payments/$paymentId"
        if (isLocalSession(userId)) {
            return localStore!!.deleteSubmittedPayment(userId, paymentId)
        }
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(paymentId.isNotBlank()) { "Payment ID must not be blank." }

            requireDb().collection("users").document(uid).collection("payments").document(paymentId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun submitComplaint(
        userId: String,
        subscriberId: String,
        phoneNumber: String,
        category: ComplaintCategory,
        priority: ComplaintPriority,
        subject: String,
        description: String
    ): Result<Unit> {
        var docPath = "users/$userId/complaints"
        if (isLocalSession(userId)) {
            return localStore!!.submitComplaint(
                userId = userId,
                subscriberId = subscriberId,
                phoneNumber = phoneNumber,
                category = category,
                priority = priority,
                subject = subject,
                description = description
            )
        }
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }

            val trimmedSubId = subscriberId.trim()
            val trimmedPhone = phoneNumber.trim()
            val trimmedSubject = subject.trim()
            val trimmedDesc = description.trim()

            require(trimmedSubId.length in 2..40) { "PPPoE Username / Customer ID must be 2–40 characters." }
            require(trimmedPhone.length <= 20) { "Contact number is too long." }
            require(trimmedSubject.length in 3..100) { "Complaint subject must be 3–100 characters." }
            require(trimmedDesc.length in 5..500) { "Description must be 5–500 characters." }

            val compRef = requireDb().collection("users").document(uid).collection("complaints").document()
            docPath = compRef.path

            val payload = mapOf(
                "userId" to uid,
                "subscriberId" to trimmedSubId,
                "phoneNumber" to trimmedPhone,
                "category" to category.name,
                "priority" to priority.name,
                "subject" to trimmedSubject,
                "description" to trimmedDesc,
                "status" to ComplaintStatus.OPEN.name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            compRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun resolveComplaint(userId: String, complaintId: String): Result<Unit> {
        val docPath = "users/$userId/complaints/$complaintId"
        if (isLocalSession(userId)) {
            return localStore!!.updateComplaintStatus(userId, complaintId, ComplaintStatus.RESOLVED)
        }
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(complaintId.isNotBlank()) { "Complaint ID must not be blank." }

            requireDb().collection("users").document(uid).collection("complaints").document(complaintId)
                .update(
                    mapOf(
                        "status" to ComplaintStatus.RESOLVED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteOpenComplaint(userId: String, complaintId: String): Result<Unit> {
        val docPath = "users/$userId/complaints/$complaintId"
        if (isLocalSession(userId)) {
            return localStore!!.deleteOpenComplaint(userId, complaintId)
        }
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(complaintId.isNotBlank()) { "Complaint ID must not be blank." }

            requireDb().collection("users").document(uid).collection("complaints").document(complaintId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSupportChatThread(subscriberKey: String): Flow<SupportChatThread?> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return kotlinx.coroutines.flow.flowOf(null)
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null || currentAuth()?.currentUser == null) {
                    emit(null)
                    return@flow
                }
                val docRef = firestore.collection("support_chats").document(cleanKey)
                emitAll(
                    docRef.snapshots()
                        .map { snapshot ->
                            if (!snapshot.exists()) null else snapshot.toSafeSupportChatThread()
                        }
                        .retryTransientFirestore()
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            emit(null)
                        }
                )
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSupportChatMessages(subscriberKey: String): Flow<List<SupportChatMessage>> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return kotlinx.coroutines.flow.flowOf(emptyList())
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null || currentAuth()?.currentUser == null) {
                    emit(emptyList())
                    return@flow
                }
                val colRef = firestore.collection("support_chats").document(cleanKey).collection("messages")
                emitAll(
                    colRef.snapshots()
                        .map { snapshot ->
                            snapshot.documents.mapNotNull { it.toSafeSupportChatMessage() }
                                .sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                        }
                        .retryTransientFirestore()
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            emit(emptyList())
                        }
                )
            }
        }
    }

    suspend fun sendCustomerChatMessage(
        subscriberKey: String,
        subscriberId: String,
        customerName: String,
        text: String
    ): Result<Unit> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey.ifBlank { subscriberId })
        val path = "support_chats/$cleanKey"
        return try {
            val uid = currentAuth()?.currentUser?.uid
                ?: throw IllegalStateException("Please use Rocket Care app or sign in with Google to use Live Chat.")
            val trimmedText = text.trim()
            require(cleanKey.length in 2..40) { "Link your PPPoE account first to start Live Chat." }
            require(trimmedText.length in 1..1000) { "Message must be 1–1000 characters." }

            val firestore = requireDb()
            val threadRef = firestore.collection("support_chats").document(cleanKey)
            val threadSnap = threadRef.get().await()
            val msgRef = threadRef.collection("messages").document()
            val safeSubId = subscriberId.trim().take(40).ifBlank { cleanKey }
            val safeName = customerName.trim().take(80).takeIf { it.length >= 2 } ?: safeSubId
            val preview = trimmedText.take(300)

            val batch = firestore.batch()
            if (!threadSnap.exists()) {
                batch.set(
                    threadRef,
                    mapOf(
                        "subscriberKey" to cleanKey,
                        "subscriberId" to safeSubId,
                        "customerName" to safeName,
                        "linkedUserId" to uid,
                        "lastMessage" to preview,
                        "lastSenderRole" to "CUSTOMER",
                        "unreadForAdmin" to 1L,
                        "unreadForCustomer" to 0L,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.update(
                    threadRef,
                    mapOf(
                        "subscriberId" to safeSubId,
                        "customerName" to safeName,
                        "linkedUserId" to uid,
                        "lastMessage" to preview,
                        "lastSenderRole" to "CUSTOMER",
                        "unreadForAdmin" to FieldValue.increment(1L),
                        "unreadForCustomer" to 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.set(
                msgRef,
                mapOf(
                    "subscriberKey" to cleanKey,
                    "senderUid" to uid,
                    "senderRole" to "CUSTOMER",
                    "senderName" to safeName,
                    "text" to trimmedText,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun markChatReadByCustomer(subscriberKey: String): Result<Unit> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return Result.success(Unit)
        val path = "support_chats/$cleanKey"
        return try {
            if (currentAuth()?.currentUser == null) return Result.success(Unit)
            val firestore = currentDb() ?: return Result.success(Unit)
            val threadRef = firestore.collection("support_chats").document(cleanKey)
            val snap = threadRef.get().await()
            if (snap.exists() && (snap.getLong("unreadForCustomer") ?: 0L) > 0L) {
                threadRef.update(
                    mapOf(
                        "unreadForCustomer" to 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    private fun <T> Flow<T>.retryTransientFirestore(maxAttempts: Long = 4): Flow<T> =
        retryWhen { cause, attempt ->
            val firestoreError = generateSequence(cause) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            val transient = firestoreError?.code in TRANSIENT_FIRESTORE_CODES
            if (transient && attempt < maxAttempts) {
                delay(500L * (attempt + 1))
                true
            } else {
                false
            }
        }

    private fun DocumentSnapshot.safeLong(field: String): Long =
        (get(field) as? Number)?.toLong() ?: 0L

    private fun DocumentSnapshot.safeStr(field: String, default: String = ""): String =
        (get(field) as? String) ?: default

    private fun DocumentSnapshot.safeBool(field: String, default: Boolean = false): Boolean =
        (get(field) as? Boolean) ?: default

    private fun DocumentSnapshot.safeTs(field: String): Timestamp? =
        getTimestamp(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)

    private fun DocumentSnapshot.toSafeBillingProfile(): BillingProfile {
        return BillingProfile(
            userId = safeStr("userId"),
            customerName = safeStr("customerName"),
            subscriberId = safeStr("subscriberId"),
            linkedSubscriberKey = safeStr("linkedSubscriberKey"),
            phoneNumber = safeStr("phoneNumber"),
            packageName = safeStr("packageName"),
            monthlyFeeBdt = safeLong("monthlyFeeBdt").coerceAtLeast(0L),
            dueAmountBdt = safeLong("dueAmountBdt").coerceAtLeast(0L),
            billingCycle = safeStr("billingCycle", "Monthly • Due 10th").ifBlank { "Monthly • Due 10th" },
            connectionStatus = ConnectionStatus.fromRaw(safeStr("connectionStatus", ConnectionStatus.ACTIVE.name)).name,
            bkashMerchantNumber = safeStr("bkashMerchantNumber"),
            nagadMerchantNumber = safeStr("nagadMerchantNumber"),
            rocketMerchantNumber = safeStr("rocketMerchantNumber"),
            createdAt = safeTs("createdAt"),
            updatedAt = safeTs("updatedAt")
        )
    }

    private fun DocumentSnapshot.toSafeSyncedSubscriber(): SyncedSubscriber {
        return SyncedSubscriber(
            subscriberKey = safeStr("subscriberKey").ifBlank { id },
            subscriberId = safeStr("subscriberId"),
            customerName = safeStr("customerName"),
            phoneNumber = safeStr("phoneNumber"),
            packageName = safeStr("packageName"),
            monthlyFeeBdt = safeLong("monthlyFeeBdt").coerceAtLeast(0L),
            dueAmountBdt = safeLong("dueAmountBdt").coerceAtLeast(0L),
            billingCycle = safeStr("billingCycle", "Monthly • Due 10th").ifBlank { "Monthly • Due 10th" },
            connectionStatus = ConnectionStatus.fromRaw(safeStr("connectionStatus", ConnectionStatus.ACTIVE.name)).name,
            claimToken = safeStr("claimToken"),
            linkedUserId = safeStr("linkedUserId"),
            syncedByAdminUid = safeStr("syncedByAdminUid"),
            rawPanelStatus = safeStr("rawPanelStatus"),
            zoneArea = safeStr("zoneArea"),
            subZoneBox = safeStr("subZoneBox"),
            connectionType = safeStr("connectionType"),
            ipAddress = safeStr("ipAddress"),
            macAddress = safeStr("macAddress"),
            activeOnline = safeBool("activeOnline"),
            hasMonitoringSnapshot = safeBool("hasMonitoringSnapshot"),
            monitoringStatus = safeStr("monitoringStatus"),
            liveIp = safeStr("liveIp"),
            uptime = safeStr("uptime"),
            callerIdMac = safeStr("callerIdMac"),
            rxRate = safeStr("rxRate"),
            txRate = safeStr("txRate"),
            rxTotal = safeStr("rxTotal"),
            txTotal = safeStr("txTotal"),
            nasInterface = safeStr("nasInterface"),
            pingDetails = safeStr("pingDetails"),
            peakRxRate = safeStr("peakRxRate"),
            peakTxRate = safeStr("peakTxRate"),
            monitoringUpdatedAtMs = safeLong("monitoringUpdatedAtMs").coerceAtLeast(0L),
            trafficSamplesCsv = safeStr("trafficSamplesCsv"),
            createdAt = safeTs("createdAt"),
            updatedAt = safeTs("updatedAt")
        )
    }

    private fun DocumentSnapshot.toSafeMfsPayment(): MfsPayment? {
        if (!exists()) return null
        return MfsPayment(
            id = id,
            userId = safeStr("userId"),
            subscriberId = safeStr("subscriberId"),
            gateway = safeStr("gateway", MfsGateway.BKASH.name),
            amountBdt = safeLong("amountBdt").coerceAtLeast(0L),
            transactionId = safeStr("transactionId"),
            senderNumber = safeStr("senderNumber"),
            billingMonth = safeStr("billingMonth"),
            paymentType = safeStr("paymentType", PaymentCategory.MONTHLY_BILL.name),
            status = safeStr("status", PaymentStatus.SUBMITTED.name),
            note = safeStr("note"),
            createdAt = safeTs("createdAt"),
            updatedAt = safeTs("updatedAt")
        )
    }

    private fun DocumentSnapshot.toSafeCustomerComplaint(): CustomerComplaint? {
        if (!exists()) return null
        return CustomerComplaint(
            id = id,
            userId = safeStr("userId"),
            subscriberId = safeStr("subscriberId"),
            phoneNumber = safeStr("phoneNumber"),
            category = safeStr("category", ComplaintCategory.SLOW_SPEED.name),
            priority = safeStr("priority", ComplaintPriority.NORMAL.name),
            subject = safeStr("subject"),
            description = safeStr("description"),
            status = safeStr("status", ComplaintStatus.OPEN.name),
            createdAt = safeTs("createdAt"),
            updatedAt = safeTs("updatedAt")
        )
    }

    private fun DocumentSnapshot.toSafeIspPublicConfig(): IspPublicConfig {
        return IspPublicConfig(
            ispName = safeStr("ispName", "Rocket Internet ISP").ifBlank { "Rocket Internet ISP" },
            bkashMerchantNumber = safeStr("bkashMerchantNumber"),
            nagadMerchantNumber = safeStr("nagadMerchantNumber"),
            rocketMerchantNumber = safeStr("rocketMerchantNumber"),
            supportNotice = safeStr("supportNotice"),
            updatedByUid = safeStr("updatedByUid"),
            createdAt = safeTs("createdAt"),
            updatedAt = safeTs("updatedAt")
        )
    }

    private fun DocumentSnapshot.toSafeSupportChatThread(): SupportChatThread {
        return SupportChatThread(
            id = id,
            subscriberKey = safeStr("subscriberKey").ifBlank { id },
            subscriberId = safeStr("subscriberId"),
            customerName = safeStr("customerName"),
            linkedUserId = safeStr("linkedUserId"),
            lastMessage = safeStr("lastMessage"),
            lastSenderRole = safeStr("lastSenderRole", "CUSTOMER"),
            unreadForAdmin = safeLong("unreadForAdmin").coerceAtLeast(0L),
            unreadForCustomer = safeLong("unreadForCustomer").coerceAtLeast(0L),
            createdAt = safeTs("createdAt"),
            updatedAt = safeTs("updatedAt")
        )
    }

    private fun DocumentSnapshot.toSafeSupportChatMessage(): SupportChatMessage? {
        if (!exists()) return null
        return SupportChatMessage(
            id = id,
            subscriberKey = safeStr("subscriberKey"),
            senderUid = safeStr("senderUid"),
            senderRole = safeStr("senderRole", "CUSTOMER"),
            senderName = safeStr("senderName"),
            text = safeStr("text"),
            createdAt = safeTs("createdAt")
        )
    }

    companion object {
        const val PROFILE_DOC_ID = "current"
        private val TRANSIENT_FIRESTORE_CODES = setOf(
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.ABORTED,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
            FirebaseFirestoreException.Code.UNKNOWN
        )

        fun normalizeTrxId(raw: String): String = raw.trim().uppercase()

        fun normalizeAccountNumber(raw: String): String =
            raw.filter { it.isDigit() }
    }
}
