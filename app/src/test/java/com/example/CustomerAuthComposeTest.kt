package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.customer.ui.AuthPasswordError
import com.example.customer.ui.AuthSubmissionState
import com.example.customer.ui.AuthUsernameError
import com.example.customer.ui.CustomerAuthContent
import com.example.customer.ui.CustomerAuthViewModel
import com.example.ui.theme.RocketIspTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp")
class CustomerAuthComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun authViewModel_validatesFieldsAndTransitionsState() {
        val viewModel = CustomerAuthViewModel()

        assertFalse(viewModel.validateInputs())
        assertEquals(AuthUsernameError.REQUIRED_OR_TOO_SHORT, viewModel.uiState.value.usernameError)
        assertEquals(AuthPasswordError.REQUIRED_OR_TOO_SHORT, viewModel.uiState.value.passwordError)

        viewModel.onUsernameChange("karim_fiber")
        viewModel.onPasswordChange("1133")
        assertNull(viewModel.uiState.value.usernameError)
        assertNull(viewModel.uiState.value.passwordError)
        assertTrue(viewModel.validateInputs())

        viewModel.markConnectingCloud()
        assertTrue(viewModel.uiState.value.isBusy)
        assertTrue(viewModel.uiState.value.submissionState is AuthSubmissionState.ConnectingCloud)

        viewModel.markError("Network error")
        assertFalse(viewModel.uiState.value.isBusy)
        assertEquals("Network error", viewModel.uiState.value.authError)
    }

    @Test
    fun authContent_validatesAndSubmitsWithFirebaseAuthControls() {
        val viewModel = CustomerAuthViewModel()
        var submitTriggered = false
        var googleSignInTriggered = false

        composeRule.setContent {
            val state = viewModel.uiState.collectAsStateWithLifecycle().value
            RocketIspTheme(darkTheme = true) {
                CustomerAuthContent(
                    uiState = state,
                    connectedEmail = null,
                    isCloudConnected = false,
                    ispName = "Rocket ISP",
                    supportNotice = null,
                    onUsernameChange = viewModel::onUsernameChange,
                    onClearUsername = viewModel::clearUsername,
                    onPasswordChange = viewModel::onPasswordChange,
                    onTogglePasswordVisibility = viewModel::togglePasswordVisibility,
                    onSubmit = {
                        if (viewModel.validateInputs()) submitTriggered = true
                    },
                    onGoogleSignInClick = { googleSignInTriggered = true },
                    onSwitchAccountClick = {}
                )
            }
        }

        composeRule.onNodeWithTag("customer_auth_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("customer_pppoe_login_button").performScrollTo().performClick()
        assertFalse(submitTriggered)
        composeRule.onNodeWithTag("customer_pppoe_username_input").performScrollTo()
        composeRule.onNodeWithTag("login_username_error", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("customer_pppoe_password_input").performScrollTo()
        composeRule.onNodeWithTag("login_password_error", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("customer_pppoe_username_input").performScrollTo().performTextInput("SL@110")
        composeRule.onNodeWithTag("customer_pppoe_password_input").performScrollTo().performTextInput("1133")
        composeRule.onNodeWithTag("customer_pppoe_login_button").performScrollTo().performClick()
        assertTrue(submitTriggered)

        composeRule.onNodeWithTag("google_signin_button").performScrollTo().performClick()
        assertTrue(googleSignInTriggered)
    }
}
