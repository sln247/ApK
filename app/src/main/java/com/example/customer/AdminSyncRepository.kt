package com.example.customer

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.tasks.await

class AdminSyncRepository(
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

    suspend fun verifyAdminStatus(user: FirebaseUser?): Boolean {
        if (user == null) return false
        if (user.isEmailVerified && user.email.equals(BOOTSTRAP_ADMIN_EMAIL, ignoreCase = true)) {
            return true
        }
        return runCatching {
            db.collection("admins").document(user.uid).get().await().exists()
        }.getOrDefault(false)
    }

    private fun requireAdminUid(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("Admin must be signed in with Google to sync Main Panel data.")
    }

    fun observeIspPublicConfig(): Flow<IspPublicConfig?> {
        val cloudFlow = flow {
            val docRef = db.collection("isp_config").document(PUBLIC_CONFIG_DOC_ID)
            emitAll(
                docRef.snapshots()
                    .map { snapshot ->
                        if (!snapshot.exists()) null
                        else snapshot.toObject(
                            IspPublicConfig::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    }
                    .onEach { cfg ->
                        if (cfg != null) localStore?.mirrorIspPublicConfig(cfg)
                    }
                    .catch { error ->
                        unwrapFirestoreFlowError(error, OperationType.GET, docRef.path)
                    }
            )
        }
        val localFlow = localStore?.observeIspPublicConfig() ?: flowOf(null)
        return combine(cloudFlow, localFlow) { cloud, local -> cloud ?: local }
    }

    fun observeSyncedSubscribers(): Flow<List<SyncedSubscriber>> {
        val cloudFlow = flow {
            val colRef = db.collection("subscribers")
            emitAll(
                colRef.snapshots()
                    .map { snapshot ->
                        snapshot.toObjects(
                            SyncedSubscriber::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ).sortedByDescending { it.updatedAt ?: Timestamp(0, 0) }
                    }
                    .onEach { list ->
                        if (list.isNotEmpty()) localStore?.mirrorSyncedSubscribers(list)
                    }
                    .catch { error ->
                        unwrapFirestoreFlowError(error, OperationType.LIST, colRef.path)
                    }
            )
        }
        val localFlow = localStore?.observeLocalSubscribers() ?: flowOf(emptyList())
        return combine(cloudFlow, localFlow) { cloud, local ->
            (cloud + local)
                .distinctBy { it.subscriberKey }
                .sortedByDescending { it.updatedAt ?: Timestamp(0, 0) }
        }
    }

    suspend fun refreshSubscribersFromCloud(): Result<Int> {
        val currentUser = auth.currentUser ?: return Result.success(0)
        if (!verifyAdminStatus(currentUser)) return Result.success(0)
        return try {
            val snapshot = db.collection("subscribers").get().await()
            val list = snapshot.toObjects(
                SyncedSubscriber::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ).sortedByDescending { it.updatedAt ?: Timestamp(0, 0) }
            if (list.isNotEmpty()) {
                localStore?.mirrorSyncedSubscribers(list)
            }
            Result.success(list.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, "subscribers")
            Result.failure(e)
        }
    }

    fun observeAllCustomerPayments(): Flow<List<MfsPayment>> {
        val cloudFlow = flow {
            val query = db.collectionGroup("payments")
            emitAll(
                query.snapshots()
                    .map { snapshot ->
                        snapshot.toObjects(
                            MfsPayment::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    }
                    .catch { error ->
                        unwrapFirestoreFlowError(error, OperationType.LIST, "collectionGroup/payments")
                    }
            )
        }
        val localFlow = localStore?.observeAllPayments() ?: flowOf(emptyList())
        return combine(cloudFlow, localFlow) { cloud, local ->
            (cloud + local)
                .distinctBy { "${it.userId}:${it.id}" }
                .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
        }
    }

    fun observeAllCustomerComplaints(): Flow<List<CustomerComplaint>> {
        val cloudFlow = flow {
            val query = db.collectionGroup("complaints")
            emitAll(
                query.snapshots()
                    .map { snapshot ->
                        snapshot.toObjects(
                            CustomerComplaint::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    }
                    .catch { error ->
                        unwrapFirestoreFlowError(error, OperationType.LIST, "collectionGroup/complaints")
                    }
            )
        }
        val localFlow = localStore?.observeAllComplaints() ?: flowOf(emptyList())
        return combine(cloudFlow, localFlow) { cloud, local ->
            (cloud + local)
                .distinctBy { "${it.userId}:${it.id}" }
                .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
        }
    }

    suspend fun saveIspPublicConfig(
        existing: IspPublicConfig?,
        ispName: String,
        bkashNumber: String,
        nagadNumber: String,
        rocketNumber: String,
        supportNotice: String
    ): Result<Unit> {
        val path = "isp_config/$PUBLIC_CONFIG_DOC_ID"
        return try {
            val adminUid = requireAdminUid()
            val trimmedIsp = ispName.trim()
            val trimmedBkash = bkashNumber.trim()
            val trimmedNagad = nagadNumber.trim()
            val trimmedRocket = rocketNumber.trim()
            val trimmedNotice = supportNotice.trim()

            require(trimmedIsp.length in 2..60) { "ISP Name must be 2–60 characters." }
            require(trimmedBkash.length <= 24) { "bKash number must be 24 characters or fewer." }
            require(trimmedNagad.length <= 24) { "Nagad number must be 24 characters or fewer." }
            require(trimmedRocket.length <= 24) { "Rocket number must be 24 characters or fewer." }
            require(trimmedNotice.length <= 240) { "Support notice must be 240 characters or fewer." }

            val docRef = db.collection("isp_config").document(PUBLIC_CONFIG_DOC_ID)
            if (existing == null) {
                docRef.set(
                    mapOf(
                        "ispName" to trimmedIsp,
                        "bkashMerchantNumber" to trimmedBkash,
                        "nagadMerchantNumber" to trimmedNagad,
                        "rocketMerchantNumber" to trimmedRocket,
                        "supportNotice" to trimmedNotice,
                        "updatedByUid" to adminUid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.update(
                    mapOf(
                        "ispName" to trimmedIsp,
                        "bkashMerchantNumber" to trimmedBkash,
                        "nagadMerchantNumber" to trimmedNagad,
                        "rocketMerchantNumber" to trimmedRocket,
                        "supportNotice" to trimmedNotice,
                        "updatedByUid" to adminUid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }.also { }
            localStore?.mirrorIspPublicConfig(
                IspPublicConfig(
                    ispName = trimmedIsp,
                    bkashMerchantNumber = trimmedBkash,
                    nagadMerchantNumber = trimmedNagad,
                    rocketMerchantNumber = trimmedRocket,
                    supportNotice = trimmedNotice,
                    updatedByUid = adminUid
                )
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(
                e,
                if (existing == null) OperationType.CREATE else OperationType.UPDATE,
                path
            )
            Result.failure(e)
        }
    }

    suspend fun upsertSyncedSubscriber(
        subscriberId: String,
        pppoePassword: String,
        customerName: String,
        phoneNumber: String,
        packageName: String,
        monthlyFeeBdt: Long,
        dueAmountBdt: Long,
        billingCycle: String,
        connectionStatus: ConnectionStatus
    ): Result<Unit> {
        val trimmedSubId = subscriberId.trim()
        val key = MainPanelDomBridge.normalizeSubscriberKey(trimmedSubId)
        val path = "subscribers/$key"
        return try {
            val adminUid = requireAdminUid()
            val trimmedPass = pppoePassword.trim()
            val trimmedName = customerName.trim()
            val trimmedPhone = phoneNumber.trim()
            val trimmedPkg = packageName.trim()
            val trimmedCycle = billingCycle.trim()

            require(trimmedSubId.length in 2..40) { "PPPoE Username / ID must be 2–40 characters." }
            require(key.length in 2..40) { "PPPoE Username must contain letters or digits." }
            require(trimmedPass.length in 4..64) { "PPPoE / Portal Password must be 4–64 characters." }
            require(trimmedName.length in 2..80) { "Customer name must be 2–80 characters." }
            require(trimmedPhone.length <= 20) { "Phone number must be 20 characters or fewer." }
            require(trimmedPkg.length in 2..60) { "Package name must be 2–60 characters." }
            require(monthlyFeeBdt in 0L..1_000_000L) { "Monthly fee must be 0–1,000,000 BDT." }
            require(dueAmountBdt in 0L..1_000_000L) { "Due amount must be 0–1,000,000 BDT." }
            require(trimmedCycle.length in 1..40) { "Billing cycle must be 1–40 characters." }

            val claimToken = MainPanelDomBridge.computeClaimToken(key, trimmedPass)
            val subRef = db.collection("subscribers").document(key)
            val existingSnap = subRef.get().await()
            val existingLinkedUid = existingSnap.getString("linkedUserId").orEmpty()
            val oldClaimToken = existingSnap.getString("claimToken").orEmpty()

            val claimRef = db.collection("subscriber_claims").document(claimToken)
            val existingClaimSnap = claimRef.get().await()

            val batch = db.batch()
            if (!existingClaimSnap.exists()) {
                batch.set(
                    claimRef,
                    mapOf(
                        "subscriberKey" to key,
                        "subscriberId" to trimmedSubId,
                        "linkedUserId" to existingLinkedUid,
                        "syncedByAdminUid" to adminUid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.update(
                    claimRef,
                    mapOf(
                        "subscriberKey" to key,
                        "subscriberId" to trimmedSubId,
                        "linkedUserId" to existingLinkedUid,
                        "syncedByAdminUid" to adminUid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            if (oldClaimToken.matches(CLAIM_TOKEN_REGEX) && oldClaimToken != claimToken) {
                batch.delete(db.collection("subscriber_claims").document(oldClaimToken))
            }

            if (!existingSnap.exists()) {
                batch.set(
                    subRef,
                    mapOf(
                        "subscriberKey" to key,
                        "subscriberId" to trimmedSubId,
                        "customerName" to trimmedName,
                        "phoneNumber" to trimmedPhone,
                        "packageName" to trimmedPkg,
                        "monthlyFeeBdt" to monthlyFeeBdt,
                        "dueAmountBdt" to dueAmountBdt,
                        "billingCycle" to trimmedCycle,
                        "connectionStatus" to connectionStatus.name,
                        "claimToken" to claimToken,
                        "linkedUserId" to "",
                        "syncedByAdminUid" to adminUid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.update(
                    subRef,
                    mapOf(
                        "subscriberId" to trimmedSubId,
                        "customerName" to trimmedName,
                        "phoneNumber" to trimmedPhone,
                        "packageName" to trimmedPkg,
                        "monthlyFeeBdt" to monthlyFeeBdt,
                        "dueAmountBdt" to dueAmountBdt,
                        "billingCycle" to trimmedCycle,
                        "connectionStatus" to connectionStatus.name,
                        "claimToken" to claimToken,
                        "linkedUserId" to existingLinkedUid,
                        "syncedByAdminUid" to adminUid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            batch.commit().await()
            localStore?.mirrorSingleSubscriber(
                SyncedSubscriber(
                    subscriberKey = key,
                    subscriberId = trimmedSubId,
                    customerName = trimmedName,
                    phoneNumber = trimmedPhone,
                    packageName = trimmedPkg,
                    monthlyFeeBdt = monthlyFeeBdt,
                    dueAmountBdt = dueAmountBdt,
                    billingCycle = trimmedCycle,
                    connectionStatus = connectionStatus.name,
                    claimToken = claimToken,
                    linkedUserId = existingLinkedUid,
                    syncedByAdminUid = adminUid
                )
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun syncExtractedSubscribersBatch(
        rows: List<ExtractedMainPanelSubscriber>,
        defaultPortalPassword: String
    ): Result<Int> {
        return try {
            requireAdminUid()
            val trimmedPass = defaultPortalPassword.trim()
            require(trimmedPass.length in 4..64) { "Default PPPoE Portal Password must be 4–64 characters." }
            require(rows.isNotEmpty()) { "No subscribers selected to sync." }

            var syncedCount = 0
            for (row in rows) {
                val chosenPass = row.pppoePassword.takeIf { it.length in 4..64 } ?: trimmedPass
                val res = upsertSyncedSubscriber(
                    subscriberId = row.subscriberId,
                    pppoePassword = chosenPass,
                    customerName = row.customerName,
                    phoneNumber = row.phoneNumber,
                    packageName = row.packageName,
                    monthlyFeeBdt = row.monthlyFeeBdt,
                    dueAmountBdt = row.dueAmountBdt,
                    billingCycle = row.billingCycle.ifBlank { "Monthly • Due 10th" },
                    connectionStatus = row.connectionStatus
                )
                if (res.isSuccess) syncedCount++
            }
            if (syncedCount == 0) {
                throw IllegalStateException("Could not sync extracted subscribers.")
            }
            Result.success(syncedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun applyPortalPasswordToUnclaimed(password: String): Result<Int> {
        return try {
            val trimmedPass = password.trim()
            require(trimmedPass.length in 4..64) { "Portal Password must be 4–64 characters." }
            val store = localStore ?: return Result.success(0)
            val targets = store.getLocalSubscribersSnapshot().filter { it.claimToken.isBlank() }
            val updatedLocal = store.applyPortalPasswordToUnclaimed(trimmedPass)

            val currentUser = auth.currentUser
            if (currentUser != null && verifyAdminStatus(currentUser)) {
                for (sub in targets) {
                    val safeName = sub.customerName.trim().take(80).takeIf { it.length >= 2 }
                        ?: sub.subscriberId.trim().take(80)
                    val safePkg = sub.packageName.trim().take(60).takeIf { it.length >= 2 }
                        ?: "Rocket Fiber Broadband"
                    val safeCycle = sub.billingCycle.trim().take(40).ifBlank { "Monthly • Due 10th" }
                    val res = upsertSyncedSubscriber(
                        subscriberId = sub.subscriberId,
                        pppoePassword = trimmedPass,
                        customerName = safeName,
                        phoneNumber = sub.phoneNumber.trim().take(20),
                        packageName = safePkg,
                        monthlyFeeBdt = sub.monthlyFeeBdt.coerceIn(0L, 1_000_000L),
                        dueAmountBdt = sub.dueAmountBdt.coerceIn(0L, 1_000_000L),
                        billingCycle = safeCycle,
                        connectionStatus = ConnectionStatus.fromRaw(sub.connectionStatus)
                    )
                    val failure = res.exceptionOrNull()
                    if (failure is FirebaseFirestoreException &&
                        failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) {
                        break
                    }
                }
            }
            Result.success(updatedLocal)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun syncAutoCapturedSnapshotToCloud(
        snapshot: AutoSyncSnapshot,
        fallbackPortalPassword: String = MainPanelDomBridge.defaultPppoePortalPassword()
    ) {
        val currentUser = auth.currentUser ?: return
        if (!verifyAdminStatus(currentUser)) return
        val safeFallback = fallbackPortalPassword.trim().takeIf { it.length in 4..64 }.orEmpty()

        runCatching {
            val hasWalletInfo = snapshot.bkashNumber.isNotBlank() ||
                snapshot.nagadNumber.isNotBlank() ||
                snapshot.rocketNumber.isNotBlank()
            if (hasWalletInfo) {
                val docRef = db.collection("isp_config").document(PUBLIC_CONFIG_DOC_ID)
                val existingSnap = docRef.get().await()
                val existing = if (existingSnap.exists()) {
                    existingSnap.toObject(IspPublicConfig::class.java)
                } else null
                saveIspPublicConfig(
                    existing = existing,
                    ispName = snapshot.ispName.ifBlank { existing?.ispName ?: "Rocket Internet ISP" },
                    bkashNumber = snapshot.bkashNumber.ifBlank { existing?.bkashMerchantNumber.orEmpty() },
                    nagadNumber = snapshot.nagadNumber.ifBlank { existing?.nagadMerchantNumber.orEmpty() },
                    rocketNumber = snapshot.rocketNumber.ifBlank { existing?.rocketMerchantNumber.orEmpty() },
                    supportNotice = snapshot.supportNotice.ifBlank { existing?.supportNotice.orEmpty() }
                )
            }

            for (row in snapshot.subscribers.take(120)) {
                if (MainPanelDomBridge.isJunkSubscriberIdentifier(row.subscriberId)) continue
                val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                if (key.length < 2) continue
                val safeName = row.customerName.trim().take(80).takeIf { it.length >= 2 }
                    ?: row.subscriberId.trim().take(80)
                val safePhone = row.phoneNumber.trim().take(20)
                val safePkg = row.packageName.trim().take(60).takeIf { it.length >= 2 }
                    ?: "Rocket Fiber Broadband"
                val safeCycle = row.billingCycle.trim().take(40).ifBlank { "Monthly • Due 10th" }

                if (row.pppoePassword.length in 4..64) {
                    val upsertResult = upsertSyncedSubscriber(
                        subscriberId = row.subscriberId,
                        pppoePassword = row.pppoePassword,
                        customerName = safeName,
                        phoneNumber = safePhone,
                        packageName = safePkg,
                        monthlyFeeBdt = row.monthlyFeeBdt.coerceIn(0L, 1_000_000L),
                        dueAmountBdt = row.dueAmountBdt.coerceIn(0L, 1_000_000L),
                        billingCycle = safeCycle,
                        connectionStatus = row.connectionStatus
                    )
                    val failure = upsertResult.exceptionOrNull()
                    if (failure is FirebaseFirestoreException &&
                        failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) {
                        break
                    }
                } else {
                    val subRef = db.collection("subscribers").document(key)
                    val existingSnap = subRef.get().await()
                    val existingClaim = existingSnap.getString("claimToken").orEmpty()
                    if (existingSnap.exists() && existingClaim.matches(CLAIM_TOKEN_REGEX)) {
                        val resolvedName = safeName.takeIf { it.length >= 2 }
                            ?: existingSnap.getString("customerName")?.takeIf { it.length >= 2 }
                            ?: row.subscriberId.trim().take(80)
                        val resolvedPhone = safePhone
                            .ifBlank { existingSnap.getString("phoneNumber").orEmpty().take(20) }
                        val resolvedPkg = row.packageName.trim().take(60).takeIf { it.length >= 2 }
                            ?: existingSnap.getString("packageName")?.takeIf { it.length >= 2 }
                            ?: "Rocket Fiber Broadband"
                        subRef.update(
                            mapOf(
                                "customerName" to resolvedName,
                                "phoneNumber" to resolvedPhone,
                                "packageName" to resolvedPkg,
                                "monthlyFeeBdt" to if (row.monthlyFeeBdt > 0L) row.monthlyFeeBdt else (existingSnap.getLong("monthlyFeeBdt") ?: 0L).coerceIn(0L, 1_000_000L),
                                "dueAmountBdt" to row.dueAmountBdt.coerceIn(0L, 1_000_000L),
                                "billingCycle" to if (row.billingCycle.isNotBlank()) safeCycle else (existingSnap.getString("billingCycle") ?: "Monthly • Due 10th"),
                                "connectionStatus" to row.connectionStatus.name,
                                "syncedByAdminUid" to currentUser.uid,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    } else if (safeFallback.isNotEmpty()) {
                        val upsertResult = upsertSyncedSubscriber(
                            subscriberId = row.subscriberId,
                            pppoePassword = safeFallback,
                            customerName = safeName,
                            phoneNumber = safePhone,
                            packageName = safePkg,
                            monthlyFeeBdt = row.monthlyFeeBdt.coerceIn(0L, 1_000_000L),
                            dueAmountBdt = row.dueAmountBdt.coerceIn(0L, 1_000_000L),
                            billingCycle = safeCycle,
                            connectionStatus = row.connectionStatus
                        )
                        val failure = upsertResult.exceptionOrNull()
                        if (failure is FirebaseFirestoreException &&
                            failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                        ) {
                            break
                        }
                    }
                }
            }
        }
    }

    suspend fun adminMarkSubscriberPaid(subscriber: SyncedSubscriber): Result<Unit> = runCatching {
        val updatedLocal = localStore?.markLocalSubscriberPaid(subscriber.subscriberKey)
        val currentUser = auth.currentUser
        if (currentUser != null && verifyAdminStatus(currentUser)) {
            val subRef = db.collection("subscribers").document(subscriber.subscriberKey)
            val snap = subRef.get().await()
            if (snap.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "dueAmountBdt" to 0L,
                    "connectionStatus" to ConnectionStatus.ACTIVE.name,
                    "syncedByAdminUid" to currentUser.uid,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (updatedLocal != null && updatedLocal.billingCycle.isNotBlank()) {
                    updates["billingCycle"] = updatedLocal.billingCycle
                }
                subRef.update(updates).await()
            } else if (updatedLocal != null) {
                upsertSyncedSubscriber(
                    subscriberId = updatedLocal.subscriberId,
                    pppoePassword = MainPanelDomBridge.defaultPppoePortalPassword(),
                    customerName = updatedLocal.customerName,
                    phoneNumber = updatedLocal.phoneNumber,
                    packageName = updatedLocal.packageName,
                    monthlyFeeBdt = updatedLocal.monthlyFeeBdt,
                    dueAmountBdt = 0L,
                    billingCycle = updatedLocal.billingCycle,
                    connectionStatus = ConnectionStatus.ACTIVE
                )
            }
        }
        Unit
    }

    suspend fun adminUpdateSubscriberStatus(
        subscriber: SyncedSubscriber,
        newStatus: ConnectionStatus
    ): Result<Unit> = runCatching {
        localStore?.updateLocalSubscriberStatus(subscriber.subscriberKey, newStatus)
        val currentUser = auth.currentUser
        if (currentUser != null && verifyAdminStatus(currentUser)) {
            val subRef = db.collection("subscribers").document(subscriber.subscriberKey)
            val snap = subRef.get().await()
            if (snap.exists()) {
                subRef.update(
                    mapOf(
                        "connectionStatus" to newStatus.name,
                        "syncedByAdminUid" to currentUser.uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        }
        Unit
    }

    suspend fun saveSubscriberFromDashboard(
        subscriberId: String,
        pppoePassword: String,
        customerName: String,
        phoneNumber: String,
        packageName: String,
        monthlyFeeBdt: Long,
        dueAmountBdt: Long,
        billingCycle: String,
        connectionStatus: ConnectionStatus
    ): Result<SyncedSubscriber> = runCatching {
        val savedLocal = localStore?.upsertLocalSubscriber(
            subscriberId = subscriberId,
            pppoePassword = pppoePassword,
            customerName = customerName,
            phoneNumber = phoneNumber,
            packageName = packageName,
            monthlyFeeBdt = monthlyFeeBdt,
            dueAmountBdt = dueAmountBdt,
            billingCycle = billingCycle,
            connectionStatus = connectionStatus
        )?.getOrThrow() ?: throw IllegalStateException("Local storage unavailable.")

        val currentUser = auth.currentUser
        if (currentUser != null && verifyAdminStatus(currentUser)) {
            upsertSyncedSubscriber(
                subscriberId = savedLocal.subscriberId,
                pppoePassword = pppoePassword,
                customerName = savedLocal.customerName,
                phoneNumber = savedLocal.phoneNumber,
                packageName = savedLocal.packageName,
                monthlyFeeBdt = savedLocal.monthlyFeeBdt,
                dueAmountBdt = savedLocal.dueAmountBdt,
                billingCycle = savedLocal.billingCycle,
                connectionStatus = connectionStatus
            )
        }
        savedLocal
    }

    suspend fun adminVerifyCustomerPayment(payment: MfsPayment): Result<Unit> {
        val path = "users/${payment.userId}/payments/${payment.id}"
        return try {
            val adminUid = requireAdminUid()
            require(payment.userId.isNotBlank() && payment.id.isNotBlank()) { "Invalid payment reference." }

            if (payment.userId.startsWith("pppoe_")) {
                localStore?.adminVerifyLocalPayment(payment)
                val subKey = MainPanelDomBridge.normalizeSubscriberKey(payment.subscriberId)
                val subRef = if (subKey.length >= 2) db.collection("subscribers").document(subKey) else null
                val subSnap = subRef?.get()?.await()
                if (subRef != null && subSnap != null && subSnap.exists()) {
                    val curSubDue = subSnap.getLong("dueAmountBdt") ?: 0L
                    val newSubDue = (curSubDue - payment.amountBdt).coerceAtLeast(0L)
                    val newSubStatus = if (newSubDue == 0L) ConnectionStatus.ACTIVE.name
                    else subSnap.getString("connectionStatus") ?: ConnectionStatus.DUE.name
                    val curCycle = subSnap.getString("billingCycle").orEmpty()
                    val updates = mutableMapOf<String, Any>(
                        "dueAmountBdt" to newSubDue,
                        "connectionStatus" to newSubStatus,
                        "syncedByAdminUid" to adminUid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (newSubDue == 0L && curCycle.contains("expired", ignoreCase = true)) {
                        updates["billingCycle"] = "Monthly • Due 10th"
                    }
                    subRef.update(updates).await()
                }
                return Result.success(Unit)
            }

            val paymentRef = db.collection("users").document(payment.userId)
                .collection("payments").document(payment.id)
            val profileRef = db.collection("users").document(payment.userId)
                .collection("billing_profile").document(CustomerPortalRepository.PROFILE_DOC_ID)

            val profileSnap = profileRef.get().await()
            val linkedKey = profileSnap.getString("linkedSubscriberKey")
                ?.takeIf { it.isNotBlank() }
                ?: MainPanelDomBridge.normalizeSubscriberKey(payment.subscriberId)
            val subRef = if (linkedKey.length >= 2) db.collection("subscribers").document(linkedKey) else null
            val subSnap = subRef?.get()?.await()

            val batch = db.batch()
            if (payment.status != PaymentStatus.VERIFIED.name) {
                batch.update(
                    paymentRef,
                    mapOf(
                        "status" to PaymentStatus.VERIFIED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            if (profileSnap.exists()) {
                val curDue = profileSnap.getLong("dueAmountBdt") ?: 0L
                val newDue = (curDue - payment.amountBdt).coerceAtLeast(0L)
                val newStatus = if (newDue == 0L) ConnectionStatus.ACTIVE.name
                else profileSnap.getString("connectionStatus") ?: ConnectionStatus.DUE.name
                val curCycle = profileSnap.getString("billingCycle").orEmpty()
                val profileUpdates = mutableMapOf<String, Any>(
                    "dueAmountBdt" to newDue,
                    "connectionStatus" to newStatus,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (newDue == 0L && curCycle.contains("expired", ignoreCase = true)) {
                    profileUpdates["billingCycle"] = "Monthly • Due 10th"
                }
                batch.update(profileRef, profileUpdates)
            }

            if (subRef != null && subSnap != null && subSnap.exists()) {
                val curSubDue = subSnap.getLong("dueAmountBdt") ?: 0L
                val newSubDue = (curSubDue - payment.amountBdt).coerceAtLeast(0L)
                val newSubStatus = if (newSubDue == 0L) ConnectionStatus.ACTIVE.name
                else subSnap.getString("connectionStatus") ?: ConnectionStatus.DUE.name
                val curSubCycle = subSnap.getString("billingCycle").orEmpty()
                val subUpdates = mutableMapOf<String, Any>(
                    "dueAmountBdt" to newSubDue,
                    "connectionStatus" to newSubStatus,
                    "syncedByAdminUid" to adminUid,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (newSubDue == 0L && curSubCycle.contains("expired", ignoreCase = true)) {
                    subUpdates["billingCycle"] = "Monthly • Due 10th"
                }
                batch.update(subRef, subUpdates)
            }

            batch.commit().await()
            localStore?.adminVerifyLocalPayment(payment)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun adminRejectCustomerPayment(payment: MfsPayment, reason: String): Result<Unit> {
        val path = "users/${payment.userId}/payments/${payment.id}"
        return try {
            requireAdminUid()
            require(payment.userId.isNotBlank() && payment.id.isNotBlank()) { "Invalid payment reference." }
            val cleanReason = reason.trim().ifBlank { "TxnID did not match merchant statement." }.take(200)

            if (payment.userId.startsWith("pppoe_")) {
                localStore?.adminRejectLocalPayment(payment, cleanReason)
                return Result.success(Unit)
            }

            db.collection("users").document(payment.userId)
                .collection("payments").document(payment.id)
                .update(
                    mapOf(
                        "status" to PaymentStatus.REJECTED.name,
                        "note" to cleanReason,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            localStore?.adminRejectLocalPayment(payment, cleanReason)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun adminUpdateComplaintStatus(
        complaint: CustomerComplaint,
        newStatus: ComplaintStatus
    ): Result<Unit> {
        val path = "users/${complaint.userId}/complaints/${complaint.id}"
        return try {
            requireAdminUid()
            require(complaint.userId.isNotBlank() && complaint.id.isNotBlank()) { "Invalid complaint reference." }

            if (complaint.userId.startsWith("pppoe_")) {
                return localStore?.updateComplaintStatus(complaint.userId, complaint.id, newStatus)
                    ?: Result.failure(IllegalStateException("Local bridge unavailable."))
            }

            db.collection("users").document(complaint.userId)
                .collection("complaints").document(complaint.id)
                .update(
                    mapOf(
                        "status" to newStatus.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    private fun unwrapFirestoreFlowError(
        error: Throwable,
        operation: OperationType,
        path: String
    ): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser != null) {
            handleFirestoreError(exceptionToLog, operation, path)
        }
        throw error
    }

    companion object {
        const val PUBLIC_CONFIG_DOC_ID = "public_wallets"
        const val BOOTSTRAP_ADMIN_EMAIL = "sidratulmuntahahumaysha@gmail.com"
        private val CLAIM_TOKEN_REGEX = Regex("^[a-f0-9]{64}$")
    }
}
