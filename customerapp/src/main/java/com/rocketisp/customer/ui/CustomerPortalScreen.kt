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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.SupportAgent
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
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
import com.google.firebase.messaging.FirebaseMessaging
import com.rocketisp.customer.BuildConfig
import com.rocketisp.customer.R
import com.rocketisp.customer.data.CustomerAuthHelper
import com.rocketisp.customer.data.CustomerNetworkDiagnostics
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.data.NetworkDiagnosticReport
import com.rocketisp.customer.data.PppoeClaimUtils
import com.rocketisp.customer.model.ComplaintCategory
import com.rocketisp.customer.model.CustomerComplaint
import com.rocketisp.customer.model.MfsGateway
import com.rocketisp.customer.model.MfsPayment
import com.rocketisp.customer.model.PaymentCategory
import com.rocketisp.customer.model.PaymentStatus
import com.rocketisp.customer.model.SupportChatMessage
import com.rocketisp.customer.notifications.NoticeNotificationHelper
import com.rocketisp.customer.service.ScreenShareService
import com.rocketisp.customer.ui.components.LanguageToggleChip
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.components.RocketCareBrandMark
import com.rocketisp.customer.ui.theme.CardBorderBlue
import com.rocketisp.customer.ui.theme.CyanAccent
import com.rocketisp.customer.ui.theme.DeepNavy
import com.rocketisp.customer.ui.theme.InkPrimary
import com.rocketisp.customer.ui.theme.InkSecondary
import com.rocketisp.customer.ui.theme.JetBrainsMonoFontFamily
import com.rocketisp.customer.ui.theme.LightBackground
import com.rocketisp.customer.ui.theme.LocalAppStrings
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RoyalBlue
import com.rocketisp.customer.ui.theme.SoftBlueTint
import com.rocketisp.customer.ui.theme.StatusSuccess
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

enum class CustomerCareSection {
    OVERVIEW,
    USAGE,
    BILL_PAY,
    COMPLAINTS,
    PROFILE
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
    val strings = LocalAppStrings.current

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
    val ispTelemetry by viewModel.ispTelemetryState.collectAsStateWithLifecycle()
    val activeNotices by viewModel.activeNotices.collectAsStateWithLifecycle()
    val hasLiveNoticeSnapshot by viewModel.hasLiveNoticeSnapshot.collectAsStateWithLifecycle()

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

    val signOutAction: () -> Unit = {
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

    var askedNoticeNotificationPermission by rememberSaveable { mutableStateOf(false) }
    val noticePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(Unit) {
        NoticeNotificationHelper.ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !NoticeNotificationHelper.hasNotificationPermission(context) &&
            !askedNoticeNotificationPermission
        ) {
            askedNoticeNotificationPermission = true
            noticePermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (diagnosticReport == null) {
            isRunningDiagnostics = true
            diagnosticReport = CustomerNetworkDiagnostics.runFullCheck(context)
            isRunningDiagnostics = false
        }
    }

    LaunchedEffect(currentUserId, resolvedShareKey) {
        val cachedToken = CustomerSessionPrefs.getPendingFcmToken(context)
        if (cachedToken.isNotBlank()) {
            viewModel.syncFcmToken(cachedToken, resolvedShareKey, BuildConfig.VERSION_CODE)
        }
        runCatching {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                if (!token.isNullOrBlank()) {
                    CustomerSessionPrefs.savePendingFcmToken(context, token)
                    viewModel.syncFcmToken(token, resolvedShareKey, BuildConfig.VERSION_CODE)
                }
            }
        }
    }

    LaunchedEffect(activeNotices, hasLiveNoticeSnapshot) {
        if (!hasLiveNoticeSnapshot) return@LaunchedEffect
        activeNotices.forEach { notice ->
            if (notice.active && notice.pushSequence > 0L) {
                NoticeNotificationHelper.showNoticeIfNew(context, notice)
            }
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
            .background(LightBackground)
            .testTag("customer_portal_screen")
    ) {
        CustomerPortalHeader(
            userDisplayName = currentProfile?.customerName?.takeIf { it.isNotBlank() }
                ?: userDisplayName.ifBlank { userEmail.ifBlank { "Rocket Subscriber" } },
            subtitle = currentProfile?.subscriberId?.takeIf { it.isNotBlank() }
                ?.let { "${strings.subscriberIdPrefix}: $it" }
                ?: userEmail,
            hasAppUpdateAvailable = hasAppUpdateAvailable,
            onCheckAppUpdate = onCheckAppUpdate,
            onRefresh = viewModel::refreshBillingData,
            onSignOut = signOutAction
        )

        PersistentFloatingNoticeBanner(notices = activeNotices)

        Box(modifier = Modifier.weight(1f)) {
            when (activeSection) {
                CustomerCareSection.OVERVIEW -> {
                    CustomerOverviewTab(
                        profileState = profileState,
                        syncedSubscriber = syncedSubscriber,
                        ispTelemetry = ispTelemetry,
                        ispConfig = ispConfig,
                        payments = allPayments,
                        complaints = allComplaints,
                        unreadChatCount = unreadChatCount,
                        screenShareSession = screenShareSession,
                        isScreenSharing = isScreenSharingActive,
                        onRunDiagnosticsAndOpenUsage = {
                            runDiagnosticsCheck()
                            activeSection = CustomerCareSection.USAGE
                        },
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
                        onStopOrDeclineScreenShare = stopScreenShareCapture
                    )
                }

                CustomerCareSection.USAGE -> {
                    CustomerUsageTab(
                        profile = currentProfile,
                        syncedSubscriber = syncedSubscriber,
                        ispTelemetry = ispTelemetry,
                        diagnosticReport = diagnosticReport,
                        isRunningDiagnostics = isRunningDiagnostics,
                        onRunDiagnostics = runDiagnosticsCheck,
                        onReportIssue = { category, subject, description ->
                            complaintPrefillCategory = category
                            complaintPrefillSubject = subject
                            complaintPrefillDescription = description
                            activeSection = CustomerCareSection.COMPLAINTS
                            showComplaintDialog = true
                        }
                    )
                }

                CustomerCareSection.BILL_PAY -> {
                    CustomerBillPayTab(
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
                        onStopOrDeclineScreenShare = stopScreenShareCapture
                    )
                }

                CustomerCareSection.COMPLAINTS -> {
                    CustomerSupportTab(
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
                        onSelectComplaint = { selectedComplaint = it }
                    )
                }

                CustomerCareSection.PROFILE -> {
                    CustomerProfileTab(
                        profile = currentProfile,
                        syncedSubscriber = syncedSubscriber,
                        userDisplayName = userDisplayName,
                        hasAppUpdateAvailable = hasAppUpdateAvailable,
                        onEditContact = {
                            if (currentProfile != null) showContactDialog = true
                            else viewModel.refreshBillingData()
                        },
                        onCheckAppUpdate = onCheckAppUpdate,
                        onSignOut = signOutAction
                    )
                }
            }
        }

        CustomerPortalBottomNav(
            activeSection = activeSection,
            onSelectSection = { activeSection = it }
        )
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
    val strings = LocalAppStrings.current
    Surface(
        color = DeepNavy,
        shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp),
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .background(Brush.horizontalGradient(listOf(DeepNavy, RoyalBlue)))
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                RocketCareBrandMark(size = 40.dp, cornerRadius = 12.dp)
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.appTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (subtitle.isNotBlank()) "$userDisplayName • $subtitle" else userDisplayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            LanguageToggleChip(onDarkSurface = true)

            IconButton(
                onClick = onCheckAppUpdate,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("customer_check_update_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = strings.checkUpdates,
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
                    contentDescription = strings.refreshAccount,
                    tint = CyanAccent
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
                    contentDescription = strings.signOut,
                    tint = PureWhite
                )
            }
        }
    }
}

@Composable
private fun CustomerPortalBottomNav(
    activeSection: CustomerCareSection,
    onSelectSection: (CustomerCareSection) -> Unit
) {
    val strings = LocalAppStrings.current
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = CardBorderBlue, thickness = 1.dp)
        NavigationBar(
            containerColor = PureWhite,
            tonalElevation = 0.dp,
            windowInsets = WindowInsets.navigationBars,
            modifier = Modifier.fillMaxWidth()
        ) {
            val navItems = listOf(
                Triple(CustomerCareSection.OVERVIEW, strings.navHome, "customer_tab_overview"),
                Triple(CustomerCareSection.USAGE, strings.navUsage, "customer_tab_usage"),
                Triple(CustomerCareSection.BILL_PAY, strings.navBillPay, "customer_tab_bill_pay"),
                Triple(CustomerCareSection.COMPLAINTS, strings.navSupport, "customer_tab_complaints"),
                Triple(CustomerCareSection.PROFILE, strings.navProfile, "customer_tab_profile")
            )
            navItems.forEach { (section, label, tag) ->
                val selected = activeSection == section
                val icon = when (section) {
                    CustomerCareSection.OVERVIEW -> if (selected) Icons.Rounded.Home else Icons.Outlined.Home
                    CustomerCareSection.USAGE -> if (selected) Icons.Rounded.BarChart else Icons.Outlined.BarChart
                    CustomerCareSection.BILL_PAY -> if (selected) Icons.Rounded.AccountBalanceWallet else Icons.Outlined.AccountBalanceWallet
                    CustomerCareSection.COMPLAINTS -> if (selected) Icons.Rounded.SupportAgent else Icons.Outlined.SupportAgent
                    CustomerCareSection.PROFILE -> if (selected) Icons.Rounded.Person else Icons.Outlined.Person
                }
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectSection(section) },
                    icon = {
                        Icon(
                            imageVector = icon,
                            contentDescription = label
                        )
                    },
                    label = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = RoyalBlue,
                        selectedTextColor = RoyalBlue,
                        indicatorColor = SoftBlueTint,
                        unselectedIconColor = InkSecondary,
                        unselectedTextColor = InkSecondary
                    ),
                    modifier = Modifier.testTag(tag)
                )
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
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
private fun ScreenShareConsentDialog(
    subscriberId: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PureWhite,
        titleContentColor = DeepNavy,
        textContentColor = InkPrimary,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.ScreenShare,
                    contentDescription = null,
                    tint = RoyalBlue,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = strings.shareScreenCta,
                    fontWeight = FontWeight.Bold,
                    color = DeepNavy
                )
            }
        },
        text = {
            Text(
                text = "Your screen view for ID/IP $subscriberId will be streamed live to Rocket ISP Manager Admin for troubleshooting. Android will ask for your screen capture permission, and you can stop sharing anytime.",
                color = InkSecondary
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = RoyalBlue, contentColor = PureWhite),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("confirm_screen_share_consent_button")
            ) {
                Text(strings.allowAndShare)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp)
            ) {
                Text(strings.cancelLabel, color = InkSecondary)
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
    val strings = LocalAppStrings.current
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
                color = LightBackground,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, CardBorderBlue),
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .fillMaxHeight(0.84f)
                    .testTag("customer_live_chat_dialog")
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Brush.horizontalGradient(listOf(DeepNavy, RoyalBlue)))
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.liveChatCta,
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${strings.subscriberIdPrefix}: $subscriberId",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanAccent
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
                                contentDescription = strings.closeLabel,
                                tint = PureWhite
                            )
                        }
                    }

                    if (messages.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(24.dp)
                        ) {
                            Text(
                                text = strings.supportHeroQuote,
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkSecondary,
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
                                        color = if (isCustomerMsg) RoyalBlue else PureWhite,
                                        shape = RoundedCornerShape(16.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (isCustomerMsg) RoyalBlue else CardBorderBlue
                                        ),
                                        modifier = Modifier.fillMaxWidth(0.84f)
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                            Text(
                                                text = if (isCustomerMsg) "You" else "ISP Support Admin",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isCustomerMsg) CyanAccent else StatusSuccess,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = msg.text,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (isCustomerMsg) PureWhite else InkPrimary
                                            )
                                            msg.createdAt?.toDate()?.let { date ->
                                                Spacer(modifier = Modifier.height(3.dp))
                                                Text(
                                                    text = timeFormat.format(date),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (isCustomerMsg) PureWhite.copy(alpha = 0.75f) else InkSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = CardBorderBlue)

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PureWhite)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { if (it.length <= 1000) draft = it },
                            placeholder = { Text("Message ISP Admin...", color = InkSecondary) },
                            maxLines = 3,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = LightBackground,
                                unfocusedContainerColor = LightBackground,
                                focusedBorderColor = RoyalBlue,
                                unfocusedBorderColor = CardBorderBlue,
                                focusedTextColor = InkPrimary,
                                unfocusedTextColor = InkPrimary,
                                cursorColor = RoyalBlue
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
                            colors = ButtonDefaults.buttonColors(containerColor = RoyalBlue, contentColor = PureWhite),
                            shape = RoundedCornerShape(14.dp),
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
