package com.rocketisp.customer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.Timestamp
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.data.PppoeClaimUtils
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ConnectionStatus
import com.rocketisp.customer.model.IspPublicConfig
import com.rocketisp.customer.model.MfsPayment
import com.rocketisp.customer.model.PaymentStatus
import com.rocketisp.customer.model.SyncedSubscriber
import com.rocketisp.customer.ui.CustomerPortalViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomerAppLogicTest {

    @Test
    fun appName_isRocketCare() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Rocket Care", context.getString(R.string.app_name))
    }

    @Test
    fun customerSessionPrefs_savesAndClearsActivePppoeSession() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        CustomerSessionPrefs.clearSession(context)
        assertNull(CustomerSessionPrefs.getCurrentSession(context))

        CustomerSessionPrefs.saveSession(context, "rafiqul_net", "rafiqul_net")
        val saved = CustomerSessionPrefs.getCurrentSession(context)
        assertEquals("rafiqul_net", saved?.subscriberKey)
        assertEquals("rafiqul_net", saved?.subscriberId)

        CustomerSessionPrefs.clearSession(context)
        assertNull(CustomerSessionPrefs.getCurrentSession(context))
    }

    @Test
    fun pppoeClaimUtils_normalizesIdsAndComputesDeterministicToken() {
        val keyA = PppoeClaimUtils.normalizeSubscriberKey("  10.20.30.40 ")
        val keyB = PppoeClaimUtils.normalizeSubscriberKey("User@Home-01")
        assertEquals("10_20_30_40", keyA)
        assertEquals("user_home-01", keyB)

        val token1 = PppoeClaimUtils.computeClaimToken("10.20.30.40", "1133")
        val token2 = PppoeClaimUtils.computeClaimToken("10_20_30_40", " 1133 ")
        val wrongToken = PppoeClaimUtils.computeClaimToken("10.20.30.40", "9999")
        assertEquals(64, token1.length)
        assertEquals(token1, token2)
        assertNotEquals(token1, wrongToken)

        // Exact single-colon separator parity with MainPanelDomBridge & firestore.rules
        val sl110Key = PppoeClaimUtils.normalizeSubscriberKey("SL@110")
        assertEquals("sl_110", sl110Key)
        val expectedDigest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("sl_110:1133".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals(expectedDigest, PppoeClaimUtils.computeClaimToken("SL@110", "1133"))
    }

    @Test
    fun repositoryNormalizers_formatTrxIdAndSenderDigits() {
        assertEquals("BL9988AX12", CustomerPortalRepository.normalizeTrxId(" bl9988ax12  "))
        assertEquals("01711000000", CustomerPortalRepository.normalizeAccountNumber("+01711-000000"))
    }

    @Test
    fun paymentModel_defaultsToPendingAdminVerifyStatus() {
        val defaultPayment = MfsPayment()
        assertEquals(PaymentStatus.SUBMITTED.name, defaultPayment.status)
        assertEquals("Pending Admin Verify", PaymentStatus.SUBMITTED.label)
        assertEquals("Paid / Verified", PaymentStatus.VERIFIED.label)
        assertEquals("Rejected by Admin", PaymentStatus.REJECTED.label)
    }

    @Test
    fun mergeSyncedBillingProfile_clearsDueAndSetsActiveAfterAdminVerification() {
        val base = BillingProfile(
            userId = "uid_123",
            customerName = "Rafiqul Islam",
            subscriberId = "rafiqul_net",
            linkedSubscriberKey = "rafiqul_net",
            packageName = "Rocket 30 Mbps",
            monthlyFeeBdt = 800L,
            dueAmountBdt = 800L,
            connectionStatus = ConnectionStatus.DUE.name,
            updatedAt = Timestamp(5000L, 0) // Newer local customer contact edit timestamp
        )
        val syncedAfterAdminVerify = SyncedSubscriber(
            subscriberKey = "rafiqul_net",
            subscriberId = "rafiqul_net",
            customerName = "Rafiqul Islam",
            phoneNumber = "01711000000",
            packageName = "Rocket 50 Mbps",
            monthlyFeeBdt = 1000L,
            dueAmountBdt = 0L,
            billingCycle = "Monthly • Paid",
            connectionStatus = ConnectionStatus.ACTIVE.name,
            updatedAt = Timestamp(2000L, 0)
        )
        val config = IspPublicConfig(
            bkashMerchantNumber = "01700000001",
            nagadMerchantNumber = "01800000002",
            rocketMerchantNumber = "01900000003"
        )

        val merged = CustomerPortalViewModel.mergeSyncedBillingProfile(
            base = base,
            synced = syncedAfterAdminVerify,
            config = config
        )

        assertEquals(0L, merged.dueAmountBdt)
        assertEquals(1000L, merged.monthlyFeeBdt)
        assertEquals("Rocket 50 Mbps", merged.packageName)
        assertEquals(ConnectionStatus.ACTIVE.name, merged.connectionStatus)
        assertEquals("01700000001", merged.bkashMerchantNumber)
        assertEquals("01800000002", merged.nagadMerchantNumber)
        assertEquals("01900000003", merged.rocketMerchantNumber)
    }

    @Test
    fun synthesizeBillingProfile_restoresDueAndTariffWhenProfileDocUnavailable() {
        val synced = SyncedSubscriber(
            subscriberKey = "sl_110",
            subscriberId = "SL@110",
            customerName = "Client 110",
            phoneNumber = "01711112222",
            packageName = "Rocket 50 Mbps",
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

        val synthesized = CustomerPortalViewModel.synthesizeBillingProfile(
            userId = "uid_care_1",
            synced = synced,
            config = config
        )

        assertEquals("uid_care_1", synthesized.userId)
        assertEquals("SL@110", synthesized.subscriberId)
        assertEquals("sl_110", synthesized.linkedSubscriberKey)
        assertEquals("Rocket 50 Mbps", synthesized.packageName)
        assertEquals(1000L, synthesized.monthlyFeeBdt)
        assertEquals(0L, synthesized.dueAmountBdt)
        assertEquals(ConnectionStatus.ACTIVE.name, synthesized.connectionStatus)
        assertEquals("01700000001", synthesized.bkashMerchantNumber)
    }

    @Test
    fun chatAndScreenShareModels_preserveMonitoringAndSessionDefaults() {
        val sub = SyncedSubscriber(
            subscriberKey = "sl_110",
            subscriberId = "SL@110",
            rawPanelStatus = "Inactive",
            activeOnline = false,
            hasMonitoringSnapshot = true,
            zoneArea = "Zone A",
            subZoneBox = "Box 4"
        )
        assertEquals("Inactive", sub.rawPanelStatus)
        assertEquals("Zone A", sub.zoneArea)

        val chatThread = com.rocketisp.customer.model.SupportChatThread(
            subscriberKey = "sl_110",
            subscriberId = "SL@110",
            lastSenderRole = "CUSTOMER",
            unreadForAdmin = 1L
        )
        assertEquals(1L, chatThread.unreadForAdmin)
        assertEquals(0L, chatThread.unreadForCustomer)

        val msg = com.rocketisp.customer.model.SupportChatMessage(
            senderRole = "CUSTOMER",
            text = "Hello Admin"
        )
        assertEquals("Hello Admin", msg.text)

        val share = com.rocketisp.customer.model.ScreenShareSession(
            subscriberKey = "sl_110",
            status = "SHARING"
        )
        assertEquals("SHARING", share.status)
        assertEquals(0L, share.frameSeq)
    }

    @Test
    fun customerSessionPrefs_keepsSubscriberSessionInMemoryAndPurgesLegacyCaches() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("rocket_care_session", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("subscriber_key", "old_subscriber")
            .putString("subscriber_id", "old_subscriber")
            .putString("cached_billing_profile_uid_old", "{\"subscriberId\":\"old_subscriber\"}")
            .putString("cached_isp_telemetry_uid_old", "{\"rxRate\":\"10 Mbps\"}")
            .putString("cached_isp_notices_v1", "[]")
            .apply()

        CustomerSessionPrefs.clearSession(context)
        assertFalse(prefs.contains("subscriber_key"))
        assertFalse(prefs.contains("subscriber_id"))
        assertFalse(prefs.all.keys.any { it.startsWith("cached_billing_profile_") })
        assertFalse(prefs.all.keys.any { it.startsWith("cached_isp_telemetry_") })
        assertFalse(prefs.contains("cached_isp_notices_v1"))

        CustomerSessionPrefs.saveSession(context, "sl_110", "SL@110")
        assertEquals("sl_110", CustomerSessionPrefs.getCurrentSession(context)?.subscriberKey)
        assertFalse(prefs.contains("subscriber_key"))
        assertFalse(prefs.contains("subscriber_id"))
    }

    @Test
    fun mergeSyncedBillingProfile_keepsNewerVerifiedClearedProfileOverOlderSyncedDue() {
        val verifiedProfile = BillingProfile(
            userId = "uid_123",
            customerName = "Client 110",
            subscriberId = "SL@110",
            linkedSubscriberKey = "sl_110",
            packageName = "Rocket 50 Mbps",
            monthlyFeeBdt = 1000L,
            dueAmountBdt = 0L,
            billingCycle = "Monthly • Due 10th",
            connectionStatus = ConnectionStatus.ACTIVE.name,
            updatedAt = Timestamp(9000L, 0)
        )
        val olderSynced = SyncedSubscriber(
            subscriberKey = "sl_110",
            subscriberId = "SL@110",
            customerName = "Client 110",
            packageName = "Rocket 50 Mbps",
            monthlyFeeBdt = 1000L,
            dueAmountBdt = 1000L,
            connectionStatus = ConnectionStatus.DUE.name,
            updatedAt = Timestamp(4000L, 0)
        )
        val merged = CustomerPortalViewModel.mergeSyncedBillingProfile(
            base = verifiedProfile,
            synced = olderSynced,
            config = null
        )
        assertEquals(0L, merged.dueAmountBdt)
        assertEquals(ConnectionStatus.ACTIVE.name, merged.connectionStatus)
    }

    @Test
    fun syncedSubscriber_preservesLiveTrafficAndPingDetails() {
        val sub = SyncedSubscriber(
            subscriberKey = "jt_102",
            subscriberId = "JT_102",
            activeOnline = true,
            hasMonitoringSnapshot = true,
            liveIp = "10.20.30.102",
            uptime = "02:30:10",
            rxRate = "15.6 Mbps",
            txRate = "7.2 Mbps",
            rxTotal = "4.8 GB",
            txTotal = "1.1 GB",
            pingDetails = "Avg 3 ms • 0% loss"
        )
        assertEquals("15.6 Mbps", sub.rxRate)
        assertEquals("7.2 Mbps", sub.txRate)
        assertEquals("4.8 GB", sub.rxTotal)
        assertEquals("1.1 GB", sub.txTotal)
        assertEquals("Avg 3 ms • 0% loss", sub.pingDetails)
    }
}
