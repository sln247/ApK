package com.rocketisp.customer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rocketisp.customer.data.IspTelemetryResolver
import com.rocketisp.customer.data.IspTelemetrySnapshot
import com.rocketisp.customer.data.IspTelemetrySourceStatus
import com.rocketisp.customer.data.NetworkDiagnosticReport
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ConnectionStatus
import com.rocketisp.customer.model.ScreenShareSession
import com.rocketisp.customer.model.SyncedSubscriber
import com.rocketisp.customer.ui.components.RocketGradientButton
import com.rocketisp.customer.ui.components.RocketSurfaceCard
import com.rocketisp.customer.ui.components.StatusPillBadge
import com.rocketisp.customer.ui.theme.CardBorderBlue
import com.rocketisp.customer.ui.theme.CyanAccent
import com.rocketisp.customer.ui.theme.DeepNavy
import com.rocketisp.customer.ui.theme.ElectricBlue
import com.rocketisp.customer.ui.theme.InkPrimary
import com.rocketisp.customer.ui.theme.InkSecondary
import com.rocketisp.customer.ui.theme.JetBrainsMonoFontFamily
import com.rocketisp.customer.ui.theme.LightBackground
import com.rocketisp.customer.ui.theme.LocalAppStrings
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RoyalBlue
import com.rocketisp.customer.ui.theme.SoftBlueTint
import com.rocketisp.customer.ui.theme.StatusError
import com.rocketisp.customer.ui.theme.StatusErrorSoft
import com.rocketisp.customer.ui.theme.StatusSuccess
import com.rocketisp.customer.ui.theme.StatusSuccessSoft
import com.rocketisp.customer.ui.theme.StatusWarning

@Composable
fun ErrorBannerCard(
    message: String,
    onRetry: (() -> Unit)? = null
) {
    val strings = LocalAppStrings.current
    Surface(
        color = StatusErrorSoft,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, StatusError.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(14.dp)
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = InkPrimary,
                modifier = Modifier.weight(1f)
            )
            if (onRetry != null) {
                Spacer(modifier = Modifier.width(10.dp))
                OutlinedButton(
                    onClick = onRetry,
                    border = BorderStroke(1.dp, StatusError.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text(strings.retryLabel)
                }
            }
        }
    }
}

@Composable
fun EmptyBillingProfileCard(
    onRefreshBilling: () -> Unit
) {
    val strings = LocalAppStrings.current
    RocketSurfaceCard(cornerRadius = 22.dp) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = SoftBlueTint,
                    shape = CircleShape,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Router,
                            contentDescription = null,
                            tint = RoyalBlue,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = strings.refreshAccount,
                    style = MaterialTheme.typography.titleMedium,
                    color = DeepNavy,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = strings.selfCareSteps,
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary
            )
            RocketGradientButton(
                onClick = onRefreshBilling,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("refresh_billing_account_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(strings.refreshAccount, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun BillingDetailsHeroCard(
    profile: BillingProfile,
    onEditContact: () -> Unit
) {
    val strings = LocalAppStrings.current
    val status = ConnectionStatus.fromRaw(profile.connectionStatus)
    val statusLabel = when (status) {
        ConnectionStatus.ACTIVE -> strings.statusActive
        ConnectionStatus.DUE -> strings.statusDue
        ConnectionStatus.SUSPENDED -> strings.statusSuspended
        ConnectionStatus.EXPIRED -> strings.statusExpired
        ConnectionStatus.UNKNOWN -> strings.statusUnknown
    }
    val statusColor = when (status) {
        ConnectionStatus.ACTIVE -> StatusSuccess
        ConnectionStatus.DUE -> StatusWarning
        ConnectionStatus.SUSPENDED -> StatusError
        ConnectionStatus.EXPIRED -> StatusWarning
        ConnectionStatus.UNKNOWN -> InkSecondary
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = DeepNavy,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.linearGradient(
                        listOf(DeepNavy, RoyalBlue, ElectricBlue)
                    )
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.customerName,
                        style = MaterialTheme.typography.titleLarge,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${profile.subscriberId} • ${profile.packageName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = CyanAccent
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = PureWhite.copy(alpha = 0.16f),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.7f))
                    ) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = PureWhite,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = onEditContact,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("edit_contact_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = strings.editContact,
                            tint = PureWhite
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    color = PureWhite.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, PureWhite.copy(alpha = 0.18f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = strings.currentDue,
                            style = MaterialTheme.typography.labelSmall,
                            color = PureWhite.copy(alpha = 0.8f)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "৳${profile.dueAmountBdt}",
                            style = MaterialTheme.typography.headlineSmall,
                            color = if (profile.dueAmountBdt > 0L) StatusWarning else CyanAccent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    color = PureWhite.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, PureWhite.copy(alpha = 0.18f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = strings.monthlyTariff,
                            style = MaterialTheme.typography.labelSmall,
                            color = PureWhite.copy(alpha = 0.8f)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "৳${profile.monthlyFeeBdt}",
                            style = MaterialTheme.typography.headlineSmall,
                            color = PureWhite,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = profile.billingCycle,
                    style = MaterialTheme.typography.bodySmall,
                    color = PureWhite.copy(alpha = 0.88f)
                )
                if (profile.phoneNumber.isNotBlank()) {
                    Text(
                        text = profile.phoneNumber,
                        style = MaterialTheme.typography.labelMedium,
                        color = CyanAccent
                    )
                }
            }
        }
    }
}

@Composable
fun ConnectionDiagnosticsCard(
    syncedSubscriber: SyncedSubscriber?,
    ispTelemetry: IspTelemetrySnapshot,
    report: NetworkDiagnosticReport?,
    isRunning: Boolean,
    onRunCheck: () -> Unit,
    onReportIssue: (NetworkDiagnosticReport?) -> Unit
) {
    val strings = LocalAppStrings.current
    val hasMon = ispTelemetry.hasMonitoringSnapshot
    val isPppoeOnline = ispTelemetry.isPppoeOnline
    val liveIp = ispTelemetry.liveIp
    val uptime = ispTelemetry.uptime
    val nasInterface = ispTelemetry.nasInterface

    val sourceBadgeLabel = when (ispTelemetry.status) {
        IspTelemetrySourceStatus.LIVE_ISP_PANEL -> strings.dataSourceLiveIsp
        IspTelemetrySourceStatus.STALE_DATA -> strings.dataSourceStale
        IspTelemetrySourceStatus.DISCONNECTED -> strings.dataSourceDisconnected
        IspTelemetrySourceStatus.UNKNOWN -> strings.dataSourceUnknown
        IspTelemetrySourceStatus.UNAVAILABLE -> strings.ispTrafficUnavailable
    }
    val sourceBadgeColor = when (ispTelemetry.status) {
        IspTelemetrySourceStatus.LIVE_ISP_PANEL -> StatusSuccess
        IspTelemetrySourceStatus.STALE_DATA -> StatusWarning
        IspTelemetrySourceStatus.UNKNOWN -> InkSecondary
        IspTelemetrySourceStatus.DISCONNECTED,
        IspTelemetrySourceStatus.UNAVAILABLE -> StatusError
    }
    val timestampText = IspTelemetryResolver.formatTimestampLabel(
        ispTelemetry.lastValidRateTimestampMs.takeIf { it > 0L } ?: ispTelemetry.measurementTimestampMs
    )

    RocketSurfaceCard(
        cornerRadius = 22.dp,
        modifier = Modifier.testTag("customer_diagnostics_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                        color = SoftBlueTint,
                        shape = CircleShape,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.NetworkCheck,
                                contentDescription = null,
                                tint = RoyalBlue,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = strings.networkDiagTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = DeepNavy,
                        fontWeight = FontWeight.Bold
                    )
                }

                IconButton(
                    onClick = onRunCheck,
                    enabled = !isRunning,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("customer_run_diagnostics_button")
                ) {
                    if (isRunning) {
                        CircularProgressIndicator(
                            color = RoyalBlue,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = strings.runLiveTest,
                            tint = RoyalBlue
                        )
                    }
                }
            }

            if (hasMon && syncedSubscriber != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val (sessionBadgeLabel, sessionBadgeColor) = when (ispTelemetry.status) {
                        IspTelemetrySourceStatus.LIVE_ISP_PANEL -> strings.statusOnline to StatusSuccess
                        IspTelemetrySourceStatus.DISCONNECTED -> strings.statusOffline to StatusError
                        IspTelemetrySourceStatus.STALE_DATA -> strings.dataSourceStale to StatusWarning
                        IspTelemetrySourceStatus.UNKNOWN -> strings.statusUnknown to InkSecondary
                        IspTelemetrySourceStatus.UNAVAILABLE -> strings.unavailableLabel to InkSecondary
                    }
                    StatusPillBadge(
                        label = sessionBadgeLabel,
                        accentColor = sessionBadgeColor
                    )
                    val metaParts = buildList {
                        if (liveIp.isNotBlank()) add("IP: $liveIp")
                        if (uptime.isNotBlank()) add("${strings.uptimeLabel}: $uptime")
                        if (nasInterface.isNotBlank()) add(nasInterface)
                    }
                    if (metaParts.isNotEmpty()) {
                        Text(
                            text = metaParts.joinToString(" • "),
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = RoyalBlue,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Surface(
                color = LightBackground,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, CardBorderBlue),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("network_diagnostic_live_traffic_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(12.dp)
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
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = null,
                                tint = RoyalBlue,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = strings.liveTrafficTitle,
                                style = MaterialTheme.typography.labelLarge,
                                color = DeepNavy,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        StatusPillBadge(label = sourceBadgeLabel, accentColor = sourceBadgeColor)
                    }

                    if (!ispTelemetry.hasAnyTrafficData && ispTelemetry.status == IspTelemetrySourceStatus.UNAVAILABLE) {
                        Text(
                            text = strings.ispTrafficUnavailable,
                            style = MaterialTheme.typography.bodyMedium,
                            color = StatusError,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("diagnostics_isp_traffic_unavailable_text")
                        )
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.downloadLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = InkSecondary
                                )
                                Text(
                                    text = ispTelemetry.liveRxRate.ifBlank { strings.unavailableLabel },
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (ispTelemetry.liveRxRate.isNotBlank()) StatusSuccess else InkSecondary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.uploadLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = InkSecondary
                                )
                                Text(
                                    text = ispTelemetry.liveTxRate.ifBlank { strings.unavailableLabel },
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (ispTelemetry.liveTxRate.isNotBlank()) RoyalBlue else InkSecondary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (ispTelemetry.totalRxData.isNotBlank() || ispTelemetry.totalTxData.isNotBlank() ||
                            ispTelemetry.peakRxRate.isNotBlank() || ispTelemetry.peakTxRate.isNotBlank()
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "${strings.sessionDataLabel}: ↓${ispTelemetry.totalRxData.ifBlank { "-" }} / ↑${ispTelemetry.totalTxData.ifBlank { "-" }}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = InkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "Peak: ↓${ispTelemetry.peakRxRate.ifBlank { "-" }} / ↑${ispTelemetry.peakTxRate.ifBlank { "-" }}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RoyalBlue,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (timestampText.isNotBlank()) {
                            Text(
                                text = "${strings.lastUpdatedLabel}: $timestampText",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (ispTelemetry.status == IspTelemetrySourceStatus.STALE_DATA || ispTelemetry.isRatesStale) {
                                    StatusWarning
                                } else {
                                    InkSecondary
                                }
                            )
                        }
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    color = LightBackground,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, CardBorderBlue),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("network_diagnostic_panel_ping_card")
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = strings.ispPingTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = ispTelemetry.ispPing.ifBlank { strings.unavailableLabel },
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (ispTelemetry.ispPing.isNotBlank() && isPppoeOnline) StatusSuccess else StatusWarning,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = liveIp.ifBlank {
                                if (ispTelemetry.status == IspTelemetrySourceStatus.STALE_DATA) strings.dataSourceStale else "ISP Panel"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    color = LightBackground,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, CardBorderBlue),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("network_diagnostic_device_ping_card")
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = strings.devicePingTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = report?.pingAvgMs?.let { "$it ms" }
                                ?: report?.portalLatencyMs?.let { "$it ms" }
                                ?: if (isRunning || report == null) "…" else strings.statusOffline,
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (report?.serverReachable == true) StatusSuccess else StatusWarning,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = report?.let {
                                "${it.transportLabel} • ${it.packetLossPct}% loss"
                            } ?: strings.devicePingSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (report != null && (report.dnsServers.isNotEmpty() || report.interfaceName.isNotBlank())) {
                Text(
                    text = buildString {
                        if (report.interfaceName.isNotBlank()) {
                            append("${strings.interfaceLabel}: ${report.interfaceName}")
                        }
                        if (report.dnsServers.isNotEmpty()) {
                            if (isNotEmpty()) append(" • ")
                            append("${strings.dnsLabel}: ${report.dnsServers.take(2).joinToString(", ")}")
                        }
                    },
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = InkSecondary
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onRunCheck,
                    enabled = !isRunning,
                    border = BorderStroke(1.dp, RoyalBlue),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RoyalBlue),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text(strings.runLiveTest, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = { onReportIssue(report) },
                    border = BorderStroke(1.dp, CardBorderBlue),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DeepNavy),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("customer_diagnostics_report_button")
                ) {
                    Text(strings.reportIssue, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun ScreenShareStatusBanner(
    session: ScreenShareSession?,
    isScreenSharing: Boolean,
    onAllowAndShare: () -> Unit,
    onStopOrDecline: () -> Unit
) {
    val strings = LocalAppStrings.current
    val isActive = isScreenSharing || session?.status == "SHARING"
    val borderColor = if (isActive) StatusSuccess else RoyalBlue
    Surface(
        color = if (isActive) StatusSuccessSoft else SoftBlueTint,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, borderColor.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("screen_share_status_banner")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isActive) Icons.Rounded.StopScreenShare else Icons.Rounded.ScreenShare,
                    contentDescription = null,
                    tint = borderColor,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isActive) strings.remoteShareActiveTitle else strings.remoteShareRequestedTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = DeepNavy,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isActive) strings.remoteShareActiveBody else strings.remoteShareRequestedBody,
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (!isActive) {
                    Button(
                        onClick = onAllowAndShare,
                        colors = ButtonDefaults.buttonColors(containerColor = RoyalBlue, contentColor = PureWhite),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("accept_screen_share_button")
                    ) {
                        Text(strings.allowAndShare, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onStopOrDecline,
                        border = BorderStroke(1.dp, StatusError.copy(alpha = 0.45f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("decline_screen_share_button")
                    ) {
                        Text(strings.decline, maxLines = 1)
                    }
                } else {
                    Button(
                        onClick = onStopOrDecline,
                        colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = PureWhite),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("stop_screen_share_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.StopScreenShare,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.stopSharing)
                    }
                }
            }
        }
    }
}
