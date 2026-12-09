package com.example.customer

import android.content.Context
import com.example.BuildConfig
import com.example.FirebaseSafety
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object CustomerPppoeAuthHelper {

    suspend fun loginWithPppoe(
        context: Context,
        pppoeUsername: String,
        pppoePassword: String
    ): Result<CustomerSession> {
        val trimmedUser = pppoeUsername.trim()
        val key = MainPanelDomBridge.normalizeSubscriberKey(trimmedUser)
        val trimmedPass = pppoePassword.trim()
        if (trimmedUser.length !in 2..40 || key.length < 2) {
            return Result.failure(IllegalArgumentException("Enter your valid PPPoE Username / Customer ID."))
        }
        if (trimmedPass.length !in 4..64) {
            return Result.failure(IllegalArgumentException("Enter your PPPoE Password (at least 4 characters)."))
        }

        val store = CustomerLocalBridgeStore.getInstance(context)
        if (store.getLocalSubscribersSnapshot().any { it.claimToken.isBlank() }) {
            store.applyPortalPasswordToUnclaimed(MainPanelDomBridge.defaultPppoePortalPassword())
        }
        val endpoint = BuildConfig.CUSTOMER_AUTH_URL.trim()

        if (endpoint.isNotBlank()) {
            return loginViaCustomAuthEndpoint(
                endpoint = endpoint,
                subscriberId = trimmedUser,
                subscriberKey = key,
                password = trimmedPass,
                store = store
            )
        }

        return store.authenticateWithPppoe(trimmedUser, trimmedPass)
    }

    private suspend fun loginViaCustomAuthEndpoint(
        endpoint: String,
        subscriberId: String,
        subscriberKey: String,
        password: String,
        store: CustomerLocalBridgeStore
    ): Result<CustomerSession> {
        if (!endpoint.startsWith("https://")) {
            return Result.failure(IllegalStateException("CUSTOMER_AUTH_URL must use HTTPS."))
        }
        return runCatching {
            val claimToken = MainPanelDomBridge.computeClaimToken(subscriberKey, password)
            val responseJson = withContext(Dispatchers.IO) {
                val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    val body = JSONObject()
                        .put("subscriberId", subscriberId)
                        .put("subscriberKey", subscriberKey)
                        .put("password", password)
                        .put("claimToken", claimToken)
                        .toString()
                    OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(body)
                    }
                    val status = connection.responseCode
                    val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                    val rawText = stream?.let {
                        BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
                    }.orEmpty()
                    if (status !in 200..299) {
                        val serverError = runCatching { JSONObject(rawText).optString("error") }
                            .getOrNull()
                            ?.takeIf { it.isNotBlank() }
                        throw IllegalArgumentException(
                            serverError ?: "PPPoE authentication failed (HTTP $status)."
                        )
                    }
                    JSONObject(rawText)
                } finally {
                    connection.disconnect()
                }
            }

            val customToken = responseJson.optString("customToken").trim()
            require(customToken.isNotBlank()) { "Custom auth response did not contain customToken." }

            val auth = FirebaseSafety.safeAuthOrNull()
                ?: throw IllegalStateException("Firebase Cloud Auth is not configured in this build.")
            auth.signInWithCustomToken(customToken).await()
            val resolvedId = responseJson.optString("subscriberId").trim().ifBlank { subscriberId }
            val session = CustomerSession(
                subscriberKey = subscriberKey,
                subscriberId = resolvedId,
                isCloudCustomTokenSession = true
            )
            store.setActiveSession(session)
            session
        }
    }

    suspend fun signOutCustomer(context: Context) {
        val store = CustomerLocalBridgeStore.getInstance(context)
        val current = store.getCurrentSession()
        withContext(NonCancellable) {
            if (current?.isCloudCustomTokenSession == true) {
                FirebaseSafety.safeSignOut(context)
            }
            store.setActiveSession(null)
        }
    }
}
