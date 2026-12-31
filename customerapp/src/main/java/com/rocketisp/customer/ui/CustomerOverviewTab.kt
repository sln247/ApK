package com.rocketisp.customer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rocketisp.customer.data.IspTelemetryResolver
import com.rocketisp.customer.data.IspTelemetrySnapshot
import com.rocketisp.customer.data.IspTelemetrySourceStatus
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ComplaintCategory
import com.rocketisp.customer.model.ComplaintStatus
import com.rocketisp.customer.model.ConnectionStatus
import com.rocketisp.customer.model.CustomerComplaint
import com.rocketisp.customer.model.IspPublicConfig
import com.rocketisp.customer.model.MfsPayment
import com.rocketisp.customer.model.PaymentStatus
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
import com.rocketisp.customer.ui.theme.StatusWarning
import com.rocketisp.customer.ui.theme.StatusWarningSoft

@Composable
fun CustomerOverviewTab(
    profileState: CustomerUiState<BillingProfile?>,
    syncedSubscriber: SyncedSubscriber?,
    ispTelemetry: IspTelemetrySnapshot,
    ispConfig: IspPublicConfig?,
    payments: List<MfsPayment>,
    complaints: List<CustomerComplaint>,
    unreadChatCount: Int,
    screenShareSession: ScreenShareSession?,
    isScreenSharing: Boolean,
    onRunDiagnosticsAndOpenUsage: () -> Unit,
    onRefreshBilling: () -> Unit,
    onEditContact: () -> Unit,
    onPayDueBill: () -> Unit,
    onOpenBillTab: () -> Unit,
    onOpenComplaint: (ComplaintCategory, String, String) -> Unit,
    onOpenComplaintsTab: () -> Unit,
    onOpenLiveChat: () -> Unit,
    onAcceptScreenShare: () -> Unit,
    onOpenScreenShareConsent: () -> Unit,
    onStopOrDeclineScreenShare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val openComplaintsCount = remember(complaints) {
        complaints.count { ComplaintStatus.fromRaw(it.status) != ComplaintStatus.RESOLVED }
    }
    val paidPaymentsCount = remember(payments) {
        payments.count { PaymentStatus.fromRaw(it.status) == PaymentStatus.VERIFIED }
    }
    val pendingPaymentsCount = remember(payments) {
        payments.count { PaymentStatus.fromRaw(it.status) == PaymentStatus.SUBMITTED }
    }
    val latestRejected = remember(payments) {
        payments.firstOrNull { PaymentStatus.fromRaw(it.status) == PaymentStatus.REJECTED }
    }
    val currentProfile = (profileState as? CustomerUiState.Success)?.data
    val currentPkg = currentProfile?.packageName.orEmpty()

    val isPppoeOnline = ispTelemetry.isPppoeOnline
    val rxDisplay = ispTelemetry.liveRxRate.ifBlank { strings.unavailableLabel }
    val txDisplay = ispTelemetry.liveTxRate.ifBlank { strings.unavailableLabel }
    val pingDisplay = ispTelemetry.ispPing.ifBlank { strings.unavailableLabel }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .background(LightBackground)
    ) {
        if (isScreenSharing || screenShareSession?.status == "REQUESTED" || screenShareSession?.status == "SHARING") {
            item {
                ScreenShareStatusBanner(
                    session = screenShareSession,
                    isScreenSharing = isScreenSharing,
                    onAllowAndShare = onAcceptScreenShare,
                    onStopOrDecline = onStopOrDeclineScreenShare
                )
            }
        }

        if (!ispConfig?.supportNotice.isNullOrBlank()) {
            item {
                Surface(
                    color = SoftBlueTint,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, RoyalBlue.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = RoyalBlue,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = ispConfig?.supportNotice.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = DeepNavy
                        )
                    }
                }
            }
        }

        if (pendingPaymentsCount > 0) {
            item {
                Surface(
                    color = StatusWarningSoft,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onOpenBillTab)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = StatusWarning,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "$pendingPaymentsCount • ${strings.waitingAdminVerify}",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkPrimary
                        )
                    }
                }
            }
        } else if (latestRejected != null) {
            item {
                Surface(
                    color = StatusErrorSoft,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, StatusError.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onOpenBillTab)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cancel,
                            contentDescription = null,
                            tint = StatusError,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "TxnID ${latestRejected.transactionId}: ${latestRejected.note.ifBlank { strings.rejectedByAdminFallback }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkPrimary
                        )
                    }
                }
            }
        }

        item {
            when (profileState) {
                CustomerUiState.Loading -> {
                    RocketSurfaceCard(cornerRadius = 22.dp) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                        ) {
                            CircularProgressIndicator(color = RoyalBlue)
                        }
                    }
                }

                is CustomerUiState.Error -> ErrorBannerCard(
                    message = profileState.message,
                    onRetry = onRefreshBilling
                )

                is CustomerUiState.Success -> {
                    val profile = profileState.data
                    if (profile == null) {
                        EmptyBillingProfileCard(onRefreshBilling = onRefreshBilling)
                    } else {
                        OverviewGreetingAndConnectionCard(
                            profile = profile,
                            syncedSubscriber = syncedSubscriber,
                            ispTelemetry = ispTelemetry,
                            isOnlineSession = isPppoeOnline,
                            rxDisplay = rxDisplay,
                            txDisplay = txDisplay,
                            pingDisplay = pingDisplay,
                            onEditContact = onEditContact,
                            onOpenUsage = onRunDiagnosticsAndOpenUsage
                        )
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = strings.quickActionsTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = DeepNavy,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OverviewQuickServiceCard(
                        title = strings.actionPayBill,
                        subtitle = if (pendingPaymentsCount > 0) {
                            "$pendingPaymentsCount ${strings.pendingAdmin}"
                        } else {
                            "bKash • Nagad • Rocket"
                        },
                        icon = Icons.Rounded.AccountBalanceWallet,
                        onClick = onPayDueBill,
                        testTag = "overview_pay_bill_card",
                        modifier = Modifier.weight(1f)
                    )
                    OverviewQuickServiceCard(
                        title = strings.actionUsageDiag,
                        subtitle = "$rxDisplay • $pingDisplay",
                        icon = Icons.Rounded.NetworkCheck,
                        onClick = onRunDiagnosticsAndOpenUsage,
                        testTag = "overview_diagnostics_tile",
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OverviewQuickServiceCard(
                        title = strings.actionPackageChange,
                        subtitle = currentPkg.ifBlank { strings.packageLabel },
                        icon = Icons.Rounded.Speed,
                        onClick = {
                            onOpenComplaint(
                                ComplaintCategory.PACKAGE_CHANGE,
                                "Package Upgrade / Change Request",
                                "Current Plan: ${currentPkg.ifBlank { "Not specified" }}\nRequested New Plan: "
                            )
                        },
                        testTag = "overview_package_change_card",
                        modifier = Modifier.weight(1f)
                    )
                    OverviewQuickServiceCard(
                        title = strings.actionComplaints,
                        subtitle = if (openComplaintsCount > 0) {
                            "$openComplaintsCount ${strings.openTickets}"
                        } else {
                            strings.reportIssue
                        },
                        icon = Icons.Rounded.SupportAgent,
                        onClick = {
                            onOpenComplaint(ComplaintCategory.CONNECTION_DOWN, "", "")
                        },
                        testTag = "overview_complaint_card",
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OverviewQuickServiceCard(
                        title = strings.actionLiveChat,
                        subtitle = if (unreadChatCount > 0) "$unreadChatCount new" else strings.liveChatCta,
                        icon = Icons.AutoMirrored.Rounded.Chat,
                        onClick = onOpenLiveChat,
                        testTag = "overview_live_chat_tile",
                        modifier = Modifier.weight(1f)
                    )
                    OverviewQuickServiceCard(
                        title = if (isScreenSharing) strings.actionStopShare else strings.actionShareScreen,
                        subtitle = if (isScreenSharing) strings.remoteShareActiveTitle else strings.supportCenterTitle,
                        icon = if (isScreenSharing) Icons.Rounded.StopScreenShare else Icons.Rounded.ScreenShare,
                        onClick = {
                            if (isScreenSharing) onStopOrDeclineScreenShare()
                            else onOpenScreenShareConsent()
                        },
                        testTag = "overview_screen_share_tile",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (currentProfile != null) {
            item {
                RocketSurfaceCard(cornerRadius = 22.dp) {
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
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.size(46.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.CalendarMonth,
                                            contentDescription = null,
                                            tint = RoyalBlue,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = strings.currentMonthBill,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = InkSecondary
                                    )
                                    Text(
                                        text = "৳${currentProfile.dueAmountBdt}",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = if (currentProfile.dueAmountBdt > 0L) StatusWarning else DeepNavy,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${strings.monthlyTariff}: ৳${currentProfile.monthlyFeeBdt} • ${currentProfile.billingCycle}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = InkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            RocketGradientButton(
                                onClick = onPayDueBill,
                                modifier = Modifier
                                    .weight(1.2f)
                                    .height(48.dp)
                            ) {
                                Text(strings.payNow, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onOpenBillTab,
                                border = BorderStroke(1.dp, CardBorderBlue),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = RoyalBlue),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text(strings.viewHistory, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        item {
            RocketSurfaceCard(cornerRadius = 22.dp) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = RoyalBlue,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.accountSummaryGuide,
                            style = MaterialTheme.typography.titleMedium,
                            color = DeepNavy,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OverviewMiniStatChip(
                            label = strings.verifiedBills,
                            value = paidPaymentsCount.toString(),
                            onClick = onOpenBillTab,
                            modifier = Modifier.weight(1f)
                        )
                        OverviewMiniStatChip(
                            label = strings.pendingAdmin,
                            value = pendingPaymentsCount.toString(),
                            onClick = onOpenBillTab,
                            modifier = Modifier.weight(1f)
                        )
                        OverviewMiniStatChip(
                            label = strings.openTickets,
                            value = openComplaintsCount.toString(),
                            onClick = onOpenComplaintsTab,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text(
                        text = strings.selfCareSteps,
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(6.dp)) }
    }
}

@Composable
private fun OverviewGreetingAndConnectionCard(
    profile: BillingProfile,
    syncedSubscriber: SyncedSubscriber?,
    ispTelemetry: IspTelemetrySnapshot,
    isOnlineSession: Boolean,
    rxDisplay: String,
    txDisplay: String,
    pingDisplay: String,
    onEditContact: () -> Unit,
    onOpenUsage: () -> Unit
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

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Greeting Header Card
        RocketSurfaceCard(cornerRadius = 20.dp) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = SoftBlueTint,
                        shape = CircleShape,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = RoyalBlue,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = strings.welcomeGreeting,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary
                        )
                        Text(
                            text = profile.customerName,
                            style = MaterialTheme.typography.titleMedium,
                            color = DeepNavy,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${strings.subscriberIdPrefix}: ${profile.subscriberId}",
                            style = MaterialTheme.typography.labelSmall,
                            color = RoyalBlue,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusPillBadge(label = statusLabel, accentColor = statusColor)
                    IconButton(
                        onClick = onEditContact,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("edit_contact_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = strings.editContact,
                            tint = RoyalBlue
                        )
                    }
                }
            }
        }

        // Electric Blue Connection Hero Card (matches mockup)
        val heroBrush = if (isOnlineSession) {
            Brush.linearGradient(listOf(RoyalBlue, ElectricBlue, DeepNavy))
        } else {
            Brush.linearGradient(listOf(Color(0xFF475569), DeepNavy))
        }
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = RoyalBlue,
            shadowElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .clickable(onClick = onOpenUsage)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .background(heroBrush)
                    .padding(horizontal = 16.dp, vertical = 16.dp)
            ) {
                Surface(
                    color = if (isOnlineSession) StatusSuccess else StatusError,
                    shape = CircleShape,
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isOnlineSession) Icons.Rounded.CheckCircle else Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = PureWhite,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (ispTelemetry.status) {
                            IspTelemetrySourceStatus.LIVE_ISP_PANEL -> strings.internetConnected
                            IspTelemetrySourceStatus.DISCONNECTED -> strings.internetDisconnected
                            IspTelemetrySourceStatus.STALE_DATA -> strings.dataSourceStale
                            IspTelemetrySourceStatus.UNKNOWN -> strings.dataSourceUnknown
                            IspTelemetrySourceStatus.UNAVAILABLE -> strings.dataSourceUnavailable
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${strings.packageLabel}: ${profile.packageName.ifBlank { "Rocket Broadband" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanAccent,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val ipText = ispTelemetry.liveIp.takeIf { it.isNotBlank() }
                        ?: syncedSubscriber?.ipAddress?.takeIf { it.isNotBlank() }
                    if (!ipText.isNullOrBlank()) {
                        Text(
                            text = "IP: $ipText" + (ispTelemetry.uptime.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""),
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = PureWhite.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.Wifi,
                    contentDescription = null,
                    tint = CyanAccent,
                    modifier = Modifier.size(34.dp)
                )
            }
        }

        // 3-Column Genuine ISP Telemetry Strip (Download | Upload | ISP Ping)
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
        val updatedLabel = IspTelemetryResolver.formatTimestampLabel(
            ispTelemetry.lastValidRateTimestampMs.takeIf { it > 0L } ?: ispTelemetry.measurementTimestampMs
        )
        RocketSurfaceCard(
            cornerRadius = 18.dp,
            onClick = onOpenUsage
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 12.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TelemetryMetricCell(
                        icon = Icons.Rounded.ArrowDownward,
                        value = rxDisplay,
                        label = strings.downloadLabel,
                        accent = StatusSuccess,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(36.dp)
                            .background(CardBorderBlue)
                    )
                    TelemetryMetricCell(
                        icon = Icons.Rounded.ArrowUpward,
                        value = txDisplay,
                        label = strings.uploadLabel,
                        accent = RoyalBlue,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(36.dp)
                            .background(CardBorderBlue)
                    )
                    TelemetryMetricCell(
                        icon = Icons.Rounded.Timer,
                        value = pingDisplay,
                        label = strings.ispPingTitle,
                        accent = ElectricBlue,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                ) {
                    StatusPillBadge(label = sourceBadgeLabel, accentColor = sourceBadgeColor)
                    if (updatedLabel.isNotBlank()) {
                        Text(
                            text = "${strings.lastUpdatedLabel}: $updatedLabel",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryMetricCell(
    icon: ImageVector,
    value: String,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.padding(horizontal = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            fontFamily = JetBrainsMonoFontFamily,
            style = MaterialTheme.typography.titleSmall,
            color = DeepNavy,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = InkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun OverviewQuickServiceCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = PureWhite,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, CardBorderBlue),
        modifier = modifier
            .shadow(
                elevation = 4.dp,
                shape = RoundedCornerShape(18.dp),
                ambientColor = RoyalBlue.copy(alpha = 0.08f)
            )
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Surface(
                color = SoftBlueTint,
                shape = CircleShape,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = RoyalBlue,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = DeepNavy,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun OverviewMiniStatChip(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = LightBackground,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, CardBorderBlue),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = RoyalBlue,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
