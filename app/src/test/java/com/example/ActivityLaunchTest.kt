package com.example

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp")
class ActivityLaunchTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun mainActivity_launchesAndRendersSplashWithoutCrash() {
        composeRule.waitForIdle()
        assertNotNull(composeRule.activity)
        composeRule.onNodeWithTag("splash_overlay").assertExists()
    }

    @Test
    fun mainActivity_survivesPostSplashWebViewMount() {
        composeRule.mainClock.advanceTimeBy(1500L)
        composeRule.waitForIdle()
        assertNotNull(composeRule.activity)
    }
}
