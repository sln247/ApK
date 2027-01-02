package com.example.admin.ui

import android.view.ViewGroup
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LockReset
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.R
import com.example.admin.PanelRefreshOutcome
import com.example.admin.PppoeAccountFilter
import com.example.admin.AccountStatusFilter
import com.example.admin.MonitoringStatusFilter
import com.example.admin.PppoeDashboardUiState
import com.example.admin.PppoeDashboardViewModel
import com.example.customer.AdminSyncRepository
import com.example.customer.ConnectionStatus
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.ScreenShareSession
import com.example.customer.SupportChatThread
import com.example.customer.SyncedSubscriber
import com.example.ui.components.ProvideSafeTextToolbar
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RocketIspTheme
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.webview.UrlPolicy

@Composable
fun PppoeDashboardScreen(
    pendingTxnCount: Int = 0,
    unreadChatCount: Int = 0,
    activeScreenShareCount: Int = 0,
    needsPanelLogin: Boolean = false,
    lastClientListUrl: String = "",
    lastActiveMonitoringUrl: String = "",
    onOpenCloudPanel: () -> Unit,
    onOpenCloudPanelUrl: (String?) -> Unit = { onOpenCloudPanel() },
    onOpenRouterUrl: (String) -> Unit = { onOpenCloudPanelUrl(it) },
    onOpenAdminSync: () -> Unit,
    onOpenPaymentInbox: () -> Unit = onOpenAdminSync,
    onOpenNotices: () -> Unit = onOpenAdminSync,
    hasAppUpdateAvailable: Boolean = false,
    onCheckAppUpdate: () -> Unit = {},
    onShowMessage: (String) -> Unit,
    onSyncLatestFromPanel: (suspend () -> PanelRefreshOutcome)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    val viewModel: PppoeDashboardViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(
                    this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                )
                PppoeDashboardViewModel(
                    localStore = CustomerLocalBridgeStore.getInstance(app),
                    adminSyncRepository = AdminSyncRepository(app)
                )
            }
        }
    )

    val uiStateState = viewModel.uiState.collectAsStateWithLifecycle()
    val uiState by uiStateState
    val isBusyState = viewModel.isBusy.collectAsStateWithLifecycle()
    val isBusy by isBusyState
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val chatThreadsByKey by viewModel.chatThreadsByKey.collectAsStateWithLifecycle()
    val screenSessionsByKey by viewModel.screenSessionsByKey.collectAsStateWithLifecycle()
    val activeChatSubscriber by viewModel.activeChatSubscriber.collectAsStateWithLifecycle()
    val isChatSending by viewModel.isChatSending.collectAsStateWithLifecycle()
    val activeChatMessages by viewModel.activeChatMessages.collectAsStateWithLifecycle()
    val activeScreenViewerKey by viewModel.activeScreenViewerKey.collectAsStateWithLifecycle()
    val activeScreenViewerSession by viewModel.activeScreenViewerSession.collectAsStateWithLifecycle()
    val showDefaultPinGloballyState = rememberSaveable { mutableStateOf(true) }
    val perCardPinVisibility = remember { mutableStateMapOf<String, Boolean>() }
    var editingSubscriber by remember { mutableStateOf<SyncedSubscriber?>(null) }
    var selectedCustomerDetails by remember { mutableStateOf<SyncedSubscriber?>(null) }
    var showCreateSubscriberDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val triggerPanelRefresh = {
        focusManager.clearFocus(force = true)
        viewModel.refreshFromPanel(onSyncLatestFromPanel)
    }

    LaunchedEffect(viewModel) {
        viewModel.feedback.collect { msg ->
            onShowMessage(msg)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("pppoe_dashboard_screen")
    ) {
        DashboardHeaderWithSearch(
            uiState = uiState,
            pendingTxnCount = pendingTxnCount + unreadChatCount + activeScreenShareCount,
            isRefreshing = isRefreshing,
            hasAppUpdateAvailable = hasAppUpdateAvailable,
            onSearchQueryChange = viewModel::onSearchQueryChanged,
            onClearSearch = {
                focusManager.clearFocus(force = true)
                viewModel.clearSearch()
            },
            onSelectFilter = viewModel::selectAccountFilter,
            onSelectAccountFilter = viewModel::selectAccountStatusFilter,
            onSelectMonitoringFilter = viewModel::selectMonitoringStatusFilter,
            onClearAllFilters = {
                focusManager.clearFocus(force = true)
                viewModel.clearAllFilters()
            },
            onRefreshFromPanel = triggerPanelRefresh,
            onAddUser = {
                focusManager.clearFocus(force = true)
                editingSubscriber = null
                showCreateSubscriberDialog = true
            },
            onOpenNotices = {
                focusManager.clearFocus(force = true)
                onOpenNotices()
            },
            onCheckAppUpdate = {
                focusManager.clearFocus(force = true)
                onCheckAppUpdate()
            },
            onOpenAdminSync = {
                focusManager.clearFocus(force = true)
                if (pendingTxnCount + unreadChatCount + activeScreenShareCount > 0) {
                    onOpenPaymentInbox()
                } else {
                    onOpenAdminSync()
                }
            },
            onSearchSubmitted = {
                focusManager.clearFocus(force = true)
            }
        )

        SwipeRefreshUserList(
            isRefreshing = isRefreshing,
            listState = listState,
            onRefresh = triggerPanelRefresh,
            modifier = Modifier
                .fillMaxSize()
                .weight(1f)
                .testTag("dashboard_swipe_refresh_layout")
        ) {
            DashboardUserListContent(
                listState = listState,
                uiStateState = uiStateState,
                isBusyState = isBusyState,
                pendingTxnCount = pendingTxnCount,
                unreadChatCount = unreadChatCount,
                activeScreenShareCount = activeScreenShareCount,
                needsPanelLogin = needsPanelLogin,
                chatThreadsByKey = chatThreadsByKey,
                screenSessionsByKey = screenSessionsByKey,
                lastClientListUrl = lastClientListUrl,
                lastActiveMonitoringUrl = lastActiveMonitoringUrl,
                showDefaultPinGloballyState = showDefaultPinGloballyState,
                perCardPinVisibility = perCardPinVisibility,
                onOpenDetails = { selectedCustomerDetails = it },
                onClearAllFilters = {
                    focusManager.clearFocus(force = true)
                    viewModel.clearAllFilters()
                },
                onOpenCloudPanel = onOpenCloudPanel,
                onOpenCloudPanelUrl = onOpenCloudPanelUrl,
                onOpenRouterUrl = onOpenRouterUrl,
                onOpenAdminSync = onOpenAdminSync,
                onOpenPaymentInbox = onOpenPaymentInbox,
                onMarkPaid = viewModel::markBillPaid,
                onUpdateConnectionStatus = viewModel::updateConnectionStatus,
                onEditSubscriber = { subscriber ->
                    editingSubscriber = subscriber
                    showCreateSubscriberDialog = true
                },
                onUnlinkCustomer = viewModel::unlinkCustomerGoogleAccount,
                onOpenChat = viewModel::openChat,
                onRequestScreenShare = viewModel::requestScreenShare,
                onOpenScreenViewer = viewModel::openScreenViewer,
                onSelectFilter = viewModel::selectAccountFilter,
                onSelectAccountFilter = viewModel::selectAccountStatusFilter,
                onSelectMonitoringFilter = viewModel::selectMonitoringStatusFilter,
                onShowMessage = onShowMessage
            )
        }
    }

    selectedCustomerDetails?.let { subscriber ->
        CustomerDetailsDialog(
            subscriber = subscriber,
            onDismiss = { selectedCustomerDetails = null }
        )
    }

    if (showCreateSubscriberDialog) {
        EditDashboardSubscriberDialog(
            existing = editingSubscriber,
            defaultPassword = uiState.defaultPortalPassword,
            isBusy = isBusy,
            onSave = { subId, pass, name, phone, pkg, fee, due, cycle, status ->
                viewModel.saveSubscriberFromDashboard(
                    subscriberId = subId,
                    pppoePassword = pass,
                    customerName = name,
                    phoneNumber = phone,
                    packageName = pkg,
                    monthlyFeeText = fee,
                    dueAmountText = due,
                    billingCycle = cycle,
                    connectionStatus = status,
                    onSuccess = {
                        showCreateSubscriberDialog = false
                        editingSubscriber = null
                    }
                )
            },
            onDismiss = {
                showCreateSubscriberDialog = false
                editingSubscriber = null
            }
        )
    }

    activeChatSubscriber?.let { target ->
        AdminSupportChatDialog(
            customerName = target.customerName,
            subscriberId = target.subscriberId,
            messages = activeChatMessages,
            isSending = isChatSending,
            onSendMessage = viewModel::sendAdminChatMessage,
            onDismiss = viewModel::closeChat
        )
    }

    activeScreenViewerKey?.let { key ->
        val sub = uiState.allSubscribers.firstOrNull { it.subscriberKey == key }
        RemoteScreenViewerDialog(
            session = activeScreenViewerSession,
            fallbackTitle = sub?.customerName ?: key,
            fallbackSubId = sub?.subscriberId ?: key,
            onRequestShare = {
                if (sub != null) {
                    viewModel.requestScreenShare(sub)
                }
            },
            onEndShare = {
                viewModel.endScreenShare(key)
            },
            onDismiss = viewModel::closeScreenViewer
        )
    }
}

@Composable
private fun SwipeRefreshUserList(
    isRefreshing: Boolean,
    listState: LazyListState,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    val currentContent by rememberUpdatedState(content)
    val surfaceArgb = MaterialTheme.colorScheme.surface.toArgb()
    val primaryArgb = RoyalBlue.toArgb()
    val cyanArgb = CyanAccent.toArgb()
    AndroidView(
        factory = { context ->
            val composeView = ComposeView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    RocketIspTheme {
                        ProvideSafeTextToolbar {
                            Box(
                                contentAlignment = Alignment.TopCenter,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background)
                            ) {
                                currentContent()
                            }
                        }
                    }
                }
            }
            SwipeRefreshLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setColorSchemeColors(primaryArgb, cyanArgb)
                setProgressBackgroundColorSchemeColor(surfaceArgb)
                setOnChildScrollUpCallback { _, _ ->
                    listState.canScrollBackward
                }
                setOnRefreshListener {
                    currentOnRefresh()
                }
                addView(composeView)
            }
        },
        update = { swipeRefresh ->
            swipeRefresh.setProgressBackgroundColorSchemeColor(surfaceArgb)
            if (swipeRefresh.isRefreshing != isRefreshing) {
                swipeRefresh.isRefreshing = isRefreshing
            }
        },
        modifier = modifier
    )
}

@Composable
private fun DashboardUserListContent(
    listState: LazyListState,
    uiStateState: State<PppoeDashboardUiState>,
    isBusyState: State<Boolean>,
    pendingTxnCount: Int,
    unreadChatCount: Int,
    activeScreenShareCount: Int,
    needsPanelLogin: Boolean,
    chatThreadsByKey: Map<String, SupportChatThread>,
    screenSessionsByKey: Map<String, ScreenShareSession>,
    lastClientListUrl: String,
    lastActiveMonitoringUrl: String,
    showDefaultPinGloballyState: androidx.compose.runtime.MutableState<Boolean>,
    perCardPinVisibility: SnapshotStateMap<String, Boolean>,
    onOpenDetails: (SyncedSubscriber) -> Unit,
    onClearAllFilters: () -> Unit,
    onOpenCloudPanel: () -> Unit,
    onOpenCloudPanelUrl: (String?) -> Unit,
    onOpenRouterUrl: (String) -> Unit,
    onOpenAdminSync: () -> Unit,
    onOpenPaymentInbox: () -> Unit,
    onMarkPaid: (SyncedSubscriber) -> Unit,
    onUpdateConnectionStatus: (SyncedSubscriber, ConnectionStatus) -> Unit,
    onEditSubscriber: (SyncedSubscriber) -> Unit,
    onUnlinkCustomer: (SyncedSubscriber) -> Unit,
    onOpenChat: (SyncedSubscriber) -> Unit,
    onRequestScreenShare: (SyncedSubscriber) -> Unit,
    onOpenScreenViewer: (String) -> Unit,
    onSelectFilter: (PppoeAccountFilter) -> Unit,
    onSelectAccountFilter: (AccountStatusFilter) -> Unit = {},
    onSelectMonitoringFilter: (MonitoringStatusFilter) -> Unit = {},
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val uiState = uiStateState.value
    val isBusy = isBusyState.value
    val showDefaultPinGlobally = showDefaultPinGloballyState.value

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .widthIn(max = 720.dp)
            .fillMaxSize()
            .testTag("dashboard_user_list")
    ) {
        if (needsPanelLogin) {
            item(key = "panel_session_expired_banner") {
                Surface(
                    color = StatusError.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, StatusError.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                        .testTag("dashboard_session_expired_banner")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.LockReset,
                                contentDescription = null,
                                tint = StatusError,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.dashboard_session_expired_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = stringResource(R.string.dashboard_session_expired_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Button(
                            onClick = onOpenCloudPanel,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StatusError,
                                contentColor = PureWhite
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("dashboard_session_expired_cta")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.dashboard_session_expired_cta),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        if (pendingTxnCount > 0) {
            item(key = "pending_txn_alert_banner") {
                Surface(
                    color = StatusWarning.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, StatusWarning.copy(alpha = 0.65f), RoundedCornerShape(18.dp))
                        .clickable(onClick = onOpenPaymentInbox)
                        .testTag("dashboard_pending_txn_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = StatusWarning,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "$pendingTxnCount Customer TxnID Request(s) Waiting",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Tap to verify TxnID & clear subscriber Due Balance",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StatusWarning
                                )
                            }
                        }
                        Text(
                            text = "Verify ->",
                            style = MaterialTheme.typography.labelLarge,
                            color = StatusWarning,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (unreadChatCount > 0 || activeScreenShareCount > 0) {
            item(key = "support_live_alert_banner") {
                Surface(
                    color = RoyalBlue.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, RoyalBlue.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                        .clickable(onClick = onOpenPaymentInbox)
                        .testTag("dashboard_live_support_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (activeScreenShareCount > 0) {
                                    Icons.Rounded.CastConnected
                                } else {
                                    Icons.Rounded.SupportAgent
                                },
                                contentDescription = null,
                                tint = RoyalBlue,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = buildString {
                                        if (unreadChatCount > 0) append("$unreadChatCount Unread Customer Chat")
                                        if (unreadChatCount > 0 && activeScreenShareCount > 0) append(" • ")
                                        if (activeScreenShareCount > 0) append("$activeScreenShareCount Screen Share Active")
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Tap to open Inbox for live chat or remote screen view",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RoyalBlue
                                )
                            }
                        }
                        Text(
                            text = "Open ->",
                            style = MaterialTheme.typography.labelLarge,
                            color = RoyalBlue,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (uiState.defaultPortalPassword.isNotBlank()) {
            item(key = "default_password_card") {
                DefaultCustomerPasswordBanner(
                    defaultPassword = uiState.defaultPortalPassword,
                    isRevealed = showDefaultPinGlobally,
                    onToggleReveal = { showDefaultPinGloballyState.value = !showDefaultPinGlobally },
                    onCopyPassword = {
                        copyToClipboard(
                            context = context,
                            label = "Default PPPoE Password",
                            text = uiState.defaultPortalPassword
                        )
                        onShowMessage(
                            context.getString(
                                R.string.dashboard_copied_password,
                                uiState.defaultPortalPassword
                            )
                        )
                    }
                )
            }
        }

        item(key = "kpi_strip") {
            DashboardMetricsStrip(
                uiState = uiState,
                onSelectFilter = onSelectFilter,
                onSelectAccountFilter = onSelectAccountFilter,
                onSelectMonitoringFilter = onSelectMonitoringFilter
            )
        }

        if (uiState.selectedFilter == PppoeAccountFilter.ACTIVE ||
            uiState.selectedFilter == PppoeAccountFilter.OFFLINE ||
            uiState.selectedFilter == PppoeAccountFilter.SUSPENDED
        ) {
            item(key = "section_panel_shortcut") {
                val filter = uiState.selectedFilter
                val sectionColor = when (filter) {
                    PppoeAccountFilter.ACTIVE -> StatusSuccess
                    PppoeAccountFilter.OFFLINE -> StatusWarning
                    else -> StatusError
                }
                val targetUrl = when (filter) {
                    PppoeAccountFilter.ACTIVE,
                    PppoeAccountFilter.OFFLINE -> lastActiveMonitoringUrl.ifBlank { UrlPolicy.ACTIVE_MONITORING_URL }
                    else -> lastClientListUrl.ifBlank { UrlPolicy.CLIENT_LIST_URL }
                }
                val sectionIcon = when (filter) {
                    PppoeAccountFilter.ACTIVE -> Icons.Rounded.Lan
                    PppoeAccountFilter.OFFLINE -> Icons.Rounded.CloudOff
                    else -> Icons.Rounded.PauseCircle
                }
                val sectionTitle = when (filter) {
                    PppoeAccountFilter.ACTIVE -> "Active Clients • Online (${uiState.activeCount})"
                    PppoeAccountFilter.OFFLINE -> "Offline Clients (${uiState.offlineCount})"
                    else -> "Suspended Clients (${uiState.suspendedCount})"
                }
                val sectionSubtitle = when (filter) {
                    PppoeAccountFilter.ACTIVE -> if (uiState.hasMonitoringData && !uiState.isMonitoringStale) {
                        "Verified Online/Connected in MACResellerMonitoring • Tap to open Monitoring"
                    } else if (uiState.isMonitoringStale) {
                        "Monitoring snapshot is stale (>12h) • Tap to refresh in Panel"
                    } else {
                        "Monitoring data unavailable • Tap to sync from Active Client Monitoring"
                    }
                    PppoeAccountFilter.OFFLINE -> if (uiState.hasMonitoringData && !uiState.isMonitoringStale) {
                        "Verified Offline/Disconnected in MACResellerMonitoring • Unknown/Stale excluded"
                    } else if (uiState.isMonitoringStale) {
                        "Monitoring snapshot is stale (>12h) • Tap to refresh in Panel"
                    } else {
                        "Monitoring data unavailable • Tap to sync from Active Client Monitoring"
                    }
                    else ->
                        "Synced from Client List M. Status / State • Tap to open Client List in Panel"
                }
                Surface(
                    color = sectionColor.copy(alpha = 0.11f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, sectionColor.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        .clickable { onOpenCloudPanelUrl(targetUrl) }
                        .testTag("dashboard_section_panel_shortcut")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = sectionIcon,
                                contentDescription = null,
                                tint = sectionColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = sectionTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = sectionSubtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = sectionColor
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = "Open Panel",
                            tint = sectionColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        item(key = "results_header") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            ) {
                val hasFilterActive = uiState.searchQuery.isNotBlank() ||
                    uiState.selectedAccountFilter != AccountStatusFilter.ALL ||
                    uiState.selectedMonitoringFilter != MonitoringStatusFilter.ALL ||
                    uiState.selectedFilter != PppoeAccountFilter.ALL

                Text(
                    text = when {
                        !uiState.hasSubscriberSnapshot ->
                            stringResource(R.string.dashboard_snapshot_awaiting_subtitle)
                        !hasFilterActive ->
                            stringResource(R.string.dashboard_all_accounts_count, uiState.filteredSubscribers.size)
                        else ->
                            stringResource(
                                R.string.dashboard_filtered_accounts_count,
                                uiState.filteredSubscribers.size,
                                uiState.totalCount
                            )
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )

                if (hasFilterActive) {
                    Text(
                        text = stringResource(R.string.dashboard_clear_filters),
                        style = MaterialTheme.typography.labelLarge,
                        color = RoyalBlue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onClearAllFilters)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("dashboard_reset_filters_button")
                    )
                }
            }
        }

        if (uiState.allSubscribers.isEmpty()) {
            item(key = "empty_state") {
                DashboardEmptyState(
                    onOpenCloudPanel = onOpenCloudPanel,
                    onOpenAdminSync = onOpenAdminSync,
                    titleOverride = if (uiState.isSnapshotAwaitingData || uiState.isSnapshotPartialOrStale) {
                        stringResource(R.string.dashboard_snapshot_empty_title)
                    } else {
                        null
                    },
                    subtitleOverride = if (uiState.isSnapshotAwaitingData || uiState.isSnapshotPartialOrStale) {
                        if (uiState.panelReportedSubscriberCount > 0) {
                            stringResource(
                                R.string.dashboard_snapshot_awaiting_reported_fmt,
                                uiState.panelReportedSubscriberCount
                            )
                        } else {
                            stringResource(R.string.dashboard_snapshot_empty_subtitle)
                        }
                    } else {
                        null
                    }
                )
            }
        } else if (uiState.filteredSubscribers.isEmpty()) {
            item(key = "no_match_state") {
                DashboardNoSearchMatchState(
                    query = uiState.searchQuery,
                    selectedFilter = uiState.selectedFilter,
                    onClearFilters = onClearAllFilters
                )
            }
        } else {
            items(
                items = uiState.filteredSubscribers,
                key = { it.subscriberKey }
            ) { subscriber ->
                val usesDefaultPass = PppoeDashboardViewModel.usesDefaultPortalPassword(
                    subscriber = subscriber,
                    defaultPassword = uiState.defaultPortalPassword
                )
                val isCardPasswordVisible = perCardPinVisibility[subscriber.subscriberKey]
                    ?: showDefaultPinGlobally

                val cardChatThread = chatThreadsByKey[subscriber.subscriberKey]
                val cardScreenSession = screenSessionsByKey[subscriber.subscriberKey]

                PppoeUserAccountCard(
                    subscriber = subscriber,
                    selectedFilter = uiState.selectedFilter,
                    unreadChatCount = (cardChatThread?.unreadForAdmin ?: 0L).toInt().coerceAtLeast(0),
                    screenSession = cardScreenSession,
                    defaultPassword = uiState.defaultPortalPassword,
                    usesDefaultPassword = usesDefaultPass,
                    isPasswordVisible = isCardPasswordVisible,
                    isBusy = isBusy,
                    onTogglePasswordVisibility = {
                        perCardPinVisibility[subscriber.subscriberKey] = !isCardPasswordVisible
                    },
                    onCopyUsername = {
                        copyToClipboard(
                            context = context,
                            label = "ID/IP (PPPoE Username)",
                            text = subscriber.subscriberId
                        )
                        onShowMessage(
                            context.getString(
                                R.string.dashboard_copied_username,
                                subscriber.subscriberId
                            )
                        )
                    },
                    onCopyLiveIp = { ip ->
                        copyToClipboard(
                            context = context,
                            label = "Live IP Address",
                            text = ip
                        )
                        onShowMessage("Copied Live IP: $ip")
                    },
                    onCopyCredentials = {
                        val textToCopy = if (usesDefaultPass) {
                            "ID/IP (PPPoE): ${subscriber.subscriberId} | Password: ${uiState.defaultPortalPassword}"
                        } else {
                            subscriber.subscriberId
                        }
                        copyToClipboard(
                            context = context,
                            label = "PPPoE Account Credentials",
                            text = textToCopy
                        )
                        onShowMessage(
                            if (usesDefaultPass) {
                                context.getString(
                                    R.string.dashboard_copied_credentials,
                                    subscriber.subscriberId,
                                    uiState.defaultPortalPassword
                                )
                            } else {
                                context.getString(
                                    R.string.dashboard_copied_username,
                                    subscriber.subscriberId
                                )
                            }
                        )
                    },
                    onMarkPaid = { onMarkPaid(subscriber) },
                    onToggleSuspend = {
                        val isCurrentlySuspended = PppoeDashboardViewModel.isSubscriberSuspended(subscriber)
                        val next = if (isCurrentlySuspended) {
                            if (subscriber.dueAmountBdt > 0L) ConnectionStatus.DUE else ConnectionStatus.ACTIVE
                        } else {
                            ConnectionStatus.SUSPENDED
                        }
                        onUpdateConnectionStatus(subscriber, next)
                    },
                    onCallSubscriber = {
                        dialPhone(context, subscriber.phoneNumber, onShowMessage)
                    },
                    onShareSubscriber = {
                        shareSubscriberInfo(
                            context = context,
                            subscriber = subscriber,
                            defaultPassword = uiState.defaultPortalPassword,
                            usesDefaultPass = usesDefaultPass,
                            onShowMessage = onShowMessage
                        )
                    },
                    onEditSubscriber = {
                        onEditSubscriber(subscriber)
                    },
                    onUnlinkCustomer = {
                        onUnlinkCustomer(subscriber)
                    },
                    onOpenChat = {
                        onOpenChat(subscriber)
                    },
                    onScreenShareAction = {
                        if (cardScreenSession?.status == "SHARING" || cardScreenSession?.status == "REQUESTED") {
                            onOpenScreenViewer(subscriber.subscriberKey)
                        } else {
                            onRequestScreenShare(subscriber)
                        }
                    },
                    onOpenPanelPage = {
                        val targetUrl = when (uiState.selectedFilter) {
                            PppoeAccountFilter.ACTIVE,
                            PppoeAccountFilter.OFFLINE -> lastActiveMonitoringUrl.ifBlank { UrlPolicy.ACTIVE_MONITORING_URL }
                            PppoeAccountFilter.SUSPENDED -> lastClientListUrl.ifBlank { UrlPolicy.CLIENT_LIST_URL }
                            else -> lastClientListUrl.ifBlank { lastActiveMonitoringUrl }.ifBlank { null }
                        }
                        onOpenCloudPanelUrl(targetUrl)
                    },
                    onOpenDetails = { onOpenDetails(subscriber) },
                    onOpenRouter = { ipAddress ->
                        val cleanIp = ipAddress.trim().removePrefix("http://").removePrefix("https://").substringBefore("/")
                        if (cleanIp.isNotBlank() && cleanIp.none { it.isWhitespace() }) {
                            onOpenRouterUrl("http://$cleanIp:8080")
                        } else {
                            onShowMessage("Router IP address is invalid.")
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun DashboardHeaderWithSearch(
    uiState: PppoeDashboardUiState,
    pendingTxnCount: Int,
    isRefreshing: Boolean,
    hasAppUpdateAvailable: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onSelectFilter: (PppoeAccountFilter) -> Unit,
    onSelectAccountFilter: (AccountStatusFilter) -> Unit = {},
    onSelectMonitoringFilter: (MonitoringStatusFilter) -> Unit = {},
    onClearAllFilters: () -> Unit = {},
    onRefreshFromPanel: () -> Unit,
    onAddUser: () -> Unit,
    onOpenNotices: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    onOpenAdminSync: () -> Unit,
    onSearchSubmitted: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF07152F), Color(0xFF123E91), Color(0xFF1768D5))
                )
            )
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 16.dp, vertical = 12.dp)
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
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Router,
                            contentDescription = null,
                            tint = CyanAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = stringResource(R.string.dashboard_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            !uiState.hasSubscriberSnapshot ->
                                stringResource(R.string.dashboard_snapshot_awaiting_subtitle)
                            uiState.isSnapshotPartialOrStale ->
                                stringResource(R.string.dashboard_snapshot_stale_subtitle, uiState.totalCount)
                            else ->
                                stringResource(R.string.dashboard_subtitle, uiState.totalCount)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (uiState.isSnapshotPartialOrStale) StatusWarning else CyanAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                IconButton(
                    onClick = onRefreshFromPanel,
                    enabled = !isRefreshing,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("dashboard_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.dashboard_refresh_button_cd),
                        tint = if (isRefreshing) PureWhite.copy(alpha = 0.45f) else CyanAccent,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onOpenNotices,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("dashboard_notices_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Campaign,
                        contentDescription = stringResource(R.string.dashboard_notices_cd),
                        tint = PureWhite,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onCheckAppUpdate,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("dashboard_check_update_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = stringResource(R.string.action_check_updates),
                            tint = if (hasAppUpdateAvailable) StatusSuccess else PureWhite,
                            modifier = Modifier.size(19.dp)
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
                    onClick = onAddUser,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("dashboard_add_user_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PersonAdd,
                        contentDescription = stringResource(R.string.dashboard_add_user_cd),
                        tint = PureWhite,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onOpenAdminSync,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("dashboard_admin_sync_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.CloudSync,
                            contentDescription = stringResource(R.string.action_admin_sync),
                            tint = if (pendingTxnCount > 0) StatusWarning else CyanAccent,
                            modifier = Modifier.size(19.dp)
                        )
                        if (pendingTxnCount > 0) {
                            Surface(
                                color = StatusWarning,
                                shape = CircleShape,
                                modifier = Modifier.align(Alignment.TopEnd)
                            ) {
                                Text(
                                    text = if (pendingTxnCount > 9) "9+" else pendingTxnCount.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = DeepNavy,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = uiState.searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = {
                Text(
                    text = stringResource(R.string.dashboard_search_placeholder),
                    style = MaterialTheme.typography.bodyMedium,
                    color = PureWhite.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.cd_dashboard_search),
                    tint = CyanAccent
                )
            },
            trailingIcon = {
                if (uiState.searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = onClearSearch,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("dashboard_search_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_clear_search),
                            tint = PureWhite
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearchSubmitted() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = DeepNavy.copy(alpha = 0.45f),
                unfocusedContainerColor = DeepNavy.copy(alpha = 0.35f),
                focusedBorderColor = CyanAccent,
                unfocusedBorderColor = PureWhite.copy(alpha = 0.25f),
                focusedTextColor = PureWhite,
                unfocusedTextColor = PureWhite,
                cursorColor = CyanAccent
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_search_input")
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Row 1: Account Status Chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_account_filter_row")
        ) {
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_all_accounts, uiState.totalCount),
                    selected = uiState.selectedAccountFilter == AccountStatusFilter.ALL,
                    accentColor = PureWhite,
                    onClick = {
                        onSelectAccountFilter(AccountStatusFilter.ALL)
                        if (uiState.selectedMonitoringFilter == MonitoringStatusFilter.ALL) {
                            onSelectFilter(PppoeAccountFilter.ALL)
                        }
                    },
                    testTag = "dashboard_filter_account_all"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_active, uiState.accountActiveCount),
                    selected = uiState.selectedAccountFilter == AccountStatusFilter.ACTIVE,
                    accentColor = StatusSuccess,
                    onClick = {
                        onSelectAccountFilter(AccountStatusFilter.ACTIVE)
                    },
                    testTag = "dashboard_filter_account_active"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_due, uiState.dueCount),
                    selected = uiState.selectedAccountFilter == AccountStatusFilter.DUE,
                    accentColor = CyanAccent,
                    onClick = {
                        onSelectAccountFilter(AccountStatusFilter.DUE)
                        onSelectFilter(PppoeAccountFilter.DUE)
                    },
                    testTag = "dashboard_filter_account_due"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_suspended, uiState.suspendedCount),
                    selected = uiState.selectedAccountFilter == AccountStatusFilter.SUSPENDED,
                    accentColor = StatusError,
                    onClick = {
                        onSelectAccountFilter(AccountStatusFilter.SUSPENDED)
                        onSelectFilter(PppoeAccountFilter.SUSPENDED)
                    },
                    testTag = "dashboard_filter_account_suspended"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_expired, uiState.expiredCount),
                    selected = uiState.selectedAccountFilter == AccountStatusFilter.EXPIRED,
                    accentColor = StatusWarning,
                    onClick = {
                        onSelectAccountFilter(AccountStatusFilter.EXPIRED)
                        onSelectFilter(PppoeAccountFilter.EXPIRED)
                    },
                    testTag = "dashboard_filter_account_expired"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_unknown, uiState.accountUnknownCount),
                    selected = uiState.selectedAccountFilter == AccountStatusFilter.UNKNOWN,
                    accentColor = PureWhite.copy(alpha = 0.7f),
                    onClick = {
                        onSelectAccountFilter(AccountStatusFilter.UNKNOWN)
                    },
                    testTag = "dashboard_filter_account_unknown"
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Row 2: Monitoring Status Chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_monitoring_filter_row")
        ) {
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_all_monitoring, uiState.totalCount),
                    selected = uiState.selectedMonitoringFilter == MonitoringStatusFilter.ALL,
                    accentColor = PureWhite,
                    onClick = {
                        onSelectMonitoringFilter(MonitoringStatusFilter.ALL)
                        if (uiState.selectedAccountFilter == AccountStatusFilter.ALL) {
                            onSelectFilter(PppoeAccountFilter.ALL)
                        }
                    },
                    testTag = "dashboard_filter_monitoring_all"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_online, uiState.onlineCount),
                    selected = uiState.selectedMonitoringFilter == MonitoringStatusFilter.ONLINE,
                    accentColor = StatusSuccess,
                    onClick = {
                        onSelectMonitoringFilter(MonitoringStatusFilter.ONLINE)
                        onSelectFilter(PppoeAccountFilter.ACTIVE)
                    },
                    testTag = "dashboard_filter_monitoring_online"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_offline, uiState.offlineCount),
                    selected = uiState.selectedMonitoringFilter == MonitoringStatusFilter.OFFLINE,
                    accentColor = StatusWarning,
                    onClick = {
                        onSelectMonitoringFilter(MonitoringStatusFilter.OFFLINE)
                        onSelectFilter(PppoeAccountFilter.OFFLINE)
                    },
                    testTag = "dashboard_filter_monitoring_offline"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_unmonitored, uiState.unmonitoredTotalCount),
                    selected = uiState.selectedMonitoringFilter == MonitoringStatusFilter.UNMONITORED,
                    accentColor = PureWhite.copy(alpha = 0.7f),
                    onClick = {
                        onSelectMonitoringFilter(MonitoringStatusFilter.UNMONITORED)
                    },
                    testTag = "dashboard_filter_monitoring_unmonitored"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_unknown, uiState.monitoringUnknownCount),
                    selected = uiState.selectedMonitoringFilter == MonitoringStatusFilter.UNKNOWN,
                    accentColor = PureWhite.copy(alpha = 0.7f),
                    onClick = {
                        onSelectMonitoringFilter(MonitoringStatusFilter.UNKNOWN)
                    },
                    testTag = "dashboard_filter_monitoring_unknown"
                )
            }
        }
    }
}

@Composable
private fun DashboardFilterChip(
    label: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    testTag: String
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = if (accentColor == PureWhite || accentColor == CyanAccent) CyanAccent else accentColor,
            selectedLabelColor = if (accentColor == PureWhite || accentColor == CyanAccent) DeepNavy else PureWhite,
            containerColor = DeepNavy.copy(alpha = 0.35f),
            labelColor = PureWhite.copy(alpha = 0.9f)
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = PureWhite.copy(alpha = 0.25f),
            selectedBorderColor = accentColor
        ),
        modifier = Modifier.testTag(testTag)
    )
}

@Composable
private fun DefaultCustomerPasswordBanner(
    defaultPassword: String,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    onCopyPassword: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline,
                shape = RoundedCornerShape(20.dp)
            )
            .testTag("dashboard_default_password_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    color = RoyalBlue.copy(alpha = 0.14f),
                    shape = CircleShape,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = RoyalBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = stringResource(R.string.dashboard_default_password_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.dashboard_default_password_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.dashboard_default_password_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (isRevealed) defaultPassword else "•".repeat(defaultPassword.length.coerceAtLeast(4)),
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.titleLarge,
                            color = RoyalBlue,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("dashboard_default_password_value")
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onToggleReveal,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("dashboard_toggle_default_password_button")
                        ) {
                            Icon(
                                imageVector = if (isRevealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = stringResource(
                                    if (isRevealed) R.string.cd_hide_password else R.string.cd_show_password
                                ),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(
                            onClick = onCopyPassword,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("dashboard_copy_default_password_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.cd_copy_password),
                                tint = RoyalBlue
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardMetricsStrip(
    uiState: PppoeDashboardUiState,
    onSelectFilter: (PppoeAccountFilter) -> Unit,
    onSelectAccountFilter: (AccountStatusFilter) -> Unit = {},
    onSelectMonitoringFilter: (MonitoringStatusFilter) -> Unit = {}
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        val showConfirmedTotals = uiState.hasSubscriberSnapshot
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_total),
                value = if (showConfirmedTotals) uiState.totalCount.toString() else "—",
                accentColor = RoyalBlue,
                selected = uiState.selectedAccountFilter == AccountStatusFilter.ALL && uiState.selectedMonitoringFilter == MonitoringStatusFilter.ALL,
                onClick = {
                    onSelectAccountFilter(AccountStatusFilter.ALL)
                    onSelectMonitoringFilter(MonitoringStatusFilter.ALL)
                    onSelectFilter(PppoeAccountFilter.ALL)
                },
                testTag = "dashboard_kpi_total_tile",
                modifier = Modifier.weight(1f)
            )
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_active),
                value = if (uiState.hasMonitoringData) uiState.onlineCount.toString() else "—",
                accentColor = StatusSuccess,
                selected = uiState.selectedMonitoringFilter == MonitoringStatusFilter.ONLINE || uiState.selectedFilter == PppoeAccountFilter.ACTIVE,
                onClick = {
                    onSelectMonitoringFilter(MonitoringStatusFilter.ONLINE)
                    onSelectFilter(PppoeAccountFilter.ACTIVE)
                },
                testTag = "dashboard_kpi_active_tile",
                modifier = Modifier.weight(1f)
            )
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_offline),
                value = if (uiState.hasMonitoringData) uiState.offlineCount.toString() else "—",
                accentColor = if (uiState.offlineCount > 0) StatusWarning else StatusSuccess,
                selected = uiState.selectedMonitoringFilter == MonitoringStatusFilter.OFFLINE || uiState.selectedFilter == PppoeAccountFilter.OFFLINE,
                onClick = {
                    onSelectMonitoringFilter(MonitoringStatusFilter.OFFLINE)
                    onSelectFilter(PppoeAccountFilter.OFFLINE)
                },
                testTag = "dashboard_kpi_offline_tile",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_suspended),
                value = if (showConfirmedTotals) uiState.suspendedCount.toString() else "—",
                accentColor = if (uiState.suspendedCount > 0) StatusError else StatusSuccess,
                selected = uiState.selectedAccountFilter == AccountStatusFilter.SUSPENDED || uiState.selectedFilter == PppoeAccountFilter.SUSPENDED,
                onClick = {
                    onSelectAccountFilter(AccountStatusFilter.SUSPENDED)
                    onSelectFilter(PppoeAccountFilter.SUSPENDED)
                },
                testTag = "dashboard_kpi_suspended_tile",
                modifier = Modifier.weight(1f)
            )
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_expired),
                value = if (showConfirmedTotals) uiState.expiredCount.toString() else "—",
                accentColor = if (uiState.expiredCount > 0) StatusWarning else StatusSuccess,
                selected = uiState.selectedAccountFilter == AccountStatusFilter.EXPIRED || uiState.selectedFilter == PppoeAccountFilter.EXPIRED,
                onClick = {
                    onSelectAccountFilter(AccountStatusFilter.EXPIRED)
                    onSelectFilter(PppoeAccountFilter.EXPIRED)
                },
                testTag = "dashboard_kpi_expired_tile",
                modifier = Modifier.weight(1f)
            )
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_total_due),
                value = if (showConfirmedTotals) "৳${uiState.totalDueBdt}" else "—",
                accentColor = if (uiState.totalDueBdt > 0L) StatusWarning else StatusSuccess,
                selected = uiState.selectedAccountFilter == AccountStatusFilter.DUE || uiState.selectedFilter == PppoeAccountFilter.DUE,
                onClick = {
                    onSelectAccountFilter(AccountStatusFilter.DUE)
                    onSelectFilter(PppoeAccountFilter.DUE)
                },
                testTag = "dashboard_kpi_due_tile",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_unknown),
                value = if (uiState.hasMonitoringData) uiState.unknownCount.toString() else "—",
                accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                selected = uiState.selectedMonitoringFilter == MonitoringStatusFilter.UNKNOWN,
                onClick = {
                    onSelectMonitoringFilter(MonitoringStatusFilter.UNKNOWN)
                },
                testTag = "dashboard_kpi_unknown_tile",
                modifier = Modifier.weight(1f)
            )
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_total_monitored),
                value = if (uiState.hasMonitoringData) uiState.totalMonitoredCount.toString() else "—",
                accentColor = RoyalBlue,
                selected = false,
                onClick = {
                    onSelectMonitoringFilter(MonitoringStatusFilter.ALL)
                },
                testTag = "dashboard_kpi_total_monitored_tile",
                modifier = Modifier.weight(1f)
            )
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_unmonitored),
                value = if (showConfirmedTotals) (uiState.unmonitoredCount + uiState.staleCount).toString() else "—",
                accentColor = if (uiState.staleCount > 0) StatusWarning else MaterialTheme.colorScheme.onSurfaceVariant,
                selected = uiState.selectedMonitoringFilter == MonitoringStatusFilter.UNMONITORED,
                onClick = {
                    onSelectMonitoringFilter(MonitoringStatusFilter.UNMONITORED)
                },
                testTag = "dashboard_kpi_unmonitored_tile",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_monthly_billing),
                value = if (showConfirmedTotals) "৳${uiState.monthlyRecurringTotalBdt}" else "—",
                accentColor = RoyalBlue,
                selected = false,
                onClick = null,
                testTag = "dashboard_kpi_monthly_tile",
                modifier = Modifier.weight(1f)
            )
        }
        if (!showConfirmedTotals || uiState.isSnapshotPartialOrStale) {
            val bannerText = when {
                !showConfirmedTotals && uiState.panelReportedSubscriberCount > 0 ->
                    stringResource(
                        R.string.dashboard_snapshot_awaiting_reported_fmt,
                        uiState.panelReportedSubscriberCount
                    )
                !showConfirmedTotals ->
                    stringResource(R.string.dashboard_snapshot_awaiting_banner)
                else -> {
                    val effectiveTs = uiState.lastSuccessfulSnapshotAtMs
                    val lastSyncSuffix = buildString {
                        if (uiState.snapshotAgeLabel.isNotBlank() || effectiveTs > 0L) {
                            append(" (")
                            if (uiState.snapshotAgeLabel.isNotBlank()) {
                                append(uiState.snapshotAgeLabel)
                            }
                            if (effectiveTs > 0L) {
                                if (uiState.snapshotAgeLabel.isNotBlank()) append(" • ")
                                append(formatMonitoringTimestamp(effectiveTs))
                            }
                            append(")")
                        }
                    }
                    stringResource(
                        R.string.dashboard_snapshot_partial_banner_fmt,
                        uiState.totalCount,
                        lastSyncSuffix
                    )
                }
            }
            val bannerColor = if (uiState.isSnapshotPartialOrStale) StatusWarning else MaterialTheme.colorScheme.onSurfaceVariant
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bannerColor.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                    .border(1.dp, bannerColor.copy(alpha = 0.30f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag("dashboard_snapshot_status_banner")
            ) {
                Text(
                    text = bannerText,
                    style = MaterialTheme.typography.labelSmall,
                    color = bannerColor,
                    fontWeight = FontWeight.Medium
                )
                if (uiState.snapshotStatusNote.isNotBlank()) {
                    Text(
                        text = uiState.snapshotStatusNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (uiState.diagnosticsSummary.isNotBlank()) {
                    Text(
                        text = uiState.diagnosticsSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        val freshnessLabel = when {
            !uiState.hasMonitoringData || uiState.lastMonitoringSyncAtMs <= 0L ->
                stringResource(R.string.dashboard_monitoring_unavailable)
            uiState.isMonitoringStale ->
                stringResource(
                    R.string.dashboard_monitoring_stale_fmt,
                    formatMonitoringTimestamp(uiState.lastMonitoringSyncAtMs),
                    uiState.staleCount
                )
            else ->
                stringResource(
                    R.string.dashboard_monitoring_fresh_fmt,
                    formatMonitoringTimestamp(uiState.lastMonitoringSyncAtMs)
                )
        }
        val freshnessColor = when {
            !uiState.hasMonitoringData || uiState.lastMonitoringSyncAtMs <= 0L ->
                MaterialTheme.colorScheme.onSurfaceVariant
            uiState.isMonitoringStale -> StatusWarning
            else -> StatusSuccess
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(freshnessColor.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                .border(1.dp, freshnessColor.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("dashboard_monitoring_freshness_bar")
        ) {
            Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = null,
                tint = freshnessColor,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = freshnessLabel,
                style = MaterialTheme.typography.labelSmall,
                color = freshnessColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatMonitoringTimestamp(timeMs: Long): String {
    if (timeMs <= 0L) return "—"
    return runCatching {
        java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.US).format(java.util.Date(timeMs))
    }.getOrDefault("—")
}

@Composable
private fun DashboardKpiTile(
    label: String,
    value: String,
    accentColor: Color,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    testTag: String? = null,
    modifier: Modifier = Modifier
) {
    val borderColor = if (selected) accentColor else MaterialTheme.colorScheme.outline
    val bgColor = if (selected) accentColor.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = if (selected) 3.dp else 1.dp,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.titleMedium,
                color = accentColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}


@Composable
private fun CustomerDetailsDialog(
    subscriber: SyncedSubscriber,
    onDismiss: () -> Unit
) {
    val monitoringState = PppoeDashboardViewModel.resolveCardMonitoringState(subscriber)
    val statusText = when (monitoringState) {
        PppoeDashboardViewModel.CardMonitoringState.ONLINE -> "Online"
        PppoeDashboardViewModel.CardMonitoringState.OFFLINE -> "Offline"
        PppoeDashboardViewModel.CardMonitoringState.STALE -> "Stale"
        PppoeDashboardViewModel.CardMonitoringState.UNKNOWN -> "Unknown"
        PppoeDashboardViewModel.CardMonitoringState.UNMONITORED -> "Not monitored"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .heightIn(max = 720.dp)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp)
                    .testTag("customer_details_dialog")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = subscriber.customerName.ifBlank { subscriber.subscriberId },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = subscriber.subscriberId,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close customer details")
                    }
                }

                CustomerDetailSectionTitle("Customer Information")
                CustomerDetailRow("Full Name", subscriber.customerName, showWhenBlank = true)
                CustomerDetailRow("Mobile", subscriber.phoneNumber, showWhenBlank = true)
                CustomerDetailRow("Address", subscriber.address, showWhenBlank = true)
                CustomerDetailRow("Zone", subscriber.zoneArea)
                CustomerDetailRow("Sub Zone / Box", subscriber.subZoneBox)

                HorizontalDivider()
                CustomerDetailSectionTitle("Connection Information")
                CustomerDetailRow("PPPoE Username", subscriber.subscriberId)
                CustomerDetailRow("Connection Status", statusText)
                CustomerDetailRow("Connection Date", subscriber.connectionDate.takeIf { it.isNotBlank() }?.let(::formatConnectionDate).orEmpty())
                CustomerDetailRow("Package", subscriber.packageName)
                CustomerDetailRow("Connection Type", subscriber.connectionType)
                CustomerDetailRow("IP Address", subscriber.liveIp.ifBlank { subscriber.ipAddress })
                CustomerDetailRow("MAC Address", subscriber.macAddress.ifBlank { subscriber.callerIdMac })
                CustomerDetailRow("Router / NAS Interface", subscriber.nasInterface)
                CustomerDetailRow("Uptime", subscriber.uptime)

                HorizontalDivider()
                CustomerDetailSectionTitle("Billing Information")
                CustomerDetailRow("Monthly Fee", "৳${subscriber.monthlyFeeBdt}")
                CustomerDetailRow("Due Amount", "৳${subscriber.dueAmountBdt}")
                CustomerDetailRow("Billing Cycle", subscriber.billingCycle)

                HorizontalDivider()
                CustomerDetailSectionTitle("Live Monitoring")
                CustomerDetailRow("Download Rate", subscriber.rxRate)
                CustomerDetailRow("Upload Rate", subscriber.txRate)
                CustomerDetailRow("Download Total", subscriber.rxTotal)
                CustomerDetailRow("Upload Total", subscriber.txTotal)
                CustomerDetailRow("Ping Details", subscriber.pingDetails)
                CustomerDetailRow("Peak Download", subscriber.peakRxRate)
                CustomerDetailRow("Peak Upload", subscriber.peakTxRate)

                Text(
                    text = "Fields not provided by the ISP Panel are marked \"Not available in panel\" and are never invented.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CustomerDetailSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp)
    )
}

@Composable
private fun CustomerDetailRow(
    label: String,
    value: String,
    showWhenBlank: Boolean = false
) {
    val isMissing = value.isBlank()
    if (!isMissing || showWhenBlank) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "$label:",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.widthIn(min = 104.dp, max = 124.dp)
            )
            Text(
                text = if (isMissing) "Not available in panel" else value,
                style = MaterialTheme.typography.bodySmall,
                color = if (isMissing) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                fontWeight = if (isMissing) FontWeight.Normal else FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

