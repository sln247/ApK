package com.example.customer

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
import com.example.FirebaseSafety
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

object CustomerAuthHelper {
    private const val TAG = "Auth"

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    fun attemptAutoSignIn(
        context: Context,
        credentialManager: CredentialManager?,
        scope: CoroutineScope,
        onAuthSuccess: () -> Unit,
        onUnauthenticated: () -> Unit
    ) {
        val auth = FirebaseSafety.safeAuthOrNull(context)
        if (auth == null || credentialManager == null) {
            onUnauthenticated()
            return
        }
        if (auth.currentUser != null) {
            onAuthSuccess()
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

    fun onGoogleSignInClicked(
        context: Context,
        credentialManager: CredentialManager?,
        scope: CoroutineScope,
        onAuthSuccess: () -> Unit,
        onAuthError: (String) -> Unit,
        onAuthCancelled: () -> Unit
    ) {
        val auth = FirebaseSafety.safeAuthOrNull(context)
        if (auth == null) {
            val diag = FirebaseSafety.diagnoseConfiguration(context)
            val missingSuffix = diag.formatMissingSummary()
            val detail = if (missingSuffix.isNotBlank()) {
                "Cloud Sign-In is not configured in this build. $missingSuffix (check google-services.json)."
            } else {
                "Cloud Sign-In is not configured in this build. FirebaseApp failed to initialize."
            }
            Log.e(TAG, detail)
            onAuthError(detail)
            return
        }
        val clientId = FirebaseSafety.safeWebClientIdOrNull(context)
        if (clientId == null) {
            onAuthError("Google Sign-In configuration missing or placeholder (default_web_client_id).")
            return
        }
        if (credentialManager == null) {
            onAuthError("Credential Manager is unavailable on this device.")
            return
        }

        val activity = context.findActivity()
        if (activity == null) {
            Log.e(TAG, "Unable to locate host Activity for Credential Manager sign-in.")
            onAuthError("Unable to launch sign-in from current context.")
            return
        }

        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        scope.launch {
            try {
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    val result = auth.signInWithCredential(
                        GoogleAuthProvider.getCredential(token, null)
                    ).await()
                    val signedInUser = result.user ?: auth.currentUser
                    if (signedInUser == null) {
                        Log.e(TAG, "Firebase signInWithCredential completed but currentUser is null.")
                        onAuthError("Google Sign-In completed, but Firebase session could not be initialized. Please try again.")
                        return@launch
                    }
                    Log.i(TAG, "Firebase Google Sign-In succeeded (emailVerified=${signedInUser.isEmailVerified}).")
                    onAuthSuccess()
                } else {
                    Log.w(TAG, "Unexpected credential type returned by Google Sign-In: ${cred.type}")
                    onAuthError("Unexpected credential type returned by Google Sign-In.")
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
                onAuthCancelled()
            } catch (e: NoCredentialException) {
                Log.w(TAG, "No Google accounts available on device", e)
                onAuthError("No Google account found on this phone. Please add a Google account in Settings first.")
            } catch (e: GetCredentialUnsupportedException) {
                Log.e(TAG, "Credential Manager unsupported", e)
                onAuthError("Google Play Services Credential Manager is unavailable or outdated on this phone.")
            } catch (e: GetCredentialException) {
                val rawMsg = e.errorMessage?.toString()?.ifBlank { null } ?: e.localizedMessage.orEmpty()
                Log.e(TAG, "Google Sign-In credential error: $rawMsg", e)
                val friendlyMsg = if (isDeveloperErrorMessage(rawMsg)) {
                    val sha1Hint = FirebaseSafety.diagnoseConfiguration(context).signingCertSha1
                        ?.let { " App SHA-1: $it" }
                        .orEmpty()
                    "Google OAuth configuration mismatch (DEVELOPER_ERROR / SHA-1 not registered in Firebase Console).$sha1Hint"
                } else {
                    rawMsg.ifBlank { "Google Sign-In failed. Check internet & Google Play Services." }
                }
                onAuthError(friendlyMsg)
            } catch (e: Exception) {
                Log.e(TAG, "Google Sign-In failed", e)
                onAuthError(e.localizedMessage ?: "Sign in failed")
            }
        }
    }

    internal fun isDeveloperErrorMessage(rawMsg: String): Boolean {
        if (rawMsg.isBlank()) return false
        return DEVELOPER_ERROR_REGEX.containsMatchIn(rawMsg)
    }

    private val DEVELOPER_ERROR_REGEX = Regex("""\bDEVELOPER_ERROR\b|\b10\s*:|\bstatus\s*code\s*10\b|^10$""", RegexOption.IGNORE_CASE)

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
