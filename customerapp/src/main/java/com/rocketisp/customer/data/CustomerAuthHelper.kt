package com.rocketisp.customer.data

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.rocketisp.customer.FirebaseSafety
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

object CustomerAuthHelper {
    private const val TAG = "CustomerAuth"

    fun attemptAutoSignIn(
        context: Context,
        credentialManager: CredentialManager?,
        scope: CoroutineScope,
        onAuthSuccess: () -> Unit,
        onUnauthenticated: () -> Unit
    ) {
        val auth = FirebaseSafety.safeAuthOrNull(context)
        if (auth == null) {
            onUnauthenticated()
            return
        }
        if (auth.currentUser != null) {
            onAuthSuccess()
            return
        }
        if (credentialManager == null) {
            onUnauthenticated()
            return
        }
        val clientId = FirebaseSafety.safeWebClientIdOrNull(context)
        if (clientId == null) {
            onUnauthenticated()
            return
        }
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        scope.launch {
            try {
                val targetContext = context.findActivity() ?: context
                val cred = credentialManager.getCredential(targetContext, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    auth.signInWithCredential(
                        GoogleAuthProvider.getCredential(token, null)
                    ).await()
                    onAuthSuccess()
                } else {
                    onUnauthenticated()
                }
            } catch (_: Exception) {
                onUnauthenticated()
            }
        }
    }

    suspend fun signInWithGoogle(
        context: Context,
        credentialManager: CredentialManager?
    ): Result<FirebaseUser> {
        val auth = FirebaseSafety.safeAuthOrNull(context)
        if (auth == null) {
            val diag = FirebaseSafety.diagnoseConfiguration(context)
            val missingSuffix = diag.formatMissingSummary()
            val detail = if (missingSuffix.isNotBlank()) {
                "Firebase Cloud services are not configured in this build. $missingSuffix (check google-services.json)."
            } else {
                "Firebase Cloud services are not configured in this build. FirebaseApp failed to initialize."
            }
            Log.e(TAG, detail)
            return Result.failure(IllegalStateException(detail))
        }
        auth.currentUser?.let { return Result.success(it) }

        if (credentialManager == null) {
            return Result.failure(
                IllegalStateException("Google Play Services Credential Manager is unavailable on this device.")
            )
        }

        val clientId = FirebaseSafety.safeWebClientIdOrNull(context)
            ?: return Result.failure(
                IllegalStateException("Google Sign-In is not configured (default_web_client_id missing or placeholder).")
            )

        val activity = context.findActivity()
            ?: return Result.failure(IllegalStateException("Unable to launch Google Sign-In from current context."))

        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        return try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                val authResult = auth.signInWithCredential(
                    GoogleAuthProvider.getCredential(token, null)
                ).await()
                val user = authResult.user ?: auth.currentUser
                if (user != null) {
                    Result.success(user)
                } else {
                    Result.failure(IllegalStateException("Google Sign-In did not return a user session."))
                }
            } else {
                Result.failure(IllegalStateException("Unexpected credential type returned."))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
            Result.failure(IllegalStateException("Google Sign-In was cancelled. Please select a Google account to connect with Cloud."))
        } catch (e: NoCredentialException) {
            Log.w(TAG, "No Google credential available: ${e.message}", e)
            Result.failure(IllegalStateException("No Google account found on this phone. Add a Google account in Android Settings first."))
        } catch (e: GetCredentialUnsupportedException) {
            Log.w(TAG, "Credential Manager unsupported: ${e.message}", e)
            Result.failure(IllegalStateException("Google Play Services Credential Manager is unavailable on this device."))
        } catch (e: GetCredentialException) {
            val rawMsg = e.errorMessage?.toString()?.ifBlank { null } ?: e.localizedMessage.orEmpty()
            Log.e(TAG, "Google Credential error: $rawMsg", e)
            val friendlyMsg = if (rawMsg.contains("10") || rawMsg.contains("DEVELOPER_ERROR", ignoreCase = true)) {
                val sha1Hint = FirebaseSafety.diagnoseConfiguration(context).signingCertSha1
                    ?.let { " App SHA-1: $it" }
                    .orEmpty()
                "Google OAuth configuration mismatch (DEVELOPER_ERROR / SHA-1 not registered in Firebase Console).$sha1Hint"
            } else {
                rawMsg.ifBlank { "Google sign-in failed. Please try again." }
            }
            Result.failure(IllegalStateException(friendlyMsg))
        } catch (e: Exception) {
            Log.e(TAG, "Google Sign-In failed", e)
            Result.failure(IllegalStateException(e.localizedMessage ?: "Cloud sign-in failed."))
        }
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    fun onGoogleSignInClicked(
        context: Context,
        credentialManager: CredentialManager?,
        scope: CoroutineScope,
        onAuthSuccess: () -> Unit,
        onAuthError: (String) -> Unit,
        onAuthCancelled: () -> Unit
    ) {
        scope.launch {
            val result = signInWithGoogle(context, credentialManager)
            result.fold(
                onSuccess = { onAuthSuccess() },
                onFailure = { e ->
                    if (e.message?.contains("cancelled", ignoreCase = true) == true) {
                        onAuthCancelled()
                    } else {
                        onAuthError(e.message ?: "Sign in failed")
                    }
                }
            )
        }
    }

    fun signOut(
        credentialManager: CredentialManager?,
        scope: CoroutineScope,
        onSignOutComplete: () -> Unit = {}
    ) {
        scope.launch {
            withContext(NonCancellable) {
                try {
                    credentialManager?.clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to clear credential state: ${e.message}")
                } finally {
                    FirebaseSafety.safeSignOut()
                    onSignOutComplete()
                }
            }
        }
    }
}
