package com.rocketisp.customer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rocketisp.customer.ui.CustomerLoginContent
import com.rocketisp.customer.ui.CustomerLoginViewModel
import com.rocketisp.customer.ui.LoginPasswordError
import com.rocketisp.customer.ui.LoginSubmissionState
import com.rocketisp.customer.ui.LoginUsernameError
import com.rocketisp.customer.ui.theme.RocketCareTheme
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
class CustomerLoginComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun loginViewModel_validatesFieldsAndManagesSubmissionStates() {
        val viewModel = CustomerLoginViewModel()

        assertFalse(viewModel.validateInputs())
        assertEquals(LoginUsernameError.REQUIRED_OR_TOO_SHORT, viewModel.uiState.value.usernameError)
        assertEquals(LoginPasswordError.REQUIRED_OR_TOO_SHORT, viewModel.uiState.value.passwordError)

        viewModel.onUsernameChange("SL@110")
        assertNull(viewModel.uiState.value.usernameError)
        viewModel.onPasswordChange("1133")
        assertNull(viewModel.uiState.value.passwordError)

        assertTrue(viewModel.validateInputs())

        viewModel.togglePasswordVisibility()
        assertTrue(viewModel.uiState.value.passwordVisible)

        viewModel.markConnectingCloud()
        assertTrue(viewModel.uiState.value.isBusy)
        assertTrue(viewModel.uiState.value.submissionState is LoginSubmissionState.ConnectingCloud)

        viewModel.markVerifyingCredentials()
        assertTrue(viewModel.uiState.value.isBusy)

        viewModel.markError("Invalid credentials")
        assertFalse(viewModel.uiState.value.isBusy)
        assertEquals("Invalid credentials", viewModel.uiState.value.authError)

        viewModel.onUsernameChange("SL@111")
        assertNull(viewModel.uiState.value.authError)

        viewModel.clearUsername()
        assertEquals("", viewModel.uiState.value.username)
    }

    @Test
    fun loginContent_displaysUsernamePasswordAndGoogleFirebaseAuthButton() {
        val viewModel = CustomerLoginViewModel()
        var googleClicked = false
        var submitClicked = false

        composeRule.setContent {
            val state = viewModel.uiState.collectAsStateWithLifecycle().value
            RocketCareTheme(darkTheme = true) {
                CustomerLoginContent(
                    uiState = state,
                    isAutoSigningIn = false,
                    connectedEmail = null,
                    isCloudConnected = false,
                    ispName = "SL Network",
                    supportNotice = null,
                    onUsernameChange = viewModel::onUsernameChange,
                    onClearUsername = viewModel::clearUsername,
                    onPasswordChange = viewModel::onPasswordChange,
                    onTogglePasswordVisibility = viewModel::togglePasswordVisibility,
                    onSubmit = {
                        if (viewModel.validateInputs()) submitClicked = true
                    },
                    onGoogleSignInClick = { googleClicked = true },
                    onSwitchAccountClick = {}
                )
            }
        }

        composeRule.onNodeWithTag("customer_auth_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("customer_pppoe_username_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("customer_pppoe_password_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("customer_pppoe_login_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("google_signin_button").performScrollTo().assertIsDisplayed()

        // Invalid empty submit shows inline field errors
        composeRule.onNodeWithTag("customer_pppoe_login_button").performScrollTo().performClick()
        assertFalse(submitClicked)
        composeRule.onNodeWithTag("customer_pppoe_username_input").performScrollTo()
        composeRule.onNodeWithTag("login_username_error", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("customer_pppoe_password_input").performScrollTo()
        composeRule.onNodeWithTag("login_password_error", useUnmergedTree = true).assertIsDisplayed()

        // Fill valid username and password and submit
        composeRule.onNodeWithTag("customer_pppoe_username_input").performScrollTo().performTextInput("SL@110")
        composeRule.onNodeWithTag("customer_pppoe_password_input").performScrollTo().performTextInput("1133")
        composeRule.onNodeWithTag("customer_pppoe_password_toggle").performScrollTo().performClick()
        assertTrue(viewModel.uiState.value.passwordVisible)

        composeRule.onNodeWithTag("customer_pppoe_login_button").performScrollTo().performClick()
        assertTrue(submitClicked)

        // Tap Firebase Auth Google Sign-In button
        composeRule.onNodeWithTag("google_signin_button").performScrollTo().performClick()
        assertTrue(googleClicked)
    }

    @Test
    fun loginContent_whenCloudConnected_showsStatusAndSwitchButton() {
        val viewModel = CustomerLoginViewModel()
        var switchClicked = false

        composeRule.setContent {
            val state = viewModel.uiState.collectAsStateWithLifecycle().value
            RocketCareTheme(darkTheme = true) {
                CustomerLoginContent(
                    uiState = state,
                    isAutoSigningIn = false,
                    connectedEmail = "customer@example.com",
                    isCloudConnected = true,
                    ispName = null,
                    supportNotice = null,
                    onUsernameChange = viewModel::onUsernameChange,
                    onClearUsername = viewModel::clearUsername,
                    onPasswordChange = viewModel::onPasswordChange,
                    onTogglePasswordVisibility = viewModel::togglePasswordVisibility,
                    onSubmit = {},
                    onGoogleSignInClick = {},
                    onSwitchAccountClick = { switchClicked = true }
                )
            }
        }

        composeRule.onNodeWithTag("firebase_auth_status_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("google_switch_account_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("google_switch_account_button").assertTextEquals("Switch")
        composeRule.onNodeWithTag("google_switch_account_button").performClick()
        assertTrue(switchClicked)
    }
}
