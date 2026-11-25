package com.rocketisp.customer.ui

import androidx.lifecycle.ViewModel
import com.rocketisp.customer.data.PppoeClaimUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class LoginUsernameError {
    REQUIRED_OR_TOO_SHORT
}

enum class LoginPasswordError {
    REQUIRED_OR_TOO_SHORT
}

sealed interface LoginSubmissionState {
    data object Idle : LoginSubmissionState
    data object ConnectingCloud : LoginSubmissionState
    data object VerifyingCredentials : LoginSubmissionState
    data class Success(val subscriberId: String) : LoginSubmissionState
    data class Error(val message: String) : LoginSubmissionState
}

data class CustomerLoginUiState(
    val username: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val usernameError: LoginUsernameError? = null,
    val passwordError: LoginPasswordError? = null,
    val submissionState: LoginSubmissionState = LoginSubmissionState.Idle
) {
    val isBusy: Boolean
        get() = submissionState is LoginSubmissionState.ConnectingCloud ||
            submissionState is LoginSubmissionState.VerifyingCredentials

    val authError: String?
        get() = (submissionState as? LoginSubmissionState.Error)?.message
}

object LoginFormValidator {

    fun validateUsername(raw: String): LoginUsernameError? {
        val trimmed = raw.trim()
        val normalizedKey = PppoeClaimUtils.normalizeSubscriberKey(trimmed)
        return if (trimmed.length !in 2..40 || normalizedKey.length < 2) {
            LoginUsernameError.REQUIRED_OR_TOO_SHORT
        } else {
            null
        }
    }

    fun validatePassword(raw: String): LoginPasswordError? {
        val trimmed = raw.trim()
        return if (trimmed.length !in 4..64) {
            LoginPasswordError.REQUIRED_OR_TOO_SHORT
        } else {
            null
        }
    }
}

class CustomerLoginViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(CustomerLoginUiState())
    val uiState: StateFlow<CustomerLoginUiState> = _uiState.asStateFlow()

    fun onUsernameChange(value: String) {
        _uiState.update { current ->
            current.copy(
                username = value,
                usernameError = null,
                submissionState = if (current.submissionState is LoginSubmissionState.Error) {
                    LoginSubmissionState.Idle
                } else {
                    current.submissionState
                }
            )
        }
    }

    fun clearUsername() {
        onUsernameChange("")
    }

    fun onPasswordChange(value: String) {
        _uiState.update { current ->
            current.copy(
                password = value,
                passwordError = null,
                submissionState = if (current.submissionState is LoginSubmissionState.Error) {
                    LoginSubmissionState.Idle
                } else {
                    current.submissionState
                }
            )
        }
    }

    fun togglePasswordVisibility() {
        _uiState.update { it.copy(passwordVisible = !it.passwordVisible) }
    }

    fun validateInputs(): Boolean {
        val current = _uiState.value
        val userErr = LoginFormValidator.validateUsername(current.username)
        val passErr = LoginFormValidator.validatePassword(current.password)
        _uiState.update {
            it.copy(
                usernameError = userErr,
                passwordError = passErr,
                submissionState = if (userErr == null && passErr == null &&
                    it.submissionState is LoginSubmissionState.Error
                ) {
                    LoginSubmissionState.Idle
                } else {
                    it.submissionState
                }
            )
        }
        return userErr == null && passErr == null
    }

    fun markConnectingCloud() {
        _uiState.update {
            it.copy(
                usernameError = null,
                passwordError = null,
                submissionState = LoginSubmissionState.ConnectingCloud
            )
        }
    }

    fun markVerifyingCredentials() {
        _uiState.update {
            it.copy(submissionState = LoginSubmissionState.VerifyingCredentials)
        }
    }

    fun markCloudConnected() {
        _uiState.update { current ->
            if (current.submissionState is LoginSubmissionState.ConnectingCloud) {
                current.copy(submissionState = LoginSubmissionState.Idle)
            } else {
                current
            }
        }
    }

    fun markSuccess(subscriberId: String) {
        _uiState.update {
            it.copy(submissionState = LoginSubmissionState.Success(subscriberId))
        }
    }

    fun markError(message: String) {
        _uiState.update {
            it.copy(submissionState = LoginSubmissionState.Error(message))
        }
    }

    fun clearTransientState() {
        _uiState.update {
            it.copy(
                usernameError = null,
                passwordError = null,
                submissionState = LoginSubmissionState.Idle
            )
        }
    }
}
