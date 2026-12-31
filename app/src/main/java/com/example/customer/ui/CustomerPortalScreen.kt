package com.example.customer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AddCard
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.Verified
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.customer.SupportChatMessage
import com.example.ui.components.ProvideSafeTextToolbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.customer.BillingProfile
import com.example.customer.ComplaintCategory
import com.example.customer.ComplaintStatus
import com.example.customer.ConnectionStatus
import com.example.customer.CustomerComplaint
import com.example.customer.CustomerNetworkDiagnostics
import com.example.customer.CustomerPortalRepository
import com.example.customer.CustomerPortalViewModel
import com.example.customer.CustomerPppoeAuthHelper
import com.example.customer.CustomerUiState
import com.example.customer.IspPublicConfig
import com.example.customer.MfsGateway
import com.example.customer.MfsPayment
import com.example.customer.NetworkDiagnosticReport
import com.example.customer.PaymentCategory
import com.example.customer.PaymentStatus
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LightTextSecondary
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RocketBlue
import com.example.ui.theme.RocketCyan
import com.example.ui.theme.RocketNavy
import com.example.ui.theme.RocketNavyDeep
import com.example.ui.theme.RocketNavyElevated
import com.example.ui.theme.RocketNavySurface
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

enum class CustomerCareSection {
    OVERVIEW,
    BILL_PAY,
    COMPLAINTS
}

@Composable
fun CustomerPortalScreen(
    currentUserId: String,
    userDisplayName: String,
    userEmail: String,
    fallbackSubscriberKey: String = "",
    pendingPppoeCredentials: Pair<String, String>? = null,
    onClearPendingPppoeCredentials: () -> Unit = {},
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val viewModel: CustomerPortalViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(
                    this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                )
                CustomerPortalViewModel(
                    repository = CustomerPortalRepository(app),
                    currentUserId = currentUserId,
                    fallbackSubscriberKey = fallbackSubscriberKey
                )
            }
        }
    )

    val profileState by viewModel.billingProfileState.collectAsStateWithLifecycle()
    val ispConfig by viewModel.ispPublicConfig.collectAsStateWithLifecycle()
    val paymentsState by viewModel.paymentsState.collectAsStateWithLifecycle()
    val complaintsState by viewModel.complaintsState.collectAsStateWithLifecycle()
    val supportChatThread by viewModel.supportChatThread.collectAsStateWithLifecycle()
    val supportChatMessages by viewModel.supportChatMessages.collectAsStateWithLifecycle()
    val isChatSending by viewModel.isChatSending.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val selectedGateway by viewModel.selectedGateway.collectAsStateWithLifecycle()
    val gatewayFilter by viewModel.gatewayFilter.collectAsStateWithLifecycle()
    val complaintFilter by viewModel.complaintFilter.collectAsStateWithLifecycle()

    var activeSection by rememberSaveable { mutableStateOf(CustomerCareSection.OVERVIEW) }
    var showProfileDialog by remember { mutableStateOf(false) }
    var showLinkPppoeDialog by remember { mutableStateOf(false) }
    var showPaymentDialog by remember { mutableStateOf(false) }
    var showComplaintDialog by remember { mutableStateOf(false) }
    var showLiveChatDialog by remember { mutableStateOf(false) }
    var complaintPrefillCategory by remember { mutableStateOf(ComplaintCategory.CONNECTION_DOWN) }
    var complaintPrefillSubject by remember { mutableStateOf("") }
    var complaintPrefillDescription by remember { mutableStateOf("") }
    var selectedReceipt by remember { mutableStateOf<MfsPayment?>(null) }
    var selectedComplaint by remember { mutableStateOf<CustomerComplaint?>(null) }
    val unreadChatCount = (supportChatThread?.unreadForCustomer ?: 0L).toInt().coerceAtLeast(0)

    var diagnosticReport by remember { mutableStateOf<NetworkDiagnosticReport?>(null) }
    var isRunningDiagnostics by remember { mutableStateOf(false) }

    val runDiagnosticsCheck: () -> Unit = {
        if (!isRunningDiagnostics) {
            isRunningDiagnostics = true
            scope.launch {
                diagnosticReport = CustomerNetworkDiagnostics.runFullCheck(context)
                isRunningDiagnostics = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (diagnosticReport == null) {
            isRunningDiagnostics = true
            diagnosticReport = CustomerNetworkDiagnostics.runFullCheck(context)
            isRunningDiagnostics = false
        }
    }

    BackHandler(enabled = activeSection != CustomerCareSection.OVERVIEW) {
        activeSection = CustomerCareSection.OVERVIEW
    }

    LaunchedEffect(viewModel) {
        viewModel.feedback.collect { message ->
            onShowMessage(message)
        }
    }

    LaunchedEffect(pendingPppoeCredentials, profileState) {
        val creds = pendingPppoeCredentials ?: return@LaunchedEffect
        if (profileState is CustomerUiState.Loading) return@LaunchedEffect
        val existingProfile = (profileState as? CustomerUiState.Success)?.data
        onClearPendingPppoeCredentials()
        if (creds.first.isNotBlank() && creds.second.isNotBlank()) {
            viewModel.linkPppoeAccount(
                pppoeUsername = creds.first,
                pppoePassword = creds.second,
                existingProfile = existingProfile
            )
        }
    }

    val currentProfile = (profileState as? CustomerUiState.Success)?.data
    val allPayments = (paymentsState as? CustomerUiState.Success)?.data.orEmpty()
    val allComplaints = (complaintsState as? CustomerUiState.Success)?.data.orEmpty()
    val filteredPayments = remember(allPayments, gatewayFilter) {
        if (gatewayFilter == null) allPayments
        else allPayments.filter { MfsGateway.fromRaw(it.gateway) == gatewayFilter }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RocketNavy)
            .testTag("customer_portal_screen")
    ) {
        CustomerPortalHeader(
            userDisplayName = currentProfile?.customerName?.takeIf { it.isNotBlank() }
                ?: userDisplayName.ifBlank { userEmail.ifBlank { "Rocket Subscriber" } },
            subtitle = currentProfile?.subscriberId?.takeIf { it.isNotBlank() }
                ?.let { "ID/IP: $it" }
                ?: userEmail,
            onRefresh = viewModel::refreshBillingData,
            onSignOut = {
                scope.launch {
                    CustomerPppoeAuthHelper.signOutCustomer(context)
                    onShowMessage("Signed out of Customer Care Portal")
                }
            }
        )

        CustomerSectionBar(
            activeSection = activeSection,
            onSelectSection = { activeSection = it }
        )

        when (activeSection) {
            CustomerCareSection.OVERVIEW -> {
                CustomerOverviewSection(
                    profileState = profileState,
                    ispConfig = ispConfig,
                    payments = allPayments,
                    complaints = allComplaints,
                    unreadChatCount = unreadChatCount,
                    diagnosticReport = diagnosticReport,
                    isRunningDiagnostics = isRunningDiagnostics,
                    onRunDiagnostics = runDiagnosticsCheck,
                    onRefreshBilling = viewModel::refreshBillingData,
                    onLinkPppoeAccount = { showLinkPppoeDialog = true },
                    onSetupOrEditProfile = { showProfileDialog = true },
                    onPayDueBill = {
                        activeSection = CustomerCareSection.BILL_PAY
                        showPaymentDialog = true
                    },
                    onOpenBillTab = { activeSection = CustomerCareSection.BILL_PAY },
                    onOpenComplaint = { category, subject, description ->
                        complaintPrefillCategory = category
                        complaintPrefillSubject = subject
                        complaintPrefillDescription = description
                        activeSection = CustomerCareSection.COMPLAINTS
                        showComplaintDialog = true
                    },
                    onOpenComplaintsTab = { activeSection = CustomerCareSection.COMPLAINTS },
                    onOpenLiveChat = {
                        viewModel.markSupportChatRead()
                        showLiveChatDialog = true
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            CustomerCareSection.BILL_PAY -> {
                CustomerBillPaySection(
                    profileState = profileState,
                    currentProfile = currentProfile,
                    ispConfig = ispConfig,
                    paymentsState = paymentsState,
                    filteredPayments = filteredPayments,
                    selectedGateway = selectedGateway,
                    gatewayFilter = gatewayFilter,
                    onSelectGateway = viewModel::selectGateway,
                    onSetGatewayFilter = viewModel::setGatewayFilter,
                    onRefreshBilling = viewModel::refreshBillingData,
                    onCopyMerchant = { label, number ->
                        copyTextToClipboard(context, label, number)
                        onShowMessage("Copied $label number: $number")
                    },
                    onLinkPppoeAccount = { showLinkPppoeDialog = true },
                    onEditProfile = { showProfileDialog = true },
                    onOpenPaymentForm = { showPaymentDialog = true },
                    onSelectReceipt = { selectedReceipt = it },
                    modifier = Modifier.weight(1f)
                )
            }

            CustomerCareSection.COMPLAINTS -> {
                CustomerComplaintsTab(
                    profile = currentProfile,
                    complaintsState = complaintsState,
                    statusFilter = complaintFilter,
                    unreadChatCount = unreadChatCount,
                    onSelectFilter = viewModel::setComplaintFilter,
                    onOpenNewComplaint = {
                        complaintPrefillCategory = ComplaintCategory.CONNECTION_DOWN
                        complaintPrefillSubject = ""
                        complaintPrefillDescription = ""
                        showComplaintDialog = true
                    },
                    onOpenLiveChat = {
                        viewModel.markSupportChatRead()
                        showLiveChatDialog = true
                    },
                    onSelectComplaint = { selectedComplaint = it },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (showLinkPppoeDialog) {
        LinkPppoeAccountDialog(
            isBusy = isBusy,
            initialUsername = currentProfile?.subscriberId.orEmpty(),
            onLink = { pppoeUser, pppoePass ->
                viewModel.linkPppoeAccount(
                    pppoeUsername = pppoeUser,
                    pppoePassword = pppoePass,
                    existingProfile = currentProfile,
                    onSuccess = { showLinkPppoeDialog = false }
                )
            },
            onDismiss = { showLinkPppoeDialog = false }
        )
    }

    if (showProfileDialog) {
        BillingProfileDialog(
            existingProfile = currentProfile,
            defaultName = userDisplayName,
            isBusy = isBusy,
            onSave = { name, subId, phone, pkg, fee, due, cycle, status, bkash, nagad, rocket ->
                viewModel.saveBillingProfile(
                    existingProfile = currentProfile,
                    customerName = name,
                    subscriberId = subId,
                    phoneNumber = phone,
                    packageName = pkg,
                    monthlyFeeText = fee,
                    dueAmountText = due,
                    billingCycle = cycle,
                    connectionStatus = status,
                    bkashMerchantNumber = bkash,
                    nagadMerchantNumber = nagad,
                    rocketMerchantNumber = rocket,
                    onSuccess = { showProfileDialog = false }
                )
            },
            onDismiss = { showProfileDialog = false }
        )
    }

    if (showPaymentDialog) {
        SubmitPaymentDialog(
            initialGateway = selectedGateway,
            profile = currentProfile,
            ispConfig = ispConfig,
            isBusy = isBusy,
            onCopyMerchantNumber = { label, number ->
                copyTextToClipboard(context, label, number)
                onShowMessage("Copied $label number: $number")
            },
            onSubmit = { subId, gw, amount, trx, sender, month, type, note ->
                viewModel.submitPayment(
                    subscriberId = subId,
                    gateway = gw,
                    amountText = amount,
                    transactionId = trx,
                    senderNumber = sender,
                    billingMonth = month,
                    paymentType = type,
                    note = note,
                    onSuccess = { showPaymentDialog = false }
                )
            },
            onDismiss = { showPaymentDialog = false }
        )
    }

    selectedReceipt?.let { receipt ->
        PaymentReceiptDialog(
            payment = receipt,
            isBusy = isBusy,
            onCopyTrxId = { trx ->
                copyTextToClipboard(context, "TxnID", trx)
                onShowMessage("Copied TxnID: $trx")
            },
            onShareReceipt = { paid ->
                sharePaymentReceipt(context, paid, onShowMessage)
            },
            onDelete = {
                viewModel.deleteSubmittedPayment(receipt.id) {
                    selectedReceipt = null
                }
            },
            onDismiss = { selectedReceipt = null }
        )
    }

    if (showComplaintDialog) {
        SubmitComplaintDialog(
            profile = currentProfile,
            prefilledSubscriberId = currentProfile?.subscriberId.orEmpty(),
            isBusy = isBusy,
            initialCategory = complaintPrefillCategory,
            initialSubject = complaintPrefillSubject,
            initialDescription = complaintPrefillDescription,
            onSubmit = { subId, phone, category, priority, subject, description ->
                viewModel.submitComplaint(
                    subscriberId = subId,
                    phoneNumber = phone,
                    category = category,
                    priority = priority,
                    subject = subject,
                    description = description,
                    onSuccess = { showComplaintDialog = false }
                )
            },
            onDismiss = { showComplaintDialog = false }
        )
    }

    selectedComplaint?.let { ticket ->
        ComplaintDetailDialog(
            complaint = ticket,
            isBusy = isBusy,
            onResolve = {
                viewModel.resolveComplaint(ticket.id) {
                    selectedComplaint = null
                }
            },
            onDelete = {
                viewModel.deleteOpenComplaint(ticket.id) {
                    selectedComplaint = null
                }
            },
            onDismiss = { selectedComplaint = null }
        )
    }
    if (showLiveChatDialog) {
        CustomerLiveChatDialog(
            subscriberId = currentProfile?.subscriberId?.takeIf { it.isNotBlank() } ?: userDisplayName,
            messages = supportChatMessages,
            isSending = isChatSending,
            onSendMessage = viewModel::sendSupportChatMessage,
            onDismiss = { showLiveChatDialog = false }
        )
    }
}

@Composable
private fun CustomerPortalHeader(
    userDisplayName: String,
    subtitle: String,
    onRefresh: () -> Unit,
    onSignOut: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .background(RocketNavyDeep)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.customer_portal_title),
                style = MaterialTheme.typography.titleLarge,
                color = PureWhite,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (subtitle.isNotBlank()) "$userDisplayName • $subtitle" else userDisplayName,
                style = MaterialTheme.typography.labelSmall,
                color = RocketCyan,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(
            onClick = onRefresh,
            modifier = Modifier
                .size(48.dp)
                .testTag("customer_refresh_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = "Refresh Billing & Tariff",
                tint = RocketCyan
            )
        }

        IconButton(
            onClick = onSignOut,
            modifier = Modifier
                .size(48.dp)
                .testTag("customer_signout_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Logout,
                contentDescription = stringResource(R.string.customer_signout),
                tint = PureWhite
            )
        }
    }
}

@Composable
private fun CustomerSectionBar(
    activeSection: CustomerCareSection,
    onSelectSection: (CustomerCareSection) -> Unit
) {
    Surface(
        color = RocketNavyDeep,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            SectionPill(
                label = stringResource(R.string.customer_tab_overview),
                icon = Icons.Rounded.Person,
                selected = activeSection == CustomerCareSection.OVERVIEW,
                onClick = { onSelectSection(CustomerCareSection.OVERVIEW) },
                testTag = "customer_tab_overview",
                modifier = Modifier.weight(1f)
            )
            SectionPill(
                label = stringResource(R.string.customer_tab_bill_pay),
                icon = Icons.Rounded.ReceiptLong,
                selected = activeSection == CustomerCareSection.BILL_PAY,
                onClick = { onSelectSection(CustomerCareSection.BILL_PAY) },
                testTag = "customer_tab_bill_pay",
                modifier = Modifier.weight(1f)
            )
            SectionPill(
                label = stringResource(R.string.customer_tab_complaints),
                icon = Icons.Rounded.SupportAgent,
                selected = activeSection == CustomerCareSection.COMPLAINTS,
                onClick = { onSelectSection(CustomerCareSection.COMPLAINTS) },
                testTag = "customer_tab_complaints",
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SectionPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) RocketBlue else RocketNavySurface,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = 1.dp,
                color = if (selected) RocketCyan.copy(alpha = 0.65f) else RocketNavyElevated,
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) PureWhite else LightTextSecondary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) PureWhite else LightTextSecondary,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CustomerOverviewSection(
    profileState: CustomerUiState<BillingProfile?>,
    ispConfig: IspPublicConfig?,
    payments: List<MfsPayment>,
    complaints: List<CustomerComplaint>,
    unreadChatCount: Int,
    diagnosticReport: NetworkDiagnosticReport?,
    isRunningDiagnostics: Boolean,
    onRunDiagnostics: () -> Unit,
    onRefreshBilling: () -> Unit,
    onLinkPppoeAccount: () -> Unit,
    onSetupOrEditProfile: () -> Unit,
    onPayDueBill: () -> Unit,
    onOpenBillTab: () -> Unit,
    onOpenComplaint: (ComplaintCategory, String, String) -> Unit,
    onOpenComplaintsTab: () -> Unit,
    onOpenLiveChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    val openComplaintsCount = remember(complaints) {
        complaints.count { ComplaintStatus.fromRaw(it.status) != ComplaintStatus.RESOLVED }
    }
    val paidPaymentsCount = remember(payments) {
        payments.count { PaymentStatus.fromRaw(it.status) == PaymentStatus.VERIFIED }
    }
    val pendingPaymentsCount = remember(payments) {
        payments.count { PaymentStatus.fromRaw(it.status) == PaymentStatus.SUBMITTED }
    }
    val currentPkg = (profileState as? CustomerUiState.Success)?.data?.packageName.orEmpty()

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.fillMaxSize()
    ) {
        if (!ispConfig?.supportNotice.isNullOrBlank()) {
            item {
                Surface(
                    color = RocketBlue.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, RocketCyan.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = RocketCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = ispConfig?.supportNotice.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = PureWhite
                        )
                    }
                }
            }
        }

        item {
            when (profileState) {
                CustomerUiState.Loading -> {
                    Surface(
                        color = RocketNavySurface,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                        ) {
                            CircularProgressIndicator(color = RocketCyan)
                        }
                    }
                }

                is CustomerUiState.Error -> {
                    ErrorBannerCard(
                        message = profileState.message,
                        onRetry = onRefreshBilling
                    )
                }

                is CustomerUiState.Success -> {
                    val profile = profileState.data
                    if (profile == null) {
                        EmptyBillingProfileCard(
                            onLinkPppoeAccount = onLinkPppoeAccount,
                            onSetupManual = onSetupOrEditProfile
                        )
                    } else {
                        BillingDetailsHeroCard(
                            profile = profile,
                            onLinkOrSwitchPppoe = onLinkPppoeAccount,
                            onEdit = onSetupOrEditProfile
                        )
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Customer Services",
                    style = MaterialTheme.typography.titleMedium,
                    color = PureWhite,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    QuickServiceTile(
                        title = "Pay & Verify Bill",
                        subtitle = if (pendingPaymentsCount > 0) {
                            "$pendingPaymentsCount pending verify"
                        } else {
                            "bKash • Nagad • Rocket"
                        },
                        icon = Icons.Rounded.AccountBalanceWallet,
                        onClick = onPayDueBill,
                        testTag = "overview_pay_bill_card",
                        modifier = Modifier.weight(1f)
                    )
                    QuickServiceTile(
                        title = "Complaints",
                        subtitle = if (openComplaintsCount > 0) {
                            "$openComplaintsCount open tickets"
                        } else {
                            "Report line or speed issue"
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
                    QuickServiceTile(
                        title = stringResource(R.string.customer_package_change_title),
                        subtitle = if (currentPkg.isNotBlank()) {
                            "Current: $currentPkg"
                        } else {
                            stringResource(R.string.customer_package_change_subtitle)
                        },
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
                    QuickServiceTile(
                        title = stringResource(R.string.customer_line_check_tile_title),
                        subtitle = diagnosticReport?.let {
                            if (it.serverReachable && it.portalLatencyMs != null) {
                                "${it.transportLabel} • ${it.portalLatencyMs} ms"
                            } else {
                                it.transportLabel
                            }
                        } ?: stringResource(R.string.customer_line_check_tile_subtitle),
                        icon = Icons.Rounded.NetworkCheck,
                        onClick = onRunDiagnostics,
                        testTag = "overview_diagnostics_tile",
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    QuickServiceTile(
                        title = "Live Chat",
                        subtitle = if (unreadChatCount > 0) {
                            "$unreadChatCount new message(s) from Admin"
                        } else {
                            "Chat directly with ISP Admin"
                        },
                        icon = Icons.AutoMirrored.Rounded.Chat,
                        onClick = onOpenLiveChat,
                        testTag = "overview_live_chat_tile",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            ConnectionDiagnosticsCard(
                report = diagnosticReport,
                isRunning = isRunningDiagnostics,
                onRunCheck = onRunDiagnostics,
                onReportIssue = { report ->
                    val diagNote = buildString {
                        appendLine("Network Check Summary:")
                        if (report != null) {
                            appendLine("- Transport: ${report.transportLabel}")
                            appendLine("- Validated Internet: ${report.isValidated}")
                            appendLine("- ISP Server Ping: ${report.portalLatencyMs?.let { "${it}ms (HTTP ${report.portalHttpCode})" } ?: (report.errorDetail ?: "Unreachable")}")
                            if (report.dnsServers.isNotEmpty()) {
                                append("- DNS: ${report.dnsServers.joinToString(", ")}")
                            }
                        }
                    }
                    onOpenComplaint(
                        ComplaintCategory.CONNECTION_DOWN,
                        "Line / Connection Issue",
                        diagNote
                    )
                }
            )
        }

        item {
            Surface(
                color = RocketNavySurface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, RocketNavyElevated, RoundedCornerShape(18.dp))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = RocketCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Account Activity & Self-Care Guide",
                            style = MaterialTheme.typography.titleMedium,
                            color = PureWhite,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MiniStatChip(
                            label = "Paid Receipts",
                            value = paidPaymentsCount.toString(),
                            onClick = onOpenBillTab,
                            modifier = Modifier.weight(1f)
                        )
                        MiniStatChip(
                            label = "Open Tickets",
                            value = openComplaintsCount.toString(),
                            onClick = onOpenComplaintsTab,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text(
                        text = "• Send Money via bKash, Nagad, or Rocket and submit your TxnID + Account Number in Bill & Pay. Your due clears automatically once ISP Admin verifies.\n• Use Complaints to report fiber LOS red light, slow speed, or package upgrades.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }
}

@Composable
private fun ConnectionDiagnosticsCard(
    report: NetworkDiagnosticReport?,
    isRunning: Boolean,
    onRunCheck: () -> Unit,
    onReportIssue: (NetworkDiagnosticReport?) -> Unit
) {
    Surface(
        color = RocketNavySurface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, RocketNavyElevated, RoundedCornerShape(18.dp))
            .testTag("customer_diagnostics_card")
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
                    Icon(
                        imageVector = Icons.Rounded.NetworkCheck,
                        contentDescription = null,
                        tint = RocketCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.customer_diagnostics_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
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
                            color = RocketCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.customer_diagnostics_refresh_cd),
                            tint = RocketCyan
                        )
                    }
                }
            }

            if (report == null) {
                Text(
                    text = stringResource(R.string.customer_diagnostics_checking),
                    style = MaterialTheme.typography.bodySmall,
                    color = LightTextSecondary
                )
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        color = RocketNavyDeep,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "Transport",
                                style = MaterialTheme.typography.labelSmall,
                                color = LightTextSecondary
                            )
                            Text(
                                text = report.transportLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (report.isConnected) StatusSuccess else StatusError,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (report.isValidated) "Internet Validated" else "Check Router/WAN",
                                style = MaterialTheme.typography.labelSmall,
                                color = LightTextSecondary
                            )
                        }
                    }

                    Surface(
                        color = RocketNavyDeep,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "ISP Server Ping",
                                style = MaterialTheme.typography.labelSmall,
                                color = LightTextSecondary
                            )
                            Text(
                                text = report.portalLatencyMs?.let { "${it} ms" }
                                    ?: if (isRunning) "Testing…" else "Unreachable",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (report.serverReachable) StatusSuccess else StatusWarning,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = report.portalHttpCode?.let { "HTTPS $it" }
                                    ?: (report.errorDetail ?: "rocketinternet.ispdigital.cloud"),
                                style = MaterialTheme.typography.labelSmall,
                                color = LightTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (report.dnsServers.isNotEmpty() || report.interfaceName.isNotBlank()) {
                    Text(
                        text = buildString {
                            if (report.interfaceName.isNotBlank()) {
                                append("Interface: ${report.interfaceName}")
                            }
                            if (report.dnsServers.isNotEmpty()) {
                                if (isNotEmpty()) append(" • ")
                                append("DNS: ${report.dnsServers.take(2).joinToString(", ")}")
                            }
                        },
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = LightTextSecondary
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onRunCheck,
                        enabled = !isRunning,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text("Run Live Test", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onReportIssue(report) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = PureWhite),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("customer_diagnostics_report_button")
                    ) {
                        Text("Report Issue", maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickServiceTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = RocketNavySurface,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, RocketBlue.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Surface(
                color = RocketBlue.copy(alpha = 0.25f),
                shape = CircleShape,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = RocketCyan,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = LightTextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MiniStatChip(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = RocketNavyDeep,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = RocketCyan,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = LightTextSecondary
            )
        }
    }
}

@Composable
private fun CustomerBillPaySection(
    profileState: CustomerUiState<BillingProfile?>,
    currentProfile: BillingProfile?,
    ispConfig: IspPublicConfig?,
    paymentsState: CustomerUiState<List<MfsPayment>>,
    filteredPayments: List<MfsPayment>,
    selectedGateway: MfsGateway,
    gatewayFilter: MfsGateway?,
    onSelectGateway: (MfsGateway) -> Unit,
    onSetGatewayFilter: (MfsGateway?) -> Unit,
    onRefreshBilling: () -> Unit,
    onCopyMerchant: (String, String) -> Unit,
    onLinkPppoeAccount: () -> Unit,
    onEditProfile: () -> Unit,
    onOpenPaymentForm: () -> Unit,
    onSelectReceipt: (MfsPayment) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.fillMaxSize()
    ) {
        item {
            when (profileState) {
                CustomerUiState.Loading -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp)
                    ) {
                        CircularProgressIndicator(color = RocketCyan)
                    }
                }

                is CustomerUiState.Error -> ErrorBannerCard(
                    message = profileState.message,
                    onRetry = onRefreshBilling
                )
                is CustomerUiState.Success -> {
                    val profile = profileState.data
                    if (profile == null) {
                        EmptyBillingProfileCard(
                            onLinkPppoeAccount = onLinkPppoeAccount,
                            onSetupManual = onEditProfile
                        )
                    } else {
                        BillingDetailsHeroCard(
                            profile = profile,
                            onLinkOrSwitchPppoe = onLinkPppoeAccount,
                            onEdit = onEditProfile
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
                            tint = RocketCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.customer_payment_history),
                            style = MaterialTheme.typography.titleMedium,
                            color = PureWhite,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "${filteredPayments.size} records",
                        style = MaterialTheme.typography.labelMedium,
                        color = LightTextSecondary
                    )
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = gatewayFilter == null,
                            onClick = { onSetGatewayFilter(null) },
                            label = { Text("All") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RocketBlue,
                                selectedLabelColor = PureWhite,
                                containerColor = RocketNavySurface,
                                labelColor = LightTextSecondary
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
                                containerColor = RocketNavySurface,
                                labelColor = LightTextSecondary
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
                        CircularProgressIndicator(color = RocketCyan)
                    }
                }
            }

            is CustomerUiState.Error -> {
                item {
                    Text(
                        text = paymentsState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = StatusError
                    )
                }
            }

            is CustomerUiState.Success -> {
                if (filteredPayments.isEmpty()) {
                    item {
                        Surface(
                            color = RocketNavySurface,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, RocketNavyElevated, RoundedCornerShape(16.dp))
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AccountBalanceWallet,
                                    contentDescription = null,
                                    tint = RocketCyan,
                                    modifier = Modifier.size(32.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = stringResource(R.string.customer_no_payments_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PureWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.customer_no_payments_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LightTextSecondary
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
private fun ErrorBannerCard(
    message: String,
    onRetry: (() -> Unit)? = null
) {
    Surface(
        color = StatusError.copy(alpha = 0.16f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, StatusError.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(14.dp)
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = PureWhite,
                modifier = Modifier.weight(1f)
            )
            if (onRetry != null) {
                Spacer(modifier = Modifier.width(10.dp))
                OutlinedButton(
                    onClick = onRetry,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                    modifier = Modifier.height(44.dp)
                ) {
                    Text("Retry")
                }
            }
        }
    }
}

@Composable
private fun CustomerLiveChatDialog(
    subscriberId: String,
    messages: List<SupportChatMessage>,
    isSending: Boolean,
    onSendMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val timeFormat = remember { SimpleDateFormat("hh:mm a", Locale.US) }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ProvideSafeTextToolbar {
            Surface(
                color = RocketNavy,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .fillMaxHeight(0.84f)
                    .border(1.dp, RocketCyan.copy(alpha = 0.5f), RoundedCornerShape(22.dp))
                    .testTag("customer_live_chat_dialog")
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(RocketNavyDeep)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "ISP Admin Live Chat",
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Connected ID/IP: $subscriberId",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = RocketCyan
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("customer_chat_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close Live Chat",
                                tint = PureWhite
                            )
                        }
                    }

                    HorizontalDivider(color = RocketNavyElevated)

                    if (messages.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(24.dp)
                        ) {
                            Text(
                                text = "Send a message below to chat directly with your ISP Admin.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = LightTextSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            items(messages, key = { it.id.ifBlank { "${it.senderUid}_${it.text.hashCode()}_${it.createdAt?.seconds ?: 0L}" } }) { msg ->
                                val isCustomerMsg = msg.senderRole.equals("CUSTOMER", ignoreCase = true)
                                Row(
                                    horizontalArrangement = if (isCustomerMsg) Arrangement.End else Arrangement.Start,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Surface(
                                        color = if (isCustomerMsg) RocketBlue else RocketNavySurface,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier
                                            .fillMaxWidth(0.84f)
                                            .border(
                                                1.dp,
                                                if (isCustomerMsg) RocketCyan.copy(alpha = 0.4f) else RocketNavyElevated,
                                                RoundedCornerShape(16.dp)
                                            )
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                            Text(
                                                text = if (isCustomerMsg) "You" else "ISP Support Admin",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isCustomerMsg) RocketCyan else StatusSuccess,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = msg.text,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = PureWhite
                                            )
                                            msg.createdAt?.toDate()?.let { date ->
                                                Spacer(modifier = Modifier.height(3.dp))
                                                Text(
                                                    text = timeFormat.format(date),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = LightTextSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = RocketNavyElevated)

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(RocketNavyDeep)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { if (it.length <= 1000) draft = it },
                            placeholder = { Text("Message ISP Admin...", color = LightTextSecondary) },
                            maxLines = 3,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = RocketNavySurface,
                                unfocusedContainerColor = RocketNavySurface,
                                focusedBorderColor = RocketCyan,
                                unfocusedBorderColor = RocketNavyElevated,
                                focusedTextColor = PureWhite,
                                unfocusedTextColor = PureWhite,
                                cursorColor = RocketCyan
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("customer_chat_message_input")
                        )
                        Button(
                            onClick = {
                                val textToSend = draft.trim()
                                if (textToSend.isNotEmpty()) {
                                    onSendMessage(textToSend)
                                    draft = ""
                                }
                            },
                            enabled = !isSending && draft.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
                            modifier = Modifier
                                .height(52.dp)
                                .testTag("customer_chat_send_button")
                        ) {
                            if (isSending) {
                                CircularProgressIndicator(color = PureWhite, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            } else {
                                Icon(imageVector = Icons.AutoMirrored.Rounded.Send, contentDescription = "Send Chat")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyBillingProfileCard(
    onLinkPppoeAccount: () -> Unit,
    onSetupManual: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = RocketNavySurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, RocketBlue.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Router,
                    contentDescription = null,
                    tint = RocketCyan,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.customer_setup_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = PureWhite,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = stringResource(R.string.customer_setup_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = LightTextSecondary
            )
            Button(
                onClick = onLinkPppoeAccount,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RocketBlue,
                    contentColor = PureWhite
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("link_pppoe_account_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Link,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.customer_setup_button))
            }
            OutlinedButton(
                onClick = onSetupManual,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("setup_billing_profile_button")
            ) {
                Text("Or Enter Details Manually")
            }
        }
    }
}

@Composable
private fun BillingDetailsHeroCard(
    profile: BillingProfile,
    onLinkOrSwitchPppoe: () -> Unit,
    onEdit: () -> Unit
) {
    val status = ConnectionStatus.fromRaw(profile.connectionStatus)
    val statusColor = when (status) {
        ConnectionStatus.ACTIVE -> StatusSuccess
        ConnectionStatus.DUE -> StatusWarning
        ConnectionStatus.SUSPENDED -> StatusError
        ConnectionStatus.EXPIRED -> StatusWarning
        ConnectionStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val isMainPanelSynced = profile.linkedSubscriberKey.isNotBlank()

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = RocketNavySurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, RocketBlue.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.linearGradient(
                        listOf(RocketNavySurface, RocketNavyElevated)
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
                        text = "ID/IP (PPPoE): ${profile.subscriberId} • ${profile.packageName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = RocketCyan
                    )
                    if (isMainPanelSynced) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Verified,
                                contentDescription = null,
                                tint = StatusSuccess,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Synced with Main Panel",
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusSuccess
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = statusColor.copy(alpha = 0.18f),
                        shape = CircleShape,
                        modifier = Modifier.border(
                            1.dp,
                            statusColor.copy(alpha = 0.6f),
                            CircleShape
                        )
                    ) {
                        Text(
                            text = status.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = statusColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = if (isMainPanelSynced) onLinkOrSwitchPppoe else onEdit,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("edit_billing_profile_button")
                    ) {
                        Icon(
                            imageVector = if (isMainPanelSynced) Icons.Rounded.Link else Icons.Rounded.Edit,
                            contentDescription = if (isMainPanelSynced) "Switch PPPoE Account" else "Edit Billing Details",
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
                    color = RocketNavyDeep.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Current Due",
                            style = MaterialTheme.typography.labelSmall,
                            color = LightTextSecondary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "৳${profile.dueAmountBdt}",
                            style = MaterialTheme.typography.headlineSmall,
                            color = if (profile.dueAmountBdt > 0L) StatusWarning else StatusSuccess,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    color = RocketNavyDeep.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Monthly Tariff",
                            style = MaterialTheme.typography.labelSmall,
                            color = LightTextSecondary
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
                    style = MaterialTheme.typography.bodyMedium,
                    color = LightTextSecondary
                )
                if (profile.phoneNumber.isNotBlank()) {
                    Text(
                        text = profile.phoneNumber,
                        style = MaterialTheme.typography.labelMedium,
                        color = LightTextSecondary
                    )
                }
            }
        }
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
    val merchantNumber = ispConfig?.merchantNumberFor(selectedGateway)?.takeIf { it.isNotBlank() }
        ?: profile?.merchantNumberFor(selectedGateway).orEmpty()

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = RocketNavySurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, RocketNavyElevated, RoundedCornerShape(22.dp))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.customer_pay_mfs_title),
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite,
                fontWeight = FontWeight.Bold
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                MfsGateway.entries.forEach { gateway ->
                    val isSelected = gateway == selectedGateway
                    Surface(
                        color = if (isSelected) gateway.accentSurface else RocketNavyDeep,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) gateway.brandColor else RocketNavyElevated,
                                shape = RoundedCornerShape(14.dp)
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
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(gateway.brandColor)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = gateway.displayName,
                                style = MaterialTheme.typography.labelLarge,
                                color = PureWhite,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            Surface(
                color = RocketNavyDeep,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        selectedGateway.brandColor.copy(alpha = 0.45f),
                        RoundedCornerShape(14.dp)
                    )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = selectedGateway.instructions,
                        style = MaterialTheme.typography.bodyMedium,
                        color = LightTextSecondary
                    )

                    if (merchantNumber.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(RocketNavySurface, RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Column {
                                Text(
                                    text = "${selectedGateway.displayName} Send Money No.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LightTextSecondary
                                )
                                Text(
                                    text = merchantNumber,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PureWhite,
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
                                    tint = RocketCyan
                                )
                            }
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
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("submit_mfs_payment_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddCard,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Send Money & Submit ${selectedGateway.displayName} TxnID",
                    style = MaterialTheme.typography.labelLarge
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

    Surface(
        color = RocketNavySurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, RocketNavyElevated, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("payment_item_${payment.id}")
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
                        color = gateway.accentSurface,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .size(46.dp)
                            .border(1.dp, gateway.brandColor.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = gateway.displayName.take(2).uppercase(),
                                style = MaterialTheme.typography.labelLarge,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Text(
                            text = "${gateway.displayName} • ${category.label}",
                            style = MaterialTheme.typography.titleMedium,
                            color = PureWhite,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "TxnID: ${payment.transactionId} • ${payment.senderNumber}",
                            style = MaterialTheme.typography.labelMedium,
                            color = RocketCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${payment.billingMonth} • $dateLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = LightTextSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "৳${payment.amountBdt}",
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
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
                            color = statusColor
                        )
                    }
                }
            }

            if (status == PaymentStatus.SUBMITTED) {
                Surface(
                    color = StatusWarning.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Waiting for ISP Admin TxnID verification to clear your Due Balance.",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusWarning,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            } else if (status == PaymentStatus.REJECTED) {
                Surface(
                    color = StatusError.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (payment.note.isNotBlank()) {
                            "Rejected: ${payment.note}"
                        } else {
                            "Rejected by Admin. Tap to remove or re-submit with valid TxnID."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusError,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

private fun sharePaymentReceipt(
    context: Context,
    payment: MfsPayment,
    onShowMessage: (String) -> Unit
) {
    val gateway = MfsGateway.fromRaw(payment.gateway)
    val status = PaymentStatus.fromRaw(payment.status)
    val category = PaymentCategory.fromRaw(payment.paymentType)
    val receiptText = buildString {
        appendLine("Rocket ISP Payment Receipt")
        appendLine("Method: ${gateway.displayName}")
        appendLine("Status: ${status.label}")
        appendLine("Amount: ৳${payment.amountBdt}")
        appendLine("ID/IP (PPPoE): ${payment.subscriberId}")
        appendLine("TxnID: ${payment.transactionId}")
        appendLine("Sender No: ${payment.senderNumber}")
        append("Purpose: ${category.label} (${payment.billingMonth})")
    }
    runCatching {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Rocket ISP Receipt - ${payment.transactionId}")
            putExtra(Intent.EXTRA_TEXT, receiptText)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Share Payment Receipt"))
    }.onFailure {
        onShowMessage(context.getString(R.string.external_app_unavailable))
    }
}

private fun copyTextToClipboard(context: Context, label: String, text: String) {
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}
