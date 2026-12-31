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
    val connectionStatus: String = "",
    val lastSyncStatus: String = "",
    val cloudConnectState: String = "",
    val dataHealth: String = "",
    val sessionState: String = "",
    val isStale: Boolean = false,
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
    val cloudConnectState: String = "",
    val dataHealth: String = "",
    val sessionState: String = "",
    val hasEncryptedSession: Boolean = false,
    val lastSessionValidatedAtMs: Long = 0L,
    val lastSuccessfulConnectionMs: Long = 0L,
    val lastSyncAtMs: Long = 0L,
    val lastSyncStatus: String = "",
    val lastSyncError: String = "",
    val subscriberCount: Int = 0,
    val onlineCount: Int = 0,
    val offlineCount: Int = 0,
    val unknownCount: Int = 0,
    val totalMonitored: Int = 0,
    val unmonitoredCount: Int = 0,
    val monitoringComplete: Boolean = true,
    val isStale: Boolean = false,
    val monitoringFreshness: String = "",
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
    val timestampMs: Long,
    val healthStatus: String = "ok",
    val syncHealthStatus: String = "",
    val syncLastError: String = "",
    val schedulerEnabled: Boolean = true,
    val syncInProgress: Boolean = false,
    val syncSkipReason: String = ""
)

data class CloudConnectivityDiagnostic(
    val urlConfigured: Boolean,
    val backendUrl: String,
    val healthReachable: Boolean,
    val vaultConfigured: Boolean,
    val authVerified: Boolean,
    val statusApiReachable: Boolean = false,
    val adminAuthorized: Boolean,
    val role: String = "",
    val activePanelId: String = "",
    val syncStatus: String = "DISCONNECTED",
    val connectionStatus: String = "DISCONNECTED",
    val lastSyncStatus: String = "IDLE",
    val cloudConnectState: String = "",
    val dataHealth: String = "",
    val errorMessage: String = "",
    val healthStatus: String = "",
    val syncHealthStatus: String = "",
    val syncLastError: String = "",
    val schedulerEnabled: Boolean = true
)

data class PanelConnectOutcome(
    val panelId: String,
    val verificationMessage: String,
    val connectionStatus: String,
    val initialSyncStatus: String,
    val initialSyncError: String,
    val syncedCount: Int,
    val onlineCount: Int,
    val cloudConnectState: String = "",
    val dataHealth: String = ""
)

data class CloudBackendStateSnapshot(
    val account: CloudAccountProfile,
    val panels: List<IspPanelConfig>,
    val diagnostic: CloudConnectivityDiagnostic
)

data class ResolvedCloudStatus(
    val connectionStatus: String,
    val syncStatus: String,
    val syncError: String,
    val cloudConnectState: String = "NOT_CONNECTED",
    val cloudConnectStateLabel: String = "Not Connected",
    val dataHealth: String = "UNAUTHENTICATED",
    val sessionState: String = "NONE"
)

fun formatCloudConnectStateLabel(state: String): String = when (state.uppercase()) {
    "NOT_CONNECTED" -> "Not Connected"
    "AUTH_REQUIRED" -> "Authentication Required"
    "AUTHENTICATED" -> "Authenticated"
    "SYNCING" -> "Syncing"
    "CONNECTED" -> "Connected"
    "DEGRADED" -> "Degraded"
    "SESSION_EXPIRED" -> "Session Expired"
    else -> "Not Connected"
}

fun resolveCloudStatuses(
    account: CloudAccountProfile?,
    activePanel: IspPanelConfig?,
    isSyncing: Boolean = false
): ResolvedCloudStatus {
    val syncError = activePanel?.lastSyncError?.takeIf { it.isNotBlank() }
        ?: account?.syncErrorMessage.orEmpty()

    val rawPanelLifecycle = activePanel?.cloudConnectState.orEmpty().uppercase()
    val rawAccountLifecycle = account?.cloudConnectState.orEmpty().uppercase()
    val rawSessionState = activePanel?.sessionState?.takeIf { it.isNotBlank() }?.uppercase()
        ?: account?.sessionState?.takeIf { it.isNotBlank() }?.uppercase().orEmpty()
    val isSessionExpired =
        rawPanelLifecycle == "SESSION_EXPIRED" ||
            rawAccountLifecycle == "SESSION_EXPIRED" ||
            rawSessionState == "EXPIRED" ||
            syncError.contains("session expired", ignoreCase = true) ||
            syncError.contains("auto logout", ignoreCase = true)

    val connectionStatus = when {
        isSessionExpired ||
            activePanel?.status == "AUTH_REQUIRED" ||
            activePanel?.credentialStatus == "AUTH_FAILED" ||
            account?.connectionStatus == "AUTH_REQUIRED" ||
            account?.syncStatus == "PANEL_AUTH_REQUIRED" ||
            rawPanelLifecycle == "AUTH_REQUIRED" ||
            rawAccountLifecycle == "AUTH_REQUIRED" -> "AUTH_REQUIRED"

        activePanel?.status == "ACTIVE" -> "CONNECTED"

        account?.activePanelId?.isNotBlank() == true &&
            (account.connectionStatus == "CONNECTED" ||
                account.syncStatus == "CONNECTED" ||
                account.syncStatus == "SYNCING") -> "CONNECTED"

        account?.connectionStatus?.isNotBlank() == true -> account.connectionStatus

        else -> "DISCONNECTED"
    }

    val syncStatus = when {
        isSyncing || account?.syncStatus == "SYNCING" || account?.lastSyncStatus == "SYNCING" -> "SYNCING"
        connectionStatus == "AUTH_REQUIRED" -> "AUTH_REQUIRED"
        activePanel?.lastSyncStatus?.isNotBlank() == true -> activePanel.lastSyncStatus
        account?.lastSyncStatus?.isNotBlank() == true -> account.lastSyncStatus
        syncError.isNotBlank() -> "FAILED"
        (activePanel?.lastSyncAtMs ?: account?.lastSyncAtMs ?: 0L) > 0L -> "SYNCED"
        account?.syncStatus == "ERROR" -> "FAILED"
        else -> "IDLE"
    }

    val effectiveLastSyncAtMs = maxOf(activePanel?.lastSyncAtMs ?: 0L, account?.lastSyncAtMs ?: 0L)
    val isDisconnected =
        connectionStatus == "DISCONNECTED" ||
            activePanel?.status == "DISCONNECTED" ||
            (activePanel == null && account?.activePanelId.isNullOrBlank())

    val cloudConnectState = when {
        isSyncing || syncStatus == "SYNCING" || rawPanelLifecycle == "SYNCING" -> "SYNCING"
        isSessionExpired -> "SESSION_EXPIRED"
        connectionStatus == "AUTH_REQUIRED" -> "AUTH_REQUIRED"
        isDisconnected -> "NOT_CONNECTED"
        effectiveLastSyncAtMs <= 0L &&
            (rawPanelLifecycle == "AUTHENTICATED" || rawAccountLifecycle == "AUTHENTICATED") &&
            syncError.isBlank() -> "AUTHENTICATED"
        activePanel?.monitoringComplete == true &&
            !activePanel.isStale &&
            account?.isStale != true &&
            effectiveLastSyncAtMs > 0L &&
            syncStatus != "FAILED" &&
            syncStatus != "PARTIAL" -> "CONNECTED"
        else -> "DEGRADED"
    }

    val dataHealth = when {
        cloudConnectState == "CONNECTED" &&
            activePanel?.monitoringComplete == true &&
            !activePanel.isStale &&
            account?.isStale != true &&
            effectiveLastSyncAtMs > 0L -> "HEALTHY"
        cloudConnectState in setOf("NOT_CONNECTED", "AUTH_REQUIRED", "SESSION_EXPIRED", "AUTHENTICATED") ||
            effectiveLastSyncAtMs <= 0L -> "UNAUTHENTICATED"
        else -> "DEGRADED"
    }

    val sessionState = when {
        rawSessionState.isNotBlank() -> rawSessionState
        cloudConnectState == "SESSION_EXPIRED" -> "EXPIRED"
        cloudConnectState == "AUTH_REQUIRED" -> "INVALID"
        cloudConnectState == "NOT_CONNECTED" -> "NONE"
        activePanel?.hasEncryptedSession == true || effectiveLastSyncAtMs > 0L -> "ACTIVE"
        else -> "NONE"
    }

    return ResolvedCloudStatus(
        connectionStatus = connectionStatus,
        syncStatus = syncStatus,
        syncError = syncError,
        cloudConnectState = cloudConnectState,
        cloudConnectStateLabel = formatCloudConnectStateLabel(cloudConnectState),
        dataHealth = dataHealth,
        sessionState = sessionState
    )
}

data class PanelTestOutcome(
    val authenticated: Boolean,
    val code: String,
    val statusLabel: String,
    val message: String,
    val failedStep: String = "",
    val clientCount: Int = 0,
    val onlineCount: Int = 0,
    val testedAtMs: Long = System.currentTimeMillis()
)

sealed interface PanelTestUiState {
    data object Idle : PanelTestUiState
    data class Testing(
        val panelUrl: String,
        val startedAtMs: Long = System.currentTimeMillis()
    ) : PanelTestUiState
    data class Result(val outcome: PanelTestOutcome) : PanelTestUiState
}

