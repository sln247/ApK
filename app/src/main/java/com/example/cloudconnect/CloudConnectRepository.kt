package com.example.cloudconnect

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.example.BuildConfig
import com.example.FirebaseSafety
import com.example.customer.FirestoreCacheManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class CloudConnectRepository(
    private val appContext: Context,
    private val db: FirebaseFirestore? = null,
    private val auth: FirebaseAuth? = null
) {
    private fun activeDb(): FirebaseFirestore? =
        db ?: FirestoreCacheManager.getFirestoreOrNull(appContext)

    private fun activeAuth(): FirebaseAuth? =
        auth ?: FirebaseSafety.safeAuthOrNull(appContext)

    val backendBaseUrl: String
        get() = resolveConfiguredBackendUrl(appContext)

    fun isBackendConfigured(): Boolean =
        validateBackendBaseUrl(backendBaseUrl).isSuccess

    fun hasSavedCustomBackendUrl(): Boolean =
        !appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_VERIFIED_BACKEND_URL, null)
            .isNullOrBlank()

    fun clearCustomBackendUrl() {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_VERIFIED_BACKEND_URL)
            .apply()
    }

    suspend fun verifyBackendHealth(rawUrl: String): Result<BackendHealthReport> =
        withContext(Dispatchers.IO) {
            val cleanBase = validateBackendBaseUrl(rawUrl).getOrElse { err ->
                return@withContext Result.failure(err)
            }
            var conn: HttpURLConnection? = null
            try {
                val url = URL("$cleanBase/health")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 35_000
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "application/json")
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val rawBody = stream?.let {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br -> br.readText() }
                }.orEmpty()
                if (code !in 200..299) {
                    val hint = if (code == 404) {
                        "Cloud Backend /health returned HTTP 404. Verify your live Render or Cloud Backend HTTPS URL."
                    } else {
                        "Cloud Backend /health returned HTTP $code."
                    }
                    return@withContext Result.failure(IllegalStateException(hint))
                }
                parseHealthResponse(cleanBase, rawBody)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                conn?.disconnect()
            }
        }

    suspend fun verifyAndSaveBackendUrl(rawUrl: String): Result<BackendHealthReport> {
        val healthRes = verifyBackendHealth(rawUrl)
        healthRes.onSuccess { report ->
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_VERIFIED_BACKEND_URL, report.baseUrl)
                .apply()
        }
        return healthRes
    }

    suspend fun runLiveConnectivityDiagnostic(): Result<CloudConnectivityDiagnostic> =
        withContext(Dispatchers.IO) {
            val url = backendBaseUrl
            if (validateBackendBaseUrl(url).isFailure) {
                return@withContext Result.success(
                    CloudConnectivityDiagnostic(
                        urlConfigured = false,
                        backendUrl = url,
                        healthReachable = false,
                        vaultConfigured = false,
                        authVerified = false,
                        adminAuthorized = false,
                        errorMessage = "Cloud Connect Backend URL is not configured yet."
                    )
                )
            }
            val health = verifyBackendHealth(url).getOrElse { err ->
                return@withContext Result.success(
                    CloudConnectivityDiagnostic(
                        urlConfigured = true,
                        backendUrl = url,
                        healthReachable = false,
                        vaultConfigured = false,
                        authVerified = false,
                        adminAuthorized = false,
                        errorMessage = err.message ?: "Backend /health check failed."
                    )
                )
            }

            val bootstrapRes = postBackend("/v1/cloud/account/bootstrap", JSONObject())
            if (bootstrapRes.isFailure) {
                return@withContext Result.success(
                    CloudConnectivityDiagnostic(
                        urlConfigured = true,
                        backendUrl = health.baseUrl,
                        healthReachable = true,
                        vaultConfigured = health.vaultConfigured,
                        authVerified = false,
                        adminAuthorized = false,
                        errorMessage = bootstrapRes.exceptionOrNull()?.message
                            ?: "Firebase Auth bootstrap failed.",
                        healthStatus = health.healthStatus,
                        syncHealthStatus = health.syncHealthStatus,
                        syncLastError = health.syncLastError,
                        schedulerEnabled = health.schedulerEnabled
                    )
                )
            }

            val statusRes = getBackend("/v1/cloud/status")
            statusRes.fold(
                onSuccess = { json ->
                    Result.success(
                        CloudConnectivityDiagnostic(
                            urlConfigured = true,
                            backendUrl = health.baseUrl,
                            healthReachable = true,
                            vaultConfigured = json.optBoolean("vaultConfigured", health.vaultConfigured),
                            authVerified = json.optBoolean("ok", false),
                            statusApiReachable = true,
                            adminAuthorized = json.optBoolean("adminAuthorized", false),
                            role = json.optString("role", ""),
                            activePanelId = json.optString("activePanelId", ""),
                            syncStatus = json.optString("syncStatus", "DISCONNECTED"),
                            connectionStatus = json.optString("connectionStatus", json.optString("syncStatus", "DISCONNECTED")),
                            lastSyncStatus = json.optString("lastSyncStatus", "IDLE"),
                            cloudConnectState = json.optString("cloudConnectState", ""),
                            dataHealth = json.optString("dataHealth", ""),
                            errorMessage = json.optString("syncErrorMessage", ""),
                            healthStatus = health.healthStatus,
                            syncHealthStatus = health.syncHealthStatus,
                            syncLastError = health.syncLastError,
                            schedulerEnabled = health.schedulerEnabled
                        )
                    )
                },
                onFailure = { err ->
                    val bJson = bootstrapRes.getOrNull()
                    Result.success(
                        CloudConnectivityDiagnostic(
                            urlConfigured = true,
                            backendUrl = health.baseUrl,
                            healthReachable = true,
                            vaultConfigured = health.vaultConfigured,
                            authVerified = true,
                            statusApiReachable = false,
                            adminAuthorized = bJson?.optString("role") == "ADMIN",
                            role = bJson?.optString("role").orEmpty(),
                            activePanelId = bJson?.optString("activePanelId").orEmpty(),
                            syncStatus = "",
                            connectionStatus = "",
                            lastSyncStatus = "",
                            errorMessage = err.message.orEmpty(),
                            healthStatus = health.healthStatus,
                            syncHealthStatus = health.syncHealthStatus,
                            syncLastError = health.syncLastError,
                            schedulerEnabled = health.schedulerEnabled
                        )
                    )
                }
            )
        }

    suspend fun fetchLiveBackendCloudState(bootstrapIfNeeded: Boolean = false): Result<CloudBackendStateSnapshot> =
        withContext(Dispatchers.IO) {
            val url = backendBaseUrl
            if (validateBackendBaseUrl(url).isFailure) {
                return@withContext Result.failure(
                    IllegalStateException("Cloud Connect Backend URL is not configured yet.")
                )
            }
            var bootstrapError: Throwable? = null
            if (bootstrapIfNeeded) {
                val bootstrapRes = postBackend("/v1/cloud/account/bootstrap", JSONObject())
                if (bootstrapRes.isFailure) {
                    bootstrapError = bootstrapRes.exceptionOrNull()
                    Log.w(TAG, "Cloud Connect bootstrap failed: ${bootstrapError?.message}")
                }
            }
            val statusRes = getBackend("/v1/cloud/status").map { json ->
                parseStatusSnapshot(url, json)
            }
            if (statusRes.isFailure && bootstrapError != null) {
                val statusMsg = statusRes.exceptionOrNull()?.message.orEmpty()
                val combined = resolveBootstrapAndStatusFailureMessage(bootstrapError.message, statusMsg)
                return@withContext Result.failure(IllegalStateException(combined))
            }
            statusRes
        }

    @SuppressLint("HardwareIds")
    fun resolveCurrentDeviceId(): String {
        val androidId = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().ifBlank { "${Build.BRAND}-${Build.MODEL}-fallback" }
        val raw = "$androidId:${appContext.packageName}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun resolveDeviceDisplayName(): String {
        val brand = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val combined = listOf(brand, model).filter { it.isNotBlank() }.distinct().joinToString(" ")
        return combined.ifBlank { "Android Device" }.take(80)
    }

    suspend fun bootstrapAccountAndRegisterDevice(user: FirebaseUser): Result<CloudAccountProfile> =
        withContext(Dispatchers.IO) {
            try {
                val firestore = activeDb() ?: return@withContext Result.failure(
                    IllegalStateException("Cloud database is not configured in this build.")
                )
                val uid = user.uid
                val email = user.email.orEmpty().ifBlank { "${uid}@rocket.local" }.take(160)
                val displayName = (user.displayName ?: email.substringBefore('@')).ifBlank { "Rocket Admin" }.take(80)
                val accountRef = firestore.collection("cloud_accounts").document(uid)
                val existingAccount = accountRef.get().await()

                if (!existingAccount.exists()) {
                    accountRef.set(
                        mapOf(
                            "userId" to uid,
                            "email" to email,
                            "displayName" to displayName,
                            "role" to "ADMIN",
                            "activePanelId" to "",
                            "syncStatus" to "DISCONNECTED",
                            "syncErrorMessage" to "",
                            "lastSyncAtMs" to 0L,
                            "lastBackupAtMs" to 0L,
                            "autoBackupEnabled" to true,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } else {
                    accountRef.update(
                        mapOf(
                            "email" to email,
                            "displayName" to displayName,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }

                val deviceId = resolveCurrentDeviceId()
                val deviceRef = accountRef.collection("devices").document(deviceId)
                val deviceSnap = deviceRef.get().await()
                val alreadyRevoked = deviceSnap.exists() && deviceSnap.getBoolean("revoked") == true
                if (!alreadyRevoked) {
                    val nowMs = System.currentTimeMillis()
                    if (!deviceSnap.exists()) {
                        deviceRef.set(
                            mapOf(
                                "deviceId" to deviceId,
                                "userId" to uid,
                                "appId" to "rocket_isp_manager",
                                "deviceName" to resolveDeviceDisplayName(),
                                "platform" to "ANDROID",
                                "appVersionName" to BuildConfig.VERSION_NAME.take(32),
                                "authorized" to true,
                                "revoked" to false,
                                "lastActiveAtMs" to nowMs,
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    } else {
                        deviceRef.update(
                            mapOf(
                                "deviceName" to resolveDeviceDisplayName(),
                                "appVersionName" to BuildConfig.VERSION_NAME.take(32),
                                "authorized" to true,
                                "revoked" to false,
                                "lastActiveAtMs" to nowMs,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                }

                val prefRef = accountRef.collection("preferences").document("default")
                if (!prefRef.get().await().exists()) {
                    prefRef.set(
                        mapOf(
                            "userId" to uid,
                            "language" to "EN",
                            "autoBackupEnabled" to true,
                            "monitoringNotificationsEnabled" to true,
                            "noticeAlertsEnabled" to true,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }

                val refreshed = accountRef.get().await().toSafeCloudAccount()
                    ?: CloudAccountProfile(userId = uid, email = email, displayName = displayName)
                Result.success(refreshed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "bootstrapAccountAndRegisterDevice failed", e)
                Result.failure(e)
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeCloudAccount(userId: String): Flow<CloudAccountProfile?> {
        if (userId.isBlank()) return flowOf(null)
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            val firestore = activeDb() ?: return@flatMapLatest flowOf(null)
            firestore.collection("cloud_accounts").document(userId)
                .snapshots()
                .map { snap -> if (snap.exists()) snap.toSafeCloudAccount() else null }
                .retryWhen { err, attempt ->
                    unwrapFlow(err, "cloud_account")
                    val isRetryable = isTransientFirestoreError(err) && attempt < 3
                    if (isRetryable) delay(1_500L * (attempt + 1))
                    isRetryable
                }
                .catch { err ->
                    unwrapFlow(err, "cloud_account_terminal")
                }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observePanels(userId: String): Flow<List<IspPanelConfig>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            val firestore = activeDb() ?: return@flatMapLatest flowOf(emptyList())
            firestore.collection("cloud_accounts").document(userId)
                .collection("panels")
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { it.toSafePanelConfig() }
                        .sortedWith(
                            compareBy<IspPanelConfig> {
                                when (it.status) {
                                    "ACTIVE" -> 0
                                    "AUTH_REQUIRED" -> 1
                                    else -> 2
                                }
                            }.thenByDescending { it.lastSuccessfulConnectionMs }
                        )
                }
                .retryWhen { err, attempt ->
                    unwrapFlow(err, "panels")
                    val isRetryable = isTransientFirestoreError(err) && attempt < 3
                    if (isRetryable) delay(1_500L * (attempt + 1))
                    isRetryable
                }
                .catch { err ->
                    unwrapFlow(err, "panels_terminal")
                    emit(emptyList())
                }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeDevices(userId: String): Flow<List<CloudDeviceInfo>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            val firestore = activeDb() ?: return@flatMapLatest flowOf(emptyList())
            firestore.collection("cloud_accounts").document(userId)
                .collection("devices")
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { it.toSafeDeviceInfo() }
                        .sortedByDescending { it.lastActiveAtMs }
                }
                .catch { err ->
                    unwrapFlow(err, "devices")
                    emit(emptyList())
                }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeCurrentDeviceRevoked(userId: String): Flow<Boolean> {
        if (userId.isBlank()) return flowOf(false)
        val deviceId = resolveCurrentDeviceId()
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            val firestore = activeDb() ?: return@flatMapLatest flowOf(false)
            firestore.collection("cloud_accounts").document(userId)
                .collection("devices").document(deviceId)
                .snapshots()
                .map { snap ->
                    snap.exists() && snap.getBoolean("revoked") == true
                }
                .catch { err ->
                    unwrapFlow(err, "device_revoked")
                    emit(false)
                }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeBackups(userId: String, panelId: String): Flow<List<CloudBackupRecord>> {
        if (userId.isBlank() || panelId.isBlank()) return flowOf(emptyList())
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            val firestore = activeDb() ?: return@flatMapLatest flowOf(emptyList())
            firestore.collection("cloud_accounts").document(userId)
                .collection("panels").document(panelId)
                .collection("backups")
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { it.toSafeBackupRecord() }
                        .sortedByDescending { it.createdAtMs }
                }
                .catch { err ->
                    unwrapFlow(err, "backups")
                    emit(emptyList())
                }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSyncLogs(userId: String): Flow<List<CloudSyncLogEntry>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return FirestoreCacheManager.cacheEpoch.flatMapLatest {
            val firestore = activeDb() ?: return@flatMapLatest flowOf(emptyList())
            firestore.collection("cloud_accounts").document(userId)
                .collection("sync_logs")
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { it.toSafeSyncLog() }
                        .sortedByDescending { it.timestampMs }
                        .take(25)
                }
                .catch { err ->
                    unwrapFlow(err, "sync_logs")
                    emit(emptyList())
                }
        }
    }

    suspend fun testPanelConnection(
        panelUrl: String,
        username: String,
        password: String,
        apiKey: String = ""
    ): PanelTestOutcome = withContext(Dispatchers.IO) {
        if (!isBackendConfigured()) {
            return@withContext PanelTestOutcome(
                authenticated = false,
                code = "BACKEND_API_ERROR",
                statusLabel = "Backend/API Error",
                failedStep = "BACKEND_CONFIG",
                message = "Cloud Connect Backend URL is not configured yet. Verify CLOUD_CONNECT_BASE_URL first."
            )
        }
        val user = activeAuth()?.currentUser ?: return@withContext PanelTestOutcome(
            authenticated = false,
            code = "BACKEND_API_ERROR",
            statusLabel = "Backend/API Error",
            failedStep = "FIREBASE_AUTH",
            message = "Admin Google Sign-In required before testing ISP Panel."
        )
        var conn: HttpURLConnection? = null
        try {
            val url = URL("$backendBaseUrl/v1/cloud/panels/test")
            if (!url.protocol.equals("https", ignoreCase = true)) {
                return@withContext PanelTestOutcome(
                    authenticated = false,
                    code = "BACKEND_API_ERROR",
                    statusLabel = "Backend/API Error",
                    failedStep = "BACKEND_CONFIG",
                    message = "Cloud Connect backend must use HTTPS."
                )
            }
            val payload = JSONObject().apply {
                put("panelUrl", panelUrl.trim())
                put("panelUsername", username.trim())
                put("panelPassword", password)
                if (apiKey.isNotBlank()) put("apiKey", apiKey.trim())
            }
            var forceRefresh = false
            for (attempt in 1..2) {
                val idToken = user.getIdToken(forceRefresh).await()?.token.orEmpty()
                if (idToken.isBlank()) {
                    return@withContext PanelTestOutcome(
                        authenticated = false,
                        code = "BACKEND_API_ERROR",
                        statusLabel = "Backend/API Error",
                        failedStep = "FIREBASE_AUTH",
                        message = "Unable to verify Firebase ID token."
                    )
                }
                conn?.disconnect()
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 25_000
                    readTimeout = 45_000
                    doOutput = true
                    instanceFollowRedirects = false
                    setRequestProperty("Authorization", "Bearer $idToken")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val rawBody = stream?.let {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br -> br.readText() }
                }.orEmpty()
                if (shouldRetryWithRefreshedToken(code, attempt > 1)) {
                    forceRefresh = true
                    continue
                }
                return@withContext parsePanelTestResponse(code, rawBody)
            }
            return@withContext PanelTestOutcome(
                authenticated = false,
                code = "BACKEND_API_ERROR",
                statusLabel = "Backend/API Error",
                failedStep = "FIREBASE_AUTH",
                message = "Authentication token refresh retry exhausted."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            return@withContext PanelTestOutcome(
                authenticated = false,
                code = "CONNECTION_TIMEOUT",
                statusLabel = "Connection Timeout",
                failedStep = "NETWORK_TIMEOUT",
                message = e.message ?: "Request to Cloud Backend or ISP Panel timed out."
            )
        } catch (e: Exception) {
            return@withContext PanelTestOutcome(
                authenticated = false,
                code = "BACKEND_API_ERROR",
                statusLabel = "Backend/API Error",
                failedStep = "NETWORK_CALL",
                message = e.message ?: "Failed to contact Cloud Backend API."
            )
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun connectOrReplacePanel(
        panelName: String,
        panelUrl: String,
        username: String,
        password: String,
        apiKey: String = ""
    ): Result<PanelConnectOutcome> = postBackend(
        path = "/v1/cloud/panels/connect",
        payload = JSONObject().apply {
            put("panelName", panelName.trim())
            put("panelUrl", panelUrl.trim())
            put("panelUsername", username.trim())
            put("panelPassword", password)
            if (apiKey.isNotBlank()) put("apiKey", apiKey.trim())
        }
    ).map { json ->
        PanelConnectOutcome(
            panelId = json.optString("panelId", ""),
            verificationMessage = json.optString("verificationMessage")
                .ifBlank { "ISP Panel connected & encrypted in Cloud Vault." },
            connectionStatus = json.optString("connectionStatus", "CONNECTED"),
            initialSyncStatus = json.optString("initialSyncStatus", "SYNCED"),
            initialSyncError = json.optString("initialSyncError", ""),
            syncedCount = json.optInt("syncedCount", 0),
            onlineCount = json.optInt("onlineCount", 0),
            cloudConnectState = json.optString("cloudConnectState", ""),
            dataHealth = json.optString("dataHealth", "")
        )
    }

    suspend fun switchActivePanel(panelId: String): Result<Unit> =
        postBackend(
            path = "/v1/cloud/panels/switch",
            payload = JSONObject().put("panelId", panelId)
        ).map { }

    suspend fun disconnectPanel(panelId: String): Result<Unit> =
        postBackend(
            path = "/v1/cloud/panels/disconnect",
            payload = JSONObject().put("panelId", panelId)
        ).map { }

    suspend fun triggerServerSync(panelId: String? = null): Result<String> =
        parseTriggerServerSyncResponse(
            postBackend(
                path = "/v1/cloud/sync/trigger",
                payload = JSONObject().apply {
                    if (!panelId.isNullOrBlank()) put("panelId", panelId)
                }
            )
        )

    suspend fun createCloudBackup(panelId: String? = null): Result<String> =
        postBackend(
            path = "/v1/cloud/backup/create",
            payload = JSONObject().apply {
                if (!panelId.isNullOrBlank()) put("panelId", panelId)
            }
        ).map { json ->
            "Backup created (${json.optString("backupId")})."
        }

    suspend fun restoreCloudBackup(panelId: String, backupId: String): Result<String> =
        postBackend(
            path = "/v1/cloud/backup/restore",
            payload = JSONObject().apply {
                put("panelId", panelId)
                put("backupId", backupId)
            }
        ).map { json ->
            "Restored backup for ${json.optString("restoredPanelId")}."
        }

    suspend fun revokeDevice(userId: String, deviceId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (isBackendConfigured()) {
                val res = postBackend(
                    path = "/v1/cloud/devices/revoke",
                    payload = JSONObject().apply {
                        put("deviceId", deviceId)
                        put("revokeAllTokens", false)
                    }
                )
                if (res.isSuccess) return@withContext Result.success(Unit)
            }
            try {
                val firestore = activeDb() ?: throw IllegalStateException("Cloud database is unavailable.")
                val uid = activeAuth()?.currentUser?.uid ?: throw IllegalStateException("Sign in first.")
                check(uid == userId) { "Owner verification failed." }
                firestore.collection("cloud_accounts").document(uid)
                    .collection("devices").document(deviceId)
                    .update(
                        mapOf(
                            "authorized" to false,
                            "revoked" to true,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    .await()
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteAllCloudAccountData(userId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (isBackendConfigured()) {
                return@withContext postBackend(
                    path = "/v1/cloud/account/delete",
                    payload = JSONObject().put("confirmPhrase", "DELETE_MY_CLOUD_DATA")
                ).map { Unit }
            }
            try {
                val firestore = activeDb() ?: throw IllegalStateException("Cloud database is unavailable.")
                val uid = activeAuth()?.currentUser?.uid ?: throw IllegalStateException("Sign in first.")
                check(uid == userId) { "Owner verification failed." }
                val accRef = firestore.collection("cloud_accounts").document(uid)
                val panels = accRef.collection("panels").get().await()
                for (panelDoc in panels.documents) {
                    val subs = panelDoc.reference.collection("subscribers").get().await()
                    subs.documents.forEach { it.reference.delete().await() }
                    val bks = panelDoc.reference.collection("backups").get().await()
                    bks.documents.forEach { it.reference.delete().await() }
                    panelDoc.reference.delete().await()
                }
                accRef.collection("devices").get().await().documents.forEach { it.reference.delete().await() }
                accRef.collection("sync_logs").get().await().documents.forEach { it.reference.delete().await() }
                accRef.collection("preferences").get().await().documents.forEach { it.reference.delete().await() }
                accRef.delete().await()
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private suspend fun getBackend(path: String): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            val base = backendBaseUrl
            if (validateBackendBaseUrl(base).isFailure) {
                return@withContext Result.failure(
                    IllegalStateException("Cloud Connect Backend URL is not configured yet.")
                )
            }
            val user = activeAuth()?.currentUser ?: return@withContext Result.failure(
                IllegalStateException("Google Sign-In required.")
            )
            var conn: HttpURLConnection? = null
            try {
                val url = URL("$base$path")
                if (!url.protocol.equals("https", ignoreCase = true)) {
                    return@withContext Result.failure(IllegalStateException("Cloud Connect backend must use HTTPS."))
                }
                var forceRefresh = false
                for (attempt in 1..2) {
                    val idToken = user.getIdToken(forceRefresh).await()?.token.orEmpty()
                    if (idToken.isBlank()) {
                        return@withContext Result.failure(IllegalStateException("Unable to verify Firebase ID token."))
                    }
                    conn?.disconnect()
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 25_000
                        readTimeout = 40_000
                        instanceFollowRedirects = false
                        setRequestProperty("Authorization", "Bearer $idToken")
                        setRequestProperty("Accept", "application/json")
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val rawBody = stream?.let {
                        BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br -> br.readText() }
                    }.orEmpty()
                    if (shouldRetryWithRefreshedToken(code, attempt > 1)) {
                        forceRefresh = true
                        continue
                    }
                    val json = runCatching { JSONObject(rawBody) }.getOrElse { JSONObject() }
                    if (code !in 200..299) {
                        val errMsg = json.optString("error").ifBlank { "Cloud Connect error (HTTP $code)" }
                        return@withContext Result.failure(IllegalStateException(errMsg))
                    }
                    return@withContext Result.success(json)
                }
                return@withContext Result.failure(IllegalStateException("Authentication token refresh retry exhausted."))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withContext Result.failure(e)
            } finally {
                conn?.disconnect()
            }
        }

    private suspend fun postBackend(path: String, payload: JSONObject): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            if (!isBackendConfigured()) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Cloud Connect Backend URL is not configured yet. Deploy cloud-backend Functions and verify CLOUD_CONNECT_BASE_URL in Cloud Connect settings or .env."
                    )
                )
            }
            val user = activeAuth()?.currentUser ?: return@withContext Result.failure(
                IllegalStateException("Google Sign-In required.")
            )
            var conn: HttpURLConnection? = null
            try {
                val url = URL("$backendBaseUrl$path")
                if (!url.protocol.equals("https", ignoreCase = true)) {
                    return@withContext Result.failure(IllegalStateException("Cloud Connect backend must use HTTPS."))
                }
                var forceRefresh = false
                for (attempt in 1..2) {
                    val idToken = user.getIdToken(forceRefresh).await()?.token.orEmpty()
                    if (idToken.isBlank()) {
                        return@withContext Result.failure(IllegalStateException("Unable to verify Firebase ID token."))
                    }
                    conn?.disconnect()
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 25_000
                        readTimeout = 45_000
                        doOutput = true
                        setRequestProperty("Authorization", "Bearer $idToken")
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    }
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(payload.toString())
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val rawBody = stream?.let {
                        BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br -> br.readText() }
                    }.orEmpty()
                    if (shouldRetryWithRefreshedToken(code, attempt > 1)) {
                        forceRefresh = true
                        continue
                    }
                    val json = runCatching { JSONObject(rawBody) }.getOrElse { JSONObject() }
                    if (code !in 200..299) {
                        val errMsg = json.optString("error").ifBlank { "Cloud Connect error (HTTP $code)" }
                        return@withContext Result.failure(IllegalStateException(errMsg))
                    }
                    return@withContext Result.success(json)
                }
                return@withContext Result.failure(IllegalStateException("Authentication token refresh retry exhausted."))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withContext Result.failure(e)
            } finally {
                conn?.disconnect()
            }
        }

    private fun isTransientFirestoreError(error: Throwable): Boolean {
        val fsErr = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull() ?: return false
        return fsErr.code != FirebaseFirestoreException.Code.PERMISSION_DENIED &&
            fsErr.code != FirebaseFirestoreException.Code.UNAUTHENTICATED
    }

    private fun unwrapFlow(error: Throwable, label: String) {
        val fsErr = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fsErr == null && error is CancellationException) throw error
        Log.w(TAG, "CloudConnect observer ($label) failed", fsErr ?: error)
    }

    companion object {
        private const val TAG = "CloudConnectRepo"
        private const val PREFS_NAME = "rocket_cloud_connect_prefs"
        private const val KEY_VERIFIED_BACKEND_URL = "verified_cloud_connect_base_url"

        internal fun parseTriggerServerSyncResponse(response: Result<JSONObject>): Result<String> =
            response.mapCatching { json ->
                val synced = json.optInt("syncedCount", 0)
                val online = json.optInt("onlineCount", 0)
                val syncStatus = json.optString("syncStatus", "UNKNOWN").uppercase()
                val ok = json.optBoolean("ok", false)
                val diagnostic = sequenceOf(
                    json.optString("error"),
                    json.optString("message"),
                    json.optString("completenessReason")
                ).firstOrNull { it.isNotBlank() }.orEmpty()

                val sessionExpired = json.optBoolean("sessionExpired", false) ||
                    json.optString("cloudConnectState", "").equals("SESSION_EXPIRED", ignoreCase = true)

                // HTTP 200 can still represent a partial snapshot. Never show that as success.
                if (sessionExpired) {
                    throw IllegalStateException(
                        diagnostic.ifBlank {
                            "ISP Panel session expired. Sign in again via Cloud Connect to resume sync."
                        }
                    )
                }
                if (!ok || syncStatus != "SYNCED" || synced <= 0) {
                    val detail = diagnostic.ifBlank {
                        "The ISP Panel did not return a complete, non-empty subscriber snapshot."
                    }
                    throw IllegalStateException(
                        "Cloud sync was not completed (status=$syncStatus, parsed=$synced). $detail"
                    )
                }

                "Cloud Worker synced $synced subscribers ($online online)."
            }

        internal fun shouldRetryWithRefreshedToken(httpCode: Int, alreadyRetried: Boolean): Boolean =
            httpCode == HttpURLConnection.HTTP_UNAUTHORIZED && !alreadyRetried

        internal fun resolveBootstrapAndStatusFailureMessage(
            bootstrapError: String?,
            statusError: String?
        ): String {
            val b = bootstrapError?.trim().orEmpty()
            val s = statusError?.trim().orEmpty()
            return when {
                b.isNotBlank() && s.isNotBlank() && b != s -> "Bootstrap failed: $b | Status failed: $s"
                s.isNotBlank() -> s
                b.isNotBlank() -> "Bootstrap failed: $b"
                else -> "Cloud Connect bootstrap and status check failed."
            }
        }

        const val DEFAULT_RENDER_BACKEND_URL =
            "https://rocket-isp-cloud-backend.onrender.com"

        const val DEFAULT_FIREBASE_FUNCTIONS_URL =
            "https://asia-southeast1-gen-lang-client-0311178457.cloudfunctions.net/cloudConnectApi"

        fun resolveConfiguredBackendUrl(context: Context): String {
            val saved = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_VERIFIED_BACKEND_URL, null)
                ?.trim()
                ?.trimEnd('/')
                .orEmpty()
            if (saved.isNotBlank() && validateBackendBaseUrl(saved).isSuccess) {
                return saved
            }
            val buildUrl = BuildConfig.CLOUD_CONNECT_BASE_URL.trim().trimEnd('/')
            if (buildUrl.isNotBlank() && validateBackendBaseUrl(buildUrl).isSuccess) {
                return buildUrl
            }
            return DEFAULT_RENDER_BACKEND_URL
        }

        fun validateBackendBaseUrl(rawUrl: String): Result<String> {
            val trimmed = rawUrl.trim().trimEnd('/')
            if (trimmed.isBlank()) {
                return Result.failure(IllegalArgumentException("Enter the deployed Cloud Functions HTTPS URL."))
            }
            if (!trimmed.startsWith("https://", ignoreCase = true)) {
                return Result.failure(IllegalArgumentException("Cloud Backend URL must start with https://."))
            }
            val parsed = runCatching { URI(trimmed) }.getOrElse {
                return Result.failure(IllegalArgumentException("Enter a valid HTTPS URL."))
            }
            if (!parsed.userInfo.isNullOrBlank()) {
                return Result.failure(IllegalArgumentException("URL credentials are not allowed."))
            }
            val host = parsed.host?.lowercase()?.trim().orEmpty()
            if (host.isBlank() || host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) {
                return Result.failure(IllegalArgumentException("Private or loopback backend hosts are not allowed."))
            }
            if (isPrivateOrReservedHostLiteral(host)) {
                return Result.failure(IllegalArgumentException("Private, loopback, or metadata IP addresses are not allowed."))
            }
            val normalizedPath = parsed.rawPath.orEmpty().trimEnd('/').removeSuffix("/health")
            val portPart = if (parsed.port > 0 && parsed.port != 443) ":${parsed.port}" else ""
            return Result.success("https://$host$portPart$normalizedPath")
        }

        private fun isPrivateOrReservedHostLiteral(host: String): Boolean {
            val cleanHost = host.removePrefix("[").removeSuffix("]")
            val isIpLiteral = cleanHost.contains(':') || cleanHost.matches(Regex("""^\d+\.\d+\.\d+\.\d+$"""))
            if (!isIpLiteral) return false
            val addr = runCatching { InetAddress.getByName(cleanHost) }.getOrNull() ?: return true
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress || addr.isMulticastAddress
            ) {
                return true
            }
            if (addr is Inet4Address) {
                val b0 = addr.address[0].toInt() and 0xFF
                val b1 = addr.address[1].toInt() and 0xFF
                if (b0 == 0 || (b0 == 100 && b1 in 64..127) || (b0 == 169 && b1 == 254)) {
                    return true
                }
            }
            if (addr is Inet6Address) {
                val b0 = addr.address[0].toInt() and 0xFF
                if (b0 == 0xFC || b0 == 0xFD) return true
            }
            return false
        }

        fun parseHealthResponse(baseUrl: String, rawJson: String): Result<BackendHealthReport> {
            val json = runCatching { JSONObject(rawJson) }.getOrElse {
                return Result.failure(IllegalStateException("Invalid response from Cloud Backend /health endpoint."))
            }
            val ok = json.optBoolean("ok", false)
            val service = json.optString("service").trim()
            if (!ok || service != "rocket-cloud-connect") {
                return Result.failure(
                    IllegalStateException("URL does not belong to a healthy Rocket Cloud Connect service.")
                )
            }
            val syncJson = json.optJSONObject("sync")
            return Result.success(
                BackendHealthReport(
                    baseUrl = baseUrl.trimEnd('/'),
                    ok = true,
                    service = service,
                    region = json.optString("region", "asia-southeast1"),
                    databaseId = json.optString("databaseId", ""),
                    vaultConfigured = json.optBoolean("vaultConfigured", false),
                    timestampMs = json.optLong("timestampMs", System.currentTimeMillis()),
                    healthStatus = json.optString("status", if (json.optBoolean("vaultConfigured", false)) "ok" else "degraded"),
                    syncHealthStatus = syncJson?.optString("status", "").orEmpty(),
                    syncLastError = syncJson?.optString("lastError", "").orEmpty(),
                    schedulerEnabled = syncJson?.optBoolean("schedulerEnabled", true) ?: true,
                    syncInProgress = syncJson?.optBoolean("inProgress", false) ?: false,
                    syncSkipReason = syncJson?.optString("lastSkipReason", "").orEmpty()
                )
            )
        }
        fun parseStatusSnapshot(baseUrl: String, json: JSONObject): CloudBackendStateSnapshot {
            val panelsJson = json.optJSONArray("panels") ?: JSONArray()
            val panels = buildList {
                for (i in 0 until panelsJson.length()) {
                    val obj = panelsJson.optJSONObject(i) ?: continue
                    add(parsePanelJson(obj))
                }
            }.sortedWith(
                compareBy<IspPanelConfig> {
                    when (it.status) {
                        "ACTIVE" -> 0
                        "AUTH_REQUIRED" -> 1
                        else -> 2
                    }
                }.thenByDescending { it.lastSuccessfulConnectionMs }
            )

            val account = CloudAccountProfile(
                userId = json.optString("userId", ""),
                email = json.optString("email", ""),
                displayName = json.optString("email", "").substringBefore('@'),
                role = json.optString("role", "ADMIN"),
                activePanelId = json.optString("activePanelId", ""),
                syncStatus = json.optString("syncStatus", "DISCONNECTED"),
                connectionStatus = json.optString("connectionStatus", json.optString("syncStatus", "DISCONNECTED")),
                lastSyncStatus = json.optString("lastSyncStatus", "IDLE"),
                cloudConnectState = json.optString("cloudConnectState", ""),
                dataHealth = json.optString("dataHealth", ""),
                sessionState = json.optString("sessionState", ""),
                isStale = json.optBoolean("isStale", false),
                syncErrorMessage = json.optString("syncErrorMessage", ""),
                lastSyncAtMs = json.optLong("lastSyncAtMs", 0L),
                lastBackupAtMs = json.optLong("lastBackupAtMs", 0L)
            )
            val responseOk = json.optBoolean("ok", false)
            val diagnostic = CloudConnectivityDiagnostic(
                urlConfigured = true,
                backendUrl = baseUrl.trimEnd('/'),
                healthReachable = responseOk,
                vaultConfigured = json.optBoolean("vaultConfigured", false),
                authVerified = responseOk,
                statusApiReachable = responseOk,
                adminAuthorized = json.optBoolean("adminAuthorized", false),
                role = account.role,
                activePanelId = account.activePanelId,
                syncStatus = account.syncStatus,
                connectionStatus = account.connectionStatus,
                lastSyncStatus = account.lastSyncStatus,
                cloudConnectState = account.cloudConnectState,
                dataHealth = account.dataHealth,
                errorMessage = account.syncErrorMessage
            )
            return CloudBackendStateSnapshot(
                account = account,
                panels = panels,
                diagnostic = diagnostic
            )
        }

        private fun parsePanelJson(obj: JSONObject): IspPanelConfig = IspPanelConfig(
            panelId = obj.optString("panelId", ""),
            userId = obj.optString("userId", ""),
            panelName = obj.optString("panelName", ""),
            panelUrl = obj.optString("panelUrl", ""),
            panelUsername = obj.optString("panelUsername", ""),
            status = obj.optString("status", "DISCONNECTED"),
            credentialStatus = obj.optString("credentialStatus", "UNSET"),
            cloudConnectState = obj.optString("cloudConnectState", ""),
            dataHealth = obj.optString("dataHealth", ""),
            sessionState = obj.optString("sessionState", ""),
            hasEncryptedSession = obj.optBoolean("hasEncryptedSession", false),
            lastSessionValidatedAtMs = obj.optLong("lastSessionValidatedAtMs", 0L),
            lastSuccessfulConnectionMs = obj.optLong("lastSuccessfulConnectionMs", 0L),
            lastSyncAtMs = obj.optLong("lastSyncAtMs", 0L),
            lastSyncStatus = obj.optString("lastSyncStatus", ""),
            lastSyncError = obj.optString("lastSyncError", ""),
            subscriberCount = obj.optInt("subscriberCount", 0),
            onlineCount = obj.optInt("onlineCount", 0),
            offlineCount = obj.optInt("offlineCount", 0),
            unknownCount = obj.optInt("unknownCount", 0),
            totalMonitored = obj.optInt("totalMonitored", 0),
            unmonitoredCount = obj.optInt("unmonitoredCount", 0),
            monitoringComplete = obj.optBoolean("monitoringComplete", true),
            isStale = obj.optBoolean("isStale", false),
            monitoringFreshness = obj.optString("monitoringFreshness", ""),
            archivedAtMs = obj.optLong("archivedAtMs", 0L)
        )

        fun parsePanelTestResponse(httpStatus: Int, rawBody: String): PanelTestOutcome {
            val json = runCatching { JSONObject(rawBody) }.getOrElse { JSONObject() }
            val ok = httpStatus in 200..299 && json.optBoolean("ok", true)
            val rawCode = json.optString("code", "").trim()
            val code = when {
                rawCode.isNotBlank() -> rawCode
                ok -> "AUTH_SUCCESS"
                httpStatus == 504 || httpStatus == 408 -> "CONNECTION_TIMEOUT"
                httpStatus == 502 -> "DASHBOARD_ACCESS_FAILED"
                else -> "BACKEND_API_ERROR"
            }
            val statusLabel = json.optString("statusLabel", "").trim().ifBlank {
                when (code) {
                    "AUTH_SUCCESS" -> "Authentication Successful"
                    "INVALID_CREDENTIALS" -> "Invalid Credentials"
                    "LOGIN_FORM_MISMATCH" -> "Login Form Mismatch"
                    "CSRF_VALIDATION_FAILED" -> "CSRF Validation Failed"
                    "SESSION_COOKIE_FAILED" -> "Session/Cookie Failed"
                    "SESSION_EXPIRED" -> "Session Expired"
                    "DASHBOARD_ACCESS_FAILED" -> "Dashboard Access Failed"
                    "CONNECTION_TIMEOUT" -> "Connection Timeout"
                    else -> "Backend/API Error"
                }
            }
            val message = if (ok) {
                json.optString("message").ifBlank { "Panel authentication verified." }
            } else {
                json.optString("error")
                    .ifBlank { json.optString("message") }
                    .ifBlank { "Cloud Connect test failed (HTTP $httpStatus)." }
            }
            return PanelTestOutcome(
                authenticated = ok && json.optBoolean("authenticated", true),
                code = code,
                statusLabel = statusLabel,
                message = message,
                failedStep = json.optString("failedStep", ""),
                clientCount = json.optInt("clientCount", 0),
                onlineCount = json.optInt("onlineCount", 0)
            )
        }
    }
}

private fun DocumentSnapshot.toSafeCloudAccount(): CloudAccountProfile? = runCatching {
    CloudAccountProfile(
        userId = getString("userId").orEmpty(),
        email = getString("email").orEmpty(),
        displayName = getString("displayName").orEmpty(),
        role = getString("role") ?: "ADMIN",
        activePanelId = getString("activePanelId").orEmpty(),
        syncStatus = getString("syncStatus") ?: "DISCONNECTED",
        connectionStatus = getString("connectionStatus").orEmpty(),
        lastSyncStatus = getString("lastSyncStatus").orEmpty(),
        cloudConnectState = getString("cloudConnectState").orEmpty(),
        dataHealth = getString("dataHealth").orEmpty(),
        sessionState = getString("sessionState").orEmpty(),
        isStale = getBoolean("isStale") ?: false,
        syncErrorMessage = getString("syncErrorMessage").orEmpty(),
        lastSyncAtMs = (get("lastSyncAtMs") as? Number)?.toLong() ?: 0L,
        lastBackupAtMs = (get("lastBackupAtMs") as? Number)?.toLong() ?: 0L,
        autoBackupEnabled = getBoolean("autoBackupEnabled") ?: true
    )
}.getOrNull()

private fun DocumentSnapshot.toSafePanelConfig(): IspPanelConfig? = runCatching {
    IspPanelConfig(
        panelId = getString("panelId") ?: id,
        userId = getString("userId").orEmpty(),
        panelName = getString("panelName").orEmpty(),
        panelUrl = getString("panelUrl").orEmpty(),
        panelUsername = getString("panelUsername").orEmpty(),
        status = getString("status") ?: "DISCONNECTED",
        credentialStatus = getString("credentialStatus") ?: "UNSET",
        cloudConnectState = getString("cloudConnectState").orEmpty(),
        dataHealth = getString("dataHealth").orEmpty(),
        sessionState = getString("sessionState").orEmpty(),
        hasEncryptedSession = getBoolean("hasEncryptedSession") ?: false,
        lastSessionValidatedAtMs = (get("lastSessionValidatedAtMs") as? Number)?.toLong() ?: 0L,
        lastSuccessfulConnectionMs = (get("lastSuccessfulConnectionMs") as? Number)?.toLong() ?: 0L,
        lastSyncAtMs = (get("lastSyncAtMs") as? Number)?.toLong() ?: 0L,
        lastSyncStatus = getString("lastSyncStatus").orEmpty(),
        lastSyncError = getString("lastSyncError").orEmpty(),
        subscriberCount = (get("subscriberCount") as? Number)?.toInt() ?: 0,
        onlineCount = (get("onlineCount") as? Number)?.toInt() ?: 0,
        offlineCount = (get("offlineCount") as? Number)?.toInt() ?: 0,
        unknownCount = (get("unknownCount") as? Number)?.toInt() ?: 0,
        totalMonitored = (get("totalMonitored") as? Number)?.toInt() ?: 0,
        unmonitoredCount = (get("unmonitoredCount") as? Number)?.toInt() ?: 0,
        monitoringComplete = getBoolean("monitoringComplete") ?: true,
        isStale = getBoolean("isStale") ?: false,
        monitoringFreshness = getString("monitoringFreshness").orEmpty(),
        archivedAtMs = (get("archivedAtMs") as? Number)?.toLong() ?: 0L
    )
}.getOrNull()

private fun DocumentSnapshot.toSafeDeviceInfo(): CloudDeviceInfo? = runCatching {
    CloudDeviceInfo(
        deviceId = getString("deviceId") ?: id,
        userId = getString("userId").orEmpty(),
        appId = getString("appId") ?: "rocket_isp_manager",
        deviceName = getString("deviceName") ?: "Android Device",
        platform = getString("platform") ?: "ANDROID",
        appVersionName = getString("appVersionName") ?: "1.0",
        authorized = getBoolean("authorized") ?: true,
        revoked = getBoolean("revoked") ?: false,
        lastActiveAtMs = (get("lastActiveAtMs") as? Number)?.toLong() ?: 0L
    )
}.getOrNull()

private fun DocumentSnapshot.toSafeBackupRecord(): CloudBackupRecord? = runCatching {
    CloudBackupRecord(
        backupId = getString("backupId") ?: id,
        userId = getString("userId").orEmpty(),
        panelId = getString("panelId").orEmpty(),
        panelUrl = getString("panelUrl").orEmpty(),
        backupType = getString("backupType") ?: "MANUAL",
        subscriberCount = (get("subscriberCount") as? Number)?.toInt() ?: 0,
        activeNoticeCount = (get("activeNoticeCount") as? Number)?.toInt() ?: 0,
        summary = getString("summary").orEmpty(),
        payloadJson = getString("payloadJson").orEmpty(),
        createdAtMs = (get("createdAtMs") as? Number)?.toLong() ?: 0L
    )
}.getOrNull()

private fun DocumentSnapshot.toSafeSyncLog(): CloudSyncLogEntry? = runCatching {
    CloudSyncLogEntry(
        logId = getString("logId") ?: id,
        userId = getString("userId").orEmpty(),
        panelId = getString("panelId").orEmpty(),
        eventType = getString("eventType").orEmpty(),
        status = getString("status") ?: "SUCCESS",
        syncedCount = (get("syncedCount") as? Number)?.toInt() ?: 0,
        onlineCount = (get("onlineCount") as? Number)?.toInt() ?: 0,
        offlineCount = (get("offlineCount") as? Number)?.toInt() ?: 0,
        message = getString("message").orEmpty(),
        source = getString("source").orEmpty(),
        timestampMs = (get("timestampMs") as? Number)?.toLong() ?: 0L
    )
}.getOrNull()
