package com.example.admin.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.cloudconnect.BackendHealthReport
import com.example.cloudconnect.CloudAccountProfile
import com.example.cloudconnect.CloudBackupRecord
import com.example.cloudconnect.CloudConnectRepository
import com.example.cloudconnect.CloudConnectivityDiagnostic
import com.example.cloudconnect.CloudDeviceInfo
import com.example.cloudconnect.CloudSyncLogEntry
import com.example.cloudconnect.IspPanelConfig
import com.example.cloudconnect.PanelTestUiState
import com.example.cloudconnect.resolveCloudStatuses
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudConnectTab(
    account: CloudAccountProfile?,
    panels: List<IspPanelConfig>,
    devices: List<CloudDeviceInfo>,
    backups: List<CloudBackupRecord>,
    syncLogs: List<CloudSyncLogEntry>,
    currentDeviceId: String,
    isBackendConfigured: Boolean,
    isBusy: Boolean,
    onTestPanel: (panelUrl: String, username: String, password: String, apiKey: String) -> Unit,
    onConnectOrReplacePanel: (
        panelName: String,
        panelUrl: String,
        username: String,
        password: String,
        apiKey: String,
        onSuccess: () -> Unit
    ) -> Unit,
    onSwitchPanel: (panelId: String) -> Unit,
    onDisconnectPanel: (panelId: String) -> Unit,
    onTriggerServerSync: () -> Unit,
    onCreateBackup: () -> Unit,
    onRestoreBackup: (panelId: String, backupId: String) -> Unit,
    onRevokeDevice: (deviceId: String) -> Unit,
    onDeleteCloudData: () -> Unit,
    backendBaseUrl: String = "",
    backendHealth: BackendHealthReport? = null,
    connectivityDiagnostic: CloudConnectivityDiagnostic? = null,
    onVerifyAndSaveBackendUrl: (String) -> Unit = {},
    onClearBackendUrl: () -> Unit = {},
    onRunConnectivityDiagnostic: () -> Unit = {},
    isCloudSyncing: Boolean = false,
    onRefreshStatus: () -> Unit = {},
    panelTestState: PanelTestUiState = PanelTestUiState.Idle,
    onDismissTestResult: () -> Unit = {},
    panelConnectionError: String? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val activePanel = panels.firstOrNull { account?.activePanelId?.isNotBlank() == true && it.panelId == account.activePanelId }
        ?: panels.firstOrNull { it.status == "ACTIVE" || it.status == "AUTH_REQUIRED" }

    var showBackendConfig by remember(isBackendConfigured) { mutableStateOf(!isBackendConfigured) }
    var backendUrlInput by remember(backendBaseUrl) {
        mutableStateOf(backendBaseUrl)
    }
    val initialResolvedStatus = resolveCloudStatuses(
        account = account,
        activePanel = activePanel,
        isSyncing = isCloudSyncing
    )
    var showPanelForm by remember {
        mutableStateOf(
            activePanel == null ||
                activePanel.status == "AUTH_REQUIRED" ||
                initialResolvedStatus.cloudConnectState in setOf("AUTH_REQUIRED", "SESSION_EXPIRED", "NOT_CONNECTED")
        )
    }
    var panelName by remember { mutableStateOf("Rocket Main Panel") }
    var panelUrl by remember { mutableStateOf("https://rocketinternet.ispdigital.cloud") }
    var panelUser by remember { mutableStateOf("") }
    var panelPassword by remember { mutableStateOf("") }
    var panelApiKey by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deleteConfirmText by remember { mutableStateOf("") }

    val resolvedStatus = resolveCloudStatuses(
        account = account,
        activePanel = activePanel,
        isSyncing = isCloudSyncing
    )
    val connectionStatus = resolvedStatus.connectionStatus
    val syncStatus = resolvedStatus.syncStatus
    val syncError = resolvedStatus.syncError
    val lifecycleState = resolvedStatus.cloudConnectState
    val lifecycleLabel = resolvedStatus.cloudConnectStateLabel
    val dataHealth = resolvedStatus.dataHealth
    val sessionState = resolvedStatus.sessionState

    LaunchedEffect(activePanel?.panelId, activePanel?.status, lifecycleState) {
        val requiresCredentials =
            activePanel == null ||
                activePanel.status == "AUTH_REQUIRED" ||
                lifecycleState == "SESSION_EXPIRED" ||
                lifecycleState == "AUTH_REQUIRED" ||
                lifecycleState == "NOT_CONNECTED"
        showPanelForm = requiresCredentials
        if (activePanel != null && (activePanel.status == "AUTH_REQUIRED" || lifecycleState == "SESSION_EXPIRED")) {
            if (activePanel.panelName.isNotBlank()) panelName = activePanel.panelName
            if (activePanel.panelUrl.isNotBlank()) panelUrl = activePanel.panelUrl
            if (activePanel.panelUsername.isNotBlank()) panelUser = activePanel.panelUsername
        }
    }

    val timeFormatter = remember { SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp)
            .testTag("cloud_connect_tab_list")
    ) {
        item {
            Surface(
                color = colorScheme.surface,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cloud_connect_hero")
            ) {
                Row(
                    modifier = Modifier
                        .background(
                            Brush.linearGradient(
                                listOf(DeepNavy, RoyalBlue.copy(alpha = 0.92f), ElectricBlue.copy(alpha = 0.78f))
                            ),
                            RoundedCornerShape(24.dp)
                        )
                        .padding(horizontal = 18.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = PureWhite.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(17.dp),
                        modifier = Modifier.size(58.dp)
                    ) {
                        androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.CloudSync,
                                contentDescription = null,
                                tint = PureWhite,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "SLN CLOUD CONNECT",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = PureWhite
                        )
                        Text(
                            text = "ISP panel • Secure sync • Backup",
                            style = MaterialTheme.typography.bodySmall,
                            color = PureWhite.copy(alpha = 0.86f)
                        )
                        Text(
                            text = activePanel?.panelName?.takeIf { it.isNotBlank() } ?: "No active ISP panel",
                            style = MaterialTheme.typography.labelMedium,
                            color = PureWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        item {
            val statusColor = when (connectionStatus) {
                "CONNECTED" -> StatusSuccess
                "AUTH_REQUIRED" -> StatusWarning
                else -> colorScheme.onSurfaceVariant
            }
            val syncStatusColor = when (syncStatus) {
                "SYNCED" -> StatusSuccess
                "SYNCING" -> RoyalBlue
                "AUTH_REQUIRED" -> StatusWarning
                "FAILED" -> StatusError
                else -> colorScheme.onSurfaceVariant
            }
            Surface(
                color = colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cloud_connect_status_card")
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = when (connectionStatus) {
                                    "CONNECTED" -> Icons.Rounded.CloudDone
                                    "AUTH_REQUIRED" -> Icons.Rounded.WarningAmber
                                    else -> Icons.Rounded.CloudOff
                                },
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.cloud_connect_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = account?.email?.takeIf { it.isNotBlank() }
                                        ?: stringResource(R.string.cloud_connect_bootstrapping),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = onRefreshStatus,
                            enabled = !isBusy && isBackendConfigured,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cloud_connect_refresh_status_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh Cloud Status",
                                tint = RoyalBlue
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    val lifecycleColor = when (lifecycleState) {
                        "CONNECTED" -> StatusSuccess
                        "AUTHENTICATED", "SYNCING" -> RoyalBlue
                        "DEGRADED", "AUTH_REQUIRED", "SESSION_EXPIRED" -> StatusWarning
                        else -> colorScheme.onSurfaceVariant
                    }
                    val healthColor = when (dataHealth) {
                        "HEALTHY" -> StatusSuccess
                        "DEGRADED" -> StatusWarning
                        else -> StatusError
                    }
                    val healthLabel = when (dataHealth) {
                        "HEALTHY" -> "Healthy"
                        "DEGRADED" -> "Degraded"
                        else -> "Unauthenticated"
                    }
                    val sessionBadgeColor = when (sessionState) {
                        "ACTIVE" -> StatusSuccess
                        "EXPIRED", "INVALID" -> StatusWarning
                        else -> colorScheme.onSurfaceVariant
                    }
                    val sessionBadgeLabel = when (sessionState) {
                        "ACTIVE" -> if (activePanel?.hasEncryptedSession == true) "Session: Active (Vault)" else "Session: Active"
                        "EXPIRED" -> "Session: Expired"
                        "INVALID" -> "Session: Auth Failed"
                        else -> "Session: None"
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = statusColor.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = connectionStatus,
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("cloud_connect_connection_status")
                            )
                        }
                        Surface(
                            color = syncStatusColor.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = "Sync: $syncStatus",
                                style = MaterialTheme.typography.labelSmall,
                                color = syncStatusColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("cloud_connect_sync_status")
                            )
                        }
                        Surface(
                            color = lifecycleColor.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = "State: $lifecycleLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = lifecycleColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("cloud_connect_lifecycle_state")
                            )
                        }
                        Surface(
                            color = healthColor.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = "Data Health: $healthLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = healthColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("cloud_connect_data_health")
                            )
                        }
                        Surface(
                            color = sessionBadgeColor.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = sessionBadgeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = sessionBadgeColor,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("cloud_connect_session_state")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    val lastSyncLabel = maxOf(
                        account?.lastSyncAtMs ?: 0L,
                        activePanel?.lastSyncAtMs ?: 0L
                    ).takeIf { it > 0L }?.let {
                        timeFormatter.format(Date(it))
                    } ?: "Never"
                    val lastBackupLabel = account?.lastBackupAtMs?.takeIf { it > 0L }?.let {
                        timeFormatter.format(Date(it))
                    } ?: "Never"
                    Text(
                        text = "Last Cloud Sync: $lastSyncLabel  •  Last Backup: $lastBackupLabel",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = colorScheme.onSurfaceVariant
                    )
                    if (activePanel != null && (activePanel.monitoringFreshness.isNotBlank() || activePanel.totalMonitored > 0 || !activePanel.monitoringComplete || activePanel.isStale)) {
                        Spacer(modifier = Modifier.height(4.dp))
                        val freshnessLabel = activePanel.monitoringFreshness.ifBlank {
                            if (activePanel.isStale || !activePanel.monitoringComplete) "STALE" else "FRESH"
                        }
                        val freshnessColor = if (freshnessLabel == "FRESH" && !activePanel.isStale && activePanel.monitoringComplete) {
                            StatusSuccess
                        } else {
                            StatusWarning
                        }
                        val completenessTag = if (activePanel.monitoringComplete) "Complete" else "Incomplete"
                        Text(
                            text = "Monitoring: $freshnessLabel ($completenessTag)  •  Monitored: ${activePanel.totalMonitored}  •  Unknown: ${activePanel.unknownCount}  •  Unmonitored: ${activePanel.unmonitoredCount}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = freshnessColor,
                            modifier = Modifier.testTag("cloud_connect_monitoring_freshness")
                        )
                    }
                    if (syncError.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = when (lifecycleState) {
                                "SESSION_EXPIRED" -> "Session Expired (Background Sync Paused): $syncError"
                                "AUTH_REQUIRED" -> "Panel Authentication Required: $syncError"
                                else -> "Last Sync Error: $syncError"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (connectionStatus == "AUTH_REQUIRED") StatusWarning else StatusError,
                            modifier = Modifier.testTag("cloud_connect_sync_error")
                        )
                    }
                }
            }
        }

        item {
            Surface(
                color = if (isBackendConfigured) colorScheme.surface else StatusWarning.copy(alpha = 0.09f),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(
                    1.dp,
                    if (isBackendConfigured) StatusSuccess.copy(alpha = 0.4f) else StatusWarning.copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cloud_connect_backend_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = if (isBackendConfigured) Icons.Rounded.Dns else Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = if (isBackendConfigured) StatusSuccess else StatusWarning,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Cloud Backend Activation",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        TextButton(
                            onClick = { showBackendConfig = !showBackendConfig },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(if (showBackendConfig) "Hide" else "Configure")
                        }
                    }

                    Text(
                        text = if (isBackendConfigured) {
                            "Configured URL: $backendBaseUrl"
                        } else {
                            stringResource(R.string.cloud_connect_backend_missing_notice)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = if (isBackendConfigured) JetBrainsMonoFontFamily else MaterialTheme.typography.bodySmall.fontFamily,
                        color = colorScheme.onSurfaceVariant
                    )

                    val diag = connectivityDiagnostic
                    val health = backendHealth
                    if (diag != null || health != null) {
                        val effectiveHealthStatus = diag?.healthStatus?.ifBlank { null }
                            ?: health?.healthStatus.orEmpty()
                        val effectiveSyncLoop = diag?.syncHealthStatus?.ifBlank { null }
                            ?: health?.syncHealthStatus.orEmpty()
                        val effectiveSyncLoopError = diag?.syncLastError?.ifBlank { null }
                            ?: health?.syncLastError.orEmpty()
                        val apiReachable = diag?.healthReachable ?: health?.ok ?: false
                        val syncLoopOk = effectiveSyncLoop == "OK" ||
                            (effectiveSyncLoop.isBlank() && effectiveHealthStatus.equals("ok", ignoreCase = true))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DiagnosticChip(
                                label = if (effectiveHealthStatus.isNotBlank() && effectiveHealthStatus != "ok") {
                                    "API /health (${effectiveHealthStatus})"
                                } else {
                                    "API /health"
                                },
                                ok = apiReachable && (effectiveHealthStatus.isBlank() || effectiveHealthStatus.equals("ok", ignoreCase = true))
                            )
                            DiagnosticChip(
                                label = "AES-256-GCM Vault",
                                ok = diag?.vaultConfigured ?: health?.vaultConfigured ?: false
                            )
                            if (effectiveSyncLoop.isNotBlank()) {
                                DiagnosticChip(
                                    label = "Scheduler: $effectiveSyncLoop",
                                    ok = syncLoopOk
                                )
                            }
                            if (diag != null) {
                                DiagnosticChip(
                                    label = "Cloud Status API",
                                    ok = diag.statusApiReachable
                                )
                                DiagnosticChip(
                                    label = "Admin Auth",
                                    ok = diag.authVerified && diag.adminAuthorized
                                )
                            }
                        }
                        val combinedDiagError = diag?.errorMessage?.takeIf { it.isNotBlank() }
                            ?: effectiveSyncLoopError.takeIf { it.isNotBlank() }
                            ?: when (effectiveSyncLoop) {
                                "NOT_STARTED" -> "Cloud Connect scheduler has not completed an initial cycle yet."
                                "DISABLED" -> "Background sync scheduler is disabled on Cloud Backend (ENABLE_BACKGROUND_SYNC_SCHEDULER=false)."
                                else -> null
                            }
                        if (!combinedDiagError.isNullOrBlank()) {
                            Text(
                                text = combinedDiagError,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (effectiveSyncLoop == "NOT_STARTED") StatusWarning else StatusError,
                                modifier = Modifier.testTag("cloud_connect_backend_diag_note")
                            )
                        }
                    }

                    if (showBackendConfig) {
                        OutlinedTextField(
                            value = backendUrlInput,
                            onValueChange = { backendUrlInput = it },
                            label = { Text("CLOUD_CONNECT_BASE_URL (HTTPS)") },
                            placeholder = { Text(CloudConnectRepository.DEFAULT_FIREBASE_FUNCTIONS_URL) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_connect_backend_url_input")
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { backendUrlInput = CloudConnectRepository.DEFAULT_FIREBASE_FUNCTIONS_URL },
                                enabled = !isBusy,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("cloud_connect_prefill_url_chip")
                            ) {
                                Text("Fill Project Functions URL")
                            }
                            Button(
                                onClick = { onVerifyAndSaveBackendUrl(backendUrlInput) },
                                enabled = !isBusy && backendUrlInput.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = RoyalBlue, contentColor = PureWhite),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("cloud_connect_verify_backend_button")
                            ) {
                                Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Verify & Activate")
                            }
                            if (isBackendConfigured) {
                                OutlinedButton(
                                    onClick = onRunConnectivityDiagnostic,
                                    enabled = !isBusy,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("cloud_connect_test_diagnostic_button")
                                ) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Test Live API")
                                }
                                TextButton(
                                    onClick = {
                                        backendUrlInput = ""
                                        onClearBackendUrl()
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("cloud_connect_clear_backend_button")
                                ) {
                                    Text("Reset", color = StatusError)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (activePanel != null) {
            item {
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Active ISP Panel: ${activePanel.panelName}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${activePanel.panelUrl} • User: ${activePanel.panelUsername}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Panel: ${activePanel.status} • Vault: ${activePanel.credentialStatus} • Subscribers: ${activePanel.subscriberCount} (${activePanel.onlineCount} online)",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = if (activePanel.status == "AUTH_REQUIRED") StatusWarning else colorScheme.primary
                        )
                        if (activePanel.status == "AUTH_REQUIRED" || lifecycleState == "SESSION_EXPIRED") {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (lifecycleState == "SESSION_EXPIRED") {
                                    "ISP Panel session expired or auto-logged out. Scheduled sync is paused to avoid login loops. Sign in again below to establish a fresh session."
                                } else {
                                    "ISP Panel authentication failed or credentials are missing. Enter valid credentials below to update the Cloud Vault."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = StatusWarning
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onTriggerServerSync,
                                enabled = !isBusy && isBackendConfigured,
                                colors = ButtonDefaults.buttonColors(containerColor = RoyalBlue, contentColor = PureWhite),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("cloud_connect_trigger_sync_button")
                            ) {
                                Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Cloud Sync Now")
                            }
                            OutlinedButton(
                                onClick = onCreateBackup,
                                enabled = !isBusy && isBackendConfigured,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("cloud_connect_backup_now_button")
                            ) {
                                Icon(Icons.Rounded.Backup, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Backup Now")
                            }
                            OutlinedButton(
                                onClick = { showPanelForm = !showPanelForm },
                                enabled = !isBusy,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("cloud_connect_toggle_form_button")
                            ) {
                                Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (showPanelForm) "Hide Panel Form" else "Replace / Add Panel")
                            }
                            TextButton(
                                onClick = { onDisconnectPanel(activePanel.panelId) },
                                enabled = !isBusy && isBackendConfigured,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("cloud_connect_disconnect_button")
                            ) {
                                Text("Disconnect", color = StatusError)
                            }
                        }
                    }
                }
            }
        }

        if (showPanelForm) {
            item {
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, RoyalBlue.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Security, contentDescription = null, tint = RoyalBlue, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (activePanel == null) "Connect ISP Panel (Encrypted Vault)" else "Replace / Add ISP Panel",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "Credentials are verified live over HTTPS and encrypted with AES-256-GCM inside the server vault. Old panels remain safely archived.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = panelName,
                            onValueChange = { panelName = it },
                            label = { Text("Panel Display Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("cloud_connect_panel_name_input")
                        )
                        OutlinedTextField(
                            value = panelUrl,
                            onValueChange = { panelUrl = it },
                            label = { Text("ISP Panel HTTPS URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("cloud_connect_panel_url_input")
                        )
                        OutlinedTextField(
                            value = panelUser,
                            onValueChange = { panelUser = it },
                            label = { Text("Panel Admin Username") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("cloud_connect_panel_user_input")
                        )
                        OutlinedTextField(
                            value = panelPassword,
                            onValueChange = { panelPassword = it },
                            label = { Text("Panel Admin Password") },
                            singleLine = true,
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(
                                    onClick = { passwordVisible = !passwordVisible },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (passwordVisible) "Hide password" else "Show password"
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth().testTag("cloud_connect_panel_pass_input")
                        )
                        OutlinedTextField(
                            value = panelApiKey,
                            onValueChange = { panelApiKey = it },
                            label = { Text("API Key (Optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("cloud_connect_panel_apikey_input")
                        )
                        val isTestingPanel = panelTestState is PanelTestUiState.Testing
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = { onTestPanel(panelUrl, panelUser, panelPassword, panelApiKey) },
                                enabled = !isBusy && !isTestingPanel && isBackendConfigured && panelUrl.isNotBlank() && panelUser.isNotBlank() && panelPassword.isNotBlank(),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("cloud_connect_test_panel_button")
                            ) {
                                if (isTestingPanel) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Testing...")
                                } else {
                                    Text("Test")
                                }
                            }
                            Button(
                                onClick = {
                                    onConnectOrReplacePanel(panelName, panelUrl, panelUser, panelPassword, panelApiKey) {
                                        panelPassword = ""
                                        showPanelForm = false
                                    }
                                },
                                enabled = !isBusy && !isTestingPanel && isBackendConfigured && panelUrl.isNotBlank() && panelUser.isNotBlank() && panelPassword.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = RoyalBlue, contentColor = PureWhite),
                                modifier = Modifier
                                    .weight(1.4f)
                                    .heightIn(min = 48.dp)
                                    .testTag("cloud_connect_save_panel_button")
                            ) {
                                Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Verify & Connect")
                            }
                        }

                        when (panelTestState) {
                            is PanelTestUiState.Idle -> Unit
                            is PanelTestUiState.Testing -> {
                                Surface(
                                    color = RoyalBlue.copy(alpha = 0.08f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, RoyalBlue.copy(alpha = 0.35f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cloud_connect_test_result_card")
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(12.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                strokeWidth = 2.5.dp,
                                                color = RoyalBlue,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = "Testing ISP Panel Authentication...",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = RoyalBlue,
                                                modifier = Modifier.testTag("cloud_connect_test_result_status")
                                            )
                                        }
                                        LinearProgressIndicator(
                                            modifier = Modifier.fillMaxWidth(),
                                            color = RoyalBlue
                                        )
                                        Text(
                                            text = "Checking login form fields, CSRF verification token, session cookies, and dashboard access on ${panelTestState.panelUrl}...",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colorScheme.onSurfaceVariant,
                                            modifier = Modifier.testTag("cloud_connect_test_result_message")
                                        )
                                    }
                                }
                            }
                            is PanelTestUiState.Result -> {
                                val outcome = panelTestState.outcome
                                val outcomeColor = when {
                                    outcome.authenticated -> StatusSuccess
                                    outcome.code == "CONNECTION_TIMEOUT" || outcome.code == "DASHBOARD_ACCESS_FAILED" -> StatusWarning
                                    else -> StatusError
                                }
                                Surface(
                                    color = outcomeColor.copy(alpha = 0.09f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, outcomeColor.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cloud_connect_test_result_card")
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(12.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(
                                                    imageVector = if (outcome.authenticated) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                                    contentDescription = outcome.statusLabel,
                                                    tint = outcomeColor,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Text(
                                                    text = outcome.statusLabel,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = outcomeColor,
                                                    modifier = Modifier.testTag("cloud_connect_test_result_status")
                                                )
                                            }
                                            IconButton(
                                                onClick = onDismissTestResult,
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .testTag("cloud_connect_test_result_dismiss")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "Dismiss test result",
                                                    tint = colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        if (!outcome.authenticated && outcome.failedStep.isNotBlank()) {
                                            Text(
                                                text = "Code: ${outcome.code}  •  Step: ${outcome.failedStep}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                color = outcomeColor
                                            )
                                        }
                                        Text(
                                            text = outcome.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colorScheme.onSurface,
                                            modifier = Modifier.testTag("cloud_connect_test_result_message")
                                        )
                                        if (outcome.authenticated) {
                                            Text(
                                                text = "Clients Found: ${outcome.clientCount}  •  Online: ${outcome.onlineCount}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                color = StatusSuccess,
                                                modifier = Modifier.testTag("cloud_connect_test_result_counts")
                                            )
                                            Text(
                                                text = "Test succeeded only — Cloud Connect status remains $connectionStatus until you tap 'Verify & Connect' to save encrypted credentials in Vault.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (!panelConnectionError.isNullOrBlank()) {
                            Surface(
                                color = StatusError.copy(alpha = 0.09f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, StatusError.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cloud_connect_connection_error")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ErrorOutline,
                                        contentDescription = "Connection Error",
                                        tint = StatusError,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = panelConnectionError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StatusError,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (panels.size > 1 || (panels.isNotEmpty() && activePanel == null)) {
            item {
                Text(
                    text = "Configured & Archived Panels (${panels.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            items(panels, key = { "pnl_${it.panelId}" }) { panel ->
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${panel.panelName} (${panel.status})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${panel.panelUrl} • ${panel.subscriberCount} subs",
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (panel.status != "ACTIVE") {
                            OutlinedButton(
                                onClick = { onSwitchPanel(panel.panelId) },
                                enabled = !isBusy && isBackendConfigured,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("cloud_connect_switch_${panel.panelId}")
                            ) {
                                Text("Switch")
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Devices, contentDescription = null, tint = RoyalBlue, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Active Linked Devices (${devices.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        items(devices, key = { "dev_${it.deviceId}" }) { dev ->
            val isSelf = dev.deviceId == currentDeviceId
            Surface(
                color = colorScheme.surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, if (dev.revoked) StatusError.copy(alpha = 0.4f) else colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.padding(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = dev.deviceName + if (isSelf) " (This Device)" else "",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${dev.appId} v${dev.appVersionName} • ${if (dev.revoked) "REVOKED" else "AUTHORIZED"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (dev.revoked) StatusError else colorScheme.onSurfaceVariant
                        )
                    }
                    if (!dev.revoked) {
                        TextButton(
                            onClick = { onRevokeDevice(dev.deviceId) },
                            enabled = !isBusy,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("cloud_connect_revoke_${dev.deviceId}")
                        ) {
                            Text("Revoke", color = StatusError)
                        }
                    }
                }
            }
        }

        if (backups.isNotEmpty()) {
            item {
                Text(
                    text = "Cloud Backups (${backups.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            items(backups.take(8), key = { "bk_${it.backupId}" }) { bk ->
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bk.summary.ifBlank { bk.backupType },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = timeFormatter.format(Date(bk.createdAtMs.coerceAtLeast(0L))),
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = { onRestoreBackup(bk.panelId, bk.backupId) },
                            enabled = !isBusy && isBackendConfigured,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("cloud_connect_restore_${bk.backupId}")
                        ) {
                            Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Restore")
                        }
                    }
                }
            }
        }

        if (syncLogs.isNotEmpty()) {
            item {
                Text(
                    text = "Recent Cloud Sync Logs",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            items(syncLogs.take(10), key = { "log_${it.logId}" }) { entry ->
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${entry.eventType} (${entry.status})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (entry.status == "ERROR") StatusError else StatusSuccess
                            )
                            Text(
                                text = timeFormatter.format(Date(entry.timestampMs.coerceAtLeast(0L))),
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = entry.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            OutlinedButton(
                onClick = { showDeleteConfirm = true },
                enabled = !isBusy,
                border = BorderStroke(1.dp, StatusError.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("cloud_connect_delete_data_button")
            ) {
                Icon(Icons.Rounded.DeleteForever, contentDescription = null, tint = StatusError)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.cloud_connect_delete_data_button),
                    color = StatusError,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Cloud Connect Data?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "This permanently deletes your encrypted ISP panel vault, device authorizations, sync logs, and backup snapshots for this Google account. Type DELETE to confirm."
                    )
                    OutlinedTextField(
                        value = deleteConfirmText,
                        onValueChange = { deleteConfirmText = it },
                        singleLine = true,
                        label = { Text("Type DELETE") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_connect_delete_confirm_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        deleteConfirmText = ""
                        onDeleteCloudData()
                    },
                    enabled = deleteConfirmText.trim().equals("DELETE", ignoreCase = true),
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = PureWhite),
                    modifier = Modifier.testTag("cloud_connect_delete_confirm_button")
                ) {
                    Text("Delete Permanently")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        deleteConfirmText = ""
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun DiagnosticChip(
    label: String,
    ok: Boolean
) {
    val tint = if (ok) StatusSuccess else StatusError
    Surface(
        color = tint.copy(alpha = 0.14f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f))
    ) {
        Text(
            text = "${if (ok) "OK" else "FAIL"}: $label",
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
