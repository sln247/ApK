package com.example.admin.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.admin.PppoeAccountFilter
import com.example.admin.PppoeDashboardViewModel
import com.example.customer.ConnectionStatus
import com.example.customer.ScreenShareSession
import com.example.customer.SyncedSubscriber
import com.example.ui.components.ProvideSafeTextToolbar
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

internal fun formatConnectionDate(raw: String): String {
    val value = raw.trim()
    if (value.isBlank()) return value
    val patterns = listOf("d MMMM yyyy", "dd MMMM yyyy", "d MMM yyyy", "dd MMM yyyy", "yyyy-MM-dd", "yyyy-MM-dd HH:mm:ss", "dd/MM/yyyy", "d/M/yyyy", "dd-MM-yyyy", "d-M-yyyy")
    for (pattern in patterns) {
        val parsed = runCatching {
            java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply { isLenient = false }.parse(value)
        }.getOrNull()
        if (parsed != null) return java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.US).format(parsed)
    }
    return value
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PppoeUserAccountCard(
    subscriber: SyncedSubscriber,
    selectedFilter: PppoeAccountFilter,
    unreadChatCount: Int,
    screenSession: ScreenShareSession?,
    defaultPassword: String,
    usesDefaultPassword: Boolean,
    isPasswordVisible: Boolean,
    isBusy: Boolean,
    onTogglePasswordVisibility: () -> Unit,
    onCopyUsername: () -> Unit,
    onCopyLiveIp: (String) -> Unit,
    onCopyCredentials: () -> Unit,
    onMarkPaid: () -> Unit,
    onToggleSuspend: () -> Unit,
    onCallSubscriber: () -> Unit,
    onShareSubscriber: () -> Unit,
    onEditSubscriber: () -> Unit,
    onUnlinkCustomer: () -> Unit,
    onOpenChat: () -> Unit,
    onScreenShareAction: () -> Unit,
    onOpenPanelPage: () -> Unit,
    onOpenRouter: (String) -> Unit,
    onOpenDetails: () -> Unit
) {
    val status = ConnectionStatus.fromRaw(subscriber.connectionStatus)
    val isSuspended = status == ConnectionStatus.SUSPENDED
    val isExpired = remember(subscriber.connectionStatus, subscriber.billingCycle, subscriber.rawPanelStatus) {
        PppoeDashboardViewModel.isSubscriberExpired(subscriber)
    }
    val monitoringState = remember(
        subscriber.hasMonitoringSnapshot,
        subscriber.monitoringStatus,
        subscriber.monitoringUpdatedAtMs
    ) { PppoeDashboardViewModel.resolveCardMonitoringState(subscriber) }
    val statusColor = when (monitoringState) {
        PppoeDashboardViewModel.CardMonitoringState.ONLINE -> StatusSuccess
        PppoeDashboardViewModel.CardMonitoringState.OFFLINE -> StatusError
        PppoeDashboardViewModel.CardMonitoringState.STALE -> StatusWarning
        PppoeDashboardViewModel.CardMonitoringState.UNKNOWN,
        PppoeDashboardViewModel.CardMonitoringState.UNMONITORED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val displayedIp = subscriber.liveIp.ifBlank { subscriber.ipAddress }
    val canOpenRouterRemote = selectedFilter == PppoeAccountFilter.ACTIVE &&
        monitoringState == PppoeDashboardViewModel.CardMonitoringState.ONLINE &&
        displayedIp.isNotBlank()

    var detailsExpanded by remember(subscriber.subscriberKey, selectedFilter) { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        shadowElevation = 3.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
            .testTag("dashboard_user_card_${subscriber.subscriberKey}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = statusColor.copy(alpha = 0.14f),
                        shape = CircleShape,
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = subscriber.customerName.ifBlank { subscriber.subscriberId },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onCopyUsername() }
                        ) {
                            Text(
                                text = subscriber.subscriberId,
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        if (subscriber.linkedUserId.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Surface(
                                color = StatusSuccess.copy(alpha = 0.14f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .border(1.dp, StatusSuccess.copy(alpha = 0.55f), CircleShape)
                                    .testTag("dashboard_card_subscribed_badge_${subscriber.subscriberKey}")
                            ) {
                                Text(
                                    text = "Subscribed",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StatusSuccess,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.widthIn(max = 220.dp)
                ) {

                    // 1. Account Status badge
                    val accountBadgeColor = when {
                        isExpired || status == ConnectionStatus.EXPIRED -> StatusWarning
                        isSuspended || status == ConnectionStatus.SUSPENDED -> StatusError
                        status == ConnectionStatus.DUE || subscriber.dueAmountBdt > 0L -> CyanAccent
                        status == ConnectionStatus.ACTIVE -> StatusSuccess
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val accountBadgeText = when {
                        isExpired || status == ConnectionStatus.EXPIRED -> stringResource(R.string.dashboard_status_expired)
                        isSuspended || status == ConnectionStatus.SUSPENDED -> "Suspended"
                        status == ConnectionStatus.DUE || subscriber.dueAmountBdt > 0L -> "Due ৳${subscriber.dueAmountBdt}"
                        status == ConnectionStatus.ACTIVE -> "Active"
                        else -> "Unknown"
                    }
                    Surface(
                        color = accountBadgeColor.copy(alpha = 0.15f),
                        shape = CircleShape,
                        modifier = Modifier
                            .border(1.dp, accountBadgeColor.copy(alpha = 0.65f), CircleShape)
                            .testTag("dashboard_card_account_badge_${subscriber.subscriberKey}")
                    ) {
                        Text(
                            text = accountBadgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = accountBadgeColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }

                    // 2. Remaining Days (R.Days) badge if available
                    val rDaysText = subscriber.remainingDaysText.ifBlank {
                        if (subscriber.remainingDaysCount != null) "${subscriber.remainingDaysCount}d" else ""
                    }
                    if (rDaysText.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = CircleShape,
                            modifier = Modifier
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                .testTag("dashboard_card_rdays_badge_${subscriber.subscriberKey}")
                        ) {
                            Text(
                                text = rDaysText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // 3. Monitoring Status badge
                    Surface(
                        color = statusColor.copy(alpha = 0.14f),
                        shape = CircleShape,
                        modifier = Modifier
                            .border(1.dp, statusColor.copy(alpha = 0.55f), CircleShape)
                            .testTag("dashboard_card_monitoring_badge_${subscriber.subscriberKey}")
                    ) {
                        Text(
                            text = when (monitoringState) {
                                PppoeDashboardViewModel.CardMonitoringState.ONLINE -> "Online"
                                PppoeDashboardViewModel.CardMonitoringState.OFFLINE -> "Offline"
                                PppoeDashboardViewModel.CardMonitoringState.STALE -> "Stale"
                                PppoeDashboardViewModel.CardMonitoringState.UNKNOWN -> "Unknown"
                                PppoeDashboardViewModel.CardMonitoringState.UNMONITORED -> "Unmonitored"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            if (displayedIp.isNotBlank()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "IP: $displayedIp",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = JetBrainsMonoFontFamily,
                        modifier = Modifier.weight(1f)
                    )
                    if (canOpenRouterRemote) {
                        IconButton(
                            onClick = { onOpenRouter(displayedIp) },
                            modifier = Modifier.size(48.dp).testTag("dashboard_router_remote_${subscriber.subscriberKey}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Router,
                                contentDescription = "Open router at ${displayedIp}:8080",
                                tint = RoyalBlue,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onOpenDetails() }
                    .testTag("dashboard_details_toggle_${subscriber.subscriberKey}")
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = "View full customer details",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (detailsExpanded) {
                val monitoringState = PppoeDashboardViewModel.resolveCardMonitoringState(subscriber)
                val monitoringAccent = when (monitoringState) {
                    PppoeDashboardViewModel.CardMonitoringState.ONLINE -> StatusSuccess
                    PppoeDashboardViewModel.CardMonitoringState.OFFLINE -> StatusError
                    PppoeDashboardViewModel.CardMonitoringState.STALE -> StatusWarning
                    PppoeDashboardViewModel.CardMonitoringState.UNKNOWN,
                    PppoeDashboardViewModel.CardMonitoringState.UNMONITORED -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                        .testTag("dashboard_card_connection_details_${subscriber.subscriberKey}")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "IP Address: ",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = displayedIp.ifBlank { "Not available" },
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = RoyalBlue,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .clip(RoundedCornerShape(5.dp))
                                        .clickable(enabled = displayedIp.isNotBlank()) { onCopyLiveIp(displayedIp) }
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Connection Date: ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(subscriber.connectionDate.takeIf { it.isNotBlank() }?.let(::formatConnectionDate) ?: "Not available in panel", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Zone: ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(subscriber.zoneArea.ifBlank { "Not available" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                        }
                        Row(verticalAlignment = Alignment.Top) {
                            Text("Address: ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(subscriber.address.ifBlank { "Not available in panel" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            val isPasswordUnset = !usesDefaultPassword && subscriber.claimToken.isBlank()
                            Icon(
                                imageVector = Icons.Rounded.Key,
                                contentDescription = null,
                                tint = when {
                                    usesDefaultPassword -> RoyalBlue
                                    isPasswordUnset -> MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> StatusSuccess
                                },
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = when {
                                        usesDefaultPassword -> stringResource(R.string.dashboard_card_default_pass_label)
                                        isPasswordUnset -> "Portal Password"
                                        else -> stringResource(R.string.dashboard_card_custom_pass_label)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                AnimatedVisibility(visible = usesDefaultPassword) {
                                    Text(
                                        text = if (isPasswordVisible) defaultPassword else "•".repeat(defaultPassword.length.coerceAtLeast(4)),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = RoyalBlue,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.testTag("dashboard_card_password_${subscriber.subscriberKey}")
                                    )
                                }
                                if (!usesDefaultPassword) {
                                    Text(
                                        text = if (isPasswordUnset) {
                                            "Not set — admin setup required"
                                        } else {
                                            stringResource(R.string.dashboard_card_custom_pass_value)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isPasswordUnset) MaterialTheme.colorScheme.onSurfaceVariant else StatusSuccess,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
    
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (usesDefaultPassword) {
                                IconButton(
                                    onClick = onTogglePasswordVisibility,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("dashboard_card_toggle_pass_${subscriber.subscriberKey}")
                                ) {
                                    Icon(
                                        imageVector = if (isPasswordVisible) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = stringResource(
                                            if (isPasswordVisible) R.string.cd_hide_password else R.string.cd_show_password
                                        ),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = onCopyCredentials,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("dashboard_card_copy_${subscriber.subscriberKey}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = stringResource(R.string.cd_copy_credentials),
                                    tint = RoyalBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
    
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (subscriber.dueAmountBdt > 0L) {
                        DashboardCardActionChip(
                            label = stringResource(R.string.dashboard_action_mark_paid),
                            icon = Icons.Rounded.CheckCircle,
                            accentColor = StatusSuccess,
                            enabled = !isBusy,
                            onClick = onMarkPaid,
                            testTag = "dashboard_mark_paid_${subscriber.subscriberKey}"
                        )
                    }
    
                    DashboardCardActionChip(
                        label = if (isSuspended) {
                            stringResource(R.string.dashboard_action_activate)
                        } else {
                            stringResource(R.string.dashboard_action_suspend)
                        },
                        icon = if (isSuspended) {
                            Icons.Rounded.PlayCircle
                        } else {
                            Icons.Rounded.PauseCircle
                        },
                        accentColor = if (isSuspended) StatusSuccess else StatusError,
                        enabled = !isBusy,
                        onClick = onToggleSuspend,
                        testTag = "dashboard_toggle_status_${subscriber.subscriberKey}"
                    )
    
                    DashboardCardActionChip(
                        label = if (unreadChatCount > 0) "Live Chat ($unreadChatCount)" else "Live Chat",
                        icon = Icons.AutoMirrored.Rounded.Chat,
                        accentColor = if (unreadChatCount > 0) StatusWarning else RoyalBlue,
                        enabled = true,
                        onClick = onOpenChat,
                        testTag = "dashboard_chat_${subscriber.subscriberKey}"
                    )
    
                    val isSharing = screenSession?.status == "SHARING"
                    val isRequested = screenSession?.status == "REQUESTED"
                    DashboardCardActionChip(
                        label = when {
                            isSharing -> "View Live Screen"
                            isRequested -> "Screen Requested"
                            else -> "Screen Share"
                        },
                        icon = if (isSharing) Icons.Rounded.CastConnected else Icons.Rounded.ScreenShare,
                        accentColor = when {
                            isSharing -> StatusSuccess
                            isRequested -> StatusWarning
                            else -> RoyalBlue
                        },
                        enabled = true,
                        onClick = onScreenShareAction,
                        testTag = "dashboard_screen_share_${subscriber.subscriberKey}"
                    )
    
                    DashboardCardActionChip(
                        label = "Open Panel",
                        icon = Icons.Rounded.Language,
                        accentColor = RoyalBlue,
                        enabled = true,
                        onClick = onOpenPanelPage,
                        testTag = "dashboard_open_panel_${subscriber.subscriberKey}"
                    )
    
                    if (subscriber.phoneNumber.isNotBlank()) {
                        DashboardCardActionChip(
                            label = stringResource(R.string.dashboard_action_call),
                            icon = Icons.Rounded.Phone,
                            accentColor = RoyalBlue,
                            enabled = true,
                            onClick = onCallSubscriber,
                            testTag = "dashboard_call_${subscriber.subscriberKey}"
                        )
                    }
    
                    DashboardCardActionChip(
                        label = stringResource(R.string.dashboard_action_share),
                        icon = Icons.Rounded.Share,
                        accentColor = RoyalBlue,
                        enabled = true,
                        onClick = onShareSubscriber,
                        testTag = "dashboard_share_${subscriber.subscriberKey}"
                    )
    
                    DashboardCardActionChip(
                        label = stringResource(R.string.dashboard_action_edit),
                        icon = Icons.Rounded.Edit,
                        accentColor = MaterialTheme.colorScheme.onSurface,
                        enabled = !isBusy,
                        onClick = onEditSubscriber,
                        testTag = "dashboard_edit_${subscriber.subscriberKey}"
                    )
    
                    if (subscriber.linkedUserId.isNotBlank()) {
                        DashboardCardActionChip(
                            label = stringResource(R.string.dashboard_action_reset_link),
                            icon = Icons.Rounded.LinkOff,
                            accentColor = StatusWarning,
                            enabled = !isBusy,
                            onClick = onUnlinkCustomer,
                            testTag = "dashboard_reset_link_${subscriber.subscriberKey}"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardCardActionChip(
    label: String,
    icon: ImageVector,
    accentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        color = accentColor.copy(alpha = 0.11f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, accentColor.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditDashboardSubscriberDialog(
    existing: SyncedSubscriber?,
    defaultPassword: String,
    isBusy: Boolean,
    onSave: (
        subscriberId: String,
        pppoePassword: String,
        customerName: String,
        phoneNumber: String,
        packageName: String,
        monthlyFeeText: String,
        dueAmountText: String,
        billingCycle: String,
        connectionStatus: ConnectionStatus
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val isEditMode = existing != null
    var subscriberId by remember(existing) { mutableStateOf(existing?.subscriberId.orEmpty()) }
    var pppoePassword by remember(existing) { mutableStateOf(defaultPassword) }
    var passwordVisible by remember { mutableStateOf(false) }
    var customerName by remember(existing) { mutableStateOf(existing?.customerName.orEmpty()) }
    var phoneNumber by remember(existing) { mutableStateOf(existing?.phoneNumber.orEmpty()) }
    var packageName by remember(existing) {
        mutableStateOf(existing?.packageName?.ifBlank { "Rocket Fiber 50 Mbps" } ?: "Rocket Fiber 50 Mbps")
    }
    var monthlyFeeText by remember(existing) {
        mutableStateOf(existing?.monthlyFeeBdt?.toString() ?: "1000")
    }
    var dueAmountText by remember(existing) {
        mutableStateOf(existing?.dueAmountBdt?.toString() ?: "0")
    }
    var billingCycle by remember(existing) {
        mutableStateOf(existing?.billingCycle?.ifBlank { "Monthly • Due 10th" } ?: "Monthly • Due 10th")
    }
    var connectionStatus by remember(existing) {
        mutableStateOf(ConnectionStatus.fromRaw(existing?.connectionStatus))
    }

    val focusManager = LocalFocusManager.current
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.background,
        unfocusedContainerColor = MaterialTheme.colorScheme.background,
        focusedBorderColor = RoyalBlue,
        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
        focusedLabelColor = RoyalBlue,
        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        cursorColor = RoyalBlue
    )

    AlertDialog(
        onDismissRequest = {
            if (!isBusy) {
                focusManager.clearFocus(force = true)
                onDismiss()
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = if (isEditMode) {
                    stringResource(R.string.dashboard_dialog_edit_title)
                } else {
                    stringResource(R.string.dashboard_dialog_add_title)
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            ProvideSafeTextToolbar {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    OutlinedTextField(
                        value = subscriberId,
                        onValueChange = { if (!isEditMode) subscriberId = it },
                        readOnly = isEditMode,
                        label = { Text(stringResource(R.string.label_id_ip_pppoe)) },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_id_input")
                    )

                    OutlinedTextField(
                        value = pppoePassword,
                        onValueChange = { pppoePassword = it },
                        label = { Text("Portal Password (Default $defaultPassword) *") },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(
                                onClick = { passwordVisible = !passwordVisible },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = stringResource(
                                        if (passwordVisible) R.string.cd_hide_password else R.string.cd_show_password
                                    ),
                                    tint = RoyalBlue
                                )
                            }
                        },
                        colors = fieldColors,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_password_input")
                    )

                    FilterChip(
                        selected = pppoePassword == defaultPassword,
                        onClick = { pppoePassword = defaultPassword },
                        label = { Text("Use Default Password ($defaultPassword)") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = RoyalBlue,
                            selectedLabelColor = PureWhite
                        )
                    )

                    OutlinedTextField(
                        value = customerName,
                        onValueChange = { customerName = it },
                        label = { Text("Customer Name *") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_name_input")
                    )

                    OutlinedTextField(
                        value = phoneNumber,
                        onValueChange = { phoneNumber = it },
                        label = { Text("Phone Number") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        colors = fieldColors,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_phone_input")
                    )

                    OutlinedTextField(
                        value = packageName,
                        onValueChange = { packageName = it },
                        label = { Text("Package Name *") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_package_input")
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = monthlyFeeText,
                            onValueChange = { monthlyFeeText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Monthly (৳)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = fieldColors,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dashboard_dialog_fee_input")
                        )
                        OutlinedTextField(
                            value = dueAmountText,
                            onValueChange = { dueAmountText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Due (৳)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = fieldColors,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dashboard_dialog_due_input")
                        )
                    }

                    OutlinedTextField(
                        value = billingCycle,
                        onValueChange = { billingCycle = it },
                        label = { Text("Billing Cycle / Expiry") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_cycle_input")
                    )

                    Text(
                        text = "Connection Status",
                        style = MaterialTheme.typography.labelMedium,
                        color = RoyalBlue
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val isMarkedExpired = PppoeDashboardViewModel.isSubscriberExpired(
                            (existing ?: SyncedSubscriber()).copy(
                                connectionStatus = connectionStatus.name,
                                billingCycle = billingCycle
                            )
                        )

                        ConnectionStatus.entries.forEach { item ->
                            val chipSelected = connectionStatus == item && !(item == ConnectionStatus.SUSPENDED && isMarkedExpired)
                            FilterChip(
                                selected = chipSelected,
                                onClick = {
                                    connectionStatus = item
                                    if (item != ConnectionStatus.SUSPENDED && isMarkedExpired) {
                                        billingCycle = "Monthly • Due 10th"
                                    } else if (item == ConnectionStatus.SUSPENDED && billingCycle.equals("Expired", ignoreCase = true)) {
                                        billingCycle = "Monthly • Due 10th"
                                    }
                                },
                                label = { Text(item.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = RoyalBlue,
                                    selectedLabelColor = PureWhite
                                )
                            )
                        }
                        FilterChip(
                            selected = isMarkedExpired,
                            onClick = {
                                connectionStatus = ConnectionStatus.SUSPENDED
                                if (!isMarkedExpired) {
                                    billingCycle = if (billingCycle.isBlank() || billingCycle == "Monthly • Due 10th") {
                                        "Expired"
                                    } else {
                                        "$billingCycle • Expired".take(40)
                                    }
                                }
                            },
                            label = { Text(stringResource(R.string.dashboard_status_expired)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = StatusWarning,
                                selectedLabelColor = PureWhite
                            ),
                            modifier = Modifier.testTag("dashboard_dialog_status_expired")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onSave(
                        subscriberId,
                        pppoePassword,
                        customerName,
                        phoneNumber,
                        packageName,
                        monthlyFeeText,
                        dueAmountText,
                        billingCycle,
                        connectionStatus
                    )
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RoyalBlue,
                    contentColor = PureWhite
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("dashboard_dialog_save_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = PureWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text(stringResource(R.string.dashboard_dialog_save))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onDismiss()
                },
                enabled = !isBusy
            ) {
                Text(stringResource(R.string.js_dialog_cancel))
            }
        }
    )
}

@Composable
internal fun DashboardEmptyState(
    onOpenCloudPanel: () -> Unit,
    onOpenAdminSync: () -> Unit,
    titleOverride: String? = null,
    subtitleOverride: String? = null
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 28.dp)
                .testTag("dashboard_empty_state")
        ) {
            Surface(
                color = RoyalBlue.copy(alpha = 0.14f),
                shape = CircleShape,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Router,
                        contentDescription = null,
                        tint = RoyalBlue,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Text(
                text = titleOverride ?: stringResource(R.string.dashboard_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitleOverride ?: stringResource(R.string.dashboard_empty_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(9.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onOpenCloudPanel,
                    colors = ButtonDefaults.buttonColors(containerColor = RoyalBlue, contentColor = PureWhite),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("dashboard_empty_open_panel_button")
                ) {
                    Icon(imageVector = Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.nav_cloud_panel), maxLines = 1)
                }
                OutlinedButton(
                    onClick = onOpenAdminSync,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RoyalBlue),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("dashboard_empty_admin_sync_button")
                ) {
                    Icon(imageVector = Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.dashboard_admin_sync_short), maxLines = 1)
                }
            }
        }
    }
}

@Composable
internal fun DashboardNoSearchMatchState(
    query: String,
    selectedFilter: PppoeAccountFilter,
    onClearFilters: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 28.dp)
                .testTag("dashboard_no_match_state")
        ) {
            Surface(
                color = StatusWarning.copy(alpha = 0.14f),
                shape = CircleShape,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.SearchOff,
                        contentDescription = null,
                        tint = StatusWarning,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            /* icon container replaces the previous standalone icon */
            /* keep state text and action below */
            /* no subscriber data is changed */
            /* presentation-only refinement */
            /*
            Icon(
                imageVector = Icons.Rounded.SearchOff,
                contentDescription = null,
                tint = StatusWarning,
                modifier = Modifier.size(38.dp)
            ) */
            Text(
                text = stringResource(R.string.dashboard_no_match_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (query.isNotBlank()) {
                    stringResource(R.string.dashboard_no_match_query_subtitle, query)
                } else {
                    stringResource(R.string.dashboard_no_match_filter_subtitle, selectedFilter.label)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            OutlinedButton(
                onClick = onClearFilters,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = RoyalBlue),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("dashboard_no_match_clear_filters")
            ) {
                Text(stringResource(R.string.dashboard_clear_filters))
            }
        }
    }
}

internal fun dialPhone(context: Context, phone: String, onShowMessage: (String) -> Unit) {
    val cleaned = phone.trim()
    if (cleaned.isBlank()) return
    runCatching {
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$cleaned"))
        context.startActivity(intent)
    }.onFailure {
        onShowMessage(context.getString(R.string.external_app_unavailable))
    }
}

internal fun shareSubscriberInfo(
    context: Context,
    subscriber: SyncedSubscriber,
    defaultPassword: String,
    usesDefaultPass: Boolean,
    onShowMessage: (String) -> Unit
) {
    val statusLabel = ConnectionStatus.fromRaw(subscriber.connectionStatus).label
    val passLine = when {
        usesDefaultPass && defaultPassword.isNotBlank() -> "Portal Password: $defaultPassword"
        subscriber.claimToken.isBlank() -> "Portal Password: Not set (admin setup required)"
        else -> "Portal Password: Custom password set"
    }
    val summary = buildString {
        appendLine("Rocket ISP Billing & Portal Summary")
        appendLine("Customer: ${subscriber.customerName.ifBlank { subscriber.subscriberId }}")
        appendLine("ID/IP (PPPoE): ${subscriber.subscriberId}")
        appendLine(passLine)
        appendLine("Package: ${subscriber.packageName}")
        appendLine("Monthly Fee: ৳${subscriber.monthlyFeeBdt}")
        appendLine("Current Due: ৳${subscriber.dueAmountBdt}")
        append("Status: $statusLabel")
    }
    runCatching {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Rocket ISP Account - ${subscriber.subscriberId}")
            putExtra(Intent.EXTRA_TEXT, summary)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Share PPPoE Account"))
    }.onFailure {
        onShowMessage(context.getString(R.string.external_app_unavailable))
    }
}

internal fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
