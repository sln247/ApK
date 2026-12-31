package com.rocketisp.customer.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import com.rocketisp.customer.FirebaseSafety
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.CloudPreferences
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.tasks.await

class CustomerPortalRepository(
    private val db: FirebaseFirestore?,
    private val auth: FirebaseAuth? = FirebaseSafety.safeAuthOrNull(),
    private val appContext: Context? = null
) {
    constructor(context: Context) : this(
        db = FirebaseSafety.safeFirestoreOrNull(context),
        auth = FirebaseSafety.safeAuthOrNull(context),
        appContext = context.applicationContext
    )

    private fun currentDb(): FirebaseFirestore? =
        appContext?.let { FirebaseSafety.safeFirestoreOrNull(it) } ?: db

    private fun requireDb(): FirebaseFirestore =
        currentDb() ?: throw IllegalStateException("Firebase Cloud services are not configured in this build.")

    private fun currentAuth(): FirebaseAuth? =
        auth ?: FirebaseSafety.safeAuthOrNull(appContext)

    private fun requireUserId(): String {
        return currentAuth()?.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google first.")
    }

    fun observeBillingProfile(userId: String): Flow<BillingProfile?> {
        return flow {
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
                        unwrapFlowError(error, OperationType.GET, docRef.path, userId)
                    }
            )
        }
    }

    fun observePayments(userId: String): Flow<List<MfsPayment>> {
        return flow {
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
                        unwrapFlowError(error, OperationType.LIST, colRef.path, userId)
                    }
            )
        }
    }

    fun observeComplaints(userId: String): Flow<List<CustomerComplaint>> {
        return flow {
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
                        unwrapFlowError(error, OperationType.LIST, colRef.path, userId)
                    }
            )
        }
    }

    fun observeIspPublicConfig(): Flow<IspPublicConfig?> {
        return flow {
            val firestore = currentDb()
            if (firestore == null) {
                emit(null)
                return@flow
            }
            val docRef = firestore.collection("isp_config").document(PUBLIC_CONFIG_DOC_ID)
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

    fun observeNotices(): Flow<List<IspNotice>> {
        return flow {
            val firestore = currentDb()
            if (firestore == null) {
                emit(emptyList())
                return@flow
            }
            val colRef = firestore.collection("notices")
            emitAll(
                colRef.snapshots()
                    .map { snapshot ->
                        snapshot.documents.mapNotNull { it.toSafeIspNotice() }
                            .sortedWith(
                                compareByDescending<IspNotice> { it.updatedAtMs }
                                    .thenByDescending { it.publishedAtMs }
                            )
                    }
                    .retryTransientFirestore()
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val exceptionToLog = firestoreError ?: (error as? Exception)
                        if (exceptionToLog != null && currentAuth()?.currentUser != null) {
                            handleFirestoreError(exceptionToLog, OperationType.LIST, colRef.path)
                        }
                        throw error
                    }
            )
        }
    }

    suspend fun registerFcmToken(
        userId: String,
        subscriberKey: String,
        token: String,
        appVersionCode: Int
    ): Result<Unit> {
        val cleanToken = token.trim().take(512)
        if (cleanToken.length < 20) return Result.success(Unit)
        val cleanSubKey = PppoeClaimUtils.normalizeSubscriberKey(subscriberKey).take(40)
        val tokenId = sha256Hex(cleanToken).take(64)
        val path = "users/$userId/fcm_tokens/$tokenId"
        return try {
            val uid = currentAuth()?.currentUser?.uid ?: return Result.success(Unit)
            if (uid != userId) return Result.success(Unit)
            val firestore = currentDb() ?: return Result.success(Unit)
            val safeVersion = appVersionCode.coerceIn(1, 1_000_000)
            firestore.collection("users").document(uid)
                .collection("fcm_tokens").document(tokenId)
                .set(
                    mapOf(
                        "userId" to uid,
                        "subscriberKey" to cleanSubKey,
                        "token" to cleanToken,
                        "platform" to "ANDROID",
                        "appId" to "rocket_care",
                        "appVersionCode" to safeVersion,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(mapFriendlyError(e))
        }
    }

    fun observeSyncedSubscriber(subscriberKey: String): Flow<SyncedSubscriber?> {
        val cleanKey = PppoeClaimUtils.normalizeSubscriberKey(subscriberKey)
        return flow {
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

    suspend fun linkSubscriberWithPppoeCredentials(
        userId: String,
        pppoeUsername: String,
        pppoePassword: String,
        existingProfile: BillingProfile?
    ): Result<SyncedSubscriber> {
        val trimmedUser = pppoeUsername.trim()
        val key = PppoeClaimUtils.normalizeSubscriberKey(trimmedUser)
        var docPath = "subscriber_claims"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch; refusing cross-user write." }
            require(trimmedUser.length in 2..40 && key.length >= 2) {
                "Enter your valid ID/IP (PPPoE Username)."
            }
            require(pppoePassword.trim().length in 4..64) {
                "Enter your PPPoE / Portal Password (at least 4 characters)."
            }

            val firestore = requireDb()
            val claimToken = PppoeClaimUtils.computeClaimToken(key, pppoePassword)
            val claimRef = firestore.collection("subscriber_claims").document(claimToken)
            docPath = claimRef.path
            val claimSnap = claimRef.get().await()
            if (!claimSnap.exists()) {
                throw IllegalArgumentException(
                    "Invalid PPPoE Username or Password, or your ISP Admin has not synced this account yet."
                )
            }

            val claimedUid = claimSnap.getString("linkedUserId").orEmpty()
            if (claimedUid.isNotBlank() && claimedUid != uid) {
                throw IllegalStateException(
                    "This PPPoE account is already linked to another Google account. Ask your ISP Admin to tap 'Reset Link' in Rocket ISP Manager, or switch to the original Google account."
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
            val synced = (if (subSnap.exists()) subSnap.toSafeSyncedSubscriber() else null)
                ?: throw IllegalStateException("Synced subscriber record could not be found.")

            if (synced.linkedUserId.isNotBlank() && synced.linkedUserId != uid) {
                throw IllegalStateException(
                    "This PPPoE subscriber record is already linked to another Google account. Ask your ISP Admin to tap 'Reset Link' in Rocket ISP Manager."
                )
            }

            check(synced.linkedUserId == uid) {
                "Account link is incomplete. Ask your ISP Admin to tap 'Reset Link', then sign in again."
            }

            val ispConfig = runCatching {
                val cfgSnap = firestore.collection("isp_config")
                    .document(PUBLIC_CONFIG_DOC_ID)
                    .get().await()
                if (cfgSnap.exists()) cfgSnap.toSafeIspPublicConfig() else null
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
                FirebaseFirestoreException.Code.UNAVAILABLE ->
                    IllegalStateException("Network unavailable. Check your internet connection and try again.", e)
                FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    IllegalStateException("Account verification blocked by cloud security rules. Ask your ISP Admin to re-sync $trimmedUser or reset link.", e)
                else -> e
            }
            Result.failure(friendly)
        }
    }

    suspend fun saveBillingProfileContact(
        userId: String,
        existingProfile: BillingProfile?,
        customerName: String,
        phoneNumber: String
    ): Result<Unit> {
        val docPath = "users/$userId/billing_profile/$PROFILE_DOC_ID"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val existing = existingProfile
                ?: throw IllegalStateException("Connect your PPPoE account first before editing contact details.")
            val trimmedName = customerName.trim()
            val trimmedPhone = phoneNumber.trim()
            require(trimmedName.length in 2..80) { "Customer name must be 2–80 characters." }
            require(trimmedPhone.length <= 20) { "Phone number is too long." }

            val firestore = requireDb()
            val updates = mutableMapOf<String, Any>(
                "customerName" to trimmedName,
                "phoneNumber" to trimmedPhone,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val linkedKey = existing.linkedSubscriberKey.trim()
            if (linkedKey.length >= 2) {
                val subSnap = runCatching {
                    firestore.collection("subscribers").document(linkedKey).get().await()
                }.getOrNull()
                if (subSnap != null && subSnap.exists()) {
                    val syncedDue = (subSnap.getLong("dueAmountBdt") ?: existing.dueAmountBdt)
                        .coerceIn(0L, 1_000_000L)
                    val syncedStatus = ConnectionStatus.fromRaw(
                        subSnap.getString("connectionStatus")
                    ).name
                    updates["dueAmountBdt"] = syncedDue
                    updates["connectionStatus"] = syncedStatus
                }
            }

            firestore.collection("users").document(uid)
                .collection("billing_profile").document(PROFILE_DOC_ID)
                .update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(mapFriendlyError(e))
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
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch; refusing cross-user write." }

            val trimmedSubId = subscriberId.trim()
            val trimmedTrx = normalizeTrxId(transactionId)
            val trimmedSender = senderNumber.trim()
            val senderDigits = normalizeAccountNumber(trimmedSender)
            val trimmedMonth = billingMonth.trim()
            val trimmedNote = note.trim()

            require(trimmedSubId.length in 2..40) { "ID/IP (PPPoE Username) must be 2–40 characters." }
            require(amountBdt in 1L..1_000_000L) { "Payment amount must be at least 1 BDT." }
            require(trimmedTrx.length in 6..40 && trimmedTrx.all { it.isLetterOrDigit() || it == '-' }) {
                "Enter a valid ${gateway.displayName} TxnID (at least 6 alphanumeric characters)."
            }
            require(trimmedSender.length in 6..20 && senderDigits.length in 10..15) {
                "Enter a valid Send Money Account Number (10–15 digits)."
            }
            require(trimmedMonth.length in 3..32) { "Billing month must be 3–32 characters." }
            require(trimmedNote.length <= 200) { "Note must be 200 characters or fewer." }

            // Guard against duplicate TxnID submission
            val existingPayments = requireDb().collection("users").document(uid).collection("payments")
                .whereEqualTo("transactionId", trimmedTrx)
                .get()
                .await()
            val hasDuplicate = existingPayments.documents.any { doc ->
                val status = doc.getString("status")
                status == PaymentStatus.SUBMITTED.name || status == PaymentStatus.VERIFIED.name
            }
            if (hasDuplicate) {
                return Result.failure(IllegalStateException("A payment with TxnID '$trimmedTrx' has already been submitted."))
            }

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
            Result.failure(mapFriendlyError(e))
        }
    }

    suspend fun deleteSubmittedPayment(userId: String, paymentId: String): Result<Unit> {
        val docPath = "users/$userId/payments/$paymentId"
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
            Result.failure(mapFriendlyError(e))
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
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }

            val trimmedSubId = subscriberId.trim()
            val trimmedPhone = phoneNumber.trim()
            val trimmedSubject = subject.trim()
            val trimmedDesc = description.trim()

            require(trimmedSubId.length in 2..40) { "ID/IP (PPPoE Username) must be 2–40 characters." }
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
            Result.failure(mapFriendlyError(e))
        }
    }

    suspend fun resolveComplaint(userId: String, complaintId: String): Result<Unit> {
        val docPath = "users/$userId/complaints/$complaintId"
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
            Result.failure(mapFriendlyError(e))
        }
    }

    suspend fun deleteOpenComplaint(userId: String, complaintId: String): Result<Unit> {
        val docPath = "users/$userId/complaints/$complaintId"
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
            Result.failure(mapFriendlyError(e))
        }
    }

    fun observeSupportChatThread(subscriberKey: String): Flow<SupportChatThread?> {
        val cleanKey = PppoeClaimUtils.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return kotlinx.coroutines.flow.flowOf(null)
        return flow {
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

    fun observeSupportChatMessages(subscriberKey: String): Flow<List<SupportChatMessage>> {
        val cleanKey = PppoeClaimUtils.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return kotlinx.coroutines.flow.flowOf(emptyList())
        return flow {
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

    suspend fun sendCustomerChatMessage(
        subscriberKey: String,
        subscriberId: String,
        customerName: String,
        text: String
    ): Result<Unit> {
        val cleanKey = PppoeClaimUtils.normalizeSubscriberKey(subscriberKey.ifBlank { subscriberId })
        val path = "support_chats/$cleanKey"
        return try {
            val uid = requireUserId()
            val trimmedText = text.trim()
            require(cleanKey.length in 2..40) { "Connect your PPPoE account first to start Live Chat." }
            require(trimmedText.length in 1..1000) { "Message must be 1–1000 characters." }

            val firestore = requireDb()
            val threadRef = firestore.collection("support_chats").document(cleanKey)
            val threadSnap = threadRef.get().await()
            val msgRef = threadRef.collection("messages").document()
            val safeSubId = subscriberId.trim().take(40).takeIf { it.length >= 2 } ?: cleanKey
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
            Result.failure(mapFriendlyError(e))
        }
    }

    suspend fun markChatReadByCustomer(subscriberKey: String): Result<Unit> {
        val cleanKey = PppoeClaimUtils.normalizeSubscriberKey(subscriberKey)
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
            Result.failure(mapFriendlyError(e))
        }
    }

    fun observeScreenShareSession(subscriberKey: String): Flow<ScreenShareSession?> {
        val cleanKey = PppoeClaimUtils.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return kotlinx.coroutines.flow.flowOf(null)
        return flow {
            val firestore = currentDb()
            if (firestore == null || currentAuth()?.currentUser == null) {
                emit(null)
                return@flow
            }
            val docRef = firestore.collection("screen_share_sessions").document(cleanKey)
            emitAll(
                docRef.snapshots()
                    .map { snapshot ->
                        if (!snapshot.exists()) null else snapshot.toSafeScreenShareSession()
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

    suspend fun startCustomerScreenShare(
        subscriberKey: String,
        subscriberId: String,
        customerName: String,
        deviceInfo: String
    ): Result<Unit> {
        val cleanKey = PppoeClaimUtils.normalizeSubscriberKey(subscriberKey.ifBlank { subscriberId })
        val path = "screen_share_sessions/$cleanKey"
        return try {
            val uid = requireUserId()
            require(cleanKey.length in 2..40) { "Connect your PPPoE account first to share screen." }
            val safeSubId = subscriberId.trim().take(40).takeIf { it.length >= 2 } ?: cleanKey
            val safeName = customerName.trim().take(80).takeIf { it.length >= 2 } ?: safeSubId
            val safeDevice = deviceInfo.trim().take(100)
            val docRef = requireDb().collection("screen_share_sessions").document(cleanKey)
            val snap = docRef.get().await()

            if (!snap.exists()) {
                docRef.set(
                    mapOf(
                        "subscriberKey" to cleanKey,
                        "subscriberId" to safeSubId,
                        "customerName" to safeName,
                        "linkedUserId" to uid,
                        "status" to "SHARING",
                        "requestedByAdminUid" to "",
                        "frameBase64" to "",
                        "frameSeq" to 0L,
                        "frameWidth" to 0,
                        "frameHeight" to 0,
                        "deviceInfo" to safeDevice,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.update(
                    mapOf(
                        "subscriberId" to safeSubId,
                        "customerName" to safeName,
                        "linkedUserId" to uid,
                        "status" to "SHARING",
                        "frameBase64" to "",
                        "frameSeq" to 0L,
                        "frameWidth" to 0,
                        "frameHeight" to 0,
                        "deviceInfo" to safeDevice,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(mapFriendlyError(e))
        }
    }

    suspend fun publishScreenShareFrame(
        subscriberKey: String,
        subscriberId: String,
        customerName: String,
        frameBase64: String,
        frameSeq: Long,
        frameWidth: Int,
        frameHeight: Int,
        deviceInfo: String
    ): Result<Unit> {
        val cleanKey = PppoeClaimUtils.normalizeSubscriberKey(subscriberKey.ifBlank { subscriberId })
        val path = "screen_share_sessions/$cleanKey"
        return try {
            val uid = requireUserId()
            require(cleanKey.length in 2..40) { "Invalid subscriber key." }
            require(frameBase64.length <= 350_000) { "Frame payload too large." }
            val safeSubId = subscriberId.trim().take(40).takeIf { it.length >= 2 } ?: cleanKey
            val safeName = customerName.trim().take(80).takeIf { it.length >= 2 } ?: safeSubId
            val safeWidth = frameWidth.coerceIn(0, 2000)
            val safeHeight = frameHeight.coerceIn(0, 3000)
            val safeSeq = frameSeq.coerceAtLeast(0L)
            val safeDevice = deviceInfo.trim().take(100)

            requireDb().collection("screen_share_sessions").document(cleanKey)
                .update(
                    mapOf(
                        "subscriberId" to safeSubId,
                        "customerName" to safeName,
                        "linkedUserId" to uid,
                        "status" to "SHARING",
                        "frameBase64" to frameBase64,
                        "frameSeq" to safeSeq,
                        "frameWidth" to safeWidth,
                        "frameHeight" to safeHeight,
                        "deviceInfo" to safeDevice,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(mapFriendlyError(e))
        }
    }

    suspend fun endScreenShareSession(
        subscriberKey: String,
        subscriberId: String = "",
        customerName: String = "",
        deviceInfo: String = ""
    ): Result<Unit> {
        val cleanKey = PppoeClaimUtils.normalizeSubscriberKey(subscriberKey.ifBlank { subscriberId })
        if (cleanKey.length < 2) return Result.success(Unit)
        val path = "screen_share_sessions/$cleanKey"
        return try {
            val uid = currentAuth()?.currentUser?.uid ?: return Result.success(Unit)
            val firestore = currentDb() ?: return Result.success(Unit)
            val docRef = firestore.collection("screen_share_sessions").document(cleanKey)
            val snap = docRef.get().await()
            if (snap.exists()) {
                val safeSubId = subscriberId.trim().take(40).takeIf { it.length >= 2 }
                    ?: snap.getString("subscriberId")?.takeIf { it.length >= 2 }
                    ?: cleanKey
                val safeName = customerName.trim().take(80).takeIf { it.length >= 2 }
                    ?: snap.getString("customerName")?.takeIf { it.length >= 2 }
                    ?: safeSubId
                val safeDevice = deviceInfo.trim().take(100).ifBlank {
                    snap.getString("deviceInfo").orEmpty().take(100)
                }
                docRef.update(
                    mapOf(
                        "subscriberId" to safeSubId,
                        "customerName" to safeName,
                        "linkedUserId" to uid,
                        "status" to "ENDED",
                        "frameBase64" to "",
                        "deviceInfo" to safeDevice,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(mapFriendlyError(e))
        }
    }

    private fun mapFriendlyError(e: Exception): Exception {
        val code = (e as? FirebaseFirestoreException)?.code
        return when (code) {
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                IllegalStateException("Network unavailable. Check your internet connection and try again.", e)
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                IllegalStateException("Cloud permission denied. Please verify your PPPoE login or ask your ISP Admin to re-sync your account.", e)
            else -> e
        }
    }

    private fun unwrapFlowError(
        error: Throwable,
        operation: OperationType,
        path: String,
        expectedUid: String?
    ): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        val activeUser = currentAuth()?.currentUser
        val shouldLog = if (expectedUid != null) {
            activeUser?.uid == expectedUid
        } else {
            activeUser != null
        }
        if (exceptionToLog != null && shouldLog) {
            handleFirestoreError(exceptionToLog, operation, path)
        }
        throw error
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

    private fun DocumentSnapshot.safeInt(field: String): Int =
        (get(field) as? Number)?.toInt() ?: 0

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
            remainingDaysText = safeStr("remainingDaysText"),
            remainingDaysCount = (get("remainingDaysCount") as? Number)?.toInt(),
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
            remainingDaysText = safeStr("remainingDaysText"),
            remainingDaysCount = (get("remainingDaysCount") as? Number)?.toInt(),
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

    private fun DocumentSnapshot.toSafeScreenShareSession(): ScreenShareSession {
        return ScreenShareSession(
            id = id,
            subscriberKey = safeStr("subscriberKey").ifBlank { id },
            subscriberId = safeStr("subscriberId"),
            customerName = safeStr("customerName"),
            linkedUserId = safeStr("linkedUserId"),
            status = safeStr("status", "ENDED"),
            requestedByAdminUid = safeStr("requestedByAdminUid"),
            frameBase64 = safeStr("frameBase64"),
            frameSeq = safeLong("frameSeq").coerceAtLeast(0L),
            frameWidth = safeInt("frameWidth").coerceAtLeast(0),
            frameHeight = safeInt("frameHeight").coerceAtLeast(0),
            deviceInfo = safeStr("deviceInfo"),
            createdAt = safeTs("createdAt"),
            updatedAt = safeTs("updatedAt")
        )
    }

    private fun DocumentSnapshot.toSafeIspNotice(): IspNotice? {
        if (!exists()) return null
        val title = safeStr("title").trim()
        if (title.isBlank()) return null
        return IspNotice(
            id = id,
            title = title,
            description = safeStr("description"),
            publishedDateLabel = safeStr("publishedDateLabel"),
            publishedAtMs = safeLong("publishedAtMs").coerceAtLeast(0L),
            updatedAtMs = safeLong("updatedAtMs").coerceAtLeast(0L),
            active = safeBool("active", default = false),
            pushSequence = safeLong("pushSequence").coerceAtLeast(0L),
            createdByUid = safeStr("createdByUid"),
            updatedByUid = safeStr("updatedByUid"),
            createdAt = safeTs("createdAt"),
            updatedAt = safeTs("updatedAt")
        )
    }

    private fun sha256Hex(raw: String): String {
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    @SuppressLint("HardwareIds")
    fun resolveCustomerDeviceId(context: Context): String {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().ifBlank { "${Build.BRAND}-${Build.MODEL}-care" }
        return sha256Hex("$androidId:${context.packageName}").take(32)
    }

    suspend fun restorePppoeSessionFromCloud(userId: String): ActivePppoeSession? {
        if (userId.isBlank()) return null
        val firestore = currentDb() ?: return null
        return try {
            val profileSnap = firestore.collection("users").document(userId)
                .collection("billing_profile").document(PROFILE_DOC_ID)
                .get()
                .await()
            if (!profileSnap.exists()) return null
            val linkedKey = PppoeClaimUtils.normalizeSubscriberKey(
                profileSnap.safeStr("linkedSubscriberKey")
            )
            val subscriberId = profileSnap.safeStr("subscriberId").trim()
            if (linkedKey.length >= 2) {
                ActivePppoeSession(
                    subscriberKey = linkedKey,
                    subscriberId = subscriberId.ifBlank { linkedKey }
                )
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, "users/$userId/billing_profile/$PROFILE_DOC_ID")
            null
        }
    }

    suspend fun ensureCustomerCloudAccountAndDevice(
        context: Context,
        userId: String,
        email: String,
        displayName: String,
        appVersionName: String,
        initialLanguageCode: String = "EN"
    ): Result<Unit> {
        val uid = currentAuth()?.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        if (uid != userId) return Result.failure(IllegalStateException("User mismatch."))
        return try {
            val firestore = requireDb()
            val safeEmail = email.trim().ifBlank { "$uid@rocket.local" }.take(160)
            val safeName = displayName.trim().ifBlank { safeEmail.substringBefore('@') }.ifBlank { "Rocket Customer" }.take(80)
            val accountRef = firestore.collection("cloud_accounts").document(uid)
            val accSnap = accountRef.get().await()
            if (!accSnap.exists()) {
                accountRef.set(
                    mapOf(
                        "userId" to uid,
                        "email" to safeEmail,
                        "displayName" to safeName,
                        "role" to "CUSTOMER",
                        "activePanelId" to "",
                        "syncStatus" to "CONNECTED",
                        "syncErrorMessage" to "",
                        "lastSyncAtMs" to 0L,
                        "lastBackupAtMs" to 0L,
                        "autoBackupEnabled" to true,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                accountRef.update(
                    mapOf(
                        "email" to safeEmail,
                        "displayName" to safeName,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val deviceId = resolveCustomerDeviceId(context)
            val deviceRef = accountRef.collection("devices").document(deviceId)
            val devSnap = deviceRef.get().await()
            val revoked = devSnap.exists() && devSnap.getBoolean("revoked") == true
            if (!revoked) {
                val devName = listOf(Build.MANUFACTURER.orEmpty().trim(), Build.MODEL.orEmpty().trim())
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(" ")
                    .ifBlank { "Android Phone" }
                    .take(80)
                val nowMs = System.currentTimeMillis()
                if (!devSnap.exists()) {
                    deviceRef.set(
                        mapOf(
                            "deviceId" to deviceId,
                            "userId" to uid,
                            "appId" to "rocket_care",
                            "deviceName" to devName,
                            "platform" to "ANDROID",
                            "appVersionName" to appVersionName.ifBlank { "1.0" }.take(32),
                            "authorized" to true,
                            "revoked" to false,
                            "lastActiveAtMs" to nowMs,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } else {
                    deviceRef.update(
                        mapOf(
                            "deviceName" to devName,
                            "appVersionName" to appVersionName.ifBlank { "1.0" }.take(32),
                            "authorized" to true,
                            "revoked" to false,
                            "lastActiveAtMs" to nowMs,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }

            val prefRef = accountRef.collection("preferences").document("default")
            if (!prefRef.get().await().exists()) {
                val safeLang = if (initialLanguageCode.equals("BN", ignoreCase = true)) "BN" else "EN"
                prefRef.set(
                    mapOf(
                        "userId" to uid,
                        "language" to safeLang,
                        "autoBackupEnabled" to true,
                        "monitoringNotificationsEnabled" to true,
                        "noticeAlertsEnabled" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "cloud_accounts/$userId")
            Result.failure(mapFriendlyError(e))
        }
    }

    fun observeDeviceRevoked(userId: String, deviceId: String): Flow<Boolean> {
        if (userId.isBlank() || deviceId.isBlank()) return kotlinx.coroutines.flow.flowOf(false)
        return flow {
            val firestore = currentDb()
            if (firestore == null) {
                emit(false)
                return@flow
            }
            val docRef = firestore.collection("cloud_accounts").document(userId)
                .collection("devices").document(deviceId)
            emitAll(
                docRef.snapshots()
                    .map { snap -> snap.exists() && snap.getBoolean("revoked") == true }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        emit(false)
                    }
            )
        }
    }

    fun observeCloudPreferences(userId: String): Flow<CloudPreferences?> {
        if (userId.isBlank()) return kotlinx.coroutines.flow.flowOf(null)
        return flow {
            val firestore = currentDb()
            if (firestore == null) {
                emit(null)
                return@flow
            }
            val docRef = firestore.collection("cloud_accounts").document(userId)
                .collection("preferences").document("default")
            emitAll(
                docRef.snapshots()
                    .map { snap ->
                        if (!snap.exists()) null
                        else CloudPreferences(
                            userId = snap.safeStr("userId", userId),
                            language = snap.safeStr("language", "EN"),
                            autoBackupEnabled = snap.safeBool("autoBackupEnabled", true),
                            monitoringNotificationsEnabled = snap.safeBool("monitoringNotificationsEnabled", true),
                            noticeAlertsEnabled = snap.safeBool("noticeAlertsEnabled", true)
                        )
                    }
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

    suspend fun saveCloudLanguagePreference(userId: String, languageCode: String): Result<Unit> {
        val uid = currentAuth()?.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in."))
        if (uid != userId) return Result.failure(IllegalStateException("User mismatch."))
        val safeLang = if (languageCode.equals("BN", ignoreCase = true)) "BN" else "EN"
        return try {
            val docRef = requireDb().collection("cloud_accounts").document(uid)
                .collection("preferences").document("default")
            val snap = docRef.get().await()
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "language" to safeLang,
                    "autoBackupEnabled" to (snap.getBoolean("autoBackupEnabled") ?: true),
                    "monitoringNotificationsEnabled" to (snap.getBoolean("monitoringNotificationsEnabled") ?: true),
                    "noticeAlertsEnabled" to (snap.getBoolean("noticeAlertsEnabled") ?: true),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "cloud_accounts/$uid/preferences/default")
            Result.failure(mapFriendlyError(e))
        }
    }

    companion object {
        const val PROFILE_DOC_ID = "current"
        const val PUBLIC_CONFIG_DOC_ID = "public_wallets"
        private val TRANSIENT_FIRESTORE_CODES = setOf(
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.ABORTED,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
            FirebaseFirestoreException.Code.UNKNOWN
        )

        fun normalizeTrxId(raw: String): String = raw.trim().uppercase()

        fun normalizeAccountNumber(raw: String): String = raw.filter { it.isDigit() }
    }
}
