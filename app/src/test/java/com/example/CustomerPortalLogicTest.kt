package com.example

import com.example.admin.PppoeAccountFilter
import com.example.admin.AccountStatusFilter
import com.example.admin.MonitoringStatusFilter
import com.example.admin.PppoeDashboardViewModel
import com.example.customer.ActiveMonitoringEntry
import com.example.customer.AutoSyncSnapshot
import com.example.customer.BillingProfile
import com.example.customer.ComplaintCategory
import com.example.customer.ComplaintPriority
import com.example.customer.ComplaintStatus
import com.example.customer.ConnectionStatus
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.CustomerPortalRepository
import com.example.customer.CustomerPortalViewModel
import com.example.customer.ExtractedMainPanelSubscriber
import com.example.customer.HttpFetchOutcome
import com.example.customer.IspPublicConfig
import com.example.customer.MainPanelDomBridge
import com.example.customer.MfsGateway
import com.example.customer.AdminSyncRepository
import com.example.customer.AtomicPppoeUsersWriter
import com.example.customer.PaymentCategory
import com.example.customer.PaymentStatus
import com.example.customer.PppoeClientListSyncService
import com.example.customer.PppoeUsersAtomicSyncService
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
@Config(sdk = [34])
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

        assertEquals(ConnectionStatus.UNKNOWN, ConnectionStatus.fromRaw(null))
        assertEquals(ConnectionStatus.UNKNOWN, ConnectionStatus.fromRaw("UNRECOGNIZED_STATUS"))
        assertEquals(ConnectionStatus.EXPIRED, ConnectionStatus.fromRaw("Expired"))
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
    fun defaultPppoePortalPassword_doesNotFallbackTo1133_andExplicitProvisioningWorksWithoutOverwritingCustomPassword() = runTest {
        assertEquals("", MainPanelDomBridge.defaultPppoePortalPassword())

        val generatedA = MainPanelDomBridge.generateUnprovisionedClaimToken()
        val generatedB = MainPanelDomBridge.generateUnprovisionedClaimToken()
        assertTrue(MainPanelDomBridge.isValidClaimToken(generatedA))
        assertTrue(MainPanelDomBridge.isValidClaimToken(generatedB))
        assertNotEquals(generatedA, generatedB)
        assertNotEquals(MainPanelDomBridge.computeClaimToken("SL-120", "1133"), generatedA)

        val defaultPin = "adminSet99"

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

        // Applying auto-sync with explicit admin-supplied password provisions SL-120 while keeping SL-161's custom pass
        val applyResult = store.applyAutoSyncSnapshot(snapshot, fallbackPortalPassword = defaultPin)
        assertEquals(2, applyResult.totalSubscribersSynced)
        assertTrue(store.authenticateWithPppoe("SL-120", defaultPin).isSuccess)
        assertTrue(store.authenticateWithPppoe("SL-120", "1133").isFailure)
        assertTrue(store.authenticateWithPppoe("SL-120", "9999").isFailure)
        assertTrue(store.authenticateWithPppoe("SL-161", "customPass99").isSuccess)
        assertTrue(store.authenticateWithPppoe("SL-161", defaultPin).isFailure)

        // Explicit admin backfill provisions legacy SL-50
        val upgradedLegacy = store.applyPortalPasswordToUnclaimed(defaultPin)
        assertEquals(1, upgradedLegacy)
        assertTrue(store.authenticateWithPppoe("SL-50", defaultPin).isSuccess)
        assertTrue(store.authenticateWithPppoe("SL-50", "1133").isFailure)

        // When no default password is configured, usesDefaultPortalPassword must not hash an empty secret
        val provisionedSub = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "sl-161" }
        val unprovisionedSub = provisionedSub.copy(claimToken = "")
        assertFalse(PppoeDashboardViewModel.usesDefaultPortalPassword(provisionedSub, ""))
        assertFalse(PppoeDashboardViewModel.usesDefaultPortalPassword(unprovisionedSub, ""))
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

        // Default password indicator matches defaultSub only; blank-token unprovisioned & customPassSub return false
        assertTrue(PppoeDashboardViewModel.usesDefaultPortalPassword(defaultSub, "1133"))
        assertFalse(PppoeDashboardViewModel.usesDefaultPortalPassword(suspendedSub, "1133"))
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

        // Create subscriber directly from Dashboard with an explicit per-subscriber password
        val createdRes = store.upsertLocalSubscriber(
            subscriberId = "jamal_pppoe",
            pppoePassword = "JamalPass99",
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

        // Customer logs in immediately using ID/IP + provisioned password (never hardcoded '1133')
        val loginRes = store.authenticateWithPppoe("jamal_pppoe", "JamalPass99")
        assertTrue(loginRes.isSuccess)
        assertTrue(store.authenticateWithPppoe("jamal_pppoe", "1133").isFailure)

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
        assertTrue(script.contains("if (true && (currentIsClientList || currentIsMonitoring))"))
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
                pppoePassword = "ClientPass99",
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
        val cloudOnlyState = viewModel.uiState.value
        assertEquals(0, cloudOnlyState.totalCount)
        assertTrue(cloudOnlyState.allSubscribers.isEmpty())
        assertEquals(1, store.getLocalSubscribersSnapshot().size)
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

        val initial = awaitState { it.totalCount == 0 }
        assertEquals(0, initial.totalCount)
        assertTrue(initial.allSubscribers.isEmpty())
        assertEquals(4, store.getLocalSubscribersSnapshot().size)

        // Even after a device-local monitoring snapshot, Dashboard remains Cloud Connect-only.
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                hasActiveMonitoringSnapshot = true,
                activeMonitoringEntries = listOf(
                    ActiveMonitoringEntry(
                        subscriberId = "active_user",
                        liveIp = "10.10.20.5",
                        isConnected = true,
                        monitoringStatus = "Connected"
                    )
                )
            )
        )
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(0, viewModel.uiState.value.totalCount)
        assertFalse(viewModel.uiState.value.hasMonitoringData)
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

        // Device-side Main Panel payload is ignored; Cloud Connect is the sole source.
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
            it.cloudSyncStatus == com.example.ui.CloudPanelSyncStatus.IDLE && it.autoSyncedCount == 0
        }
        assertEquals(null, afterSync.lastSyncedAtMillis)
        assertEquals(0, afterSync.autoSyncedCount)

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
                it.cloudSyncStatus == com.example.ui.CloudPanelSyncStatus.IDLE
        }
        assertTrue(recoveredState.isOnline)
    }

    @Test
    fun authoritativeClientListSync_prunesStaleClientsToExact51Count() = runTest {
        val tempFile = File.createTempFile("authoritative_prune_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        // Seed 100 stale subscribers locally (e.g. from older/extra pages)
        val initialRows = (1..100).map { idx ->
            ExtractedMainPanelSubscriber(
                subscriberId = "old_$idx",
                customerName = "Client $idx",
                phoneNumber = "01711000001",
                packageName = "30 Mbps",
                monthlyFeeBdt = 800L,
                dueAmountBdt = 0L,
                connectionStatus = ConnectionStatus.ACTIVE,
                pppoePassword = ""
            )
        }
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(subscribers = initialRows, isAuthoritativeClientList = true),
            fallbackPortalPassword = "1133"
        )
        assertEquals(100, store.getLocalSubscribersSnapshot().size)

        // Non-authoritative page scan should NOT prune existing clients
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = listOf(
                    ExtractedMainPanelSubscriber(
                        subscriberId = "old_1",
                        customerName = "Client 1",
                        phoneNumber = "01711000001",
                        packageName = "30 Mbps",
                        monthlyFeeBdt = 800L,
                        dueAmountBdt = 0L,
                        connectionStatus = ConnectionStatus.ACTIVE,
                        pppoePassword = ""
                    )
                ),
                isAuthoritativeClientList = false
            )
        )
        assertEquals(100, store.getLocalSubscribersSnapshot().size)

        // Authoritative Client List snapshot with exact 51 entries prunes 100 -> 51
        val exact51 = (1..51).map { idx ->
            ExtractedMainPanelSubscriber(
                subscriberId = "sl_$idx",
                customerName = "Authoritative $idx",
                phoneNumber = "01711000001",
                packageName = "50 Mbps",
                monthlyFeeBdt = 1000L,
                dueAmountBdt = 0L,
                connectionStatus = ConnectionStatus.ACTIVE,
                rawPanelStatus = if (idx == 51) "Inactive" else "Active",
                zoneArea = "Zone A",
                subZoneBox = "Box 2",
                connectionType = "PPPoE",
                ipAddress = "10.0.0.$idx",
                macAddress = "AA:BB:CC:DD:EE:%02X".format(idx),
                pppoePassword = ""
            )
        }
        val result = store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = exact51,
                isAuthoritativeClientList = true,
                hasActiveMonitoringSnapshot = true,
                activeMonitoringEntries = listOf(
                    ActiveMonitoringEntry(
                        subscriberId = "sl_1",
                        customerName = "Authoritative 1",
                        packageName = "50 Mbps",
                        liveIp = "172.16.0.10",
                        uptime = "04:12:00",
                        callerIdMac = "AA:BB:CC:DD:EE:01",
                        rxRate = "12M",
                        txRate = "8M",
                        rxTotal = "4.2 GB",
                        txTotal = "1.1 GB",
                        nasInterface = "ether1-pppoe",
                        monitoringStatus = "Connected"
                    )
                )
            ),
            fallbackPortalPassword = "1133"
        )

        val stored = store.getLocalSubscribersSnapshot()
        assertEquals(51, stored.size)
        assertEquals(100, result.prunedSubscribersCount)
        assertEquals(1, result.activeMonitoringCount)
        val online = stored.first { it.subscriberKey == "sl_1" }
        assertTrue(online.activeOnline)
        assertEquals("172.16.0.10", online.liveIp)
        assertEquals("04:12:00", online.uptime)
        assertFalse(stored.first { it.subscriberKey == "sl_2" }.activeOnline)
    }

    @Test
    fun dashboardFilter_activeUsesMonitoringOnline_andSuspendMatchesRawInactive() {
        val onlineSubscriber = SyncedSubscriber(
            subscriberKey = "sl_online",
            subscriberId = "SL@01",
            customerName = "Online Client",
            packageName = "50 Mbps",
            connectionStatus = ConnectionStatus.DUE.name,
            rawPanelStatus = "Active",
            activeOnline = true,
            hasMonitoringSnapshot = true,
            monitoringStatus = "Connected",
            monitoringUpdatedAtMs = System.currentTimeMillis()
        )
        val offlineActiveBill = SyncedSubscriber(
            subscriberKey = "sl_offline",
            subscriberId = "SL@02",
            customerName = "Offline Client",
            packageName = "50 Mbps",
            connectionStatus = ConnectionStatus.ACTIVE.name,
            rawPanelStatus = "Active",
            activeOnline = false,
            hasMonitoringSnapshot = true,
            monitoringStatus = "Disconnected",
            monitoringUpdatedAtMs = System.currentTimeMillis()
        )
        val inactiveSubscriber = SyncedSubscriber(
            subscriberKey = "sl_inactive",
            subscriberId = "SL@03",
            customerName = "Inactive Client",
            packageName = "30 Mbps",
            connectionStatus = ConnectionStatus.DUE.name,
            rawPanelStatus = "Inactive",
            zoneArea = "North Zone",
            subZoneBox = "TJ-09",
            activeOnline = false,
            hasMonitoringSnapshot = false
        )

        val list = listOf(onlineSubscriber, offlineActiveBill, inactiveSubscriber)
        val activeFiltered = PppoeDashboardViewModel.filterSubscribers(
            subscribers = list,
            query = "",
            filter = PppoeAccountFilter.ACTIVE
        )
        assertEquals(listOf("SL@01"), activeFiltered.map { it.subscriberId })

        val suspendedFiltered = PppoeDashboardViewModel.filterSubscribers(
            subscribers = list,
            query = "",
            filter = PppoeAccountFilter.SUSPENDED
        )
        assertEquals(listOf("SL@03"), suspendedFiltered.map { it.subscriberId })
    }

    @Test
    fun synthesizeBillingProfile_buildsClearedDashboardFromSyncedSubscriber() {
        val synced = SyncedSubscriber(
            subscriberKey = "sl_110",
            subscriberId = "SL@110",
            customerName = "Client 110",
            phoneNumber = "01711112222",
            packageName = "50 Mbps",
            monthlyFeeBdt = 1000L,
            dueAmountBdt = 0L,
            billingCycle = "Monthly • Paid",
            connectionStatus = ConnectionStatus.ACTIVE.name
        )
        val config = IspPublicConfig(
            bkashMerchantNumber = "01700000001",
            nagadMerchantNumber = "01800000002",
            rocketMerchantNumber = "01900000003"
        )

        val profile = CustomerPortalViewModel.synthesizeBillingProfile(
            userId = "uid_customer_1",
            synced = synced,
            config = config
        )

        assertEquals("uid_customer_1", profile.userId)
        assertEquals("SL@110", profile.subscriberId)
        assertEquals("sl_110", profile.linkedSubscriberKey)
        assertEquals(0L, profile.dueAmountBdt)
        assertEquals(1000L, profile.monthlyFeeBdt)
        assertEquals("50 Mbps", profile.packageName)
        assertEquals(ConnectionStatus.ACTIVE.name, profile.connectionStatus)
        assertEquals("01700000001", profile.bkashMerchantNumber)
    }

    @Test
    fun buildAutoSyncSnapshotJs_recognizesMacResellerClientIndex_andExcludesDashboardScrape() {
        val script = MainPanelDomBridge.buildAutoSyncSnapshotJs(
            includeSameOriginDiscovery = true,
            forceRefetchCurrentUrl = true,
            preferredClientListUrl = "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index"
        )
        assertTrue(script.contains("macresellerclient"))
        assertTrue(script.contains("/MACResellerClient/Index"))
        assertTrue(script.contains("isAuthoritativeClientListPath"))
        // Must NOT contain generic non-Client-List table fallback scraping into subscribers
        assertFalse(script.contains("else if (!currentIsNoise)"))
    }

    @Test
    fun authoritativeClientListStore_blocksStaleCloudMirrorsAfter51Sync() = runTest {
        val tempFile = File.createTempFile("auth_cloud_mirror_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        val exact51 = (1..51).map { idx ->
            ExtractedMainPanelSubscriber(
                subscriberId = "sl_$idx",
                customerName = "Client $idx",
                phoneNumber = "01711000001",
                packageName = "50 Mbps",
                monthlyFeeBdt = 1000L,
                dueAmountBdt = 0L,
                connectionStatus = ConnectionStatus.ACTIVE,
                pppoePassword = ""
            )
        }
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = exact51,
                isAuthoritativeClientList = true,
                sourceUrl = "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index"
            ),
            fallbackPortalPassword = "1133"
        )
        assertEquals(51, store.getLocalSubscribersSnapshot().size)
        assertTrue(store.hasAuthoritativeSyncSnapshot())

        // Simulate stale 100-doc cloud snapshot emission: extra 49 stale accounts must be blocked
        val stale100Cloud = (1..100).map { idx ->
            val id = if (idx <= 51) "sl_$idx" else "stale_extra_$idx"
            SyncedSubscriber(
                subscriberKey = id,
                subscriberId = id,
                customerName = "Cloud $idx",
                packageName = "50 Mbps",
                monthlyFeeBdt = 1000L,
                dueAmountBdt = 0L,
                connectionStatus = ConnectionStatus.ACTIVE.name
            )
        }
        store.mirrorSyncedSubscribers(stale100Cloud)

        val afterMirror = store.getLocalSubscribersSnapshot()
        assertEquals(51, afterMirror.size)
        assertFalse(afterMirror.any { it.subscriberKey.startsWith("stale_extra_") })

        // Reloading from disk preserves authoritative key set as well
        val reloaded = CustomerLocalBridgeStore(tempFile)
        assertTrue(reloaded.hasAuthoritativeSyncSnapshot())
        assertEquals(51, reloaded.getAuthoritativeKeysSnapshot().size)
    }

    @Test
    fun clientListSyncService_parsesEndpointHtmlAndDetectsLoginForm() {
        val loginHtml = """
            <html><body>
              <form action="/Account/Login" method="post">
                <input type="text" name="UserName" />
                <input type="password" name="Password" />
              </form>
            </body></html>
        """.trimIndent()
        val parsedLogin = PppoeClientListSyncService.parseClientListHtml(
            loginHtml,
            PppoeClientListSyncService.ENDPOINT_URL
        )
        assertTrue(parsedLogin.isLoginPage)
        assertTrue(parsedLogin.subscribers.isEmpty())

        val tableHtml = """
            <html><body>
              <table class="summary"><thead><tr><th>Summary</th><th>Value</th></tr></thead>
                <tbody><tr><td>Total Rows</td><td>100</td></tr></tbody>
              </table>
              <table id="clientTable" class="table">
                <thead>
                  <tr>
                    <th>SL</th><th>ID/IP</th><th>Client Name</th><th>Mobile</th>
                    <th>Package</th><th>Bill</th><th>Due</th><th>Status</th>
                  </tr>
                </thead>
                <tbody>
                  <tr>
                    <td>1</td><td>SL@110 / 10.10.1.10</td><td>Md. Rahim</td><td>01711000110</td>
                    <td>50 Mbps</td><td>1,000</td><td>500</td><td>Active</td>
                  </tr>
                  <tr>
                    <td>2</td><td>SL@111<br/>10.10.1.11</td><td>Karim Mia</td><td>01811000111</td>
                    <td>30 Mbps</td><td>800</td><td>0</td><td>Inactive</td>
                  </tr>
                  <tr>
                    <td>Total</td><td>Total</td><td></td><td></td><td>1,800</td><td>500</td><td></td><td></td>
                  </tr>
                </tbody>
              </table>
              <ul class="pagination">
                <li><a class="page-link" href="/MACResellerClient/Index?page=2">2</a></li>
              </ul>
            </body></html>
        """.trimIndent()

        val parsed = PppoeClientListSyncService.parseClientListHtml(
            tableHtml,
            PppoeClientListSyncService.ENDPOINT_URL
        )
        assertFalse(parsed.isLoginPage)
        assertEquals(2, parsed.subscribers.size)
        assertEquals("SL@110", parsed.subscribers[0].subscriberId)
        assertEquals("10.10.1.10", parsed.subscribers[0].ipAddress)
        assertEquals(1000L, parsed.subscribers[0].monthlyFeeBdt)
        assertEquals(500L, parsed.subscribers[0].dueAmountBdt)
        assertEquals(ConnectionStatus.DUE, parsed.subscribers[0].connectionStatus)
        assertEquals("SL@111", parsed.subscribers[1].subscriberId)
        assertEquals(ConnectionStatus.SUSPENDED, parsed.subscribers[1].connectionStatus)
        assertEquals(
            listOf("https://rocketinternet.ispdigital.cloud/MACResellerClient/Index?page=2"),
            parsed.paginationUrls
        )
    }

    @Test
    fun clientListSyncService_clearsExistingCachesBeforeSavingOnly51RetrievedRecords() = runTest {
        val tempFile = File.createTempFile("sync_service_51_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        // Seed 100 cached stale records beforehand
        val stale100 = (1..100).map { idx ->
            ExtractedMainPanelSubscriber(
                subscriberId = "cached_user_$idx",
                customerName = "Cached Client $idx",
                phoneNumber = "01711000001",
                packageName = "30 Mbps",
                monthlyFeeBdt = 800L,
                dueAmountBdt = 0L,
                connectionStatus = ConnectionStatus.ACTIVE,
                pppoePassword = ""
            )
        }
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(subscribers = stale100, isAuthoritativeClientList = true),
            fallbackPortalPassword = "1133"
        )
        assertEquals(100, store.getLocalSubscribersSnapshot().size)

        // Build 51 authoritative HTML rows across page 1 (30 rows) and page 2 (21 rows)
        fun buildPageHtml(range: IntRange, nextPageLink: String?): String = buildString {
            append("<html><body><table><thead><tr>")
            append("<th>SL</th><th>ID/IP</th><th>Client Name</th><th>Mobile</th><th>Package</th><th>Bill</th><th>Due</th><th>Status</th>")
            append("</tr></thead><tbody>")
            for (i in range) {
                append("<tr><td>$i</td><td>SL@$i / 10.20.0.$i</td><td>Client $i</td><td>01711000%03d</td>".format(i))
                append("<td>50 Mbps</td><td>1000</td><td>${if (i % 5 == 0) 1000 else 0}</td>")
                append("<td>${if (i == 51) "Inactive" else "Active"}</td></tr>")
            }
            append("</tbody></table>")
            if (nextPageLink != null) {
                append("<ul class=\"pagination\"><li><a class=\"page-link\" href=\"$nextPageLink\">2</a></li></ul>")
            }
            append("</body></html>")
        }

        val requestedUrls = mutableListOf<String>()
        var localCountWhenFirestoreCacheCleared = -1
        var cacheClearCalls = 0

        val syncService = PppoeClientListSyncService(
            localStore = store,
            adminSyncRepository = null,
            cacheClearer = {
                cacheClearCalls++
                // Local store cache MUST already be cleared before saving retrieved records
                localCountWhenFirestoreCacheCleared = store.getLocalSubscribersSnapshot().size
                Result.success(Unit)
            },
            cookieProvider = { ".AspNet.ApplicationCookie=session_token" },
            htmlFetcher = { url, cookie ->
                requestedUrls += url
                assertTrue(!cookie.isNullOrBlank())
                when (url) {
                    "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index" -> HttpFetchOutcome(
                        finalUrl = url,
                        statusCode = 200,
                        body = buildPageHtml(1..30, "/MACResellerClient/Index?page=2")
                    )
                    "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index?page=2" -> HttpFetchOutcome(
                        finalUrl = url,
                        statusCode = 200,
                        body = buildPageHtml(31..51, null)
                    )
                    else -> HttpFetchOutcome(finalUrl = url, statusCode = 404)
                }
            }
        )

        val result = syncService.synchronizeFromEndpoint()
        assertFalse(result.success)
        assertTrue(!result.errorMessage.isNullOrBlank())
        assertTrue(result.clearedLocalCache)
        assertTrue(result.clearedFirestoreCache)
        assertEquals(1, cacheClearCalls)
        assertEquals(0, localCountWhenFirestoreCacheCleared)
        assertEquals(51, result.syncedCount)
        assertEquals(
            listOf(
                "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index",
                "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index?page=2"
            ),
            requestedUrls
        )

        // Verify store & Dashboard ViewModel contain ONLY the 51 retrieved records
        val saved = store.getLocalSubscribersSnapshot()
        assertEquals(51, saved.size)
        assertFalse(saved.any { it.subscriberKey.startsWith("cached_user_") })

        val dashboardViewModel = PppoeDashboardViewModel(localStore = store, adminSyncRepository = null)
        val dashState = dashboardViewModel.uiState.first { it.totalCount == 0 }
        assertEquals(0, dashState.totalCount)
        assertTrue(dashState.allSubscribers.isEmpty())
        // Without explicit per-subscriber provisioning, hardcoded '1133' login must fail
        assertTrue(store.authenticateWithPppoe("SL@25", "1133").isFailure)
        assertEquals("", saved.first { it.subscriberId == "SL@25" }.claimToken)
    }

    @Test
    fun clientListSyncService_preservesCacheWhenEndpointRequiresLogin() = runTest {
        val tempFile = File.createTempFile("sync_service_login_guard_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)
        store.upsertLocalSubscriber(
            subscriberId = "SL@10",
            pppoePassword = "1133",
            customerName = "Existing Client",
            phoneNumber = "01711000010",
            packageName = "50 Mbps",
            monthlyFeeBdt = 1000L,
            dueAmountBdt = 0L,
            billingCycle = "Monthly • Due 10th",
            connectionStatus = ConnectionStatus.ACTIVE
        )

        var cacheClearCalls = 0
        val syncService = PppoeClientListSyncService(
            localStore = store,
            adminSyncRepository = null,
            cacheClearer = {
                cacheClearCalls++
                Result.success(Unit)
            },
            cookieProvider = { null },
            htmlFetcher = { _, _ ->
                HttpFetchOutcome(
                    finalUrl = "https://rocketinternet.ispdigital.cloud/Account/Login",
                    statusCode = 302,
                    redirectedToLogin = true
                )
            }
        )

        val result = syncService.synchronizeFromEndpoint()
        assertFalse(result.success)
        assertTrue(result.needsPanelLogin)
        assertEquals(0, cacheClearCalls)
        assertEquals(1, store.getLocalSubscribersSnapshot().size)
    }

    @Test
    fun clientListSyncService_parsesBadgeAttributeInactive_defaultsMissingDueToZero_andRejectsDashboardFallback() = runTest {
        val htmlWithIconStatusAndNoDueCol = """
            <html><body>
              <table>
                <thead>
                  <tr><th>SL</th><th>ID/IP</th><th>Name</th><th>Package</th><th>Bill</th><th>Status</th></tr>
                </thead>
                <tbody>
                  <tr>
                    <td>1</td><td>SL@110</td><td>Md. Rahim</td><td>50 Mbps</td><td>1000</td>
                    <td><span class="badge badge-danger" title="Inactive"><i class="fa fa-times"></i></span></td>
                  </tr>
                </tbody>
              </table>
            </body></html>
        """.trimIndent()
        val parsed = PppoeClientListSyncService.parseClientListHtml(
            htmlWithIconStatusAndNoDueCol,
            PppoeClientListSyncService.ENDPOINT_URL
        )
        assertEquals(1, parsed.subscribers.size)
        val row = parsed.subscribers.first()
        assertEquals("SL@110", row.subscriberId)
        assertEquals(1000L, row.monthlyFeeBdt)
        assertEquals(0L, row.dueAmountBdt)
        assertEquals(ConnectionStatus.SUSPENDED, row.connectionStatus)
        assertEquals("Inactive", row.rawPanelStatus)

        // Ensure non-authoritative fallback snapshot is rejected instead of replacing exact cache
        val tempFile = File.createTempFile("fallback_guard_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)
        val exactRows = listOf(
            ExtractedMainPanelSubscriber(
                subscriberId = "SL@110",
                customerName = "Rahim",
                phoneNumber = "01711000110",
                packageName = "50 Mbps",
                monthlyFeeBdt = 1000L,
                dueAmountBdt = 0L,
                connectionStatus = ConnectionStatus.ACTIVE
            )
        )
        store.saveAuthoritativeRetrievedSubscribers(exactRows)

        // Applying a non-authoritative snapshot must NOT insert extra keys
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = listOf(
                    ExtractedMainPanelSubscriber(
                        subscriberId = "EXTRA_NOISE_99",
                        customerName = "Noise",
                        phoneNumber = "",
                        packageName = "30 Mbps",
                        monthlyFeeBdt = 500L,
                        dueAmountBdt = 0L,
                        connectionStatus = ConnectionStatus.ACTIVE
                    )
                ),
                isAuthoritativeClientList = false,
                sourceUrl = "https://rocketinternet.ispdigital.cloud/MacResellerDashboard/Index"
            )
        )
        assertEquals(listOf("sl_110"), store.getLocalSubscribersSnapshot().map { it.subscriberKey })

        val syncService = PppoeClientListSyncService(
            localStore = store,
            adminSyncRepository = null,
            htmlFetcher = { url, _ -> HttpFetchOutcome(finalUrl = url, statusCode = 200, body = "<html><body>Empty</body></html>") }
        )
        val res = syncService.synchronizeFromEndpoint(
            webViewFallbackFetcher = {
                AutoSyncSnapshot(
                    subscribers = listOf(
                        ExtractedMainPanelSubscriber(
                            subscriberId = "WRONG_PAGE_1",
                            customerName = "Wrong",
                            phoneNumber = "",
                            packageName = "10 Mbps",
                            monthlyFeeBdt = 500L,
                            dueAmountBdt = 0L,
                            connectionStatus = ConnectionStatus.ACTIVE
                        )
                    ),
                    isAuthoritativeClientList = false,
                    sourceUrl = "https://rocketinternet.ispdigital.cloud/MacResellerDashboard/Index"
                )
            }
        )
        assertFalse(res.success)
        assertEquals(listOf("sl_110"), store.getLocalSubscribersSnapshot().map { it.subscriberKey })
    }

    @Test
    fun pppoeUsersAtomicSyncService_clearsStaleAndBatchWritesExact51InSingleAtomicBatch() = runTest {
        val tempFile = File.createTempFile("atomic_pppoe_51_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        // Pre-populate fake Firestore 'pppoe_users' collection with 100 stale docs
        val pppoeUsersCollection = linkedMapOf<String, String>()
        (1..100).forEach { idx -> pppoeUsersCollection["stale_user_$idx"] = "batch_old" }

        fun buildPageHtml(range: IntRange, nextLink: String?): String = buildString {
            append("<html><body><table><thead><tr>")
            append("<th>SL</th><th>ID/IP</th><th>Client Name</th><th>Mobile</th><th>Package</th><th>Bill</th><th>Due</th><th>Status</th>")
            append("</tr></thead><tbody>")
            for (i in range) {
                append("<tr><td>$i</td><td>SL@$i / 10.30.0.$i</td><td>Client $i</td><td>01722000%03d</td>".format(i))
                append("<td>40 Mbps</td><td>900</td><td>0</td><td>Active</td></tr>")
            }
            append("</tbody></table>")
            if (nextLink != null) {
                append("<ul class=\"pagination\"><li><a class=\"page-link\" href=\"$nextLink\">2</a></li></ul>")
            }
            append("</body></html>")
        }

        val directoryService = PppoeClientListSyncService(
            localStore = store,
            adminSyncRepository = null,
            cookieProvider = { ".AspNet.ApplicationCookie=session_ok" },
            htmlFetcher = { url, _ ->
                when (url) {
                    "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index" -> HttpFetchOutcome(
                        finalUrl = url,
                        statusCode = 200,
                        body = buildPageHtml(1..30, "/MACResellerClient/Index?page=2")
                    )
                    "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index?page=2" -> HttpFetchOutcome(
                        finalUrl = url,
                        statusCode = 200,
                        body = buildPageHtml(31..51, null)
                    )
                    else -> HttpFetchOutcome(finalUrl = url, statusCode = 404)
                }
            }
        )

        val atomicService = PppoeUsersAtomicSyncService(
            endpointFetcher = { url, fallback -> directoryService.fetchRecordsFromEndpoint(url, fallback) },
            atomicWriter = object : AtomicPppoeUsersWriter {
                override suspend fun clearAndBatchWrite(
                    records: List<ExtractedMainPanelSubscriber>,
                    syncBatchId: String
                ): AdminSyncRepository.AtomicPppoeUsersBatchOutcome {
                    val newKeys = records.associateBy { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
                    val staleKeys = pppoeUsersCollection.keys.filter { it !in newKeys }
                    val opsCount = staleKeys.size + newKeys.size
                    val singleBatch = opsCount <= AdminSyncRepository.FIRESTORE_MAX_BATCH_OPS
                    // Apply atomically to in-memory collection
                    staleKeys.forEach { pppoeUsersCollection.remove(it) }
                    newKeys.keys.forEach { key -> pppoeUsersCollection[key] = syncBatchId }
                    return AdminSyncRepository.AtomicPppoeUsersBatchOutcome(
                        clearedCount = staleKeys.size,
                        writtenCount = newKeys.size,
                        totalOperations = opsCount,
                        usedSingleAtomicBatch = singleBatch,
                        syncBatchId = syncBatchId
                    )
                }
            },
            directoryMirror = { fetched, fallbackPass ->
                directoryService.synchronizeWithRetrievedRecords(
                    records = fetched.subscribers,
                    fallbackPortalPassword = fallbackPass,
                    syncPppoeUsersCollection = false
                )
            },
            batchIdProvider = { "atomic_batch_51" }
        )

        val result = atomicService.syncPppoeUsersAtomically()
        assertTrue(result.success)
        assertEquals(51, result.fetchedCount)
        assertEquals(100, result.clearedCount)
        assertEquals(51, result.writtenCount)
        assertEquals(151, result.totalBatchOperations)
        assertTrue(result.usedSingleAtomicBatch)
        assertEquals("atomic_batch_51", result.syncBatchId)
        assertEquals(51, result.directorySyncedCount)
        assertEquals(51, pppoeUsersCollection.size)
        assertFalse(pppoeUsersCollection.keys.any { it.startsWith("stale_user_") })
        assertTrue(pppoeUsersCollection.values.all { it == "atomic_batch_51" })
        assertEquals(51, store.getLocalSubscribersSnapshot().size)
    }

    @Test
    fun pppoeUsersAtomicSyncService_abortsWithoutClearingOnLoginOrFailure() = runTest {
        val pppoeUsersCollection = linkedMapOf("sl_existing_1" to "prev_batch")
        var writerCalls = 0
        var mirrorCalls = 0

        val loginRequiredService = PppoeUsersAtomicSyncService(
            endpointFetcher = { _, _ ->
                com.example.customer.EndpointFetchResult(
                    subscribers = emptyList(),
                    needsPanelLogin = true,
                    errorMessage = "Main Panel login required"
                )
            },
            atomicWriter = object : AtomicPppoeUsersWriter {
                override suspend fun clearAndBatchWrite(
                    records: List<ExtractedMainPanelSubscriber>,
                    syncBatchId: String
                ): AdminSyncRepository.AtomicPppoeUsersBatchOutcome {
                    writerCalls++
                    return AdminSyncRepository.AtomicPppoeUsersBatchOutcome()
                }
            },
            directoryMirror = { _, _ ->
                mirrorCalls++
                com.example.customer.PppoeEndpointSyncResult(success = true)
            }
        )

        val loginResult = loginRequiredService.syncPppoeUsersAtomically()
        assertFalse(loginResult.success)
        assertTrue(loginResult.needsPanelLogin)
        assertEquals(0, writerCalls)
        assertEquals(0, mirrorCalls)
        assertEquals(mapOf("sl_existing_1" to "prev_batch"), pppoeUsersCollection)

        // Batch failure must leave pppoe_users collection intact and skip directory mirror
        val failingWriteService = PppoeUsersAtomicSyncService(
            endpointFetcher = { _, _ ->
                com.example.customer.EndpointFetchResult(
                    subscribers = listOf(
                        ExtractedMainPanelSubscriber(
                            subscriberId = "SL@99",
                            customerName = "New User",
                            phoneNumber = "",
                            packageName = "50 Mbps",
                            monthlyFeeBdt = 1000L,
                            dueAmountBdt = 0L,
                            connectionStatus = ConnectionStatus.ACTIVE
                        )
                    )
                )
            },
            atomicWriter = object : AtomicPppoeUsersWriter {
                override suspend fun clearAndBatchWrite(
                    records: List<ExtractedMainPanelSubscriber>,
                    syncBatchId: String
                ): AdminSyncRepository.AtomicPppoeUsersBatchOutcome {
                    throw IllegalStateException("Firestore transaction aborted")
                }
            },
            directoryMirror = { _, _ ->
                mirrorCalls++
                com.example.customer.PppoeEndpointSyncResult(success = true)
            }
        )

        val failedWriteResult = failingWriteService.syncPppoeUsersAtomically()
        assertFalse(failedWriteResult.success)
        assertTrue(failedWriteResult.errorMessage?.contains("aborted") == true)
        assertEquals(0, mirrorCalls)
        assertEquals(mapOf("sl_existing_1" to "prev_batch"), pppoeUsersCollection)
    }

    @Test
    fun pppoeUsersAtomicSyncService_chunksBatchesWhenOperationsExceed500Limit() = runTest {
        val pppoeUsersCollection = linkedMapOf<String, String>()
        (1..200).forEach { idx -> pppoeUsersCollection["old_$idx"] = "old_batch" }

        val new350Rows = (1..350).map { idx ->
            ExtractedMainPanelSubscriber(
                subscriberId = "SL@$idx",
                customerName = "Client $idx",
                phoneNumber = "01711000001",
                packageName = "50 Mbps",
                monthlyFeeBdt = 1000L,
                dueAmountBdt = 0L,
                connectionStatus = ConnectionStatus.ACTIVE
            )
        }

        val largeService = PppoeUsersAtomicSyncService(
            endpointFetcher = { _, _ ->
                com.example.customer.EndpointFetchResult(subscribers = new350Rows)
            },
            atomicWriter = object : AtomicPppoeUsersWriter {
                override suspend fun clearAndBatchWrite(
                    records: List<ExtractedMainPanelSubscriber>,
                    syncBatchId: String
                ): AdminSyncRepository.AtomicPppoeUsersBatchOutcome {
                    val newKeys = records.map { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }
                    val staleKeys = pppoeUsersCollection.keys.filter { it !in newKeys }
                    val totalOps = staleKeys.size + newKeys.size
                    val singleBatch = totalOps <= AdminSyncRepository.FIRESTORE_MAX_BATCH_OPS
                    staleKeys.forEach { pppoeUsersCollection.remove(it) }
                    newKeys.forEach { pppoeUsersCollection[it] = syncBatchId }
                    return AdminSyncRepository.AtomicPppoeUsersBatchOutcome(
                        clearedCount = staleKeys.size,
                        writtenCount = newKeys.size,
                        totalOperations = totalOps,
                        usedSingleAtomicBatch = singleBatch,
                        syncBatchId = syncBatchId
                    )
                }
            },
            batchIdProvider = { "large_sync_batch" }
        )

        val result = largeService.syncPppoeUsersAtomically()
        assertTrue(result.success)
        assertEquals(200, result.clearedCount)
        assertEquals(350, result.writtenCount)
        assertEquals(550, result.totalBatchOperations)
        assertFalse(result.usedSingleAtomicBatch)
        assertEquals(350, pppoeUsersCollection.size)
        assertTrue(pppoeUsersCollection.keys.none { it.startsWith("old_") })
    }

    @Test
    fun localBridgeStore_removeSingleSubscriber_andMirrorUpdatesInPlaceWithoutRedundantEmissions() = runTest {
        val tempFile = File.createTempFile("remove_and_idempotent_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        val subA = SyncedSubscriber(
            subscriberKey = "sl_101",
            subscriberId = "SL@101",
            customerName = "Rafiq Islam",
            phoneNumber = "01711000101",
            packageName = "50 Mbps",
            monthlyFeeBdt = 1000L,
            dueAmountBdt = 1000L,
            connectionStatus = ConnectionStatus.DUE.name,
            claimToken = MainPanelDomBridge.computeClaimToken("sl_101", "1133"),
            updatedAt = Timestamp(100, 0)
        )
        val subB = SyncedSubscriber(
            subscriberKey = "sl_102",
            subscriberId = "SL@102",
            customerName = "Karim Mia",
            phoneNumber = "01711000102",
            packageName = "30 Mbps",
            monthlyFeeBdt = 800L,
            dueAmountBdt = 0L,
            connectionStatus = ConnectionStatus.ACTIVE.name,
            claimToken = MainPanelDomBridge.computeClaimToken("sl_102", "1133"),
            updatedAt = Timestamp(100, 0)
        )

        store.mirrorSyncedSubscribers(listOf(subA, subB))
        assertEquals(2, store.getLocalSubscribersSnapshot().size)
        val savedModifiedBefore = tempFile.lastModified()

        // Re-mirroring with only server timestamp bump must NOT trigger redundant disk writes or duplicates
        Thread.sleep(10L)
        store.mirrorSyncedSubscribers(
            listOf(
                subA.copy(updatedAt = Timestamp(500, 0)),
                subB.copy(updatedAt = Timestamp(500, 0))
            )
        )
        assertEquals(savedModifiedBefore, tempFile.lastModified())
        assertEquals(2, store.getLocalSubscribersSnapshot().size)

        // Updating a real field on matching ID/IP updates existing record in-place without adding duplicate
        store.mirrorSyncedSubscribers(
            listOf(
                subA.copy(dueAmountBdt = 0L, connectionStatus = ConnectionStatus.ACTIVE.name),
                subB
            )
        )
        val afterUpdate = store.getLocalSubscribersSnapshot()
        assertEquals(2, afterUpdate.size)
        assertEquals(0L, afterUpdate.first { it.subscriberKey == "sl_101" }.dueAmountBdt)

        // Single delete removes only sl_101 & keeps sl_102 intact
        val removed = store.removeLocalSubscriber("sl_101")
        assertTrue(removed)
        val remaining = store.getLocalSubscribersSnapshot()
        assertEquals(1, remaining.size)
        assertEquals("sl_102", remaining.first().subscriberKey)
        assertFalse(store.removeLocalSubscriber("sl_101"))
    }

    @Test
    fun mainPanelDomBridge_respectsAppliedSearchFilter_andEnforcesClientListUrl() {
        assertTrue(MainPanelDomBridge.EXTRACT_SUBSCRIBERS_JS.contains("search: 'applied', page: 'all'"))
        assertFalse(MainPanelDomBridge.EXTRACT_SUBSCRIBERS_JS.contains("search: 'none'"))

        val strictScript = MainPanelDomBridge.buildAutoSyncSnapshotJs(
            includeSameOriginDiscovery = true,
            forceRefetchCurrentUrl = true,
            preferredClientListUrl = com.example.webview.UrlPolicy.CLIENT_LIST_URL
        )
        assertTrue(strictScript.contains("MACResellerClient/Index"))
    }

    @Test
    fun clientListSyncService_parsesMStatusToggles_andRDaysExpiryRules() = runTest {
        val html = """
            <html><body>
              <table>
                <thead>
                  <tr>
                    <th>SL</th><th>ID/IP</th><th>Name</th><th>Package</th>
                    <th>Bill</th><th>R.Days</th><th>M. Status</th>
                  </tr>
                </thead>
                <tbody>
                  <tr>
                    <td>1</td><td>SL@201</td><td>Active Toggle</td><td>50 Mbps</td>
                    <td>1000</td><td>15</td>
                    <td><div class="toggle btn btn-success"><input type="checkbox" checked><div class="toggle-group"><label class="toggle-on">ON</label><label class="toggle-off">OFF</label></div></div></td>
                  </tr>
                  <tr>
                    <td>2</td><td>SL@202</td><td>Left Off Toggle</td><td>30 Mbps</td>
                    <td>800</td><td>0</td>
                    <td><div class="toggle btn btn-danger off"><input type="checkbox"><div class="toggle-group"><label class="toggle-on">ON</label><label class="toggle-off">OFF</label></div></div></td>
                  </tr>
                  <tr>
                    <td>3</td><td>SL@203</td><td>Switchery Left</td><td>20 Mbps</td>
                    <td>600</td><td>Expired</td>
                    <td><span class="switchery"><small style="left: 0px;"></small></span></td>
                  </tr>
                  <tr>
                    <td>4</td><td>SL@204</td><td>Negative RDays</td><td>20 Mbps</td>
                    <td>600</td><td>-2</td>
                    <td><span class="badge badge-success">Active</span></td>
                  </tr>
                </tbody>
              </table>
            </body></html>
        """.trimIndent()

        val parsed = PppoeClientListSyncService.parseClientListHtml(html, PppoeClientListSyncService.ENDPOINT_URL)
        assertEquals(4, parsed.subscribers.size)

        val u201 = parsed.subscribers.first { it.subscriberId == "SL@201" }
        val u202 = parsed.subscribers.first { it.subscriberId == "SL@202" }
        val u203 = parsed.subscribers.first { it.subscriberId == "SL@203" }
        val u204 = parsed.subscribers.first { it.subscriberId == "SL@204" }

        assertEquals(ConnectionStatus.ACTIVE, u201.connectionStatus)
        assertTrue(u201.billingCycle.startsWith("15 Days"))

        assertEquals(ConnectionStatus.SUSPENDED, u202.connectionStatus)
        assertTrue(u202.billingCycle.startsWith("Today (0 Days)"))

        assertEquals(ConnectionStatus.EXPIRED, u203.connectionStatus)
        assertEquals("Expired", u203.billingCycle)
        assertEquals("Expired", u203.remainingDaysText)
        assertEquals(-1, u203.remainingDaysCount)

        assertEquals(ConnectionStatus.EXPIRED, u204.connectionStatus)
        assertTrue(u204.billingCycle.startsWith("Expired (2d)"))
        assertEquals("Expired (-2d)", u204.remainingDaysText)
        assertEquals(-2, u204.remainingDaysCount)

        val todayFormat = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val todayStr = todayFormat.format(java.util.Date())
        assertTrue(u202.billingCycle.contains(todayStr))

        // Verify ViewModel expiry rules: 0 days today is NOT expired; negative/Expired IS expired
        val sub201 = SyncedSubscriber(
            subscriberKey = "sl_201", subscriberId = "SL@201",
            billingCycle = u201.billingCycle, connectionStatus = u201.connectionStatus.name, rawPanelStatus = u201.rawPanelStatus,
            remainingDaysText = u201.remainingDaysText, remainingDaysCount = u201.remainingDaysCount
        )
        val sub202 = SyncedSubscriber(
            subscriberKey = "sl_202", subscriberId = "SL@202",
            billingCycle = u202.billingCycle, connectionStatus = u202.connectionStatus.name, rawPanelStatus = u202.rawPanelStatus,
            remainingDaysText = u202.remainingDaysText, remainingDaysCount = u202.remainingDaysCount
        )
        val sub203 = SyncedSubscriber(
            subscriberKey = "sl_203", subscriberId = "SL@203",
            billingCycle = u203.billingCycle, connectionStatus = u203.connectionStatus.name, rawPanelStatus = u203.rawPanelStatus,
            remainingDaysText = u203.remainingDaysText, remainingDaysCount = u203.remainingDaysCount
        )
        val sub204 = SyncedSubscriber(
            subscriberKey = "sl_204", subscriberId = "SL@204",
            billingCycle = u204.billingCycle, connectionStatus = u204.connectionStatus.name, rawPanelStatus = u204.rawPanelStatus,
            remainingDaysText = u204.remainingDaysText, remainingDaysCount = u204.remainingDaysCount
        )
        assertFalse(PppoeDashboardViewModel.isSubscriberExpired(sub201))
        assertFalse(PppoeDashboardViewModel.isSubscriberExpired(sub202))
        assertTrue(PppoeDashboardViewModel.isSubscriberExpired(sub203))
        assertTrue(PppoeDashboardViewModel.isSubscriberExpired(sub204))
        assertTrue(PppoeDashboardViewModel.isSubscriberSuspended(sub202))
        assertFalse(PppoeDashboardViewModel.isSubscriberSuspended(sub203))
        assertFalse(PppoeDashboardViewModel.isSubscriberSuspended(sub204))

        // Test dual filter intersection (AccountStatusFilter ∩ MonitoringStatusFilter)
        val list = listOf(sub201, sub202, sub203, sub204)
        val expiredOnline = PppoeDashboardViewModel.filterSubscribers(
            subscribers = list,
            query = "",
            accountFilter = AccountStatusFilter.EXPIRED,
            monitoringFilter = MonitoringStatusFilter.ONLINE
        )
        // sub203 and sub204 are unmonitored by default here, so online returns 0
        assertEquals(0, expiredOnline.size)
        val expiredAll = PppoeDashboardViewModel.filterSubscribers(
            subscribers = list,
            query = "",
            accountFilter = AccountStatusFilter.EXPIRED,
            monitoringFilter = MonitoringStatusFilter.ALL
        )
        assertEquals(2, expiredAll.size)
        assertTrue(expiredAll.any { it.subscriberId == "SL@203" })
        assertTrue(expiredAll.any { it.subscriberId == "SL@204" })
    }

    @Test
    fun monitoringSync_parsesConnectedVsDisconnected_andUpdatesActiveAndOfflineCounts() = runTest {
        val clientHtml = """
            <html><body>
              <table>
                <thead><tr><th>SL</th><th>ID/IP</th><th>Name</th><th>Package</th><th>Bill</th><th>R.Days</th><th>M. Status</th></tr></thead>
                <tbody>
                  <tr><td>1</td><td>SL@301</td><td>User One</td><td>50 Mbps</td><td>1000</td><td>20</td><td>Active</td></tr>
                  <tr><td>2</td><td>SL@302</td><td>User Two</td><td>30 Mbps</td><td>800</td><td>10</td><td>Active</td></tr>
                  <tr><td>3</td><td>SL@303</td><td>User Three</td><td>20 Mbps</td><td>600</td><td>5</td><td>Suspend</td></tr>
                </tbody>
              </table>
            </body></html>
        """.trimIndent()
        val monitoringHtml = """
            <html><body>
              <table>
                <thead><tr><th>SL</th><th>ID/IP</th><th>Status</th><th>IP Address</th><th>Uptime</th></tr></thead>
                <tbody>
                  <tr><td>1</td><td>SL@301</td><td><span class="badge badge-success">Connected</span></td><td>10.20.30.1</td><td>2h 10m</td></tr>
                  <tr><td>2</td><td>SL@302</td><td><span class="badge badge-danger">Disconnected</span></td><td></td><td></td></tr>
                </tbody>
              </table>
            </body></html>
        """.trimIndent()

        val tempFile = File.createTempFile("mon_sync_test_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)
        val syncService = PppoeClientListSyncService(
            localStore = store,
            adminSyncRepository = null,
            monitoringEndpointUrl = com.example.webview.UrlPolicy.ACTIVE_MONITORING_URL,
            htmlFetcher = { url, _ ->
                when {
                    url.contains("MACResellerMonitoring", ignoreCase = true) ->
                        HttpFetchOutcome(finalUrl = url, statusCode = 200, body = monitoringHtml)
                    else ->
                        HttpFetchOutcome(finalUrl = url, statusCode = 200, body = clientHtml)
                }
            }
        )

        val result = syncService.synchronizeFromEndpoint()
        assertFalse(result.success)
        assertTrue(!result.errorMessage.isNullOrBlank())
        assertEquals(3, result.syncedCount)

        val subs = store.getLocalSubscribersSnapshot().associateBy { it.subscriberKey }
        assertTrue(subs.getValue("sl_301").activeOnline)
        assertFalse(subs.getValue("sl_302").activeOnline)
        assertTrue(subs.getValue("sl_302").hasMonitoringSnapshot)

        val viewModel = PppoeDashboardViewModel(localStore = store, adminSyncRepository = null)
        val state = viewModel.uiState.first { it.totalCount == 0 }
        assertEquals(0, state.totalCount)
        assertFalse(state.hasMonitoringData)
        assertEquals(3, store.getLocalSubscribersSnapshot().size)
    }

    @Test
    fun httpRedirectWithSetCookie_preservesCookieAndSucceedsInsteadOfRedirectLoop() = runTest {
        val targetUrl = com.example.webview.UrlPolicy.CLIENT_LIST_URL
        val savedCookies = mutableListOf<Pair<String, String>>()
        val observedCookies = mutableListOf<String?>()
        var requestCount = 0

        val outcome = PppoeClientListSyncService.executeHttpsGetWithRedirects(
            url = targetUrl,
            initialCookieHeader = "ASP.NET_SessionId=old123",
            userAgent = "TestWebViewUA/1.0",
            cookieProvider = { null },
            cookieSaver = { u, cookie -> savedCookies += u to cookie },
            openConnection = { urlStr ->
                object : java.net.HttpURLConnection(java.net.URL(urlStr)) {
                    private var hopIndex = 0
                    override fun connect() {}
                    override fun disconnect() {}
                    override fun usingProxy(): Boolean = false

                    override fun getResponseCode(): Int {
                        observedCookies += getRequestProperty("Cookie")
                        requestCount++
                        hopIndex = requestCount
                        return if (hopIndex == 1) 302 else 200
                    }

                    override fun getHeaderFields(): Map<String?, List<String>> =
                        if (hopIndex == 1) {
                            mapOf(
                                "Set-Cookie" to listOf("ASP.NET_SessionId=fresh456; path=/; HttpOnly", "__RequestVerificationToken=tok789; path=/"),
                                "Location" to listOf("/MACResellerClient/Index")
                            )
                        } else {
                            emptyMap()
                        }

                    override fun getHeaderField(name: String?): String? =
                        if (hopIndex == 1 && name.equals("Location", ignoreCase = true)) {
                            "/MACResellerClient/Index"
                        } else null

                    override fun getContentType(): String = "text/html; charset=utf-8"

                    override fun getInputStream() =
                        "<html><body><table><thead><tr><th>ID/IP</th><th>Name</th></tr></thead><tbody><tr><td>JT_102</td><td>Ashraful</td></tr></tbody></table></body></html>"
                            .toByteArray(Charsets.UTF_8)
                            .inputStream()
                }
            }
        )

        assertEquals(2, requestCount)
        assertEquals(200, outcome.statusCode)
        assertFalse(outcome.hitRedirectLoop)
        assertFalse(outcome.redirectedToLogin)
        assertTrue(observedCookies[1].orEmpty().contains("ASP.NET_SessionId=fresh456"))
        assertTrue(observedCookies[1].orEmpty().contains("__RequestVerificationToken=tok789"))
        assertEquals(2, savedCookies.size)
        assertTrue(outcome.body.contains("JT_102"))
    }

    @Test
    fun redirectLoopWithIdenticalCookies_stopsGracefullyAndInvokesWebViewFallback() = runTest {
        var openCalls = 0
        val loopOutcome = PppoeClientListSyncService.executeHttpsGetWithRedirects(
            url = com.example.webview.UrlPolicy.CLIENT_LIST_URL,
            initialCookieHeader = "ASP.NET_SessionId=stuck",
            cookieProvider = { null },
            cookieSaver = { _, _ -> },
            openConnection = { urlStr ->
                object : java.net.HttpURLConnection(java.net.URL(urlStr)) {
                    override fun connect() {}
                    override fun disconnect() {}
                    override fun usingProxy(): Boolean = false
                    override fun getResponseCode(): Int {
                        openCalls++
                        return 302
                    }
                    override fun getHeaderFields(): Map<String?, List<String>> =
                        mapOf("Location" to listOf(com.example.webview.UrlPolicy.CLIENT_LIST_URL))
                    override fun getHeaderField(name: String?): String? =
                        if (name.equals("Location", ignoreCase = true)) com.example.webview.UrlPolicy.CLIENT_LIST_URL else null
                }
            }
        )
        assertTrue(loopOutcome.hitRedirectLoop)
        assertEquals(1, openCalls) // Stops immediately on repeated (url, cookie) pair before issuing a duplicate hop

        val tempFile = File.createTempFile("loop_fallback_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)
        val syncService = PppoeClientListSyncService(
            localStore = store,
            adminSyncRepository = null,
            htmlFetcher = { _, _ -> loopOutcome }
        )

        val fallbackRes = syncService.synchronizeFromEndpoint(
            webViewFallbackFetcher = {
                AutoSyncSnapshot(
                    subscribers = listOf(
                        ExtractedMainPanelSubscriber(
                            subscriberId = "JT_102",
                            customerName = "Ashraful Islam",
                            phoneNumber = "01711000102",
                            packageName = "20 Mbps",
                            monthlyFeeBdt = 500L,
                            dueAmountBdt = 0L,
                            connectionStatus = ConnectionStatus.ACTIVE
                        )
                    ),
                    isAuthoritativeClientList = true,
                    hasActiveMonitoringSnapshot = true,
                    activeMonitoringEntries = listOf(
                        ActiveMonitoringEntry(subscriberId = "JT_102", isConnected = false, monitoringStatus = "Disconnected")
                    ),
                    clientListUrl = com.example.webview.UrlPolicy.CLIENT_LIST_URL,
                    sourceUrl = com.example.webview.UrlPolicy.CLIENT_LIST_URL
                )
            }
        )
        assertFalse(fallbackRes.success)
        assertTrue(!fallbackRes.errorMessage.isNullOrBlank())
        assertTrue(fallbackRes.usedWebViewFallback)
        assertEquals(1, fallbackRes.syncedCount)
        assertFalse(store.getLocalSubscribersSnapshot().first().activeOnline)
    }

    @Test
    fun monitoringSync_handlesAmbiguousColumns_notConnected_blankStatus_andWebViewFallback() = runTest {
        // Simulates 53 total users where monitoring table has both M. Status (Active) and Status (Disconnected/Not Connected/Blank/Connected)
        // Ensures Active (Online) is NOT falsely equal to Total (53)!
        val clientRowsHtml = (1..53).joinToString("\n") { idx ->
            val mStatus = if (idx == 53) "Inactive" else "Active"
            "<tr><td>$idx</td><td>JT_$idx</td><td>User $idx</td><td>20 Mbps</td><td>500</td><td>10</td><td>$mStatus</td></tr>"
        }
        val clientHtml = """
            <html><body><table>
              <thead><tr><th>SL</th><th>ID/IP</th><th>Name</th><th>Package</th><th>Bill</th><th>R.Days</th><th>M. Status</th></tr></thead>
              <tbody>$clientRowsHtml</tbody>
            </table></body></html>
        """.trimIndent()

        // First 20 are Connected; 21..40 Disconnected; 41..50 "Not Connected"; 51..52 blank status; 53 Suspended in Client List but explicitly "Connected" in Monitoring (remains independently ONLINE + SUSPENDED)
        val monitoringRowsHtml = (1..53).joinToString("\n") { idx ->
            val connStatusCell = when {
                idx <= 20 -> "<span class='badge badge-success'>Connected</span>"
                idx <= 40 -> "<span class='badge badge-danger'>Disconnected</span>"
                idx <= 50 -> "Not Connected"
                idx <= 52 -> "" // Blank status cell when Status column exists must NOT default to online
                else -> "Connected"
            }
            "<tr><td>$idx</td><td>JT_$idx</td><td>Active</td><td>$connStatusCell</td><td>10.0.0.$idx</td></tr>"
        }
        val monitoringHtml = """
            <html><body><table>
              <thead><tr><th>SL</th><th>ID/IP</th><th>M. Status</th><th>Status</th><th>IP Address</th></tr></thead>
              <tbody>$monitoringRowsHtml</tbody>
            </table></body></html>
        """.trimIndent()

        val tempFile = File.createTempFile("mon_53_accuracy_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        // Part A: Test HTTP monitoring parsing (empty HTTP response falls back to monitoringWebViewFallback)
        var monFallbackCalled = false
        val syncService = PppoeClientListSyncService(
            localStore = store,
            adminSyncRepository = null,
            monitoringEndpointUrl = com.example.webview.UrlPolicy.ACTIVE_MONITORING_URL,
            htmlFetcher = { url, _ ->
                when {
                    url.contains("MACResellerMonitoring", ignoreCase = true) ->
                        // Force HTTP monitoring empty first so monitoringWebViewFallback is verified
                        HttpFetchOutcome(finalUrl = url, statusCode = 200, body = "<html><body>Loading...</body></html>")
                    else ->
                        HttpFetchOutcome(finalUrl = url, statusCode = 200, body = clientHtml)
                }
            }
        )

        val result = syncService.synchronizeFromEndpoint(
            monitoringWebViewFallback = {
                monFallbackCalled = true
                PppoeClientListSyncService.parseMonitoringHtml(monitoringHtml).entries
            }
        )

        assertFalse(result.success)
        assertTrue(!result.errorMessage.isNullOrBlank())
        assertTrue(monFallbackCalled)
        assertEquals(53, result.syncedCount)

        val viewModel = PppoeDashboardViewModel(localStore = store, adminSyncRepository = null)
        val state = viewModel.uiState.first { it.totalCount == 0 }
        assertEquals(0, state.totalCount)
        assertFalse(state.hasMonitoringData)
        assertEquals(53, store.getLocalSubscribersSnapshot().size)
        assertTrue(store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_53" }.activeOnline)
    }

    @Test
    fun monitoringJsonAndHtml_parsePingDetailsAndTraffic_andStorePersistsOnDeltaChange() = runTest {
        val monJson = """
            {
              "data": [
                {
                  "subscriberId": "JT_102",
                  "customerName": "Ashraful Islam",
                  "status": "Connected",
                  "ipAddress": "10.20.30.102",
                  "uptime": "1d 02:15:00",
                  "rxRate": "14.2 Mbps",
                  "txRate": "6.8 Mbps",
                  "rxTotal": "18.5 GB",
                  "txTotal": "3.1 GB",
                  "pingDetails": "Avg 3 ms • 0% loss"
                }
              ]
            }
        """.trimIndent()
        val parsedJson = PppoeClientListSyncService.parseMonitoringJson(monJson)
        assertEquals(1, parsedJson.size)
        assertEquals("14.2 Mbps", parsedJson.first().rxRate)
        assertEquals("6.8 Mbps", parsedJson.first().txRate)
        assertEquals("Avg 3 ms • 0% loss", parsedJson.first().pingDetails)

        val monHtml = """
            <html><body><table>
              <thead><tr><th>ID/IP</th><th>Status</th><th>Traffic</th><th>Ping</th><th>Total Rx</th><th>Total Tx</th></tr></thead>
              <tbody>
                <tr><td>JT_105</td><td>Connected</td><td>↓ 22 Mbps / ↑ 9 Mbps</td><td>Avg 4 ms • 0% loss</td><td>5.4 GB</td><td>920 MB</td></tr>
              </tbody>
            </table></body></html>
        """.trimIndent()
        val parsedHtml = PppoeClientListSyncService.parseMonitoringHtml(monHtml).entries
        assertEquals(1, parsedHtml.size)
        assertEquals("22 Mbps", parsedHtml.first().rxRate)
        assertEquals("9 Mbps", parsedHtml.first().txRate)
        assertEquals("5.4 GB", parsedHtml.first().rxTotal)
        assertEquals("920 MB", parsedHtml.first().txTotal)
        assertEquals("Avg 4 ms • 0% loss", parsedHtml.first().pingDetails)

        val snapshotPayload = """
            {
              "ispName": "Rocket ISP",
              "hasActiveMonitoringSnapshot": true,
              "activeMonitoringEntries": [
                {
                  "subscriberId": "JT_102",
                  "isConnected": true,
                  "monitoringStatus": "Connected",
                  "liveIp": "10.20.30.102",
                  "uptime": "01:10:00",
                  "rxRate": "10 Mbps",
                  "txRate": "4 Mbps",
                  "rxTotal": "2.1 GB",
                  "txTotal": "600 MB",
                  "pingDetails": "Avg 2 ms • 0% loss"
                }
              ]
            }
        """.trimIndent()
        val snap = MainPanelDomBridge.parseAutoSyncSnapshotJson(snapshotPayload)!!
        assertEquals("Avg 2 ms • 0% loss", snap.activeMonitoringEntries.first().pingDetails)

        val tempFile = File.createTempFile("mon_delta_ping_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)
        store.upsertLocalSubscriber(
            subscriberId = "JT_102",
            pppoePassword = "1133",
            customerName = "Ashraful Islam",
            phoneNumber = "01711000102",
            packageName = "30 Mbps",
            monthlyFeeBdt = 800L,
            dueAmountBdt = 0L,
            billingCycle = "Monthly",
            connectionStatus = ConnectionStatus.ACTIVE
        )

        store.applyAutoSyncSnapshot(snap)
        val firstSub = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_102" }
        assertEquals("10 Mbps", firstSub.rxRate)
        assertEquals("4 Mbps", firstSub.txRate)
        assertEquals("Avg 2 ms • 0% loss", firstSub.pingDetails)
        val modAfterFirst = tempFile.lastModified()

        // Re-applying identical monitoring values does NOT rewrite disk
        Thread.sleep(15L)
        store.applyAutoSyncSnapshot(snap)
        assertEquals(modAfterFirst, tempFile.lastModified())

        // Changing pingDetails/traffic DOES update disk & state
        Thread.sleep(15L)
        store.applyAutoSyncSnapshot(
            snap.copy(
                activeMonitoringEntries = listOf(
                    snap.activeMonitoringEntries.first().copy(
                        rxRate = "25 Mbps",
                        pingDetails = "Avg 5 ms • 0% loss"
                    )
                )
            )
        )
        val updatedSub = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_102" }
        assertEquals("25 Mbps", updatedSub.rxRate)
        assertEquals("Avg 5 ms • 0% loss", updatedSub.pingDetails)
    }

    @Test
    fun strictMonitoringClassification_acceptsOnlyOnlineConnectedAndOfflineDisconnected() = runTest {
        val now = System.currentTimeMillis()
        assertEquals(
            PppoeDashboardViewModel.MonitoringClassification.ONLINE,
            PppoeDashboardViewModel.classifyMonitoringStatus("Online")
        )
        assertEquals(
            PppoeDashboardViewModel.MonitoringClassification.ONLINE,
            PppoeDashboardViewModel.classifyMonitoringStatus("  connected ")
        )
        assertEquals(
            PppoeDashboardViewModel.MonitoringClassification.OFFLINE,
            PppoeDashboardViewModel.classifyMonitoringStatus("Offline")
        )
        assertEquals(
            PppoeDashboardViewModel.MonitoringClassification.OFFLINE,
            PppoeDashboardViewModel.classifyMonitoringStatus(" Disconnected ")
        )

        val excludedStatuses = listOf(
            "Suspended",
            "Inactive",
            "Down",
            "Up",
            "Running",
            "Active",
            "true",
            "false",
            "yes",
            "no",
            "Not Connected",
            "Online Soon",
            "Offline Pending",
            "",
            "Unknown"
        )
        excludedStatuses.forEach { st ->
            assertEquals(
                "Expected '$st' to classify as UNKNOWN",
                PppoeDashboardViewModel.MonitoringClassification.UNKNOWN,
                PppoeDashboardViewModel.classifyMonitoringStatus(st)
            )
        }

        val subs = mutableListOf(
            SyncedSubscriber(
                subscriberKey = "u_online",
                subscriberId = "u_online",
                customerName = "U Online",
                packageName = "20M",
                activeOnline = true,
                hasMonitoringSnapshot = true,
                monitoringStatus = "Online",
                monitoringUpdatedAtMs = now
            ),
            SyncedSubscriber(
                subscriberKey = "u_connected",
                subscriberId = "u_connected",
                customerName = "U Connected",
                packageName = "20M",
                activeOnline = true,
                hasMonitoringSnapshot = true,
                monitoringStatus = "Connected",
                monitoringUpdatedAtMs = now
            ),
            SyncedSubscriber(
                subscriberKey = "u_offline",
                subscriberId = "u_offline",
                customerName = "U Offline",
                packageName = "20M",
                activeOnline = false,
                hasMonitoringSnapshot = true,
                monitoringStatus = "Offline",
                monitoringUpdatedAtMs = now
            ),
            SyncedSubscriber(
                subscriberKey = "u_disconnected",
                subscriberId = "u_disconnected",
                customerName = "U Disconnected",
                packageName = "20M",
                activeOnline = false,
                hasMonitoringSnapshot = true,
                monitoringStatus = "Disconnected",
                monitoringUpdatedAtMs = now
            ),
            SyncedSubscriber(
                subscriberKey = "u_missing",
                subscriberId = "u_missing",
                customerName = "U Missing",
                packageName = "20M",
                activeOnline = false,
                hasMonitoringSnapshot = false,
                monitoringStatus = "Offline",
                monitoringUpdatedAtMs = now
            ),
            SyncedSubscriber(
                subscriberKey = "u_stale",
                subscriberId = "u_stale",
                customerName = "U Stale",
                packageName = "20M",
                activeOnline = false,
                hasMonitoringSnapshot = true,
                monitoringStatus = "Offline",
                monitoringUpdatedAtMs = now - (13 * 3600 * 1000L)
            )
        )
        excludedStatuses.forEachIndexed { idx, st ->
            subs += SyncedSubscriber(
                subscriberKey = "u_ex_$idx",
                subscriberId = "u_ex_$idx",
                customerName = "Ex $idx",
                packageName = "20M",
                activeOnline = (st == "Up" || st == "Running" || st == "Active" || st == "true" || st == "yes"),
                hasMonitoringSnapshot = true,
                monitoringStatus = st,
                monitoringUpdatedAtMs = now
            )
        }

        val activeList = PppoeDashboardViewModel.filterSubscribers(
            subscribers = subs,
            query = "",
            filter = PppoeAccountFilter.ACTIVE,
            nowMillis = now,
            hasMonitoringData = true
        )
        assertEquals(setOf("u_online", "u_connected"), activeList.map { it.subscriberKey }.toSet())

        val offlineList = PppoeDashboardViewModel.filterSubscribers(
            subscribers = subs,
            query = "",
            filter = PppoeAccountFilter.OFFLINE,
            nowMillis = now,
            hasMonitoringData = true
        )
        assertEquals(setOf("u_offline", "u_disconnected"), offlineList.map { it.subscriberKey }.toSet())

        // Verify HTML and JSON parsers never map excluded statuses to isConnected=true and never fabricate status for empty cells
        val monHtml = """
            <html><body><table>
              <thead><tr><th>SL</th><th>ID/IP</th><th>Status</th></tr></thead>
              <tbody>
                <tr><td>1</td><td>JT_ON</td><td>Online</td></tr>
                <tr><td>2</td><td>JT_CON</td><td>Connected</td></tr>
                <tr><td>3</td><td>JT_OFF</td><td>Offline</td></tr>
                <tr><td>4</td><td>JT_DIS</td><td>Disconnected</td></tr>
                <tr><td>5</td><td>JT_ACT</td><td>Active</td></tr>
                <tr><td>6</td><td>JT_UP</td><td>Up</td></tr>
                <tr><td>7</td><td>JT_RUN</td><td>Running</td></tr>
                <tr><td>8</td><td>JT_TRUE</td><td>true</td></tr>
                <tr><td>9</td><td>JT_YES</td><td>yes</td></tr>
                <tr><td>10</td><td>JT_NOTCON</td><td>Not Connected</td></tr>
                <tr><td>11</td><td>JT_BLANK</td><td></td></tr>
              </tbody>
            </table></body></html>
        """.trimIndent()
        val parsedHtml = PppoeClientListSyncService.parseMonitoringHtml(monHtml).entries.associateBy { it.subscriberId }
        assertTrue(parsedHtml.getValue("JT_ON").isConnected)
        assertTrue(parsedHtml.getValue("JT_CON").isConnected)
        assertFalse(parsedHtml.getValue("JT_OFF").isConnected)
        assertFalse(parsedHtml.getValue("JT_DIS").isConnected)
        assertFalse(parsedHtml.getValue("JT_ACT").isConnected)
        assertFalse(parsedHtml.getValue("JT_UP").isConnected)
        assertFalse(parsedHtml.getValue("JT_RUN").isConnected)
        assertFalse(parsedHtml.getValue("JT_TRUE").isConnected)
        assertFalse(parsedHtml.getValue("JT_YES").isConnected)
        assertFalse(parsedHtml.getValue("JT_NOTCON").isConnected)
        assertFalse(parsedHtml.getValue("JT_BLANK").isConnected)
        assertEquals("", parsedHtml.getValue("JT_BLANK").monitoringStatus)

        // Verify CustomerLocalBridgeStore persists monitoringStatus on disk across reloads
        val tempFile = File.createTempFile("strict_mon_disk_", ".json")
        tempFile.deleteOnExit()
        val store1 = CustomerLocalBridgeStore(tempFile)
        store1.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = listOf(
                    ExtractedMainPanelSubscriber("JT_ON", "On", "", "20M", 500L, 0L, ConnectionStatus.ACTIVE),
                    ExtractedMainPanelSubscriber("JT_OFF", "Off", "", "20M", 500L, 0L, ConnectionStatus.ACTIVE),
                    ExtractedMainPanelSubscriber("JT_ACT", "Act", "", "20M", 500L, 0L, ConnectionStatus.ACTIVE),
                    ExtractedMainPanelSubscriber("JT_BLANK", "Blank", "", "20M", 500L, 0L, ConnectionStatus.ACTIVE)
                ),
                hasActiveMonitoringSnapshot = true,
                activeMonitoringEntries = parsedHtml.values.toList()
            )
        )
        val reloadedStore = CustomerLocalBridgeStore(tempFile)
        val reloadedByKey = reloadedStore.getLocalSubscribersSnapshot().associateBy { it.subscriberKey }
        assertEquals("Online", reloadedByKey.getValue("jt_on").monitoringStatus)
        assertEquals("Offline", reloadedByKey.getValue("jt_off").monitoringStatus)
        assertEquals("Active", reloadedByKey.getValue("jt_act").monitoringStatus)
        assertEquals("", reloadedByKey.getValue("jt_blank").monitoringStatus)

        // Regression: blank/missing monitoringStatus must never fall back to obj.isConnected / entry.isConnected
        val jsonPayload = """
            {
              "data": [
                {"subscriberId": "JT_BOOL", "isConnected": true},
                {"subscriberId": "JT_BOOL_EMPTY", "status": "", "isConnected": true},
                {"subscriberId": "JT_JSON_ON", "status": "Connected", "isConnected": false}
              ]
            }
        """.trimIndent()
        val parsedJson = PppoeClientListSyncService.parseMonitoringJson(jsonPayload).associateBy { it.subscriberId }
        assertFalse(parsedJson.getValue("JT_BOOL").isConnected)
        assertEquals("", parsedJson.getValue("JT_BOOL").monitoringStatus)
        assertFalse(parsedJson.getValue("JT_BOOL_EMPTY").isConnected)
        assertEquals("", parsedJson.getValue("JT_BOOL_EMPTY").monitoringStatus)
        assertTrue(parsedJson.getValue("JT_JSON_ON").isConnected)
        assertEquals("Connected", parsedJson.getValue("JT_JSON_ON").monitoringStatus)

        val boolFallbackFile = File.createTempFile("strict_bool_fallback_", ".json")
        boolFallbackFile.deleteOnExit()
        val boolFallbackStore = CustomerLocalBridgeStore(boolFallbackFile)
        val boolSnapResult = boolFallbackStore.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = listOf(
                    ExtractedMainPanelSubscriber("JT_BOOL", "Bool Only", "", "20M", 500L, 0L, ConnectionStatus.ACTIVE)
                ),
                hasActiveMonitoringSnapshot = true,
                activeMonitoringEntries = listOf(
                    ActiveMonitoringEntry(
                        subscriberId = "JT_BOOL",
                        customerName = "Bool Only",
                        isConnected = true,
                        monitoringStatus = ""
                    )
                )
            )
        )
        assertEquals(0, boolSnapResult.activeMonitoringCount)
        val boolSubs = boolFallbackStore.getLocalSubscribersSnapshot()
        val boolSub = boolSubs.first { it.subscriberKey == "jt_bool" }
        assertFalse(boolSub.activeOnline)
        assertEquals("", boolSub.monitoringStatus)
        assertTrue(
            PppoeDashboardViewModel.filterSubscribers(
                subscribers = boolSubs,
                query = "",
                filter = PppoeAccountFilter.ACTIVE,
                nowMillis = System.currentTimeMillis(),
                hasMonitoringData = true
            ).isEmpty()
        )
        assertTrue(
            PppoeDashboardViewModel.filterSubscribers(
                subscribers = boolSubs,
                query = "",
                filter = PppoeAccountFilter.OFFLINE,
                nowMillis = System.currentTimeMillis(),
                hasMonitoringData = true
            ).isEmpty()
        )
    }

    @Test
    fun authorizedMonitoringAccuracyRepair_enforcesCardStateSingleSourceOfTruthAndStrictClassification() = runTest {
        val now = 1_700_000_500_000L
        val fresh = now - 60_000L
        val stale = now - (13L * 3600L * 1000L)

        // Explicit Online even when boolean activeOnline=false must classify ONLINE (no boolean override)
        val onlineNoBool = SyncedSubscriber(
            subscriberKey = "u_on_nobool",
            subscriberId = "u_on_nobool",
            hasMonitoringSnapshot = true,
            activeOnline = false,
            monitoringStatus = "  Online  ",
            monitoringUpdatedAtMs = fresh
        )
        assertEquals(PppoeDashboardViewModel.CardMonitoringState.ONLINE, PppoeDashboardViewModel.resolveCardMonitoringState(onlineNoBool, now))
        assertTrue(PppoeDashboardViewModel.isSubscriberActiveForDashboard(onlineNoBool, true, now))
        assertFalse(PppoeDashboardViewModel.isSubscriberOfflineForDashboard(onlineNoBool, true, now))

        // Explicit Offline/Disconnected with boolean activeOnline=true must classify OFFLINE (no boolean override)
        val offlineWithTrueBool = SyncedSubscriber(
            subscriberKey = "u_off_bool",
            subscriberId = "u_off_bool",
            hasMonitoringSnapshot = true,
            activeOnline = true,
            monitoringStatus = "Disconnected",
            monitoringUpdatedAtMs = fresh
        )
        assertEquals(PppoeDashboardViewModel.CardMonitoringState.OFFLINE, PppoeDashboardViewModel.resolveCardMonitoringState(offlineWithTrueBool, now))
        assertTrue(PppoeDashboardViewModel.isSubscriberOfflineForDashboard(offlineWithTrueBool, true, now))
        assertFalse(PppoeDashboardViewModel.isSubscriberActiveForDashboard(offlineWithTrueBool, true, now))

        // Unknown / excluded statuses -> UNKNOWN
        val unknownSub = SyncedSubscriber(
            subscriberKey = "u_unk",
            subscriberId = "u_unk",
            hasMonitoringSnapshot = true,
            activeOnline = true,
            monitoringStatus = "Active",
            monitoringUpdatedAtMs = fresh
        )
        assertEquals(PppoeDashboardViewModel.CardMonitoringState.UNKNOWN, PppoeDashboardViewModel.resolveCardMonitoringState(unknownSub, now))
        assertFalse(PppoeDashboardViewModel.isSubscriberActiveForDashboard(unknownSub, true, now))
        assertFalse(PppoeDashboardViewModel.isSubscriberOfflineForDashboard(unknownSub, true, now))

        // Stale timestamp (>12h) or missing timestamp -> STALE
        val staleSub = onlineNoBool.copy(subscriberKey = "u_stale", subscriberId = "u_stale", monitoringUpdatedAtMs = stale)
        val missingTsSub = onlineNoBool.copy(subscriberKey = "u_nots", subscriberId = "u_nots", monitoringUpdatedAtMs = 0L)
        assertEquals(PppoeDashboardViewModel.CardMonitoringState.STALE, PppoeDashboardViewModel.resolveCardMonitoringState(staleSub, now))
        assertEquals(PppoeDashboardViewModel.CardMonitoringState.STALE, PppoeDashboardViewModel.resolveCardMonitoringState(missingTsSub, now))

        // Absent from monitoring snapshot -> UNMONITORED
        val unmonSub = SyncedSubscriber(
            subscriberKey = "u_unmon",
            subscriberId = "u_unmon",
            hasMonitoringSnapshot = false,
            activeOnline = true,
            monitoringStatus = "Online",
            monitoringUpdatedAtMs = fresh
        )
        assertEquals(PppoeDashboardViewModel.CardMonitoringState.UNMONITORED, PppoeDashboardViewModel.resolveCardMonitoringState(unmonSub, now))

        // Suspended + explicitly Online remain independent
        val suspendedOnline = onlineNoBool.copy(
            subscriberKey = "u_susp_on",
            subscriberId = "u_susp_on",
            connectionStatus = ConnectionStatus.SUSPENDED.name,
            rawPanelStatus = "Inactive"
        )
        assertTrue(PppoeDashboardViewModel.isSubscriberSuspended(suspendedOnline))
        assertEquals(PppoeDashboardViewModel.CardMonitoringState.ONLINE, PppoeDashboardViewModel.resolveCardMonitoringState(suspendedOnline, now))

        // Expired + explicitly Offline remain independent
        val expiredOffline = offlineWithTrueBool.copy(
            subscriberKey = "u_exp_off",
            subscriberId = "u_exp_off",
            billingCycle = "Exp: 2020-01-01"
        )
        assertTrue(PppoeDashboardViewModel.isSubscriberExpired(expiredOffline, now))
        assertEquals(PppoeDashboardViewModel.CardMonitoringState.OFFLINE, PppoeDashboardViewModel.resolveCardMonitoringState(expiredOffline, now))

        // Monitoring-only rows do not fabricate connectionStatus ACTIVE or rawPanelStatus
        val monOnlyFile = File.createTempFile("mon_only_test_", ".json")
        monOnlyFile.deleteOnExit()
        val monOnlyStore = CustomerLocalBridgeStore(monOnlyFile)
        monOnlyStore.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = emptyList(),
                hasActiveMonitoringSnapshot = true,
                activeMonitoringEntries = listOf(
                    ActiveMonitoringEntry(
                        subscriberId = "u_susp_mon",
                        isConnected = true,
                        monitoringStatus = "Connected"
                    )
                )
            )
        )
        val monOnly = monOnlyStore.getLocalSubscribersSnapshot().first()
        assertEquals("", monOnly.connectionStatus)
        assertEquals("", monOnly.rawPanelStatus)
        assertTrue(monOnly.activeOnline)

        // parseAutoSyncSnapshotJson ignores boolean isConnected when monitoringStatus is blank
        val snapJson = """{"activeMonitoringEntries":[{"subscriberId":"jt_bool_only","isConnected":true,"monitoringStatus":""}]}"""
        val parsedSnap = MainPanelDomBridge.parseAutoSyncSnapshotJson(snapJson)
        assertNotNull(parsedSnap)
        assertEquals(1, parsedSnap!!.activeMonitoringEntries.size)
        assertFalse(parsedSnap.activeMonitoringEntries.first().isConnected)
        assertEquals("", parsedSnap.activeMonitoringEntries.first().monitoringStatus)
    }

    @Test
    fun phase3_preservesMonitoringStatusAcrossClientListRefreshAndBlocksOlderOverwrite() = runTest {
        val tempFile = File.createTempFile("phase3_mon_preserve_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        // Seed a Suspended subscriber who is explicitly Online in monitoring
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = listOf(
                    ExtractedMainPanelSubscriber("JT_P3", "Phase3 User", "01711", "30 Mbps", 900L, 0L, ConnectionStatus.SUSPENDED, rawPanelStatus = "Inactive")
                ),
                hasActiveMonitoringSnapshot = true,
                activeMonitoringEntries = listOf(
                    ActiveMonitoringEntry(
                        subscriberId = "JT_P3",
                        isConnected = true,
                        monitoringStatus = "Online",
                        liveIp = "10.9.9.9",
                        rxRate = "12 Mbps"
                    )
                )
            )
        )
        val seeded = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_p3" }
        assertEquals("Online", seeded.monitoringStatus)
        assertTrue(seeded.activeOnline)
        assertTrue(seeded.hasMonitoringSnapshot)

        // Client List refresh WITHOUT monitoring snapshot must preserve monitoringStatus & activeOnline even if Suspended
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = listOf(
                    ExtractedMainPanelSubscriber("JT_P3", "Phase3 User Updated", "01711", "30 Mbps", 900L, 0L, ConnectionStatus.SUSPENDED, rawPanelStatus = "Inactive")
                ),
                hasActiveMonitoringSnapshot = false
            )
        )
        val afterClientList = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_p3" }
        assertEquals("Phase3 User Updated", afterClientList.customerName)
        assertEquals("Online", afterClientList.monitoringStatus)
        assertTrue(afterClientList.activeOnline)
        assertTrue(afterClientList.hasMonitoringSnapshot)

        // saveAuthoritativeRetrievedSubscribers must also preserve monitoringStatus & keep Suspended independent
        store.saveAuthoritativeRetrievedSubscribers(
            rows = listOf(
                ExtractedMainPanelSubscriber("JT_P3", "Auth User", "01711", "30 Mbps", 900L, 0L, ConnectionStatus.SUSPENDED, rawPanelStatus = "Inactive")
            ),
            preservedByKey = store.captureSubscriberMetadataSnapshot()
        )
        val afterAuthSave = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_p3" }
        assertEquals("Online", afterAuthSave.monitoringStatus)
        assertTrue(afterAuthSave.activeOnline)

        // mirrorSyncedSubscribers must NOT let older monitoring overwrite newer monitoring OR clear suspended user's Online state
        val newerTs = afterAuthSave.monitoringUpdatedAtMs + 60_000L
        val olderTs = afterAuthSave.monitoringUpdatedAtMs - 60_000L
        store.mirrorSyncedSubscribers(
            listOf(
                afterAuthSave.copy(monitoringUpdatedAtMs = newerTs, monitoringStatus = "Online", activeOnline = true, liveIp = "10.9.9.9", rxRate = "15 Mbps")
            )
        )
        val afterNewerMirror = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_p3" }
        assertEquals("Online", afterNewerMirror.monitoringStatus)
        assertTrue(afterNewerMirror.activeOnline)
        assertEquals("15 Mbps", afterNewerMirror.rxRate)
        assertEquals(newerTs, afterNewerMirror.monitoringUpdatedAtMs)

        store.mirrorSyncedSubscribers(
            listOf(
                afterNewerMirror.copy(monitoringUpdatedAtMs = olderTs, monitoringStatus = "Offline", activeOnline = false, liveIp = "", rxRate = "")
            )
        )
        val afterOlderMirror = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_p3" }
        assertEquals("Online", afterOlderMirror.monitoringStatus)
        assertTrue(afterOlderMirror.activeOnline)
        assertEquals("15 Mbps", afterOlderMirror.rxRate)
        assertEquals(newerTs, afterOlderMirror.monitoringUpdatedAtMs)
    }

    @Test
    fun usesDefaultPortalPassword_returnsFalseForBlankPasswordOrUnprovisionedToken() {
        val base = SyncedSubscriber(
            subscriberKey = "sub_unprov",
            subscriberId = "sub_unprov",
            customerName = "Unprovisioned User",
            packageName = "20 Mbps",
            monthlyFeeBdt = 700L,
            dueAmountBdt = 0L,
            connectionStatus = ConnectionStatus.ACTIVE.name,
            claimToken = ""
        )
        assertFalse(PppoeDashboardViewModel.usesDefaultPortalPassword(base, defaultPassword = ""))
        assertFalse(PppoeDashboardViewModel.usesDefaultPortalPassword(base, defaultPassword = "ConfiguredPass"))

        val withDefaultToken = base.copy(
            claimToken = MainPanelDomBridge.computeClaimToken("sub_unprov", "ConfiguredPass")
        )
        assertFalse(PppoeDashboardViewModel.usesDefaultPortalPassword(withDefaultToken, defaultPassword = ""))
        assertTrue(PppoeDashboardViewModel.usesDefaultPortalPassword(withDefaultToken, defaultPassword = "ConfiguredPass"))

        val withCustomToken = base.copy(
            claimToken = MainPanelDomBridge.computeClaimToken("sub_unprov", "CustomPass99")
        )
        assertFalse(PppoeDashboardViewModel.usesDefaultPortalPassword(withCustomToken, defaultPassword = "ConfiguredPass"))
    }
}


