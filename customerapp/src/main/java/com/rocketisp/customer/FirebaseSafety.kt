package com.rocketisp.customer

import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessaging
import com.rocketisp.customer.data.authStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf

/**
 * Guards every FirebaseApp / Auth / Firestore / Messaging / Google Sign-In lookup so a
 * missing or placeholder google-services.json never throws an unhandled IllegalStateException.
 */
object FirebaseSafety {

    private const val TAG = "FirebaseSafety"

    private fun isPlaceholderValue(value: String?): Boolean {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isBlank()) return true
        val upper = trimmed.uppercase()
        return upper.startsWith("YOUR_") ||
            upper.contains("PLACEHOLDER") ||
            upper == "TODO" ||
            upper == "CHANGE_ME" ||
            upper == "REPLACE_ME"
    }

    fun ensureInitialized(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        val existing = runCatching { FirebaseApp.getApps(appContext) }.getOrNull()
        if (!existing.isNullOrEmpty()) return true

        val options = runCatching { FirebaseOptions.fromResource(appContext) }.getOrNull()
        if (options == null ||
            isPlaceholderValue(options.applicationId) ||
            isPlaceholderValue(options.apiKey) ||
            isPlaceholderValue(options.projectId)
        ) {
            Log.w(TAG, "FirebaseOptions missing or placeholder; running in safe local mode.")
            return false
        }

        return runCatching {
            FirebaseApp.initializeApp(appContext, options) != null ||
                FirebaseApp.getApps(appContext).isNotEmpty()
        }.onFailure { err ->
            Log.w(TAG, "FirebaseApp.initializeApp skipped safely: ${err.message}")
        }.getOrDefault(false)
    }

    fun isFirebaseAvailable(context: Context? = null): Boolean {
        if (context != null) {
            return ensureInitialized(context)
        }
        return runCatching {
            FirebaseApp.getInstance()
            true
        }.getOrDefault(false)
    }

    fun safeAuthOrNull(context: Context? = null): FirebaseAuth? {
        if (context != null && !ensureInitialized(context)) return null
        if (!isFirebaseAvailable()) return null
        return runCatching { Firebase.auth }
            .onFailure { err -> Log.w(TAG, "FirebaseAuth unavailable: ${err.message}") }
            .getOrNull()
    }

    fun safeCurrentUser(context: Context? = null): FirebaseUser? =
        runCatching { safeAuthOrNull(context)?.currentUser }.getOrNull()

    fun safeAuthStateFlow(context: Context? = null): Flow<FirebaseUser?> {
        val auth = safeAuthOrNull(context) ?: return flowOf(null)
        return auth.authStateFlow().catch { emit(null) }
    }

    fun safeFirestoreOrNull(context: Context): FirebaseFirestore? {
        val appContext = context.applicationContext ?: context
        if (!ensureInitialized(appContext)) return null
        val databaseId = runCatching {
            appContext.getString(R.string.firestore_database_id).trim()
        }.getOrNull().orEmpty()
        return runCatching {
            if (databaseId.isNotBlank() && !isPlaceholderValue(databaseId)) {
                FirebaseFirestore.getInstance(databaseId)
            } else {
                FirebaseFirestore.getInstance()
            }
        }.onFailure { err ->
            Log.w(TAG, "FirebaseFirestore unavailable: ${err.message}")
        }.getOrNull()
    }

    fun safeWebClientIdOrNull(context: Context): String? {
        val raw = runCatching {
            context.applicationContext.getString(R.string.default_web_client_id).trim()
        }.getOrNull() ?: return null
        return raw.takeUnless { isPlaceholderValue(it) }
    }

    fun safeSignOut(context: Context? = null) {
        runCatching { safeAuthOrNull(context)?.signOut() }
    }

    fun safeMessagingToken(context: Context, onToken: (String) -> Unit) {
        if (!ensureInitialized(context)) return
        runCatching {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                if (!token.isNullOrBlank()) {
                    onToken(token)
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "FirebaseMessaging token fetch skipped safely: ${err.message}")
        }
    }
}
