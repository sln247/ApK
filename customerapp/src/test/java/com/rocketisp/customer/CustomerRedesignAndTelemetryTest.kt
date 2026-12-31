package com.rocketisp.customer

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.rocketisp.customer.data.CachedIspTelemetrySnapshot
import com.rocketisp.customer.data.IspTelemetryResolver
import com.rocketisp.customer.data.IspTelemetrySnapshot
import com.rocketisp.customer.data.IspTelemetrySourceStatus
import com.rocketisp.customer.data.IspTrafficGraphPoint
import com.rocketisp.customer.data.NetworkDiagnosticReport
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ConnectionStatus
import com.rocketisp.customer.model.SyncedSubscriber
import com.rocketisp.customer.ui.ConnectionDiagnosticsCard
import com.rocketisp.customer.ui.CustomerLoginContent
import com.rocketisp.customer.ui.CustomerLoginUiState
import com.rocketisp.customer.ui.CustomerOverviewTab
import com.rocketisp.customer.ui.CustomerProfileTab
import com.rocketisp.customer.ui.CustomerUiState
import com.rocketisp.customer.ui.CustomerUsageTab
import com.rocketisp.customer.ui.theme.AppLanguage
import com.rocketisp.customer.ui.theme.AppLanguagePrefs
import com.rocketisp.customer.ui.theme.BengaliStrings
import com.rocketisp.customer.ui.theme.EnglishStrings
import com.rocketisp.customer.ui.theme.RocketCareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp")
class CustomerRedesignAndTelemetryTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun resetLanguage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        AppLanguagePrefs.resetForTest()
        AppLanguagePrefs.setLanguage(context, AppLanguage.ENGLISH)
    }

    @Test
    fun appLanguagePrefs_persistsAndSwitchesBetweenEnglishAndBengali() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(AppLanguage.ENGLISH, AppLanguagePrefs.getLanguage(context))

        AppLanguagePrefs.setLanguage(context, AppLanguage.BENGALI)
        assertEquals(AppLanguage.BENGALI, AppLanguagePrefs.languageFlow.value)

        AppLanguagePrefs.resetForTest()
        assertEquals(AppLanguage.BENGALI, AppLanguagePrefs.getLanguage(context))
    }

    @Test
    fun languageToggleChip_switchesLoginContentBetweenEnglishAndBengaliLive() {
        composeRule.setContent {
            val langState = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(AppLanguage.ENGLISH)
            }
            RocketCareTheme(
                appLanguage = langState.value,
                onLanguageChange = { langState.value = it }
            ) {
                CustomerLoginContent(
                    uiState = CustomerLoginUiState(),
                    isAutoSigningIn = false,
                    connectedEmail = null,
                    isCloudConnected = false,
                    ispName = "Rocket ISP",
                    supportNotice = null,
                    onUsernameChange = {},
                    onClearUsername = {},
                    onPasswordChange = {},
                    onTogglePasswordVisibility = {},
                    onSubmit = {},
                    onGoogleSignInClick = {},
                    onSwitchAccountClick = {}
                )
            }
        }

        composeRule.onNodeWithText(EnglishStrings.welcomeBack).assertIsDisplayed()
        composeRule.onNodeWithTag("language_toggle_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(BengaliStrings.welcomeBack).assertIsDisplayed()
    }

    @Test
    fun ispTelemetryResolver_enforcesStrictPanelSourceStaleOfflineUnavailableAndIsolation() {
        val nowMs = 1_700_000_100_000L

        // 1. Missing monitoring snapshot & no cache -> UNAVAILABLE with empty graph
        val unavailable = IspTelemetryResolver.resolve(synced = null, cached = null, nowMs = nowMs)
        assertEquals(IspTelemetrySourceStatus.UNAVAILABLE, unavailable.status)
        assertFalse(unavailable.isPppoeOnline)
        assertTrue(unavailable.graphSamples.isEmpty())
        assertEquals("", unavailable.liveRxRate)

        // 2. Fresh live ISP panel snapshot -> LIVE_ISP_PANEL with exact values
        val liveSub = SyncedSubscriber(
            subscriberKey = "jt_102",
            subscriberId = "JT_102",
            activeOnline = true,
            hasMonitoringSnapshot = true,
            monitoringStatus = "Online",
            liveIp = "10.20.30.102",
            uptime = "01:15:00",
            rxRate = "48.2 Mbps",
            txRate = "19.5 Mbps",
            rxTotal = "3.2 GB",
            txTotal = "750 MB",
            peakRxRate = "60.0 Mbps",
            peakTxRate = "24.0 Mbps",
            pingDetails = "4 ms • 0% loss",
            monitoringUpdatedAtMs = nowMs - 5_000L,
            trafficSamplesCsv = "48200000|19500000|${nowMs - 5_000L}"
        )
        val cached = IspTelemetryResolver.updateCachedSnapshot(null, liveSub, nowMs)
        val liveResolved = IspTelemetryResolver.resolve(liveSub, cached, nowMs)
        assertEquals(IspTelemetrySourceStatus.LIVE_ISP_PANEL, liveResolved.status)
        assertTrue(liveResolved.isPppoeOnline)
        assertFalse(liveResolved.isRatesStale)
        assertEquals("48.2 Mbps", liveResolved.liveRxRate)
        assertEquals("19.5 Mbps", liveResolved.liveTxRate)
        assertEquals("60.0 Mbps", liveResolved.peakRxRate)
        assertEquals("3.2 GB", liveResolved.totalRxData)
        assertEquals("4 ms • 0% loss", liveResolved.ispPing)
        assertEquals(1, liveResolved.graphSamples.size)

        // 2b. Extra whitespace & case normalization for Connected -> LIVE_ISP_PANEL
        val wsConnected = IspTelemetryResolver.resolve(
            synced = liveSub.copy(monitoringStatus = "  Connected  ", activeOnline = false),
            cached = cached,
            nowMs = nowMs
        )
        assertEquals(IspTelemetrySourceStatus.LIVE_ISP_PANEL, wsConnected.status)
        assertTrue(wsConnected.isPppoeOnline)

        // 2c. Live snapshot within 180s Cloud Connect sync cycle must stay LIVE_ISP_PANEL (not prematurely stale at 45s)
        assertTrue(IspTelemetryResolver.STALE_THRESHOLD_MS >= 180_000L)
        val midCycleLive = IspTelemetryResolver.resolve(
            synced = liveSub,
            cached = cached,
            nowMs = nowMs + 180_000L
        )
        assertEquals(IspTelemetrySourceStatus.LIVE_ISP_PANEL, midCycleLive.status)
        assertTrue(midCycleLive.isPppoeOnline)
        assertFalse(midCycleLive.isRatesStale)

        // 3. Aged snapshot (> STALE_THRESHOLD_MS) -> STALE_DATA preserving last valid timestamp & cached speeds
        val staleResolved = IspTelemetryResolver.resolve(
            synced = liveSub,
            cached = cached,
            nowMs = nowMs + IspTelemetryResolver.STALE_THRESHOLD_MS + 10_000L
        )
        assertEquals(IspTelemetrySourceStatus.STALE_DATA, staleResolved.status)
        assertTrue(staleResolved.isRatesStale)
        assertFalse(staleResolved.isPppoeOnline)
        assertEquals(nowMs - 5_000L, staleResolved.lastValidRateTimestampMs)
        assertEquals("48.2 Mbps", staleResolved.liveRxRate)

        // 4. Panel offline -> DISCONNECTED (never falls back to online) & ISP Ping cleared
        val offlineSub = liveSub.copy(
            activeOnline = false,
            monitoringStatus = "Offline",
            rxRate = "",
            txRate = "",
            pingDetails = "",
            monitoringUpdatedAtMs = nowMs
        )
        val offlineResolved = IspTelemetryResolver.resolve(offlineSub, cached, nowMs + 1_000L)
        assertEquals(IspTelemetrySourceStatus.DISCONNECTED, offlineResolved.status)
        assertFalse(offlineResolved.isPppoeOnline)
        assertEquals("", offlineResolved.ispPing)

        // 4b. Stale offline snapshot -> STALE_DATA (NOT DISCONNECTED)
        val staleOffline = IspTelemetryResolver.resolve(
            synced = offlineSub.copy(monitoringUpdatedAtMs = nowMs - IspTelemetryResolver.STALE_THRESHOLD_MS - 5_000L),
            cached = cached,
            nowMs = nowMs
        )
        assertEquals(IspTelemetrySourceStatus.STALE_DATA, staleOffline.status)
        assertFalse(staleOffline.isPppoeOnline)

        // 4c. Unknown / empty / excluded statuses must NEVER map to LIVE_ISP_PANEL or DISCONNECTED even if activeOnline=true
        for (rawStatus in listOf("", "Active", "Suspended", "Inactive", "Up", "Down", "Running", "true", "false", "yes", "no", "Not Connected")) {
            val unknownRes = IspTelemetryResolver.resolve(
                synced = liveSub.copy(monitoringStatus = rawStatus, activeOnline = true, monitoringUpdatedAtMs = nowMs),
                cached = null,
                nowMs = nowMs + 1_000L
            )
            assertEquals("Expected UNKNOWN for '$rawStatus'", IspTelemetrySourceStatus.UNKNOWN, unknownRes.status)
            assertFalse("Expected offline flag false for '$rawStatus'", unknownRes.isPppoeOnline)
        }

        // 4d. Missing monitoringUpdatedAtMs must NOT fall back to general updatedAt
        val missingTsSub = liveSub.copy(
            monitoringUpdatedAtMs = 0L,
            updatedAt = com.google.firebase.Timestamp(java.util.Date(nowMs))
        )
        val missingTsResolved = IspTelemetryResolver.resolve(missingTsSub, null, nowMs)
        assertEquals(IspTelemetrySourceStatus.STALE_DATA, missingTsResolved.status)
        assertEquals(0L, missingTsResolved.measurementTimestampMs)
        assertFalse(missingTsResolved.isPppoeOnline)

        // 5. Cross-customer cache mismatch must be ignored
        val otherCustomerCache = CachedIspTelemetrySnapshot(
            subscriberKey = "other_customer",
            rxRate = "99.0 Mbps",
            txRate = "88.0 Mbps",
            lastValidTimestampMs = nowMs
        )
        val isolated = IspTelemetryResolver.resolve(
            synced = SyncedSubscriber(subscriberKey = "jt_102", hasMonitoringSnapshot = false),
            cached = otherCustomerCache,
            nowMs = nowMs
        )
        assertEquals(IspTelemetrySourceStatus.UNAVAILABLE, isolated.status)
        assertEquals("", isolated.liveRxRate)
    }

    @Test
    fun connectionDiagnosticsCard_displaysIspTrafficUnavailableAndKeepsDevicePingSeparate() {
        val syncedNoTelemetry = SyncedSubscriber(
            subscriberKey = "jt_102",
            subscriberId = "JT_102",
            activeOnline = false,
            hasMonitoringSnapshot = false
        )
        val report = NetworkDiagnosticReport(
            isConnected = true,
            transportLabel = "Wi-Fi",
            isValidated = true,
            isUnmetered = true,
            interfaceName = "wlan0",
            dnsServers = listOf("1.1.1.1"),
            portalLatencyMs = 19L,
            portalHttpCode = 200,
            serverReachable = true,
            pingAvgMs = 18L,
            pingMinMs = 14L,
            pingMaxMs = 23L,
            packetLossPct = 0,
            pingSummary = "Avg 18 ms (14-23 ms) • 0% loss"
        )

        composeRule.setContent {
            RocketCareTheme(appLanguage = AppLanguage.ENGLISH) {
                ConnectionDiagnosticsCard(
                    syncedSubscriber = syncedNoTelemetry,
                    ispTelemetry = IspTelemetrySnapshot(status = IspTelemetrySourceStatus.UNAVAILABLE),
                    report = report,
                    isRunning = false,
                    onRunCheck = {},
                    onReportIssue = {}
                )
            }
        }

        composeRule.onNodeWithTag("network_diagnostic_live_traffic_card").assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_isp_traffic_unavailable_text").assertIsDisplayed()
        composeRule.onNode(
            hasTestTag("network_diagnostic_panel_ping_card") and
                hasAnyDescendant(hasText("Unavailable", substring = true))
        ).assertIsDisplayed()
        composeRule.onNode(
            hasTestTag("network_diagnostic_device_ping_card") and
                hasAnyDescendant(hasText("18 ms", substring = true))
        ).assertIsDisplayed()
    }

    @Test
    fun connectionDiagnosticsCard_displaysLiveIspTrafficAndPanelPingSeparatelyFromDevicePing() {
        val liveSub = SyncedSubscriber(
            subscriberKey = "jt_102",
            subscriberId = "JT_102",
            activeOnline = true,
            hasMonitoringSnapshot = true,
            liveIp = "10.20.30.102"
        )
        val ispTelemetry = IspTelemetrySnapshot(
            status = IspTelemetrySourceStatus.LIVE_ISP_PANEL,
            isPppoeOnline = true,
            hasMonitoringSnapshot = true,
            liveRxRate = "48.2 Mbps",
            liveTxRate = "19.5 Mbps",
            liveRxBps = 48_200_000L,
            liveTxBps = 19_500_000L,
            totalRxData = "3.2 GB",
            totalTxData = "750 MB",
            peakRxRate = "60.0 Mbps",
            peakTxRate = "24.0 Mbps",
            ispPing = "4 ms • 0% loss",
            liveIp = "10.20.30.102",
            measurementTimestampMs = 1_700_000_095_000L,
            lastValidRateTimestampMs = 1_700_000_095_000L
        )
        val report = NetworkDiagnosticReport(
            isConnected = true,
            transportLabel = "Wi-Fi",
            isValidated = true,
            isUnmetered = true,
            interfaceName = "wlan0",
            dnsServers = listOf("1.1.1.1"),
            portalLatencyMs = 27L,
            portalHttpCode = 200,
            serverReachable = true,
            pingAvgMs = 27L,
            pingMinMs = 22L,
            pingMaxMs = 31L,
            packetLossPct = 0,
            pingSummary = "Avg 27 ms (22-31 ms) • 0% loss"
        )

        composeRule.setContent {
            RocketCareTheme(appLanguage = AppLanguage.ENGLISH) {
                ConnectionDiagnosticsCard(
                    syncedSubscriber = liveSub,
                    ispTelemetry = ispTelemetry,
                    report = report,
                    isRunning = false,
                    onRunCheck = {},
                    onReportIssue = {}
                )
            }
        }

        composeRule.onNodeWithText("48.2 Mbps").assertIsDisplayed()
        composeRule.onNodeWithText("19.5 Mbps").assertIsDisplayed()
        composeRule.onNode(
            hasTestTag("network_diagnostic_panel_ping_card") and
                hasAnyDescendant(hasText("4 ms • 0% loss", substring = true))
        ).assertIsDisplayed()
        composeRule.onNode(
            hasTestTag("network_diagnostic_device_ping_card") and
                hasAnyDescendant(hasText("27 ms", substring = true))
        ).assertIsDisplayed()
    }

    @Test
    fun customerUsageTab_showsUnavailableAndEmptyGraphWithoutFakeBarsWhenNoPanelData() {
        composeRule.setContent {
            RocketCareTheme(appLanguage = AppLanguage.ENGLISH) {
                CustomerUsageTab(
                    profile = BillingProfile(customerName = "Test", subscriberId = "JT_102", packageName = "50 Mbps"),
                    syncedSubscriber = null,
                    ispTelemetry = IspTelemetrySnapshot(status = IspTelemetrySourceStatus.UNAVAILABLE),
                    diagnosticReport = null,
                    isRunningDiagnostics = false,
                    onRunDiagnostics = {},
                    onReportIssue = { _, _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("usage_isp_traffic_unavailable_banner").assertIsDisplayed()
        composeRule.onNodeWithText(EnglishStrings.ispGraphEmptyLabel).assertIsDisplayed()
    }

    @Test
    fun customerUsageTab_showsStaleDataBadgeAndTimestampWhenRatesAreStale() {
        val nowMs = System.currentTimeMillis()
        val staleTelemetry = IspTelemetrySnapshot(
            status = IspTelemetrySourceStatus.STALE_DATA,
            isPppoeOnline = true,
            hasMonitoringSnapshot = true,
            isRatesStale = true,
            liveRxRate = "24.5 Mbps",
            liveTxRate = "10.0 Mbps",
            liveRxBps = 24_500_000L,
            liveTxBps = 10_000_000L,
            peakRxRate = "40.0 Mbps",
            peakTxRate = "12.0 Mbps",
            graphSamples = listOf(
                IspTrafficGraphPoint(24_500_000L, 10_000_000L, 24.5f, 10f, nowMs - 60_000L)
            ),
            measurementTimestampMs = nowMs - 60_000L,
            lastValidRateTimestampMs = nowMs - 60_000L
        )

        composeRule.setContent {
            RocketCareTheme(appLanguage = AppLanguage.ENGLISH) {
                CustomerUsageTab(
                    profile = BillingProfile(customerName = "Test", subscriberId = "JT_102", packageName = "50 Mbps"),
                    syncedSubscriber = SyncedSubscriber(subscriberKey = "jt_102", hasMonitoringSnapshot = true, activeOnline = true),
                    ispTelemetry = staleTelemetry,
                    diagnosticReport = null,
                    isRunningDiagnostics = false,
                    onRunDiagnostics = {},
                    onReportIssue = { _, _, _ -> }
                )
            }
        }

        composeRule.onAllNodesWithText(EnglishStrings.dataSourceStale)[0].assertIsDisplayed()
        composeRule.onNodeWithTag("usage_timestamp_label").assertIsDisplayed()
        composeRule.onAllNodesWithText("24.5 Mbps")[0].assertIsDisplayed()
    }

    @Test
    fun overviewAndProfileTabs_renderBilingualBrandControlsAndPreserveActionTags() {
        val profile = BillingProfile(
            userId = "u_1",
            customerName = "Sirajul Islam",
            subscriberId = "RC123456",
            linkedSubscriberKey = "rc123456",
            phoneNumber = "01712345678",
            packageName = "100 Mbps Fiber",
            monthlyFeeBdt = 650L,
            dueAmountBdt = 650L,
            billingCycle = "Monthly • Due 25th",
            connectionStatus = ConnectionStatus.ACTIVE.name
        )
        val ispTelemetry = IspTelemetrySnapshot(
            status = IspTelemetrySourceStatus.LIVE_ISP_PANEL,
            isPppoeOnline = true,
            hasMonitoringSnapshot = true,
            liveRxRate = "96.5 Mbps",
            liveTxRate = "92.3 Mbps",
            liveRxBps = 96_500_000L,
            liveTxBps = 92_300_000L,
            ispPing = "24 ms",
            measurementTimestampMs = System.currentTimeMillis(),
            lastValidRateTimestampMs = System.currentTimeMillis()
        )

        composeRule.setContent {
            val langState = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(AppLanguage.BENGALI)
            }
            RocketCareTheme(
                appLanguage = langState.value,
                onLanguageChange = { langState.value = it }
            ) {
                CustomerOverviewTab(
                    profileState = CustomerUiState.Success(profile),
                    syncedSubscriber = SyncedSubscriber(
                        subscriberKey = "rc123456",
                        subscriberId = "RC123456",
                        activeOnline = true,
                        hasMonitoringSnapshot = true,
                        rxRate = "96.5 Mbps",
                        txRate = "92.3 Mbps",
                        pingDetails = "24 ms"
                    ),
                    ispTelemetry = ispTelemetry,
                    ispConfig = null,
                    payments = emptyList(),
                    complaints = emptyList(),
                    unreadChatCount = 0,
                    screenShareSession = null,
                    isScreenSharing = false,
                    onRunDiagnosticsAndOpenUsage = {},
                    onRefreshBilling = {},
                    onEditContact = {},
                    onPayDueBill = {},
                    onOpenBillTab = {},
                    onOpenComplaint = { _, _, _ -> },
                    onOpenComplaintsTab = {},
                    onOpenLiveChat = {},
                    onAcceptScreenShare = {},
                    onOpenScreenShareConsent = {},
                    onStopOrDeclineScreenShare = {}
                )
            }
        }

        composeRule.onNodeWithText(BengaliStrings.internetConnected).assertIsDisplayed()
        composeRule.onNodeWithText("96.5 Mbps").assertIsDisplayed()
        composeRule.onNodeWithText("92.3 Mbps").assertIsDisplayed()
        composeRule.onNodeWithText("24 ms").assertIsDisplayed()
        composeRule.onNodeWithTag("overview_pay_bill_card").assertIsDisplayed()
        composeRule.onNodeWithTag("overview_diagnostics_tile").assertIsDisplayed()
        composeRule.onNodeWithTag("edit_contact_button").assertIsDisplayed()
    }

    @Test
    fun customerProfileTab_languageCardsSwitchToBengali() {
        var selectedLang = AppLanguage.ENGLISH
        composeRule.setContent {
            val langState = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(AppLanguage.ENGLISH)
            }
            RocketCareTheme(
                appLanguage = langState.value,
                onLanguageChange = {
                    selectedLang = it
                    langState.value = it
                }
            ) {
                CustomerProfileTab(
                    profile = BillingProfile(customerName = "Test User", subscriberId = "JT_102"),
                    syncedSubscriber = null,
                    userDisplayName = "JT_102",
                    hasAppUpdateAvailable = false,
                    onEditContact = {},
                    onCheckAppUpdate = {},
                    onSignOut = {}
                )
            }
        }

        composeRule.onNodeWithTag("profile_language_bn").performClick()
        composeRule.waitForIdle()
        assertEquals(AppLanguage.BENGALI, selectedLang)
        composeRule.onNodeWithText(BengaliStrings.accountDetailsTitle).assertIsDisplayed()
    }
}
