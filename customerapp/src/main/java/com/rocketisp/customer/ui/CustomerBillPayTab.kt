package com.rocketisp.customer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AddCard
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.IspPublicConfig
import com.rocketisp.customer.model.MfsGateway
import com.rocketisp.customer.model.MfsPayment
import com.rocketisp.customer.model.PaymentCategory
import com.rocketisp.customer.model.PaymentStatus
import com.rocketisp.customer.model.ScreenShareSession
import com.rocketisp.customer.ui.components.RocketSurfaceCard
import com.rocketisp.customer.ui.theme.CardBorderBlue
import com.rocketisp.customer.ui.theme.DeepNavy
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
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun CustomerBillPayTab(
    profileState: CustomerUiState<BillingProfile?>,
    currentProfile: BillingProfile?,
    ispConfig: IspPublicConfig?,
    paymentsState: CustomerUiState<List<MfsPayment>>,
    filteredPayments: List<MfsPayment>,
    selectedGateway: MfsGateway,
    gatewayFilter: MfsGateway?,
    screenShareSession: ScreenShareSession?,
    isScreenSharing: Boolean,
    onSelectGateway: (MfsGateway) -> Unit,
    onSetGatewayFilter: (MfsGateway?) -> Unit,
    onRefreshBilling: () -> Unit,
    onCopyMerchant: (String, String) -> Unit,
    onEditContact: () -> Unit,
    onOpenPaymentForm: () -> Unit,
    onSelectReceipt: (MfsPayment) -> Unit,
    onAcceptScreenShare: () -> Unit,
    onStopOrDeclineScreenShare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current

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

        item {
            when (profileState) {
                CustomerUiState.Loading -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp)
                    ) {
                        CircularProgressIndicator(color = RoyalBlue)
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
                        BillingDetailsHeroCard(
                            profile = profile,
                            onEditContact = onEditContact
                        )
                    }
                }
            }
        }

        item {
            MfsPaymentHubCard(
                selectedGateway = selectedGateway,
                profile = currentProfile,
                ispConfig = ispConfig,
                onSelectGateway = onSelectGateway,
                onCopyMerchant = onCopyMerchant,
                onOpenPaymentForm = onOpenPaymentForm
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.ReceiptLong,
                            contentDescription = null,
                            tint = RoyalBlue,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.paymentHistoryTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = DeepNavy,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "${filteredPayments.size} ${strings.recordsSuffix}",
                        style = MaterialTheme.typography.labelMedium,
                        color = InkSecondary
                    )
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = gatewayFilter == null,
                            onClick = { onSetGatewayFilter(null) },
                            label = { Text(strings.allFilter) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RoyalBlue,
                                selectedLabelColor = PureWhite,
                                containerColor = PureWhite,
                                labelColor = InkSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = gatewayFilter == null,
                                borderColor = CardBorderBlue
                            )
                        )
                    }
                    items(MfsGateway.entries) { gw ->
                        FilterChip(
                            selected = gatewayFilter == gw,
                            onClick = { onSetGatewayFilter(gw) },
                            label = { Text(gw.displayName) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = gw.brandColor,
                                selectedLabelColor = PureWhite,
                                containerColor = PureWhite,
                                labelColor = InkSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = gatewayFilter == gw,
                                borderColor = CardBorderBlue
                            )
                        )
                    }
                }
            }
        }

        when (paymentsState) {
            CustomerUiState.Loading -> {
                item {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp)
                    ) {
                        CircularProgressIndicator(color = RoyalBlue)
                    }
                }
            }

            is CustomerUiState.Error -> {
                item {
                    ErrorBannerCard(message = paymentsState.message, onRetry = onRefreshBilling)
                }
            }

            is CustomerUiState.Success -> {
                if (filteredPayments.isEmpty()) {
                    item {
                        RocketSurfaceCard(cornerRadius = 18.dp) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp)
                            ) {
                                Surface(
                                    color = SoftBlueTint,
                                    shape = CircleShape,
                                    modifier = Modifier.size(52.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.AccountBalanceWallet,
                                            contentDescription = null,
                                            tint = RoyalBlue,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = strings.noPaymentsTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = DeepNavy,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = strings.noPaymentsSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkSecondary
                                )
                            }
                        }
                    }
                } else {
                    items(filteredPayments, key = { it.id }) { payment ->
                        PaymentHistoryRow(
                            payment = payment,
                            onClick = { onSelectReceipt(payment) }
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun MfsPaymentHubCard(
    selectedGateway: MfsGateway,
    profile: BillingProfile?,
    ispConfig: IspPublicConfig?,
    onSelectGateway: (MfsGateway) -> Unit,
    onCopyMerchant: (gatewayName: String, number: String) -> Unit,
    onOpenPaymentForm: () -> Unit
) {
    val strings = LocalAppStrings.current
    val merchantNumber = ispConfig?.merchantNumberFor(selectedGateway)?.takeIf { it.isNotBlank() }
        ?: profile?.merchantNumberFor(selectedGateway).orEmpty()

    RocketSurfaceCard(cornerRadius = 22.dp) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.payViaMfsTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = DeepNavy,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = strings.selectMethodPrompt,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                MfsGateway.entries.forEach { gateway ->
                    val isSelected = gateway == selectedGateway
                    Surface(
                        color = if (isSelected) gateway.brandColor.copy(alpha = 0.08f) else LightBackground,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(66.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) gateway.brandColor else CardBorderBlue,
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clickable { onSelectGateway(gateway) }
                            .testTag("gateway_card_${gateway.name.lowercase()}")
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(gateway.brandColor)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = gateway.displayName,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isSelected) gateway.brandColor else DeepNavy,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            if (merchantNumber.isNotBlank()) {
                Surface(
                    color = SoftBlueTint,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, selectedGateway.brandColor.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${selectedGateway.displayName} ${strings.sendMoneyNumberLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkSecondary
                            )
                            Text(
                                text = merchantNumber,
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.titleMedium,
                                color = DeepNavy,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(
                            onClick = {
                                onCopyMerchant(selectedGateway.displayName, merchantNumber)
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy ${selectedGateway.displayName} number",
                                tint = RoyalBlue
                            )
                        }
                    }
                }
            }

            Button(
                onClick = onOpenPaymentForm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = selectedGateway.brandColor,
                    contentColor = PureWhite
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("submit_mfs_payment_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddCard,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${strings.submitTxnIdCta} (${selectedGateway.displayName})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun PaymentHistoryRow(
    payment: MfsPayment,
    onClick: () -> Unit
) {
    val strings = LocalAppStrings.current
    val gateway = MfsGateway.fromRaw(payment.gateway)
    val status = PaymentStatus.fromRaw(payment.status)
    val category = PaymentCategory.fromRaw(payment.paymentType)
    val dateLabel = remember(payment.createdAt) {
        val date = payment.createdAt?.toDate()
        if (date != null) SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(date) else "Pending sync"
    }
    val statusColor = when (status) {
        PaymentStatus.VERIFIED -> StatusSuccess
        PaymentStatus.REJECTED -> StatusError
        PaymentStatus.SUBMITTED -> StatusWarning
    }
    val statusIcon = when (status) {
        PaymentStatus.VERIFIED -> Icons.Rounded.CheckCircle
        PaymentStatus.REJECTED -> Icons.Rounded.Cancel
        PaymentStatus.SUBMITTED -> Icons.Rounded.Schedule
    }

    RocketSurfaceCard(
        cornerRadius = 18.dp,
        onClick = onClick,
        modifier = Modifier.testTag("payment_item_${payment.id}")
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = gateway.brandColor.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, gateway.brandColor.copy(alpha = 0.4f)),
                        modifier = Modifier.size(46.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = gateway.displayName.take(2).uppercase(),
                                style = MaterialTheme.typography.labelLarge,
                                color = gateway.brandColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Text(
                            text = "${gateway.displayName} • ${category.label}",
                            style = MaterialTheme.typography.titleMedium,
                            color = DeepNavy,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "TxnID: ${payment.transactionId} • ${payment.senderNumber}",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelMedium,
                            color = RoyalBlue,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${payment.billingMonth} • $dateLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "৳${payment.amountBdt}",
                        style = MaterialTheme.typography.titleMedium,
                        color = DeepNavy,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = statusIcon,
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = status.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (status == PaymentStatus.SUBMITTED) {
                Surface(
                    color = StatusWarningSoft,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = strings.waitingAdminVerify,
                        style = MaterialTheme.typography.labelSmall,
                        color = InkPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            } else if (status == PaymentStatus.REJECTED) {
                Surface(
                    color = StatusErrorSoft,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = payment.note.ifBlank { strings.rejectedByAdminFallback },
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusError,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
