package com.rocketisp.customer

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.model.IspNotice
import com.rocketisp.customer.ui.PersistentFloatingNoticeBanner
import com.rocketisp.customer.ui.theme.RocketCareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp")
class CustomerNoticeAndBannerTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun customerSessionPrefs_deduplicatesNoticeRevisionsWithoutPersistingNoticeContent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("rocket_care_session", Context.MODE_PRIVATE)
        prefs.edit().remove("cached_isp_notices_v1").apply()

        assertFalse(CustomerSessionPrefs.hasNotifiedNotice(context, "notice_alpha", 2L, 1_700_000_000_500L))
        CustomerSessionPrefs.markNoticeNotified(context, "notice_alpha", 2L, 1_700_000_000_500L)
        assertTrue(CustomerSessionPrefs.hasNotifiedNotice(context, "notice_alpha", 2L, 1_700_000_000_500L))
        assertFalse(CustomerSessionPrefs.hasNotifiedNotice(context, "notice_alpha", 3L, 1_700_000_000_900L))
        assertFalse(prefs.contains("cached_isp_notices_v1"))
    }

    @Test
    fun persistentFloatingNoticeBanner_cyclesMultipleAndHidesImmediatelyWhenDeactivated() {
        val notice1 = IspNotice(
            id = "n1",
            title = "Primary Pop Maintenance",
            description = "Zone B optical maintenance tonight.",
            publishedDateLabel = "06 Dec 2026",
            active = true,
            pushSequence = 1L
        )
        val notice2 = IspNotice(
            id = "n2",
            title = "Billing Offer",
            description = "Pay monthly bill via bKash before the 10th.",
            publishedDateLabel = "07 Dec 2026",
            active = true,
            pushSequence = 1L
        )
        var stateNotices by mutableStateOf(listOf(notice1, notice2))

        composeRule.setContent {
            RocketCareTheme {
                PersistentFloatingNoticeBanner(notices = stateNotices)
            }
        }

        composeRule.onNodeWithTag("persistent_floating_notice_banner").assertIsDisplayed()
        composeRule.onNodeWithText("NOTICE 1/2").assertIsDisplayed()
        composeRule.onNodeWithText("Primary Pop Maintenance").assertIsDisplayed()
        composeRule.onNodeWithText("06 Dec 2026").assertIsDisplayed()

        composeRule.onNodeWithTag("notice_banner_next_button").performClick()
        composeRule.onNodeWithText("NOTICE 2/2").assertIsDisplayed()
        composeRule.onNodeWithText("Billing Offer").assertIsDisplayed()

        // Admin deactivates all notices -> banner disappears immediately
        stateNotices = listOf(notice1.copy(active = false), notice2.copy(active = false))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("persistent_floating_notice_banner").assertDoesNotExist()
    }
}
