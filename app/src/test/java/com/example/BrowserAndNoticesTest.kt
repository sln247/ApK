package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.admin.ui.AdminNoticesTab
import com.example.admin.ui.AdminSyncTab
import com.example.admin.ui.PppoeDashboardScreen
import com.example.browser.BrowserUrlHelper
import com.example.customer.IspNotice
import com.example.ui.theme.RocketIspTheme
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp")
class BrowserAndNoticesTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun portalTabs_replaceCustomerPortalWithBrowser_andAdminSyncHasNotices() {
        val portalNames = PortalTab.entries.map { it.name }
        assertTrue(portalNames.contains("CLOUD_PANEL"))
        assertTrue(portalNames.contains("PPPOE_DASHBOARD"))
        assertTrue(portalNames.contains("BROWSER"))
        assertFalse(portalNames.contains("CUSTOMER_PORTAL"))

        assertTrue(AdminSyncTab.entries.contains(AdminSyncTab.NOTICES))
    }

    @Test
    fun browserUrlHelper_normalizesUrlsAndBlocksUnsafeSchemes() {
        assertEquals(
            BrowserUrlHelper.Resolution.Navigate("https://rocketinternet.ispdigital.cloud"),
            BrowserUrlHelper.resolveInput("rocketinternet.ispdigital.cloud")
        )
        assertEquals(
            BrowserUrlHelper.Resolution.Navigate("https://example.com/status"),
            BrowserUrlHelper.resolveInput("http://example.com/status")
        )
        val searchRes = BrowserUrlHelper.resolveInput("mikrotik pppoe mtu")
        assertTrue(searchRes is BrowserUrlHelper.Resolution.Navigate)
        assertEquals(
            "https://www.google.com/search?q=mikrotik%20pppoe%20mtu",
            (searchRes as BrowserUrlHelper.Resolution.Navigate).url
        )

        listOf(
            "javascript:alert(1)",
            "file:///data/data/secret",
            "content://com.android.contacts",
            "data:text/html,<h1>Hi</h1>",
            "intent://scan/#Intent"
        ).forEach { unsafe ->
            assertTrue(
                "Expected $unsafe to be blocked",
                BrowserUrlHelper.resolveInput(unsafe) is BrowserUrlHelper.Resolution.Blocked
            )
        }

        val viewIntent = BrowserUrlHelper.buildChromeViewFallbackIntent("https://rocketinternet.ispdigital.cloud")
        assertEquals(android.content.Intent.ACTION_VIEW, viewIntent.action)
        assertEquals("https://rocketinternet.ispdigital.cloud", viewIntent.dataString)
    }

    @Test
    fun ispNotice_validateInput_checksTitleAndDescription() {
        assertNotNull(IspNotice.validateInput("A", "Valid description", "06 Dec 2026"))
        assertNotNull(IspNotice.validateInput("Valid Title", "X", "06 Dec 2026"))
        assertNull(IspNotice.validateInput("Maintenance", "Fiber splice maintenance tonight at 1 AM", "06 Dec 2026"))
    }

    @Test
    fun adminNoticesTab_validatesCreatesTogglesPushesAndDeletes() {
        var savedTitle = ""
        var savedDesc = ""
        var toggledNotice: IspNotice? = null
        var toggledState = true
        var pushedNotice: IspNotice? = null
        var deletedNotice: IspNotice? = null

        val sample = IspNotice(
            id = "notice_1",
            title = "Scheduled Upgrade",
            description = "Backbone upgrade at 02:00 AM.",
            publishedDateLabel = "06 Dec 2026",
            publishedAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            active = true,
            pushSequence = 1L
        )

        composeRule.setContent {
            RocketIspTheme {
                AdminNoticesTab(
                    notices = listOf(sample),
                    isBusy = false,
                    onSaveNotice = { _, t, d, _, _, onSaved ->
                        savedTitle = t
                        savedDesc = d
                        onSaved()
                    },
                    onToggleActive = { notice, next ->
                        toggledNotice = notice
                        toggledState = next
                    },
                    onPushNotification = { notice ->
                        pushedNotice = notice
                    },
                    onDeleteNotice = { notice ->
                        deletedNotice = notice
                    }
                )
            }
        }

        composeRule.onNodeWithTag("admin_notice_save_button").performClick()
        composeRule.onNodeWithTag("admin_notice_form_error").assertIsDisplayed()

        composeRule.onNodeWithTag("admin_notice_title_input").performTextInput("Fiber Restored")
        composeRule.onNodeWithTag("admin_notice_description_input").performTextInput("All zones operating normally.")
        composeRule.onNodeWithTag("admin_notice_date_input").performTextClearance()
        composeRule.onNodeWithTag("admin_notice_date_input").performTextInput("07 Dec 2026")
        composeRule.onNodeWithTag("admin_notice_save_button").performClick()

        assertEquals("Fiber Restored", savedTitle)
        assertEquals("All zones operating normally.", savedDesc)

        composeRule.onNodeWithTag("admin_notice_toggle_notice_1").performClick()
        assertEquals("notice_1", toggledNotice?.id)
        assertFalse(toggledState)

        composeRule.onNodeWithTag("admin_notice_push_notice_1").performClick()
        assertEquals("notice_1", pushedNotice?.id)

        composeRule.onNodeWithTag("admin_notice_delete_notice_1").performClick()
        composeRule.onNodeWithTag("admin_notice_confirm_delete_button").performClick()
        assertEquals("notice_1", deletedNotice?.id)
    }

    @Test
    fun pppoeDashboardScreen_showsSessionExpiredBannerAndNoticesButton() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context) ?: FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:1234567890:android:testapp")
                    .setApiKey("test-api-key")
                    .setProjectId("rocket-isp-test")
                    .build()
            )
        }

        var openPanelClicks = 0
        var openNoticesClicks = 0

        composeRule.setContent {
            RocketIspTheme {
                PppoeDashboardScreen(
                    pendingTxnCount = 0,
                    unreadChatCount = 0,
                    activeScreenShareCount = 0,
                    lastClientListUrl = "",
                    lastActiveMonitoringUrl = "",
                    needsPanelLogin = true,
                    onOpenCloudPanel = { openPanelClicks += 1 },
                    onOpenCloudPanelUrl = {},
                    onOpenAdminSync = {},
                    onOpenPaymentInbox = {},
                    onOpenNotices = { openNoticesClicks += 1 },
                    onShowMessage = {}
                )
            }
        }

        composeRule.onNodeWithTag("dashboard_session_expired_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Cloud Panel Session Expired").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_session_expired_cta").performClick()
        assertEquals(1, openPanelClicks)

        composeRule.onNodeWithTag("dashboard_notices_button").performClick()
        assertEquals(1, openNoticesClicks)
    }
}
