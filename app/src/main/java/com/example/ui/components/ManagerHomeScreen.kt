package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PeopleAlt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.CloudPanelSyncStatus
import com.example.ui.MainUiState
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun ManagerHomeScreen(
    state: MainUiState,
    appVersionName: String,
    onOpenCloud: () -> Unit,
    onOpenPppoe: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenMore: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val syncColor = when (state.cloudSyncStatus) {
        CloudPanelSyncStatus.SYNCED -> StatusSuccess
        CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED -> StatusWarning
        CloudPanelSyncStatus.OFFLINE, CloudPanelSyncStatus.ERROR -> StatusError
        CloudPanelSyncStatus.SYNCING -> RoyalBlue
        CloudPanelSyncStatus.IDLE -> colors.onSurfaceVariant
    }
    val syncLabel = when (state.cloudSyncStatus) {
        CloudPanelSyncStatus.SYNCED -> "Synced"
        CloudPanelSyncStatus.SYNCING -> "Syncing"
        CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED -> "Authentication required"
        CloudPanelSyncStatus.OFFLINE -> "Offline"
        CloudPanelSyncStatus.ERROR -> "Sync error"
        CloudPanelSyncStatus.IDLE -> "Not synced yet"
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().background(colors.background),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Surface(color = colors.primaryContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.size(48.dp)) {
                    androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Router, contentDescription = "SLN ISP Manager", tint = colors.primary, modifier = Modifier.size(27.dp))
                    }
                }
                Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("SLN ISP Manager", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.onBackground)
                    Text("SL Network • Operations", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
                Surface(color = colors.surfaceVariant, shape = CircleShape, modifier = Modifier.clickable(onClick = onOpenMore).size(42.dp)) {
                    androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Notifications, contentDescription = "Inbox and notifications", tint = colors.onSurface)
                    }
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = colors.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenCloud)
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = syncColor.copy(alpha = .14f), shape = RoundedCornerShape(13.dp), modifier = Modifier.size(44.dp)) {
                            androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Cloud, contentDescription = null, tint = syncColor)
                            }
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text("Cloud Connect", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(syncLabel, style = MaterialTheme.typography.bodyMedium, color = syncColor)
                        }
                        Icon(Icons.Rounded.Refresh, contentDescription = "Open Cloud Connect", tint = colors.primary)
                    }
                    Text(
                        text = when {
                            state.cloudSyncStatus == CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED -> "ISP panel authentication is required before panel data can be refreshed."
                            state.cloudSyncStatus == CloudPanelSyncStatus.OFFLINE -> "Device network is offline. Cloud status is not currently reachable."
                            state.cloudSyncStatus == CloudPanelSyncStatus.ERROR -> state.cloudSyncError ?: "The latest sync reported an error."
                            state.lastSyncedAtMillis != null -> "Last successful sync: " + java.text.SimpleDateFormat("dd MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(state.lastSyncedAtMillis))
                            else -> "No successful sync timestamp is available yet."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenCloud, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Cloud, contentDescription = null, modifier = Modifier.size(17.dp))
                            Text(" Open Cloud")
                        }
                        OutlinedButton(onClick = onRefresh) {
                            Icon(Icons.Rounded.Sync, contentDescription = "Refresh")
                        }
                    }
                }
            }
        }
        item {
            Text("Operations overview", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricCard("Pending payments", state.pendingTxnCount.toString(), Icons.Rounded.PeopleAlt, StatusWarning, Modifier.weight(1f))
                MetricCard("Unread support", state.unreadChatCount.toString(), Icons.Rounded.SupportAgent, CyanAccent, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                MetricCard("Screen shares", state.activeScreenShareCount.toString(), Icons.Rounded.Language, RoyalBlue, Modifier.weight(1f))
                MetricCard("Network", if (state.isOnline) state.networkTransportLabel else "Offline", Icons.Rounded.Router, if (state.isOnline) StatusSuccess else StatusError, Modifier.weight(1f))
            }
        }
        item {
            Text("Quick access", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                QuickAction("PPPoE subscribers", "Subscriber dashboard and monitoring", Icons.Rounded.PeopleAlt, onOpenPppoe)
                QuickAction("ISP panel browser", "Open the integrated panel browser", Icons.Rounded.Language, onOpenBrowser)
                QuickAction("Inbox & administration", "Payments, notices, support and updates", Icons.Rounded.Notifications, onOpenMore)
            }
        }
        item {
            Text("SLN ISP Manager • $appVersionName", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, accent: Color, modifier: Modifier = Modifier) {
    Card(modifier = modifier, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, tint = accent)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QuickAction(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.size(42.dp)) {
                androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
