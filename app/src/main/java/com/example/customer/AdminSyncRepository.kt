package com.example.customer

import android.content.Context
import android.util.Base64
import com.example.FirebaseSafety
import com.example.R
import com.example.updater.ApkUploadProgress
import com.example.updater.AppReleaseInfo
import com.example.updater.AppUpdateConstants
import com.example.updater.InAppUpdateManager
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class LinkRequest(
    val userId: String,
    val email: String,
    val subscriberKey: String,
    val claimToken: String
)

class AdminSyncRepository(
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

    suspend fun verifyAdminStatus(user: FirebaseUser?): Boolean {
        if (user == null) return false
        if (isAllowlistedAdminEmail(user.email, user.isEmailVerified)) {
            return true
        }
        val firestore = currentDb() ?: return false
        return runCatching {
            firestore.collection("admins").document(user.uid).get().await().exists()
        }.getOrDefault(false)
    }

    internal fun isAllowlistedAdminEmail(
        email: String?,
        emailVerified: Boolean,
        configuredAdminEmailsCsv: String = com.example.BuildConfig.ADMIN_EMAILS
    ): Boolean {
        if (!emailVerified || email.isNullOrBlank()) return false
        val normalized = email.trim().lowercase()
        if (normalized == BOOTSTRAP_ADMIN_EMAIL.lowercase()) return true
        val configuredList = configuredAdminEmailsCsv
            .split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        return normalized in configuredList
    }

    private fun requireAdminUid(): String {
        return currentAuth()?.currentUser?.uid
            ?: throw IllegalStateException("Admin must be signed in with Google to sync Main Panel data.")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeIspPublicConfig(): Flow<IspPublicConfig?> {
        val cloudFlow = FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(null)
                    return@flow
                }
                val docRef = firestore.collection("isp_config").document(PUBLIC_CONFIG_DOC_ID)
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
        }
        val localFlow = localStore?.observeIspPublicConfig() ?: flowOf(null)
        return combine(cloudFlow, localFlow) { cloud, local -> cloud ?: local }
    }

    enum class SubscriberDataSource {
        AUTHORITATIVE_BATCH,
        PANEL_SUBCOLLECTION_FALLBACK,
        UNAVAILABLE
    }

    data class SnapshotFilterDiagnostics(
        val batchQueryCount: Int = 0,
        val fallbackQueryCount: Int = 0,
        val postFilterCount: Int = 0,
        val droppedBlankKey: Int = 0,
        val droppedWrongAdmin: Int = 0,
        val droppedMonitoringOnly: Int = 0,
        val droppedCrossPanel: Int = 0,
        val droppedStaleBatch: Int = 0,
        val dedupedDuplicates: Int = 0,
        val clientExpectedPages: Int = 0,
        val clientPagesFetched: Int = 0,
        val clientRowsParsed: Int = 0,
        val clientExpectedTotalEntries: Int = 0,
        val clientUniqueSubscribers: Int = 0,
        val clientRejectedRows: Int = 0,
        val clientDuplicateRows: Int = 0,
        val panelBatchCount: Int = 0,
        val globalBatchCount: Int = 0,
        val monitoringPagesFetched: Int = 0,
        val headerFound: Boolean? = null,
        val usedAjaxFallback: Boolean? = null,
        val completenessReason: String = ""
    )

    data class ActivePanelSnapshotState(
        val subscribers: List<SyncedSubscriber> = emptyList(),
        val activePanelId: String = "",
        val lastSyncBatchId: String = "",
        val lastSyncStatus: String = "",
        val lastSyncError: String = "",
        val lastSyncAtMs: Long = 0L,
        val lastSuccessfulSnapshotAtMs: Long = 0L,
        val reportedSubscriberCount: Int = 0,
        val isStale: Boolean = false,
        val monitoringComplete: Boolean = false,
        val dataSource: SubscriberDataSource = SubscriberDataSource.UNAVAILABLE,
        val isUsingFallback: Boolean = false,
        val diagnostics: SnapshotFilterDiagnostics = SnapshotFilterDiagnostics()
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeActivePanelSnapshotState(): Flow<ActivePanelSnapshotState> =
        FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(ActivePanelSnapshotState())
                    return@flow
                }
                val adminUid = currentAuth()?.currentUser?.uid.orEmpty()
                if (adminUid.isBlank()) {
                    emit(ActivePanelSnapshotState())
                    return@flow
                }
                // Cloud Connect Firestore is the subscriber source of truth.
                // Read the latest complete snapshot for the account's active panel.
                // When lastSyncBatchId is blank or yields no docs (e.g. partial/empty sync or legacy panel),
                // fall back to the active panel's saved subscribers subcollection and mark as stale/fallback
                // instead of silently presenting a confirmed zero.
                val accountRef = firestore.collection("cloud_accounts").document(adminUid)
                emitAll(
                    accountRef.snapshots()
                        .flatMapLatest { accountSnapshot ->
                            val activePanelId = accountSnapshot.getString("activePanelId").orEmpty()
                            val accountLastSyncStatus = accountSnapshot.getString("lastSyncStatus").orEmpty()
                            val accountSyncError = accountSnapshot.getString("syncErrorMessage").orEmpty()
                            val accountIsStale = accountSnapshot.getBoolean("isStale") == true
                            if (activePanelId.isBlank()) {
                                flowOf(
                                    ActivePanelSnapshotState(
                                        lastSyncStatus = accountLastSyncStatus,
                                        lastSyncError = accountSyncError,
                                        isStale = accountIsStale,
                                        dataSource = SubscriberDataSource.UNAVAILABLE
                                    )
                                )
                            } else {
                                val panelRef = accountRef.collection("panels").document(activePanelId)
                                val panelSubsFallbackFlow = panelRef.collection("subscribers").snapshots()
                                    .map { snapshot ->
                                        snapshot.toObjects(
                                            SyncedSubscriber::class.java,
                                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                                        )
                                    }
                                    .catch { error ->
                                        if (error is CancellationException) throw error
                                        emit(emptyList())
                                    }

                                panelRef.snapshots()
                                    .flatMapLatest { panelSnapshot ->
                                        val syncBatchId = panelSnapshot.getString("lastSyncBatchId").orEmpty()
                                        val panelSyncStatus = panelSnapshot.getString("lastSyncStatus")
                                            .orEmpty()
                                            .ifBlank { accountLastSyncStatus }
                                        val panelSyncError = panelSnapshot.getString("lastSyncError")
                                            .orEmpty()
                                            .ifBlank { accountSyncError }
                                        val panelLastSyncAtMs = panelSnapshot.getLong("lastSyncAtMs") ?: 0L
                                        val panelLastSuccessfulAtMs =
                                            panelSnapshot.getLong("lastSuccessfulSnapshotAtMs") ?: 0L
                                        val reportedCount = (panelSnapshot.getLong("subscriberCount") ?: 0L)
                                            .coerceAtLeast(0L)
                                            .toInt()
                                        val monitoringComplete = panelSnapshot.getBoolean("monitoringComplete") == true
                                        val panelDataHealth = panelSnapshot.getString("dataHealth").orEmpty()
                                        val panelLifecycle = panelSnapshot.getString("cloudConnectState").orEmpty()
                                        val panelIsStale = panelSnapshot.getBoolean("isStale") == true ||
                                            accountIsStale ||
                                            !monitoringComplete ||
                                            panelSyncStatus.equals("PARTIAL", ignoreCase = true) ||
                                            panelSyncStatus.equals("AUTH_REQUIRED", ignoreCase = true) ||
                                            panelLifecycle.equals("SESSION_EXPIRED", ignoreCase = true) ||
                                            panelLifecycle.equals("AUTH_REQUIRED", ignoreCase = true) ||
                                            (panelDataHealth.isNotBlank() && !panelDataHealth.equals("HEALTHY", ignoreCase = true))
                                        val panelDiagnostics = SnapshotFilterDiagnostics(
                                            clientExpectedPages = (panelSnapshot.getLong("clientExpectedPages") ?: 0L).toInt().coerceAtLeast(0),
                                            clientPagesFetched = (panelSnapshot.getLong("clientPagesFetched") ?: 0L).toInt().coerceAtLeast(0),
                                            clientRowsParsed = (panelSnapshot.getLong("clientRowsParsed") ?: 0L).toInt().coerceAtLeast(0),
                                            clientExpectedTotalEntries = (panelSnapshot.getLong("clientExpectedTotalEntries") ?: 0L).toInt().coerceAtLeast(0),
                                            clientUniqueSubscribers = (panelSnapshot.getLong("clientUniqueSubscribers") ?: 0L).toInt().coerceAtLeast(0),
                                            clientRejectedRows = (panelSnapshot.getLong("clientRejectedRows") ?: 0L).toInt().coerceAtLeast(0),
                                            clientDuplicateRows = (panelSnapshot.getLong("clientDuplicateRows") ?: 0L).toInt().coerceAtLeast(0),
                                            panelBatchCount = (panelSnapshot.getLong("panelBatchCount") ?: 0L).toInt().coerceAtLeast(0),
                                            globalBatchCount = (panelSnapshot.getLong("globalBatchCount") ?: 0L).toInt().coerceAtLeast(0),
                                            monitoringPagesFetched = (panelSnapshot.getLong("monitoringPagesFetched") ?: 0L).toInt().coerceAtLeast(0),
                                            headerFound = panelSnapshot.getBoolean("headerFound"),
                                            usedAjaxFallback = panelSnapshot.getBoolean("usedAjaxFallback"),
                                            completenessReason = panelSnapshot.getString("completenessReason").orEmpty()
                                        )

                                        val baseState = ActivePanelSnapshotState(
                                            activePanelId = activePanelId,
                                            lastSyncBatchId = syncBatchId,
                                            lastSyncStatus = panelSyncStatus,
                                            lastSyncError = panelSyncError,
                                            lastSyncAtMs = panelLastSyncAtMs,
                                            lastSuccessfulSnapshotAtMs = panelLastSuccessfulAtMs,
                                            reportedSubscriberCount = reportedCount,
                                            isStale = panelIsStale,
                                            monitoringComplete = monitoringComplete,
                                            diagnostics = panelDiagnostics
                                        )

                                        if (syncBatchId.isBlank()) {
                                            panelSubsFallbackFlow.map { fallbackRows ->
                                                val (cleaned, filterDiag) = filterAndDeduplicateSubscribersWithDiagnostics(
                                                    candidates = fallbackRows,
                                                    adminUid = adminUid,
                                                    activePanelId = activePanelId,
                                                    expectedBatchId = "",
                                                    baseDiagnostics = panelDiagnostics.copy(
                                                        fallbackQueryCount = fallbackRows.size
                                                    )
                                                )
                                                baseState.copy(
                                                    subscribers = cleaned,
                                                    isStale = true,
                                                    dataSource = if (cleaned.isNotEmpty()) {
                                                        SubscriberDataSource.PANEL_SUBCOLLECTION_FALLBACK
                                                    } else {
                                                        SubscriberDataSource.UNAVAILABLE
                                                    },
                                                    isUsingFallback = cleaned.isNotEmpty(),
                                                    diagnostics = filterDiag
                                                )
                                            }
                                        } else {
                                            val currentBatch: Flow<List<SyncedSubscriber>> = firestore.collection("subscribers")
                                                .whereEqualTo("syncBatchId", syncBatchId)
                                                .snapshots()
                                                .map { snap ->
                                                    snap.toObjects(
                                                        SyncedSubscriber::class.java,
                                                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                                                    )
                                                }
                                                .catch { error ->
                                                    if (error is CancellationException) throw error
                                                    emit(emptyList())
                                                }
                                            val previousBatch: Flow<List<SyncedSubscriber>> = firestore.collection("subscribers")
                                                .whereEqualTo("previousSyncBatchId", syncBatchId)
                                                .snapshots()
                                                .map { snap ->
                                                    snap.toObjects(
                                                        SyncedSubscriber::class.java,
                                                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                                                    )
                                                }
                                                .catch { error ->
                                                    if (error is CancellationException) throw error
                                                    emit(emptyList())
                                                }
                                            combine(
                                                currentBatch,
                                                previousBatch,
                                                panelSubsFallbackFlow
                                            ) { currentDocs, previousDocs, fallbackRows ->
                                                val batchCandidates = currentDocs + previousDocs
                                                val (batchCleaned, batchDiag) = filterAndDeduplicateSubscribersWithDiagnostics(
                                                    candidates = batchCandidates,
                                                    adminUid = adminUid,
                                                    activePanelId = activePanelId,
                                                    expectedBatchId = syncBatchId,
                                                    baseDiagnostics = panelDiagnostics.copy(
                                                        batchQueryCount = batchCandidates.size,
                                                        fallbackQueryCount = fallbackRows.size
                                                    )
                                                )
                                                if (batchCleaned.isNotEmpty()) {
                                                    baseState.copy(
                                                        subscribers = batchCleaned,
                                                        dataSource = SubscriberDataSource.AUTHORITATIVE_BATCH,
                                                        isUsingFallback = false,
                                                        diagnostics = batchDiag
                                                    )
                                                } else {
                                                    val (fallbackCleaned, fallbackDiag) = filterAndDeduplicateSubscribersWithDiagnostics(
                                                        candidates = fallbackRows,
                                                        adminUid = adminUid,
                                                        activePanelId = activePanelId,
                                                        expectedBatchId = "",
                                                        baseDiagnostics = panelDiagnostics.copy(
                                                            batchQueryCount = batchCandidates.size,
                                                            fallbackQueryCount = fallbackRows.size
                                                        )
                                                    )
                                                    baseState.copy(
                                                        subscribers = fallbackCleaned,
                                                        isStale = true,
                                                        dataSource = if (fallbackCleaned.isNotEmpty()) {
                                                            SubscriberDataSource.PANEL_SUBCOLLECTION_FALLBACK
                                                        } else {
                                                            SubscriberDataSource.UNAVAILABLE
                                                        },
                                                        isUsingFallback = fallbackCleaned.isNotEmpty(),
                                                        diagnostics = fallbackDiag
                                                    )
                                                }
                                            }
                                        }
                                    }
                            }
                        }
                        .distinctUntilChanged()
                        .catch { error ->
                            unwrapFirestoreFlowError(error, OperationType.LIST, "subscribers")
                        }
                )
            }
        }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSyncedSubscribers(): Flow<List<SyncedSubscriber>> =
        observeActivePanelSnapshotState()
            .map { it.subscribers }
            .distinctUntilChanged()

    suspend fun refreshSubscribersFromCloud(): Result<Int> {
        val currentUser = currentAuth()?.currentUser ?: return Result.success(0)
        if (!verifyAdminStatus(currentUser)) return Result.success(0)
        return try {
            // Use the exact same active-batch Cloud Connect stream as Dashboard.
            // Never count stale documents left from previous/auxiliary batches.
            val list = observeSyncedSubscribers().first()
                .sortedByDescending { it.updatedAt ?: Timestamp(0, 0) }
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

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeAllCustomerPayments(): Flow<List<MfsPayment>> {
        val cloudFlow = FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(emptyList())
                    return@flow
                }
                val query = firestore.collectionGroup("payments")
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
        }
        val localFlow = localStore?.observeAllPayments() ?: flowOf(emptyList())
        return combine(cloudFlow, localFlow) { cloud, local ->
            (cloud + local)
                .distinctBy { "${it.userId}:${it.id}" }
                .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeAllCustomerComplaints(): Flow<List<CustomerComplaint>> {
        val cloudFlow = FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(emptyList())
                    return@flow
                }
                val query = firestore.collectionGroup("complaints")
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

            val docRef = requireDb().collection("isp_config").document(PUBLIC_CONFIG_DOC_ID)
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
        remainingDaysText: String = "",
        remainingDaysCount: Int? = null,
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

            val firestore = requireDb()
            val claimToken = MainPanelDomBridge.computeClaimToken(key, trimmedPass)
            val subRef = firestore.collection("subscribers").document(key)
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
            // Preserve existing panel-derived metadata when this upsert does not carry it.
            // The current list endpoint does not expose connection date or street address.
            val resolvedConnectionDate = existingSnap.getString("connectionDate").orEmpty().take(48)
            val resolvedAddress = existingSnap.getString("address").orEmpty().take(180)

            val existingActiveOnline = existingSnap.getBoolean("activeOnline") ?: false
            val existingHasMon = existingSnap.getBoolean("hasMonitoringSnapshot") ?: false
            val existingMonitoringStatus = existingSnap.getString("monitoringStatus").orEmpty().take(32)
            val existingLiveIp = existingSnap.getString("liveIp").orEmpty().take(64)
            val existingUptime = existingSnap.getString("uptime").orEmpty().take(40)
            val existingCallerIdMac = existingSnap.getString("callerIdMac").orEmpty().take(40)
            val existingRxRate = existingSnap.getString("rxRate").orEmpty().take(32)
            val existingTxRate = existingSnap.getString("txRate").orEmpty().take(32)
            val existingRxTotal = existingSnap.getString("rxTotal").orEmpty().take(32)
            val existingTxTotal = existingSnap.getString("txTotal").orEmpty().take(32)
            val existingNas = existingSnap.getString("nasInterface").orEmpty().take(60)
            val existingPingDetails = existingSnap.getString("pingDetails").orEmpty().take(120)
            val existingPeakRx = existingSnap.getString("peakRxRate").orEmpty().take(32)
            val existingPeakTx = existingSnap.getString("peakTxRate").orEmpty().take(32)
            val existingMonTs = (existingSnap.getLong("monitoringUpdatedAtMs") ?: 0L).coerceAtLeast(0L)
            val existingSamplesCsv = existingSnap.getString("trafficSamplesCsv").orEmpty().take(512)

            val claimRef = firestore.collection("subscriber_claims").document(claimToken)
            val existingClaimSnap = claimRef.get().await()

            val batch = firestore.batch()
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
                batch.delete(firestore.collection("subscriber_claims").document(oldClaimToken))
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
                        "remainingDaysText" to remainingDaysText.trim().take(40),
                        "remainingDaysCount" to remainingDaysCount,
                        "claimToken" to claimToken,
                        "linkedUserId" to "",
                        "syncedByAdminUid" to adminUid,
                        "rawPanelStatus" to resolvedRawStatus,
                        "zoneArea" to resolvedZone,
                        "subZoneBox" to resolvedSubZone,
                        "connectionType" to resolvedConnType,
                        "ipAddress" to resolvedIp,
                        "macAddress" to resolvedMac,
                        "connectionDate" to resolvedConnectionDate,
                        "address" to resolvedAddress,
                        "activeOnline" to false,
                        "hasMonitoringSnapshot" to false,
                        "monitoringStatus" to "",
                        "liveIp" to "",
                        "uptime" to "",
                        "callerIdMac" to "",
                        "rxRate" to "",
                        "txRate" to "",
                        "rxTotal" to "",
                        "txTotal" to "",
                        "nasInterface" to "",
                        "pingDetails" to "",
                        "peakRxRate" to "",
                        "peakTxRate" to "",
                        "monitoringUpdatedAtMs" to 0L,
                        "trafficSamplesCsv" to "",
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
                        "remainingDaysText" to remainingDaysText.trim().take(40),
                        "remainingDaysCount" to remainingDaysCount,
                        "claimToken" to claimToken,
                        "linkedUserId" to existingLinkedUid,
                        "syncedByAdminUid" to adminUid,
                        "rawPanelStatus" to resolvedRawStatus,
                        "zoneArea" to resolvedZone,
                        "subZoneBox" to resolvedSubZone,
                        "connectionType" to resolvedConnType,
                        "ipAddress" to resolvedIp,
                        "macAddress" to resolvedMac,
                        "connectionDate" to resolvedConnectionDate,
                        "address" to resolvedAddress,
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
                    remainingDaysText = remainingDaysText.trim().take(40),
                    remainingDaysCount = remainingDaysCount,
                    claimToken = claimToken,
                    linkedUserId = existingLinkedUid,
                    syncedByAdminUid = adminUid,
                    rawPanelStatus = resolvedRawStatus,
                    zoneArea = resolvedZone,
                    subZoneBox = resolvedSubZone,
                    connectionType = resolvedConnType,
                    ipAddress = resolvedIp,
                    macAddress = resolvedMac,
                    connectionDate = resolvedConnectionDate,
                    address = resolvedAddress,
                    activeOnline = existingActiveOnline,
                    hasMonitoringSnapshot = existingHasMon,
                    monitoringStatus = existingMonitoringStatus,
                    liveIp = existingLiveIp,
                    uptime = existingUptime,
                    callerIdMac = existingCallerIdMac,
                    rxRate = existingRxRate,
                    txRate = existingTxRate,
                    rxTotal = existingRxTotal,
                    txTotal = existingTxTotal,
                    nasInterface = existingNas,
                    pingDetails = existingPingDetails,
                    peakRxRate = existingPeakRx,
                    peakTxRate = existingPeakTx,
                    monitoringUpdatedAtMs = existingMonTs,
                    trafficSamplesCsv = existingSamplesCsv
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

    data class BatchSyncSummary(
        val totalSynced: Int = 0,
        val updatedExisting: Int = 0,
        val addedNew: Int = 0
    )

    suspend fun syncExtractedSubscribersBatch(
        rows: List<ExtractedMainPanelSubscriber>,
        defaultPortalPassword: String
    ): Result<Int> = syncExtractedSubscribersSmartBatch(rows, defaultPortalPassword).map { it.totalSynced }

    suspend fun syncExtractedSubscribersSmartBatch(
        rows: List<ExtractedMainPanelSubscriber>,
        defaultPortalPassword: String
    ): Result<BatchSyncSummary> {
        return try {
            val adminUid = requireAdminUid()
            val trimmedPass = defaultPortalPassword.trim()
            require(trimmedPass.length in 4..64) { "Default PPPoE Portal Password must be 4–64 characters." }
            require(rows.isNotEmpty()) { "No subscribers selected to sync." }

            val validRows = rows.filter { row ->
                !MainPanelDomBridge.isJunkSubscriberIdentifier(row.subscriberId) &&
                    MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId).length >= 2
            }.distinctBy { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
            if (validRows.isEmpty()) {
                throw IllegalStateException("No valid PPPoE subscribers selected to sync.")
            }

            val existingSubsByKey = fetchExistingDocsById("subscribers")
            val existingByNormalizedId = existingSubsByKey.values.associateBy { doc ->
                MainPanelDomBridge.normalizeSubscriberKey(doc.getString("subscriberId").orEmpty().ifBlank { doc.id })
            }
            val existingClaimsByToken = fetchExistingDocsById("subscriber_claims")
            val syncedSubs = mutableListOf<SyncedSubscriber>()
            val ops = mutableListOf<(com.google.firebase.firestore.WriteBatch) -> Unit>()
            var updatedExisting = 0
            var addedNew = 0

            for (row in validRows) {
                val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                val existingDoc = existingSubsByKey[key] ?: existingByNormalizedId[key]
                val explicitPass = row.pppoePassword.takeIf { it.length in 4..64 }
                if (existingDoc != null && existingDoc.exists() && existingDoc.id != key) {
                    ops += { batch -> batch.delete(existingDoc.reference) }
                }
                val prepared = prepareBatchSubscriberOps(
                    row = row,
                    explicitPass = explicitPass,
                    fallbackPass = trimmedPass,
                    adminUid = adminUid,
                    existingSubSnap = existingDoc,
                    existingClaimsByToken = existingClaimsByToken
                ) ?: continue
                if (existingDoc != null && existingDoc.exists()) {
                    updatedExisting++
                } else {
                    addedNew++
                }
                ops.addAll(prepared.first)
                syncedSubs += prepared.second
            }

            if (syncedSubs.isEmpty()) {
                throw IllegalStateException("Could not sync extracted subscribers.")
            }

            commitOperationsInBatches(ops)
            syncedSubs.forEach { localStore?.mirrorSingleSubscriber(it) }
            Result.success(
                BatchSyncSummary(
                    totalSynced = syncedSubs.size,
                    updatedExisting = updatedExisting,
                    addedNew = addedNew
                )
            )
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

            val currentUser = currentAuth()?.currentUser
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
        fallbackPortalPassword: String = ""
    ): CloudAutoSyncOutcome {
        val currentUser = currentAuth()?.currentUser ?: return CloudAutoSyncOutcome(needsAdminAuth = true)
        if (!verifyAdminStatus(currentUser)) return CloudAutoSyncOutcome(needsAdminAuth = true)
        val firestore = currentDb()
            ?: return CloudAutoSyncOutcome(errorMessage = "Firebase Cloud Sync is not configured in this build.")
        val safeFallback = fallbackPortalPassword.trim().takeIf { it.length in 4..64 }.orEmpty()

        return try {
            val hasWalletInfo = snapshot.bkashNumber.isNotBlank() ||
                snapshot.nagadNumber.isNotBlank() ||
                snapshot.rocketNumber.isNotBlank()
            if (hasWalletInfo) {
                val docRef = firestore.collection("isp_config").document(PUBLIC_CONFIG_DOC_ID)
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
                .distinctBy { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
                .take(500)

            val existingSubsByKey = fetchExistingDocsById("subscribers").toMutableMap()
            val existingClaimsByToken = fetchExistingDocsById("subscriber_claims")
            val ops = mutableListOf<(com.google.firebase.firestore.WriteBatch) -> Unit>()

            if (snapshot.isAuthoritativeClientList && validRows.isNotEmpty()) {
                val authoritativeKeys = validRows
                    .map { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
                    .toSet()
                existingSubsByKey.values
                    .filter { it.id !in authoritativeKeys }
                    .forEach { staleDoc ->
                        ops += { batch -> batch.delete(staleDoc.reference) }
                        val staleToken = staleDoc.getString("claimToken").orEmpty()
                        if (staleToken.matches(CLAIM_TOKEN_REGEX)) {
                            ops += { batch -> batch.delete(firestore.collection("subscriber_claims").document(staleToken)) }
                        }
                        existingSubsByKey.remove(staleDoc.id)
                    }
            }

            var uploadedCount = 0
            for (row in validRows) {
                val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                val prepared = prepareBatchSubscriberOps(
                    row = row,
                    explicitPass = row.pppoePassword.takeIf { it.length in 4..64 },
                    fallbackPass = safeFallback,
                    adminUid = currentUser.uid,
                    existingSubSnap = existingSubsByKey[key],
                    existingClaimsByToken = existingClaimsByToken
                )
                if (prepared != null) {
                    ops.addAll(prepared.first)
                    uploadedCount++
                }
            }

            if (snapshot.hasActiveMonitoringSnapshot) {
                val monitoringByKey = snapshot.activeMonitoringEntries
                    .filter { entry ->
                        !MainPanelDomBridge.isJunkSubscriberIdentifier(entry.subscriberId) &&
                            MainPanelDomBridge.normalizeSubscriberKey(entry.subscriberId).length >= 2
                    }
                    .associateBy { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
                val validRowByKey = validRows.associateBy {
                    MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId)
                }
                val targetKeys = (existingSubsByKey.keys + validRowByKey.keys).toSet()

                val captureNowMs = System.currentTimeMillis()
                targetKeys.forEach { subKey ->
                    val doc = existingSubsByKey[subKey]
                    val row = validRowByKey[subKey]
                    if (doc == null && row == null) return@forEach

                    // Strictly never fabricate Offline or fresh timestamps when a subscriber is absent from monitoring.
                    val entry = monitoringByKey[subKey] ?: return@forEach

                    val nextMonitoringStatus = entry.monitoringStatus.trim().take(32)
                    val classification = com.example.admin.PppoeDashboardViewModel.classifyMonitoringStatus(nextMonitoringStatus)
                    val isOnlineNow = classification == com.example.admin.PppoeDashboardViewModel.MonitoringClassification.ONLINE

                    val nextLiveIp = if (isOnlineNow) entry.liveIp.trim().take(64) else ""
                    val nextUptime = if (isOnlineNow) entry.uptime.trim().take(40) else ""
                    val nextCallerMac = entry.callerIdMac.trim().take(40)
                    val nextRxRate = if (isOnlineNow) entry.rxRate.trim().take(32) else ""
                    val nextTxRate = if (isOnlineNow) entry.txRate.trim().take(32) else ""
                    val nextRxTotal = entry.rxTotal.trim().take(32)
                    val nextTxTotal = entry.txTotal.trim().take(32)
                    val nextNas = entry.nasInterface.trim().take(60)
                    val nextPingDetails = if (isOnlineNow) entry.pingDetails.trim().take(120) else ""

                    val existingPeakRx = doc?.getString("peakRxRate").orEmpty().take(32)
                    val existingPeakTx = doc?.getString("peakTxRate").orEmpty().take(32)
                    val existingSamplesCsv = doc?.getString("trafficSamplesCsv").orEmpty().take(512)
                    val existingMonTs = (doc?.getLong("monitoringUpdatedAtMs") ?: 0L).coerceAtLeast(0L)
                    if (existingMonTs > captureNowMs) {
                        // Preserve newer snapshot written by authoritative Cloud Backend or another session.
                        return@forEach
                    }

                    val hasGenuineTelemetry = nextMonitoringStatus.isNotBlank() ||
                        nextRxRate.isNotBlank() ||
                        nextTxRate.isNotBlank() ||
                        nextPingDetails.isNotBlank() ||
                        nextLiveIp.isNotBlank() ||
                        nextUptime.isNotBlank() ||
                        nextRxTotal.isNotBlank() ||
                        nextTxTotal.isNotBlank() ||
                        nextCallerMac.isNotBlank()
                    val nextMonTs = if (hasGenuineTelemetry) captureNowMs else existingMonTs
                    val nextPeakRx = if (isOnlineNow && nextRxRate.isNotBlank()) {
                        IspRateUtils.pickHigherRate(nextRxRate, existingPeakRx)
                    } else {
                        existingPeakRx
                    }
                    val nextPeakTx = if (isOnlineNow && nextTxRate.isNotBlank()) {
                        IspRateUtils.pickHigherRate(nextTxRate, existingPeakTx)
                    } else {
                        existingPeakTx
                    }
                    val nextSamplesCsv = if (isOnlineNow && (nextRxRate.isNotBlank() || nextTxRate.isNotBlank())) {
                        IspRateUtils.appendTrafficSample(
                            existingCsv = existingSamplesCsv,
                            rxRate = nextRxRate,
                            txRate = nextTxRate,
                            timestampMs = captureNowMs
                        )
                    } else {
                        existingSamplesCsv
                    }

                    val backfillIp = run {
                        val existingIp = row?.ipAddress?.ifBlank { doc?.getString("ipAddress").orEmpty() }
                            ?: doc?.getString("ipAddress").orEmpty()
                        if (existingIp.isBlank() && entry.liveIp.isNotBlank()) entry.liveIp.trim().take(64) else null
                    }
                    val backfillMac = run {
                        val existingMac = row?.macAddress?.ifBlank { doc?.getString("macAddress").orEmpty() }
                            ?: doc?.getString("macAddress").orEmpty()
                        if (existingMac.isBlank() && entry.callerIdMac.isNotBlank()) entry.callerIdMac.trim().take(32) else null
                    }

                    val heartbeatDue = hasGenuineTelemetry && (captureNowMs - existingMonTs >= 20_000L)
                    val monChanged = doc == null ||
                        (doc.getBoolean("hasMonitoringSnapshot") ?: false) != true ||
                        (doc.getBoolean("activeOnline") ?: false) != isOnlineNow ||
                        doc.getString("monitoringStatus").orEmpty() != nextMonitoringStatus ||
                        doc.getString("liveIp").orEmpty() != nextLiveIp ||
                        doc.getString("uptime").orEmpty() != nextUptime ||
                        doc.getString("callerIdMac").orEmpty() != nextCallerMac ||
                        doc.getString("rxRate").orEmpty() != nextRxRate ||
                        doc.getString("txRate").orEmpty() != nextTxRate ||
                        doc.getString("rxTotal").orEmpty() != nextRxTotal ||
                        doc.getString("txTotal").orEmpty() != nextTxTotal ||
                        doc.getString("nasInterface").orEmpty() != nextNas ||
                        doc.getString("pingDetails").orEmpty() != nextPingDetails ||
                        existingPeakRx != nextPeakRx ||
                        existingPeakTx != nextPeakTx ||
                        existingSamplesCsv != nextSamplesCsv ||
                        heartbeatDue ||
                        backfillIp != null ||
                        backfillMac != null

                    if (monChanged) {
                        val monUpdates = mutableMapOf<String, Any>(
                            "hasMonitoringSnapshot" to true,
                            "activeOnline" to isOnlineNow,
                            "monitoringStatus" to nextMonitoringStatus,
                            "liveIp" to nextLiveIp,
                            "uptime" to nextUptime,
                            "callerIdMac" to nextCallerMac,
                            "rxRate" to nextRxRate,
                            "txRate" to nextTxRate,
                            "rxTotal" to nextRxTotal,
                            "txTotal" to nextTxTotal,
                            "nasInterface" to nextNas,
                            "pingDetails" to nextPingDetails,
                            "peakRxRate" to nextPeakRx,
                            "peakTxRate" to nextPeakTx,
                            "monitoringUpdatedAtMs" to nextMonTs,
                            "trafficSamplesCsv" to nextSamplesCsv,
                            "syncedByAdminUid" to currentUser.uid,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        if (backfillIp != null) monUpdates["ipAddress"] = backfillIp
                        if (backfillMac != null) monUpdates["macAddress"] = backfillMac
                        val targetRef = doc?.reference ?: firestore.collection("subscribers").document(subKey)
                        ops += { batch ->
                            if (doc != null) {
                                batch.update(targetRef, monUpdates)
                            } else {
                                batch.set(targetRef, monUpdates, SetOptions.merge())
                            }
                        }
                        uploadedCount++
                    }
                }
            }

            commitOperationsInBatches(ops)
            CloudAutoSyncOutcome(uploadedSubscribers = uploadedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val firestoreError = generateSequence<Throwable>(e) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                CloudAutoSyncOutcome(needsAdminAuth = true, errorMessage = firestoreError.message)
            } else {
                CloudAutoSyncOutcome(errorMessage = e.message ?: "Cloud auto-sync failed.")
            }
        }
    }

    suspend fun syncLocalBridgeToCloud(
        fallbackPortalPassword: String = ""
    ): CloudAutoSyncOutcome {
        val store = localStore ?: return CloudAutoSyncOutcome()
        val currentUser = currentAuth()?.currentUser ?: return CloudAutoSyncOutcome(needsAdminAuth = true)
        if (!verifyAdminStatus(currentUser)) return CloudAutoSyncOutcome(needsAdminAuth = true)
        val firestore = currentDb()
            ?: return CloudAutoSyncOutcome(errorMessage = "Firebase Cloud Sync is not configured in this build.")
        val safeFallback = fallbackPortalPassword.trim().takeIf { it.length in 4..64 }.orEmpty()

        return try {
            val localConfig = store.getIspPublicConfigSnapshot()
            if (localConfig != null && (
                    localConfig.bkashMerchantNumber.isNotBlank() ||
                        localConfig.nagadMerchantNumber.isNotBlank() ||
                        localConfig.rocketMerchantNumber.isNotBlank() ||
                        localConfig.ispName.isNotBlank()
                    )
            ) {
                val docRef = firestore.collection("isp_config").document(PUBLIC_CONFIG_DOC_ID)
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

            val localSubs = store.getLocalSubscribersSnapshot().take(500)
            val existingSubsByKey = fetchExistingDocsById("subscribers").toMutableMap()
            val existingClaimsByToken = fetchExistingDocsById("subscriber_claims")
            val ops = mutableListOf<(com.google.firebase.firestore.WriteBatch) -> Unit>()

            if (store.hasAuthoritativeSyncSnapshot() && localSubs.isNotEmpty()) {
                val authoritativeKeys = localSubs
                    .map { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberKey.ifBlank { it.subscriberId }) }
                    .filter { it.length >= 2 }
                    .toSet()
                existingSubsByKey.values
                    .filter { it.id !in authoritativeKeys }
                    .forEach { staleDoc ->
                        ops += { batch -> batch.delete(staleDoc.reference) }
                        val staleToken = staleDoc.getString("claimToken").orEmpty()
                        if (staleToken.matches(CLAIM_TOKEN_REGEX)) {
                            ops += { batch -> batch.delete(firestore.collection("subscriber_claims").document(staleToken)) }
                        }
                        existingSubsByKey.remove(staleDoc.id)
                    }
            }

            var syncedCount = 0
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

                val existingSnap = existingSubsByKey[key]
                val subRef = firestore.collection("subscribers").document(key)
                if (existingSnap == null || !existingSnap.exists()) {
                    val hasExplicitProvision = sub.claimToken.matches(CLAIM_TOKEN_REGEX) || safeFallback.length in 4..64
                    val claimToken = sub.claimToken.takeIf { it.matches(CLAIM_TOKEN_REGEX) }
                        ?: if (safeFallback.length in 4..64) {
                            MainPanelDomBridge.computeClaimToken(key, safeFallback)
                        } else {
                            MainPanelDomBridge.generateUnprovisionedClaimToken()
                        }
                    val claimRef = firestore.collection("subscriber_claims").document(claimToken)
                    val claimExists = existingClaimsByToken[claimToken]?.exists() == true
                    if (hasExplicitProvision && !claimExists) {
                        ops += { batch ->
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
                    }
                    ops += { batch ->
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
                                "remainingDaysText" to sub.remainingDaysText.trim().take(40),
                                "remainingDaysCount" to sub.remainingDaysCount,
                                "claimToken" to claimToken,
                                "linkedUserId" to "",
                                "syncedByAdminUid" to currentUser.uid,
                                "rawPanelStatus" to sub.rawPanelStatus.trim().take(40),
                                "zoneArea" to sub.zoneArea.trim().take(60),
                                "subZoneBox" to sub.subZoneBox.trim().take(60),
                                "connectionType" to sub.connectionType.trim().take(30),
                                "ipAddress" to sub.ipAddress.trim().take(64),
                                "macAddress" to sub.macAddress.trim().take(32),
                                "activeOnline" to (com.example.admin.PppoeDashboardViewModel.classifyMonitoringStatus(sub.monitoringStatus) == com.example.admin.PppoeDashboardViewModel.MonitoringClassification.ONLINE),
                                "hasMonitoringSnapshot" to sub.hasMonitoringSnapshot,
                                "monitoringStatus" to sub.monitoringStatus.trim().take(32),
                                "liveIp" to sub.liveIp.trim().take(64),
                                "uptime" to sub.uptime.trim().take(40),
                                "callerIdMac" to sub.callerIdMac.trim().take(40),
                                "rxRate" to sub.rxRate.trim().take(32),
                                "txRate" to sub.txRate.trim().take(32),
                                "rxTotal" to sub.rxTotal.trim().take(32),
                                "txTotal" to sub.txTotal.trim().take(32),
                                "nasInterface" to sub.nasInterface.trim().take(60),
                                "pingDetails" to sub.pingDetails.trim().take(120),
                                "peakRxRate" to sub.peakRxRate.trim().take(32),
                                "peakTxRate" to sub.peakTxRate.trim().take(32),
                                "monitoringUpdatedAtMs" to sub.monitoringUpdatedAtMs.coerceAtLeast(0L),
                                "trafficSamplesCsv" to sub.trafficSamplesCsv.trim().take(512),
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    syncedCount++
                } else {
                    val existingClaim = existingSnap.getString("claimToken").orEmpty()
                    val existingLinkedUid = existingSnap.getString("linkedUserId").orEmpty()
                    val hasExistingValidClaim = existingClaim.matches(CLAIM_TOKEN_REGEX)
                    val hasIncomingValidClaim = sub.claimToken.matches(CLAIM_TOKEN_REGEX)
                    val shouldCreateMissingClaim =
                        (hasExistingValidClaim && existingLinkedUid.isNotBlank()) ||
                            (!hasExistingValidClaim && hasIncomingValidClaim) ||
                            safeFallback.length in 4..64
                    val claimToken = existingClaim.takeIf { it.matches(CLAIM_TOKEN_REGEX) }
                        ?: sub.claimToken.takeIf { it.matches(CLAIM_TOKEN_REGEX) }
                        ?: if (safeFallback.length in 4..64) {
                            MainPanelDomBridge.computeClaimToken(key, safeFallback)
                        } else {
                            MainPanelDomBridge.generateUnprovisionedClaimToken()
                        }
                    val claimRef = firestore.collection("subscriber_claims").document(claimToken)
                    val claimExists = existingClaimsByToken[claimToken]?.exists() == true
                    val localSeconds = sub.updatedAt?.seconds ?: 0L
                    val cloudSeconds = existingSnap.getTimestamp("updatedAt")?.seconds ?: 0L
                    val localIsNewer = localSeconds > cloudSeconds
                    val localMonitoringStatus = sub.monitoringStatus.trim().take(32)
                    val effectiveOnline = com.example.admin.PppoeDashboardViewModel.classifyMonitoringStatus(localMonitoringStatus) ==
                        com.example.admin.PppoeDashboardViewModel.MonitoringClassification.ONLINE
                    val existingMonTs = (existingSnap.getLong("monitoringUpdatedAtMs") ?: 0L).coerceAtLeast(0L)
                    val canWriteLocalMonitoring = sub.hasMonitoringSnapshot &&
                        sub.monitoringUpdatedAtMs > 0L &&
                        sub.monitoringUpdatedAtMs >= existingMonTs
                    val fieldChanged = existingSnap.getString("customerName").orEmpty() != safeName ||
                        existingSnap.getString("packageName").orEmpty() != safePkg ||
                        (existingSnap.getLong("monthlyFeeBdt") ?: 0L) != safeMonthly ||
                        (existingSnap.getLong("dueAmountBdt") ?: 0L) != safeDue ||
                        existingSnap.getString("connectionStatus").orEmpty() != safeStatus.name ||
                        existingSnap.getString("phoneNumber").orEmpty() != safePhone ||
                        existingSnap.getString("billingCycle").orEmpty() != safeCycle ||
                        existingSnap.getString("rawPanelStatus").orEmpty() != sub.rawPanelStatus.trim().take(40) ||
                        (canWriteLocalMonitoring && (
                            (existingSnap.getBoolean("hasMonitoringSnapshot") ?: false) != true ||
                                (existingSnap.getBoolean("activeOnline") ?: false) != effectiveOnline ||
                                existingSnap.getString("monitoringStatus").orEmpty() != localMonitoringStatus ||
                                existingSnap.getString("liveIp").orEmpty() != (if (effectiveOnline) sub.liveIp.trim().take(64) else "") ||
                                existingSnap.getString("uptime").orEmpty() != (if (effectiveOnline) sub.uptime.trim().take(40) else "") ||
                                existingSnap.getString("rxRate").orEmpty() != (if (effectiveOnline) sub.rxRate.trim().take(32) else "") ||
                                existingSnap.getString("txRate").orEmpty() != (if (effectiveOnline) sub.txRate.trim().take(32) else "") ||
                                existingSnap.getString("rxTotal").orEmpty() != sub.rxTotal.trim().take(32) ||
                                existingSnap.getString("txTotal").orEmpty() != sub.txTotal.trim().take(32) ||
                                existingSnap.getString("pingDetails").orEmpty() != (if (effectiveOnline) sub.pingDetails.trim().take(120) else "") ||
                                existingSnap.getString("peakRxRate").orEmpty() != sub.peakRxRate.trim().take(32) ||
                                existingSnap.getString("peakTxRate").orEmpty() != sub.peakTxRate.trim().take(32) ||
                                existingMonTs < sub.monitoringUpdatedAtMs ||
                                existingSnap.getString("trafficSamplesCsv").orEmpty() != sub.trafficSamplesCsv.trim().take(512)
                            ))
                    val shouldUpdateFields = localIsNewer || fieldChanged
                    val needsSubUpdate = !existingClaim.matches(CLAIM_TOKEN_REGEX) ||
                        existingClaim != claimToken ||
                        shouldUpdateFields

                    val needsClaimCreate = !claimExists && shouldCreateMissingClaim
                    if (needsClaimCreate || needsSubUpdate) {
                        if (needsClaimCreate) {
                            ops += { batch ->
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
                        }
                        if (needsSubUpdate) {
                            val subUpdates = mutableMapOf<String, Any>(
                                "subscriberId" to subId,
                                "claimToken" to claimToken,
                                "syncedByAdminUid" to currentUser.uid,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            if (shouldUpdateFields) {
                                subUpdates["customerName"] = safeName
                                subUpdates["phoneNumber"] = safePhone
                                subUpdates["packageName"] = safePkg
                                subUpdates["monthlyFeeBdt"] = safeMonthly
                                subUpdates["dueAmountBdt"] = safeDue
                                subUpdates["billingCycle"] = safeCycle
                                subUpdates["connectionStatus"] = safeStatus.name
                                val resDaysText = sub.remainingDaysText.trim().take(40).ifBlank { existingSnap.getString("remainingDaysText").orEmpty() }
                                if (resDaysText.isNotBlank()) subUpdates["remainingDaysText"] = resDaysText
                                val resDaysCount = sub.remainingDaysCount ?: existingSnap.getLong("remainingDaysCount")?.toInt()
                                if (resDaysCount != null) subUpdates["remainingDaysCount"] = resDaysCount
                                subUpdates["rawPanelStatus"] = sub.rawPanelStatus.trim().take(40)
                                subUpdates["zoneArea"] = sub.zoneArea.trim().take(60)
                                subUpdates["subZoneBox"] = sub.subZoneBox.trim().take(60)
                                subUpdates["connectionType"] = sub.connectionType.trim().take(30)
                                subUpdates["ipAddress"] = sub.ipAddress.trim().take(64)
                                subUpdates["macAddress"] = sub.macAddress.trim().take(32)
                                if (canWriteLocalMonitoring) {
                                    subUpdates["hasMonitoringSnapshot"] = true
                                    subUpdates["activeOnline"] = effectiveOnline
                                    subUpdates["monitoringStatus"] = localMonitoringStatus
                                    subUpdates["liveIp"] = if (effectiveOnline) sub.liveIp.trim().take(64) else ""
                                    subUpdates["uptime"] = if (effectiveOnline) sub.uptime.trim().take(40) else ""
                                    subUpdates["callerIdMac"] = sub.callerIdMac.trim().take(40)
                                    subUpdates["rxRate"] = if (effectiveOnline) sub.rxRate.trim().take(32) else ""
                                    subUpdates["txRate"] = if (effectiveOnline) sub.txRate.trim().take(32) else ""
                                    subUpdates["rxTotal"] = sub.rxTotal.trim().take(32)
                                    subUpdates["txTotal"] = sub.txTotal.trim().take(32)
                                    subUpdates["nasInterface"] = sub.nasInterface.trim().take(60)
                                    subUpdates["pingDetails"] = if (effectiveOnline) sub.pingDetails.trim().take(120) else ""
                                    subUpdates["peakRxRate"] = IspRateUtils.pickHigherRate(sub.peakRxRate, existingSnap.getString("peakRxRate").orEmpty()).take(32)
                                    subUpdates["peakTxRate"] = IspRateUtils.pickHigherRate(sub.peakTxRate, existingSnap.getString("peakTxRate").orEmpty()).take(32)
                                    subUpdates["monitoringUpdatedAtMs"] = sub.monitoringUpdatedAtMs.coerceAtLeast(0L)
                                    subUpdates["trafficSamplesCsv"] = sub.trafficSamplesCsv.trim().take(512).ifBlank { existingSnap.getString("trafficSamplesCsv").orEmpty().take(512) }
                                }
                            }
                            ops += { batch -> batch.update(subRef, subUpdates) }
                        }
                        syncedCount++
                    }
                }
            }

            commitOperationsInBatches(ops)
            CloudAutoSyncOutcome(uploadedSubscribers = syncedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val firestoreError = generateSequence<Throwable>(e) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                CloudAutoSyncOutcome(needsAdminAuth = true, errorMessage = firestoreError.message)
            } else {
                CloudAutoSyncOutcome(errorMessage = e.message ?: "Failed to sync local captured accounts to cloud.")
            }
        }
    }

    private suspend fun fetchExistingDocsById(collectionName: String): Map<String, com.google.firebase.firestore.DocumentSnapshot> {
        val firestore = requireDb()
        val docs = runCatching {
            firestore.collection(collectionName).get(Source.SERVER).await().documents
        }.getOrElse {
            firestore.collection(collectionName).get().await().documents
        }
        return docs.associateBy { it.id }
    }

    private suspend fun commitOperationsInBatches(
        ops: List<(com.google.firebase.firestore.WriteBatch) -> Unit>
    ) {
        if (ops.isEmpty()) return
        val firestore = requireDb()
        ops.chunked(320).forEach { chunk ->
            val batch = firestore.batch()
            chunk.forEach { applyOp -> applyOp(batch) }
            batch.commit().await()
        }
    }

    private fun prepareBatchSubscriberOps(
        row: ExtractedMainPanelSubscriber,
        explicitPass: String?,
        fallbackPass: String,
        adminUid: String,
        existingSubSnap: com.google.firebase.firestore.DocumentSnapshot?,
        existingClaimsByToken: Map<String, com.google.firebase.firestore.DocumentSnapshot>
    ): Pair<List<(com.google.firebase.firestore.WriteBatch) -> Unit>, SyncedSubscriber>? {
        val trimmedSubId = row.subscriberId.trim().take(40)
        val key = MainPanelDomBridge.normalizeSubscriberKey(trimmedSubId)
        if (trimmedSubId.length < 2 || key.length < 2) return null

        val safeName = row.customerName.trim().take(80).takeIf { it.length >= 2 } ?: trimmedSubId
        val safePhone = row.phoneNumber.trim().take(20)
        val safePkg = row.packageName.trim().take(60).takeIf { it.length >= 2 } ?: "Rocket Fiber Broadband"
        val safeCycle = row.billingCycle.trim().take(40).ifBlank { "Monthly • Due 10th" }
        val safeMonthly = row.monthlyFeeBdt.coerceIn(0L, 1_000_000L)
        val safeDue = row.dueAmountBdt.coerceIn(0L, 1_000_000L)

        val existingExists = existingSubSnap != null && existingSubSnap.exists()
        val existingLinkedUid = existingSubSnap?.getString("linkedUserId").orEmpty()
        val oldClaimToken = existingSubSnap?.getString("claimToken").orEmpty()

        val chosenToken: String = when {
            !explicitPass.isNullOrBlank() && explicitPass.length in 4..64 ->
                MainPanelDomBridge.computeClaimToken(key, explicitPass)
            oldClaimToken.matches(CLAIM_TOKEN_REGEX) -> oldClaimToken
            fallbackPass.length in 4..64 ->
                MainPanelDomBridge.computeClaimToken(key, fallbackPass)
            else -> return null
        }

        val resolvedName = safeName.takeIf { it.length >= 2 }
            ?: existingSubSnap?.getString("customerName")?.takeIf { it.length >= 2 }
            ?: trimmedSubId
        val resolvedPhone = safePhone.ifBlank { existingSubSnap?.getString("phoneNumber").orEmpty().take(20) }
        val resolvedPkg = row.packageName.trim().take(60).takeIf { it.length >= 2 }
            ?: existingSubSnap?.getString("packageName")?.takeIf { it.length >= 2 }
            ?: "Rocket Fiber Broadband"
        val resolvedMonthly = if (safeMonthly > 0L) safeMonthly else (existingSubSnap?.getLong("monthlyFeeBdt") ?: 0L).coerceIn(0L, 1_000_000L)
        val resolvedCycle = if (row.billingCycle.isNotBlank()) safeCycle else (existingSubSnap?.getString("billingCycle")?.takeIf { it.isNotBlank() } ?: "Monthly • Due 10th")
        val resolvedRawStatus = row.rawPanelStatus.trim().take(40).ifBlank { existingSubSnap?.getString("rawPanelStatus").orEmpty().take(40) }
        val resolvedZone = row.zoneArea.trim().take(60).ifBlank { existingSubSnap?.getString("zoneArea").orEmpty().take(60) }
        val resolvedSubZone = row.subZoneBox.trim().take(60).ifBlank { existingSubSnap?.getString("subZoneBox").orEmpty().take(60) }
        val resolvedConnType = row.connectionType.trim().take(30).ifBlank { existingSubSnap?.getString("connectionType").orEmpty().take(30) }
        val resolvedIp = row.ipAddress.trim().take(64).ifBlank { existingSubSnap?.getString("ipAddress").orEmpty().take(64) }
        val resolvedMac = row.macAddress.trim().take(32).ifBlank { existingSubSnap?.getString("macAddress").orEmpty().take(32) }
        val resolvedConnectionDate = row.connectionDate.trim().take(48).ifBlank { existingSubSnap?.getString("connectionDate").orEmpty().take(48) }
        val resolvedAddress = row.address.trim().take(180).ifBlank { existingSubSnap?.getString("address").orEmpty().take(180) }

        val firestore = requireDb()
        val ops = mutableListOf<(com.google.firebase.firestore.WriteBatch) -> Unit>()
        val claimRef = firestore.collection("subscriber_claims").document(chosenToken)
        val claimSnap = existingClaimsByToken[chosenToken]
        val canCreateMissingClaim =
            (!explicitPass.isNullOrBlank() && explicitPass.length in 4..64) ||
                fallbackPass.length in 4..64 ||
                existingLinkedUid.isNotBlank()
        if ((claimSnap == null || !claimSnap.exists()) && canCreateMissingClaim) {
            ops += { batch ->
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
            }
        } else if (claimSnap != null && claimSnap.exists() && claimSnap.getString("linkedUserId").orEmpty() != existingLinkedUid && existingLinkedUid.isNotBlank()) {
            ops += { batch ->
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
        }

        if (oldClaimToken.matches(CLAIM_TOKEN_REGEX) && oldClaimToken != chosenToken) {
            ops += { batch ->
                batch.delete(firestore.collection("subscriber_claims").document(oldClaimToken))
            }
        }

        val subRef = firestore.collection("subscribers").document(key)
        if (!existingExists) {
            ops += { batch ->
                batch.set(
                    subRef,
                    mapOf(
                        "subscriberKey" to key,
                        "subscriberId" to trimmedSubId,
                        "customerName" to resolvedName,
                        "phoneNumber" to resolvedPhone,
                        "packageName" to resolvedPkg,
                        "monthlyFeeBdt" to resolvedMonthly,
                        "dueAmountBdt" to safeDue,
                        "billingCycle" to resolvedCycle,
                        "connectionStatus" to row.connectionStatus.name,
                        "remainingDaysText" to (row.remainingDaysText.ifBlank { existingSubSnap?.getString("remainingDaysText").orEmpty() }).take(40),
                        "remainingDaysCount" to (row.remainingDaysCount ?: existingSubSnap?.getLong("remainingDaysCount")?.toInt()),
                        "claimToken" to chosenToken,
                        "linkedUserId" to "",
                        "syncedByAdminUid" to adminUid,
                        "rawPanelStatus" to resolvedRawStatus,
                        "zoneArea" to resolvedZone,
                        "subZoneBox" to resolvedSubZone,
                        "connectionType" to resolvedConnType,
                        "ipAddress" to resolvedIp,
                        "macAddress" to resolvedMac,
                        "connectionDate" to resolvedConnectionDate,
                        "address" to resolvedAddress,
                        "activeOnline" to false,
                        "hasMonitoringSnapshot" to false,
                        "monitoringStatus" to "",
                        "liveIp" to "",
                        "uptime" to "",
                        "callerIdMac" to "",
                        "rxRate" to "",
                        "txRate" to "",
                        "rxTotal" to "",
                        "txTotal" to "",
                        "nasInterface" to "",
                        "pingDetails" to "",
                        "peakRxRate" to "",
                        "peakTxRate" to "",
                        "monitoringUpdatedAtMs" to 0L,
                        "trafficSamplesCsv" to "",
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
        } else {
            ops += { batch ->
                batch.update(
                    subRef,
                    mapOf(
                        "subscriberId" to trimmedSubId,
                        "customerName" to resolvedName,
                        "phoneNumber" to resolvedPhone,
                        "packageName" to resolvedPkg,
                        "monthlyFeeBdt" to resolvedMonthly,
                        "dueAmountBdt" to safeDue,
                        "billingCycle" to resolvedCycle,
                        "connectionStatus" to row.connectionStatus.name,
                        "remainingDaysText" to (row.remainingDaysText.ifBlank { existingSubSnap?.getString("remainingDaysText").orEmpty() }).take(40),
                        "remainingDaysCount" to (row.remainingDaysCount ?: existingSubSnap?.getLong("remainingDaysCount")?.toInt()),
                        "claimToken" to chosenToken,
                        "linkedUserId" to existingLinkedUid,
                        "syncedByAdminUid" to adminUid,
                        "rawPanelStatus" to resolvedRawStatus,
                        "zoneArea" to resolvedZone,
                        "subZoneBox" to resolvedSubZone,
                        "connectionType" to resolvedConnType,
                        "ipAddress" to resolvedIp,
                        "macAddress" to resolvedMac,
                        "connectionDate" to resolvedConnectionDate,
                        "address" to resolvedAddress,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
        }

        val syncedSub = SyncedSubscriber(
            subscriberKey = key,
            subscriberId = trimmedSubId,
            customerName = resolvedName,
            phoneNumber = resolvedPhone,
            packageName = resolvedPkg,
            monthlyFeeBdt = resolvedMonthly,
            dueAmountBdt = safeDue,
            billingCycle = resolvedCycle,
            connectionStatus = row.connectionStatus.name,
            remainingDaysText = row.remainingDaysText.ifBlank { existingSubSnap?.getString("remainingDaysText").orEmpty() },
            remainingDaysCount = row.remainingDaysCount ?: existingSubSnap?.getLong("remainingDaysCount")?.toInt(),
            claimToken = chosenToken,
            linkedUserId = existingLinkedUid,
            syncedByAdminUid = adminUid,
            rawPanelStatus = resolvedRawStatus,
            zoneArea = resolvedZone,
            subZoneBox = resolvedSubZone,
            connectionType = resolvedConnType,
            ipAddress = resolvedIp,
            macAddress = resolvedMac,
            connectionDate = resolvedConnectionDate,
            address = resolvedAddress,
            activeOnline = existingSubSnap?.getBoolean("activeOnline") ?: false,
            hasMonitoringSnapshot = existingSubSnap?.getBoolean("hasMonitoringSnapshot") ?: false,
            monitoringStatus = existingSubSnap?.getString("monitoringStatus").orEmpty().take(32),
            liveIp = existingSubSnap?.getString("liveIp").orEmpty(),
            uptime = existingSubSnap?.getString("uptime").orEmpty(),
            callerIdMac = existingSubSnap?.getString("callerIdMac").orEmpty(),
            rxRate = existingSubSnap?.getString("rxRate").orEmpty(),
            txRate = existingSubSnap?.getString("txRate").orEmpty(),
            rxTotal = existingSubSnap?.getString("rxTotal").orEmpty(),
            txTotal = existingSubSnap?.getString("txTotal").orEmpty(),
            nasInterface = existingSubSnap?.getString("nasInterface").orEmpty(),
            pingDetails = existingSubSnap?.getString("pingDetails").orEmpty(),
            peakRxRate = existingSubSnap?.getString("peakRxRate").orEmpty(),
            peakTxRate = existingSubSnap?.getString("peakTxRate").orEmpty(),
            monitoringUpdatedAtMs = (existingSubSnap?.getLong("monitoringUpdatedAtMs") ?: 0L).coerceAtLeast(0L),
            trafficSamplesCsv = existingSubSnap?.getString("trafficSamplesCsv").orEmpty()
        )
        return ops to syncedSub
    }

    /** Pending customer requests to link a Google account to a subscriber. */
    fun observeLinkRequests(): Flow<List<LinkRequest>> {
        val firestore = currentDb() ?: return flowOf(emptyList())
        return firestore.collection("link_requests").snapshots()
            .map { query ->
                query.documents.map { doc ->
                    LinkRequest(
                        userId = doc.id,
                        email = doc.getString("email").orEmpty(),
                        subscriberKey = doc.getString("subscriberKey").orEmpty(),
                        claimToken = doc.getString("claimToken").orEmpty()
                    )
                }
            }
            .catch { emit(emptyList()) }
    }

    suspend fun adminApproveLinkRequest(request: LinkRequest): Result<Unit> = runCatching {
        val user = currentAuth()?.currentUser
        check(user != null && verifyAdminStatus(user)) { "Admin sign-in required." }
        val firestore = requireDb()
        val requestRef = firestore.collection("link_requests").document(request.userId)
        val subRef = firestore.collection("subscribers").document(request.subscriberKey)
        val claimRef = firestore.collection("subscriber_claims").document(request.claimToken)
        firestore.runTransaction { tx ->
            val pending = tx.get(requestRef)
            val sub = tx.get(subRef)
            val claim = tx.get(claimRef)
            check(pending.getString("claimToken") == request.claimToken) { "Request changed. Review it again." }
            check(sub.exists() && claim.exists() && claim.getString("subscriberKey") == request.subscriberKey) {
                "Subscriber record not found. Sync again."
            }
            val linked = sub.getString("linkedUserId").orEmpty()
            check(linked.isBlank() || linked == request.userId) {
                "Already linked to another account. Reset the link first."
            }
            val change = mapOf(
                "linkedUserId" to request.userId,
                "syncedByAdminUid" to user.uid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            tx.update(claimRef, change)
            tx.update(subRef, change)
            tx.delete(requestRef)
            null
        }.await()
        Unit
    }

    suspend fun adminRejectLinkRequest(request: LinkRequest): Result<Unit> = runCatching {
        val user = currentAuth()?.currentUser
        check(user != null && verifyAdminStatus(user)) { "Admin sign-in required." }
        requireDb().collection("link_requests").document(request.userId).delete().await()
        Unit
    }

    suspend fun adminUnlinkSubscriberDevice(subscriber: SyncedSubscriber): Result<Unit> = runCatching {
        val currentUser = currentAuth()?.currentUser
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriber.subscriberKey.ifBlank { subscriber.subscriberId })
        require(cleanKey.length >= 2) { "Invalid subscriber key." }

        val firestore = currentDb()
        if (firestore != null && currentUser != null && verifyAdminStatus(currentUser)) {
            val subRef = firestore.collection("subscribers").document(cleanKey)
            val snap = subRef.get().await()
            val batch = firestore.batch()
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
                    val claimRef = firestore.collection("subscriber_claims").document(claimToken)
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

    suspend fun adminDeleteSingleSubscriber(subscriberKey: String): Result<Unit> = runCatching {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        require(cleanKey.length >= 2) { "Invalid subscriber key." }
        val currentUser = currentAuth()?.currentUser
        val firestore = currentDb()
        if (firestore != null && currentUser != null && verifyAdminStatus(currentUser)) {
            val subRef = firestore.collection("subscribers").document(cleanKey)
            val subSnap = subRef.get().await()
            val pppoeUserRef = firestore.collection(PPPOE_USERS_COLLECTION).document(cleanKey)
            val pppoeSnap = runCatching { pppoeUserRef.get().await() }.getOrNull()

            val batch = firestore.batch()
            var opsCount = 0
            if (subSnap.exists()) {
                val claimToken = subSnap.getString("claimToken").orEmpty()
                if (claimToken.matches(CLAIM_TOKEN_REGEX)) {
                    batch.delete(firestore.collection("subscriber_claims").document(claimToken))
                    opsCount++
                }
                batch.delete(subRef)
                opsCount++
            }
            if (pppoeSnap != null && pppoeSnap.exists()) {
                batch.delete(pppoeUserRef)
                opsCount++
            }
            if (opsCount > 0) {
                batch.commit().await()
            }
        }
        localStore?.removeLocalSubscriber(cleanKey)
        Unit
    }

    suspend fun adminDeleteAllSubscribers(): Result<Int> = runCatching {
        val currentUser = currentAuth()?.currentUser
        var cloudDeletedCount = 0
        val firestore = currentDb()
        if (firestore != null && currentUser != null && verifyAdminStatus(currentUser)) {
            val existingSubs = fetchExistingDocsById("subscribers")
            val existingClaims = fetchExistingDocsById("subscriber_claims")
            val existingPppoeUsers = fetchExistingDocsById(PPPOE_USERS_COLLECTION)

            val ops = mutableListOf<(com.google.firebase.firestore.WriteBatch) -> Unit>()
            existingSubs.values.forEach { doc ->
                ops += { batch -> batch.delete(doc.reference) }
            }
            existingClaims.values.forEach { doc ->
                ops += { batch -> batch.delete(doc.reference) }
            }
            existingPppoeUsers.values.forEach { doc ->
                ops += { batch -> batch.delete(doc.reference) }
            }
            cloudDeletedCount = existingSubs.size.coerceAtLeast(existingPppoeUsers.size)
            commitOperationsInBatches(ops)
        }
        val localCount = localStore?.getLocalSubscribersSnapshot()?.size ?: 0
        localStore?.clearCachedSubscribersAndProfiles()
        appContext?.let { FirestoreCacheManager.clearLocalPersistenceCache(it) }
        maxOf(cloudDeletedCount, localCount)
    }

    suspend fun adminMarkSubscriberPaid(subscriber: SyncedSubscriber): Result<Unit> = runCatching {
        val updatedLocal = localStore?.markLocalSubscriberPaid(subscriber.subscriberKey)
        val currentUser = currentAuth()?.currentUser
        val firestore = currentDb()
        if (firestore != null && currentUser != null && verifyAdminStatus(currentUser)) {
            val subRef = firestore.collection("subscribers").document(subscriber.subscriberKey)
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
                val configuredPassword = MainPanelDomBridge.defaultPppoePortalPassword()
                if (configuredPassword.length in 4..64) {
                    upsertSyncedSubscriber(
                        subscriberId = updatedLocal.subscriberId,
                        pppoePassword = configuredPassword,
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
                    ).getOrThrow()
                } else {
                    throw IllegalStateException(
                        "Subscriber is not provisioned in cloud yet. Set a per-subscriber portal password before syncing."
                    )
                }
            }
        }
        Unit
    }

    suspend fun adminUpdateSubscriberStatus(
        subscriber: SyncedSubscriber,
        newStatus: ConnectionStatus
    ): Result<Unit> = runCatching {
        localStore?.updateLocalSubscriberStatus(subscriber.subscriberKey, newStatus)
        val currentUser = currentAuth()?.currentUser
        val firestore = currentDb()
        if (firestore != null && currentUser != null && verifyAdminStatus(currentUser)) {
            val subRef = firestore.collection("subscribers").document(subscriber.subscriberKey)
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

        val currentUser = currentAuth()?.currentUser
        if (currentDb() != null && currentUser != null && verifyAdminStatus(currentUser)) {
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
            require(payment.userId.isNotBlank() && payment.id.isNotBlank()) { "Invalid payment reference." }

            if (payment.userId.startsWith("pppoe_")) {
                localStore?.adminVerifyLocalPayment(payment)
                val adminUid = currentAuth()?.currentUser?.uid
                val firestore = currentDb()
                val subKey = MainPanelDomBridge.normalizeSubscriberKey(payment.subscriberId)
                val subRef = if (firestore != null && adminUid != null && subKey.length >= 2) {
                    firestore.collection("subscribers").document(subKey)
                } else null
                val subSnap = subRef?.get()?.await()
                if (subRef != null && subSnap != null && subSnap.exists() && adminUid != null) {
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

            val adminUid = requireAdminUid()
            val firestore = requireDb()
            val paymentRef = firestore.collection("users").document(payment.userId)
                .collection("payments").document(payment.id)
            val profileRef = firestore.collection("users").document(payment.userId)
                .collection("billing_profile").document(CustomerPortalRepository.PROFILE_DOC_ID)

            val profileSnap = profileRef.get().await()
            val linkedKey = profileSnap.getString("linkedSubscriberKey")
                ?.takeIf { it.isNotBlank() }
                ?: MainPanelDomBridge.normalizeSubscriberKey(payment.subscriberId)
            val subRef = if (linkedKey.length >= 2) firestore.collection("subscribers").document(linkedKey) else null
            val subSnap = subRef?.get()?.await()

            val batch = firestore.batch()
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
                val curDue = (profileSnap.get("dueAmountBdt") as? Number)?.toLong() ?: 0L
                val newDue = (curDue - payment.amountBdt).coerceAtLeast(0L)
                val newStatus = if (newDue == 0L) ConnectionStatus.ACTIVE.name
                else profileSnap.getString("connectionStatus")?.takeIf {
                    it == ConnectionStatus.ACTIVE.name || it == ConnectionStatus.DUE.name ||
                        it == ConnectionStatus.SUSPENDED.name || it == ConnectionStatus.EXPIRED.name ||
                        it == ConnectionStatus.UNKNOWN.name
                } ?: ConnectionStatus.DUE.name
                val curCycle = profileSnap.getString("billingCycle").orEmpty().trim()
                val curName = profileSnap.getString("customerName").orEmpty().trim()
                val curPkg = profileSnap.getString("packageName").orEmpty().trim()
                val curLinked = profileSnap.getString("linkedSubscriberKey").orEmpty().trim()
                val curMonthly = (profileSnap.get("monthlyFeeBdt") as? Number)?.toLong()?.coerceIn(0L, 1_000_000L) ?: 0L
                val profileUpdates = mutableMapOf<String, Any>(
                    "dueAmountBdt" to newDue,
                    "connectionStatus" to newStatus,
                    "monthlyFeeBdt" to curMonthly,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (curName.length < 2) {
                    profileUpdates["customerName"] = subSnap?.getString("customerName")?.takeIf { it.length >= 2 }
                        ?: payment.subscriberId.trim().take(80).takeIf { it.length >= 2 }
                        ?: "Rocket Customer"
                }
                if (curPkg.length < 2) {
                    profileUpdates["packageName"] = subSnap?.getString("packageName")?.takeIf { it.length >= 2 }
                        ?: "Rocket Fiber Broadband"
                }
                if (curLinked.isBlank() && linkedKey.length >= 2) {
                    profileUpdates["linkedSubscriberKey"] = linkedKey
                }
                if (curCycle.isBlank() || (newDue == 0L && curCycle.contains("expired", ignoreCase = true))) {
                    profileUpdates["billingCycle"] = "Monthly • Due 10th"
                }
                batch.update(profileRef, profileUpdates)
            } else if (subSnap != null && subSnap.exists()) {
                val curSubDue = (subSnap.get("dueAmountBdt") as? Number)?.toLong() ?: 0L
                val newSubDue = (curSubDue - payment.amountBdt).coerceAtLeast(0L)
                val newSubStatus = if (newSubDue == 0L) ConnectionStatus.ACTIVE.name
                else subSnap.getString("connectionStatus")?.takeIf {
                    it == ConnectionStatus.ACTIVE.name || it == ConnectionStatus.DUE.name ||
                        it == ConnectionStatus.SUSPENDED.name || it == ConnectionStatus.EXPIRED.name ||
                        it == ConnectionStatus.UNKNOWN.name
                } ?: ConnectionStatus.DUE.name
                val subName = subSnap.getString("customerName")?.takeIf { it.length >= 2 }
                    ?: payment.subscriberId.trim().take(80).takeIf { it.length >= 2 }
                    ?: "Rocket Customer"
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
                        "monthlyFeeBdt" to ((subSnap.get("monthlyFeeBdt") as? Number)?.toLong() ?: 0L).coerceIn(0L, 1_000_000L),
                        "dueAmountBdt" to newSubDue,
                        "billingCycle" to resolvedCycle,
                        "connectionStatus" to newSubStatus,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            if (subRef != null && subSnap != null && subSnap.exists()) {
                val curSubDue = (subSnap.get("dueAmountBdt") as? Number)?.toLong() ?: 0L
                val newSubDue = (curSubDue - payment.amountBdt).coerceAtLeast(0L)
                val newSubStatus = if (newSubDue == 0L) ConnectionStatus.ACTIVE.name
                else subSnap.getString("connectionStatus")?.takeIf {
                    it == ConnectionStatus.ACTIVE.name || it == ConnectionStatus.DUE.name ||
                        it == ConnectionStatus.SUSPENDED.name || it == ConnectionStatus.EXPIRED.name ||
                        it == ConnectionStatus.UNKNOWN.name
                } ?: ConnectionStatus.DUE.name
                val curSubCycle = subSnap.getString("billingCycle").orEmpty().trim()
                val curSubName = subSnap.getString("customerName").orEmpty().trim()
                val curSubPkg = subSnap.getString("packageName").orEmpty().trim()
                val subUpdates = mutableMapOf<String, Any>(
                    "dueAmountBdt" to newSubDue,
                    "connectionStatus" to newSubStatus,
                    "syncedByAdminUid" to adminUid,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (curSubName.length < 2) {
                    subUpdates["customerName"] = payment.subscriberId.trim().take(80).takeIf { it.length >= 2 } ?: "Rocket Customer"
                }
                if (curSubPkg.length < 2) {
                    subUpdates["packageName"] = "Rocket Fiber Broadband"
                }
                if (curSubCycle.isBlank() || (newSubDue == 0L && curSubCycle.contains("expired", ignoreCase = true))) {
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
            require(payment.userId.isNotBlank() && payment.id.isNotBlank()) { "Invalid payment reference." }
            val cleanReason = reason.trim().ifBlank { "TxnID did not match merchant statement." }.take(200)

            if (payment.userId.startsWith("pppoe_")) {
                localStore?.adminRejectLocalPayment(payment, cleanReason)
                return Result.success(Unit)
            }

            requireAdminUid()
            requireDb().collection("users").document(payment.userId)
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
            require(complaint.userId.isNotBlank() && complaint.id.isNotBlank()) { "Invalid complaint reference." }

            if (complaint.userId.startsWith("pppoe_")) {
                return localStore?.updateComplaintStatus(complaint.userId, complaint.id, newStatus)
                    ?: Result.failure(IllegalStateException("Local bridge unavailable."))
            }

            requireAdminUid()
            requireDb().collection("users").document(complaint.userId)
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

    data class AtomicPppoeUsersBatchOutcome(
        val clearedCount: Int = 0,
        val writtenCount: Int = 0,
        val totalOperations: Int = 0,
        val usedSingleAtomicBatch: Boolean = false,
        val syncBatchId: String = "",
        val needsAdminAuth: Boolean = false,
        val errorMessage: String? = null
    )

    suspend fun replacePppoeUsersCollectionAtomically(
        rows: List<ExtractedMainPanelSubscriber>,
        syncBatchId: String = java.util.UUID.randomUUID().toString()
    ): AtomicPppoeUsersBatchOutcome {
        val currentUser = currentAuth()?.currentUser
        if (currentUser == null || !verifyAdminStatus(currentUser)) {
            return AtomicPppoeUsersBatchOutcome(
                needsAdminAuth = true,
                errorMessage = "Admin Google sign-in required before syncing $PPPOE_USERS_COLLECTION."
            )
        }

        val validByKey = linkedMapOf<String, ExtractedMainPanelSubscriber>()
        for (row in rows) {
            if (MainPanelDomBridge.isJunkSubscriberIdentifier(row.subscriberId)) continue
            val trimmedId = row.subscriberId.trim().take(40)
            val key = MainPanelDomBridge.normalizeSubscriberKey(trimmedId)
            if (trimmedId.length >= 2 && key.length in 2..40 && !validByKey.containsKey(key)) {
                validByKey[key] = row
            }
        }
        if (validByKey.isEmpty()) {
            return AtomicPppoeUsersBatchOutcome(
                errorMessage = "Retrieved PPPoE user list was empty; existing $PPPOE_USERS_COLLECTION collection preserved."
            )
        }

        val safeBatchId = syncBatchId.trim()
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(64)
            .ifBlank { "batch_${System.currentTimeMillis()}" }

        return try {
            val firestore = requireDb()
            val colRef = firestore.collection(PPPOE_USERS_COLLECTION)
            val existingDocs = fetchExistingDocsById(PPPOE_USERS_COLLECTION)

            val ops = mutableListOf<(com.google.firebase.firestore.WriteBatch) -> Unit>()
            val staleDocs = existingDocs.values.filter { it.id !in validByKey.keys }
            staleDocs.forEach { staleDoc ->
                val staleRef = colRef.document(staleDoc.id)
                ops += { batch -> batch.delete(staleRef) }
            }

            validByKey.forEach { (key, row) ->
                val trimmedSubId = row.subscriberId.trim().take(40).takeIf { it.length >= 2 } ?: key
                val safeName = row.customerName.trim().take(80).takeIf { it.length >= 2 } ?: trimmedSubId
                val safePhone = row.phoneNumber.trim().take(20)
                val safePkg = row.packageName.trim().take(60).takeIf { it.length >= 2 } ?: "Rocket Fiber Broadband"
                val safeCycle = row.billingCycle.trim().take(40).ifBlank { "Monthly • Due 10th" }
                val safeMonthly = row.monthlyFeeBdt.coerceIn(0L, 1_000_000L)
                val safeDue = row.dueAmountBdt.coerceIn(0L, 1_000_000L)
                val safeStatus = row.connectionStatus.name

                val existingSnap = existingDocs[key]
                val docRef = colRef.document(key)
                val existingCreatedAt = existingSnap?.getTimestamp("createdAt")

                if (existingSnap == null || !existingSnap.exists() || existingCreatedAt != null) {
                    val payload = mapOf<String, Any>(
                        "subscriberKey" to key,
                        "subscriberId" to trimmedSubId,
                        "customerName" to safeName,
                        "phoneNumber" to safePhone,
                        "packageName" to safePkg,
                        "monthlyFeeBdt" to safeMonthly,
                        "dueAmountBdt" to safeDue,
                        "billingCycle" to safeCycle,
                        "connectionStatus" to safeStatus,
                        "remainingDaysText" to (row.remainingDaysText.ifBlank { existingSnap?.getString("remainingDaysText").orEmpty() }).take(40),
                        "remainingDaysCount" to ((row.remainingDaysCount ?: existingSnap?.getLong("remainingDaysCount")?.toInt()) ?: 0),
                        "rawPanelStatus" to row.rawPanelStatus.trim().take(40),
                        "zoneArea" to row.zoneArea.trim().take(60),
                        "subZoneBox" to row.subZoneBox.trim().take(60),
                        "connectionType" to row.connectionType.trim().take(30),
                        "ipAddress" to row.ipAddress.trim().take(64),
                        "macAddress" to row.macAddress.trim().take(32),
                        "syncedByAdminUid" to currentUser.uid,
                        "syncBatchId" to safeBatchId,
                        "createdAt" to (existingCreatedAt ?: FieldValue.serverTimestamp()),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    ops += { batch -> batch.set(docRef, payload) }
                } else {
                    val updates = mapOf<String, Any>(
                        "subscriberId" to trimmedSubId,
                        "customerName" to safeName,
                        "phoneNumber" to safePhone,
                        "packageName" to safePkg,
                        "monthlyFeeBdt" to safeMonthly,
                        "dueAmountBdt" to safeDue,
                        "billingCycle" to safeCycle,
                        "connectionStatus" to safeStatus,
                        "remainingDaysText" to (row.remainingDaysText.ifBlank { existingSnap?.getString("remainingDaysText").orEmpty() }).take(40),
                        "remainingDaysCount" to ((row.remainingDaysCount ?: existingSnap?.getLong("remainingDaysCount")?.toInt()) ?: 0),
                        "rawPanelStatus" to row.rawPanelStatus.trim().take(40),
                        "zoneArea" to row.zoneArea.trim().take(60),
                        "subZoneBox" to row.subZoneBox.trim().take(60),
                        "connectionType" to row.connectionType.trim().take(30),
                        "ipAddress" to row.ipAddress.trim().take(64),
                        "macAddress" to row.macAddress.trim().take(32),
                        "syncedByAdminUid" to currentUser.uid,
                        "syncBatchId" to safeBatchId,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    ops += { batch -> batch.update(docRef, updates) }
                }
            }

            val singleAtomicBatch = ops.size <= FIRESTORE_MAX_BATCH_OPS
            if (singleAtomicBatch) {
                val batch = firestore.batch()
                ops.forEach { applyOp -> applyOp(batch) }
                batch.commit().await()
            } else {
                commitOperationsInBatches(ops)
            }

            AtomicPppoeUsersBatchOutcome(
                clearedCount = staleDocs.size,
                writtenCount = validByKey.size,
                totalOperations = ops.size,
                usedSingleAtomicBatch = singleAtomicBatch,
                syncBatchId = safeBatchId
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, PPPOE_USERS_COLLECTION)
            val firestoreError = generateSequence<Throwable>(e) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                AtomicPppoeUsersBatchOutcome(needsAdminAuth = true, errorMessage = firestoreError.message)
            } else {
                AtomicPppoeUsersBatchOutcome(errorMessage = e.message ?: "Failed to atomically update $PPPOE_USERS_COLLECTION.")
            }
        }
    }

    suspend fun replaceSubscribersWithRetrieved(
        rows: List<ExtractedMainPanelSubscriber>,
        preservedByKey: Map<String, SyncedSubscriber> = emptyMap(),
        ispName: String = "",
        bkashNumber: String = "",
        nagadNumber: String = "",
        rocketNumber: String = "",
        fallbackPortalPassword: String = "",
        includeAtomicPppoeUsers: Boolean = true
    ): CloudAutoSyncOutcome {
        val authoritativeSnapshot = AutoSyncSnapshot(
            ispName = ispName,
            bkashNumber = bkashNumber,
            nagadNumber = nagadNumber,
            rocketNumber = rocketNumber,
            subscribers = rows.map { row ->
                val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                val preserved = preservedByKey[key]
                if (row.pppoePassword.length in 4..64) {
                    row
                } else {
                    val safePass = fallbackPortalPassword.trim().takeIf { it.length in 4..64 } ?: ""
                    if (preserved != null && preserved.claimToken.matches(CLAIM_TOKEN_REGEX)) {
                        row
                    } else {
                        row.copy(pppoePassword = safePass)
                    }
                }
            },
            isAuthoritativeClientList = true
        )
        val cloudOutcome = syncAutoCapturedSnapshotToCloud(
            snapshot = authoritativeSnapshot,
            fallbackPortalPassword = fallbackPortalPassword
        )
        if (includeAtomicPppoeUsers && !cloudOutcome.needsAdminAuth && rows.isNotEmpty()) {
            val atomicOutcome = replacePppoeUsersCollectionAtomically(rows = rows)
            if (atomicOutcome.errorMessage != null && cloudOutcome.errorMessage == null) {
                return cloudOutcome.copy(errorMessage = atomicOutcome.errorMessage)
            }
        }
        return cloudOutcome
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSupportChatThreads(): Flow<List<SupportChatThread>> =
        FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(emptyList())
                    return@flow
                }
                val colRef = firestore.collection("support_chats")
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
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSupportChatMessages(subscriberKey: String): Flow<List<SupportChatMessage>> =
        FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
                val firestore = currentDb()
                if (cleanKey.length < 2 || firestore == null) {
                    emit(emptyList())
                    return@flow
                }
                val colRef = firestore.collection("support_chats").document(cleanKey).collection("messages")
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
            val firestore = requireDb()
            val trimmedText = text.trim()
            require(cleanKey.length in 2..40) { "Invalid subscriber key for chat." }
            require(trimmedText.length in 1..1000) { "Message must be 1–1000 characters." }

            val threadRef = firestore.collection("support_chats").document(cleanKey)
            val threadSnap = threadRef.get().await()
            val msgRef = threadRef.collection("messages").document()
            val safeSubId = subscriber.subscriberId.trim().take(40).ifBlank { cleanKey }
            val safeName = subscriber.customerName.trim().take(80).takeIf { it.length >= 2 } ?: safeSubId
            val linkedUid = subscriber.linkedUserId.trim().ifBlank {
                threadSnap.getString("linkedUserId").orEmpty()
            }.take(128)
            val preview = trimmedText.take(300)

            val batch = firestore.batch()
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
            val threadRef = requireDb().collection("support_chats").document(cleanKey)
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

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeAllScreenShareSessions(): Flow<List<ScreenShareSession>> =
        FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(emptyList())
                    return@flow
                }
                val colRef = firestore.collection("screen_share_sessions")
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
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeScreenShareSession(subscriberKey: String): Flow<ScreenShareSession?> =
        FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
                val firestore = currentDb()
                if (cleanKey.length < 2 || firestore == null) {
                    emit(null)
                    return@flow
                }
                val docRef = firestore.collection("screen_share_sessions").document(cleanKey)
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
            val docRef = requireDb().collection("screen_share_sessions").document(cleanKey)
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
            val docRef = requireDb().collection("screen_share_sessions").document(cleanKey)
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

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeAppReleases(): Flow<List<AppReleaseInfo>> =
        FirestoreCacheManager.cacheEpoch.flatMapLatest {
            InAppUpdateManager.observeAllReleases(currentDb())
        }

    suspend fun publishChunkedApkRelease(
        appId: String,
        appName: String,
        packageName: String,
        versionCode: Int,
        versionName: String,
        releaseNotes: String,
        isMandatory: Boolean,
        apkFile: File,
        apkSha256: String,
        onProgress: (ApkUploadProgress) -> Unit
    ): Result<AppReleaseInfo> = withContext(Dispatchers.IO) {
        val path = "${AppUpdateConstants.APP_RELEASES_COLLECTION}/$appId"
        try {
            val adminUid = requireAdminUid()
            val activeUser = currentAuth()?.currentUser
            val isVerifiedAdmin = verifyAdminStatus(activeUser)
            require(isVerifiedAdmin) {
                "Signed-in Google account (${activeUser?.email ?: adminUid}) is not authorized as ISP Admin."
            }
            require(appId == AppUpdateConstants.APP_ID_MANAGER || appId == AppUpdateConstants.APP_ID_CARE) {
                "Unsupported app release ID."
            }
            require(versionCode in 1..1_000_000) { "Version code must be between 1 and 1,000,000." }
            require(versionName.trim().isNotEmpty()) { "Version name is required." }
            require(apkFile.exists() && apkFile.length() in 1024L..AppUpdateConstants.MAX_APK_BYTES) {
                "Selected APK file is missing or exceeds 100 MB limit."
            }

            val totalBytes = apkFile.length()
            val chunkSize = AppUpdateConstants.CHUNK_RAW_BYTES
            val totalChunks = ((totalBytes + chunkSize - 1L) / chunkSize).toInt()
            require(totalChunks in 1..500) { "APK chunk count ($totalChunks) exceeds allowed limit (500)." }

            val cleanName = appName.trim().take(60).ifBlank {
                if (appId == AppUpdateConstants.APP_ID_CARE) "Rocket Care" else "Rocket ISP Manager"
            }
            val cleanPkg = packageName.trim().take(80).ifBlank {
                if (appId == AppUpdateConstants.APP_ID_CARE) "com.rocketisp.customer" else "com.rocketisp.manager"
            }
            val cleanVersionName = versionName.trim().take(32)
            val cleanNotes = releaseNotes.trim().take(2000)
            val cleanSha = apkSha256.trim().lowercase()

            onProgress(
                ApkUploadProgress(
                    currentChunk = 0,
                    totalChunks = totalChunks,
                    stageLabel = "Checking Cloud server (${totalChunks} parts, ${InAppUpdateManager.formatBytes(totalBytes)})…"
                )
            )

            val bundleId = "b_v${versionCode}_${System.currentTimeMillis()}"
            val firestore = requireDb()
            val releaseRef = firestore.collection(AppUpdateConstants.APP_RELEASES_COLLECTION).document(appId)
            val existingSnap = withTimeout(20_000L) {
                runCatching { releaseRef.get(Source.SERVER).await() }
                    .getOrElse { releaseRef.get().await() }
            }
            val previousBundleId = existingSnap.getString("packageBundleId").orEmpty()

            val chunksCol = releaseRef.collection("packages").document(bundleId).collection("chunks")
            val nextChunkIdx = AtomicInteger(0)
            val completedChunks = AtomicInteger(0)
            val uploadedBytes = AtomicLong(0L)
            val fileReadLock = Any()

            onProgress(
                ApkUploadProgress(
                    currentChunk = 0,
                    totalChunks = totalChunks,
                    stageLabel = "Uploading part 1 of $totalChunks (0 B / ${InAppUpdateManager.formatBytes(totalBytes)})…"
                )
            )

            RandomAccessFile(apkFile, "r").use { raf ->
                val workerCount = minOf(3, totalChunks)
                coroutineScope {
                    repeat(workerCount) {
                        launch {
                            val localBuffer = ByteArray(chunkSize)
                            while (true) {
                                val index = nextChunkIdx.getAndIncrement()
                                if (index >= totalChunks) break

                                val offset = index.toLong() * chunkSize.toLong()
                                val expectedLen = minOf(chunkSize.toLong(), totalBytes - offset).toInt()
                                var readTotal = 0
                                synchronized(fileReadLock) {
                                    raf.seek(offset)
                                    while (readTotal < expectedLen) {
                                        val r = raf.read(localBuffer, readTotal, expectedLen - readTotal)
                                        if (r == -1) break
                                        readTotal += r
                                    }
                                }
                                if (readTotal <= 0) {
                                    throw IllegalStateException("Unexpected EOF while reading APK part ${index + 1}/$totalChunks.")
                                }

                                val encoded = Base64.encodeToString(localBuffer, 0, readTotal, Base64.NO_WRAP)
                                val docId = InAppUpdateManager.formatChunkDocId(index)
                                val payload = mapOf<String, Any>(
                                    "appId" to appId,
                                    "packageBundleId" to bundleId,
                                    "chunkIndex" to index,
                                    "dataBase64" to encoded,
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )

                                uploadChunkWithRetry(chunksCol.document(docId), payload, index, totalChunks)

                                val done = completedChunks.incrementAndGet()
                                val doneBytes = uploadedBytes.addAndGet(readTotal.toLong()).coerceAtMost(totalBytes)
                                onProgress(
                                    ApkUploadProgress(
                                        currentChunk = done,
                                        totalChunks = totalChunks,
                                        stageLabel = "Uploading part $done/$totalChunks (${InAppUpdateManager.formatBytes(doneBytes)} / ${InAppUpdateManager.formatBytes(totalBytes)})"
                                    )
                                )
                            }
                        }
                    }
                }
            }

            onProgress(
                ApkUploadProgress(
                    currentChunk = totalChunks,
                    totalChunks = totalChunks,
                    stageLabel = "Publishing cloud release notice to installed apps…"
                )
            )

            val latestServerSnap = runCatching {
                withTimeout(15_000L) { releaseRef.get(Source.SERVER).await() }
            }.getOrDefault(existingSnap)

            val updatePayload = mapOf(
                "appName" to cleanName,
                "packageName" to cleanPkg,
                "versionCode" to versionCode,
                "versionName" to cleanVersionName,
                "releaseNotes" to cleanNotes,
                "deliveryMode" to AppUpdateConstants.DELIVERY_MODE_FIRESTORE_CHUNKS,
                "packageBundleId" to bundleId,
                "chunkCount" to totalChunks,
                "apkSizeBytes" to totalBytes,
                "apkSha256" to cleanSha,
                "apkDownloadUrl" to "",
                "isMandatory" to isMandatory,
                "publishedByUid" to adminUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )

            if (!latestServerSnap.exists()) {
                val createPayload = updatePayload + mapOf(
                    "appId" to appId,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                try {
                    withTimeout(25_000L) { releaseRef.set(createPayload).await() }
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.ALREADY_EXISTS ||
                        e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) {
                        withTimeout(25_000L) { releaseRef.update(updatePayload).await() }
                    } else {
                        throw e
                    }
                }
            } else {
                withTimeout(25_000L) { releaseRef.update(updatePayload).await() }
            }

            if (previousBundleId.isNotBlank() && previousBundleId != bundleId) {
                runCatching { deleteBundleChunksBestEffort(releaseRef, previousBundleId) }
            }

            Result.success(
                AppReleaseInfo(
                    appId = appId,
                    appName = cleanName,
                    packageName = cleanPkg,
                    versionCode = versionCode,
                    versionName = cleanVersionName,
                    releaseNotes = cleanNotes,
                    deliveryMode = AppUpdateConstants.DELIVERY_MODE_FIRESTORE_CHUNKS,
                    packageBundleId = bundleId,
                    chunkCount = totalChunks,
                    apkSizeBytes = totalBytes,
                    apkSha256 = cleanSha,
                    apkDownloadUrl = "",
                    isMandatory = isMandatory,
                    publishedByUid = adminUid
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private suspend fun uploadChunkWithRetry(
        docRef: com.google.firebase.firestore.DocumentReference,
        payload: Map<String, Any>,
        index: Int,
        totalChunks: Int
    ) {
        var attempt = 0
        var lastError: Exception? = null
        while (attempt < 3) {
            try {
                withTimeout(75_000L) {
                    docRef.set(payload).await()
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                val fsCode = (e as? FirebaseFirestoreException)?.code
                val isRetryable = fsCode == null ||
                    fsCode == FirebaseFirestoreException.Code.UNAVAILABLE ||
                    fsCode == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ||
                    fsCode == FirebaseFirestoreException.Code.ABORTED ||
                    fsCode == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ||
                    fsCode == FirebaseFirestoreException.Code.INTERNAL ||
                    fsCode == FirebaseFirestoreException.Code.UNKNOWN
                if (!isRetryable || attempt >= 2) break
                attempt += 1
                delay(1200L * attempt)
            }
        }
        val detail = lastError?.message ?: "network error"
        throw IllegalStateException("Upload failed on part ${index + 1}/$totalChunks: $detail", lastError)
    }

    private suspend fun deleteBundleChunksBestEffort(
        releaseRef: com.google.firebase.firestore.DocumentReference,
        bundleId: String
    ) {
        val oldChunks = releaseRef.collection("packages").document(bundleId).collection("chunks").get().await()
        if (oldChunks.isEmpty) return
        oldChunks.documents.chunked(200).forEach { group ->
            val batch = releaseRef.firestore.batch()
            group.forEach { doc -> batch.delete(doc.reference) }
            batch.commit().await()
        }
    }

    suspend fun publishDirectHttpsRelease(
        appId: String,
        appName: String,
        packageName: String,
        versionCode: Int,
        versionName: String,
        releaseNotes: String,
        apkDownloadUrl: String,
        apkSizeBytes: Long,
        apkSha256: String,
        isMandatory: Boolean,
        packageBundleId: String = ""
    ): Result<AppReleaseInfo> = withContext(Dispatchers.IO) {
        val path = "${AppUpdateConstants.APP_RELEASES_COLLECTION}/$appId"
        try {
            val adminUid = requireAdminUid()
            val activeUser = currentAuth()?.currentUser
            require(verifyAdminStatus(activeUser)) {
                "Signed-in Google account (${activeUser?.email ?: adminUid}) is not authorized as ISP Admin."
            }
            require(appId == AppUpdateConstants.APP_ID_MANAGER || appId == AppUpdateConstants.APP_ID_CARE) {
                "Unsupported app release ID."
            }
            val cleanUrl = apkDownloadUrl.trim().take(512)
            require(cleanUrl.startsWith("https://", ignoreCase = true) && cleanUrl.length >= 10) {
                "Enter a direct HTTPS .apk link (e.g., https://.../app.apk)."
            }
            require(versionCode in 1..1_000_000) { "Version code must be between 1 and 1,000,000." }
            val cleanVersionName = versionName.trim().take(32)
            require(cleanVersionName.isNotEmpty()) { "Version name is required." }

            val cleanName = appName.trim().take(60).ifBlank {
                if (appId == AppUpdateConstants.APP_ID_CARE) "Rocket Care" else "Rocket ISP Manager"
            }
            val cleanPkg = packageName.trim().take(80).ifBlank {
                if (appId == AppUpdateConstants.APP_ID_CARE) "com.rocketisp.customer" else "com.rocketisp.manager"
            }
            val cleanNotes = releaseNotes.trim().take(2000)
            val cleanSha = apkSha256.trim().lowercase()
            require(cleanSha.isEmpty() || (cleanSha.length == 64 && cleanSha.matches(Regex("^[a-f0-9]{64}$")))) {
                "SHA-256 must be blank or 64 lowercase hex characters."
            }
            val cleanBundleId = packageBundleId.trim().take(64)

            val releaseRef = requireDb().collection(AppUpdateConstants.APP_RELEASES_COLLECTION).document(appId)
            val existingSnap = withTimeout(20_000L) {
                runCatching { releaseRef.get(Source.SERVER).await() }
                    .getOrElse { releaseRef.get().await() }
            }
            val updatePayload = mapOf(
                "appName" to cleanName,
                "packageName" to cleanPkg,
                "versionCode" to versionCode,
                "versionName" to cleanVersionName,
                "releaseNotes" to cleanNotes,
                "deliveryMode" to AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS,
                "packageBundleId" to cleanBundleId,
                "chunkCount" to 0,
                "apkSizeBytes" to apkSizeBytes.coerceIn(0L, AppUpdateConstants.MAX_APK_BYTES),
                "apkSha256" to cleanSha,
                "apkDownloadUrl" to cleanUrl,
                "isMandatory" to isMandatory,
                "publishedByUid" to adminUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!existingSnap.exists()) {
                val createPayload = updatePayload + mapOf(
                    "appId" to appId,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                releaseRef.set(createPayload).await()
            } else {
                releaseRef.update(updatePayload).await()
            }

            Result.success(
                AppReleaseInfo(
                    appId = appId,
                    appName = cleanName,
                    packageName = cleanPkg,
                    versionCode = versionCode,
                    versionName = cleanVersionName,
                    releaseNotes = cleanNotes,
                    deliveryMode = AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS,
                    packageBundleId = cleanBundleId,
                    chunkCount = 0,
                    apkSizeBytes = apkSizeBytes,
                    apkSha256 = cleanSha,
                    apkDownloadUrl = cleanUrl,
                    isMandatory = isMandatory,
                    publishedByUid = adminUid
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteAppRelease(appId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val path = "${AppUpdateConstants.APP_RELEASES_COLLECTION}/$appId"
        try {
            requireAdminUid()
            val releaseRef = requireDb().collection(AppUpdateConstants.APP_RELEASES_COLLECTION).document(appId)
            val snap = runCatching { releaseRef.get(Source.SERVER).await() }.getOrNull()
            val bundleId = snap?.getString("packageBundleId").orEmpty()
            releaseRef.delete().await()
            if (bundleId.isNotBlank()) {
                runCatching { deleteBundleChunksBestEffort(releaseRef, bundleId) }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeNotices(): Flow<List<IspNotice>> =
        FirestoreCacheManager.cacheEpoch.flatMapLatest {
            flow {
                val firestore = currentDb()
                if (firestore == null) {
                    emit(emptyList())
                    return@flow
                }
                val colRef = firestore.collection(NOTICES_COLLECTION)
                emitAll(
                    colRef.snapshots()
                        .map { snapshot ->
                            snapshot.toObjects(
                                IspNotice::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                            ).sortedWith(
                                compareByDescending<IspNotice> { it.active }
                                    .thenByDescending { it.updatedAtMs }
                                    .thenByDescending { it.publishedAtMs }
                            )
                        }
                        .catch { error ->
                            unwrapFirestoreFlowError(error, OperationType.LIST, colRef.path)
                        }
                )
            }
        }

    suspend fun saveNotice(
        existingNotice: IspNotice? = null,
        title: String,
        description: String,
        publishedDateLabel: String,
        active: Boolean,
        bumpPushSequence: Boolean = true
    ): Result<IspNotice> = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        val noticeId = existingNotice?.id?.trim()?.takeIf { it.length >= 2 }
            ?: "notice_${nowMs}_${java.util.UUID.randomUUID().toString().take(6)}"
        val path = "$NOTICES_COLLECTION/$noticeId"
        try {
            val adminUid = requireAdminUid()
            val activeUser = currentAuth()?.currentUser
            require(verifyAdminStatus(activeUser)) {
                "Signed-in Google account (${activeUser?.email ?: adminUid}) is not authorized as ISP Admin."
            }
            val cleanTitle = title.trim().take(IspNotice.MAX_TITLE_LEN)
            val cleanDesc = description.trim().take(IspNotice.MAX_DESC_LEN)
            val cleanDateLabel = publishedDateLabel.trim()
                .ifBlank { IspNotice.formatTodayLabel(nowMs) }
                .take(IspNotice.MAX_DATE_LABEL_LEN)
            val validationError = IspNotice.validateInput(cleanTitle, cleanDesc, cleanDateLabel)
            require(validationError == null) { validationError ?: "Invalid notice input." }

            val docRef = requireDb().collection(NOTICES_COLLECTION).document(noticeId)
            val serverSnap = if (existingNotice != null) {
                runCatching { docRef.get(Source.SERVER).await() }.getOrElse { docRef.get().await() }
            } else {
                null
            }
            val isUpdate = serverSnap != null && serverSnap.exists()
            val currentSeq = (serverSnap?.getLong("pushSequence") ?: existingNotice?.pushSequence ?: 0L)
                .coerceIn(0L, 999_999L)
            val nextPushSeq = when {
                !isUpdate -> if (active) 1L else 0L
                bumpPushSequence && active -> (currentSeq + 1L).coerceAtMost(1_000_000L)
                active && currentSeq == 0L -> 1L
                else -> currentSeq
            }
            val publishedAtMs = existingNotice?.publishedAtMs?.takeIf { it > 0L } ?: nowMs

            if (!isUpdate) {
                val payload = mapOf(
                    "title" to cleanTitle,
                    "description" to cleanDesc,
                    "publishedDateLabel" to cleanDateLabel,
                    "publishedAtMs" to publishedAtMs,
                    "updatedAtMs" to nowMs,
                    "active" to active,
                    "pushSequence" to nextPushSeq,
                    "createdByUid" to adminUid,
                    "updatedByUid" to adminUid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else {
                val payload = mapOf(
                    "title" to cleanTitle,
                    "description" to cleanDesc,
                    "publishedDateLabel" to cleanDateLabel,
                    "publishedAtMs" to publishedAtMs,
                    "updatedAtMs" to nowMs,
                    "active" to active,
                    "pushSequence" to nextPushSeq,
                    "updatedByUid" to adminUid,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(payload).await()
            }

            Result.success(
                IspNotice(
                    id = noticeId,
                    title = cleanTitle,
                    description = cleanDesc,
                    publishedDateLabel = cleanDateLabel,
                    publishedAtMs = publishedAtMs,
                    updatedAtMs = nowMs,
                    active = active,
                    pushSequence = nextPushSeq,
                    createdByUid = existingNotice?.createdByUid?.ifBlank { adminUid } ?: adminUid,
                    updatedByUid = adminUid
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun setNoticeActive(notice: IspNotice, active: Boolean): Result<IspNotice> =
        saveNotice(
            existingNotice = notice,
            title = notice.title,
            description = notice.description,
            publishedDateLabel = notice.publishedDateLabel,
            active = active,
            bumpPushSequence = active && !notice.active
        )

    suspend fun pushNoticeNotification(notice: IspNotice): Result<IspNotice> =
        saveNotice(
            existingNotice = notice,
            title = notice.title,
            description = notice.description,
            publishedDateLabel = notice.publishedDateLabel,
            active = true,
            bumpPushSequence = true
        )

    suspend fun deleteNotice(noticeId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanId = noticeId.trim()
        val path = "$NOTICES_COLLECTION/$cleanId"
        try {
            val adminUid = requireAdminUid()
            val activeUser = currentAuth()?.currentUser
            require(verifyAdminStatus(activeUser)) {
                "Signed-in Google account (${activeUser?.email ?: adminUid}) is not authorized as ISP Admin."
            }
            require(cleanId.length in 2..128) { "Invalid notice ID." }
            requireDb().collection(NOTICES_COLLECTION).document(cleanId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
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
        if (exceptionToLog != null && currentAuth()?.currentUser != null) {
            handleFirestoreError(exceptionToLog, operation, path)
        }
        throw error
    }

    companion object {
        const val PUBLIC_CONFIG_DOC_ID = "public_wallets"
        const val PPPOE_USERS_COLLECTION = "pppoe_users"
        const val NOTICES_COLLECTION = "notices"
        const val FIRESTORE_MAX_BATCH_OPS = 500
        const val BOOTSTRAP_ADMIN_EMAIL = "sidratulmuntahahumaysha@gmail.com"
        private val CLAIM_TOKEN_REGEX = Regex("^[a-f0-9]{64}$")

        internal fun filterAndDeduplicateSubscribersWithDiagnostics(
            candidates: List<SyncedSubscriber>,
            adminUid: String,
            activePanelId: String = "",
            expectedBatchId: String = "",
            baseDiagnostics: SnapshotFilterDiagnostics = SnapshotFilterDiagnostics()
        ): Pair<List<SyncedSubscriber>, SnapshotFilterDiagnostics> {
            if (adminUid.isBlank()) {
                return emptyList<SyncedSubscriber>() to baseDiagnostics.copy(postFilterCount = 0)
            }
            val cleanPanelId = activePanelId.trim()
            val cleanExpectedBatch = expectedBatchId.trim()
            val bestByKey = LinkedHashMap<String, SyncedSubscriber>()
            var droppedBlankKey = 0
            var droppedWrongAdmin = 0
            var droppedMonitoringOnly = 0
            var droppedCrossPanel = 0
            var droppedStaleBatch = 0
            var dedupedDuplicates = 0

            for (row in candidates) {
                val key = row.subscriberKey.trim()
                if (key.isEmpty()) {
                    droppedBlankKey++
                    continue
                }
                if (row.syncedByAdminUid != adminUid) {
                    droppedWrongAdmin++
                    continue
                }
                if (row.isMonitoringOnly) {
                    droppedMonitoringOnly++
                    continue
                }
                if (cleanPanelId.isNotEmpty() && row.panelId.isNotBlank() && row.panelId != cleanPanelId) {
                    droppedCrossPanel++
                    continue
                }
                if (cleanExpectedBatch.isNotEmpty()) {
                    val matchesCurrent = row.syncBatchId == cleanExpectedBatch
                    val matchesPrevious = row.previousSyncBatchId == cleanExpectedBatch && row.syncBatchId.isNotBlank()
                    if (!matchesCurrent && !matchesPrevious) {
                        droppedStaleBatch++
                        continue
                    }
                }

                val existing = bestByKey[key]
                if (existing == null) {
                    bestByKey[key] = row
                    continue
                }

                dedupedDuplicates++
                val rowIsCurrent = cleanExpectedBatch.isNotEmpty() && row.syncBatchId == cleanExpectedBatch
                val existingIsCurrent = cleanExpectedBatch.isNotEmpty() && existing.syncBatchId == cleanExpectedBatch
                val rowScore = (if (rowIsCurrent) 4 else 0) +
                    (if (row.customerName.isNotBlank()) 2 else 0) +
                    (if (row.phoneNumber.isNotBlank()) 1 else 0) +
                    (if (row.address.isNotBlank()) 1 else 0)
                val existingScore = (if (existingIsCurrent) 4 else 0) +
                    (if (existing.customerName.isNotBlank()) 2 else 0) +
                    (if (existing.phoneNumber.isNotBlank()) 1 else 0) +
                    (if (existing.address.isNotBlank()) 1 else 0)

                val rowUpdatedMs = row.updatedAt?.toDate()?.time ?: 0L
                val existingUpdatedMs = existing.updatedAt?.toDate()?.time ?: 0L
                val replace = when {
                    rowIsCurrent != existingIsCurrent -> rowIsCurrent
                    row.monitoringUpdatedAtMs != existing.monitoringUpdatedAtMs ->
                        row.monitoringUpdatedAtMs > existing.monitoringUpdatedAtMs
                    rowUpdatedMs != existingUpdatedMs -> rowUpdatedMs > existingUpdatedMs
                    else -> rowScore > existingScore
                }
                if (replace) {
                    bestByKey[key] = row
                }
            }
            val result = bestByKey.values.sortedBy { it.subscriberKey }
            return result to baseDiagnostics.copy(
                postFilterCount = result.size,
                droppedBlankKey = droppedBlankKey,
                droppedWrongAdmin = droppedWrongAdmin,
                droppedMonitoringOnly = droppedMonitoringOnly,
                droppedCrossPanel = droppedCrossPanel,
                droppedStaleBatch = droppedStaleBatch,
                dedupedDuplicates = dedupedDuplicates
            )
        }

        internal fun filterAndDeduplicateSubscribers(
            candidates: List<SyncedSubscriber>,
            adminUid: String,
            activePanelId: String = "",
            expectedBatchId: String = ""
        ): List<SyncedSubscriber> =
            filterAndDeduplicateSubscribersWithDiagnostics(
                candidates = candidates,
                adminUid = adminUid,
                activePanelId = activePanelId,
                expectedBatchId = expectedBatchId
            ).first
    }
}
