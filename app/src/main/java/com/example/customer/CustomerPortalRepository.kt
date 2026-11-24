package com.example.customer

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class CustomerPortalRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
    private val localStore: CustomerLocalBridgeStore? = null
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        localStore = CustomerLocalBridgeStore.getInstance(context)
    )

    private fun isLocalSession(userId: String): Boolean =
        localStore != null && userId.startsWith("pppoe_")

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("Please log in with your PPPoE Username and Password.")
    }

    fun observeBillingProfile(userId: String): Flow<BillingProfile?> {
        if (isLocalSession(userId)) {
            return localStore!!.observeBillingProfile(userId)
        }
        return flow {
            val docRef = db.collection("users").document(userId)
                .collection("billing_profile").document(PROFILE_DOC_ID)
            emitAll(
                docRef.snapshots()
                    .map { snapshot ->
                        if (!snapshot.exists()) null
                        else snapshot.toObject(
                            BillingProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val exceptionToLog = firestoreError ?: (error as? Exception)
                        if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                            handleFirestoreError(exceptionToLog, OperationType.GET, docRef.path)
                        }
                        throw error
                    }
            )
        }
    }

    fun observePayments(userId: String): Flow<List<MfsPayment>> {
        if (isLocalSession(userId)) {
            return localStore!!.observePayments(userId)
        }
        return flow {
            val colRef = db.collection("users").document(userId).collection("payments")
            emitAll(
                colRef.snapshots()
                    .map { snapshot ->
                        snapshot.toObjects(
                            MfsPayment::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                    }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val exceptionToLog = firestoreError ?: (error as? Exception)
                        if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                            handleFirestoreError(exceptionToLog, OperationType.LIST, colRef.path)
                        }
                        throw error
                    }
            )
        }
    }

    fun observeComplaints(userId: String): Flow<List<CustomerComplaint>> {
        if (isLocalSession(userId)) {
            return localStore!!.observeComplaints(userId)
        }
        return flow {
            val colRef = db.collection("users").document(userId).collection("complaints")
            emitAll(
                colRef.snapshots()
                    .map { snapshot ->
                        snapshot.toObjects(
                            CustomerComplaint::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                    }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val exceptionToLog = firestoreError ?: (error as? Exception)
                        if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                            handleFirestoreError(exceptionToLog, OperationType.LIST, colRef.path)
                        }
                        throw error
                    }
            )
        }
    }

    fun observeIspPublicConfig(useLocalOnly: Boolean = false): Flow<IspPublicConfig?> {
        if (useLocalOnly && localStore != null) {
            return localStore.observeIspPublicConfig()
        }
        return flow {
            val docRef = db.collection("isp_config").document(AdminSyncRepository.PUBLIC_CONFIG_DOC_ID)
            emitAll(
                docRef.snapshots()
                    .map { snapshot ->
                        if (!snapshot.exists()) null
                        else snapshot.toObject(
                            IspPublicConfig::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val exceptionToLog = firestoreError ?: (error as? Exception)
                        if (exceptionToLog != null && auth.currentUser != null) {
                            handleFirestoreError(exceptionToLog, OperationType.GET, docRef.path)
                        }
                        throw error
                    }
            )
        }
    }

    fun observeSyncedSubscriber(
        subscriberKey: String,
        useLocalOnly: Boolean = false
    ): Flow<SyncedSubscriber?> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (useLocalOnly && localStore != null) {
            return localStore.observeSyncedSubscriber(cleanKey)
        }
        return flow {
            if (cleanKey.length < 2) {
                emit(null)
                return@flow
            }
            val docRef = db.collection("subscribers").document(cleanKey)
            emitAll(
                docRef.snapshots()
                    .map { snapshot ->
                        if (!snapshot.exists()) null
                        else snapshot.toObject(
                            SyncedSubscriber::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val exceptionToLog = firestoreError ?: (error as? Exception)
                        if (exceptionToLog != null && auth.currentUser != null) {
                            handleFirestoreError(exceptionToLog, OperationType.GET, docRef.path)
                        }
                        throw error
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

            val claimToken = MainPanelDomBridge.computeClaimToken(key, pppoePassword)
            val claimRef = db.collection("subscriber_claims").document(claimToken)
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
                    "This PPPoE account is already linked to another customer session."
                )
            }

            if (claimedUid.isBlank()) {
                claimRef.update(
                    mapOf(
                        "linkedUserId" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val subKey = claimSnap.getString("subscriberKey").orEmpty().ifBlank { key }
            val subRef = db.collection("subscribers").document(subKey)
            docPath = subRef.path
            val subSnap = subRef.get().await()
            val synced = subSnap.toObject(
                SyncedSubscriber::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: throw IllegalStateException("Synced subscriber record could not be found.")

            if (synced.linkedUserId.isBlank()) {
                subRef.update(
                    mapOf(
                        "linkedUserId" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val ispConfig = runCatching {
                db.collection("isp_config")
                    .document(AdminSyncRepository.PUBLIC_CONFIG_DOC_ID)
                    .get().await()
                    .toObject(IspPublicConfig::class.java)
            }.getOrNull()

            val profileRef = db.collection("users").document(uid)
                .collection("billing_profile").document(PROFILE_DOC_ID)
            docPath = profileRef.path

            val bkash = ispConfig?.bkashMerchantNumber?.takeIf { it.isNotBlank() }
                ?: existingProfile?.bkashMerchantNumber.orEmpty()
            val nagad = ispConfig?.nagadMerchantNumber?.takeIf { it.isNotBlank() }
                ?: existingProfile?.nagadMerchantNumber.orEmpty()
            val rocket = ispConfig?.rocketMerchantNumber?.takeIf { it.isNotBlank() }
                ?: existingProfile?.rocketMerchantNumber.orEmpty()

            if (existingProfile == null) {
                profileRef.set(
                    mapOf(
                        "userId" to uid,
                        "customerName" to synced.customerName,
                        "subscriberId" to synced.subscriberId,
                        "linkedSubscriberKey" to synced.subscriberKey,
                        "phoneNumber" to synced.phoneNumber,
                        "packageName" to synced.packageName,
                        "monthlyFeeBdt" to synced.monthlyFeeBdt,
                        "dueAmountBdt" to synced.dueAmountBdt,
                        "billingCycle" to synced.billingCycle,
                        "connectionStatus" to synced.connectionStatus,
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
                        "customerName" to synced.customerName,
                        "subscriberId" to synced.subscriberId,
                        "linkedSubscriberKey" to synced.subscriberKey,
                        "phoneNumber" to synced.phoneNumber,
                        "packageName" to synced.packageName,
                        "monthlyFeeBdt" to synced.monthlyFeeBdt,
                        "dueAmountBdt" to synced.dueAmountBdt,
                        "billingCycle" to synced.billingCycle,
                        "connectionStatus" to synced.connectionStatus,
                        "bkashMerchantNumber" to bkash,
                        "nagadMerchantNumber" to nagad,
                        "rocketMerchantNumber" to rocket,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            Result.success(synced)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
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

            val docRef = db.collection("users").document(uid)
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
        currentProfile: BillingProfile?,
        subscriberId: String,
        gateway: MfsGateway,
        amountBdt: Long,
        transactionId: String,
        senderNumber: String,
        billingMonth: String,
        paymentType: PaymentCategory,
        note: String,
        verifyImmediately: Boolean = false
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
                note = note,
                verifyImmediately = verifyImmediately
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

            val paymentRef = db.collection("users").document(uid).collection("payments").document()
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

            if (verifyImmediately) {
                val batch = db.batch()
                batch.update(
                    paymentRef,
                    mapOf(
                        "status" to PaymentStatus.VERIFIED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                applyProfileCredit(batch, uid, currentProfile, amountBdt)
                batch.commit().await()
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun verifyPaymentWithTxnAndAccount(
        userId: String,
        payment: MfsPayment,
        enteredTrxId: String,
        enteredAccountNumber: String,
        currentProfile: BillingProfile?
    ): Result<Unit> {
        val docPath = "users/$userId/payments/${payment.id}"
        if (isLocalSession(userId)) {
            return localStore!!.verifyPaymentWithTxnAndAccount(
                userId = userId,
                payment = payment,
                enteredTrxId = enteredTrxId,
                enteredAccountNumber = enteredAccountNumber
            )
        }
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            require(payment.id.isNotBlank()) { "Payment ID must not be blank." }

            val normalizedEnteredTrx = normalizeTrxId(enteredTrxId)
            val normalizedRecordTrx = normalizeTrxId(payment.transactionId)
            val normalizedEnteredAcc = normalizeAccountNumber(enteredAccountNumber)
            val normalizedRecordAcc = normalizeAccountNumber(payment.senderNumber)

            require(normalizedEnteredTrx.length >= 6) {
                "Enter the full Send Money TxnID to verify."
            }
            require(normalizedEnteredAcc.length >= 10) {
                "Enter the full Sender Account Number used for Send Money."
            }
            require(normalizedEnteredTrx == normalizedRecordTrx) {
                "TxnID does not match this Send Money submission."
            }
            require(normalizedEnteredAcc == normalizedRecordAcc) {
                "Account Number does not match the Send Money sender number."
            }

            val paymentRef = db.collection("users").document(uid)
                .collection("payments").document(payment.id)

            val batch = db.batch()
            batch.update(
                paymentRef,
                mapOf(
                    "status" to PaymentStatus.VERIFIED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            applyProfileCredit(batch, uid, currentProfile, payment.amountBdt)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    private fun applyProfileCredit(
        batch: com.google.firebase.firestore.WriteBatch,
        uid: String,
        currentProfile: BillingProfile?,
        paidAmountBdt: Long
    ) {
        if (currentProfile == null) return
        val profileRef = db.collection("users").document(uid)
            .collection("billing_profile").document(PROFILE_DOC_ID)
        val updatedDue = (currentProfile.dueAmountBdt - paidAmountBdt).coerceAtLeast(0L)
        val updatedStatus = if (updatedDue == 0L) {
            ConnectionStatus.ACTIVE.name
        } else {
            currentProfile.connectionStatus
        }
        batch.update(
            profileRef,
            mapOf(
                "dueAmountBdt" to updatedDue,
                "connectionStatus" to updatedStatus,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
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

            db.collection("users").document(uid).collection("payments").document(paymentId)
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

            val compRef = db.collection("users").document(uid).collection("complaints").document()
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

            db.collection("users").document(uid).collection("complaints").document(complaintId)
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

            db.collection("users").document(uid).collection("complaints").document(complaintId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        const val PROFILE_DOC_ID = "current"

        fun normalizeTrxId(raw: String): String = raw.trim().uppercase()

        fun normalizeAccountNumber(raw: String): String =
            raw.filter { it.isDigit() }
    }
}
