package com.example.cloudconnect

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CloudAccountProfile(
    val userId: String = "",
    val email: String = "",
    val displayName: String = "",
    val role: String = "ADMIN",
    val activePanelId: String = "",
    val syncStatus: String = "DISCONNECTED",
    val syncErrorMessage: String = "",
    val lastSyncAtMs: Long = 0L,
    val lastBackupAtMs: Long = 0L,
    val autoBackupEnabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class IspPanelConfig(
    val panelId: String = "",
    val userId: String = "",
    val panelName: String = "",
    val panelUrl: String = "",
    val panelUsername: String = "",
    val status: String = "DISCONNECTED",
    val credentialStatus: String = "UNSET",
    val lastSuccessfulConnectionMs: Long = 0L,
    val lastSyncAtMs: Long = 0L,
    val lastSyncError: String = "",
    val subscriberCount: Int = 0,
    val onlineCount: Int = 0,
    val offlineCount: Int = 0,
    val archivedAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudDeviceInfo(
    val deviceId: String = "",
    val userId: String = "",
    val appId: String = "rocket_isp_manager",
    val deviceName: String = "",
    val platform: String = "ANDROID",
    val appVersionName: String = "",
    val authorized: Boolean = true,
    val revoked: Boolean = false,
    val lastActiveAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudBackupRecord(
    val backupId: String = "",
    val userId: String = "",
    val panelId: String = "",
    val panelUrl: String = "",
    val backupType: String = "MANUAL",
    val subscriberCount: Int = 0,
    val activeNoticeCount: Int = 0,
    val summary: String = "",
    val payloadJson: String = "",
    val createdAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudSyncLogEntry(
    val logId: String = "",
    val userId: String = "",
    val panelId: String = "",
    val eventType: String = "",
    val status: String = "SUCCESS",
    val syncedCount: Int = 0,
    val onlineCount: Int = 0,
    val offlineCount: Int = 0,
    val message: String = "",
    val source: String = "",
    val timestampMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudPreferences(
    val userId: String = "",
    val language: String = "EN",
    val autoBackupEnabled: Boolean = true,
    val monitoringNotificationsEnabled: Boolean = true,
    val noticeAlertsEnabled: Boolean = true,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class BackendHealthReport(
    val baseUrl: String,
    val ok: Boolean,
    val service: String,
    val region: String,
    val databaseId: String,
    val vaultConfigured: Boolean,
    val timestampMs: Long
)

data class CloudConnectivityDiagnostic(
    val urlConfigured: Boolean,
    val backendUrl: String,
    val healthReachable: Boolean,
    val vaultConfigured: Boolean,
    val authVerified: Boolean,
    val adminAuthorized: Boolean,
    val role: String = "",
    val activePanelId: String = "",
    val syncStatus: String = "DISCONNECTED",
    val errorMessage: String = ""
)
