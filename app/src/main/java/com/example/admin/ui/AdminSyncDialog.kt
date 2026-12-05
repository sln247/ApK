package com.example.admin.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material.icons.rounded.Sync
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.admin.AdminSyncViewModel
import com.example.customer.AdminSyncRepository
import com.example.customer.ComplaintStatus
import com.example.customer.ConnectionStatus
import com.example.customer.CustomerAuthHelper
import com.example.customer.CustomerComplaint
import com.example.customer.ExtractedMainPanelSubscriber
import com.example.customer.IspPublicConfig
import com.example.customer.MainPanelDomBridge
import com.example.customer.MfsGateway
import com.example.customer.MfsPayment
import com.example.customer.PaymentStatus
import com.example.customer.PppoeEndpointSyncResult
import com.example.customer.ScreenShareSession
import com.example.customer.SupportChatThread
import com.example.customer.SyncedSubscriber
import com.example.customer.authStateFlow
import com.example.ui.components.ProvideSafeTextToolbar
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
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

enum class AdminSyncTab(val label: String) {
    SYNC("Sync"),
    WALLETS("Wallets"),
    INBOX("Inbox"),
    UPDATES("Updates")
}

@Composable
fun AdminSyncDialog(
    initialTab: AdminSyncTab = AdminSyncTab.SYNC,
    onCaptureFromMainPanel: ((String?) -> Unit) -> Unit,
    onFreshResyncFromPanel: (suspend () -> PppoeEndpointSyncResult)? = null,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)

    val viewModel: AdminSyncViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(
                    this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                )
                AdminSyncViewModel(AdminSyncRepository(app))
            }
        }
    )

    val isAdminVerified by viewModel.isAdminVerified.collectAsStateWithLifecycle()
    val isCheckingAdmin by viewModel.isCheckingAdmin.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val extractedRows by viewModel.extractedRows.collectAsStateWithLifecycle()
    val ispConfig by viewModel.ispConfig.collectAsStateWithLifecycle()
    val subscribers by viewModel.syncedSubscribers.collectAsStateWithLifecycle()
    val payments by viewModel.customerPayments.collectAsStateWithLifecycle()
    val complaints by viewModel.customerComplaints.collectAsStateWithLifecycle()
    val supportChatThreads by viewModel.supportChatThreads.collectAsStateWithLifecycle()
    val screenShareSessions by viewModel.screenShareSessions.collectAsStateWithLifecycle()
    val appReleases by viewModel.appReleases.collectAsStateWithLifecycle()
    val apkUploadProgress by viewModel.apkUploadProgress.collectAsStateWithLifecycle()
    val apkUploadError by viewModel.apkUploadError.collectAsStateWithLifecycle()
    val apkUploadSuccess by viewModel.apkUploadSuccess.collectAsStateWithLifecycle()
    val inspectedApk by viewModel.inspectedApk.collectAsStateWithLifecycle()
    val githubSnapshot by viewModel.githubSnapshot.collectAsStateWithLifecycle()
    val activeChatThread by viewModel.activeChatThread.collectAsStateWithLifecycle()
    val isChatSending by viewModel.isChatSending.collectAsStateWithLifecycle()
    val activeChatMessages by viewModel.activeChatMessages.collectAsStateWithLifecycle()
    val activeScreenViewerKey by viewModel.activeScreenViewerKey.collectAsStateWithLifecycle()
    val activeScreenViewerSession by viewModel.activeScreenViewerSession.collectAsStateWithLifecycle()
    val pendingPaymentsCount = remember(payments) {
        payments.count { PaymentStatus.fromRaw(it.status) == PaymentStatus.SUBMITTED }
    }
    val totalUnreadChats = remember(supportChatThreads) {
        supportChatThreads.sumOf { it.unreadForAdmin.coerceAtLeast(0) }
    }
    val activeSharingCount = remember(screenShareSessions) {
        screenShareSessions.count { it.status == "SHARING" || it.status == "REQUESTED" }
    }
    val inboxBadgeCount = pendingPaymentsCount + totalUnreadChats + activeSharingCount

    LaunchedEffect(currentUser?.uid) {
        viewModel.refreshAdminStatus(currentUser)
    }

    LaunchedEffect(viewModel) {
        viewModel.feedback.collect { msg -> onShowMessage(msg) }
    }

    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var authBusy by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    val isUploadingApk = apkUploadProgress != null
    BackHandler(enabled = isUploadingApk) {
        onShowMessage("Cloud APK upload in progress — please keep screen open until it finishes.")
    }

    Dialog(
        onDismissRequest = {
            if (!isUploadingApk) onDismiss()
            else onShowMessage("Cloud APK upload in progress — please keep screen open until it finishes.")
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isUploadingApk,
            dismissOnClickOutside = !isUploadingApk
        )
    ) {
        ProvideSafeTextToolbar {
            Surface(
                color = RocketNavy,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .fillMaxHeight(0.88f)
                    .border(1.dp, RocketBlue.copy(alpha = 0.5f), RoundedCornerShape(22.dp))
                    .testTag("admin_sync_dialog")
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
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = Icons.Rounded.CloudSync,
                            contentDescription = null,
                            tint = RocketCyan,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Admin Panel -> Customer Sync",
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = currentUser?.email ?: "Admin Google Sign-In Required",
                                style = MaterialTheme.typography.labelSmall,
                                color = RocketCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (currentUser != null) {
                        IconButton(
                            onClick = {
                                CustomerAuthHelper.signOut(credentialManager, scope) {
                                    onShowMessage("Signed out of Admin Sync")
                                }
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Logout,
                                contentDescription = "Sign out Admin",
                                tint = LightTextSecondary
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            if (!isUploadingApk) onDismiss()
                            else onShowMessage("Please wait until cloud APK upload finishes.")
                        },
                        enabled = !isUploadingApk,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("admin_sync_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close Admin Sync",
                            tint = PureWhite
                        )
                    }
                }

                when {
                    currentUser == null -> {
                        AdminSignInGate(
                            isBusy = authBusy,
                            error = authError,
                            onSignIn = {
                                authError = null
                                authBusy = true
                                CustomerAuthHelper.onGoogleSignInClicked(
                                    context = context,
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    onAuthSuccess = { authBusy = false },
                                    onAuthError = { msg ->
                                        authBusy = false
                                        authError = msg
                                    },
                                    onAuthCancelled = { authBusy = false }
                                )
                            }
                        )
                    }

                    isCheckingAdmin -> {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            CircularProgressIndicator(color = RocketCyan)
                        }
                    }

                    !isAdminVerified -> {
                        AdminAccessDeniedCard(
                            email = currentUser?.email.orEmpty(),
                            onSwitchAccount = {
                                CustomerAuthHelper.signOut(credentialManager, scope) {}
                            }
                        )
                    }

                    else -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(RocketNavyDeep)
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            AdminSyncTab.entries.forEach { tab ->
                                val selected = tab == activeTab
                                Surface(
                                    color = if (selected) RocketBlue else RocketNavySurface,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { activeTab = tab }
                                        .testTag("admin_tab_${tab.name.lowercase()}")
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 6.dp)
                                    ) {
                                        Text(
                                            text = tab.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) PureWhite else LightTextSecondary,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                        if (tab == AdminSyncTab.INBOX && inboxBadgeCount > 0) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(
                                                color = StatusWarning,
                                                shape = CircleShape
                                            ) {
                                                Text(
                                                    text = inboxBadgeCount.toString(),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = RocketNavyDeep,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        when (activeTab) {
                            AdminSyncTab.SYNC -> {
                                AdminSyncMainPanelTab(
                                    isBusy = isBusy,
                                    extractedRows = extractedRows,
                                    subscribers = subscribers,
                                    canFreshResync = onFreshResyncFromPanel != null,
                                    onCaptureFromMainPanel = {
                                        onCaptureFromMainPanel { json ->
                                            viewModel.onWebExtractionResult(json)
                                        }
                                    },
                                    onClearCaptured = viewModel::clearExtractedRows,
                                    onSyncCaptured = viewModel::syncCapturedRows,
                                    onApplyBatchPassword = viewModel::applyPortalPasswordToUnclaimed,
                                    onSyncLocalToCloud = viewModel::syncLocalCapturedToCloud,
                                    onDeleteSubscriber = viewModel::deleteSingleSubscriber,
                                    onDeleteAllSubscribers = { freshResync ->
                                        viewModel.clearAllSubscribersAndOptionalResync(
                                            if (freshResync) onFreshResyncFromPanel else null
                                        )
                                    },
                                    onUnlinkCustomer = viewModel::unlinkCustomerGoogleAccount,
                                    onSaveSingle = viewModel::saveSingleSubscriber
                                )
                            }

                            AdminSyncTab.WALLETS -> {
                                AdminWalletsTab(
                                    existing = ispConfig,
                                    isBusy = isBusy,
                                    onSave = viewModel::saveIspConfig
                                )
                            }

                            AdminSyncTab.INBOX -> {
                                AdminInboxTab(
                                    payments = payments,
                                    complaints = complaints,
                                    chatThreads = supportChatThreads,
                                    screenSessions = screenShareSessions,
                                    isBusy = isBusy,
                                    onCopyTrxId = { trxId ->
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("Customer TxnID", trxId))
                                        onShowMessage("Copied TxnID: $trxId")
                                    },
                                    onVerifyPayment = viewModel::approveCustomerPayment,
                                    onRejectPayment = viewModel::rejectCustomerPayment,
                                    onUpdateComplaint = viewModel::updateComplaintStatus,
                                    onOpenChatThread = viewModel::openSupportChat,
                                    onOpenScreenViewer = viewModel::openScreenViewer,
                                    onRequestScreenShare = viewModel::requestScreenShareFromThread,
                                    onEndScreenShare = viewModel::endScreenShare
                                )
                            }

                            AdminSyncTab.UPDATES -> {
                                AdminUpdatesTab(
                                    releases = appReleases,
                                    isBusy = isBusy,
                                    uploadProgress = apkUploadProgress,
                                    uploadError = apkUploadError,
                                    uploadSuccess = apkUploadSuccess,
                                    inspectedApk = inspectedApk,
                                    githubSnapshot = githubSnapshot,
                                    onSetInspectedApk = viewModel::setInspectedApk,
                                    onResetUploadCache = { viewModel.resetUploadQueueCache(context) },
                                    onSyncGitHubReleases = { repo, pushToCloud, mandatory ->
                                        viewModel.syncFromGitHubReleases(
                                            context = context,
                                            rawRepo = repo,
                                            pushToCloud = pushToCloud,
                                            forceMandatory = mandatory
                                        )
                                    },
                                    onPublishChunkedApk = viewModel::publishChunkedApkRelease,
                                    onPublishDirectHttps = viewModel::publishDirectHttpsRelease,
                                    onDeleteRelease = viewModel::deleteAppRelease,
                                    onShowMessage = onShowMessage
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }

    activeChatThread?.let { thread ->
        AdminSupportChatDialog(
            customerName = thread.customerName,
            subscriberId = thread.subscriberId,
            messages = activeChatMessages,
            isSending = isChatSending,
            onSendMessage = viewModel::sendAdminChatReply,
            onDismiss = viewModel::closeSupportChat
        )
    }

    activeScreenViewerKey?.let { key ->
        val threadMatch = supportChatThreads.firstOrNull { it.subscriberKey == key }
        val subMatch = subscribers.firstOrNull { it.subscriberKey == key }
        RemoteScreenViewerDialog(
            session = activeScreenViewerSession,
            fallbackTitle = subMatch?.customerName ?: threadMatch?.customerName ?: key,
            fallbackSubId = subMatch?.subscriberId ?: threadMatch?.subscriberId ?: key,
            onRequestShare = {
                viewModel.requestScreenShareFromThread(
                    subscriberKey = key,
                    subscriberId = subMatch?.subscriberId ?: threadMatch?.subscriberId ?: key,
                    customerName = subMatch?.customerName ?: threadMatch?.customerName ?: key,
                    linkedUserId = subMatch?.linkedUserId ?: threadMatch?.linkedUserId.orEmpty()
                )
            },
            onEndShare = { viewModel.endScreenShare(key) },
            onDismiss = viewModel::closeScreenViewer
        )
    }
}

@Composable
private fun AdminSignInGate(
    isBusy: Boolean,
    error: String?,
    onSignIn: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = null,
            tint = RocketCyan,
            modifier = Modifier.size(44.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Sign in with Admin Google Account",
            style = MaterialTheme.typography.titleMedium,
            color = PureWhite,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Customer Portal never stores Admin credentials. Sign in here to push subscriber bills from your open Main Panel to the Customer Portal.",
            style = MaterialTheme.typography.bodyMedium,
            color = LightTextSecondary
        )
        if (error != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = error, style = MaterialTheme.typography.bodySmall, color = StatusError)
        }
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = onSignIn,
            enabled = !isBusy,
            colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            if (isBusy) {
                CircularProgressIndicator(color = PureWhite, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Icon(imageVector = Icons.Rounded.AccountCircle, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Sign in with Google (Admin)")
            }
        }
    }
}

@Composable
private fun AdminAccessDeniedCard(
    email: String,
    onSwitchAccount: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = null,
            tint = StatusWarning,
            modifier = Modifier.size(44.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Admin Access Restricted",
            style = MaterialTheme.typography.titleMedium,
            color = PureWhite,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Signed in as $email. Only the authorized ISP Admin account can publish subscriber data to Customer Portal.",
            style = MaterialTheme.typography.bodyMedium,
            color = LightTextSecondary
        )
        Spacer(modifier = Modifier.height(20.dp))
        OutlinedButton(
            onClick = onSwitchAccount,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
            modifier = Modifier.height(48.dp)
        ) {
            Text("Switch Google Account")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdminSyncMainPanelTab(
    isBusy: Boolean,
    extractedRows: List<ExtractedMainPanelSubscriber>,
    subscribers: List<SyncedSubscriber>,
    canFreshResync: Boolean,
    onCaptureFromMainPanel: () -> Unit,
    onClearCaptured: () -> Unit,
    onSyncCaptured: (String) -> Unit,
    onApplyBatchPassword: (String) -> Unit,
    onSyncLocalToCloud: () -> Unit,
    onDeleteSubscriber: (SyncedSubscriber) -> Unit,
    onDeleteAllSubscribers: (freshResync: Boolean) -> Unit,
    onUnlinkCustomer: (SyncedSubscriber) -> Unit,
    onSaveSingle: (
        subscriberId: String,
        pppoePassword: String,
        customerName: String,
        phoneNumber: String,
        packageName: String,
        monthlyFeeText: String,
        dueAmountText: String,
        billingCycle: String,
        connectionStatus: ConnectionStatus,
        onSuccess: () -> Unit
    ) -> Unit
) {
    var defaultPass by remember { mutableStateOf(MainPanelDomBridge.defaultPppoePortalPassword()) }
    var batchUnclaimedPass by remember { mutableStateOf(MainPanelDomBridge.defaultPppoePortalPassword()) }
    var showAddForm by remember { mutableStateOf(false) }
    var subscriberPendingDelete by remember { mutableStateOf<SyncedSubscriber?>(null) }
    var showClearAllDialog by remember { mutableStateOf(false) }

    var subId by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var custName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var pkg by remember { mutableStateOf("Rocket Fiber 50 Mbps") }
    var fee by remember { mutableStateOf("1000") }
    var due by remember { mutableStateOf("1000") }
    var cycle by remember { mutableStateOf("Monthly • Due 10th") }
    var status by remember { mutableStateOf(ConnectionStatus.DUE) }
    val unclaimedCount = remember(subscribers) { subscribers.count { it.claimToken.isBlank() } }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp)
    ) {
        item {
            Surface(
                color = RocketNavySurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, RocketBlue.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Text(
                        text = "Capture from Open Main Panel",
                        style = MaterialTheme.typography.titleSmall,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Open Clients or Due Customers table in Cloud Panel, then tap Capture to pull PPPoE IDs, packages & dues without exposing admin access.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onCaptureFromMainPanel,
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("capture_main_panel_button")
                        ) {
                            Icon(imageVector = Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Capture Page")
                        }
                        OutlinedButton(
                            onClick = { showAddForm = !showAddForm },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(imageVector = Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (showAddForm) "Hide" else "Manual")
                        }
                    }

                    if (extractedRows.isNotEmpty()) {
                        HorizontalDivider(color = RocketNavyElevated)
                        Text(
                            text = "${extractedRows.size} subscriber(s) ready to sync",
                            style = MaterialTheme.typography.labelLarge,
                            color = StatusSuccess
                        )
                        AdminField(
                            value = defaultPass,
                            onValueChange = { defaultPass = it },
                            label = "Portal Password for Captured Customers *",
                            isPassword = true
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onClearCaptured,
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Clear", color = LightTextSecondary)
                            }
                            Button(
                                onClick = { onSyncCaptured(defaultPass) },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = StatusSuccess, contentColor = PureWhite),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Sync ${extractedRows.size}")
                            }
                        }
                    }
                }
            }
        }

        if (showAddForm) {
            item {
                Surface(
                    color = RocketNavySurface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, RocketNavyElevated, RoundedCornerShape(16.dp))
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Text(
                            text = "Add / Update Subscriber",
                            style = MaterialTheme.typography.titleSmall,
                            color = PureWhite,
                            fontWeight = FontWeight.Bold
                        )
                        AdminField(value = subId, onValueChange = { subId = it }, label = "PPPoE Username / Customer ID *")
                        AdminField(value = pass, onValueChange = { pass = it }, label = "PPPoE / Customer Password *", isPassword = true)
                        AdminField(value = custName, onValueChange = { custName = it }, label = "Customer Name *")
                        AdminField(value = phone, onValueChange = { phone = it }, label = "Phone Number", keyboardType = KeyboardType.Phone)
                        AdminField(value = pkg, onValueChange = { pkg = it }, label = "Package *")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AdminField(
                                value = fee,
                                onValueChange = { fee = it.filter(Char::isDigit) },
                                label = "Monthly (৳) *",
                                keyboardType = KeyboardType.Number,
                                modifier = Modifier.weight(1f)
                            )
                            AdminField(
                                value = due,
                                onValueChange = { due = it.filter(Char::isDigit) },
                                label = "Due (৳) *",
                                keyboardType = KeyboardType.Number,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        AdminField(value = cycle, onValueChange = { cycle = it }, label = "Billing Cycle *")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ConnectionStatus.entries.forEach { st ->
                                FilterChip(
                                    selected = status == st,
                                    onClick = { status = st },
                                    label = { Text(st.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = RocketBlue,
                                        selectedLabelColor = PureWhite,
                                        containerColor = RocketNavyElevated,
                                        labelColor = LightTextSecondary
                                    )
                                )
                            }
                        }
                        Button(
                            onClick = {
                                onSaveSingle(subId, pass, custName, phone, pkg, fee, due, cycle, status) {
                                    subId = ""
                                    pass = ""
                                    custName = ""
                                    phone = ""
                                    showAddForm = false
                                }
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("admin_save_subscriber_button")
                        ) {
                            Text("Sync Subscriber to Customer Cloud")
                        }
                    }
                }
            }
        }

        if (unclaimedCount > 0) {
            item {
                Surface(
                    color = StatusWarning.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, StatusWarning.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Text(
                            text = "$unclaimedCount Auto-Synced Client(s) Need Portal Password",
                            style = MaterialTheme.typography.titleSmall,
                            color = StatusWarning,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Main Panel hid their PPPoE passwords. Set a portal password once (or tap any client below to set individually).",
                            style = MaterialTheme.typography.bodySmall,
                            color = LightTextSecondary
                        )
                        AdminField(
                            value = batchUnclaimedPass,
                            onValueChange = { batchUnclaimedPass = it },
                            label = "Portal Password for Unclaimed Clients *",
                            isPassword = true
                        )
                        Button(
                            onClick = {
                                onApplyBatchPassword(batchUnclaimedPass)
                                batchUnclaimedPass = ""
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = StatusWarning, contentColor = RocketNavyDeep),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                        ) {
                            Text("Apply Password to $unclaimedCount Client(s)", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        item {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Synced Subscribers (${subscribers.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = RocketCyan,
                    fontWeight = FontWeight.Bold
                )
                if (subscribers.isNotEmpty() || canFreshResync) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (subscribers.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onSyncLocalToCloud,
                                enabled = !isBusy,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("admin_sync_local_cloud_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudSync,
                                    contentDescription = null,
                                    tint = RocketCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Sync Cloud", maxLines = 1)
                            }
                        }
                        OutlinedButton(
                            onClick = { showClearAllDialog = true },
                            enabled = !isBusy,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("admin_clear_all_subscribers_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = null,
                                tint = StatusError,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (canFreshResync) "Clear / Fresh Sync" else "Clear All",
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        items(subscribers, key = { it.subscriberKey }) { item ->
            Surface(
                color = RocketNavySurface,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        subId = item.subscriberId
                        pass = if (item.claimToken.isBlank()) MainPanelDomBridge.defaultPppoePortalPassword() else ""
                        custName = item.customerName
                        phone = item.phoneNumber
                        pkg = item.packageName
                        fee = item.monthlyFeeBdt.toString()
                        due = item.dueAmountBdt.toString()
                        cycle = item.billingCycle
                        status = ConnectionStatus.fromRaw(item.connectionStatus)
                        showAddForm = true
                    }
                    .testTag("admin_synced_subscriber_${item.subscriberKey}")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 6.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${item.customerName} (${item.subscriberId})",
                            style = MaterialTheme.typography.titleSmall,
                            color = PureWhite,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${item.packageName} • Fee ৳${item.monthlyFeeBdt}",
                            style = MaterialTheme.typography.bodySmall,
                            color = LightTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                item.claimToken.isBlank() -> "Auto-synced • Needs Portal Password (tap to set)"
                                item.linkedUserId.isNotBlank() -> "Linked to Customer App"
                                else -> "Ready for customer PPPoE login"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                item.claimToken.isBlank() -> StatusWarning
                                item.linkedUserId.isNotBlank() -> StatusSuccess
                                else -> RocketCyan
                            }
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Due ৳${item.dueAmountBdt}",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (item.dueAmountBdt > 0L) StatusWarning else StatusSuccess,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = ConnectionStatus.fromRaw(item.connectionStatus).label,
                            style = MaterialTheme.typography.labelSmall,
                            color = LightTextSecondary
                        )
                        if (item.linkedUserId.isNotBlank()) {
                            TextButton(
                                onClick = { onUnlinkCustomer(item) },
                                enabled = !isBusy,
                                modifier = Modifier.testTag("admin_reset_link_${item.subscriberKey}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.LinkOff,
                                    contentDescription = null,
                                    tint = StatusWarning,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Reset Link",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StatusWarning
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { subscriberPendingDelete = item },
                        enabled = !isBusy,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("admin_delete_subscriber_${item.subscriberKey}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete ${item.subscriberId}",
                            tint = StatusError
                        )
                    }
                }
            }
        }
    }

    subscriberPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!isBusy) subscriberPendingDelete = null },
            containerColor = RocketNavySurface,
            titleContentColor = PureWhite,
            textContentColor = PureWhite,
            title = {
                Text(
                    text = "Delete ${target.subscriberId}?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Remove ${target.customerName} (${target.subscriberId}) from Cloud Sync & local cache? They will not appear in Synced Subscribers until synced again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LightTextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteSubscriber(target)
                        subscriberPendingDelete = null
                    },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = PureWhite),
                    modifier = Modifier.testTag("admin_confirm_delete_single_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { subscriberPendingDelete = null },
                    enabled = !isBusy
                ) {
                    Text("Cancel", color = RocketCyan)
                }
            }
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { if (!isBusy) showClearAllDialog = false },
            containerColor = RocketNavySurface,
            titleContentColor = PureWhite,
            textContentColor = PureWhite,
            title = {
                Text(
                    text = "Clear & Fresh Re-Sync",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (canFreshResync) {
                        "Clear all ${subscribers.size} synced subscriber(s) from Cloud & local cache, or wipe old records and immediately re-sync fresh data from Main Panel Client List."
                    } else {
                        "Clear all ${subscribers.size} synced subscriber(s) from Cloud Sync & local cache?"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = LightTextSecondary
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            onDeleteAllSubscribers(false)
                            showClearAllDialog = false
                        },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("admin_confirm_delete_all_only_button")
                    ) {
                        Text("Delete All", color = StatusError)
                    }
                    if (canFreshResync) {
                        Button(
                            onClick = {
                                onDeleteAllSubscribers(true)
                                showClearAllDialog = false
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
                            modifier = Modifier.testTag("admin_confirm_wipe_resync_button")
                        ) {
                            Text("Wipe & Fresh Sync")
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearAllDialog = false },
                    enabled = !isBusy
                ) {
                    Text("Cancel", color = RocketCyan)
                }
            }
        )
    }
}

@Composable
private fun AdminWalletsTab(
    existing: IspPublicConfig?,
    isBusy: Boolean,
    onSave: (IspPublicConfig?, String, String, String, String, String) -> Unit
) {
    var ispName by remember(existing) { mutableStateOf(existing?.ispName ?: "Rocket Internet ISP") }
    var bkash by remember(existing) { mutableStateOf(existing?.bkashMerchantNumber.orEmpty()) }
    var nagad by remember(existing) { mutableStateOf(existing?.nagadMerchantNumber.orEmpty()) }
    var rocket by remember(existing) { mutableStateOf(existing?.rocketMerchantNumber.orEmpty()) }
    var notice by remember(existing) { mutableStateOf(existing?.supportNotice.orEmpty()) }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = "Official ISP Send Money Numbers",
            style = MaterialTheme.typography.titleMedium,
            color = PureWhite,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Customers automatically see these bKash, Nagad, and Rocket numbers in their Customer Portal without editing them.",
            style = MaterialTheme.typography.bodySmall,
            color = LightTextSecondary
        )
        AdminField(value = ispName, onValueChange = { ispName = it }, label = "ISP Name *")
        AdminField(value = bkash, onValueChange = { bkash = it }, label = "bKash Send Money No.", keyboardType = KeyboardType.Phone)
        AdminField(value = nagad, onValueChange = { nagad = it }, label = "Nagad Send Money No.", keyboardType = KeyboardType.Phone)
        AdminField(value = rocket, onValueChange = { rocket = it }, label = "Rocket Send Money No.", keyboardType = KeyboardType.Phone)
        AdminField(value = notice, onValueChange = { notice = it }, label = "Customer Notice (Optional)", singleLine = false)

        Spacer(modifier = Modifier.height(4.dp))
        Button(
            onClick = { onSave(existing, ispName, bkash, nagad, rocket, notice) },
            enabled = !isBusy,
            colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text("Publish Wallets to Customer Portal")
        }
    }
}

@Composable
private fun AdminInboxTab(
    payments: List<MfsPayment>,
    complaints: List<CustomerComplaint>,
    chatThreads: List<SupportChatThread>,
    screenSessions: List<ScreenShareSession>,
    isBusy: Boolean,
    onCopyTrxId: (String) -> Unit,
    onVerifyPayment: (MfsPayment) -> Unit,
    onRejectPayment: (MfsPayment, String) -> Unit,
    onUpdateComplaint: (CustomerComplaint, ComplaintStatus) -> Unit,
    onOpenChatThread: (SupportChatThread) -> Unit,
    onOpenScreenViewer: (String) -> Unit,
    onRequestScreenShare: (String, String, String, String) -> Unit,
    onEndScreenShare: (String) -> Unit
) {
    val pendingPayments = remember(payments) {
        payments.filter { PaymentStatus.fromRaw(it.status) == PaymentStatus.SUBMITTED }
    }
    val processedPayments = remember(payments) {
        payments.filter { PaymentStatus.fromRaw(it.status) != PaymentStatus.SUBMITTED }
    }
    var paymentToReject by remember { mutableStateOf<MfsPayment?>(null) }
    var rejectReason by remember { mutableStateOf("") }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp)
    ) {
        if (screenSessions.isNotEmpty()) {
            item {
                Text(
                    text = "Remote Screen Share Sessions (${screenSessions.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = RocketCyan,
                    fontWeight = FontWeight.Bold
                )
            }
            items(screenSessions, key = { "screen_${it.subscriberKey}" }) { session ->
                val statusColor = when (session.status) {
                    "SHARING" -> StatusSuccess
                    "REQUESTED" -> StatusWarning
                    else -> LightTextSecondary
                }
                Surface(
                    color = RocketNavySurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, statusColor.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${session.customerName.ifBlank { session.subscriberId }} (${session.subscriberId})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = PureWhite,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${session.deviceInfo.ifBlank { "Rocket Care" }} • Frame #${session.frameSeq}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LightTextSecondary
                                )
                            }
                            Text(
                                text = session.status,
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { onOpenScreenViewer(session.subscriberKey) },
                                colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .testTag("inbox_view_screen_${session.subscriberKey}")
                            ) {
                                Icon(
                                    imageVector = if (session.status == "SHARING") Icons.Rounded.CastConnected else Icons.Rounded.ScreenShare,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (session.status == "SHARING") "View Live" else "Open Viewer")
                            }
                            if (session.status != "ENDED") {
                                OutlinedButton(
                                    onClick = { onEndScreenShare(session.subscriberKey) },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                                    modifier = Modifier
                                        .weight(0.6f)
                                        .height(44.dp)
                                ) {
                                    Icon(imageVector = Icons.Rounded.StopScreenShare, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("End")
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Customer Live Chats (${chatThreads.size})",
                style = MaterialTheme.typography.titleSmall,
                color = RocketCyan,
                fontWeight = FontWeight.Bold
            )
        }
        if (chatThreads.isEmpty()) {
            item {
                Surface(
                    color = RocketNavySurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No customer chat conversations yet. Messages sent from Rocket Care will appear here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        } else {
            items(chatThreads, key = { "chat_${it.subscriberKey}" }) { thread ->
                Surface(
                    color = RocketNavySurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (thread.unreadForAdmin > 0) StatusWarning.copy(alpha = 0.6f) else RocketNavyElevated,
                            RoundedCornerShape(14.dp)
                        )
                        .clickable { onOpenChatThread(thread) }
                        .testTag("inbox_chat_thread_${thread.subscriberKey}")
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${thread.customerName.ifBlank { thread.subscriberId }} (${thread.subscriberId})",
                                style = MaterialTheme.typography.titleSmall,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            if (thread.unreadForAdmin > 0) {
                                Surface(color = StatusWarning, shape = CircleShape) {
                                    Text(
                                        text = "${thread.unreadForAdmin} New",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RocketNavyDeep,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        if (thread.lastMessage.isNotBlank()) {
                            Text(
                                text = thread.lastMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = LightTextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { onOpenChatThread(thread) },
                                colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Icon(imageVector = Icons.AutoMirrored.Rounded.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Reply")
                            }
                            OutlinedButton(
                                onClick = {
                                    onRequestScreenShare(
                                        thread.subscriberKey,
                                        thread.subscriberId,
                                        thread.customerName,
                                        thread.linkedUserId
                                    )
                                },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                                modifier = Modifier
                                    .weight(0.75f)
                                    .height(44.dp)
                            ) {
                                Icon(imageVector = Icons.Rounded.ScreenShare, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Screen")
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Pending TxnID Verification (${pendingPayments.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (pendingPayments.isNotEmpty()) StatusWarning else RocketCyan,
                    fontWeight = FontWeight.Bold
                )
                if (pendingPayments.isNotEmpty()) {
                    Text(
                        text = "Due clears on Verify",
                        style = MaterialTheme.typography.labelSmall,
                        color = LightTextSecondary
                    )
                }
            }
        }

        if (pendingPayments.isEmpty()) {
            item {
                Surface(
                    color = RocketNavySurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No pending customer TxnID requests right now. New payments from Rocket Care will appear here automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        } else {
            items(pendingPayments, key = { "pending_${it.userId}_${it.id}" }) { payment ->
                val gw = MfsGateway.fromRaw(payment.gateway)
                Surface(
                    color = RocketNavySurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, StatusWarning.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(12.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${gw.displayName} ৳${payment.amountBdt} • ${payment.subscriberId}",
                                style = MaterialTheme.typography.titleSmall,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = PaymentStatus.SUBMITTED.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusWarning
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "TxnID: ${payment.transactionId}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = RocketCyan,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Sender: ${payment.senderNumber} • ${payment.billingMonth}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LightTextSecondary
                                )
                            }
                            IconButton(
                                onClick = { onCopyTrxId(payment.transactionId) },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy TxnID",
                                    tint = RocketCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (payment.note.isNotBlank()) {
                            Text(
                                text = "Customer Note: ${payment.note}",
                                style = MaterialTheme.typography.bodySmall,
                                color = LightTextSecondary
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    rejectReason = "TxnID did not match merchant statement."
                                    paymentToReject = payment
                                },
                                enabled = !isBusy,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                                modifier = Modifier
                                    .weight(0.4f)
                                    .height(44.dp)
                                    .testTag("admin_reject_payment_${payment.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Cancel,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Reject")
                            }
                            Button(
                                onClick = { onVerifyPayment(payment) },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = StatusSuccess, contentColor = PureWhite),
                                modifier = Modifier
                                    .weight(0.6f)
                                    .height(44.dp)
                                    .testTag("admin_verify_payment_${payment.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Verify & Clear Due")
                            }
                        }
                    }
                }
            }
        }

        if (processedPayments.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Processed TxnID History (${processedPayments.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = RocketCyan,
                    fontWeight = FontWeight.Bold
                )
            }
            items(processedPayments, key = { "proc_${it.userId}_${it.id}" }) { payment ->
                val gw = MfsGateway.fromRaw(payment.gateway)
                val st = PaymentStatus.fromRaw(payment.status)
                Surface(
                    color = RocketNavySurface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(12.dp)) {
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "${gw.displayName} ৳${payment.amountBdt} • ${payment.subscriberId}",
                                style = MaterialTheme.typography.titleSmall,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = st.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (st == PaymentStatus.VERIFIED) StatusSuccess else StatusError
                            )
                        }
                        Text(
                            text = "TxnID: ${payment.transactionId} • From: ${payment.senderNumber}",
                            style = MaterialTheme.typography.bodySmall,
                            color = RocketCyan
                        )
                        if (st == PaymentStatus.REJECTED && payment.note.isNotBlank()) {
                            Text(
                                text = "Reason: ${payment.note}",
                                style = MaterialTheme.typography.bodySmall,
                                color = StatusError
                            )
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Customer Complaints (${complaints.size})",
                style = MaterialTheme.typography.titleSmall,
                color = RocketCyan,
                fontWeight = FontWeight.Bold
            )
        }
        items(complaints, key = { "comp_${it.userId}_${it.id}" }) { ticket ->
            val st = ComplaintStatus.fromRaw(ticket.status)
            Surface(
                color = RocketNavySurface,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(12.dp)) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "${ticket.subject} (${ticket.subscriberId})",
                            style = MaterialTheme.typography.titleSmall,
                            color = PureWhite,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = st.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = when (st) {
                                ComplaintStatus.OPEN -> StatusWarning
                                ComplaintStatus.IN_PROGRESS -> RocketCyan
                                ComplaintStatus.RESOLVED -> StatusSuccess
                            }
                        )
                    }
                    Text(
                        text = ticket.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary
                    )
                    if (st != ComplaintStatus.RESOLVED) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (st == ComplaintStatus.OPEN) {
                                OutlinedButton(
                                    onClick = { onUpdateComplaint(ticket, ComplaintStatus.IN_PROGRESS) },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("In Progress", color = RocketCyan)
                                }
                            }
                            Button(
                                onClick = { onUpdateComplaint(ticket, ComplaintStatus.RESOLVED) },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = StatusSuccess, contentColor = PureWhite),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Resolve")
                            }
                        }
                    }
                }
            }
        }
    }

    paymentToReject?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!isBusy) paymentToReject = null },
            containerColor = RocketNavySurface,
            titleContentColor = PureWhite,
            textContentColor = PureWhite,
            title = {
                Text(
                    text = "Reject TxnID ${target.transactionId}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Customer due (৳${target.amountBdt} for ${target.subscriberId}) will NOT be cleared. Add a reason visible to the customer:",
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary
                    )
                    AdminField(
                        value = rejectReason,
                        onValueChange = { rejectReason = it },
                        label = "Rejection Reason",
                        singleLine = false
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRejectPayment(target, rejectReason)
                        paymentToReject = null
                    },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = PureWhite)
                ) {
                    Text("Reject Request")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { paymentToReject = null },
                    enabled = !isBusy
                ) {
                    Text("Cancel", color = RocketCyan)
                }
            }
        )
    }
}

@Composable
private fun AdminField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    isPassword: Boolean = false,
    singleLine: Boolean = true
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = singleLine,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = RocketCyan,
            unfocusedBorderColor = RocketNavyElevated,
            focusedLabelColor = RocketCyan,
            unfocusedLabelColor = LightTextSecondary,
            focusedTextColor = PureWhite,
            unfocusedTextColor = PureWhite,
            cursorColor = RocketCyan
        ),
        modifier = modifier.fillMaxWidth()
    )
}
