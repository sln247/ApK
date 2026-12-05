package com.rocketisp.customer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rocketisp.customer.data.LiveTrafficSample
import com.rocketisp.customer.data.NetworkDiagnosticReport
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ComplaintCategory
import com.rocketisp.customer.model.SyncedSubscriber
import com.rocketisp.customer.ui.components.RocketSurfaceCard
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
import com.rocketisp.customer.ui.theme.StatusSuccess

@Composable
fun CustomerUsageTab(
    profile: BillingProfile?,
    syncedSubscriber: SyncedSubscriber?,
    liveTraffic: LiveTrafficSample,
    trafficHistory: List<Float>,
    diagnosticReport: NetworkDiagnosticReport?,
    isRunningDiagnostics: Boolean,
    onRunDiagnostics: () -> Unit,
    onReportIssue: (ComplaintCategory, String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val isOnlineSession = syncedSubscriber?.activeOnline == true || diagnosticReport?.isConnected == true

    val pkgSpeedMbps = Regex("(\\d+)").find(profile?.packageName.orEmpty())?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 50f
    val rxMbps = (liveTraffic.rxBps / 1_000_000f).coerceAtLeast(0f)
    val gaugeProgress = when {
        rxMbps > 0f -> (rxMbps / pkgSpeedMbps).coerceIn(0.08f, 1f)
        isOnlineSession -> 0.35f
        else -> 0.05f
    }
    val gaugeCenter = syncedSubscriber?.rxRate?.takeIf { it.isNotBlank() }
        ?: if (isOnlineSession) liveTraffic.rxRateLabel else strings.statusOffline

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .background(LightBackground)
    ) {
        // Usage Ring & Live Throughput Summary Card (matches bottom-left mockup)
        item {
            RocketSurfaceCard(cornerRadius = 22.dp) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = strings.usageTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = DeepNavy,
                        fontWeight = FontWeight.Bold
                    )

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
                                value = syncedSubscriber?.rxRate?.takeIf { it.isNotBlank() }
                                    ?: liveTraffic.rxRateLabel
                            )
                            UsageStatLine(
                                label = strings.uploadLabel,
                                value = syncedSubscriber?.txRate?.takeIf { it.isNotBlank() }
                                    ?: liveTraffic.txRateLabel
                            )
                            UsageStatLine(
                                label = strings.sessionDataLabel,
                                value = buildString {
                                    val rxT = syncedSubscriber?.rxTotal?.takeIf { it.isNotBlank() }
                                        ?: liveTraffic.rxTotalLabel
                                    val txT = syncedSubscriber?.txTotal?.takeIf { it.isNotBlank() }
                                        ?: liveTraffic.txTotalLabel
                                    append("↓${rxT.ifBlank { "-" }} / ↑${txT.ifBlank { "-" }}")
                                }
                            )
                        }
                    }

                    HorizontalDividerOrBarTitle(strings.connectionHealth)

                    val chartValues = if (trafficHistory.size >= 7) {
                        trafficHistory.takeLast(7)
                    } else {
                        val pad = List(7 - trafficHistory.size) { 0.2f }
                        pad + trafficHistory
                    }
                    ThroughputBarChart(
                        values = chartValues,
                        labels = listOf("T-6", "T-5", "T-4", "T-3", "T-2", "T-1", "Now")
                    )
                }
            }
        }

        // Full Network Diagnostic Card (Live Traffic + Panel PING + Live Network PING + Run Test / Report)
        item {
            ConnectionDiagnosticsCard(
                syncedSubscriber = syncedSubscriber,
                liveTraffic = liveTraffic,
                report = diagnosticReport,
                isRunning = isRunningDiagnostics,
                onRunCheck = onRunDiagnostics,
                onReportIssue = { report ->
                    val diagNote = buildString {
                        appendLine("Network Diagnostic Summary:")
                        if (syncedSubscriber?.hasMonitoringSnapshot == true) {
                            appendLine("- Session: ${if (syncedSubscriber.activeOnline) "Online" else "Offline"}")
                            if (syncedSubscriber.liveIp.isNotBlank()) {
                                appendLine("- Live IP: ${syncedSubscriber.liveIp}")
                            }
                            if (syncedSubscriber.rxRate.isNotBlank() || syncedSubscriber.txRate.isNotBlank()) {
                                appendLine("- Live Traffic: ↓ ${syncedSubscriber.rxRate.ifBlank { "-" }} / ↑ ${syncedSubscriber.txRate.ifBlank { "-" }}")
                            }
                            if (syncedSubscriber.pingDetails.isNotBlank()) {
                                appendLine("- Panel PING: ${syncedSubscriber.pingDetails}")
                            }
                            if (syncedSubscriber.uptime.isNotBlank()) {
                                appendLine("- Uptime: ${syncedSubscriber.uptime}")
                            }
                        }
                        if (report != null) {
                            appendLine("- Transport: ${report.transportLabel}")
                            appendLine("- Live Ping: ${report.pingSummary}")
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

        // Plan & Session Details Card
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
                        syncedSubscriber?.liveIp?.takeIf { it.isNotBlank() }
                            ?: syncedSubscriber?.ipAddress?.ifBlank { "Auto (PPPoE)" }
                            ?: "Auto (PPPoE)"
                    )
                    SessionInfoRow(
                        strings.uptimeLabel,
                        syncedSubscriber?.uptime?.ifBlank { if (isOnlineSession) "Connected" else "Offline" }
                            ?: if (isOnlineSession) "Connected" else "Offline"
                    )
                    if (!syncedSubscriber?.nasInterface.isNullOrBlank()) {
                        SessionInfoRow(strings.interfaceLabel, syncedSubscriber?.nasInterface.orEmpty())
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
            fontWeight = FontWeight.Bold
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
