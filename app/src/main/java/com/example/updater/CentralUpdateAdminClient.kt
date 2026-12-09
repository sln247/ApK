package com.example.updater

import android.content.Context
import com.example.BuildConfig
import com.example.FirebaseSafety
import com.example.cloudconnect.CloudConnectRepository
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class CentralAppReleaseStatus(
    val appId: String,
    val current: ReleaseHistoryItem? = null,
    val lastStableVersionId: String = "",
    val lastStableVersionCode: Int = 0,
    val lastStableVersionName: String = "",
    val activeRollback: Boolean = false,
    val requiresHigherVersionBuild: Boolean = false,
    val rollbackGuidance: String = "",
    val versions: List<ReleaseHistoryItem> = emptyList()
)

data class RollbackOutcome(
    val mode: String,
    val requiresHigherVersionBuild: Boolean,
    val guidance: String
)

object CentralUpdateAdminClient {
    fun resolveBackendBaseUrl(context: Context? = null): String {
        val runtime = context?.let { CloudConnectRepository.resolveConfiguredBackendUrl(it) }.orEmpty()
        return runtime.ifBlank { BuildConfig.CLOUD_CONNECT_BASE_URL.trim().trimEnd('/') }
    }

    fun isCentralBackendConfigured(context: Context? = null): Boolean =
        resolveBackendBaseUrl(context).startsWith("https://", ignoreCase = true)

    private suspend fun requireFirebaseIdToken(): String {
        val user = FirebaseSafety.safeCurrentUser()
            ?: throw IllegalStateException("Admin Google Sign-In is required.")
        return user.getIdToken(false).await().token
            ?: throw IllegalStateException("Could not acquire Firebase Admin ID token.")
    }

    suspend fun fetchReleaseHistory(
        appId: String,
        db: FirebaseFirestore?,
        context: Context? = null
    ): Result<CentralAppReleaseStatus> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = resolveBackendBaseUrl(context)
            if (baseUrl.startsWith("https://", ignoreCase = true)) {
                val remote = runCatching {
                    val token = requireFirebaseIdToken()
                    val raw = httpJson(
                        method = "GET",
                        url = "$baseUrl/v1/updates/$appId/history",
                        bearerToken = token,
                        payload = null
                    )
                    parseHistoryResponse(appId, raw)
                }.getOrNull()
                if (remote != null) return@withContext Result.success(remote)
            }

            val firestore = db ?: return@withContext Result.failure(
                IllegalStateException("Cloud database is not configured in this build.")
            )
            val appDoc = firestore.collection(AppUpdateConstants.APP_RELEASES_COLLECTION).document(appId)
            val versionsSnap = appDoc.collection("versions").get().await()
            val currentSnap = appDoc.collection("config").document("current").get().await()
            val rollbackSnap = appDoc.collection("config").document("rollback").get().await()

            val versions = versionsSnap.documents.mapNotNull { doc ->
                val vCode = doc.getLong("versionCode")?.toInt() ?: return@mapNotNull null
                ReleaseHistoryItem(
                    versionId = doc.id,
                    appId = doc.getString("appId").orEmpty().ifBlank { appId },
                    versionCode = vCode,
                    versionName = doc.getString("versionName").orEmpty(),
                    releaseTag = doc.getString("releaseTag").orEmpty(),
                    releaseStatus = doc.getString("releaseStatus").orEmpty().ifBlank { "ACTIVE" },
                    mandatory = doc.getBoolean("mandatory") ?: doc.getBoolean("isMandatory") ?: false,
                    minSupportedVersionCode = doc.getLong("minSupportedVersionCode")?.toInt() ?: 0,
                    apkSha256 = doc.getString("apkSha256").orEmpty(),
                    signingCertSha256 = doc.getString("signingCertSha256").orEmpty(),
                    releaseNotes = doc.getString("releaseNotes").orEmpty(),
                    releaseDateMs = doc.getLong("releaseDateMs") ?: 0L,
                    isRollback = doc.getBoolean("isRollback") ?: false
                )
            }.sortedByDescending { it.versionCode }

            val currentItem = if (currentSnap.exists()) {
                val cCode = currentSnap.getLong("versionCode")?.toInt() ?: 0
                if (cCode > 0) {
                    ReleaseHistoryItem(
                        versionId = currentSnap.getString("versionId").orEmpty().ifBlank { formatVersionDocId(cCode) },
                        appId = appId,
                        versionCode = cCode,
                        versionName = currentSnap.getString("versionName").orEmpty(),
                        releaseTag = currentSnap.getString("releaseTag").orEmpty(),
                        releaseStatus = currentSnap.getString("releaseStatus").orEmpty().ifBlank { "ACTIVE" },
                        mandatory = currentSnap.getBoolean("mandatory") ?: currentSnap.getBoolean("isMandatory") ?: false,
                        minSupportedVersionCode = currentSnap.getLong("minSupportedVersionCode")?.toInt() ?: 0,
                        apkSha256 = currentSnap.getString("apkSha256").orEmpty(),
                        signingCertSha256 = currentSnap.getString("signingCertSha256").orEmpty(),
                        releaseNotes = currentSnap.getString("releaseNotes").orEmpty(),
                        releaseDateMs = currentSnap.getLong("releaseDateMs") ?: 0L,
                        isRollback = currentSnap.getBoolean("isRollback") ?: false
                    )
                } else null
            } else {
                versions.firstOrNull { it.releaseStatus == "ACTIVE" || it.releaseStatus == "DISABLED" }
            }

            Result.success(
                CentralAppReleaseStatus(
                    appId = appId,
                    current = currentItem,
                    lastStableVersionId = rollbackSnap.getString("lastStableVersionId").orEmpty(),
                    lastStableVersionCode = rollbackSnap.getLong("lastStableVersionCode")?.toInt() ?: 0,
                    lastStableVersionName = rollbackSnap.getString("lastStableVersionName").orEmpty(),
                    activeRollback = rollbackSnap.getBoolean("activeRollback") ?: false,
                    requiresHigherVersionBuild = rollbackSnap.getBoolean("requiresHigherVersionBuild") ?: false,
                    rollbackGuidance = rollbackSnap.getString("guidance").orEmpty(),
                    versions = versions
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun publishMetadataToCentralBackend(
        release: AppReleaseInfo,
        releaseTag: String = "",
        minSupportedVersionCode: Int = 0,
        context: Context? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = resolveBackendBaseUrl(context)
            if (!baseUrl.startsWith("https://", ignoreCase = true)) return@withContext Result.success(Unit)
            val token = requireFirebaseIdToken()
            val payload = JSONObject().apply {
                put("versionCode", release.versionCode)
                put("versionName", release.versionName)
                put("releaseTag", releaseTag.ifBlank { release.releaseTag })
                put("apkDownloadUrl", release.apkDownloadUrl)
                put("apkSha256", release.apkSha256)
                put("apkSizeBytes", release.apkSizeBytes)
                put("signingCertSha256", release.signingCertSha256)
                put("releaseNotes", release.releaseNotes)
                put("mandatory", release.isMandatory)
                put("minSupportedVersionCode", minSupportedVersionCode)
                put("deliveryMode", release.deliveryMode)
                put("packageBundleId", release.packageBundleId)
                put("chunkCount", release.chunkCount)
            }
            val resp = httpJson(
                method = "POST",
                url = "$baseUrl/v1/updates/${release.appId}/publish",
                bearerToken = token,
                payload = payload
            )
            val root = JSONObject(resp)
            require(root.optBoolean("ok", false)) { root.optString("error", "Publish failed.") }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateReleaseStatus(
        appId: String,
        db: FirebaseFirestore?,
        enabled: Boolean? = null,
        mandatory: Boolean? = null,
        minSupportedVersionCode: Int? = null,
        context: Context? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = resolveBackendBaseUrl(context)
            if (baseUrl.startsWith("https://", ignoreCase = true)) {
                val remoteRes = runCatching {
                    val token = requireFirebaseIdToken()
                    val payload = JSONObject().apply {
                        if (enabled != null) put("releaseStatus", if (enabled) "ACTIVE" else "DISABLED")
                        if (mandatory != null) put("mandatory", mandatory)
                        if (minSupportedVersionCode != null) put("minSupportedVersionCode", minSupportedVersionCode.coerceAtLeast(0))
                    }
                    val resp = httpJson(
                        method = "POST",
                        url = "$baseUrl/v1/updates/$appId/status",
                        bearerToken = token,
                        payload = payload
                    )
                    val obj = JSONObject(resp)
                    require(obj.optBoolean("ok", false)) { obj.optString("error", "Status update failed.") }
                    val st = obj.optString("releaseStatus", "ACTIVE")
                    "Release status updated ($st)."
                }
                if (remoteRes.isSuccess) return@withContext remoteRes
            }

            val firestore = db ?: return@withContext Result.failure(
                IllegalStateException("Cloud database is not configured in this build.")
            )
            val adminUid = FirebaseSafety.safeCurrentUser()?.uid
                ?: throw IllegalStateException("Admin Google Sign-In required.")
            val appRef = firestore.collection(AppUpdateConstants.APP_RELEASES_COLLECTION).document(appId)
            val currentRef = appRef.collection("config").document("current")
            val currentSnap = currentRef.get().await()
            val mirrorSnap = appRef.get().await()
            val source = if (currentSnap.exists()) currentSnap else mirrorSnap
            require(source.exists()) { "No published release found for $appId." }

            val vCode = source.getLong("versionCode")?.toInt()
                ?: throw IllegalStateException("Missing versionCode on release.")
            val vName = source.getString("versionName").orEmpty().ifBlank { vCode.toString() }
            val nextStatus = when (enabled) {
                true -> "ACTIVE"
                false -> "DISABLED"
                null -> currentSnap.getString("releaseStatus").orEmpty().ifBlank { "ACTIVE" }
            }
            val nextMandatory = mandatory
                ?: source.getBoolean("mandatory")
                ?: source.getBoolean("isMandatory")
                ?: false
            val nextMinSupported = minSupportedVersionCode?.coerceAtLeast(0)
                ?: source.getLong("minSupportedVersionCode")?.toInt()
                ?: 0

            val updates = hashMapOf<String, Any>(
                "appId" to appId,
                "versionCode" to vCode,
                "versionName" to vName,
                "releaseStatus" to nextStatus,
                "mandatory" to nextMandatory,
                "isMandatory" to nextMandatory,
                "minSupportedVersionCode" to nextMinSupported,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            source.getString("apkDownloadUrl")?.let { if (it.isNotBlank()) updates["apkDownloadUrl"] = it }
            source.getString("apkSha256")?.let { if (it.isNotBlank()) updates["apkSha256"] = it }
            source.getString("signingCertSha256")?.let { if (it.isNotBlank()) updates["signingCertSha256"] = it }

            val versionRef = appRef.collection("versions").document(formatVersionDocId(vCode))
            val batch = firestore.batch()
            batch.set(currentRef, updates, SetOptions.merge())
            batch.set(versionRef, updates, SetOptions.merge())
            if (nextStatus == "DISABLED") {
                if (mirrorSnap.exists()) batch.delete(appRef)
            } else {
                val defaultAppName = if (appId == AppUpdateConstants.APP_ID_CARE) "Rocket Care" else "Rocket ISP Manager"
                val defaultPkg = if (appId == AppUpdateConstants.APP_ID_CARE) "com.rocketisp.customer" else "com.rocketisp.manager"
                val mirrorUpdate = mapOf(
                    "appName" to source.getString("appName").orEmpty().ifBlank { defaultAppName },
                    "packageName" to source.getString("packageName").orEmpty().ifBlank { defaultPkg },
                    "versionCode" to vCode,
                    "versionName" to vName,
                    "releaseNotes" to source.getString("releaseNotes").orEmpty(),
                    "deliveryMode" to source.getString("deliveryMode").orEmpty().ifBlank { AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS },
                    "packageBundleId" to source.getString("packageBundleId").orEmpty(),
                    "chunkCount" to (source.getLong("chunkCount")?.toInt() ?: 0),
                    "apkSizeBytes" to (source.getLong("apkSizeBytes") ?: 0L),
                    "apkSha256" to source.getString("apkSha256").orEmpty(),
                    "apkDownloadUrl" to source.getString("apkDownloadUrl").orEmpty(),
                    "isMandatory" to nextMandatory,
                    "publishedByUid" to adminUid,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!mirrorSnap.exists()) {
                    batch.set(
                        appRef,
                        mirrorUpdate + mapOf(
                            "appId" to appId,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    batch.update(appRef, mirrorUpdate)
                }
            }
            batch.commit().await()
            Result.success("Release status updated ($nextStatus).")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rollbackRelease(
        appId: String,
        db: FirebaseFirestore?,
        targetVersionId: String,
        newVersionCode: Int? = null,
        newVersionName: String? = null,
        reason: String = "Admin rollback",
        context: Context? = null
    ): Result<RollbackOutcome> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = resolveBackendBaseUrl(context)
            if (baseUrl.startsWith("https://", ignoreCase = true)) {
                val remoteRes = runCatching {
                    val token = requireFirebaseIdToken()
                    val payload = JSONObject().apply {
                        put("targetVersionId", targetVersionId)
                        if (newVersionCode != null && newVersionCode > 0) put("newVersionCode", newVersionCode)
                        if (!newVersionName.isNullOrBlank()) put("newVersionName", newVersionName.trim())
                        put("mandatory", true)
                        put("reason", reason.trim())
                    }
                    val resp = httpJson(
                        method = "POST",
                        url = "$baseUrl/v1/updates/$appId/rollback",
                        bearerToken = token,
                        payload = payload
                    )
                    val obj = JSONObject(resp)
                    require(obj.optBoolean("ok", false)) { obj.optString("error", "Rollback failed.") }
                    RollbackOutcome(
                        mode = obj.optString("mode", "POINTER_ROLLBACK"),
                        requiresHigherVersionBuild = obj.optBoolean("requiresHigherVersionBuild", false),
                        guidance = obj.optString("guidance", "")
                    )
                }
                if (remoteRes.isSuccess) return@withContext remoteRes
            }

            val firestore = db ?: return@withContext Result.failure(
                IllegalStateException("Cloud database is not configured in this build.")
            )
            val adminUid = FirebaseSafety.safeCurrentUser()?.uid
                ?: throw IllegalStateException("Admin Google Sign-In required.")
            val appRef = firestore.collection(AppUpdateConstants.APP_RELEASES_COLLECTION).document(appId)
            val currentSnap = appRef.collection("config").document("current").get().await()
            val mirrorSnap = appRef.get().await()
            val targetSnap = appRef.collection("versions").document(targetVersionId).get().await()
            require(targetSnap.exists()) { "Target version $targetVersionId not found in release history." }

            val currentCode = currentSnap.getLong("versionCode")?.toInt() ?: 0
            val targetCode = targetSnap.getLong("versionCode")?.toInt()
                ?: throw IllegalStateException("Target version missing versionCode.")
            val targetName = targetSnap.getString("versionName").orEmpty().ifBlank { targetCode.toString() }

            if (newVersionCode != null && newVersionCode > 0) {
                require(newVersionCode > currentCode) {
                    "Android forbids downgrade ($newVersionCode <= $currentCode). Use a Rollback Build versionCode > $currentCode."
                }
            }

            val effectiveCode = newVersionCode?.takeIf { it > 0 } ?: targetCode
            val effectiveName = newVersionName?.takeIf { it.isNotBlank() } ?: targetName
            val effectiveVersionId = formatVersionDocId(effectiveCode)
            val nowMs = System.currentTimeMillis()
            val requiresHigherBuild = currentCode > effectiveCode
            val guidance = if (requiresHigherBuild) {
                "Server pointer restored to v$targetName ($targetCode). Devices already on v$currentCode cannot downgrade in Android and require a forward Rollback Build (versionCode > $currentCode)."
            } else {
                "Forward Rollback Build v$effectiveName ($effectiveCode) activated for all devices."
            }

            val resolvedAppName = targetSnap.getString("appName").orEmpty().ifBlank {
                if (appId == AppUpdateConstants.APP_ID_CARE) "Rocket Care" else "Rocket ISP Manager"
            }
            val resolvedPkg = targetSnap.getString("packageName").orEmpty().ifBlank {
                if (appId == AppUpdateConstants.APP_ID_CARE) "com.rocketisp.customer" else "com.rocketisp.manager"
            }
            val resolvedNotes = reason.ifBlank { targetSnap.getString("releaseNotes").orEmpty() }.take(2000)
            val resolvedDelivery = targetSnap.getString("deliveryMode").orEmpty().ifBlank { AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS }
            val resolvedBundle = targetSnap.getString("packageBundleId").orEmpty()
            val resolvedChunks = targetSnap.getLong("chunkCount")?.toInt() ?: 0
            val resolvedSize = targetSnap.getLong("apkSizeBytes") ?: 0L
            val resolvedSha = targetSnap.getString("apkSha256").orEmpty()
            val resolvedUrl = targetSnap.getString("apkDownloadUrl").orEmpty()

            val restoredData = hashMapOf<String, Any>(
                "versionId" to effectiveVersionId,
                "appId" to appId,
                "appName" to resolvedAppName,
                "packageName" to resolvedPkg,
                "versionCode" to effectiveCode,
                "versionName" to effectiveName,
                "releaseTag" to targetSnap.getString("releaseTag").orEmpty(),
                "apkDownloadUrl" to resolvedUrl,
                "apkSha256" to resolvedSha,
                "apkSizeBytes" to resolvedSize,
                "signingCertSha256" to targetSnap.getString("signingCertSha256").orEmpty(),
                "releaseNotes" to resolvedNotes,
                "deliveryMode" to resolvedDelivery,
                "packageBundleId" to resolvedBundle,
                "chunkCount" to resolvedChunks,
                "mandatory" to true,
                "isMandatory" to true,
                "releaseStatus" to "ACTIVE",
                "releaseDateMs" to nowMs,
                "isRollback" to true,
                "rollbackFromVersionCode" to currentCode,
                "rollbackTargetVersionId" to targetVersionId,
                "publishedByUid" to adminUid,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val batch = firestore.batch()
            if (currentCode > 0 && currentCode != effectiveCode) {
                batch.set(
                    appRef.collection("versions").document(formatVersionDocId(currentCode)),
                    mapOf(
                        "releaseStatus" to "ROLLED_BACK",
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                )
            }
            batch.set(appRef.collection("versions").document(effectiveVersionId), restoredData, SetOptions.merge())
            batch.set(appRef.collection("config").document("current"), restoredData, SetOptions.merge())
            batch.set(
                appRef.collection("config").document("rollback"),
                mapOf(
                    "appId" to appId,
                    "activeRollback" to true,
                    "rollbackFromVersionCode" to currentCode,
                    "lastStableVersionId" to targetVersionId,
                    "lastStableVersionCode" to targetCode,
                    "lastStableVersionName" to targetName,
                    "requiresHigherVersionBuild" to requiresHigherBuild,
                    "guidance" to guidance,
                    "reason" to reason,
                    "updatedAtMs" to nowMs,
                    "updatedAt" to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            )
            val mirrorUpdate = mapOf(
                "appName" to resolvedAppName,
                "packageName" to resolvedPkg,
                "versionCode" to effectiveCode,
                "versionName" to effectiveName,
                "releaseNotes" to resolvedNotes,
                "deliveryMode" to resolvedDelivery,
                "packageBundleId" to resolvedBundle,
                "chunkCount" to resolvedChunks,
                "apkSizeBytes" to resolvedSize,
                "apkSha256" to resolvedSha,
                "apkDownloadUrl" to resolvedUrl,
                "isMandatory" to true,
                "publishedByUid" to adminUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!mirrorSnap.exists()) {
                batch.set(
                    appRef,
                    mirrorUpdate + mapOf(
                        "appId" to appId,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.update(appRef, mirrorUpdate)
            }
            batch.commit().await()

            Result.success(
                RollbackOutcome(
                    mode = if (newVersionCode != null && newVersionCode > currentCode) "FORWARD_ROLLBACK_BUILD" else "POINTER_ROLLBACK",
                    requiresHigherVersionBuild = requiresHigherBuild,
                    guidance = guidance
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun formatVersionDocId(versionCode: Int): String =
        "v_${versionCode.coerceAtLeast(1).toString().padStart(6, '0')}"

    fun parseHistoryResponse(appId: String, rawJson: String): CentralAppReleaseStatus {
        val root = JSONObject(rawJson)
        val currentObj = root.optJSONObject("current")
        val rollbackObj = root.optJSONObject("rollback")
        val versionsArr = root.optJSONArray("versions") ?: JSONArray()

        fun parseItem(obj: JSONObject?): ReleaseHistoryItem? {
            if (obj == null) return null
            val vCode = obj.optInt("versionCode", 0)
            if (vCode <= 0) return null
            return ReleaseHistoryItem(
                versionId = obj.optString("versionId").trim().ifBlank { formatVersionDocId(vCode) },
                appId = obj.optString("appId").trim().ifBlank { appId },
                versionCode = vCode,
                versionName = obj.optString("versionName").trim(),
                releaseTag = obj.optString("releaseTag").trim(),
                releaseStatus = obj.optString("releaseStatus").trim().uppercase(Locale.US).ifBlank { "ACTIVE" },
                mandatory = obj.optBoolean("mandatory", obj.optBoolean("isMandatory", false)),
                minSupportedVersionCode = obj.optInt("minSupportedVersionCode", 0),
                apkSha256 = obj.optString("apkSha256").trim().lowercase(Locale.US),
                signingCertSha256 = obj.optString("signingCertSha256").trim().lowercase(Locale.US),
                releaseNotes = obj.optString("releaseNotes").trim(),
                releaseDateMs = obj.optLong("releaseDateMs", 0L),
                isRollback = obj.optBoolean("isRollback", false)
            )
        }

        val versions = buildList {
            for (i in 0 until versionsArr.length()) {
                parseItem(versionsArr.optJSONObject(i))?.let { add(it) }
            }
        }.sortedByDescending { it.versionCode }

        return CentralAppReleaseStatus(
            appId = appId,
            current = parseItem(currentObj),
            lastStableVersionId = rollbackObj?.optString("lastStableVersionId").orEmpty(),
            lastStableVersionCode = rollbackObj?.optInt("lastStableVersionCode", 0) ?: 0,
            lastStableVersionName = rollbackObj?.optString("lastStableVersionName").orEmpty(),
            activeRollback = rollbackObj?.optBoolean("activeRollback", false) ?: false,
            requiresHigherVersionBuild = rollbackObj?.optBoolean("requiresHigherVersionBuild", false) ?: false,
            rollbackGuidance = rollbackObj?.optString("guidance").orEmpty(),
            versions = versions
        )
    }

    private fun httpJson(
        method: String,
        url: String,
        bearerToken: String,
        payload: JSONObject?
    ): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = method
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer $bearerToken")
            if (payload != null) {
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                doOutput = true
            }
        }
        try {
            if (payload != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                    writer.flush()
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val errMsg = runCatching { JSONObject(body).optString("error") }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: "Central update server returned HTTP $code."
                throw IllegalStateException(errMsg)
            }
            return body
        } finally {
            conn.disconnect()
        }
    }
}
