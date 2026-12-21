package com.example.admin.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.FirebaseSafety
import com.example.admin.AdminSyncViewModel
import com.example.cloudconnect.CloudConnectRepository
import com.example.customer.AdminSyncRepository
import com.example.customer.CustomerAuthHelper
import com.example.customer.PaymentStatus
import com.example.customer.PppoeEndpointSyncResult
import com.example.ui.components.ProvideSafeTextToolbar
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.google.firebase.auth.FirebaseUser

enum class AdminSyncTab(val label: String) {
    SYNC("Sync"),
    CLOUD_CONNECT("Cloud Connect"),
    WALLETS("Wallets"),
    INBOX("Inbox"),
    NOTICES("Notices"),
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
    val credentialManager = remember(context) {
        runCatching { CredentialManager.create(context) }.getOrNull()
    }
    val currentUser by remember(context) { FirebaseSafety.safeAuthStateFlow(context) }
        .collectAsStateWithLifecycle(initialValue = FirebaseSafety.safeCurrentUser(context))
    var signedInUserFallback by remember { mutableStateOf<FirebaseUser?>(null) }
    val activeUser = currentUser ?: signedInUserFallback
    LaunchedEffect(currentUser?.uid) {
        if (currentUser != null) {
            signedInUserFallback = null
        }
    }

    val viewModel: AdminSyncViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(
                    this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                )
                AdminSyncViewModel(
                    repository = AdminSyncRepository(app),
                    cloudConnectRepository = CloudConnectRepository(app)
                )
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
    val notices by viewModel.notices.collectAsStateWithLifecycle()
    val apkUploadProgress by viewModel.apkUploadProgress.collectAsStateWithLifecycle()
    val apkUploadError by viewModel.apkUploadError.collectAsStateWithLifecycle()
    val apkUploadSuccess by viewModel.apkUploadSuccess.collectAsStateWithLifecycle()
    val inspectedApk by viewModel.inspectedApk.collectAsStateWithLifecycle()
    val githubSnapshot by viewModel.githubSnapshot.collectAsStateWithLifecycle()
    val managerReleaseHistory by viewModel.managerReleaseHistory.collectAsStateWithLifecycle()
    val careReleaseHistory by viewModel.careReleaseHistory.collectAsStateWithLifecycle()
    val activeChatThread by viewModel.activeChatThread.collectAsStateWithLifecycle()
    val isChatSending by viewModel.isChatSending.collectAsStateWithLifecycle()
    val activeChatMessages by viewModel.activeChatMessages.collectAsStateWithLifecycle()
    val activeScreenViewerKey by viewModel.activeScreenViewerKey.collectAsStateWithLifecycle()
    val activeScreenViewerSession by viewModel.activeScreenViewerSession.collectAsStateWithLifecycle()
    val cloudAccount by viewModel.cloudAccount.collectAsStateWithLifecycle()
    val cloudPanels by viewModel.cloudPanels.collectAsStateWithLifecycle()
    val cloudDevices by viewModel.cloudDevices.collectAsStateWithLifecycle()
    val cloudBackups by viewModel.cloudBackups.collectAsStateWithLifecycle()
    val cloudSyncLogs by viewModel.cloudSyncLogs.collectAsStateWithLifecycle()
    val cloudBackendUrl by viewModel.cloudBackendUrl.collectAsStateWithLifecycle()
    val cloudBackendHealth by viewModel.cloudBackendHealth.collectAsStateWithLifecycle()
    val cloudConnectivityDiagnostic by viewModel.cloudConnectivityDiagnostic.collectAsStateWithLifecycle()
    val isCloudSyncing by viewModel.isCloudSyncing.collectAsStateWithLifecycle()
    val panelTestState by viewModel.panelTestState.collectAsStateWithLifecycle()
    val panelConnectionError by viewModel.panelConnectionError.collectAsStateWithLifecycle()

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
    val activeNoticesCount = remember(notices) { notices.count { it.active } }
    var inDialogFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(activeUser?.uid) {
        viewModel.refreshAdminStatus(activeUser)
    }

    LaunchedEffect(viewModel) {
        viewModel.feedback.collect { msg ->
            inDialogFeedback = msg
            onShowMessage(msg)
        }
    }

    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    LaunchedEffect(activeTab, isAdminVerified) {
        if (isAdminVerified && activeTab == AdminSyncTab.UPDATES) {
            viewModel.refreshCentralReleaseHistory(context)
        } else if (isAdminVerified && activeTab == AdminSyncTab.CLOUD_CONNECT) {
            viewModel.refreshCloudStateFromBackend(bootstrapIfNeeded = false)
        }
    }
    var authBusy by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    val colorScheme = MaterialTheme.colorScheme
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
                color = colorScheme.background,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .fillMaxHeight(0.90f)
                    .testTag("admin_sync_dialog")
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(DeepNavy, RoyalBlue, ElectricBlue)
                                )
                            )
                            .padding(horizontal = 16.dp, vertical = 14.dp)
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
                                    color = PureWhite.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudSync,
                                        contentDescription = null,
                                        tint = CyanAccent,
                                        modifier = Modifier
                                            .padding(8.dp)
                                            .size(22.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Rocket Admin Cloud",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = PureWhite,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = activeUser?.email?.takeIf { it.isNotBlank() }
                                            ?: "Admin Google Sign-In Required",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PureWhite.copy(alpha = 0.82f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("admin_header_subtitle")
                                    )
                                }
                            }

                            if (activeUser != null) {
                                IconButton(
                                    onClick = {
                                        CustomerAuthHelper.signOut(credentialManager, scope) {
                                            signedInUserFallback = null
                                            inDialogFeedback = null
                                            authError = null
                                            onShowMessage("Signed out of Admin Sync")
                                        }
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Logout,
                                        contentDescription = "Sign out Admin",
                                        tint = PureWhite.copy(alpha = 0.9f)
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
                    }

                    when {
                        activeUser == null -> {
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
                                        onAuthSuccess = {
                                            authBusy = false
                                            authError = null
                                            val verifiedUser = FirebaseSafety.safeCurrentUser(context)
                                            signedInUserFallback = verifiedUser
                                            val emailLabel = verifiedUser?.email?.takeIf { it.isNotBlank() }
                                                ?: "Admin Google account"
                                            val msg = "Signed in as $emailLabel. Checking admin access…"
                                            inDialogFeedback = msg
                                            onShowMessage(msg)
                                        },
                                        onAuthError = { msg ->
                                            authBusy = false
                                            authError = msg
                                            onShowMessage(msg)
                                        },
                                        onAuthCancelled = {
                                            authBusy = false
                                            authError = "Google Sign-In was cancelled. Please select your Admin Google account to continue."
                                        }
                                    )
                                }
                            )
                        }

                        isCheckingAdmin -> {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                CircularProgressIndicator(color = colorScheme.primary)
                            }
                        }

                        !isAdminVerified -> {
                            AdminAccessDeniedCard(
                                email = activeUser.email.orEmpty(),
                                onSwitchAccount = {
                                    CustomerAuthHelper.signOut(credentialManager, scope) {
                                        signedInUserFallback = null
                                        inDialogFeedback = null
                                        authError = null
                                    }
                                }
                            )
                        }

                        else -> {
                            Surface(
                                color = colorScheme.surface,
                                border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.7f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    AdminSyncTab.entries.forEach { tab ->
                                        val selected = tab == activeTab
                                        Surface(
                                            color = if (selected) RoyalBlue else colorScheme.surfaceVariant,
                                            shape = RoundedCornerShape(14.dp),
                                            onClick = { activeTab = tab },
                                            modifier = Modifier
                                                .height(42.dp)
                                                .testTag("admin_tab_${tab.name.lowercase()}")
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 14.dp)
                                            ) {
                                                Text(
                                                    text = tab.label,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = if (selected) PureWhite else colorScheme.onSurfaceVariant,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                                if (tab == AdminSyncTab.INBOX && inboxBadgeCount > 0) {
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Surface(color = StatusWarning, shape = CircleShape) {
                                                        Text(
                                                            text = inboxBadgeCount.toString(),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = PureWhite,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                } else if (tab == AdminSyncTab.NOTICES && activeNoticesCount > 0) {
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Surface(color = StatusSuccess, shape = CircleShape) {
                                                        Text(
                                                            text = activeNoticesCount.toString(),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = PureWhite,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            inDialogFeedback?.takeIf { it.isNotBlank() }?.let { feedbackMsg ->
                                Surface(
                                    color = RoyalBlue.copy(alpha = 0.10f),
                                    border = BorderStroke(1.dp, RoyalBlue.copy(alpha = 0.35f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                        .testTag("admin_sync_in_dialog_feedback"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                    ) {
                                        Text(
                                            text = feedbackMsg,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { inDialogFeedback = null },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Dismiss message",
                                                tint = colorScheme.onSurfaceVariant
                                            )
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

                                AdminSyncTab.CLOUD_CONNECT -> {
                                    CloudConnectTab(
                                        account = cloudAccount,
                                        panels = cloudPanels,
                                        devices = cloudDevices,
                                        backups = cloudBackups,
                                        syncLogs = cloudSyncLogs,
                                        currentDeviceId = viewModel.currentCloudDeviceId,
                                        isBackendConfigured = cloudBackendUrl.startsWith("https://", ignoreCase = true) ||
                                            viewModel.isCloudBackendConfigured,
                                        isBusy = isBusy,
                                        onTestPanel = viewModel::testCloudPanelConnection,
                                        onConnectOrReplacePanel = viewModel::connectOrReplaceCloudPanel,
                                        onSwitchPanel = viewModel::switchCloudPanel,
                                        onDisconnectPanel = viewModel::disconnectCloudPanel,
                                        onTriggerServerSync = viewModel::triggerCloudServerSync,
                                        onCreateBackup = viewModel::createCloudBackup,
                                        onRestoreBackup = viewModel::restoreCloudBackup,
                                        onRevokeDevice = viewModel::revokeCloudDevice,
                                        onDeleteCloudData = {
                                            viewModel.deleteCloudAccountData {
                                                CustomerAuthHelper.signOut(credentialManager, scope) {
                                                    onShowMessage("Cloud account deleted and signed out.")
                                                }
                                            }
                                        },
                                        backendBaseUrl = cloudBackendUrl,
                                        backendHealth = cloudBackendHealth,
                                        connectivityDiagnostic = cloudConnectivityDiagnostic,
                                        onVerifyAndSaveBackendUrl = viewModel::verifyAndSaveCloudBackendUrl,
                                        onClearBackendUrl = viewModel::clearCloudBackendUrl,
                                        onRunConnectivityDiagnostic = viewModel::runCloudConnectivityDiagnostic,
                                        isCloudSyncing = isCloudSyncing,
                                        onRefreshStatus = { viewModel.refreshCloudStateFromBackend(bootstrapIfNeeded = false) },
                                        panelTestState = panelTestState,
                                        onDismissTestResult = viewModel::clearPanelTestState,
                                        panelConnectionError = panelConnectionError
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
                                            runCatching {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                clipboard?.setPrimaryClip(ClipData.newPlainText("Customer TxnID", trxId))
                                            }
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

                                AdminSyncTab.NOTICES -> {
                                    AdminNoticesTab(
                                        notices = notices,
                                        isBusy = isBusy,
                                        onSaveNotice = { existing, title, desc, dateLabel, isActive, onSaved ->
                                            viewModel.saveNotice(
                                                existingNotice = existing,
                                                title = title,
                                                description = desc,
                                                publishedDateLabel = dateLabel,
                                                active = isActive,
                                                bumpPushSequence = true,
                                                onSaved = onSaved
                                            )
                                        },
                                        onToggleActive = viewModel::toggleNoticeActive,
                                        onPushNotification = viewModel::pushNoticeNotification,
                                        onDeleteNotice = viewModel::deleteNotice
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
                                        managerHistory = managerReleaseHistory,
                                        careHistory = careReleaseHistory,
                                        onRefreshHistory = { viewModel.refreshCentralReleaseHistory(context) },
                                        onToggleReleaseStatus = { appId, enabled, mandatory, minSupported ->
                                            viewModel.updateCentralReleaseStatus(
                                                context = context,
                                                appId = appId,
                                                enabled = enabled,
                                                mandatory = mandatory,
                                                minSupportedVersionCode = minSupported
                                            )
                                        },
                                        onRollbackRelease = { appId, targetId, newCodeText, newName, reason ->
                                            viewModel.rollbackCentralRelease(
                                                context = context,
                                                appId = appId,
                                                targetVersionId = targetId,
                                                newVersionCodeText = newCodeText,
                                                newVersionName = newName,
                                                reason = reason
                                            )
                                        },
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
    val colorScheme = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        Surface(
            color = colorScheme.primaryContainer,
            shape = CircleShape
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier
                    .padding(16.dp)
                    .size(34.dp)
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Sign in with Admin Google Account",
            style = MaterialTheme.typography.titleMedium,
            color = colorScheme.onSurface,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Customer Portal never stores Admin credentials. Sign in here to push subscriber bills, notices, and updates from your open Main Panel.",
            style = MaterialTheme.typography.bodyMedium,
            color = colorScheme.onSurfaceVariant
        )
        if (error != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                color = StatusError.copy(alpha = 0.09f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StatusError.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_signin_error_banner")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = "Sign-In Error",
                        tint = StatusError,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusError,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = onSignIn,
            enabled = !isBusy,
            colors = ButtonDefaults.buttonColors(
                containerColor = RoyalBlue,
                contentColor = PureWhite
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("admin_signin_google_button")
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    color = PureWhite,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp)
                )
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
    val colorScheme = MaterialTheme.colorScheme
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
            color = colorScheme.onSurface,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Signed in as $email. Only the authorized ISP Admin account can publish subscriber data and notices.",
            style = MaterialTheme.typography.bodyMedium,
            color = colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(20.dp))
        OutlinedButton(
            onClick = onSwitchAccount,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colorScheme.primary),
            modifier = Modifier.height(48.dp)
        ) {
            Text("Switch Google Account")
        }
    }
}
