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
        connectionStatus: ConnectionStatus,
        rawPanelStatus: String = "",
        zoneArea: String = "",
        subZoneBox: String = "",
        connectionType: String = "",
        ipAddress: String = "",
        macAddress: String = ""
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

            val resolvedRawStatus = rawPanelStatus.trim().take(40)
                .ifBlank { existingSnap.getString("rawPanelStatus").orEmpty().take(40) }
            val resolvedZone = zoneArea.trim().take(60)
                .ifBlank { existingSnap.getString("zoneArea").orEmpty().take(60) }
            val resolvedSubZone = subZoneBox.trim().take(60)
                .ifBlank { existingSnap.getString("subZoneBox").orEmpty().take(60) }
            val resolvedConnType = connectionType.trim().take(30)
                .ifBlank { existingSnap.getString("connectionType").orEmpty().take(30) }
            val resolvedIp = ipAddress.trim().take(64)
                .ifBlank { existingSnap.getString("ipAddress").orEmpty().take(64) }
            val resolvedMac = macAddress.trim().take(32)
                .ifBlank { existingSnap.getString("macAddress").orEmpty().take(32) }

            val existingActiveOnline = existingSnap.getBoolean("activeOnline") ?: false
            val existingHasMon = existingSnap.getBoolean("hasMonitoringSnapshot") ?: false
            val existingLiveIp = existingSnap.getString("liveIp").orEmpty().take(64)
            val existingUptime = existingSnap.getString("uptime").orEmpty().take(40)
            val existingCallerIdMac = existingSnap.getString("callerIdMac").orEmpty().take(40)
            val existingRxRate = existingSnap.getString("rxRate").orEmpty().take(32)
            val existingTxRate = existingSnap.getString("txRate").orEmpty().take(32)
            val existingRxTotal = existingSnap.getString("rxTotal").orEmpty().take(32)
            val existingTxTotal = existingSnap.getString("txTotal").orEmpty().take(32)
            val existingNas = existingSnap.getString("nasInterface").orEmpty().take(60)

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
                        "rawPanelStatus" to resolvedRawStatus,
                        "zoneArea" to resolvedZone,
                        "subZoneBox" to resolvedSubZone,
                        "connectionType" to resolvedConnType,
                        "ipAddress" to resolvedIp,
                        "macAddress" to resolvedMac,
                        "activeOnline" to false,
                        "hasMonitoringSnapshot" to false,
                        "liveIp" to "",
                        "uptime" to "",
                        "callerIdMac" to "",
                        "rxRate" to "",
                        "txRate" to "",
                        "rxTotal" to "",
                        "txTotal" to "",
                        "nasInterface" to "",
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
                        "rawPanelStatus" to resolvedRawStatus,
                        "zoneArea" to resolvedZone,
                        "subZoneBox" to resolvedSubZone,
                        "connectionType" to resolvedConnType,
                        "ipAddress" to resolvedIp,
                        "macAddress" to resolvedMac,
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
                    syncedByAdminUid = adminUid,
                    rawPanelStatus = resolvedRawStatus,
                    zoneArea = resolvedZone,
                    subZoneBox = resolvedSubZone,
                    connectionType = resolvedConnType,
                    ipAddress = resolvedIp,
                    macAddress = resolvedMac,
                    activeOnline = existingActiveOnline,
                    hasMonitoringSnapshot = existingHasMon,
                    liveIp = existingLiveIp,
                    uptime = existingUptime,
                    callerIdMac = existingCallerIdMac,
                    rxRate = existingRxRate,
                    txRate = existingTxRate,
                    rxTotal = existingRxTotal,
                    txTotal = existingTxTotal,
                    nasInterface = existingNas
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

    data class CloudAutoSyncOutcome(
        val uploadedSubscribers: Int = 0,
        val needsAdminAuth: Boolean = false,
        val errorMessage: String? = null
    )

    suspend fun syncAutoCapturedSnapshotToCloud(
        snapshot: AutoSyncSnapshot,
        fallbackPortalPassword: String = MainPanelDomBridge.defaultPppoePortalPassword()
    ): CloudAutoSyncOutcome {
        val currentUser = auth.currentUser ?: return CloudAutoSyncOutcome(needsAdminAuth = true)
        if (!verifyAdminStatus(currentUser)) return CloudAutoSyncOutcome(needsAdminAuth = true)
        val safeFallback = fallbackPortalPassword.trim().takeIf { it.length in 4..64 }.orEmpty()

        return try {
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

            val validRows = snapshot.subscribers
                .filter { row ->
                    !MainPanelDomBridge.isJunkSubscriberIdentifier(row.subscriberId) &&
                        MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId).length >= 2
                }
                .take(500)

            if (snapshot.isAuthoritativeClientList && validRows.isNotEmpty()) {
                val authoritativeKeys = validRows
                    .map { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
                    .toSet()
                val existingDocs = db.collection("subscribers").get().await().documents
                val staleDocs = existingDocs.filter { it.id !in authoritativeKeys }
                if (staleDocs.isNotEmpty()) {
                    staleDocs.chunked(200).forEach { chunk ->
                        val deleteBatch = db.batch()
                        chunk.forEach { doc ->
                            deleteBatch.delete(doc.reference)
                            val token = doc.getString("claimToken").orEmpty()
                            if (token.matches(CLAIM_TOKEN_REGEX)) {
                                deleteBatch.delete(db.collection("subscriber_claims").document(token))
                            }
                        }
                        deleteBatch.commit().await()
                    }
                }
            }

            var uploadedCount = 0
            for (row in validRows) {
                val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                val safeName = row.customerName.trim().take(80).takeIf { it.length >= 2 }
                    ?: row.subscriberId.trim().take(80)
                val safePhone = row.phoneNumber.trim().take(20)
                val safePkg = row.packageName.trim().take(60).takeIf { it.length >= 2 }
                    ?: "Rocket Fiber Broadband"
                val safeCycle = row.billingCycle.trim().take(40).ifBlank { "Monthly • Due 10th" }
                val safeRawStatus = row.rawPanelStatus.trim().take(40)
                val safeZone = row.zoneArea.trim().take(60)
                val safeSubZone = row.subZoneBox.trim().take(60)
                val safeConnType = row.connectionType.trim().take(30)
                val safeIp = row.ipAddress.trim().take(64)
                val safeMac = row.macAddress.trim().take(32)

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
                        connectionStatus = row.connectionStatus,
                        rawPanelStatus = safeRawStatus,
                        zoneArea = safeZone,
                        subZoneBox = safeSubZone,
                        connectionType = safeConnType,
                        ipAddress = safeIp,
                        macAddress = safeMac
                    )
                    if (upsertResult.isSuccess) {
                        uploadedCount++
                    } else {
                        val failure = upsertResult.exceptionOrNull()
                        if (failure is FirebaseFirestoreException &&
                            failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                        ) {
                            return CloudAutoSyncOutcome(
                                uploadedSubscribers = uploadedCount,
                                needsAdminAuth = true,
                                errorMessage = failure.message
                            )
                        }
                    }
                } else {
                    val subRef = db.collection("subscribers").document(key)
                    val existingSnap = subRef.get().await()
                    val existingClaim = existingSnap.getString("claimToken").orEmpty()
                    if (existingSnap.exists() && existingClaim.matches(CLAIM_TOKEN_REGEX)) {
                        val existingLinkedUid = existingSnap.getString("linkedUserId").orEmpty()
                        val resolvedName = safeName.takeIf { it.length >= 2 }
                            ?: existingSnap.getString("customerName")?.takeIf { it.length >= 2 }
                            ?: row.subscriberId.trim().take(80)
                        val resolvedPhone = safePhone
                            .ifBlank { existingSnap.getString("phoneNumber").orEmpty().take(20) }
                        val resolvedPkg = row.packageName.trim().take(60).takeIf { it.length >= 2 }
                            ?: existingSnap.getString("packageName")?.takeIf { it.length >= 2 }
                            ?: "Rocket Fiber Broadband"

                        val claimRef = db.collection("subscriber_claims").document(existingClaim)
                        val claimSnap = claimRef.get().await()
                        val batch = db.batch()
                        if (!claimSnap.exists()) {
                            batch.set(
                                claimRef,
                                mapOf(
                                    "subscriberKey" to key,
                                    "subscriberId" to row.subscriberId.trim().take(40),
                                    "linkedUserId" to existingLinkedUid,
                                    "syncedByAdminUid" to currentUser.uid,
                                    "createdAt" to FieldValue.serverTimestamp(),
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            )
                        }
                        batch.update(
                            subRef,
                            mapOf(
                                "customerName" to resolvedName,
                                "phoneNumber" to resolvedPhone,
                                "packageName" to resolvedPkg,
                                "monthlyFeeBdt" to if (row.monthlyFeeBdt > 0L) row.monthlyFeeBdt else (existingSnap.getLong("monthlyFeeBdt") ?: 0L).coerceIn(0L, 1_000_000L),
                                "dueAmountBdt" to row.dueAmountBdt.coerceIn(0L, 1_000_000L),
                                "billingCycle" to if (row.billingCycle.isNotBlank()) safeCycle else (existingSnap.getString("billingCycle") ?: "Monthly • Due 10th"),
                                "connectionStatus" to row.connectionStatus.name,
                                "rawPanelStatus" to safeRawStatus.ifBlank { existingSnap.getString("rawPanelStatus").orEmpty().take(40) },
                                "zoneArea" to safeZone.ifBlank { existingSnap.getString("zoneArea").orEmpty().take(60) },
                                "subZoneBox" to safeSubZone.ifBlank { existingSnap.getString("subZoneBox").orEmpty().take(60) },
                                "connectionType" to safeConnType.ifBlank { existingSnap.getString("connectionType").orEmpty().take(30) },
                                "ipAddress" to safeIp.ifBlank { existingSnap.getString("ipAddress").orEmpty().take(64) },
                                "macAddress" to safeMac.ifBlank { existingSnap.getString("macAddress").orEmpty().take(32) },
                                "syncedByAdminUid" to currentUser.uid,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                        batch.commit().await()
                        uploadedCount++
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
                            connectionStatus = row.connectionStatus,
                            rawPanelStatus = safeRawStatus,
                            zoneArea = safeZone,
                            subZoneBox = safeSubZone,
                            connectionType = safeConnType,
                            ipAddress = safeIp,
                            macAddress = safeMac
                        )
                        if (upsertResult.isSuccess) {
                            uploadedCount++
                        } else {
                            val failure = upsertResult.exceptionOrNull()
                            if (failure is FirebaseFirestoreException &&
                                failure.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                            ) {
                                return CloudAutoSyncOutcome(
                                    uploadedSubscribers = uploadedCount,
                                    needsAdminAuth = true,
                                    errorMessage = failure.message
                                )
                            }
                        }
                    }
                }
            }

            if (snapshot.hasActiveMonitoringSnapshot) {
                val monitoringByKey = snapshot.activeMonitoringEntries
                    .filter { entry ->
                        !MainPanelDomBridge.isJunkSubscriberIdentifier(entry.subscriberId) &&
                            MainPanelDomBridge.normalizeSubscriberKey(entry.subscriberId).length >= 2
                    }
                    .associateBy { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }

                val cloudDocs = db.collection("subscribers").get().await().documents
                if (cloudDocs.isNotEmpty()) {
                    cloudDocs.chunked(350).forEach { chunk ->
                        val monBatch = db.batch()
                        chunk.forEach { doc ->
                            val entry = monitoringByKey[doc.id]
                            val monUpdates = mutableMapOf<String, Any>(
                                "hasMonitoringSnapshot" to true,
                                "activeOnline" to (entry != null),
                                "liveIp" to (entry?.liveIp?.trim()?.take(64) ?: ""),
                                "uptime" to (entry?.uptime?.trim()?.take(40) ?: ""),
                                "callerIdMac" to (entry?.callerIdMac?.trim()?.take(40) ?: ""),
                                "rxRate" to (entry?.rxRate?.trim()?.take(32) ?: ""),
                                "txRate" to (entry?.txRate?.trim()?.take(32) ?: ""),
                                "rxTotal" to (entry?.rxTotal?.trim()?.take(32) ?: ""),
                                "txTotal" to (entry?.txTotal?.trim()?.take(32) ?: ""),
                                "nasInterface" to (entry?.nasInterface?.trim()?.take(60) ?: ""),
                                "syncedByAdminUid" to currentUser.uid,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            if (entry != null) {
                                if (doc.getString("ipAddress").isNullOrBlank() && entry.liveIp.isNotBlank()) {
                                    monUpdates["ipAddress"] = entry.liveIp.trim().take(64)
                                }
                                if (doc.getString("macAddress").isNullOrBlank() && entry.callerIdMac.isNotBlank()) {
                                    monUpdates["macAddress"] = entry.callerIdMac.trim().take(32)
                                }
                            }
                            monBatch.update(doc.reference, monUpdates)
                        }
                        monBatch.commit().await()
                    }
                }
            }
            CloudAutoSyncOutcome(uploadedSubscribers = uploadedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CloudAutoSyncOutcome(errorMessage = e.message ?: "Cloud auto-sync failed.")
        }
    }

    suspend fun syncLocalBridgeToCloud(
        fallbackPortalPassword: String = MainPanelDomBridge.defaultPppoePortalPassword()
    ): CloudAutoSyncOutcome {
        val store = localStore ?: return CloudAutoSyncOutcome()
        val currentUser = auth.currentUser ?: return CloudAutoSyncOutcome(needsAdminAuth = true)
        if (!verifyAdminStatus(currentUser)) return CloudAutoSyncOutcome(needsAdminAuth = true)
        val safeFallback = fallbackPortalPassword.trim().takeIf { it.length in 4..64 } ?: "1133"

        return try {
            val localConfig = store.getIspPublicConfigSnapshot()
            if (localConfig != null && (
                    localConfig.bkashMerchantNumber.isNotBlank() ||
                        localConfig.nagadMerchantNumber.isNotBlank() ||
                        localConfig.rocketMerchantNumber.isNotBlank() ||
                        localConfig.ispName.isNotBlank()
                    )
            ) {
                val docRef = db.collection("isp_config").document(PUBLIC_CONFIG_DOC_ID)
                val existingSnap = docRef.get().await()
                val existing = if (existingSnap.exists()) existingSnap.toObject(IspPublicConfig::class.java) else null
                saveIspPublicConfig(
                    existing = existing,
                    ispName = localConfig.ispName.ifBlank { existing?.ispName ?: "Rocket Internet ISP" },
                    bkashNumber = localConfig.bkashMerchantNumber.ifBlank { existing?.bkashMerchantNumber.orEmpty() },
                    nagadNumber = localConfig.nagadMerchantNumber.ifBlank { existing?.nagadMerchantNumber.orEmpty() },
                    rocketNumber = localConfig.rocketMerchantNumber.ifBlank { existing?.rocketMerchantNumber.orEmpty() },
                    supportNotice = localConfig.supportNotice.ifBlank { existing?.supportNotice.orEmpty() }
                )
            }

            var syncedCount = 0
            val localSubs = store.getLocalSubscribersSnapshot().take(500)
            for (sub in localSubs) {
                if (MainPanelDomBridge.isJunkSubscriberIdentifier(sub.subscriberId)) continue
                val key = MainPanelDomBridge.normalizeSubscriberKey(sub.subscriberKey.ifBlank { sub.subscriberId })
                if (key.length < 2) continue

                val subId = sub.subscriberId.trim().take(40).takeIf { it.length >= 2 } ?: key
                val safeName = sub.customerName.trim().take(80).takeIf { it.length >= 2 } ?: subId
                val safePhone = sub.phoneNumber.trim().take(20)
                val safePkg = sub.packageName.trim().take(60).takeIf { it.length >= 2 } ?: "Rocket Fiber Broadband"
                val safeCycle = sub.billingCycle.trim().take(40).ifBlank { "Monthly • Due 10th" }
                val safeMonthly = sub.monthlyFeeBdt.coerceIn(0L, 1_000_000L)
                val safeDue = sub.dueAmountBdt.coerceIn(0L, 1_000_000L)
                val safeStatus = ConnectionStatus.fromRaw(sub.connectionStatus)

                val subRef = db.collection("subscribers").document(key)
                val existingSnap = subRef.get().await()
                if (!existingSnap.exists()) {
                    val claimToken = sub.claimToken.takeIf { it.matches(CLAIM_TOKEN_REGEX) }
                        ?: MainPanelDomBridge.computeClaimToken(key, safeFallback)
                    val claimRef = db.collection("subscriber_claims").document(claimToken)
                    val claimSnap = claimRef.get().await()
                    val batch = db.batch()
                    if (!claimSnap.exists()) {
                        batch.set(
                            claimRef,
                            mapOf(
                                "subscriberKey" to key,
                                "subscriberId" to subId,
                                "linkedUserId" to "",
                                "syncedByAdminUid" to currentUser.uid,
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    batch.set(
                        subRef,
                        mapOf(
                            "subscriberKey" to key,
                            "subscriberId" to subId,
                            "customerName" to safeName,
                            "phoneNumber" to safePhone,
                            "packageName" to safePkg,
                            "monthlyFeeBdt" to safeMonthly,
                            "dueAmountBdt" to safeDue,
                            "billingCycle" to safeCycle,
                            "connectionStatus" to safeStatus.name,
                            "claimToken" to claimToken,
                            "linkedUserId" to "",
                            "syncedByAdminUid" to currentUser.uid,
                            "rawPanelStatus" to sub.rawPanelStatus.trim().take(40),
                            "zoneArea" to sub.zoneArea.trim().take(60),
                            "subZoneBox" to sub.subZoneBox.trim().take(60),
                            "connectionType" to sub.connectionType.trim().take(30),
                            "ipAddress" to sub.ipAddress.trim().take(64),
                            "macAddress" to sub.macAddress.trim().take(32),
                            "activeOnline" to sub.activeOnline,
                            "hasMonitoringSnapshot" to sub.hasMonitoringSnapshot,
                            "liveIp" to sub.liveIp.trim().take(64),
                            "uptime" to sub.uptime.trim().take(40),
                            "callerIdMac" to sub.callerIdMac.trim().take(40),
                            "rxRate" to sub.rxRate.trim().take(32),
                            "txRate" to sub.txRate.trim().take(32),
                            "rxTotal" to sub.rxTotal.trim().take(32),
                            "txTotal" to sub.txTotal.trim().take(32),
                            "nasInterface" to sub.nasInterface.trim().take(60),
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    batch.commit().await()
                    syncedCount++
                } else {
                    val existingClaim = existingSnap.getString("claimToken").orEmpty()
                    val existingLinkedUid = existingSnap.getString("linkedUserId").orEmpty()
                    val claimToken = existingClaim.takeIf { it.matches(CLAIM_TOKEN_REGEX) }
                        ?: sub.claimToken.takeIf { it.matches(CLAIM_TOKEN_REGEX) }
                        ?: MainPanelDomBridge.computeClaimToken(key, safeFallback)
                    val claimRef = db.collection("subscriber_claims").document(claimToken)
                    val claimSnap = claimRef.get().await()
                    val localSeconds = sub.updatedAt?.seconds ?: 0L
                    val cloudSeconds = existingSnap.getTimestamp("updatedAt")?.seconds ?: 0L
                    val localIsNewer = localSeconds > cloudSeconds
                    val needsSubUpdate = !existingClaim.matches(CLAIM_TOKEN_REGEX) ||
                        existingClaim != claimToken ||
                        localIsNewer

                    if (!claimSnap.exists() || needsSubUpdate) {
                        val batch = db.batch()
                        if (!claimSnap.exists()) {
                            batch.set(
                                claimRef,
                                mapOf(
                                    "subscriberKey" to key,
                                    "subscriberId" to subId,
                                    "linkedUserId" to existingLinkedUid,
                                    "syncedByAdminUid" to currentUser.uid,
                                    "createdAt" to FieldValue.serverTimestamp(),
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            )
                        }
                        if (needsSubUpdate) {
                            val subUpdates = mutableMapOf<String, Any>(
                                "subscriberId" to subId,
                                "claimToken" to claimToken,
                                "syncedByAdminUid" to currentUser.uid,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            if (localIsNewer) {
                                subUpdates["customerName"] = safeName
                                subUpdates["phoneNumber"] = safePhone
                                subUpdates["packageName"] = safePkg
                                subUpdates["monthlyFeeBdt"] = safeMonthly
                                subUpdates["dueAmountBdt"] = safeDue
                                subUpdates["billingCycle"] = safeCycle
                                subUpdates["connectionStatus"] = safeStatus.name
                                subUpdates["rawPanelStatus"] = sub.rawPanelStatus.trim().take(40)
                                subUpdates["zoneArea"] = sub.zoneArea.trim().take(60)
                                subUpdates["subZoneBox"] = sub.subZoneBox.trim().take(60)
                                subUpdates["connectionType"] = sub.connectionType.trim().take(30)
                                subUpdates["ipAddress"] = sub.ipAddress.trim().take(64)
                                subUpdates["macAddress"] = sub.macAddress.trim().take(32)
                                if (sub.hasMonitoringSnapshot) {
                                    subUpdates["hasMonitoringSnapshot"] = true
                                    subUpdates["activeOnline"] = sub.activeOnline
                                    subUpdates["liveIp"] = sub.liveIp.trim().take(64)
                                    subUpdates["uptime"] = sub.uptime.trim().take(40)
                                    subUpdates["callerIdMac"] = sub.callerIdMac.trim().take(40)
                                    subUpdates["rxRate"] = sub.rxRate.trim().take(32)
                                    subUpdates["txRate"] = sub.txRate.trim().take(32)
                                    subUpdates["rxTotal"] = sub.rxTotal.trim().take(32)
                                    subUpdates["txTotal"] = sub.txTotal.trim().take(32)
                                    subUpdates["nasInterface"] = sub.nasInterface.trim().take(60)
                                }
                            }
                            batch.update(subRef, subUpdates)
                        }
                        batch.commit().await()
                        syncedCount++
                    }
                }
            }
            CloudAutoSyncOutcome(uploadedSubscribers = syncedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CloudAutoSyncOutcome(errorMessage = e.message ?: "Failed to sync local captured accounts to cloud.")
        }
    }

    suspend fun adminUnlinkSubscriberDevice(subscriber: SyncedSubscriber): Result<Unit> = runCatching {
        val currentUser = auth.currentUser
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriber.subscriberKey.ifBlank { subscriber.subscriberId })
        require(cleanKey.length >= 2) { "Invalid subscriber key." }

        if (currentUser != null && verifyAdminStatus(currentUser)) {
            val subRef = db.collection("subscribers").document(cleanKey)
            val snap = subRef.get().await()
            val batch = db.batch()
            if (snap.exists()) {
                val claimToken = snap.getString("claimToken").orEmpty().ifBlank { subscriber.claimToken }
                batch.update(
                    subRef,
                    mapOf(
                        "linkedUserId" to "",
                        "syncedByAdminUid" to currentUser.uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                if (claimToken.matches(CLAIM_TOKEN_REGEX)) {
                    val claimRef = db.collection("subscriber_claims").document(claimToken)
                    val claimSnap = claimRef.get().await()
                    if (claimSnap.exists()) {
                        batch.update(
                            claimRef,
                            mapOf(
                                "linkedUserId" to "",
                                "syncedByAdminUid" to currentUser.uid,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                }
                batch.commit().await()
            }
        }
        localStore?.clearLocalSubscriberLink(cleanKey)
        Unit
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
                    "rawPanelStatus" to "Active",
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
                    connectionStatus = ConnectionStatus.ACTIVE,
                    rawPanelStatus = updatedLocal.rawPanelStatus,
                    zoneArea = updatedLocal.zoneArea,
                    subZoneBox = updatedLocal.subZoneBox,
                    connectionType = updatedLocal.connectionType,
                    ipAddress = updatedLocal.ipAddress,
                    macAddress = updatedLocal.macAddress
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
                val updates = mutableMapOf<String, Any>(
                    "connectionStatus" to newStatus.name,
                    "rawPanelStatus" to if (newStatus == ConnectionStatus.SUSPENDED) "Inactive" else "Active",
                    "syncedByAdminUid" to currentUser.uid,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (newStatus == ConnectionStatus.SUSPENDED) {
                    updates["activeOnline"] = false
                }
                subRef.update(updates).await()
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
            } else if (subSnap != null && subSnap.exists()) {
                val curSubDue = subSnap.getLong("dueAmountBdt") ?: 0L
                val newSubDue = (curSubDue - payment.amountBdt).coerceAtLeast(0L)
                val newSubStatus = if (newSubDue == 0L) ConnectionStatus.ACTIVE.name
                else subSnap.getString("connectionStatus") ?: ConnectionStatus.DUE.name
                val subName = subSnap.getString("customerName")?.takeIf { it.length >= 2 }
                    ?: payment.subscriberId.trim().take(80).ifBlank { "Rocket Customer" }
                val subPkg = subSnap.getString("packageName")?.takeIf { it.length >= 2 }
                    ?: "Rocket Fiber Broadband"
                val curCycle = subSnap.getString("billingCycle")?.takeIf { it.isNotBlank() }
                    ?: "Monthly • Due 10th"
                val resolvedCycle = if (newSubDue == 0L && curCycle.contains("expired", ignoreCase = true)) {
                    "Monthly • Due 10th"
                } else curCycle
                batch.set(
                    profileRef,
                    mapOf(
                        "userId" to payment.userId,
                        "customerName" to subName,
                        "subscriberId" to (subSnap.getString("subscriberId") ?: payment.subscriberId).trim().take(40),
                        "linkedSubscriberKey" to linkedKey,
                        "phoneNumber" to subSnap.getString("phoneNumber").orEmpty().trim().take(20),
                        "packageName" to subPkg,
                        "monthlyFeeBdt" to (subSnap.getLong("monthlyFeeBdt") ?: 0L).coerceIn(0L, 1_000_000L),
                        "dueAmountBdt" to newSubDue,
                        "billingCycle" to resolvedCycle,
                        "connectionStatus" to newSubStatus,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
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

    fun observeSupportChatThreads(): Flow<List<SupportChatThread>> = flow {
        val colRef = db.collection("support_chats")
        emitAll(
            colRef.snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SupportChatThread::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    unwrapFirestoreFlowError(error, OperationType.LIST, colRef.path)
                }
        )
    }

    fun observeSupportChatMessages(subscriberKey: String): Flow<List<SupportChatMessage>> = flow {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) {
            emit(emptyList())
            return@flow
        }
        val colRef = db.collection("support_chats").document(cleanKey).collection("messages")
        emitAll(
            colRef.snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SupportChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                }
                .catch { error ->
                    unwrapFirestoreFlowError(error, OperationType.LIST, colRef.path)
                }
        )
    }

    suspend fun sendAdminChatMessage(
        subscriber: SyncedSubscriber,
        text: String
    ): Result<Unit> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(
            subscriber.subscriberKey.ifBlank { subscriber.subscriberId }
        )
        val path = "support_chats/$cleanKey"
        return try {
            val adminUid = requireAdminUid()
            val trimmedText = text.trim()
            require(cleanKey.length in 2..40) { "Invalid subscriber key for chat." }
            require(trimmedText.length in 1..1000) { "Message must be 1–1000 characters." }

            val threadRef = db.collection("support_chats").document(cleanKey)
            val threadSnap = threadRef.get().await()
            val msgRef = threadRef.collection("messages").document()
            val safeSubId = subscriber.subscriberId.trim().take(40).ifBlank { cleanKey }
            val safeName = subscriber.customerName.trim().take(80).takeIf { it.length >= 2 } ?: safeSubId
            val linkedUid = subscriber.linkedUserId.trim().ifBlank {
                threadSnap.getString("linkedUserId").orEmpty()
            }.take(128)
            val preview = trimmedText.take(300)

            val batch = db.batch()
            if (!threadSnap.exists()) {
                batch.set(
                    threadRef,
                    mapOf(
                        "subscriberKey" to cleanKey,
                        "subscriberId" to safeSubId,
                        "customerName" to safeName,
                        "linkedUserId" to linkedUid,
                        "lastMessage" to preview,
                        "lastSenderRole" to "ADMIN",
                        "unreadForAdmin" to 0L,
                        "unreadForCustomer" to 1L,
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
                        "linkedUserId" to linkedUid,
                        "lastMessage" to preview,
                        "lastSenderRole" to "ADMIN",
                        "unreadForAdmin" to 0L,
                        "unreadForCustomer" to FieldValue.increment(1L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.set(
                msgRef,
                mapOf(
                    "subscriberKey" to cleanKey,
                    "senderUid" to adminUid,
                    "senderRole" to "ADMIN",
                    "senderName" to "ISP Support Admin",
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

    suspend fun markChatReadByAdmin(subscriberKey: String): Result<Unit> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return Result.success(Unit)
        val path = "support_chats/$cleanKey"
        return try {
            requireAdminUid()
            val threadRef = db.collection("support_chats").document(cleanKey)
            val snap = threadRef.get().await()
            if (snap.exists() && (snap.getLong("unreadForAdmin") ?: 0L) > 0L) {
                threadRef.update(
                    mapOf(
                        "unreadForAdmin" to 0L,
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

    fun observeAllScreenShareSessions(): Flow<List<ScreenShareSession>> = flow {
        val colRef = db.collection("screen_share_sessions")
        emitAll(
            colRef.snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ScreenShareSession::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    unwrapFirestoreFlowError(error, OperationType.LIST, colRef.path)
                }
        )
    }

    fun observeScreenShareSession(subscriberKey: String): Flow<ScreenShareSession?> = flow {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) {
            emit(null)
            return@flow
        }
        val docRef = db.collection("screen_share_sessions").document(cleanKey)
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(
                        ScreenShareSession::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapFirestoreFlowError(error, OperationType.GET, docRef.path)
                }
        )
    }

    suspend fun requestRemoteScreenShare(subscriber: SyncedSubscriber): Result<Unit> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(
            subscriber.subscriberKey.ifBlank { subscriber.subscriberId }
        )
        val path = "screen_share_sessions/$cleanKey"
        return try {
            val adminUid = requireAdminUid()
            require(cleanKey.length in 2..40) { "Invalid subscriber key for screen share." }
            val safeSubId = subscriber.subscriberId.trim().take(40).ifBlank { cleanKey }
            val safeName = subscriber.customerName.trim().take(80).takeIf { it.length >= 2 } ?: safeSubId
            val docRef = db.collection("screen_share_sessions").document(cleanKey)
            val snap = docRef.get().await()
            val linkedUid = subscriber.linkedUserId.trim().ifBlank {
                snap.getString("linkedUserId").orEmpty()
            }.take(128)

            if (!snap.exists()) {
                docRef.set(
                    mapOf(
                        "subscriberKey" to cleanKey,
                        "subscriberId" to safeSubId,
                        "customerName" to safeName,
                        "linkedUserId" to linkedUid,
                        "status" to "REQUESTED",
                        "requestedByAdminUid" to adminUid,
                        "frameBase64" to "",
                        "frameSeq" to 0L,
                        "frameWidth" to 0,
                        "frameHeight" to 0,
                        "deviceInfo" to "",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.update(
                    mapOf(
                        "subscriberId" to safeSubId,
                        "customerName" to safeName,
                        "linkedUserId" to linkedUid,
                        "status" to "REQUESTED",
                        "requestedByAdminUid" to adminUid,
                        "frameBase64" to "",
                        "frameSeq" to 0L,
                        "frameWidth" to 0,
                        "frameHeight" to 0,
                        "deviceInfo" to "",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun endRemoteScreenShare(subscriberKey: String): Result<Unit> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return Result.success(Unit)
        val path = "screen_share_sessions/$cleanKey"
        return try {
            val adminUid = requireAdminUid()
            val docRef = db.collection("screen_share_sessions").document(cleanKey)
            val snap = docRef.get().await()
            if (snap.exists()) {
                docRef.update(
                    mapOf(
                        "subscriberId" to snap.getString("subscriberId").orEmpty().ifBlank { cleanKey }.take(40),
                        "customerName" to snap.getString("customerName").orEmpty().ifBlank { cleanKey }.take(80),
                        "linkedUserId" to snap.getString("linkedUserId").orEmpty().take(128),
                        "status" to "ENDED",
                        "requestedByAdminUid" to adminUid,
                        "frameBase64" to "",
                        "frameSeq" to (snap.getLong("frameSeq") ?: 0L),
                        "frameWidth" to (snap.getLong("frameWidth")?.toInt() ?: 0),
                        "frameHeight" to (snap.getLong("frameHeight")?.toInt() ?: 0),
                        "deviceInfo" to snap.getString("deviceInfo").orEmpty().take(100),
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
