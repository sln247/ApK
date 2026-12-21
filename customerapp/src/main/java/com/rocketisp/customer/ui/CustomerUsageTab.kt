package com.rocketisp.customer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rocketisp.customer.data.IspTelemetryResolver
import com.rocketisp.customer.data.IspTelemetrySnapshot
import com.rocketisp.customer.data.IspTelemetrySourceStatus
import com.rocketisp.customer.data.NetworkDiagnosticReport
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ComplaintCategory
import com.rocketisp.customer.model.SyncedSubscriber
import com.rocketisp.customer.ui.components.RocketSurfaceCard
import com.rocketisp.customer.ui.components.StatusPillBadge
import com.rocketisp.customer.ui.components.ThroughputBarChart
import com.rocketisp.customer.ui.components.UsageRingGauge
import com.rocketisp.customer.ui.theme.CardBorderBlue
import com.rocketisp.customer.ui.theme.DeepNavy
import com.rocketisp.customer.ui.theme.InkPrimary
import com.rocketisp.customer.ui.theme.InkSecondary
import com.rocketisp.customer.ui.theme.JetBrainsMonoFontFamily
import com.rocketisp.customer.ui.theme.LightBackground
import com.rocketisp.customer.ui.theme.LocalAppStrings
import com.rocketisp.customer.ui.theme.RoyalBlue
import com.rocketisp.customer.ui.theme.SoftBlueTint
import com.rocketisp.customer.ui.theme.StatusError
import com.rocketisp.customer.ui.theme.StatusSuccess
import com.rocketisp.customer.ui.theme.StatusWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CustomerUsageTab(
    profile: BillingProfile?,
    syncedSubscriber: SyncedSubscriber?,
    ispTelemetry: IspTelemetrySnapshot,
    diagnosticReport: NetworkDiagnosticReport?,
    isRunningDiagnostics: Boolean,
    onRunDiagnostics: () -> Unit,
    onReportIssue: (ComplaintCategory, String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current

    val pkgSpeedMbps = remember(profile?.packageName) {
        Regex("(\\d+)").find(profile?.packageName.orEmpty())?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 50f
    }
    val rxMbps = ((ispTelemetry.liveRxBps ?: 0L) / 1_000_000f).coerceAtLeast(0f)
    val gaugeProgress = when {
        ispTelemetry.status == IspTelemetrySourceStatus.UNAVAILABLE -> 0f
        ispTelemetry.liveRxBps != null -> (rxMbps / pkgSpeedMbps).coerceIn(0.05f, 1f)
        ispTelemetry.isPppoeOnline -> 0f
        else -> 0f
    }
    val gaugeCenter = when {
        ispTelemetry.liveRxRate.isNotBlank() -> ispTelemetry.liveRxRate
        ispTelemetry.status == IspTelemetrySourceStatus.DISCONNECTED -> strings.statusOffline
        ispTelemetry.status == IspTelemetrySourceStatus.UNKNOWN -> strings.statusUnknown
        else -> strings.unavailableLabel
    }

    val statusBadgeLabel = when (ispTelemetry.status) {
        IspTelemetrySourceStatus.LIVE_ISP_PANEL -> strings.dataSourceLiveIsp
        IspTelemetrySourceStatus.STALE_DATA -> strings.dataSourceStale
        IspTelemetrySourceStatus.DISCONNECTED -> strings.dataSourceDisconnected
        IspTelemetrySourceStatus.UNKNOWN -> strings.dataSourceUnknown
        IspTelemetrySourceStatus.UNAVAILABLE -> strings.ispTrafficUnavailable
    }
    val statusBadgeColor = when (ispTelemetry.status) {
        IspTelemetrySourceStatus.LIVE_ISP_PANEL -> StatusSuccess
        IspTelemetrySourceStatus.STALE_DATA -> StatusWarning
        IspTelemetrySourceStatus.UNKNOWN -> InkSecondary
        IspTelemetrySourceStatus.DISCONNECTED,
        IspTelemetrySourceStatus.UNAVAILABLE -> StatusError
    }
    val timestampLabel = IspTelemetryResolver.formatTimestampLabel(
        ispTelemetry.lastValidRateTimestampMs.takeIf { it > 0L } ?: ispTelemetry.measurementTimestampMs
    )

    val chartPoints = remember(ispTelemetry.graphSamples) {
        ispTelemetry.graphSamples.takeLast(7)
    }
    val chartValues = remember(chartPoints) {
        chartPoints.map { (it.rxMbps + it.txMbps).coerceAtLeast(0f) }
    }
    val chartLabels = remember(chartPoints) {
        val fmt = SimpleDateFormat("mm:ss", Locale.US)
        chartPoints.map { fmt.format(Date(it.timestampMs)) }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .background(LightBackground)
    ) {
        item {
            RocketSurfaceCard(cornerRadius = 22.dp) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = strings.usageTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = DeepNavy,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        StatusPillBadge(label = statusBadgeLabel, accentColor = statusBadgeColor)
                    }

                    if (ispTelemetry.status == IspTelemetrySourceStatus.UNAVAILABLE) {
                        Surface(
                            color = SoftBlueTint,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, CardBorderBlue),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("usage_isp_traffic_unavailable_banner")
                        ) {
                            Text(
                                text = strings.ispTrafficUnavailable,
                                style = MaterialTheme.typography.bodyMedium,
                                color = StatusError,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    } else if (timestampLabel.isNotBlank()) {
                        Text(
                            text = "${strings.lastUpdatedLabel}: $timestampLabel",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ispTelemetry.status == IspTelemetrySourceStatus.STALE_DATA || ispTelemetry.isRatesStale) {
                                StatusWarning
                            } else {
                                InkSecondary
                            },
                            modifier = Modifier.testTag("usage_timestamp_label")
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        UsageRingGauge(
                            progress = gaugeProgress,
                            centerValue = gaugeCenter,
                            centerSubtitle = strings.liveTrafficTitle,
                            size = 124.dp
                        )

                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            UsageStatLine(
                                label = strings.downloadLabel,
                                value = ispTelemetry.liveRxRate.ifBlank { strings.unavailableLabel }
                            )
                            UsageStatLine(
                                label = strings.uploadLabel,
                                value = ispTelemetry.liveTxRate.ifBlank { strings.unavailableLabel }
                            )
                            UsageStatLine(
                                label = strings.sessionDataLabel,
                                value = if (ispTelemetry.totalRxData.isNotBlank() || ispTelemetry.totalTxData.isNotBlank()) {
                                    "↓${ispTelemetry.totalRxData.ifBlank { "-" }} / ↑${ispTelemetry.totalTxData.ifBlank { "-" }}"
                                } else {
                                    strings.unavailableLabel
                                }
                            )
                            UsageStatLine(
                                label = "${strings.peakDownloadLabel} / ${strings.peakUploadLabel}",
                                value = if (ispTelemetry.peakRxRate.isNotBlank() || ispTelemetry.peakTxRate.isNotBlank()) {
                                    "↓${ispTelemetry.peakRxRate.ifBlank { "-" }} / ↑${ispTelemetry.peakTxRate.ifBlank { "-" }}"
                                } else {
                                    strings.unavailableLabel
                                }
                            )
                        }
                    }

                    HorizontalDividerOrBarTitle(strings.connectionHealth)

                    ThroughputBarChart(
                        values = chartValues,
                        labels = chartLabels,
                        emptyMessage = strings.ispGraphEmptyLabel
                    )
                }
            }
        }

        item {
            ConnectionDiagnosticsCard(
                syncedSubscriber = syncedSubscriber,
                ispTelemetry = ispTelemetry,
                report = diagnosticReport,
                isRunning = isRunningDiagnostics,
                onRunCheck = onRunDiagnostics,
                onReportIssue = { report ->
                    val diagNote = buildString {
                        appendLine("Network Diagnostic Summary:")
                        appendLine("- Source Status: $statusBadgeLabel")
                        if (timestampLabel.isNotBlank()) {
                            appendLine("- Panel Timestamp: $timestampLabel")
                        }
                        if (ispTelemetry.hasMonitoringSnapshot) {
                            val sessionLabel = when (ispTelemetry.status) {
                                IspTelemetrySourceStatus.LIVE_ISP_PANEL -> "Online"
                                IspTelemetrySourceStatus.DISCONNECTED -> "Offline"
                                IspTelemetrySourceStatus.STALE_DATA -> "Stale"
                                IspTelemetrySourceStatus.UNKNOWN -> "Unknown"
                                IspTelemetrySourceStatus.UNAVAILABLE -> "Unavailable"
                            }
                            appendLine("- PPPoE Session: $sessionLabel")
                            if (ispTelemetry.liveIp.isNotBlank()) {
                                appendLine("- Live IP: ${ispTelemetry.liveIp}")
                            }
                            if (ispTelemetry.liveRxRate.isNotBlank() || ispTelemetry.liveTxRate.isNotBlank()) {
                                appendLine("- ISP Traffic: ↓ ${ispTelemetry.liveRxRate.ifBlank { "-" }} / ↑ ${ispTelemetry.liveTxRate.ifBlank { "-" }}")
                            }
                            if (ispTelemetry.peakRxRate.isNotBlank() || ispTelemetry.peakTxRate.isNotBlank()) {
                                appendLine("- ISP Peak: ↓ ${ispTelemetry.peakRxRate.ifBlank { "-" }} / ↑ ${ispTelemetry.peakTxRate.ifBlank { "-" }}")
                            }
                            if (ispTelemetry.ispPing.isNotBlank()) {
                                appendLine("- ISP Ping (Panel): ${ispTelemetry.ispPing}")
                            }
                            if (ispTelemetry.uptime.isNotBlank()) {
                                appendLine("- Uptime: ${ispTelemetry.uptime}")
                            }
                        } else {
                            appendLine("- ISP Traffic: Unavailable")
                        }
                        if (report != null) {
                            appendLine("- Phone Transport: ${report.transportLabel}")
                            appendLine("- Device Ping (Phone): ${report.pingSummary}")
                            if (report.dnsServers.isNotEmpty()) {
                                append("- DNS: ${report.dnsServers.joinToString(", ")}")
                            }
                        }
                    }
                    onReportIssue(
                        ComplaintCategory.SLOW_SPEED,
                        "Network / Speed Diagnostic Report",
                        diagNote
                    )
                }
            )
        }

        item {
            Surface(
                color = SoftBlueTint,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, CardBorderBlue),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = RoyalBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.packageExpiryInfo,
                            style = MaterialTheme.typography.titleSmall,
                            color = DeepNavy,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    SessionInfoRow(strings.packageLabel, profile?.packageName?.ifBlank { "Rocket Broadband" } ?: "Rocket Broadband")
                    SessionInfoRow(
                        strings.liveIpLabel,
                        ispTelemetry.liveIp.takeIf { it.isNotBlank() }
                            ?: syncedSubscriber?.ipAddress?.ifBlank { strings.unavailableLabel }
                            ?: strings.unavailableLabel
                    )
                    SessionInfoRow(
                        strings.uptimeLabel,
                        ispTelemetry.uptime.ifBlank {
                            when (ispTelemetry.status) {
                                IspTelemetrySourceStatus.LIVE_ISP_PANEL -> strings.statusOnline
                                IspTelemetrySourceStatus.DISCONNECTED -> strings.statusOffline
                                IspTelemetrySourceStatus.UNKNOWN -> strings.statusUnknown
                                IspTelemetrySourceStatus.STALE_DATA -> strings.dataSourceStale
                                IspTelemetrySourceStatus.UNAVAILABLE -> strings.unavailableLabel
                            }
                        }
                    )
                    if (ispTelemetry.nasInterface.isNotBlank()) {
                        SessionInfoRow(strings.interfaceLabel, ispTelemetry.nasInterface)
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(6.dp)) }
    }
}

@Composable
private fun HorizontalDividerOrBarTitle(title: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(
            imageVector = Icons.Rounded.Speed,
            contentDescription = null,
            tint = RoyalBlue,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = DeepNavy,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun UsageStatLine(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFontFamily,
            style = MaterialTheme.typography.titleSmall,
            color = DeepNavy,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SessionInfoRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = InkSecondary
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFontFamily,
            style = MaterialTheme.typography.labelMedium,
            color = InkPrimary,
            fontWeight = FontWeight.SemiBold
        )
    }
}
