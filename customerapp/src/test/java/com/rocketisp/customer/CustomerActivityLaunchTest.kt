package com.rocketisp.customer

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.rocketisp.customer.ui.theme.AppLanguage
import com.rocketisp.customer.ui.theme.AppLanguagePrefs
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp")
class CustomerActivityLaunchTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<CustomerMainActivity>()

    @Test
    fun customerMainActivity_launchesAndRendersWithoutCrash() {
        composeRule.mainClock.advanceTimeBy(1000L)
        composeRule.waitForIdle()
        assertNotNull(composeRule.activity)
    }

    @Test
    fun customerMainActivity_rendersBengaliTypographyWithoutCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        AppLanguagePrefs.setLanguage(context, AppLanguage.BENGALI)
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        assertNotNull(composeRule.activity)
        AppLanguagePrefs.setLanguage(context, AppLanguage.ENGLISH)
    }
}
