package com.rocketisp.customer

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
import java.security.MessageDigest

data class FirebaseConfigDiagnostic(
    val googleAppIdConfigured: Boolean,
    val googleApiKeyConfigured: Boolean,
    val projectIdConfigured: Boolean,
    val webClientIdConfigured: Boolean,
    val firestoreDatabaseIdConfigured: Boolean,
    val firebaseAppInitialized: Boolean,
    val projectId: String?,
    val signingCertSha1: String?,
    val missingItems: List<String>
) {
    val isFullyConfigured: Boolean
        get() = missingItems.isEmpty() && firebaseAppInitialized

    fun formatMissingSummary(): String =
        if (missingItems.isEmpty()) "" else "Missing: ${missingItems.joinToString(", ")}"
}

/**
 * Guards every FirebaseApp / Auth / Firestore / Messaging / Google Sign-In lookup so a
 * missing or placeholder google-services.json never throws an unhandled IllegalStateException,
 * while surfacing exact diagnostic details when build resources are incomplete.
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

    private fun readStringResourceByName(context: Context, name: String): String? {
        return runCatching {
            val resId = context.resources.getIdentifier(name, "string", context.packageName)
            if (resId != 0) context.getString(resId).trim() else null
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun readSigningCertSha1(context: Context): String? {
        return runCatching {
            val pm = context.packageManager
            val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pkgInfo = pm.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
                val signers = pkgInfo.signingInfo?.apkContentsSigners
                    ?: pkgInfo.signingInfo?.signingCertificateHistory
                signers?.firstOrNull()?.toByteArray()
            } else {
                val pkgInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            } ?: return@runCatching null

            val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
            digest.joinToString(":") { b -> "%02X".format(b) }
        }.getOrNull()
    }

    fun diagnoseConfiguration(context: Context): FirebaseConfigDiagnostic {
        val appContext = context.applicationContext ?: context
        val options = runCatching { FirebaseOptions.fromResource(appContext) }.getOrNull()

        val googleAppId = options?.applicationId
            ?: readStringResourceByName(appContext, "google_app_id")
        val googleApiKey = options?.apiKey
            ?: readStringResourceByName(appContext, "google_api_key")
        val projectId = options?.projectId
            ?: readStringResourceByName(appContext, "project_id")
        val webClientId = readStringResourceByName(appContext, "default_web_client_id")
        val firestoreDbId = runCatching {
            appContext.getString(R.string.firestore_database_id).trim()
        }.getOrNull() ?: readStringResourceByName(appContext, "firestore_database_id")

        val hasGoogleAppId = !isPlaceholderValue(googleAppId)
        val hasGoogleApiKey = !isPlaceholderValue(googleApiKey)
        val hasProjectId = !isPlaceholderValue(projectId)
        val hasWebClientId = !isPlaceholderValue(webClientId)
        val hasFirestoreDbId = !isPlaceholderValue(firestoreDbId)

        val missing = buildList {
            if (!hasGoogleAppId) add("google_app_id")
            if (!hasGoogleApiKey) add("google_api_key")
            if (!hasProjectId) add("project_id")
            if (!hasWebClientId) add("default_web_client_id")
            if (!hasFirestoreDbId) add("firestore_database_id")
        }

        val initialized = runCatching { FirebaseApp.getApps(appContext).isNotEmpty() }.getOrDefault(false)
        return FirebaseConfigDiagnostic(
            googleAppIdConfigured = hasGoogleAppId,
            googleApiKeyConfigured = hasGoogleApiKey,
            projectIdConfigured = hasProjectId,
            webClientIdConfigured = hasWebClientId,
            firestoreDatabaseIdConfigured = hasFirestoreDbId,
            firebaseAppInitialized = initialized,
            projectId = projectId?.takeUnless { isPlaceholderValue(it) },
            signingCertSha1 = readSigningCertSha1(appContext),
            missingItems = missing
        )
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
            val diag = diagnoseConfiguration(appContext)
            Log.w(
                TAG,
                "FirebaseOptions missing or placeholder (${diag.formatMissingSummary()}); running in safe local mode."
            )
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
        if (databaseId.isBlank() || isPlaceholderValue(databaseId)) {
            Log.e(TAG, "Named Firestore database ID (firestore_database_id) is missing or placeholder.")
            return null
        }
        return runCatching {
            FirebaseFirestore.getInstance(databaseId)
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
