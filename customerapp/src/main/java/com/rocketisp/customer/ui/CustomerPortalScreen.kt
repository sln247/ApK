package com.rocketisp.customer.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddCard
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.SystemUpdate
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.rocketisp.customer.BuildConfig
import com.rocketisp.customer.R
import com.rocketisp.customer.data.CustomerAuthHelper
import com.rocketisp.customer.data.CustomerNetworkDiagnostics
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.data.NetworkDiagnosticReport
import com.rocketisp.customer.data.PppoeClaimUtils
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ComplaintCategory
import com.rocketisp.customer.model.ComplaintPriority
import com.rocketisp.customer.model.ComplaintStatus
import com.rocketisp.customer.model.ConnectionStatus
import com.rocketisp.customer.model.CustomerComplaint
import com.rocketisp.customer.model.IspPublicConfig
import com.rocketisp.customer.model.MfsGateway
import com.rocketisp.customer.model.MfsPayment
import com.rocketisp.customer.model.PaymentCategory
import com.rocketisp.customer.model.PaymentStatus
import com.rocketisp.customer.model.ScreenShareSession
import com.rocketisp.customer.model.SupportChatMessage
import com.rocketisp.customer.model.SyncedSubscriber
import com.rocketisp.customer.service.ScreenShareService
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.theme.JetBrainsMonoFontFamily
import com.rocketisp.customer.ui.theme.LightTextSecondary
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RocketBlue
import com.rocketisp.customer.ui.theme.RocketCyan
import com.rocketisp.customer.ui.theme.RocketNavy
import com.rocketisp.customer.ui.theme.RocketNavyDeep
import com.rocketisp.customer.ui.theme.RocketNavyElevated
import com.rocketisp.customer.ui.theme.RocketNavySurface
import com.rocketisp.customer.ui.theme.StatusError
import com.rocketisp.customer.ui.theme.StatusSuccess
import com.rocketisp.customer.ui.theme.StatusWarning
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
    credentialManager: CredentialManager,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    fallbackSubscriberKey: String = "",
    hasAppUpdateAvailable: Boolean = false,
    onCheckAppUpdate: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val viewModel: CustomerPortalViewModel = viewModel(
        key = "${currentUserId}_$fallbackSubscriberKey",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(
                    this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                )
                CustomerPortalViewModel(
                    repository = CustomerPortalRepository(app),
                    currentUserId = currentUserId,
                    fallbackSubscriberKey = fallbackSubscriberKey,
                    appContext = app.applicationContext
                )
            }
        }
    )

    val profileState by viewModel.billingProfileState.collectAsStateWithLifecycle()
    val ispConfig by viewModel.ispPublicConfig.collectAsStateWithLifecycle()
    val paymentsState by viewModel.paymentsState.collectAsStateWithLifecycle()
    val complaintsState by viewModel.complaintsState.collectAsStateWithLifecycle()
    val effectiveSubKey by viewModel.effectiveSubscriberKey.collectAsStateWithLifecycle()
    val supportChatThread by viewModel.supportChatThread.collectAsStateWithLifecycle()
    val supportChatMessages by viewModel.supportChatMessages.collectAsStateWithLifecycle()
    val isChatSending by viewModel.isChatSending.collectAsStateWithLifecycle()
    val screenShareSession by viewModel.screenShareSession.collectAsStateWithLifecycle()
    val isLocalScreenSharing by ScreenShareService.isSharing.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val selectedGateway by viewModel.selectedGateway.collectAsStateWithLifecycle()
    val gatewayFilter by viewModel.gatewayFilter.collectAsStateWithLifecycle()
    val complaintFilter by viewModel.complaintFilter.collectAsStateWithLifecycle()
    val syncedSubscriber by viewModel.syncedSubscriber.collectAsStateWithLifecycle()

    var activeSection by rememberSaveable { mutableStateOf(CustomerCareSection.OVERVIEW) }
    var showContactDialog by remember { mutableStateOf(false) }
    var showPaymentDialog by remember { mutableStateOf(false) }
    var showComplaintDialog by remember { mutableStateOf(false) }
    var showLiveChatDialog by remember { mutableStateOf(false) }
    var showScreenShareConsentDialog by remember { mutableStateOf(false) }
    var complaintPrefillCategory by remember { mutableStateOf(ComplaintCategory.CONNECTION_DOWN) }
    var complaintPrefillSubject by remember { mutableStateOf("") }
    var complaintPrefillDescription by remember { mutableStateOf("") }
    var selectedReceipt by remember { mutableStateOf<MfsPayment?>(null) }
    var selectedComplaint by remember { mutableStateOf<CustomerComplaint?>(null) }

    var diagnosticReport by remember { mutableStateOf<NetworkDiagnosticReport?>(null) }
    var isRunningDiagnostics by remember { mutableStateOf(false) }

    val currentProfile = (profileState as? CustomerUiState.Success)?.data
    val unreadChatCount = (supportChatThread?.unreadForCustomer ?: 0L).toInt().coerceAtLeast(0)
    val isScreenSharingActive = isLocalScreenSharing || screenShareSession?.status == "SHARING"

    val resolvedShareKey = effectiveSubKey.ifBlank {
        PppoeClaimUtils.normalizeSubscriberKey(
            currentProfile?.subscriberId?.takeIf { it.isNotBlank() } ?: userDisplayName
        )
    }
    val resolvedShareId = currentProfile?.subscriberId?.takeIf { it.isNotBlank() }
        ?: userDisplayName.ifBlank { resolvedShareKey }
    val resolvedShareName = currentProfile?.customerName?.takeIf { it.isNotBlank() }
        ?: resolvedShareId

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null && resolvedShareKey.length >= 2) {
            ScreenShareService.start(
                context = context,
                resultCode = result.resultCode,
                resultData = data,
                subscriberKey = resolvedShareKey,
                subscriberId = resolvedShareId,
                customerName = resolvedShareName
            )
            onShowMessage("Screen sharing started with Rocket ISP Admin")
        } else {
            onShowMessage("Screen sharing permission cancelled")
        }
    }

    val requestMediaProjectionIntent: () -> Unit = {
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mgr == null) {
            onShowMessage("Screen capture is not supported on this device")
        } else if (resolvedShareKey.length < 2) {
            onShowMessage("Account ID/IP is still syncing. Please wait a moment and try again.")
        } else {
            runCatching {
                mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
            }.onFailure {
                onShowMessage("Could not launch screen share prompt")
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        requestMediaProjectionIntent()
    }

    val launchScreenShareCapture: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            requestMediaProjectionIntent()
        }
    }

    val stopScreenShareCapture: () -> Unit = {
        if (isLocalScreenSharing) {
            ScreenShareService.stop(context)
        }
        viewModel.declineOrEndScreenShare()
        onShowMessage("Stopped screen sharing")
    }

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
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag("customer_portal_screen")
    ) {
        CustomerPortalHeader(
            userDisplayName = currentProfile?.customerName?.takeIf { it.isNotBlank() }
                ?: userDisplayName.ifBlank { userEmail.ifBlank { "Rocket Subscriber" } },
            subtitle = currentProfile?.subscriberId?.takeIf { it.isNotBlank() }
                ?.let { "ID/IP: $it" }
                ?: userEmail,
            hasAppUpdateAvailable = hasAppUpdateAvailable,
            onCheckAppUpdate = onCheckAppUpdate,
            onRefresh = viewModel::refreshBillingData,
            onSignOut = {
                if (isLocalScreenSharing) {
                    ScreenShareService.stop(context)
                }
                CustomerSessionPrefs.clearSession(context)
                CustomerAuthHelper.signOut(
                    credentialManager = credentialManager,
                    scope = scope,
                    onSignOutComplete = {
                        onShowMessage("Signed out of Rocket Care")
                    }
                )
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
                    syncedSubscriber = syncedSubscriber,
                    ispConfig = ispConfig,
                    payments = allPayments,
                    complaints = allComplaints,
                    unreadChatCount = unreadChatCount,
                    screenShareSession = screenShareSession,
                    isScreenSharing = isScreenSharingActive,
                    diagnosticReport = diagnosticReport,
                    isRunningDiagnostics = isRunningDiagnostics,
                    onRunDiagnostics = runDiagnosticsCheck,
                    onRefreshBilling = viewModel::refreshBillingData,
                    onEditContact = {
                        if (currentProfile != null) showContactDialog = true
                        else viewModel.refreshBillingData()
                    },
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
                    onAcceptScreenShare = launchScreenShareCapture,
                    onOpenScreenShareConsent = { showScreenShareConsentDialog = true },
                    onStopOrDeclineScreenShare = stopScreenShareCapture,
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
                    screenShareSession = screenShareSession,
                    isScreenSharing = isScreenSharingActive,
                    onSelectGateway = viewModel::selectGateway,
                    onSetGatewayFilter = viewModel::setGatewayFilter,
                    onRefreshBilling = viewModel::refreshBillingData,
                    onCopyMerchant = { label, number ->
                        copyTextToClipboard(context, label, number)
                        onShowMessage("Copied $label number: $number")
                    },
                    onEditContact = {
                        if (currentProfile != null) showContactDialog = true
                        else viewModel.refreshBillingData()
                    },
                    onOpenPaymentForm = { showPaymentDialog = true },
                    onSelectReceipt = { selectedReceipt = it },
                    onAcceptScreenShare = launchScreenShareCapture,
                    onStopOrDeclineScreenShare = stopScreenShareCapture,
                    modifier = Modifier.weight(1f)
                )
            }

            CustomerCareSection.COMPLAINTS -> {
                CustomerComplaintsTab(
                    profile = currentProfile,
                    complaintsState = complaintsState,
                    statusFilter = complaintFilter,
                    unreadChatCount = unreadChatCount,
                    isScreenSharing = isScreenSharingActive,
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
                    onToggleScreenShare = {
                        if (isScreenSharingActive) {
                            stopScreenShareCapture()
                        } else {
                            showScreenShareConsentDialog = true
                        }
                    },
                    onSelectComplaint = { selectedComplaint = it },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (showContactDialog && currentProfile != null) {
        ContactProfileDialog(
            existingProfile = currentProfile,
            isBusy = isBusy,
            onSave = { name, phone ->
                viewModel.saveContactDetails(
                    existingProfile = currentProfile,
                    customerName = name,
                    phoneNumber = phone,
                    onSuccess = { showContactDialog = false }
                )
            },
            onDismiss = { showContactDialog = false }
        )
    }

    if (showPaymentDialog) {
        SubmitPaymentDialog(
            initialGateway = selectedGateway,
            profile = currentProfile,
            fallbackSubscriberId = userDisplayName,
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
            fallbackSubscriberId = userDisplayName,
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
            subscriberId = resolvedShareId,
            messages = supportChatMessages,
            isSending = isChatSending,
            onSendMessage = viewModel::sendSupportChatMessage,
            onDismiss = { showLiveChatDialog = false }
        )
    }

    if (showScreenShareConsentDialog) {
        ScreenShareConsentDialog(
            subscriberId = resolvedShareId,
            onConfirm = {
                showScreenShareConsentDialog = false
                launchScreenShareCapture()
            },
            onDismiss = { showScreenShareConsentDialog = false }
        )
    }
}

@Composable
private fun CustomerPortalHeader(
    userDisplayName: String,
    subtitle: String,
    hasAppUpdateAvailable: Boolean,
    onCheckAppUpdate: () -> Unit,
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
            onClick = onCheckAppUpdate,
            modifier = Modifier
                .size(48.dp)
                .testTag("customer_check_update_button")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = stringResource(R.string.action_check_updates),
                    tint = if (hasAppUpdateAvailable) StatusSuccess else PureWhite
                )
                if (hasAppUpdateAvailable) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(StatusSuccess)
                            .align(Alignment.TopEnd)
                    )
                }
            }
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
    syncedSubscriber: SyncedSubscriber?,
    ispConfig: IspPublicConfig?,
    payments: List<MfsPayment>,
    complaints: List<CustomerComplaint>,
    unreadChatCount: Int,
    screenShareSession: ScreenShareSession?,
    isScreenSharing: Boolean,
    diagnosticReport: NetworkDiagnosticReport?,
    isRunningDiagnostics: Boolean,
    onRunDiagnostics: () -> Unit,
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
    val currentPkg = (profileState as? CustomerUiState.Success)?.data?.packageName.orEmpty()

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.fillMaxSize()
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

        if (pendingPaymentsCount > 0) {
            item {
                Surface(
                    color = StatusWarning.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, StatusWarning.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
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
                            text = "$pendingPaymentsCount TxnID verification request(s) waiting for ISP Admin approval. Due clears automatically after Admin verifies.",
                            style = MaterialTheme.typography.bodySmall,
                            color = PureWhite
                        )
                    }
                }
            }
        } else if (latestRejected != null) {
            item {
                Surface(
                    color = StatusError.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, StatusError.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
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
                            text = "TxnID ${latestRejected.transactionId} rejected: ${latestRejected.note.ifBlank { "Please re-check TxnID & submit again." }}",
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
                            "$pendingPaymentsCount pending Admin"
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
                    val liveTrafficSummary = remember(syncedSubscriber, diagnosticReport) {
                        val rx = syncedSubscriber?.rxRate?.trim().orEmpty()
                        val tx = syncedSubscriber?.txRate?.trim().orEmpty()
                        val ping = syncedSubscriber?.pingDetails?.trim().orEmpty()
                        when {
                            rx.isNotBlank() || tx.isNotBlank() -> {
                                val rateText = "↓${rx.ifBlank { "-" }} ↑${tx.ifBlank { "-" }}"
                                if (ping.isNotBlank()) "$rateText • $ping" else rateText
                            }
                            ping.isNotBlank() -> "Ping: $ping"
                            diagnosticReport != null -> {
                                if (diagnosticReport.serverReachable && diagnosticReport.portalLatencyMs != null) {
                                    "${diagnosticReport.transportLabel} • ${diagnosticReport.portalLatencyMs} ms"
                                } else {
                                    diagnosticReport.transportLabel
                                }
                            }
                            else -> null
                        }
                    }
                    QuickServiceTile(
                        title = stringResource(R.string.customer_line_check_tile_title),
                        subtitle = liveTrafficSummary ?: stringResource(R.string.customer_line_check_tile_subtitle),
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
                            "Chat online with ISP Admin"
                        },
                        icon = Icons.AutoMirrored.Rounded.Chat,
                        onClick = onOpenLiveChat,
                        testTag = "overview_live_chat_tile",
                        modifier = Modifier.weight(1f)
                    )
                    QuickServiceTile(
                        title = if (isScreenSharing) "Stop Share" else "Share Screen",
                        subtitle = if (isScreenSharing) {
                            "Live view active with Admin"
                        } else {
                            "Remote support with ISP Admin"
                        },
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

        item {
            ConnectionDiagnosticsCard(
                syncedSubscriber = syncedSubscriber,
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
                            if (syncedSubscriber.rxTotal.isNotBlank() || syncedSubscriber.txTotal.isNotBlank()) {
                                appendLine("- Session Data: ↓ ${syncedSubscriber.rxTotal.ifBlank { "-" }} / ↑ ${syncedSubscriber.txTotal.ifBlank { "-" }}")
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
                            appendLine("- Validated Internet: ${report.isValidated}")
                            appendLine("- ISP Server Ping: ${report.portalLatencyMs?.let { "${it}ms (HTTP ${report.portalHttpCode})" } ?: (report.errorDetail ?: "Unreachable")}")
                            if (report.dnsServers.isNotEmpty()) {
                                append("- DNS: ${report.dnsServers.joinToString(", ")}")
                            }
                        }
                    }
                    onOpenComplaint(
                        ComplaintCategory.CONNECTION_DOWN,
                        "Network / Connection Issue",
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
                            label = "Verified Bills",
                            value = paidPaymentsCount.toString(),
                            onClick = onOpenBillTab,
                            modifier = Modifier.weight(1f)
                        )
                        MiniStatChip(
                            label = "Pending Admin",
                            value = pendingPaymentsCount.toString(),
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
                        text = "• Send Money via bKash, Nagad, or Rocket and submit your TxnID + Account Number in Bill & Pay.\n• Once Admin verifies your TxnID in the Rocket ISP Manager app, your Due Balance clears here automatically.",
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
private fun CustomerBillPaySection(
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
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.fillMaxSize()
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
private fun CustomerComplaintsTab(
    profile: BillingProfile?,
    complaintsState: CustomerUiState<List<CustomerComplaint>>,
    statusFilter: ComplaintStatus?,
    unreadChatCount: Int,
    isScreenSharing: Boolean,
    onSelectFilter: (ComplaintStatus?) -> Unit,
    onOpenNewComplaint: () -> Unit,
    onOpenLiveChat: () -> Unit,
    onToggleScreenShare: () -> Unit,
    onSelectComplaint: (CustomerComplaint) -> Unit,
    modifier: Modifier = Modifier
) {
    val allComplaints = (complaintsState as? CustomerUiState.Success)?.data.orEmpty()
    val filteredComplaints = remember(allComplaints, statusFilter) {
        if (statusFilter == null) allComplaints
        else allComplaints.filter { ComplaintStatus.fromRaw(it.status) == statusFilter }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("customer_complaints_tab")
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = RocketNavySurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, RocketNavyElevated, RoundedCornerShape(20.dp))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = RocketBlue.copy(alpha = 0.25f),
                            shape = CircleShape,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.SupportAgent,
                                    contentDescription = null,
                                    tint = RocketCyan,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.complaint_center_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold
                            )
                            val activeId = profile?.subscriberId?.takeIf { it.isNotBlank() }
                            Text(
                                text = if (activeId != null) {
                                    "ID/IP (PPPoE): $activeId"
                                } else {
                                    "Report speed, LOS red light, or billing issues"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = RocketCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Button(
                        onClick = onOpenNewComplaint,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RocketBlue,
                            contentColor = PureWhite
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("new_complaint_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.complaint_new_button),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = onOpenLiveChat,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("complaints_live_chat_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Chat,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (unreadChatCount > 0) "Live Chat ($unreadChatCount)" else "Live Chat",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = onToggleScreenShare,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (isScreenSharing) StatusWarning else RocketCyan
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("complaints_screen_share_button")
                        ) {
                            Icon(
                                imageVector = if (isScreenSharing) {
                                    Icons.Rounded.StopScreenShare
                                } else {
                                    Icons.Rounded.ScreenShare
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isScreenSharing) "Stop Share" else "Share Screen",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        item {
            Surface(
                color = RocketNavySurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, RocketNavyElevated, RoundedCornerShape(16.dp))
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.padding(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Router,
                        contentDescription = null,
                        tint = RocketCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Quick Connection Self-Check",
                            style = MaterialTheme.typography.labelLarge,
                            color = PureWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "1. Check if ONU shows a blinking red LOS light (fiber cut).\n2. Restart router & ONU for 30 seconds.\n3. Verify due bill is cleared in Bill & Pay.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LightTextSecondary
                        )
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Your Support Tickets",
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${filteredComplaints.size} tickets",
                        style = MaterialTheme.typography.labelMedium,
                        color = LightTextSecondary
                    )
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = statusFilter == null,
                            onClick = { onSelectFilter(null) },
                            label = { Text("All") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RocketBlue,
                                selectedLabelColor = PureWhite,
                                containerColor = RocketNavySurface,
                                labelColor = LightTextSecondary
                            )
                        )
                    }
                    items(ComplaintStatus.entries) { st ->
                        FilterChip(
                            selected = statusFilter == st,
                            onClick = { onSelectFilter(st) },
                            label = { Text(st.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RocketBlue,
                                selectedLabelColor = PureWhite,
                                containerColor = RocketNavySurface,
                                labelColor = LightTextSecondary
                            )
                        )
                    }
                }
            }
        }

        when (complaintsState) {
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
                        text = complaintsState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = StatusError
                    )
                }
            }

            is CustomerUiState.Success -> {
                if (filteredComplaints.isEmpty()) {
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
                                    imageVector = Icons.Rounded.SupportAgent,
                                    contentDescription = null,
                                    tint = RocketCyan,
                                    modifier = Modifier.size(32.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = stringResource(R.string.complaint_empty_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PureWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.complaint_empty_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LightTextSecondary
                                )
                            }
                        }
                    }
                } else {
                    items(filteredComplaints, key = { it.id }) { complaint ->
                        ComplaintRow(
                            complaint = complaint,
                            onClick = { onSelectComplaint(complaint) }
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun ComplaintRow(
    complaint: CustomerComplaint,
    onClick: () -> Unit
) {
    val category = ComplaintCategory.fromRaw(complaint.category)
    val priority = ComplaintPriority.fromRaw(complaint.priority)
    val status = ComplaintStatus.fromRaw(complaint.status)
    val dateLabel = remember(complaint.createdAt) {
        val date = complaint.createdAt?.toDate()
        if (date != null) SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(date) else "Pending sync"
    }

    Surface(
        color = RocketNavySurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, RocketNavyElevated, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("complaint_item_${complaint.id}")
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
                Surface(
                    color = RocketNavyDeep,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = category.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = RocketCyan,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (priority == ComplaintPriority.URGENT) {
                        Surface(
                            color = StatusWarning.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "URGENT",
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusWarning,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Icon(
                        imageVector = if (status == ComplaintStatus.RESOLVED) {
                            Icons.Rounded.CheckCircle
                        } else {
                            Icons.Rounded.Schedule
                        },
                        contentDescription = null,
                        tint = if (status == ComplaintStatus.RESOLVED) StatusSuccess else RocketCyan,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = status.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (status == ComplaintStatus.RESOLVED) StatusSuccess else RocketCyan
                    )
                }
            }

            Text(
                text = complaint.subject,
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = complaint.description,
                style = MaterialTheme.typography.bodyMedium,
                color = LightTextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "ID: ${complaint.subscriberId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LightTextSecondary
                )
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = LightTextSecondary
                )
            }
        }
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
private fun EmptyBillingProfileCard(
    onRefreshBilling: () -> Unit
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
                onClick = onRefreshBilling,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RocketBlue,
                    contentColor = PureWhite
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("refresh_billing_account_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.customer_setup_button))
            }
        }
    }
}

@Composable
private fun BillingDetailsHeroCard(
    profile: BillingProfile,
    onEditContact: () -> Unit
) {
    val status = ConnectionStatus.fromRaw(profile.connectionStatus)
    val statusColor = when (status) {
        ConnectionStatus.ACTIVE -> StatusSuccess
        ConnectionStatus.DUE -> StatusWarning
        ConnectionStatus.SUSPENDED -> StatusError
    }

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
                        onClick = onEditContact,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("edit_contact_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit contact details",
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

@Composable
private fun ConnectionDiagnosticsCard(
    syncedSubscriber: SyncedSubscriber?,
    report: NetworkDiagnosticReport?,
    isRunning: Boolean,
    onRunCheck: () -> Unit,
    onReportIssue: (NetworkDiagnosticReport?) -> Unit
) {
    val hasMon = syncedSubscriber?.hasMonitoringSnapshot == true
    val isOnlineSession = syncedSubscriber?.activeOnline == true
    val rxRate = syncedSubscriber?.rxRate?.trim().orEmpty()
    val txRate = syncedSubscriber?.txRate?.trim().orEmpty()
    val rxTotal = syncedSubscriber?.rxTotal?.trim().orEmpty()
    val txTotal = syncedSubscriber?.txTotal?.trim().orEmpty()
    val pingDetails = syncedSubscriber?.pingDetails?.trim().orEmpty()
    val liveIp = syncedSubscriber?.liveIp?.trim().orEmpty()
    val uptime = syncedSubscriber?.uptime?.trim().orEmpty()
    val nasInterface = syncedSubscriber?.nasInterface?.trim().orEmpty()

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

            // Live Monitoring Session Badge + Live IP / Uptime
            if (hasMon && syncedSubscriber != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        color = (if (isOnlineSession) StatusSuccess else StatusError).copy(alpha = 0.16f),
                        shape = CircleShape,
                        modifier = Modifier.border(
                            1.dp,
                            (if (isOnlineSession) StatusSuccess else StatusError).copy(alpha = 0.5f),
                            CircleShape
                        )
                    ) {
                        Text(
                            text = if (isOnlineSession) "Online" else "Offline",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOnlineSession) StatusSuccess else StatusError,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    val metaParts = buildList {
                        if (liveIp.isNotBlank()) add("IP: $liveIp")
                        if (uptime.isNotBlank()) add("Uptime: $uptime")
                        if (nasInterface.isNotBlank()) add(nasInterface)
                    }
                    if (metaParts.isNotEmpty()) {
                        Text(
                            text = metaParts.joinToString(" • "),
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = RocketCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Live Traffic (from Main Panel Online Monitoring Clients)
            Surface(
                color = RocketNavyDeep,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, RocketBlue.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .testTag("network_diagnostic_live_traffic_card")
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = null,
                                tint = RocketCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.customer_live_traffic_title),
                                style = MaterialTheme.typography.labelLarge,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (rxTotal.isNotBlank() || txTotal.isNotBlank()) {
                            Text(
                                text = "Total: ↓${rxTotal.ifBlank { "-" }} • ↑${txTotal.ifBlank { "-" }}",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = LightTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Download (Rx)",
                                style = MaterialTheme.typography.labelSmall,
                                color = LightTextSecondary
                            )
                            Text(
                                text = when {
                                    rxRate.isNotBlank() -> rxRate
                                    hasMon && !isOnlineSession -> "Offline"
                                    hasMon -> "Waiting…"
                                    else -> "Syncing…"
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (rxRate.isNotBlank()) StatusSuccess else LightTextSecondary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Upload (Tx)",
                                style = MaterialTheme.typography.labelSmall,
                                color = LightTextSecondary
                            )
                            Text(
                                text = when {
                                    txRate.isNotBlank() -> txRate
                                    hasMon && !isOnlineSession -> "Offline"
                                    hasMon -> "Waiting…"
                                    else -> "Syncing…"
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (txRate.isNotBlank()) RocketCyan else LightTextSecondary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // PING Row: Panel Monitoring PING + ISP Server Ping
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    color = RocketNavyDeep,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("network_diagnostic_panel_ping_card")
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = stringResource(R.string.customer_panel_ping_title),
                            style = MaterialTheme.typography.labelSmall,
                            color = LightTextSecondary
                        )
                        Text(
                            text = when {
                                pingDetails.isNotBlank() -> pingDetails
                                hasMon && !isOnlineSession -> "Offline"
                                hasMon -> "Waiting…"
                                else -> "Syncing…"
                            },
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (pingDetails.isNotBlank()) StatusSuccess else LightTextSecondary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = liveIp.ifBlank { "Online Monitoring" },
                            style = MaterialTheme.typography.labelSmall,
                            color = LightTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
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
                            text = report?.portalLatencyMs?.let { "${it} ms" }
                                ?: if (isRunning || report == null) "Testing…" else "Unreachable",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (report?.serverReachable == true) StatusSuccess else StatusWarning,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = report?.let {
                                "${it.transportLabel} • " + (it.portalHttpCode?.let { code -> "HTTPS $code" }
                                    ?: (it.errorDetail ?: "Checking"))
                            } ?: "Checking transport…",
                            style = MaterialTheme.typography.labelSmall,
                            color = LightTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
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
                color = LightTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
private fun ScreenShareStatusBanner(
    session: ScreenShareSession?,
    isScreenSharing: Boolean,
    onAllowAndShare: () -> Unit,
    onStopOrDecline: () -> Unit
) {
    val isActive = isScreenSharing || session?.status == "SHARING"
    val borderColor = if (isActive) StatusSuccess else RocketCyan
    Surface(
        color = if (isActive) StatusSuccess.copy(alpha = 0.14f) else RocketBlue.copy(alpha = 0.2f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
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
                        text = if (isActive) {
                            "Remote Screen Share Active"
                        } else {
                            "Admin Requested Remote Screen Share"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isActive) {
                            "Live view is visible to Rocket ISP Admin. Tap Stop anytime."
                        } else {
                            "Allow ISP Support Admin to view your device screen for remote help."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary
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
                        colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("accept_screen_share_button")
                    ) {
                        Text("Allow & Share", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onStopOrDecline,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("decline_screen_share_button")
                    ) {
                        Text("Decline", maxLines = 1)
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
                        Text("Stop Screen Sharing")
                    }
                }
            }
        }
    }
}

@Composable
private fun ScreenShareConsentDialog(
    subscriberId: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RocketNavySurface,
        titleContentColor = PureWhite,
        textContentColor = LightTextSecondary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.ScreenShare,
                    contentDescription = null,
                    tint = RocketCyan,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Remote Screen Share",
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Text(
                text = "Your screen view for ID/IP $subscriberId will be streamed live to Rocket ISP Manager Admin for troubleshooting. Android will ask for your screen capture permission, and you can stop sharing anytime from the banner or notification."
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("confirm_screen_share_consent_button")
            ) {
                Text("Allow & Share")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp)
            ) {
                Text("Cancel", color = LightTextSecondary)
            }
        }
    )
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
                            items(
                                messages,
                                key = { it.id.ifBlank { "${it.senderUid}_${it.text.hashCode()}_${it.createdAt?.seconds ?: 0L}" } }
                            ) { msg ->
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
                                CircularProgressIndicator(
                                    color = PureWhite,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "Send Chat"
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
