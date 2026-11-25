package com.example

import com.example.admin.PppoeDashboardViewModel
import com.example.customer.BillingProfile
import com.example.customer.ComplaintCategory
import com.example.customer.ComplaintPriority
import com.example.customer.ComplaintStatus
import com.example.customer.ConnectionStatus
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.CustomerPortalRepository
import com.example.customer.CustomerPortalViewModel
import com.example.customer.IspPublicConfig
import com.example.customer.MainPanelDomBridge
import com.example.customer.MfsGateway
import com.example.customer.PaymentCategory
import com.example.customer.PaymentStatus
import com.example.customer.SyncedSubscriber
import com.google.firebase.Timestamp
import org.junit.Assert.assertFalse
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CustomerPortalLogicTest {

    @Test
    fun normalizeTrxId_trimsAndUppercases() {
        assertEquals("BK98XYZ12", CustomerPortalRepository.normalizeTrxId("  bk98xyz12 \n"))
        assertEquals("TX-12345", CustomerPortalRepository.normalizeTrxId("tx-12345"))
    }

    @Test
    fun normalizeAccountNumber_extractsDigitsOnly() {
        assertEquals("01712345678", CustomerPortalRepository.normalizeAccountNumber("+88 017-1234-5678".removePrefix("+88 ")))
        assertEquals("8801712345678", CustomerPortalRepository.normalizeAccountNumber("+880 1712-345678"))
        assertEquals("01811223344", CustomerPortalRepository.normalizeAccountNumber(" 01811 223 344 "))
    }

    @Test
    fun mainPanelDomBridge_normalizesKeysAndHashesClaimTokensDeterministically() {
        assertEquals("rahim_01", MainPanelDomBridge.normalizeSubscriberKey("  Rahim.01 "))
        assertEquals("client_204", MainPanelDomBridge.normalizeSubscriberKey("CLIENT@204"))

        val tokenA = MainPanelDomBridge.computeClaimToken("rahim_01", "Pass1234")
        val tokenB = MainPanelDomBridge.computeClaimToken("RAHIM_01", "Pass1234")
        val tokenWrong = MainPanelDomBridge.computeClaimToken("rahim_01", "WrongPass")

        assertEquals(64, tokenA.length)
        assertTrue(tokenA.matches(Regex("^[a-f0-9]{64}$")))
        assertEquals(tokenA, tokenB)
        assertNotEquals(tokenA, tokenWrong)
    }

    @Test
    fun mainPanelDomBridge_parsesCapturedWebViewJsonSafely() {
        val rawEvalResult = """"[{\"subscriberId\":\"karim_net\",\"customerName\":\"Karim Uddin\",\"phoneNumber\":\"01711223344\",\"packageName\":\"Rocket 40 Mbps\",\"monthlyFeeBdt\":1000,\"dueAmountBdt\":1000,\"connectionStatus\":\"DUE\"}]""""
        val parsed = MainPanelDomBridge.parseExtractedSubscribersJson(rawEvalResult)
        assertEquals(1, parsed.size)
        assertEquals("karim_net", parsed.first().subscriberId)
        assertEquals("Karim Uddin", parsed.first().customerName)
        assertEquals(1000L, parsed.first().dueAmountBdt)
        assertEquals(ConnectionStatus.DUE, parsed.first().connectionStatus)
    }

    @Test
    fun mergeSyncedBillingProfile_appliesNewerAdminSyncAndOfficialWallets() {
        val base = BillingProfile(
            userId = "uid1",
            customerName = "Karim",
            subscriberId = "karim_net",
            linkedSubscriberKey = "karim_net",
            packageName = "30 Mbps",
            monthlyFeeBdt = 800L,
            dueAmountBdt = 800L,
            connectionStatus = ConnectionStatus.DUE.name,
            updatedAt = Timestamp(100, 0)
        )
        val synced = SyncedSubscriber(
            subscriberKey = "karim_net",
            subscriberId = "karim_net",
            customerName = "Karim Uddin",
            packageName = "50 Mbps Fiber",
            monthlyFeeBdt = 1200L,
            dueAmountBdt = 1200L,
            connectionStatus = ConnectionStatus.DUE.name,
            updatedAt = Timestamp(200, 0)
        )
        val config = IspPublicConfig(
            bkashMerchantNumber = "01700000001",
            nagadMerchantNumber = "01800000002",
            rocketMerchantNumber = "01900000003"
        )

        val merged = CustomerPortalViewModel.mergeSyncedBillingProfile(base, synced, config)
        assertEquals("Karim Uddin", merged.customerName)
        assertEquals("50 Mbps Fiber", merged.packageName)
        assertEquals(1200L, merged.dueAmountBdt)
        assertEquals("01700000001", merged.bkashMerchantNumber)
        assertEquals("01800000002", merged.nagadMerchantNumber)
        assertEquals("01900000003", merged.rocketMerchantNumber)
    }

    @Test
    fun mfsGateway_instructionsMentionSendMoneyAndVerification() {
        MfsGateway.entries.forEach { gateway ->
            assertTrue(gateway.instructions.contains("Send Money"))
            assertTrue(gateway.instructions.contains("TxnID"))
        }
        assertEquals(MfsGateway.BKASH, MfsGateway.fromRaw("UNKNOWN"))
        assertEquals(MfsGateway.NAGAD, MfsGateway.fromRaw("NAGAD"))
        assertEquals(MfsGateway.ROCKET, MfsGateway.fromRaw("ROCKET"))
    }

    @Test
    fun billingProfile_merchantNumberForMatchesGateway() {
        val profile = BillingProfile(
            bkashMerchantNumber = "01700000001",
            nagadMerchantNumber = "01800000002",
            rocketMerchantNumber = "01900000003"
        )
        assertEquals("01700000001", profile.merchantNumberFor(MfsGateway.BKASH))
        assertEquals("01800000002", profile.merchantNumberFor(MfsGateway.NAGAD))
        assertEquals("01900000003", profile.merchantNumberFor(MfsGateway.ROCKET))
    }

    @Test
    fun statusEnums_fallbackGracefully() {
        assertEquals(PaymentStatus.SUBMITTED, PaymentStatus.fromRaw(null))
        assertEquals(PaymentStatus.VERIFIED, PaymentStatus.fromRaw("VERIFIED"))
        assertEquals("Paid / Verified", PaymentStatus.VERIFIED.label)

        assertEquals(ComplaintStatus.OPEN, ComplaintStatus.fromRaw("INVALID"))
        assertEquals(ComplaintStatus.RESOLVED, ComplaintStatus.fromRaw("RESOLVED"))

        assertEquals(ConnectionStatus.ACTIVE, ConnectionStatus.fromRaw(null))
        assertEquals(ConnectionStatus.DUE, ConnectionStatus.fromRaw("DUE"))
    }

    @Test
    fun localBridgeStore_authenticatesPppoe_clearsDueOnVerifiedTxn_andTracksComplaints() = runTest {
        val tempFile = File.createTempFile("bridge_test_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        store.mirrorIspPublicConfig(
            IspPublicConfig(
                ispName = "Rocket ISP",
                bkashMerchantNumber = "01711000001",
                nagadMerchantNumber = "01811000002",
                rocketMerchantNumber = "01911000003"
            )
        )
        val key = MainPanelDomBridge.normalizeSubscriberKey("karim_pppoe")
        val token = MainPanelDomBridge.computeClaimToken(key, "pass9999")
        store.mirrorSingleSubscriber(
            SyncedSubscriber(
                subscriberKey = key,
                subscriberId = "karim_pppoe",
                customerName = "Karim Mia",
                phoneNumber = "01712345678",
                packageName = "50 Mbps Fiber",
                monthlyFeeBdt = 1000L,
                dueAmountBdt = 1000L,
                connectionStatus = ConnectionStatus.DUE.name,
                claimToken = token
            )
        )

        val badLogin = store.authenticateWithPppoe("karim_pppoe", "wrongpass")
        assertTrue(badLogin.isFailure)

        val goodLogin = store.authenticateWithPppoe("karim_pppoe", "pass9999")
        assertTrue(goodLogin.isSuccess)
        val session = goodLogin.getOrThrow()
        assertEquals("pppoe_karim_pppoe", session.localUserId)

        val payRes = store.submitMfsPayment(
            userId = session.localUserId,
            subscriberId = session.subscriberId,
            gateway = MfsGateway.BKASH,
            amountBdt = 1000L,
            transactionId = "BK99TXN12",
            senderNumber = "01712345678",
            billingMonth = "November 2026",
            paymentType = PaymentCategory.MONTHLY_BILL,
            note = "Bill paid"
        )
        assertTrue(payRes.isSuccess)

        // Before Admin verifies, due balance must stay 1000 and status must remain SUBMITTED
        val pendingPayments = store.observePayments(session.localUserId).first()
        assertEquals(1, pendingPayments.size)
        assertEquals(PaymentStatus.SUBMITTED.name, pendingPayments.first().status)
        val profileBeforeVerify = store.observeBillingProfile(session.localUserId).first()
        assertEquals(1000L, profileBeforeVerify?.dueAmountBdt)

        // Rejected TxnID leaves due balance intact with rejection reason
        val bogusPay = store.submitMfsPayment(
            userId = session.localUserId,
            subscriberId = session.subscriberId,
            gateway = MfsGateway.BKASH,
            amountBdt = 1000L,
            transactionId = "BK00FAKE9",
            senderNumber = "01712345678",
            billingMonth = "November 2026",
            paymentType = PaymentCategory.MONTHLY_BILL,
            note = "Wrong ref"
        )
        assertTrue(bogusPay.isSuccess)
        val bogusRecord = store.observePayments(session.localUserId).first()
            .first { it.transactionId == "BK00FAKE9" }
        store.adminRejectLocalPayment(bogusRecord, "TxnID not found in statement")
        val afterReject = store.observePayments(session.localUserId).first()
            .first { it.id == bogusRecord.id }
        assertEquals(PaymentStatus.REJECTED.name, afterReject.status)
        assertEquals("TxnID not found in statement", afterReject.note)
        assertEquals(1000L, store.observeBillingProfile(session.localUserId).first()?.dueAmountBdt)

        // Only after Admin verifies does due clear to 0 and status become ACTIVE
        store.adminVerifyLocalPayment(pendingPayments.first())

        val updatedProfile = store.observeBillingProfile(session.localUserId).first()
        assertNotNull(updatedProfile)
        assertEquals(0L, updatedProfile!!.dueAmountBdt)
        assertEquals(ConnectionStatus.ACTIVE.name, updatedProfile.connectionStatus)
        val verifiedRecord = store.observePayments(session.localUserId).first()
            .first { it.id == pendingPayments.first().id }
        assertEquals(PaymentStatus.VERIFIED.name, verifiedRecord.status)

        val compRes = store.submitComplaint(
            userId = session.localUserId,
            subscriberId = session.subscriberId,
            phoneNumber = "01712345678",
            category = ComplaintCategory.SLOW_SPEED,
            priority = ComplaintPriority.URGENT,
            subject = "Slow speed at night",
            description = "Download speed drops below 5 Mbps after 9 PM."
        )
        assertTrue(compRes.isSuccess)

        val reloadedStore = CustomerLocalBridgeStore(tempFile)
        val reloadedComplaints = reloadedStore.observeComplaints(session.localUserId).first()
        assertEquals(1, reloadedComplaints.size)
        assertEquals(ComplaintStatus.OPEN.name, reloadedComplaints.first().status)
    }

    @Test
    fun autoSyncSnapshot_parsesWalletsAndSubscribers_preservesClaims_andAppliesUnclaimedPassword() = runTest {
        val rawPayload = """
            {
              "ispName": "Rocket Net ISP",
              "bkashNumber": "+8801711-223344",
              "nagadNumber": "01811223344",
              "rocketNumber": "01911223344",
              "sourceUrl": "https://rocketinternet.ispdigital.cloud/Client/Index",
              "subscribers": [
                {
                  "subscriberId": "rahim_fiber",
                  "customerName": "Rahim Mia",
                  "phoneNumber": "01712000111",
                  "packageName": "30 Mbps",
                  "monthlyFeeBdt": 800,
                  "dueAmountBdt": 800,
                  "connectionStatus": "DUE",
                  "pppoePassword": "secret789"
                },
                {
                  "subscriberId": "masked_user",
                  "customerName": "Masked User",
                  "phoneNumber": "01712000222",
                  "packageName": "50 Mbps",
                  "monthlyFeeBdt": 1200,
                  "dueAmountBdt": 0,
                  "connectionStatus": "ACTIVE",
                  "pppoePassword": "******"
                }
              ]
            }
        """.trimIndent()

        val snapshot = MainPanelDomBridge.parseAutoSyncSnapshotJson(rawPayload)
        assertNotNull(snapshot)
        assertEquals("01711223344", snapshot!!.bkashNumber)
        assertEquals("01811223344", snapshot.nagadNumber)
        assertEquals("01911223344", snapshot.rocketNumber)
        assertEquals(2, snapshot.subscribers.size)
        assertEquals("secret789", snapshot.subscribers[0].pppoePassword)
        assertEquals("", snapshot.subscribers[1].pppoePassword)

        val tempFile = File.createTempFile("auto_sync_test_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        val firstRes = store.applyAutoSyncSnapshot(snapshot)
        assertEquals(2, firstRes.totalSubscribersSynced)
        assertEquals(2, firstRes.newSubscribersAdded)
        assertTrue(firstRes.walletsUpdated)
        assertEquals(1, firstRes.subscribersNeedingPasswordCount)

        // Subscriber with exposed PPPoE password logs in immediately
        val rahimLogin = store.authenticateWithPppoe("rahim_fiber", "secret789")
        assertTrue(rahimLogin.isSuccess)

        // Masked subscriber cannot log in until Admin sets a portal password
        val maskedBefore = store.authenticateWithPppoe("masked_user", "portal123")
        assertTrue(maskedBefore.isFailure)
        assertTrue(maskedBefore.exceptionOrNull()?.message.orEmpty().contains("hidden by the Main Panel"))

        // Assigning batch portal password fixes only unclaimed subscribers while keeping rahim's password intact
        val updatedCount = store.applyPortalPasswordToUnclaimed("portal123")
        assertEquals(1, updatedCount)
        assertTrue(store.authenticateWithPppoe("masked_user", "portal123").isSuccess)
        assertTrue(store.authenticateWithPppoe("rahim_fiber", "secret789").isSuccess)

        // Subsequent Main Panel refresh without password must preserve existing claimTokens
        val refreshSnapshot = snapshot.copy(
            subscribers = snapshot.subscribers.map { it.copy(pppoePassword = "", dueAmountBdt = 1600L) }
        )
        store.applyAutoSyncSnapshot(refreshSnapshot)
        assertTrue(store.authenticateWithPppoe("rahim_fiber", "secret789").isSuccess)
        val updatedProfile = store.observeBillingProfile("pppoe_rahim_fiber").first()
        assertEquals(1600L, updatedProfile?.dueAmountBdt)
    }

    @Test
    fun defaultPppoePortalPassword_resolves1133_andEnablesImmediateLoginForAutoSyncedClients() = runTest {
        val defaultPin = MainPanelDomBridge.defaultPppoePortalPassword()
        assertEquals("1133", defaultPin)

        val rawPayload = """
            {
              "ispName": "Rocket Net ISP",
              "sourceUrl": "https://rocketinternet.ispdigital.cloud/Client/Index",
              "subscribers": [
                {
                  "subscriberId": "SL-120",
                  "customerName": "Hasan Ali",
                  "phoneNumber": "01712000333",
                  "packageName": "30 Mbps",
                  "monthlyFeeBdt": 800,
                  "dueAmountBdt": 800,
                  "connectionStatus": "DUE",
                  "pppoePassword": ""
                },
                {
                  "subscriberId": "SL-161",
                  "customerName": "Nadia Akter",
                  "phoneNumber": "01712000444",
                  "packageName": "50 Mbps",
                  "monthlyFeeBdt": 1200,
                  "dueAmountBdt": 0,
                  "connectionStatus": "ACTIVE",
                  "pppoePassword": "customPass99"
                }
              ]
            }
        """.trimIndent()

        val snapshot = MainPanelDomBridge.parseAutoSyncSnapshotJson(rawPayload)!!
        val tempFile = File.createTempFile("default_1133_test_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        // Simulate legacy cached subscriber without claimToken before upgrade
        store.mirrorSingleSubscriber(
            SyncedSubscriber(
                subscriberKey = MainPanelDomBridge.normalizeSubscriberKey("SL-50"),
                subscriberId = "SL-50",
                customerName = "Legacy Cached Client",
                packageName = "20 Mbps",
                monthlyFeeBdt = 600L,
                dueAmountBdt = 600L,
                connectionStatus = ConnectionStatus.DUE.name,
                claimToken = ""
            )
        )

        // Applying auto-sync with default fallback unlocks SL-120 immediately while keeping SL-161's custom pass
        val applyResult = store.applyAutoSyncSnapshot(snapshot, fallbackPortalPassword = defaultPin)
        assertEquals(2, applyResult.totalSubscribersSynced)
        assertTrue(store.authenticateWithPppoe("SL-120", "1133").isSuccess)
        assertTrue(store.authenticateWithPppoe("SL-120", "9999").isFailure)
        assertTrue(store.authenticateWithPppoe("SL-161", "customPass99").isSuccess)
        assertTrue(store.authenticateWithPppoe("SL-161", "1133").isFailure)

        // Startup unclaimed backfill upgrades legacy SL-50 to 1133
        val upgradedLegacy = store.applyPortalPasswordToUnclaimed(defaultPin)
        assertEquals(1, upgradedLegacy)
        assertTrue(store.authenticateWithPppoe("SL-50", "1133").isSuccess)
    }

    @Test
    fun dashboardFilterAndDefaultPasswordDetection_filtersByUsernameIdStatus_andMatches1133() {
        val defaultKey = MainPanelDomBridge.normalizeSubscriberKey("SL-120")
        val defaultSub = SyncedSubscriber(
            subscriberKey = defaultKey,
            subscriberId = "SL-120",
            customerName = "Hasan Ali",
            phoneNumber = "01712000333",
            packageName = "30 Mbps",
            monthlyFeeBdt = 800L,
            dueAmountBdt = 800L,
            connectionStatus = ConnectionStatus.DUE.name,
            claimToken = MainPanelDomBridge.computeClaimToken(defaultKey, "1133")
        )
        val customPassSub = SyncedSubscriber(
            subscriberKey = "karim_fiber",
            subscriberId = "karim_fiber",
            customerName = "Karim Mia",
            phoneNumber = "01811000222",
            packageName = "50 Mbps",
            monthlyFeeBdt = 1200L,
            dueAmountBdt = 0L,
            connectionStatus = ConnectionStatus.ACTIVE.name,
            claimToken = MainPanelDomBridge.computeClaimToken("karim_fiber", "custom99")
        )
        val suspendedSub = SyncedSubscriber(
            subscriberKey = "sl-54",
            subscriberId = "SL-54",
            customerName = "Tariq Hasan",
            phoneNumber = "01911000555",
            packageName = "20 Mbps",
            monthlyFeeBdt = 600L,
            dueAmountBdt = 1200L,
            connectionStatus = ConnectionStatus.SUSPENDED.name,
            claimToken = ""
        )

        val list = listOf(defaultSub, customPassSub, suspendedSub)

        // Filter by account ID / normalized key (case-insensitive & hyphen/underscore tolerant)
        val byAccountId = PppoeDashboardViewModel.filterSubscribers(list, "sl-120")
        assertEquals(listOf(defaultSub), byAccountId)

        // Filter by partial username
        val byUsername = PppoeDashboardViewModel.filterSubscribers(list, "karim")
        assertEquals(listOf(customPassSub), byUsername)

        // Filter by package name
        val byPackage = PppoeDashboardViewModel.filterSubscribers(list, "50 Mbps")
        assertEquals(listOf(customPassSub), byPackage)

        // Combined query + status filter
        val byDueOnly = PppoeDashboardViewModel.filterSubscribers(list, "sl", ConnectionStatus.DUE)
        assertEquals(listOf(defaultSub), byDueOnly)

        // Default '1133' password indicator matches defaultSub & blank-token suspendedSub, not customPassSub
        assertTrue(PppoeDashboardViewModel.usesDefaultPortalPassword(defaultSub, "1133"))
        assertTrue(PppoeDashboardViewModel.usesDefaultPortalPassword(suspendedSub, "1133"))
        assertFalse(PppoeDashboardViewModel.usesDefaultPortalPassword(customPassSub, "1133"))
    }

    @Test
    fun mainPanelDomBridge_prioritizesIdIpColumn_cleansTokens_andRejectsJunkRows() {
        // ID/IP must beat SL, C.Code, Client Name, Status
        assertEquals(
            2,
            MainPanelDomBridge.selectIdColumnIndex(
                listOf("SL", "C.Code", "ID/IP", "Client Name", "Mobile", "Package", "Bill")
            )
        )
        assertEquals(
            1,
            MainPanelDomBridge.selectIdColumnIndex(
                listOf("#", "PPPoE Username", "Customer Name", "Due")
            )
        )
        assertEquals(
            3,
            MainPanelDomBridge.selectIdColumnIndex(
                listOf("S.L", "Code", "Phone", "ID / IP", "Status")
            )
        )

        // Clean PPPoE extraction from mixed ID/IP cells
        assertEquals("rahim_01", MainPanelDomBridge.extractCleanIdIpToken("rahim_01 / 10.10.2.5"))
        assertEquals("rahim_01", MainPanelDomBridge.extractCleanIdIpToken("rahim_01\n10.10.2.5"))
        assertEquals("rahim_01", MainPanelDomBridge.extractCleanIdIpToken("rahim_01 (10.10.2.5)"))
        assertEquals("rahim_01", MainPanelDomBridge.extractCleanIdIpToken("rahim_01 10.10.2.5"))
        assertEquals("103.85.12.40", MainPanelDomBridge.extractCleanIdIpToken("103.85.12.40"))
        assertEquals("", MainPanelDomBridge.extractCleanIdIpToken("Total"))
        assertEquals("", MainPanelDomBridge.extractCleanIdIpToken("S.L"))

        // Auto-sync JSON parser strips junk summary rows and preserves valid ID/IP + billingCycle
        val payload = """
            {
              "ispName": "Rocket Net ISP",
              "subscribers": [
                { "subscriberId": "Total", "customerName": "Total", "monthlyFeeBdt": 50000 },
                { "subscriberId": "SL", "customerName": "SL", "monthlyFeeBdt": 0 },
                {
                  "subscriberId": "sumon_fiber\n10.10.5.12",
                  "customerName": "Sumon Mia",
                  "phoneNumber": "01715000111",
                  "packageName": "40 Mbps",
                  "monthlyFeeBdt": 1000,
                  "dueAmountBdt": 1000,
                  "billingCycle": "Exp: 2026-12-10",
                  "connectionStatus": "DUE",
                  "pppoePassword": ""
                }
              ]
            }
        """.trimIndent()
        val snapshot = MainPanelDomBridge.parseAutoSyncSnapshotJson(payload)!!
        assertEquals(1, snapshot.subscribers.size)
        assertEquals("sumon_fiber", snapshot.subscribers.first().subscriberId)
        assertEquals("Exp: 2026-12-10", snapshot.subscribers.first().billingCycle)
    }

    @Test
    fun localBridgeStore_dashboardCrudMarkPaidStatusUpdate_andIdIp1133LoginWorkEndToEnd() = runTest {
        val tempFile = File.createTempFile("dashboard_crud_test_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        // Create subscriber directly from Dashboard with default '1133'
        val createdRes = store.upsertLocalSubscriber(
            subscriberId = "jamal_pppoe",
            pppoePassword = MainPanelDomBridge.defaultPppoePortalPassword(),
            customerName = "Jamal Uddin",
            phoneNumber = "01719000111",
            packageName = "50 Mbps Fiber",
            monthlyFeeBdt = 1200L,
            dueAmountBdt = 1200L,
            billingCycle = "Monthly • Due 10th",
            connectionStatus = ConnectionStatus.DUE
        )
        assertTrue(createdRes.isSuccess)
        val created = createdRes.getOrThrow()
        assertEquals("jamal_pppoe", created.subscriberId)
        assertEquals(1200L, created.dueAmountBdt)

        // Customer logs in immediately using ID/IP + '1133'
        val loginRes = store.authenticateWithPppoe("jamal_pppoe", "1133")
        assertTrue(loginRes.isSuccess)

        // Admin marks bill paid -> due becomes 0 and status becomes ACTIVE in both subscriber & profile
        val paidSub = store.markLocalSubscriberPaid(created.subscriberKey)
        assertNotNull(paidSub)
        assertEquals(0L, paidSub!!.dueAmountBdt)
        assertEquals(ConnectionStatus.ACTIVE.name, paidSub.connectionStatus)
        val profileAfterPay = store.observeBillingProfile("pppoe_jamal_pppoe").first()
        assertEquals(0L, profileAfterPay?.dueAmountBdt)
        assertEquals(ConnectionStatus.ACTIVE.name, profileAfterPay?.connectionStatus)

        // Admin toggles connection status to SUSPENDED
        val suspendedSub = store.updateLocalSubscriberStatus(created.subscriberKey, ConnectionStatus.SUSPENDED)
        assertNotNull(suspendedSub)
        assertEquals(ConnectionStatus.SUSPENDED.name, suspendedSub!!.connectionStatus)
    }

    @Test
    fun buildAutoSyncSnapshotJs_withForceRefetch_usesNoStoreAndRefetchesCurrentUrl() {
        val script = MainPanelDomBridge.buildAutoSyncSnapshotJs(
            includeSameOriginDiscovery = true,
            forceRefetchCurrentUrl = true
        )
        assertTrue(script.contains("cache: 'no-store'"))
        assertTrue(script.contains("discoveredUrls.push(window.location.href)"))
        assertTrue(script.contains("!true"))
    }

    @Test
    fun dashboardViewModel_refreshFromPanel_reloadsSubscribersAndResetsRefreshingState() = runTest {
        val tempFile = File.createTempFile("dashboard_refresh_test_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)
        val viewModel = PppoeDashboardViewModel(localStore = store, adminSyncRepository = null)

        var panelCallbackInvoked = false
        viewModel.refreshFromPanel {
            panelCallbackInvoked = true
            store.upsertLocalSubscriber(
                subscriberId = "sl-201",
                pppoePassword = MainPanelDomBridge.defaultPppoePortalPassword(),
                customerName = "Refreshed Client",
                phoneNumber = "01711223399",
                packageName = "50 Mbps",
                monthlyFeeBdt = 1200L,
                dueAmountBdt = 1200L,
                billingCycle = "Monthly • Due 10th",
                connectionStatus = ConnectionStatus.DUE
            )
            com.example.admin.PanelRefreshOutcome(panelSyncedCount = 1)
        }

        // Pump both IO background dispatcher and Robolectric MainLooper until refreshFromPanel completes
        var attempts = 0
        while (attempts < 80 && (!panelCallbackInvoked || viewModel.isRefreshing.value)) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                Thread.sleep(20L)
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            attempts++
        }

        assertTrue(panelCallbackInvoked)
        assertFalse(viewModel.isRefreshing.value)
        val synced = viewModel.uiState.first { it.totalCount == 1 }
        assertEquals("sl-201", synced.allSubscribers.first().subscriberId)
    }

    @Test
    fun dashboardFilter_togglesBetweenActiveSuspendedExpired_andDetectsExpiryDates() = runTest {
        val tempFile = File.createTempFile("dashboard_filter_toggle_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        // Active (future expiry)
        store.upsertLocalSubscriber(
            subscriberId = "active_user",
            pppoePassword = "1133",
            customerName = "Active Client",
            phoneNumber = "01711000001",
            packageName = "50 Mbps",
            monthlyFeeBdt = 1200L,
            dueAmountBdt = 0L,
            billingCycle = "Exp: 2099-12-31",
            connectionStatus = ConnectionStatus.ACTIVE
        )
        // Suspended (not expired)
        store.upsertLocalSubscriber(
            subscriberId = "suspended_user",
            pppoePassword = "1133",
            customerName = "Suspended Client",
            phoneNumber = "01711000002",
            packageName = "30 Mbps",
            monthlyFeeBdt = 800L,
            dueAmountBdt = 800L,
            billingCycle = "Monthly • Due 10th",
            connectionStatus = ConnectionStatus.SUSPENDED
        )
        // Expired by past date
        store.upsertLocalSubscriber(
            subscriberId = "expired_date_user",
            pppoePassword = "1133",
            customerName = "Past Date Client",
            phoneNumber = "01711000003",
            packageName = "25 Mbps",
            monthlyFeeBdt = 700L,
            dueAmountBdt = 700L,
            billingCycle = "Exp: 2020-01-15",
            connectionStatus = ConnectionStatus.DUE
        )
        // Expired by explicit label
        store.upsertLocalSubscriber(
            subscriberId = "expired_label_user",
            pppoePassword = "1133",
            customerName = "Label Expired Client",
            phoneNumber = "01711000004",
            packageName = "40 Mbps",
            monthlyFeeBdt = 1000L,
            dueAmountBdt = 1000L,
            billingCycle = "Expired",
            connectionStatus = ConnectionStatus.SUSPENDED
        )

        val viewModel = PppoeDashboardViewModel(localStore = store, adminSyncRepository = null)
        val collectJob = backgroundScope.launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            viewModel.uiState.collect {}
        }

        suspend fun awaitState(predicate: (com.example.admin.PppoeDashboardUiState) -> Boolean): com.example.admin.PppoeDashboardUiState {
            var attempts = 0
            while (attempts < 80 && !predicate(viewModel.uiState.value)) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    Thread.sleep(15L)
                }
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                attempts++
            }
            return viewModel.uiState.value
        }

        val initial = awaitState { it.totalCount == 4 }
        assertEquals(4, initial.totalCount)
        assertEquals(1, initial.activeCount)
        assertEquals(2, initial.suspendedCount)
        assertEquals(2, initial.expiredCount)
        assertEquals(1, initial.dueCount)
        assertEquals(4, initial.filteredSubscribers.size)

        // Toggle Active
        viewModel.selectAccountFilter(com.example.admin.PppoeAccountFilter.ACTIVE)
        val activeState = awaitState {
            it.selectedFilter == com.example.admin.PppoeAccountFilter.ACTIVE && it.filteredSubscribers.size == 1
        }
        assertEquals(com.example.admin.PppoeAccountFilter.ACTIVE, activeState.selectedFilter)
        assertEquals("active_user", activeState.filteredSubscribers.first().subscriberId)

        // Toggle Suspended
        viewModel.selectAccountFilter(com.example.admin.PppoeAccountFilter.SUSPENDED)
        val suspendedState = awaitState {
            it.selectedFilter == com.example.admin.PppoeAccountFilter.SUSPENDED && it.filteredSubscribers.size == 2
        }
        assertEquals(
            setOf("suspended_user", "expired_label_user"),
            suspendedState.filteredSubscribers.map { it.subscriberId }.toSet()
        )

        // Toggle Expired
        viewModel.selectAccountFilter(com.example.admin.PppoeAccountFilter.EXPIRED)
        val expiredState = awaitState {
            it.selectedFilter == com.example.admin.PppoeAccountFilter.EXPIRED && it.filteredSubscribers.size == 2
        }
        assertEquals(
            setOf("expired_date_user", "expired_label_user"),
            expiredState.filteredSubscribers.map { it.subscriberId }.toSet()
        )

        // Tapping the same filter again toggles back to ALL
        viewModel.selectAccountFilter(com.example.admin.PppoeAccountFilter.EXPIRED)
        val toggledBack = awaitState {
            it.selectedFilter == com.example.admin.PppoeAccountFilter.ALL && it.filteredSubscribers.size == 4
        }
        assertEquals(com.example.admin.PppoeAccountFilter.ALL, toggledBack.selectedFilter)
        assertEquals(4, toggledBack.filteredSubscribers.size)
        collectJob.cancel()
    }

    @Test
    fun mainPanelDomBridge_sl110TokenMatchesSingleColonSha256_andMergeAlwaysAppliesAuthoritativeDue() {
        val key = MainPanelDomBridge.normalizeSubscriberKey("SL@110")
        assertEquals("sl_110", key)
        val expectedDigest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("sl_110:1133".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals(expectedDigest, MainPanelDomBridge.computeClaimToken("SL@110", "1133"))

        val newerLocalBase = BillingProfile(
            userId = "uid1",
            customerName = "Customer",
            subscriberId = "SL@110",
            linkedSubscriberKey = "sl_110",
            packageName = "50 Mbps",
            monthlyFeeBdt = 1000L,
            dueAmountBdt = 1000L,
            connectionStatus = ConnectionStatus.DUE.name,
            updatedAt = Timestamp(9000L, 0)
        )
        val syncedCleared = SyncedSubscriber(
            subscriberKey = "sl_110",
            subscriberId = "SL@110",
            customerName = "Customer",
            packageName = "50 Mbps",
            monthlyFeeBdt = 1000L,
            dueAmountBdt = 0L,
            connectionStatus = ConnectionStatus.ACTIVE.name,
            updatedAt = Timestamp(1000L, 0)
        )
        val merged = CustomerPortalViewModel.mergeSyncedBillingProfile(newerLocalBase, syncedCleared, null)
        assertEquals(0L, merged.dueAmountBdt)
        assertEquals(ConnectionStatus.ACTIVE.name, merged.connectionStatus)
    }

    @Test
    fun localBridgeStore_clearLocalSubscriberLink_resetsLinkedUidWhileKeepingAccount() = runTest {
        val tempFile = File.createTempFile("clear_link_test_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        store.mirrorSingleSubscriber(
            SyncedSubscriber(
                subscriberKey = "sl_110",
                subscriberId = "SL@110",
                customerName = "Client 110",
                packageName = "50 Mbps",
                monthlyFeeBdt = 1000L,
                dueAmountBdt = 500L,
                connectionStatus = ConnectionStatus.DUE.name,
                claimToken = MainPanelDomBridge.computeClaimToken("sl_110", "1133"),
                linkedUserId = "old_google_uid"
            )
        )
        assertEquals("old_google_uid", store.getLocalSubscribersSnapshot().first().linkedUserId)

        val cleared = store.clearLocalSubscriberLink("sl_110")
        assertNotNull(cleared)
        assertEquals("", cleared!!.linkedUserId)
        assertEquals("SL@110", cleared.subscriberId)
        assertEquals(500L, cleared.dueAmountBdt)
    }

    @Test
    fun mainViewModel_tracksRealtimeConnectivityAndCloudSyncStatusTransitions() = runTest {
        val onlineFlow = kotlinx.coroutines.flow.MutableStateFlow(true)
        val transportFlow = kotlinx.coroutines.flow.MutableStateFlow("Wi-Fi")
        val fakeConnectivity = object : com.example.network.ConnectivityObserver {
            override val isOnline: kotlinx.coroutines.flow.StateFlow<Boolean> = onlineFlow
            override val transportLabel: kotlinx.coroutines.flow.StateFlow<String> = transportFlow
            override fun checkNow(): Boolean = onlineFlow.value
            override fun unregister() {}
        }

        val tempFile = File.createTempFile("main_vm_status_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        val viewModel = com.example.ui.MainViewModel(
            connectivityObserver = fakeConnectivity,
            localBridgeStoreProvider = { store },
            adminSyncRepositoryProvider = null
        )

        suspend fun awaitVm(predicate: (com.example.ui.MainUiState) -> Boolean): com.example.ui.MainUiState {
            var attempts = 0
            while (attempts < 80 && !predicate(viewModel.uiState.value)) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    Thread.sleep(15L)
                }
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                attempts++
            }
            return viewModel.uiState.value
        }

        val initial = awaitVm { it.networkTransportLabel == "Wi-Fi" }
        assertTrue(initial.isOnline)
        assertEquals("Wi-Fi", initial.networkTransportLabel)
        assertEquals(com.example.ui.CloudPanelSyncStatus.IDLE, initial.cloudSyncStatus)

        // Auto-sync payload drives SYNCED state and updates lastSyncedAtMillis
        viewModel.onMainPanelAutoSyncPayload(
            """
                {
                  "ispName": "SL Network",
                  "subscribers": [
                    {
                      "subscriberId": "SL@110",
                      "customerName": "Client 110",
                      "packageName": "50 Mbps",
                      "monthlyFeeBdt": 1000,
                      "dueAmountBdt": 1000,
                      "connectionStatus": "DUE",
                      "pppoePassword": ""
                    }
                  ]
                }
            """.trimIndent()
        )
        val afterSync = awaitVm {
            it.cloudSyncStatus == com.example.ui.CloudPanelSyncStatus.SYNCED && it.autoSyncedCount == 1
        }
        assertNotNull(afterSync.lastSyncedAtMillis)
        assertEquals(1, afterSync.autoSyncedCount)

        // Main frame error transitions cloud sync status to ERROR when online
        viewModel.onMainFrameError(-2, "ERR_CONNECTION_TIMED_OUT", "https://rocketinternet.ispdigital.cloud/")
        val afterError = awaitVm { it.cloudSyncStatus == com.example.ui.CloudPanelSyncStatus.ERROR }
        assertEquals("ERR_CONNECTION_TIMED_OUT", afterError.cloudSyncError)

        // Network drop transitions to OFFLINE & Offline transport label
        onlineFlow.value = false
        transportFlow.value = "Offline"
        val offlineState = awaitVm {
            !it.isOnline && it.cloudSyncStatus == com.example.ui.CloudPanelSyncStatus.OFFLINE
        }
        assertEquals("Offline", offlineState.networkTransportLabel)

        // Recover on Mobile Data transitions back online and clears error
        onlineFlow.value = true
        transportFlow.value = "Mobile Data"
        val recoveredState = awaitVm {
            it.isOnline &&
                it.networkTransportLabel == "Mobile Data" &&
                it.cloudSyncStatus == com.example.ui.CloudPanelSyncStatus.SYNCED
        }
        assertTrue(recoveredState.isOnline)
    }
}
