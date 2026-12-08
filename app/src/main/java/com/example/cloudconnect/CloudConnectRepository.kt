package com.example.cloudconnect

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.example.BuildConfig
import com.example.customer.FirestoreCacheManager
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject

class CloudConnectRepository(
    private val appContext: Context,
    private val db: FirebaseFirestore = FirestoreCacheManager.getFirestore(appContext),
    private val auth: FirebaseAuth = Firebase.auth
) {
    val backendBaseUrl: String
        get() = BuildConfig.CLOUD_CONNECT_BASE_URL.trim().trimEnd('/')

    fun isBackendConfigured(): Boolean =
        backendBaseUrl.startsWith("https://", ignoreCase = true)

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
                val uid = user.uid
                val email = user.email.orEmpty().ifBlank { "${uid}@rocket.local" }.take(160)
                val displayName = (user.displayName ?: email.substringBefore('@')).ifBlank { "Rocket Admin" }.take(80)
                val accountRef = db.collection("cloud_accounts").document(uid)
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

    fun observeCloudAccount(userId: String): Flow<CloudAccountProfile?> {
        if (userId.isBlank()) return flowOf(null)
        return db.collection("cloud_accounts").document(userId)
            .snapshots()
            .map { snap -> if (snap.exists()) snap.toSafeCloudAccount() else null }
            .catch { err ->
                unwrapFlow(err, "cloud_account")
                emit(null)
            }
    }

    fun observePanels(userId: String): Flow<List<IspPanelConfig>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return db.collection("cloud_accounts").document(userId)
            .collection("panels")
            .snapshots()
            .map { snap ->
                snap.documents.mapNotNull { it.toSafePanelConfig() }
                    .sortedWith(
                        compareBy<IspPanelConfig> { it.status != "ACTIVE" }
                            .thenByDescending { it.lastSuccessfulConnectionMs }
                    )
            }
            .catch { err ->
                unwrapFlow(err, "panels")
                emit(emptyList())
            }
    }

    fun observeDevices(userId: String): Flow<List<CloudDeviceInfo>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return db.collection("cloud_accounts").document(userId)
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

    fun observeCurrentDeviceRevoked(userId: String): Flow<Boolean> {
        if (userId.isBlank()) return flowOf(false)
        val deviceId = resolveCurrentDeviceId()
        return db.collection("cloud_accounts").document(userId)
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

    fun observeBackups(userId: String, panelId: String): Flow<List<CloudBackupRecord>> {
        if (userId.isBlank() || panelId.isBlank()) return flowOf(emptyList())
        return db.collection("cloud_accounts").document(userId)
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

    fun observeSyncLogs(userId: String): Flow<List<CloudSyncLogEntry>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return db.collection("cloud_accounts").document(userId)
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

    suspend fun testPanelConnection(
        panelUrl: String,
        username: String,
        password: String,
        apiKey: String = ""
    ): Result<String> = postBackend(
        path = "/v1/cloud/panels/test",
        payload = JSONObject().apply {
            put("panelUrl", panelUrl.trim())
            put("panelUsername", username.trim())
            put("panelPassword", password)
            if (apiKey.isNotBlank()) put("apiKey", apiKey.trim())
        }
    ).map { json ->
        json.optString("message").ifBlank { "Panel authentication verified." }
    }

    suspend fun connectOrReplacePanel(
        panelName: String,
        panelUrl: String,
        username: String,
        password: String,
        apiKey: String = ""
    ): Result<String> = postBackend(
        path = "/v1/cloud/panels/connect",
        payload = JSONObject().apply {
            put("panelName", panelName.trim())
            put("panelUrl", panelUrl.trim())
            put("panelUsername", username.trim())
            put("panelPassword", password)
            if (apiKey.isNotBlank()) put("apiKey", apiKey.trim())
        }
    ).map { json ->
        json.optString("verificationMessage").ifBlank { "ISP Panel connected & encrypted in Cloud Vault." }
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
        postBackend(
            path = "/v1/cloud/sync/trigger",
            payload = JSONObject().apply {
                if (!panelId.isNullOrBlank()) put("panelId", panelId)
            }
        ).map { json ->
            val synced = json.optInt("syncedCount", 0)
            val online = json.optInt("onlineCount", 0)
            "Cloud Worker synced $synced subscribers ($online online)."
        }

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
                val uid = auth.currentUser?.uid ?: throw IllegalStateException("Sign in first.")
                check(uid == userId) { "Owner verification failed." }
                db.collection("cloud_accounts").document(uid)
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
                val uid = auth.currentUser?.uid ?: throw IllegalStateException("Sign in first.")
                check(uid == userId) { "Owner verification failed." }
                val accRef = db.collection("cloud_accounts").document(uid)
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

    private suspend fun postBackend(path: String, payload: JSONObject): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            if (!isBackendConfigured()) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Cloud Connect Backend URL is not configured yet. Deploy cloud-backend Functions and set CLOUD_CONNECT_BASE_URL in Secrets / .env."
                    )
                )
            }
            val user = auth.currentUser ?: return@withContext Result.failure(
                IllegalStateException("Google Sign-In required.")
            )
            var conn: HttpURLConnection? = null
            try {
                val tokenResult = user.getIdToken(false).await()
                val idToken = tokenResult?.token.orEmpty()
                if (idToken.isBlank()) {
                    return@withContext Result.failure(IllegalStateException("Unable to verify Firebase ID token."))
                }

                val url = URL("$backendBaseUrl$path")
                if (!url.protocol.equals("https", ignoreCase = true)) {
                    return@withContext Result.failure(IllegalStateException("Cloud Connect backend must use HTTPS."))
                }
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20_000
                    readTimeout = 30_000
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
                val json = runCatching { JSONObject(rawBody) }.getOrElse { JSONObject() }
                if (code !in 200..299) {
                    val errMsg = json.optString("error").ifBlank { "Cloud Connect error (HTTP $code)" }
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                Result.success(json)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                conn?.disconnect()
            }
        }

    private fun unwrapFlow(error: Throwable, label: String) {
        val fsErr = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fsErr == null && error is CancellationException) throw error
        Log.w(TAG, "CloudConnect observer ($label) failed", fsErr ?: error)
    }

    private companion object {
        const val TAG = "CloudConnectRepo"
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
        lastSuccessfulConnectionMs = (get("lastSuccessfulConnectionMs") as? Number)?.toLong() ?: 0L,
        lastSyncAtMs = (get("lastSyncAtMs") as? Number)?.toLong() ?: 0L,
        lastSyncError = getString("lastSyncError").orEmpty(),
        subscriberCount = (get("subscriberCount") as? Number)?.toInt() ?: 0,
        onlineCount = (get("onlineCount") as? Number)?.toInt() ?: 0,
        offlineCount = (get("offlineCount") as? Number)?.toInt() ?: 0,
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
