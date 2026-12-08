package com.example.updater

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot

object AppUpdateConstants {
    const val APP_ID_MANAGER = "rocket_isp_manager"
    const val APP_ID_CARE = "rocket_care"
    const val DELIVERY_MODE_FIRESTORE_CHUNKS = "FIRESTORE_CHUNKS"
    const val DELIVERY_MODE_DIRECT_HTTPS = "DIRECT_HTTPS"
    const val CHUNK_RAW_BYTES = 512_000
    const val MAX_APK_BYTES = 100L * 1024L * 1024L
    const val APP_RELEASES_COLLECTION = "app_releases"
}

data class AppReleaseInfo(
    val appId: String = "",
    val appName: String = "",
    val packageName: String = "",
    val versionCode: Int = 0,
    val versionName: String = "",
    val releaseTag: String = "",
    val releaseNotes: String = "",
    val deliveryMode: String = AppUpdateConstants.DELIVERY_MODE_FIRESTORE_CHUNKS,
    val packageBundleId: String = "",
    val chunkCount: Int = 0,
    val apkSizeBytes: Long = 0L,
    val apkSha256: String = "",
    val signingCertSha256: String = "",
    val apkDownloadUrl: String = "",
    val isMandatory: Boolean = false,
    val minSupportedVersionCode: Int = 0,
    val releaseStatus: String = "ACTIVE",
    val releaseDateMs: Long = 0L,
    val isRollback: Boolean = false,
    val rollbackFromVersionCode: Int = 0,
    val publishedByUid: String = "",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    companion object {
        fun fromSnapshot(snapshot: DocumentSnapshot): AppReleaseInfo? {
            if (!snapshot.exists()) return null
            val appId = snapshot.getString("appId").orEmpty().ifBlank { snapshot.id }
            val versionCode = snapshot.getLong("versionCode")?.toInt() ?: return null
            return AppReleaseInfo(
                appId = appId,
                appName = snapshot.getString("appName").orEmpty(),
                packageName = snapshot.getString("packageName").orEmpty(),
                versionCode = versionCode,
                versionName = snapshot.getString("versionName").orEmpty(),
                releaseTag = snapshot.getString("releaseTag").orEmpty(),
                releaseNotes = snapshot.getString("releaseNotes").orEmpty(),
                deliveryMode = snapshot.getString("deliveryMode").orEmpty()
                    .ifBlank { AppUpdateConstants.DELIVERY_MODE_FIRESTORE_CHUNKS },
                packageBundleId = snapshot.getString("packageBundleId").orEmpty(),
                chunkCount = snapshot.getLong("chunkCount")?.toInt() ?: 0,
                apkSizeBytes = snapshot.getLong("apkSizeBytes") ?: 0L,
                apkSha256 = snapshot.getString("apkSha256").orEmpty(),
                signingCertSha256 = snapshot.getString("signingCertSha256").orEmpty(),
                apkDownloadUrl = snapshot.getString("apkDownloadUrl").orEmpty(),
                isMandatory = snapshot.getBoolean("isMandatory")
                    ?: snapshot.getBoolean("mandatory")
                    ?: false,
                minSupportedVersionCode = snapshot.getLong("minSupportedVersionCode")?.toInt() ?: 0,
                releaseStatus = snapshot.getString("releaseStatus").orEmpty().ifBlank { "ACTIVE" },
                releaseDateMs = snapshot.getLong("releaseDateMs") ?: 0L,
                isRollback = snapshot.getBoolean("isRollback") ?: false,
                rollbackFromVersionCode = snapshot.getLong("rollbackFromVersionCode")?.toInt() ?: 0,
                publishedByUid = snapshot.getString("publishedByUid").orEmpty(),
                createdAt = snapshot.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE),
                updatedAt = snapshot.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            )
        }
    }
}

data class ReleaseHistoryItem(
    val versionId: String,
    val appId: String,
    val versionCode: Int,
    val versionName: String,
    val releaseTag: String,
    val releaseStatus: String,
    val mandatory: Boolean,
    val minSupportedVersionCode: Int,
    val apkSha256: String,
    val signingCertSha256: String,
    val releaseNotes: String,
    val releaseDateMs: Long,
    val isRollback: Boolean = false
)

sealed interface InAppUpdateDownloadState {
    data object Idle : InAppUpdateDownloadState
    data class Downloading(
        val progress: Float,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val stageLabel: String
    ) : InAppUpdateDownloadState

    data object Verifying : InAppUpdateDownloadState
    data class PermissionRequired(val apkPath: String) : InAppUpdateDownloadState
    data class ReadyToInstall(val apkPath: String) : InAppUpdateDownloadState
    data class Error(val message: String) : InAppUpdateDownloadState
}

data class ApkFileInspection(
    val displayFileName: String,
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val sizeBytes: Long,
    val sha256Hex: String,
    val suggestedAppId: String
)

data class ApkUploadProgress(
    val currentChunk: Int,
    val totalChunks: Int,
    val stageLabel: String
)
