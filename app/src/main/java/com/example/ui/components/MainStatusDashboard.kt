package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.CloudPanelSyncStatus
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LightTextSecondary
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RocketCyan
import com.example.ui.theme.RocketNavyDeep
import com.example.ui.theme.RocketNavySurface
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MainStatusDashboard(
    isOnline: Boolean,
    networkTransportLabel: String,
    cloudSyncStatus: CloudPanelSyncStatus,
    autoSyncedCount: Int,
    pendingTxnCount: Int,
    lastSyncedAtMillis: Long?,
    isWebLoading: Boolean,
    onCheckNetwork: () -> Unit,
    onCloudStatusClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val networkIcon: ImageVector = when {
        !isOnline -> Icons.Rounded.WifiOff
        networkTransportLabel.equals("Wi-Fi", ignoreCase = true) -> Icons.Rounded.Wifi
        networkTransportLabel.equals("Mobile Data", ignoreCase = true) -> Icons.Rounded.SignalCellularAlt
        networkTransportLabel.equals("VPN", ignoreCase = true) -> Icons.Rounded.VpnLock
        else -> Icons.Rounded.Language
    }
    val networkAccent = if (isOnline) StatusSuccess else StatusError
    val networkSubtitle = if (isOnline) {
        "$networkTransportLabel • ${stringResource(R.string.status_online)}"
    } else {
        stringResource(R.string.status_dashboard_sync_offline)
    }

    val effectiveSyncStatus = when {
        !isOnline -> CloudPanelSyncStatus.OFFLINE
        isWebLoading && cloudSyncStatus == CloudPanelSyncStatus.IDLE -> CloudPanelSyncStatus.SYNCING
        else -> cloudSyncStatus
    }

    val syncRotation = if (effectiveSyncStatus == CloudPanelSyncStatus.SYNCING) {
        val transition = rememberInfiniteTransition(label = "cloud_sync_spin")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1100, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "cloud_sync_angle"
        )
        angle
    } else {
        0f
    }

    val syncAccent: Color
    val syncIcon: ImageVector
    val syncTitle: String
    when (effectiveSyncStatus) {
        CloudPanelSyncStatus.SYNCING -> {
            syncAccent = RocketCyan
            syncIcon = Icons.Rounded.Sync
            syncTitle = stringResource(R.string.status_dashboard_sync_syncing)
        }
        CloudPanelSyncStatus.SYNCED -> {
            syncAccent = StatusSuccess
            syncIcon = Icons.Rounded.CloudDone
            syncTitle = stringResource(R.string.status_dashboard_sync_synced)
        }
        CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED -> {
            syncAccent = StatusWarning
            syncIcon = Icons.Rounded.AdminPanelSettings
            syncTitle = stringResource(R.string.status_dashboard_sync_auth_required)
        }
        CloudPanelSyncStatus.OFFLINE -> {
            syncAccent = StatusError
            syncIcon = Icons.Rounded.CloudOff
            syncTitle = stringResource(R.string.status_dashboard_sync_offline)
        }
        CloudPanelSyncStatus.ERROR -> {
            syncAccent = StatusError
            syncIcon = Icons.Rounded.SyncProblem
            syncTitle = stringResource(R.string.status_dashboard_sync_error)
        }
        CloudPanelSyncStatus.IDLE -> {
            syncAccent = RocketCyan
            syncIcon = Icons.Rounded.CloudQueue
            syncTitle = stringResource(R.string.status_dashboard_sync_ready)
        }
    }

    val formattedTime = remember(lastSyncedAtMillis) {
        lastSyncedAtMillis?.let {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it))
        }
    }

    val syncSubtitle = buildString {
        append(syncTitle)
        if (pendingTxnCount > 0) {
            append(" • $pendingTxnCount TxnID")
        } else if (autoSyncedCount > 0) {
            append(" • $autoSyncedCount users")
        }
        if (formattedTime != null && effectiveSyncStatus == CloudPanelSyncStatus.SYNCED) {
            append(" • $formattedTime")
        }
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .background(RocketNavyDeep)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("main_status_dashboard")
    ) {
        StatusIndicatorTile(
            label = stringResource(R.string.status_dashboard_network_label),
            value = networkSubtitle,
            icon = networkIcon,
            iconContentDescription = stringResource(R.string.cd_status_network_indicator),
            accentColor = networkAccent,
            iconRotation = 0f,
            iconTestTag = "status_dashboard_network_icon",
            cardTestTag = "status_dashboard_network_card",
            onClick = onCheckNetwork,
            modifier = Modifier.weight(0.92f)
        )

        StatusIndicatorTile(
            label = stringResource(R.string.status_dashboard_cloud_label),
            value = syncSubtitle,
            icon = syncIcon,
            iconContentDescription = stringResource(R.string.cd_status_cloud_sync_indicator),
            accentColor = syncAccent,
            iconRotation = syncRotation,
            iconTestTag = "status_dashboard_cloud_icon",
            cardTestTag = "status_dashboard_cloud_card",
            onClick = onCloudStatusClick,
            modifier = Modifier.weight(1.25f)
        )
    }
}

@Composable
private fun StatusIndicatorTile(
    label: String,
    value: String,
    icon: ImageVector,
    iconContentDescription: String,
    accentColor: Color,
    iconRotation: Float,
    iconTestTag: String,
    cardTestTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = RocketNavySurface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, accentColor.copy(alpha = 0.42f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(cardTestTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Surface(
                color = accentColor.copy(alpha = 0.16f),
                shape = CircleShape,
                modifier = Modifier.size(30.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = iconContentDescription,
                        tint = accentColor,
                        modifier = Modifier
                            .size(17.dp)
                            .rotate(iconRotation)
                            .testTag(iconTestTag)
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = LightTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = value,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelMedium,
                    color = PureWhite,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
