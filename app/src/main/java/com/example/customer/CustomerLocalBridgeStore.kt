package com.example.customer

import android.content.Context
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class CustomerLocalBridgeStore(private val storageFile: File) {

    private data class SnapshotState(
        val activeSession: CustomerSession? = null,
        val ispConfig: IspPublicConfig? = null,
        val subscribers: Map<String, SyncedSubscriber> = emptyMap(),
        val profiles: Map<String, BillingProfile> = emptyMap(),
        val payments: List<MfsPayment> = emptyList(),
        val complaints: List<CustomerComplaint> = emptyList(),
        val hasAuthoritativeSync: Boolean = false,
        val authoritativeKeys: Set<String> = emptySet()
    )

    private val mutex = Mutex()
    private val state = MutableStateFlow(loadFromDisk())

    fun observeActiveSession(): Flow<CustomerSession?> = state.map { it.activeSession }

    fun getCurrentSession(): CustomerSession? = state.value.activeSession

    fun observeIspPublicConfig(): Flow<IspPublicConfig?> = state.map { it.ispConfig }

    fun getIspPublicConfigSnapshot(): IspPublicConfig? = state.value.ispConfig

    fun observeLocalSubscribers(): Flow<List<SyncedSubscriber>> = state.map { snap ->
        snap.subscribers.values.sortedBy { it.subscriberKey }
    }

    fun getLocalSubscribersSnapshot(): List<SyncedSubscriber> =
        state.value.subscribers.values.sortedBy { it.subscriberKey }

    fun observeSyncedSubscriber(subscriberKey: String): Flow<SyncedSubscriber?> {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        return state.map { it.subscribers[cleanKey] }
    }

    fun observeBillingProfile(userId: String): Flow<BillingProfile?> =
        state.map { it.profiles[userId] }

    fun observePayments(userId: String): Flow<List<MfsPayment>> = state.map { snap ->
        snap.payments
            .filter { it.userId == userId }
            .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
    }

    fun observeAllPayments(): Flow<List<MfsPayment>> = state.map { snap ->
        snap.payments.sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
    }

    fun observeComplaints(userId: String): Flow<List<CustomerComplaint>> = state.map { snap ->
        snap.complaints
            .filter { it.userId == userId }
            .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
    }

    fun observeAllComplaints(): Flow<List<CustomerComplaint>> = state.map { snap ->
        snap.complaints.sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
    }

    suspend fun setActiveSession(session: CustomerSession?) {
        mutex.withLock {
            updateAndPersist { it.copy(activeSession = session) }
        }
    }

    suspend fun mirrorIspPublicConfig(config: IspPublicConfig) {
        mutex.withLock {
            updateAndPersist { it.copy(ispConfig = config) }
        }
    }

    suspend fun mirrorSingleSubscriber(subscriber: SyncedSubscriber) {
        mutex.withLock {
            updateAndPersist { cur ->
                val updatedSubs = cur.subscribers + (subscriber.subscriberKey to subscriber)
                val userKey = "pppoe_${subscriber.subscriberKey}"
                val existingProfile = cur.profiles[userKey]
                val updatedProfiles = if (existingProfile != null) {
                    val syncedProfile = existingProfile.copy(
                        customerName = subscriber.customerName,
                        subscriberId = subscriber.subscriberId,
                        linkedSubscriberKey = subscriber.subscriberKey,
                        phoneNumber = subscriber.phoneNumber,
                        packageName = subscriber.packageName,
                        monthlyFeeBdt = subscriber.monthlyFeeBdt,
                        dueAmountBdt = subscriber.dueAmountBdt,
                        billingCycle = subscriber.billingCycle,
                        connectionStatus = subscriber.connectionStatus,
                        updatedAt = subscriber.updatedAt ?: nowTimestamp()
                    )
                    cur.profiles + (userKey to syncedProfile)
                } else {
                    cur.profiles
                }
                cur.copy(subscribers = updatedSubs, profiles = updatedProfiles)
            }
        }
    }

    fun hasAuthoritativeSyncSnapshot(): Boolean =
        state.value.hasAuthoritativeSync && state.value.authoritativeKeys.isNotEmpty()

    fun getAuthoritativeKeysSnapshot(): Set<String> =
        if (state.value.hasAuthoritativeSync) state.value.authoritativeKeys else emptySet()

    fun captureSubscriberMetadataSnapshot(): Map<String, SyncedSubscriber> =
        state.value.subscribers

    suspend fun clearCachedSubscribersAndProfiles() {
        mutex.withLock {
            updateAndPersist { cur ->
                cur.copy(
                    subscribers = emptyMap(),
                    profiles = emptyMap(),
                    hasAuthoritativeSync = false,
                    authoritativeKeys = emptySet()
                )
            }
        }
    }

    suspend fun removeLocalSubscriber(subscriberKey: String): Boolean {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return false
        return mutex.withLock {
            var removed = false
            updateAndPersist { cur ->
                val target = cur.subscribers[cleanKey]
                val nextAuthKeys = if (cleanKey in cur.authoritativeKeys) {
                    cur.authoritativeKeys - cleanKey
                } else {
                    cur.authoritativeKeys
                }
                val profileKey = "pppoe_$cleanKey"
                val hadEntry = target != null || cur.profiles.containsKey(profileKey) || cleanKey in cur.authoritativeKeys
                if (!hadEntry) {
                    cur
                } else {
                    removed = true
                    val nextSession = if (cur.activeSession?.subscriberKey == cleanKey) null else cur.activeSession
                    cur.copy(
                        activeSession = nextSession,
                        subscribers = cur.subscribers - cleanKey,
                        profiles = cur.profiles - profileKey,
                        hasAuthoritativeSync = if (nextAuthKeys.isEmpty()) false else cur.hasAuthoritativeSync,
                        authoritativeKeys = nextAuthKeys
                    )
                }
            }
            removed
        }
    }

    suspend fun saveAuthoritativeRetrievedSubscribers(
        rows: List<ExtractedMainPanelSubscriber>,
        preservedByKey: Map<String, SyncedSubscriber> = emptyMap(),
        ispName: String = "",
        bkashNumber: String = "",
        nagadNumber: String = "",
        rocketNumber: String = "",
        fallbackPortalPassword: String = ""
    ): AutoSyncApplyResult {
        val trimmedFallback = fallbackPortalPassword.trim()
        val validRows = rows
            .filter { row ->
                !MainPanelDomBridge.isJunkSubscriberIdentifier(row.subscriberId) &&
                    MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId).length >= 2
            }
            .distinctBy { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }

        if (validRows.isEmpty()) {
            return AutoSyncApplyResult()
        }

        return mutex.withLock {
            val cur = state.value
            val now = nowTimestamp()
            val prevConfig = cur.ispConfig

            val nextBkash = bkashNumber.ifBlank { prevConfig?.bkashMerchantNumber.orEmpty() }
            val nextNagad = nagadNumber.ifBlank { prevConfig?.nagadMerchantNumber.orEmpty() }
            val nextRocket = rocketNumber.ifBlank { prevConfig?.rocketMerchantNumber.orEmpty() }
            val nextIspName = ispName.ifBlank { prevConfig?.ispName ?: "Rocket Internet ISP" }
            val nextNotice = prevConfig?.supportNotice.orEmpty()

            val walletsChanged = (
                nextBkash != prevConfig?.bkashMerchantNumber.orEmpty() ||
                    nextNagad != prevConfig?.nagadMerchantNumber.orEmpty() ||
                    nextRocket != prevConfig?.rocketMerchantNumber.orEmpty() ||
                    nextIspName != prevConfig?.ispName.orEmpty()
                ) && (
                nextBkash.isNotBlank() || nextNagad.isNotBlank() || nextRocket.isNotBlank() || ispName.isNotBlank()
                )

            val updatedConfig = if (
                nextBkash.isNotBlank() || nextNagad.isNotBlank() || nextRocket.isNotBlank() ||
                ispName.isNotBlank() || nextNotice.isNotBlank()
            ) {
                IspPublicConfig(
                    ispName = nextIspName,
                    bkashMerchantNumber = nextBkash,
                    nagadMerchantNumber = nextNagad,
                    rocketMerchantNumber = nextRocket,
                    supportNotice = nextNotice,
                    updatedByUid = prevConfig?.updatedByUid.orEmpty(),
                    createdAt = prevConfig?.createdAt ?: now,
                    updatedAt = now
                )
            } else {
                prevConfig
            }

            val nextSubs = linkedMapOf<String, SyncedSubscriber>()
            val nextProfiles = linkedMapOf<String, BillingProfile>()
            val authoritativeKeys = linkedSetOf<String>()

            validRows.forEach { row ->
                val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                authoritativeKeys += key
                val existing = preservedByKey[key]
                val resolvedClaimToken = when {
                    row.pppoePassword.length in 4..64 -> MainPanelDomBridge.computeClaimToken(key, row.pppoePassword)
                    !existing?.claimToken.isNullOrBlank() -> existing!!.claimToken
                    trimmedFallback.length in 4..64 -> MainPanelDomBridge.computeClaimToken(key, trimmedFallback)
                    else -> ""
                }
                val resolvedRawStatus = row.rawPanelStatus.ifBlank { existing?.rawPanelStatus.orEmpty() }
                val keepOnline = existing?.activeOnline ?: false
                val savedSub = SyncedSubscriber(
                    subscriberKey = key,
                    subscriberId = row.subscriberId,
                    customerName = row.customerName.ifBlank { existing?.customerName ?: row.subscriberId },
                    phoneNumber = row.phoneNumber.ifBlank { existing?.phoneNumber.orEmpty() },
                    packageName = row.packageName.ifBlank { existing?.packageName ?: "Rocket Fiber Broadband" },
                    monthlyFeeBdt = if (row.monthlyFeeBdt > 0L) row.monthlyFeeBdt else (existing?.monthlyFeeBdt ?: 0L),
                    dueAmountBdt = row.dueAmountBdt,
                    billingCycle = row.billingCycle.ifBlank { existing?.billingCycle ?: "Monthly • Due 10th" },
                    connectionStatus = row.connectionStatus.name,
                    claimToken = resolvedClaimToken,
                    linkedUserId = existing?.linkedUserId.orEmpty(),
                    syncedByAdminUid = existing?.syncedByAdminUid ?: "endpoint_client_list_sync",
                    rawPanelStatus = resolvedRawStatus,
                    connectionDate = row.connectionDate.ifBlank { existing?.connectionDate.orEmpty() },
                    address = row.address.ifBlank { existing?.address.orEmpty() },
                    zoneArea = row.zoneArea.ifBlank { existing?.zoneArea.orEmpty() },
                    subZoneBox = row.subZoneBox.ifBlank { existing?.subZoneBox.orEmpty() },
                    connectionType = row.connectionType.ifBlank { existing?.connectionType.orEmpty() },
                    ipAddress = row.ipAddress.ifBlank { existing?.ipAddress.orEmpty() },
                    macAddress = row.macAddress.ifBlank { existing?.macAddress.orEmpty() },
                    activeOnline = keepOnline,
                    hasMonitoringSnapshot = existing?.hasMonitoringSnapshot ?: false,
                    monitoringStatus = existing?.monitoringStatus.orEmpty(),
                    liveIp = if (keepOnline) existing?.liveIp.orEmpty() else "",
                    uptime = if (keepOnline) existing?.uptime.orEmpty() else "",
                    callerIdMac = existing?.callerIdMac.orEmpty(),
                    rxRate = if (keepOnline) existing?.rxRate.orEmpty() else "",
                    txRate = if (keepOnline) existing?.txRate.orEmpty() else "",
                    rxTotal = existing?.rxTotal.orEmpty(),
                    txTotal = existing?.txTotal.orEmpty(),
                    nasInterface = existing?.nasInterface.orEmpty(),
                    pingDetails = if (keepOnline) existing?.pingDetails.orEmpty() else "",
                    peakRxRate = existing?.peakRxRate.orEmpty(),
                    peakTxRate = existing?.peakTxRate.orEmpty(),
                    monitoringUpdatedAtMs = existing?.monitoringUpdatedAtMs ?: 0L,
                    trafficSamplesCsv = existing?.trafficSamplesCsv.orEmpty(),
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now
                )
                nextSubs[key] = savedSub

                if (cur.activeSession?.subscriberKey == key) {
                    val userKey = cur.activeSession.localUserId
                    nextProfiles[userKey] = BillingProfile(
                        userId = userKey,
                        customerName = savedSub.customerName,
                        subscriberId = savedSub.subscriberId,
                        linkedSubscriberKey = savedSub.subscriberKey,
                        phoneNumber = savedSub.phoneNumber,
                        packageName = savedSub.packageName,
                        monthlyFeeBdt = savedSub.monthlyFeeBdt,
                        dueAmountBdt = savedSub.dueAmountBdt,
                        billingCycle = savedSub.billingCycle,
                        connectionStatus = savedSub.connectionStatus,
                        bkashMerchantNumber = nextBkash,
                        nagadMerchantNumber = nextNagad,
                        rocketMerchantNumber = nextRocket,
                        createdAt = now,
                        updatedAt = now
                    )
                }
            }

            updateAndPersist {
                it.copy(
                    ispConfig = updatedConfig,
                    subscribers = nextSubs,
                    profiles = nextProfiles,
                    hasAuthoritativeSync = true,
                    authoritativeKeys = authoritativeKeys
                )
            }

            AutoSyncApplyResult(
                totalSubscribersSynced = nextSubs.size,
                newSubscribersAdded = nextSubs.size,
                prunedSubscribersCount = (preservedByKey.keys - authoritativeKeys).size,
                walletsUpdated = walletsChanged,
                subscribersNeedingPasswordCount = nextSubs.values.count { it.claimToken.isBlank() }
            )
        }
    }

    suspend fun mirrorSyncedSubscribers(list: List<SyncedSubscriber>) {
        if (list.isEmpty()) return
        mutex.withLock {
            updateAndPersist { cur ->
                val enforceAuthoritative = cur.hasAuthoritativeSync && cur.authoritativeKeys.isNotEmpty()
                val merged = cur.subscribers.toMutableMap()
                var anyChanged = false
                list.forEach { sub ->
                    if (sub.subscriberKey.isNotBlank() &&
                        !MainPanelDomBridge.isJunkSubscriberIdentifier(sub.subscriberKey) &&
                        !MainPanelDomBridge.isJunkSubscriberIdentifier(sub.subscriberId) &&
                        (!enforceAuthoritative || sub.subscriberKey in cur.authoritativeKeys)
                    ) {
                        val existing = merged[sub.subscriberKey]
                        val resolvedToken = sub.claimToken.ifBlank { existing?.claimToken.orEmpty() }
                        val incomingHasNoMonitoringRecord = !sub.hasMonitoringSnapshot &&
                            sub.monitoringStatus.isBlank() &&
                            sub.monitoringUpdatedAtMs <= 0L
                        val incomingIsOlderMonitoring = existing != null &&
                            existing.hasMonitoringSnapshot &&
                            sub.monitoringUpdatedAtMs > 0L &&
                            existing.monitoringUpdatedAtMs > sub.monitoringUpdatedAtMs
                        val resolved = if (existing != null && existing.hasMonitoringSnapshot && (incomingHasNoMonitoringRecord || incomingIsOlderMonitoring)) {
                            sub.copy(
                                claimToken = resolvedToken,
                                rawPanelStatus = sub.rawPanelStatus.ifBlank { existing.rawPanelStatus },
                                connectionDate = sub.connectionDate.ifBlank { existing.connectionDate },
                                address = sub.address.ifBlank { existing.address },
                                zoneArea = sub.zoneArea.ifBlank { existing.zoneArea },
                                subZoneBox = sub.subZoneBox.ifBlank { existing.subZoneBox },
                                connectionType = sub.connectionType.ifBlank { existing.connectionType },
                                ipAddress = sub.ipAddress.ifBlank { existing.ipAddress },
                                macAddress = sub.macAddress.ifBlank { existing.macAddress },
                                activeOnline = existing.activeOnline,
                                hasMonitoringSnapshot = true,
                                monitoringStatus = existing.monitoringStatus,
                                liveIp = existing.liveIp.ifBlank { sub.liveIp },
                                uptime = existing.uptime.ifBlank { sub.uptime },
                                callerIdMac = existing.callerIdMac.ifBlank { sub.callerIdMac },
                                rxRate = existing.rxRate.ifBlank { sub.rxRate },
                                txRate = existing.txRate.ifBlank { sub.txRate },
                                rxTotal = existing.rxTotal.ifBlank { sub.rxTotal },
                                txTotal = existing.txTotal.ifBlank { sub.txTotal },
                                nasInterface = existing.nasInterface.ifBlank { sub.nasInterface },
                                pingDetails = existing.pingDetails.ifBlank { sub.pingDetails },
                                peakRxRate = IspRateUtils.pickHigherRate(sub.peakRxRate, existing.peakRxRate),
                                peakTxRate = IspRateUtils.pickHigherRate(sub.peakTxRate, existing.peakTxRate),
                                monitoringUpdatedAtMs = maxOf(sub.monitoringUpdatedAtMs, existing.monitoringUpdatedAtMs),
                                trafficSamplesCsv = if (sub.monitoringUpdatedAtMs >= existing.monitoringUpdatedAtMs && sub.trafficSamplesCsv.isNotBlank()) {
                                    sub.trafficSamplesCsv
                                } else {
                                    existing.trafficSamplesCsv.ifBlank { sub.trafficSamplesCsv }
                                }
                            )
                        } else {
                            sub.copy(
                                claimToken = resolvedToken,
                                rawPanelStatus = sub.rawPanelStatus.ifBlank { existing?.rawPanelStatus.orEmpty() },
                                connectionDate = sub.connectionDate.ifBlank { existing?.connectionDate.orEmpty() },
                                address = sub.address.ifBlank { existing?.address.orEmpty() },
                                zoneArea = sub.zoneArea.ifBlank { existing?.zoneArea.orEmpty() },
                                subZoneBox = sub.subZoneBox.ifBlank { existing?.subZoneBox.orEmpty() },
                                connectionType = sub.connectionType.ifBlank { existing?.connectionType.orEmpty() },
                                ipAddress = sub.ipAddress.ifBlank { existing?.ipAddress.orEmpty() },
                                macAddress = sub.macAddress.ifBlank { existing?.macAddress.orEmpty() },
                                pingDetails = sub.pingDetails.ifBlank { existing?.pingDetails.orEmpty() },
                                peakRxRate = IspRateUtils.pickHigherRate(sub.peakRxRate, existing?.peakRxRate.orEmpty()),
                                peakTxRate = IspRateUtils.pickHigherRate(sub.peakTxRate, existing?.peakTxRate.orEmpty()),
                                monitoringUpdatedAtMs = sub.monitoringUpdatedAtMs.coerceAtLeast(0L),
                                trafficSamplesCsv = if (sub.monitoringUpdatedAtMs >= (existing?.monitoringUpdatedAtMs ?: 0L) && sub.trafficSamplesCsv.isNotBlank()) {
                                    sub.trafficSamplesCsv
                                } else {
                                    existing?.trafficSamplesCsv.orEmpty().ifBlank { sub.trafficSamplesCsv }
                                }
                            )
                        }
                        if (existing == null || hasMeaningfulSubscriberDiff(existing, resolved)) {
                            merged[sub.subscriberKey] = resolved
                            anyChanged = true
                        }
                    }
                }
                if (!anyChanged) cur else cur.copy(subscribers = merged)
            }
        }
    }

    private fun hasMeaningfulSubscriberDiff(a: SyncedSubscriber, b: SyncedSubscriber): Boolean {
        return a.subscriberId != b.subscriberId ||
            a.customerName != b.customerName ||
            a.phoneNumber != b.phoneNumber ||
            a.packageName != b.packageName ||
            a.monthlyFeeBdt != b.monthlyFeeBdt ||
            a.dueAmountBdt != b.dueAmountBdt ||
            a.billingCycle != b.billingCycle ||
            a.connectionStatus != b.connectionStatus ||
            a.claimToken != b.claimToken ||
            a.linkedUserId != b.linkedUserId ||
            a.rawPanelStatus != b.rawPanelStatus ||
            a.zoneArea != b.zoneArea ||
            a.subZoneBox != b.subZoneBox ||
            a.connectionType != b.connectionType ||
            a.ipAddress != b.ipAddress ||
            a.macAddress != b.macAddress ||
            a.activeOnline != b.activeOnline ||
            a.hasMonitoringSnapshot != b.hasMonitoringSnapshot ||
            a.monitoringStatus != b.monitoringStatus ||
            a.liveIp != b.liveIp ||
            a.uptime != b.uptime ||
            a.callerIdMac != b.callerIdMac ||
            a.rxRate != b.rxRate ||
            a.txRate != b.txRate ||
            a.rxTotal != b.rxTotal ||
            a.txTotal != b.txTotal ||
            a.nasInterface != b.nasInterface ||
            a.pingDetails != b.pingDetails ||
            a.peakRxRate != b.peakRxRate ||
            a.peakTxRate != b.peakTxRate ||
            kotlin.math.abs(a.monitoringUpdatedAtMs - b.monitoringUpdatedAtMs) >= 20_000L ||
            a.trafficSamplesCsv != b.trafficSamplesCsv
    }

    suspend fun applyAutoSyncSnapshot(
        snapshot: AutoSyncSnapshot,
        fallbackPortalPassword: String = ""
    ): AutoSyncApplyResult {
        val trimmedFallback = fallbackPortalPassword.trim()
        return mutex.withLock {
            val cur = state.value
            val now = nowTimestamp()

            val prevConfig = cur.ispConfig
            val nextBkash = snapshot.bkashNumber.ifBlank { prevConfig?.bkashMerchantNumber.orEmpty() }
            val nextNagad = snapshot.nagadNumber.ifBlank { prevConfig?.nagadMerchantNumber.orEmpty() }
            val nextRocket = snapshot.rocketNumber.ifBlank { prevConfig?.rocketMerchantNumber.orEmpty() }
            val nextIspName = snapshot.ispName.ifBlank { prevConfig?.ispName ?: "Rocket Internet ISP" }
            val nextNotice = snapshot.supportNotice.ifBlank { prevConfig?.supportNotice.orEmpty() }

            val walletsChanged = (
                nextBkash != prevConfig?.bkashMerchantNumber.orEmpty() ||
                    nextNagad != prevConfig?.nagadMerchantNumber.orEmpty() ||
                    nextRocket != prevConfig?.rocketMerchantNumber.orEmpty() ||
                    nextIspName != prevConfig?.ispName.orEmpty() ||
                    nextNotice != prevConfig?.supportNotice.orEmpty()
                ) && (
                nextBkash.isNotBlank() || nextNagad.isNotBlank() || nextRocket.isNotBlank() || snapshot.ispName.isNotBlank()
                )

            val updatedConfig = if (
                prevConfig != null && !walletsChanged &&
                nextBkash == prevConfig.bkashMerchantNumber &&
                nextNagad == prevConfig.nagadMerchantNumber &&
                nextRocket == prevConfig.rocketMerchantNumber &&
                nextIspName == prevConfig.ispName &&
                nextNotice == prevConfig.supportNotice
            ) {
                prevConfig
            } else if (
                nextBkash.isNotBlank() || nextNagad.isNotBlank() || nextRocket.isNotBlank() ||
                snapshot.ispName.isNotBlank() || snapshot.supportNotice.isNotBlank()
            ) {
                IspPublicConfig(
                    ispName = nextIspName,
                    bkashMerchantNumber = nextBkash,
                    nagadMerchantNumber = nextNagad,
                    rocketMerchantNumber = nextRocket,
                    supportNotice = nextNotice,
                    updatedByUid = prevConfig?.updatedByUid.orEmpty(),
                    createdAt = prevConfig?.createdAt ?: now,
                    updatedAt = now
                )
            } else {
                prevConfig
            }

            val updatedSubs = cur.subscribers
                .filterNot { (k, v) ->
                    MainPanelDomBridge.isJunkSubscriberIdentifier(k) ||
                        MainPanelDomBridge.isJunkSubscriberIdentifier(v.subscriberId)
                }
                .toMutableMap()
            val updatedProfiles = cur.profiles.toMutableMap()
            var newCount = 0
            var prunedCount = 0

            val validRowsRaw = snapshot.subscribers.filter { row ->
                !MainPanelDomBridge.isJunkSubscriberIdentifier(row.subscriberId) &&
                    MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId).length >= 2
            }

            var nextHasAuthoritative = cur.hasAuthoritativeSync
            var nextAuthoritativeKeys = cur.authoritativeKeys
            if (snapshot.isAuthoritativeClientList && validRowsRaw.isNotEmpty()) {
                val authoritativeKeys = validRowsRaw
                    .map { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
                    .toSet()
                nextHasAuthoritative = true
                nextAuthoritativeKeys = authoritativeKeys
                val staleKeys = updatedSubs.keys.filter { it !in authoritativeKeys }
                prunedCount = staleKeys.size
                staleKeys.forEach { staleKey ->
                    updatedSubs.remove(staleKey)
                    updatedProfiles.remove("pppoe_$staleKey")
                }
            }

            val validRows = if (nextHasAuthoritative && !snapshot.isAuthoritativeClientList && nextAuthoritativeKeys.isNotEmpty()) {
                validRowsRaw.filter { row ->
                    MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId) in nextAuthoritativeKeys
                }
            } else {
                validRowsRaw
            }

            validRows.forEach { row ->
                val key = MainPanelDomBridge.normalizeSubscriberKey(row.subscriberId)
                val existing = updatedSubs[key]
                if (existing == null) newCount++

                val resolvedClaimToken = when {
                    row.pppoePassword.length in 4..64 -> MainPanelDomBridge.computeClaimToken(key, row.pppoePassword)
                    !existing?.claimToken.isNullOrBlank() -> existing!!.claimToken
                    trimmedFallback.length in 4..64 -> MainPanelDomBridge.computeClaimToken(key, trimmedFallback)
                    else -> ""
                }

                val mergedSub = SyncedSubscriber(
                    subscriberKey = key,
                    subscriberId = row.subscriberId,
                    customerName = row.customerName.ifBlank { existing?.customerName ?: row.subscriberId },
                    phoneNumber = row.phoneNumber.ifBlank { existing?.phoneNumber.orEmpty() },
                    packageName = row.packageName.ifBlank { existing?.packageName ?: "Rocket Fiber Broadband" },
                    monthlyFeeBdt = if (row.monthlyFeeBdt > 0L) row.monthlyFeeBdt else (existing?.monthlyFeeBdt ?: 0L),
                    dueAmountBdt = row.dueAmountBdt,
                    billingCycle = row.billingCycle.ifBlank { existing?.billingCycle ?: "Monthly • Due 10th" },
                    connectionStatus = row.connectionStatus.name,
                    claimToken = resolvedClaimToken,
                    linkedUserId = existing?.linkedUserId.orEmpty(),
                    syncedByAdminUid = existing?.syncedByAdminUid ?: "auto_panel_sync",
                    rawPanelStatus = row.rawPanelStatus.ifBlank { existing?.rawPanelStatus.orEmpty() },
                    zoneArea = row.zoneArea.ifBlank { existing?.zoneArea.orEmpty() },
                    subZoneBox = row.subZoneBox.ifBlank { existing?.subZoneBox.orEmpty() },
                    connectionType = row.connectionType.ifBlank { existing?.connectionType.orEmpty() },
                    ipAddress = row.ipAddress.ifBlank { existing?.ipAddress.orEmpty() },
                    macAddress = row.macAddress.ifBlank { existing?.macAddress.orEmpty() },
                    connectionDate = row.connectionDate.ifBlank { existing?.connectionDate.orEmpty() },
                    address = row.address.ifBlank { existing?.address.orEmpty() },
                    activeOnline = existing?.activeOnline ?: false,
                    hasMonitoringSnapshot = existing?.hasMonitoringSnapshot ?: false,
                    monitoringStatus = existing?.monitoringStatus.orEmpty(),
                    liveIp = existing?.liveIp.orEmpty(),
                    uptime = existing?.uptime.orEmpty(),
                    callerIdMac = existing?.callerIdMac.orEmpty(),
                    rxRate = existing?.rxRate.orEmpty(),
                    txRate = existing?.txRate.orEmpty(),
                    rxTotal = existing?.rxTotal.orEmpty(),
                    txTotal = existing?.txTotal.orEmpty(),
                    nasInterface = existing?.nasInterface.orEmpty(),
                    pingDetails = existing?.pingDetails.orEmpty(),
                    peakRxRate = existing?.peakRxRate.orEmpty(),
                    peakTxRate = existing?.peakTxRate.orEmpty(),
                    monitoringUpdatedAtMs = existing?.monitoringUpdatedAtMs ?: 0L,
                    trafficSamplesCsv = existing?.trafficSamplesCsv.orEmpty(),
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now
                )
                updatedSubs[key] = mergedSub

                val userKey = "pppoe_$key"
                val existingProfile = updatedProfiles[userKey]
                if (existingProfile != null) {
                    updatedProfiles[userKey] = existingProfile.copy(
                        customerName = mergedSub.customerName,
                        subscriberId = mergedSub.subscriberId,
                        linkedSubscriberKey = mergedSub.subscriberKey,
                        phoneNumber = mergedSub.phoneNumber,
                        packageName = mergedSub.packageName,
                        monthlyFeeBdt = mergedSub.monthlyFeeBdt,
                        dueAmountBdt = mergedSub.dueAmountBdt,
                        billingCycle = mergedSub.billingCycle,
                        connectionStatus = mergedSub.connectionStatus,
                        bkashMerchantNumber = nextBkash.ifBlank { existingProfile.bkashMerchantNumber },
                        nagadMerchantNumber = nextNagad.ifBlank { existingProfile.nagadMerchantNumber },
                        rocketMerchantNumber = nextRocket.ifBlank { existingProfile.rocketMerchantNumber },
                        updatedAt = now
                    )
                }
            }

            var activeMonitoringCount = 0
            if (snapshot.hasActiveMonitoringSnapshot) {
                val monitoringByKey = snapshot.activeMonitoringEntries
                    .filter { entry ->
                        !MainPanelDomBridge.isJunkSubscriberIdentifier(entry.subscriberId) &&
                            MainPanelDomBridge.normalizeSubscriberKey(entry.subscriberId).length >= 2
                    }
                    .associateBy { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
                val isEntryOnline = { entry: ActiveMonitoringEntry ->
                    com.example.admin.PppoeDashboardViewModel.classifyMonitoringStatus(entry.monitoringStatus) ==
                        com.example.admin.PppoeDashboardViewModel.MonitoringClassification.ONLINE
                }
                activeMonitoringCount = monitoringByKey.values.count { isEntryOnline(it) }

                val captureNowMs = System.currentTimeMillis()
                updatedSubs.keys.toList().forEach { subKey ->
                    val sub = updatedSubs[subKey] ?: return@forEach
                    val entry = monitoringByKey[subKey]
                    val candidate = if (entry != null) {
                        val monStatus = entry.monitoringStatus.trim().take(32)
                        val isOnlineNow = isEntryOnline(entry)
                        val nextRxRate = if (isOnlineNow) entry.rxRate.trim().take(32) else ""
                        val nextTxRate = if (isOnlineNow) entry.txRate.trim().take(32) else ""
                        val nextPing = if (isOnlineNow) entry.pingDetails.trim().take(120) else ""
                        val nextLiveIp = if (isOnlineNow) entry.liveIp.trim().take(64) else ""
                        val nextUptime = if (isOnlineNow) entry.uptime.trim().take(48) else ""
                        val nextCallerMac = entry.callerIdMac.trim().take(32)
                        val nextRxTotal = entry.rxTotal.trim().take(32)
                        val nextTxTotal = entry.txTotal.trim().take(32)
                        val nextNas = entry.nasInterface.trim().take(40)
                        val hasGenuineTelemetry = monStatus.isNotBlank() ||
                            nextRxRate.isNotBlank() ||
                            nextTxRate.isNotBlank() ||
                            nextPing.isNotBlank() ||
                            nextLiveIp.isNotBlank() ||
                            nextUptime.isNotBlank() ||
                            nextRxTotal.isNotBlank() ||
                            nextTxTotal.isNotBlank() ||
                            nextCallerMac.isNotBlank()
                        val nextPeakRx = if (isOnlineNow && nextRxRate.isNotBlank()) {
                            IspRateUtils.pickHigherRate(nextRxRate, sub.peakRxRate)
                        } else {
                            sub.peakRxRate
                        }
                        val nextPeakTx = if (isOnlineNow && nextTxRate.isNotBlank()) {
                            IspRateUtils.pickHigherRate(nextTxRate, sub.peakTxRate)
                        } else {
                            sub.peakTxRate
                        }
                        val lastSampleTs = IspRateUtils.parseTrafficSamples(sub.trafficSamplesCsv)
                            .lastOrNull()?.timestampMs ?: 0L
                        val shouldAppendSample = isOnlineNow &&
                            (nextRxRate.isNotBlank() || nextTxRate.isNotBlank()) &&
                            (nextRxRate != sub.rxRate || nextTxRate != sub.txRate ||
                                lastSampleTs == 0L || (captureNowMs - lastSampleTs) >= 10_000L)
                        val nextCsv = if (shouldAppendSample) {
                            IspRateUtils.appendTrafficSample(
                                existingCsv = sub.trafficSamplesCsv,
                                rxRate = nextRxRate,
                                txRate = nextTxRate,
                                timestampMs = captureNowMs
                            )
                        } else {
                            sub.trafficSamplesCsv
                        }
                        sub.copy(
                            customerName = sub.customerName.ifBlank { entry.customerName.ifBlank { sub.subscriberId } },
                            packageName = if (sub.packageName.isBlank() || sub.packageName == "Rocket Fiber Broadband") {
                                entry.packageName.ifBlank { sub.packageName }
                            } else sub.packageName,
                            ipAddress = sub.ipAddress.ifBlank { entry.liveIp },
                            macAddress = sub.macAddress.ifBlank { entry.callerIdMac },
                            activeOnline = isOnlineNow,
                            hasMonitoringSnapshot = true,
                            monitoringStatus = monStatus,
                            liveIp = nextLiveIp,
                            uptime = nextUptime,
                            callerIdMac = nextCallerMac,
                            rxRate = nextRxRate,
                            txRate = nextTxRate,
                            rxTotal = nextRxTotal,
                            txTotal = nextTxTotal,
                            nasInterface = nextNas,
                            pingDetails = nextPing,
                            peakRxRate = nextPeakRx,
                            peakTxRate = nextPeakTx,
                            monitoringUpdatedAtMs = if (hasGenuineTelemetry) captureNowMs else sub.monitoringUpdatedAtMs,
                            trafficSamplesCsv = nextCsv,
                            updatedAt = now
                        )
                    } else {
                        sub.copy(
                            activeOnline = false,
                            hasMonitoringSnapshot = false,
                            monitoringStatus = "",
                            liveIp = "",
                            uptime = "",
                            callerIdMac = "",
                            rxRate = "",
                            txRate = "",
                            rxTotal = "",
                            txTotal = "",
                            nasInterface = "",
                            pingDetails = "",
                            monitoringUpdatedAtMs = 0L
                        )
                    }
                    if (hasMeaningfulSubscriberDiff(sub, candidate)) {
                        updatedSubs[subKey] = candidate
                    }
                }

                if (updatedSubs.isEmpty() && !snapshot.isAuthoritativeClientList) {
                    monitoringByKey.forEach { (subKey, entry) ->
                        val claimToken = if (trimmedFallback.length in 4..64) {
                            MainPanelDomBridge.computeClaimToken(subKey, trimmedFallback)
                        } else ""
                        val isOnlineNow = isEntryOnline(entry)
                        val nextRxRate = if (isOnlineNow) entry.rxRate.trim().take(32) else ""
                        val nextTxRate = if (isOnlineNow) entry.txRate.trim().take(32) else ""
                        val nextCsv = if (isOnlineNow && (nextRxRate.isNotBlank() || nextTxRate.isNotBlank())) {
                            IspRateUtils.appendTrafficSample("", nextRxRate, nextTxRate, captureNowMs)
                        } else ""
                        newCount++
                        updatedSubs[subKey] = SyncedSubscriber(
                            subscriberKey = subKey,
                            subscriberId = entry.subscriberId,
                            customerName = entry.customerName.ifBlank { entry.subscriberId },
                            packageName = entry.packageName.ifBlank { "Rocket Fiber Broadband" },
                            billingCycle = "Monthly • Due 10th",
                            connectionStatus = "",
                            claimToken = claimToken,
                            syncedByAdminUid = "auto_panel_sync",
                            rawPanelStatus = "",
                            ipAddress = entry.liveIp,
                            macAddress = entry.callerIdMac,
                            activeOnline = isOnlineNow,
                            hasMonitoringSnapshot = true,
                            monitoringStatus = entry.monitoringStatus.trim(),
                            liveIp = if (isOnlineNow) entry.liveIp else "",
                            uptime = if (isOnlineNow) entry.uptime else "",
                            callerIdMac = entry.callerIdMac,
                            rxRate = nextRxRate,
                            txRate = nextTxRate,
                            rxTotal = entry.rxTotal,
                            txTotal = entry.txTotal,
                            nasInterface = entry.nasInterface,
                            pingDetails = if (isOnlineNow) entry.pingDetails else "",
                            peakRxRate = nextRxRate,
                            peakTxRate = nextTxRate,
                            monitoringUpdatedAtMs = captureNowMs,
                            trafficSamplesCsv = nextCsv,
                            createdAt = now,
                            updatedAt = now
                        )
                    }
                }
            }

            if (updatedConfig != null && validRows.isEmpty()) {
                updatedProfiles.keys.toList().forEach { uid ->
                    val p = updatedProfiles[uid] ?: return@forEach
                    updatedProfiles[uid] = p.copy(
                        bkashMerchantNumber = nextBkash.ifBlank { p.bkashMerchantNumber },
                        nagadMerchantNumber = nextNagad.ifBlank { p.nagadMerchantNumber },
                        rocketMerchantNumber = nextRocket.ifBlank { p.rocketMerchantNumber },
                        updatedAt = now
                    )
                }
            }

            updateAndPersist {
                it.copy(
                    ispConfig = updatedConfig,
                    subscribers = updatedSubs,
                    profiles = updatedProfiles,
                    hasAuthoritativeSync = nextHasAuthoritative,
                    authoritativeKeys = nextAuthoritativeKeys
                )
            }

            val needingPassword = updatedSubs.values.count { it.claimToken.isBlank() }
            AutoSyncApplyResult(
                totalSubscribersSynced = validRows.size,
                newSubscribersAdded = newCount,
                prunedSubscribersCount = prunedCount,
                activeMonitoringCount = activeMonitoringCount,
                walletsUpdated = walletsChanged,
                subscribersNeedingPasswordCount = needingPassword
            )
        }
    }

    suspend fun applyPortalPasswordToUnclaimed(password: String): Int {
        val trimmedPass = password.trim()
        require(trimmedPass.length in 4..64) { "Portal Password must be 4–64 characters." }
        return mutex.withLock {
            val now = nowTimestamp()
            var updatedCount = 0
            updateAndPersist { cur ->
                val updatedSubs = cur.subscribers.mapValues { (key, sub) ->
                    if (sub.claimToken.isBlank()) {
                        updatedCount++
                        sub.copy(
                            claimToken = MainPanelDomBridge.computeClaimToken(key, trimmedPass),
                            updatedAt = now
                        )
                    } else {
                        sub
                    }
                }
                cur.copy(subscribers = updatedSubs)
            }
            updatedCount
        }
    }

    suspend fun upsertLocalSubscriber(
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
        val trimmedSubId = subscriberId.trim()
        val key = MainPanelDomBridge.normalizeSubscriberKey(trimmedSubId)
        val trimmedPass = pppoePassword.trim()
        val trimmedName = customerName.trim().ifBlank { trimmedSubId }
        val trimmedPhone = phoneNumber.trim().take(20)
        val trimmedPkg = packageName.trim().ifBlank { "Rocket Fiber Broadband" }.take(60)
        val trimmedCycle = billingCycle.trim().ifBlank { "Monthly • Due 10th" }.take(40)

        require(trimmedSubId.length in 2..40 && key.length >= 2 && !MainPanelDomBridge.isJunkSubscriberIdentifier(trimmedSubId)) {
            "Enter a valid ID/IP (PPPoE Username) of 2–40 characters."
        }
        require(trimmedPass.length in 4..64) { "PPPoE Password must be 4–64 characters." }
        require(trimmedName.length in 2..80) { "Customer name must be 2–80 characters." }
        require(monthlyFeeBdt in 0L..1_000_000L) { "Monthly fee must be 0–1,000,000 BDT." }
        require(dueAmountBdt in 0L..1_000_000L) { "Due amount must be 0–1,000,000 BDT." }

        mutex.withLock {
            val now = nowTimestamp()
            val cur = state.value
            val existing = cur.subscribers[key]
            val claimToken = MainPanelDomBridge.computeClaimToken(key, trimmedPass)
            val saved = SyncedSubscriber(
                subscriberKey = key,
                subscriberId = trimmedSubId,
                customerName = trimmedName.take(80),
                phoneNumber = trimmedPhone,
                packageName = trimmedPkg,
                monthlyFeeBdt = monthlyFeeBdt,
                dueAmountBdt = dueAmountBdt,
                billingCycle = trimmedCycle,
                connectionStatus = connectionStatus.name,
                claimToken = claimToken,
                linkedUserId = existing?.linkedUserId.orEmpty(),
                syncedByAdminUid = existing?.syncedByAdminUid ?: "admin_dashboard",
                rawPanelStatus = if (connectionStatus == ConnectionStatus.SUSPENDED) "Inactive" else existing?.rawPanelStatus.orEmpty(),
                zoneArea = existing?.zoneArea.orEmpty(),
                subZoneBox = existing?.subZoneBox.orEmpty(),
                connectionType = existing?.connectionType.orEmpty(),
                ipAddress = existing?.ipAddress.orEmpty(),
                macAddress = existing?.macAddress.orEmpty(),
                activeOnline = existing?.activeOnline ?: false,
                hasMonitoringSnapshot = existing?.hasMonitoringSnapshot ?: false,
                monitoringStatus = existing?.monitoringStatus.orEmpty(),
                liveIp = existing?.liveIp.orEmpty(),
                uptime = existing?.uptime.orEmpty(),
                callerIdMac = existing?.callerIdMac.orEmpty(),
                rxRate = existing?.rxRate.orEmpty(),
                txRate = existing?.txRate.orEmpty(),
                rxTotal = existing?.rxTotal.orEmpty(),
                txTotal = existing?.txTotal.orEmpty(),
                nasInterface = existing?.nasInterface.orEmpty(),
                pingDetails = existing?.pingDetails.orEmpty(),
                peakRxRate = existing?.peakRxRate.orEmpty(),
                peakTxRate = existing?.peakTxRate.orEmpty(),
                monitoringUpdatedAtMs = existing?.monitoringUpdatedAtMs ?: 0L,
                trafficSamplesCsv = existing?.trafficSamplesCsv.orEmpty(),
                createdAt = existing?.createdAt ?: now,
                updatedAt = now
            )
            val userKey = "pppoe_$key"
            val existingProfile = cur.profiles[userKey]
            val updatedProfiles = if (existingProfile != null) {
                cur.profiles + (userKey to existingProfile.copy(
                    customerName = saved.customerName,
                    subscriberId = saved.subscriberId,
                    linkedSubscriberKey = saved.subscriberKey,
                    phoneNumber = saved.phoneNumber,
                    packageName = saved.packageName,
                    monthlyFeeBdt = saved.monthlyFeeBdt,
                    dueAmountBdt = saved.dueAmountBdt,
                    billingCycle = saved.billingCycle,
                    connectionStatus = saved.connectionStatus,
                    updatedAt = now
                ))
            } else {
                cur.profiles
            }
            updateAndPersist {
                val updatedAuthKeys = if (it.hasAuthoritativeSync) {
                    it.authoritativeKeys + key
                } else {
                    it.authoritativeKeys
                }
                it.copy(
                    subscribers = it.subscribers + (key to saved),
                    profiles = updatedProfiles,
                    authoritativeKeys = updatedAuthKeys
                )
            }
            saved
        }
    }

    suspend fun markLocalSubscriberPaid(subscriberKey: String): SyncedSubscriber? {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return null
        return mutex.withLock {
            val now = nowTimestamp()
            val cur = state.value
            val existing = cur.subscribers[cleanKey] ?: return@withLock null
            val refreshedCycle = if (existing.billingCycle.contains("expired", ignoreCase = true)) {
                "Monthly • Due 10th"
            } else {
                existing.billingCycle
            }
            val updatedSub = existing.copy(
                dueAmountBdt = 0L,
                billingCycle = refreshedCycle,
                connectionStatus = ConnectionStatus.ACTIVE.name,
                rawPanelStatus = if (existing.rawPanelStatus.contains("inactive", ignoreCase = true) ||
                    existing.rawPanelStatus.contains("suspend", ignoreCase = true)
                ) "Active" else existing.rawPanelStatus,
                updatedAt = now
            )
            val userKey = "pppoe_$cleanKey"
            val existingProfile = cur.profiles[userKey]
            val updatedProfiles = if (existingProfile != null) {
                cur.profiles + (userKey to existingProfile.copy(
                    dueAmountBdt = 0L,
                    billingCycle = refreshedCycle,
                    connectionStatus = ConnectionStatus.ACTIVE.name,
                    updatedAt = now
                ))
            } else {
                cur.profiles
            }
            updateAndPersist {
                it.copy(
                    subscribers = it.subscribers + (cleanKey to updatedSub),
                    profiles = updatedProfiles
                )
            }
            updatedSub
        }
    }

    suspend fun updateLocalSubscriberStatus(
        subscriberKey: String,
        newStatus: ConnectionStatus
    ): SyncedSubscriber? {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return null
        return mutex.withLock {
            val now = nowTimestamp()
            val cur = state.value
            val existing = cur.subscribers[cleanKey] ?: return@withLock null
            val updatedSub = existing.copy(
                connectionStatus = newStatus.name,
                rawPanelStatus = when (newStatus) {
                    ConnectionStatus.SUSPENDED -> "Inactive"
                    ConnectionStatus.ACTIVE -> "Active"
                    ConnectionStatus.DUE -> existing.rawPanelStatus.ifBlank { "Active" }
                    ConnectionStatus.EXPIRED -> "Expired"
                    ConnectionStatus.UNKNOWN -> existing.rawPanelStatus.ifBlank { "Unknown" }
                },
                activeOnline = if (newStatus == ConnectionStatus.SUSPENDED || newStatus == ConnectionStatus.EXPIRED) false else existing.activeOnline,
                updatedAt = now
            )
            val userKey = "pppoe_$cleanKey"
            val existingProfile = cur.profiles[userKey]
            val updatedProfiles = if (existingProfile != null) {
                cur.profiles + (userKey to existingProfile.copy(
                    connectionStatus = newStatus.name,
                    updatedAt = now
                ))
            } else {
                cur.profiles
            }
            updateAndPersist {
                it.copy(
                    subscribers = it.subscribers + (cleanKey to updatedSub),
                    profiles = updatedProfiles
                )
            }
            updatedSub
        }
    }

    suspend fun pruneSubscribersNotIn(authoritativeKeys: Set<String>): Int {
        if (authoritativeKeys.isEmpty()) return 0
        return mutex.withLock {
            var pruned = 0
            updateAndPersist { cur ->
                val stale = cur.subscribers.keys.filter { it !in authoritativeKeys }
                if (stale.isEmpty()) return@updateAndPersist cur
                pruned = stale.size
                val remainingSubs = cur.subscribers.toMutableMap().apply {
                    stale.forEach { remove(it) }
                }
                val remainingProfiles = cur.profiles.toMutableMap().apply {
                    stale.forEach { remove("pppoe_$it") }
                }
                cur.copy(subscribers = remainingSubs, profiles = remainingProfiles)
            }
            pruned
        }
    }

    suspend fun clearLocalSubscriberLink(subscriberKey: String): SyncedSubscriber? {
        val cleanKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberKey)
        if (cleanKey.length < 2) return null
        return mutex.withLock {
            val now = nowTimestamp()
            val cur = state.value
            val existing = cur.subscribers[cleanKey] ?: return@withLock null
            val updatedSub = existing.copy(
                linkedUserId = "",
                updatedAt = now
            )
            updateAndPersist {
                it.copy(subscribers = it.subscribers + (cleanKey to updatedSub))
            }
            updatedSub
        }
    }

    suspend fun authenticateWithPppoe(
        pppoeUsername: String,
        pppoePassword: String
    ): Result<CustomerSession> {
        val trimmedUser = pppoeUsername.trim()
        val key = MainPanelDomBridge.normalizeSubscriberKey(trimmedUser)
        val trimmedPass = pppoePassword.trim()
        if (trimmedUser.length !in 2..40 || key.length < 2) {
            return Result.failure(IllegalArgumentException("Enter your valid PPPoE Username / Customer ID."))
        }
        if (trimmedPass.length !in 4..64) {
            return Result.failure(IllegalArgumentException("Enter your PPPoE Password (at least 4 characters)."))
        }

        val token = MainPanelDomBridge.computeClaimToken(key, trimmedPass)
        return mutex.withLock {
            val cur = state.value
            val subscriber = cur.subscribers[key]
                ?: return@withLock Result.failure(
                    IllegalArgumentException(
                        "PPPoE account not synced yet. Ask your ISP Admin to sync '$trimmedUser' in Cloud Panel -> Admin Sync."
                    )
                )

            if (subscriber.claimToken.isBlank()) {
                return@withLock Result.failure(
                    IllegalArgumentException(
                        "PPPoE account '${subscriber.subscriberId}' was auto-synced from Main Panel, but its PPPoE password is hidden by the Main Panel. Ask your ISP Admin to set a Portal Password in Cloud Panel -> Admin Sync."
                    )
                )
            }

            if (subscriber.claimToken != token) {
                return@withLock Result.failure(
                    IllegalArgumentException("Incorrect PPPoE Username or Password.")
                )
            }

            val session = CustomerSession(
                subscriberKey = subscriber.subscriberKey,
                subscriberId = subscriber.subscriberId,
                isCloudCustomTokenSession = false
            )
            val userKey = session.localUserId
            val now = nowTimestamp()
            val config = cur.ispConfig
            val existingProfile = cur.profiles[userKey]
            val profile = BillingProfile(
                userId = userKey,
                customerName = subscriber.customerName,
                subscriberId = subscriber.subscriberId,
                linkedSubscriberKey = subscriber.subscriberKey,
                phoneNumber = subscriber.phoneNumber,
                packageName = subscriber.packageName,
                monthlyFeeBdt = subscriber.monthlyFeeBdt,
                dueAmountBdt = subscriber.dueAmountBdt,
                billingCycle = subscriber.billingCycle,
                connectionStatus = subscriber.connectionStatus,
                bkashMerchantNumber = config?.bkashMerchantNumber?.takeIf { it.isNotBlank() }
                    ?: existingProfile?.bkashMerchantNumber.orEmpty(),
                nagadMerchantNumber = config?.nagadMerchantNumber?.takeIf { it.isNotBlank() }
                    ?: existingProfile?.nagadMerchantNumber.orEmpty(),
                rocketMerchantNumber = config?.rocketMerchantNumber?.takeIf { it.isNotBlank() }
                    ?: existingProfile?.rocketMerchantNumber.orEmpty(),
                createdAt = existingProfile?.createdAt ?: now,
                updatedAt = now
            )

            val updatedSub = subscriber.copy(linkedUserId = userKey, updatedAt = now)
            updateAndPersist { s ->
                s.copy(
                    activeSession = session,
                    subscribers = s.subscribers + (subscriber.subscriberKey to updatedSub),
                    profiles = s.profiles + (userKey to profile)
                )
            }
            Result.success(session)
        }
    }

    suspend fun saveBillingProfile(
        userId: String,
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
    ): Result<Unit> = runCatching {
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

        mutex.withLock {
            val now = nowTimestamp()
            updateAndPersist { cur ->
                val existing = cur.profiles[userId]
                val next = BillingProfile(
                    userId = userId,
                    customerName = trimmedName,
                    subscriberId = trimmedSubId,
                    linkedSubscriberKey = existing?.linkedSubscriberKey.orEmpty(),
                    phoneNumber = phoneNumber.trim(),
                    packageName = trimmedPkg,
                    monthlyFeeBdt = monthlyFeeBdt,
                    dueAmountBdt = dueAmountBdt,
                    billingCycle = trimmedCycle,
                    connectionStatus = connectionStatus.name,
                    bkashMerchantNumber = bkashMerchantNumber.trim(),
                    nagadMerchantNumber = nagadMerchantNumber.trim(),
                    rocketMerchantNumber = rocketMerchantNumber.trim(),
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now
                )
                cur.copy(profiles = cur.profiles + (userId to next))
            }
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
    ): Result<Unit> = runCatching {
        val trimmedSubId = subscriberId.trim()
        val trimmedTrx = CustomerPortalRepository.normalizeTrxId(transactionId)
        val trimmedSender = senderNumber.trim()
        val senderDigits = CustomerPortalRepository.normalizeAccountNumber(trimmedSender)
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

        mutex.withLock {
            val now = nowTimestamp()
            val payment = MfsPayment(
                id = UUID.randomUUID().toString().replace("-", "").take(20),
                userId = userId,
                subscriberId = trimmedSubId,
                gateway = gateway.name,
                amountBdt = amountBdt,
                transactionId = trimmedTrx,
                senderNumber = trimmedSender,
                billingMonth = trimmedMonth,
                paymentType = paymentType.name,
                status = PaymentStatus.SUBMITTED.name,
                note = trimmedNote,
                createdAt = now,
                updatedAt = now
            )
            updateAndPersist { cur ->
                cur.copy(payments = listOf(payment) + cur.payments)
            }
        }
    }

    suspend fun adminVerifyLocalPayment(payment: MfsPayment) {
        mutex.withLock {
            val now = nowTimestamp()
            updateAndPersist { cur ->
                val exists = cur.payments.any { it.id == payment.id }
                if (!exists) return@updateAndPersist cur
                val updatedList = cur.payments.map { item ->
                    if (item.id == payment.id) {
                        item.copy(status = PaymentStatus.VERIFIED.name, updatedAt = now)
                    } else {
                        item
                    }
                }
                applyCreditLocally(
                    cur.copy(payments = updatedList),
                    userId = payment.userId,
                    subscriberId = payment.subscriberId,
                    paidAmountBdt = payment.amountBdt,
                    now = now
                )
            }
        }
    }

    suspend fun adminRejectLocalPayment(payment: MfsPayment, reason: String) {
        val cleanReason = reason.trim().ifBlank { "TxnID did not match merchant statement." }.take(200)
        mutex.withLock {
            val now = nowTimestamp()
            updateAndPersist { cur ->
                val updatedList = cur.payments.map { item ->
                    if (item.id == payment.id && item.userId == payment.userId) {
                        item.copy(
                            status = PaymentStatus.REJECTED.name,
                            note = cleanReason,
                            updatedAt = now
                        )
                    } else {
                        item
                    }
                }
                cur.copy(payments = updatedList)
            }
        }
    }

    suspend fun deleteSubmittedPayment(userId: String, paymentId: String): Result<Unit> = runCatching {
        mutex.withLock {
            updateAndPersist { cur ->
                cur.copy(
                    payments = cur.payments.filterNot {
                        it.id == paymentId && it.userId == userId && it.status != PaymentStatus.VERIFIED.name
                    }
                )
            }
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
    ): Result<Unit> = runCatching {
        val trimmedSubId = subscriberId.trim()
        val trimmedPhone = phoneNumber.trim()
        val trimmedSubject = subject.trim()
        val trimmedDesc = description.trim()

        require(trimmedSubId.length in 2..40) { "PPPoE Username / Customer ID must be 2–40 characters." }
        require(trimmedPhone.length <= 20) { "Contact number is too long." }
        require(trimmedSubject.length in 3..100) { "Complaint subject must be 3–100 characters." }
        require(trimmedDesc.length in 5..500) { "Description must be 5–500 characters." }

        mutex.withLock {
            val now = nowTimestamp()
            val complaint = CustomerComplaint(
                id = UUID.randomUUID().toString().replace("-", "").take(20),
                userId = userId,
                subscriberId = trimmedSubId,
                phoneNumber = trimmedPhone,
                category = category.name,
                priority = priority.name,
                subject = trimmedSubject,
                description = trimmedDesc,
                status = ComplaintStatus.OPEN.name,
                createdAt = now,
                updatedAt = now
            )
            updateAndPersist { cur ->
                cur.copy(complaints = listOf(complaint) + cur.complaints)
            }
        }
    }

    suspend fun updateComplaintStatus(
        userId: String,
        complaintId: String,
        newStatus: ComplaintStatus
    ): Result<Unit> = runCatching {
        mutex.withLock {
            val now = nowTimestamp()
            updateAndPersist { cur ->
                val updated = cur.complaints.map { ticket ->
                    if (ticket.id == complaintId && ticket.userId == userId) {
                        ticket.copy(status = newStatus.name, updatedAt = now)
                    } else {
                        ticket
                    }
                }
                cur.copy(complaints = updated)
            }
        }
    }

    suspend fun deleteOpenComplaint(userId: String, complaintId: String): Result<Unit> = runCatching {
        mutex.withLock {
            updateAndPersist { cur ->
                cur.copy(
                    complaints = cur.complaints.filterNot {
                        it.id == complaintId && it.userId == userId && it.status == ComplaintStatus.OPEN.name
                    }
                )
            }
        }
    }

    private fun applyCreditLocally(
        cur: SnapshotState,
        userId: String,
        subscriberId: String,
        paidAmountBdt: Long,
        now: Timestamp
    ): SnapshotState {
        val profile = cur.profiles[userId]
        val updatedProfiles = if (profile != null) {
            val updatedDue = (profile.dueAmountBdt - paidAmountBdt).coerceAtLeast(0L)
            val updatedStatus = if (updatedDue == 0L) ConnectionStatus.ACTIVE.name else profile.connectionStatus
            val updatedCycle = if (updatedDue == 0L && profile.billingCycle.contains("expired", ignoreCase = true)) {
                "Monthly • Due 10th"
            } else {
                profile.billingCycle
            }
            cur.profiles + (userId to profile.copy(
                dueAmountBdt = updatedDue,
                billingCycle = updatedCycle,
                connectionStatus = updatedStatus,
                updatedAt = now
            ))
        } else {
            cur.profiles
        }

        val subKey = MainPanelDomBridge.normalizeSubscriberKey(subscriberId)
        val subscriber = cur.subscribers[subKey]
        val updatedSubs = if (subscriber != null) {
            val updatedSubDue = (subscriber.dueAmountBdt - paidAmountBdt).coerceAtLeast(0L)
            val updatedSubStatus = if (updatedSubDue == 0L) ConnectionStatus.ACTIVE.name else subscriber.connectionStatus
            val updatedSubCycle = if (updatedSubDue == 0L && subscriber.billingCycle.contains("expired", ignoreCase = true)) {
                "Monthly • Due 10th"
            } else {
                subscriber.billingCycle
            }
            cur.subscribers + (subKey to subscriber.copy(
                dueAmountBdt = updatedSubDue,
                billingCycle = updatedSubCycle,
                connectionStatus = updatedSubStatus,
                updatedAt = now
            ))
        } else {
            cur.subscribers
        }

        return cur.copy(profiles = updatedProfiles, subscribers = updatedSubs)
    }

    private fun updateAndPersist(transform: (SnapshotState) -> SnapshotState) {
        val prev = state.value
        val next = transform(prev)
        if (next == prev) return
        state.value = next
        writeToDisk(next)
    }

    private fun loadFromDisk(): SnapshotState {
        if (!storageFile.exists()) return SnapshotState()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            val session = root.optJSONObject("activeSession")?.let { s ->
                val key = s.optString("subscriberKey").trim()
                val id = s.optString("subscriberId").trim()
                if (key.isNotBlank() && id.isNotBlank()) {
                    CustomerSession(
                        subscriberKey = key,
                        subscriberId = id,
                        isCloudCustomTokenSession = s.optBoolean("isCloudCustomTokenSession", false)
                    )
                } else null
            }

            val ispConfig = root.optJSONObject("ispConfig")?.let { c ->
                IspPublicConfig(
                    ispName = c.optString("ispName", "Rocket Internet ISP"),
                    bkashMerchantNumber = c.optString("bkashMerchantNumber"),
                    nagadMerchantNumber = c.optString("nagadMerchantNumber"),
                    rocketMerchantNumber = c.optString("rocketMerchantNumber"),
                    supportNotice = c.optString("supportNotice"),
                    updatedByUid = c.optString("updatedByUid"),
                    createdAt = millisToTimestamp(c.optLong("createdAtMillis", 0L)),
                    updatedAt = millisToTimestamp(c.optLong("updatedAtMillis", 0L))
                )
            }

            val subscribers = mutableMapOf<String, SyncedSubscriber>()
            root.optJSONArray("subscribers")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = o.optString("subscriberKey")
                    val subId = o.optString("subscriberId")
                    if (key.isBlank() ||
                        MainPanelDomBridge.isJunkSubscriberIdentifier(key) ||
                        MainPanelDomBridge.isJunkSubscriberIdentifier(subId)
                    ) continue
                    subscribers[key] = SyncedSubscriber(
                        subscriberKey = key,
                        subscriberId = subId,
                        customerName = o.optString("customerName"),
                        phoneNumber = o.optString("phoneNumber"),
                        packageName = o.optString("packageName"),
                        monthlyFeeBdt = o.optLong("monthlyFeeBdt"),
                        dueAmountBdt = o.optLong("dueAmountBdt"),
                        billingCycle = o.optString("billingCycle", "Monthly • Due 10th"),
                        connectionStatus = o.optString("connectionStatus", ConnectionStatus.ACTIVE.name),
                        remainingDaysText = o.optString("remainingDaysText", ""),
                        remainingDaysCount = if (o.has("remainingDaysCount") && !o.isNull("remainingDaysCount")) o.optInt("remainingDaysCount") else null,
                        claimToken = o.optString("claimToken"),
                        linkedUserId = o.optString("linkedUserId"),
                        syncedByAdminUid = o.optString("syncedByAdminUid"),
                        rawPanelStatus = o.optString("rawPanelStatus"),
                        connectionDate = o.optString("connectionDate"),
                        address = o.optString("address"),
                        zoneArea = o.optString("zoneArea"),
                        subZoneBox = o.optString("subZoneBox"),
                        connectionType = o.optString("connectionType"),
                        ipAddress = o.optString("ipAddress"),
                        macAddress = o.optString("macAddress"),
                        activeOnline = o.optBoolean("activeOnline", false),
                        hasMonitoringSnapshot = o.optBoolean("hasMonitoringSnapshot", false),
                        monitoringStatus = o.optString("monitoringStatus"),
                        liveIp = o.optString("liveIp"),
                        uptime = o.optString("uptime"),
                        callerIdMac = o.optString("callerIdMac"),
                        rxRate = o.optString("rxRate"),
                        txRate = o.optString("txRate"),
                        rxTotal = o.optString("rxTotal"),
                        txTotal = o.optString("txTotal"),
                        nasInterface = o.optString("nasInterface"),
                        pingDetails = o.optString("pingDetails"),
                        peakRxRate = o.optString("peakRxRate"),
                        peakTxRate = o.optString("peakTxRate"),
                        monitoringUpdatedAtMs = o.optLong("monitoringUpdatedAtMs", 0L),
                        trafficSamplesCsv = o.optString("trafficSamplesCsv"),
                        createdAt = millisToTimestamp(o.optLong("createdAtMillis", 0L)),
                        updatedAt = millisToTimestamp(o.optLong("updatedAtMillis", 0L))
                    )
                }
            }

            val profiles = mutableMapOf<String, BillingProfile>()
            root.optJSONArray("profiles")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val uid = o.optString("userId")
                    if (uid.isBlank()) continue
                    profiles[uid] = BillingProfile(
                        userId = uid,
                        customerName = o.optString("customerName"),
                        subscriberId = o.optString("subscriberId"),
                        linkedSubscriberKey = o.optString("linkedSubscriberKey"),
                        phoneNumber = o.optString("phoneNumber"),
                        packageName = o.optString("packageName"),
                        monthlyFeeBdt = o.optLong("monthlyFeeBdt"),
                        dueAmountBdt = o.optLong("dueAmountBdt"),
                        billingCycle = o.optString("billingCycle", "Monthly • Due 10th"),
                        connectionStatus = o.optString("connectionStatus", ConnectionStatus.ACTIVE.name),
                        remainingDaysText = o.optString("remainingDaysText", ""),
                        remainingDaysCount = if (o.has("remainingDaysCount") && !o.isNull("remainingDaysCount")) o.optInt("remainingDaysCount") else null,
                        bkashMerchantNumber = o.optString("bkashMerchantNumber"),
                        nagadMerchantNumber = o.optString("nagadMerchantNumber"),
                        rocketMerchantNumber = o.optString("rocketMerchantNumber"),
                        createdAt = millisToTimestamp(o.optLong("createdAtMillis", 0L)),
                        updatedAt = millisToTimestamp(o.optLong("updatedAtMillis", 0L))
                    )
                }
            }

            val payments = mutableListOf<MfsPayment>()
            root.optJSONArray("payments")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    payments += MfsPayment(
                        id = o.optString("id"),
                        userId = o.optString("userId"),
                        subscriberId = o.optString("subscriberId"),
                        gateway = o.optString("gateway"),
                        amountBdt = o.optLong("amountBdt"),
                        transactionId = o.optString("transactionId"),
                        senderNumber = o.optString("senderNumber"),
                        billingMonth = o.optString("billingMonth"),
                        paymentType = o.optString("paymentType"),
                        status = o.optString("status"),
                        note = o.optString("note"),
                        createdAt = millisToTimestamp(o.optLong("createdAtMillis", 0L)),
                        updatedAt = millisToTimestamp(o.optLong("updatedAtMillis", 0L))
                    )
                }
            }

            val complaints = mutableListOf<CustomerComplaint>()
            root.optJSONArray("complaints")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    complaints += CustomerComplaint(
                        id = o.optString("id"),
                        userId = o.optString("userId"),
                        subscriberId = o.optString("subscriberId"),
                        phoneNumber = o.optString("phoneNumber"),
                        category = o.optString("category"),
                        priority = o.optString("priority"),
                        subject = o.optString("subject"),
                        description = o.optString("description"),
                        status = o.optString("status"),
                        createdAt = millisToTimestamp(o.optLong("createdAtMillis", 0L)),
                        updatedAt = millisToTimestamp(o.optLong("updatedAtMillis", 0L))
                    )
                }
            }

            val hasAuthoritativeSync = root.optBoolean("hasAuthoritativeSync", false)
            val authoritativeKeys = buildSet {
                root.optJSONArray("authoritativeKeys")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val k = arr.optString(i).trim()
                        if (k.length >= 2) add(k)
                    }
                }
            }

            SnapshotState(
                activeSession = session,
                ispConfig = ispConfig,
                subscribers = subscribers,
                profiles = profiles,
                payments = payments,
                complaints = complaints,
                hasAuthoritativeSync = hasAuthoritativeSync && authoritativeKeys.isNotEmpty(),
                authoritativeKeys = authoritativeKeys
            )
        }.getOrElse { SnapshotState() }
    }

    private fun writeToDisk(snap: SnapshotState) {
        runCatching {
            val root = JSONObject()
            snap.activeSession?.let { s ->
                root.put(
                    "activeSession",
                    JSONObject()
                        .put("subscriberKey", s.subscriberKey)
                        .put("subscriberId", s.subscriberId)
                        .put("isCloudCustomTokenSession", s.isCloudCustomTokenSession)
                )
            }
            snap.ispConfig?.let { c ->
                root.put(
                    "ispConfig",
                    JSONObject()
                        .put("ispName", c.ispName)
                        .put("bkashMerchantNumber", c.bkashMerchantNumber)
                        .put("nagadMerchantNumber", c.nagadMerchantNumber)
                        .put("rocketMerchantNumber", c.rocketMerchantNumber)
                        .put("supportNotice", c.supportNotice)
                        .put("updatedByUid", c.updatedByUid)
                        .put("createdAtMillis", timestampToMillis(c.createdAt))
                        .put("updatedAtMillis", timestampToMillis(c.updatedAt))
                )
            }

            val subArr = JSONArray()
            snap.subscribers.values.forEach { s ->
                subArr.put(
                    JSONObject()
                        .put("subscriberKey", s.subscriberKey)
                        .put("subscriberId", s.subscriberId)
                        .put("customerName", s.customerName)
                        .put("phoneNumber", s.phoneNumber)
                        .put("packageName", s.packageName)
                        .put("monthlyFeeBdt", s.monthlyFeeBdt)
                        .put("dueAmountBdt", s.dueAmountBdt)
                        .put("billingCycle", s.billingCycle)
                        .put("connectionStatus", s.connectionStatus)
                        .put("remainingDaysText", s.remainingDaysText)
                        .put("remainingDaysCount", s.remainingDaysCount)
                        .put("claimToken", s.claimToken)
                        .put("linkedUserId", s.linkedUserId)
                        .put("syncedByAdminUid", s.syncedByAdminUid)
                        .put("rawPanelStatus", s.rawPanelStatus)
                        .put("connectionDate", s.connectionDate)
                        .put("address", s.address)
                        .put("zoneArea", s.zoneArea)
                        .put("subZoneBox", s.subZoneBox)
                        .put("connectionType", s.connectionType)
                        .put("ipAddress", s.ipAddress)
                        .put("macAddress", s.macAddress)
                        .put("activeOnline", s.activeOnline)
                        .put("hasMonitoringSnapshot", s.hasMonitoringSnapshot)
                        .put("monitoringStatus", s.monitoringStatus)
                        .put("liveIp", s.liveIp)
                        .put("uptime", s.uptime)
                        .put("callerIdMac", s.callerIdMac)
                        .put("rxRate", s.rxRate)
                        .put("txRate", s.txRate)
                        .put("rxTotal", s.rxTotal)
                        .put("txTotal", s.txTotal)
                        .put("nasInterface", s.nasInterface)
                        .put("pingDetails", s.pingDetails)
                        .put("peakRxRate", s.peakRxRate)
                        .put("peakTxRate", s.peakTxRate)
                        .put("monitoringUpdatedAtMs", s.monitoringUpdatedAtMs)
                        .put("trafficSamplesCsv", s.trafficSamplesCsv)
                        .put("createdAtMillis", timestampToMillis(s.createdAt))
                        .put("updatedAtMillis", timestampToMillis(s.updatedAt))
                )
            }
            root.put("subscribers", subArr)

            val profArr = JSONArray()
            snap.profiles.values.forEach { p ->
                profArr.put(
                    JSONObject()
                        .put("userId", p.userId)
                        .put("customerName", p.customerName)
                        .put("subscriberId", p.subscriberId)
                        .put("linkedSubscriberKey", p.linkedSubscriberKey)
                        .put("phoneNumber", p.phoneNumber)
                        .put("packageName", p.packageName)
                        .put("monthlyFeeBdt", p.monthlyFeeBdt)
                        .put("dueAmountBdt", p.dueAmountBdt)
                        .put("billingCycle", p.billingCycle)
                        .put("connectionStatus", p.connectionStatus)
                        .put("remainingDaysText", p.remainingDaysText)
                        .put("remainingDaysCount", p.remainingDaysCount)
                        .put("bkashMerchantNumber", p.bkashMerchantNumber)
                        .put("nagadMerchantNumber", p.nagadMerchantNumber)
                        .put("rocketMerchantNumber", p.rocketMerchantNumber)
                        .put("createdAtMillis", timestampToMillis(p.createdAt))
                        .put("updatedAtMillis", timestampToMillis(p.updatedAt))
                )
            }
            root.put("profiles", profArr)

            val payArr = JSONArray()
            snap.payments.forEach { pay ->
                payArr.put(
                    JSONObject()
                        .put("id", pay.id)
                        .put("userId", pay.userId)
                        .put("subscriberId", pay.subscriberId)
                        .put("gateway", pay.gateway)
                        .put("amountBdt", pay.amountBdt)
                        .put("transactionId", pay.transactionId)
                        .put("senderNumber", pay.senderNumber)
                        .put("billingMonth", pay.billingMonth)
                        .put("paymentType", pay.paymentType)
                        .put("status", pay.status)
                        .put("note", pay.note)
                        .put("createdAtMillis", timestampToMillis(pay.createdAt))
                        .put("updatedAtMillis", timestampToMillis(pay.updatedAt))
                )
            }
            root.put("payments", payArr)

            val compArr = JSONArray()
            snap.complaints.forEach { comp ->
                compArr.put(
                    JSONObject()
                        .put("id", comp.id)
                        .put("userId", comp.userId)
                        .put("subscriberId", comp.subscriberId)
                        .put("phoneNumber", comp.phoneNumber)
                        .put("category", comp.category)
                        .put("priority", comp.priority)
                        .put("subject", comp.subject)
                        .put("description", comp.description)
                        .put("status", comp.status)
                        .put("createdAtMillis", timestampToMillis(comp.createdAt))
                        .put("updatedAtMillis", timestampToMillis(comp.updatedAt))
                )
            }
            root.put("complaints", compArr)
            root.put("hasAuthoritativeSync", snap.hasAuthoritativeSync)
            root.put("authoritativeKeys", JSONArray(snap.authoritativeKeys.toList()))

            storageFile.parentFile?.mkdirs()
            val tempFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tempFile.writeText(root.toString(), Charsets.UTF_8)
            if (!tempFile.renameTo(storageFile)) {
                storageFile.writeText(root.toString(), Charsets.UTF_8)
                tempFile.delete()
            }
        }
    }

    companion object {
        @Volatile
        private var instance: CustomerLocalBridgeStore? = null

        fun getInstance(context: Context): CustomerLocalBridgeStore {
            return instance ?: synchronized(this) {
                instance ?: CustomerLocalBridgeStore(
                    File(context.applicationContext.filesDir, "customer_portal_bridge.json")
                ).also { instance = it }
            }
        }

        private fun nowTimestamp(): Timestamp {
            val ms = System.currentTimeMillis()
            return Timestamp(ms / 1000L, ((ms % 1000L) * 1_000_000L).toInt())
        }

        private fun timestampToMillis(ts: Timestamp?): Long =
            ts?.toDate()?.time ?: System.currentTimeMillis()

        private fun millisToTimestamp(ms: Long): Timestamp? {
            if (ms <= 0L) return null
            return Timestamp(ms / 1000L, ((ms % 1000L) * 1_000_000L).toInt())
        }
    }
}
