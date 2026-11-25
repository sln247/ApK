package com.example.customer.ui

import androidx.lifecycle.ViewModel
import com.example.customer.CustomerSession
import com.example.customer.MainPanelDomBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AuthUsernameError {
    REQUIRED_OR_TOO_SHORT
}

enum class AuthPasswordError {
    REQUIRED_OR_TOO_SHORT
}

sealed interface AuthSubmissionState {
    data object Idle : AuthSubmissionState
    data object ConnectingCloud : AuthSubmissionState
    data object VerifyingCredentials : AuthSubmissionState
    data class Success(val session: CustomerSession) : AuthSubmissionState
    data class Error(val message: String) : AuthSubmissionState
}

data class CustomerAuthUiState(
    val username: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val usernameError: AuthUsernameError? = null,
    val passwordError: AuthPasswordError? = null,
    val submissionState: AuthSubmissionState = AuthSubmissionState.Idle
) {
    val isBusy: Boolean
        get() = submissionState is AuthSubmissionState.ConnectingCloud ||
            submissionState is AuthSubmissionState.VerifyingCredentials

    val authError: String?
        get() = (submissionState as? AuthSubmissionState.Error)?.message
}

object CustomerAuthFormValidator {

    fun validateUsername(raw: String): AuthUsernameError? {
        val trimmed = raw.trim()
        val key = MainPanelDomBridge.normalizeSubscriberKey(trimmed)
        return if (trimmed.length !in 2..40 || key.length < 2) {
            AuthUsernameError.REQUIRED_OR_TOO_SHORT
        } else {
            null
        }
    }

    fun validatePassword(raw: String): AuthPasswordError? {
        val trimmed = raw.trim()
        return if (trimmed.length !in 4..64) {
            AuthPasswordError.REQUIRED_OR_TOO_SHORT
        } else {
            null
        }
    }
}

class CustomerAuthViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(CustomerAuthUiState())
    val uiState: StateFlow<CustomerAuthUiState> = _uiState.asStateFlow()

    fun onUsernameChange(value: String) {
        _uiState.update { current ->
            current.copy(
                username = value,
                usernameError = null,
                submissionState = if (current.submissionState is AuthSubmissionState.Error) {
                    AuthSubmissionState.Idle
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
                submissionState = if (current.submissionState is AuthSubmissionState.Error) {
                    AuthSubmissionState.Idle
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
        val userErr = CustomerAuthFormValidator.validateUsername(current.username)
        val passErr = CustomerAuthFormValidator.validatePassword(current.password)
        _uiState.update {
            it.copy(
                usernameError = userErr,
                passwordError = passErr,
                submissionState = if (userErr == null && passErr == null &&
                    it.submissionState is AuthSubmissionState.Error
                ) {
                    AuthSubmissionState.Idle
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
                submissionState = AuthSubmissionState.ConnectingCloud
            )
        }
    }

    fun markVerifyingCredentials() {
        _uiState.update {
            it.copy(submissionState = AuthSubmissionState.VerifyingCredentials)
        }
    }

    fun markCloudConnected() {
        _uiState.update { current ->
            if (current.submissionState is AuthSubmissionState.ConnectingCloud) {
                current.copy(submissionState = AuthSubmissionState.Idle)
            } else {
                current
            }
        }
    }

    fun markSuccess(session: CustomerSession) {
        _uiState.update {
            it.copy(submissionState = AuthSubmissionState.Success(session))
        }
    }

    fun markError(message: String) {
        _uiState.update {
            it.copy(submissionState = AuthSubmissionState.Error(message))
        }
    }

    fun clearTransientState() {
        _uiState.update {
            it.copy(
                usernameError = null,
                passwordError = null,
                submissionState = AuthSubmissionState.Idle
            )
        }
    }
}
