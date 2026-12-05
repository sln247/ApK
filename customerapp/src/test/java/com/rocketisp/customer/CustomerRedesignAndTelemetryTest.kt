package com.rocketisp.customer

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.rocketisp.customer.data.CustomerNetworkDiagnostics
import com.rocketisp.customer.data.LiveTrafficSample
import com.rocketisp.customer.data.NetworkDiagnosticReport
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ComplaintStatus
import com.rocketisp.customer.model.ConnectionStatus
import com.rocketisp.customer.model.SyncedSubscriber
import com.rocketisp.customer.ui.ConnectionDiagnosticsCard
import com.rocketisp.customer.ui.CustomerLoginContent
import com.rocketisp.customer.ui.CustomerLoginUiState
import com.rocketisp.customer.ui.CustomerOverviewTab
import com.rocketisp.customer.ui.CustomerProfileTab
import com.rocketisp.customer.ui.CustomerUiState
import com.rocketisp.customer.ui.theme.AppLanguage
import com.rocketisp.customer.ui.theme.AppLanguagePrefs
import com.rocketisp.customer.ui.theme.BengaliStrings
import com.rocketisp.customer.ui.theme.EnglishStrings
import com.rocketisp.customer.ui.theme.RocketCareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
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

        // Reset in-memory flag and reload from SharedPreferences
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
    fun connectionDiagnosticsCard_displaysLiveTrafficAndPingEvenWhenPanelTelemetryBlank() {
        val syncedNoTelemetry = SyncedSubscriber(
            subscriberKey = "jt_102",
            subscriberId = "JT_102",
            activeOnline = true,
            hasMonitoringSnapshot = true,
            liveIp = "10.20.30.102",
            uptime = "01:15:00",
            rxRate = "",
            txRate = "",
            pingDetails = ""
        )
        val liveSample = LiveTrafficSample(
            rxBps = 12_400_000L,
            txBps = 4_200_000L,
            rxRateLabel = "12.4 Mbps",
            txRateLabel = "4.2 Mbps",
            rxTotalBytes = 1_500_000_000L,
            txTotalBytes = 320_000_000L,
            rxTotalLabel = "1.40 GB",
            txTotalLabel = "305.2 MB"
        )
        val report = NetworkDiagnosticReport(
            isConnected = true,
            transportLabel = "Wi-Fi",
            isValidated = true,
            isUnmetered = true,
            downstreamKbps = 50_000,
            upstreamKbps = 25_000,
            interfaceName = "wlan0",
            dnsServers = listOf("1.1.1.1"),
            portalLatencyMs = 19L,
            portalHttpCode = 200,
            serverReachable = true,
            pingAvgMs = 18L,
            pingMinMs = 14L,
            pingMaxMs = 23L,
            packetLossPct = 0,
            pingSummary = "Avg 18 ms (14-23 ms) • 0% loss",
            measuredRxRate = "12.4 Mbps",
            measuredTxRate = "4.2 Mbps"
        )

        composeRule.setContent {
            RocketCareTheme(appLanguage = AppLanguage.ENGLISH) {
                ConnectionDiagnosticsCard(
                    syncedSubscriber = syncedNoTelemetry,
                    liveTraffic = liveSample,
                    report = report,
                    isRunning = false,
                    onRunCheck = {},
                    onReportIssue = {}
                )
            }
        }

        composeRule.onNodeWithTag("network_diagnostic_live_traffic_card").assertIsDisplayed()
        composeRule.onNodeWithTag("network_diagnostic_panel_ping_card").assertIsDisplayed()
        composeRule.onNodeWithText("12.4 Mbps").assertIsDisplayed()
        composeRule.onNodeWithText("4.2 Mbps").assertIsDisplayed()
        composeRule.onNodeWithText("Avg 18 ms (14-23 ms) • 0% loss").assertIsDisplayed()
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
                    ispConfig = null,
                    payments = emptyList(),
                    complaints = emptyList(),
                    unreadChatCount = 0,
                    screenShareSession = null,
                    isScreenSharing = false,
                    liveTraffic = LiveTrafficSample(),
                    diagnosticReport = null,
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

    @Test
    fun networkDiagnosticsFormatters_formatThroughputAndByteTotalsCleanly() {
        assertEquals("0 Kbps", CustomerNetworkDiagnostics.formatBitsPerSecond(0L))
        assertEquals("450 bps", CustomerNetworkDiagnostics.formatBitsPerSecond(450L))
        assertEquals("512 Kbps", CustomerNetworkDiagnostics.formatBitsPerSecond(512_000L))
        assertEquals("24.5 Mbps", CustomerNetworkDiagnostics.formatBitsPerSecond(24_500_000L))

        assertEquals("", CustomerNetworkDiagnostics.formatByteTotal(0L))
        assertTrue(CustomerNetworkDiagnostics.formatByteTotal(2_097_152L).contains("2.0 MB"))
        assertTrue(CustomerNetworkDiagnostics.formatByteTotal(2_147_483_648L).contains("2.00 GB"))
    }
}
