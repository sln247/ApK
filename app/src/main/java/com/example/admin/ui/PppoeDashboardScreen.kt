package com.example.admin.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import com.example.webview.UrlPolicy
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.R
import com.example.admin.PanelRefreshOutcome
import com.example.admin.PppoeAccountFilter
import com.example.admin.PppoeDashboardUiState
import com.example.admin.PppoeDashboardViewModel
import com.example.customer.AdminSyncRepository
import com.example.customer.ConnectionStatus
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.ScreenShareSession
import com.example.customer.SupportChatThread
import com.example.customer.SyncedSubscriber
import com.example.ui.components.ProvideSafeTextToolbar
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LightTextSecondary
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RocketBlue
import com.example.ui.theme.RocketCyan
import com.example.ui.theme.RocketIspTheme
import com.example.ui.theme.RocketNavy
import com.example.ui.theme.RocketNavyDeep
import com.example.ui.theme.RocketNavyElevated
import com.example.ui.theme.RocketNavySurface
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun PppoeDashboardScreen(
    pendingTxnCount: Int = 0,
    unreadChatCount: Int = 0,
    activeScreenShareCount: Int = 0,
    lastClientListUrl: String = "",
    lastActiveMonitoringUrl: String = "",
    onOpenCloudPanel: () -> Unit,
    onOpenCloudPanelUrl: (String?) -> Unit = { onOpenCloudPanel() },
    onOpenAdminSync: () -> Unit,
    onOpenPaymentInbox: () -> Unit = onOpenAdminSync,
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
            .background(RocketNavy)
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
            onRefreshFromPanel = triggerPanelRefresh,
            onAddUser = {
                focusManager.clearFocus(force = true)
                editingSubscriber = null
                showCreateSubscriberDialog = true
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
                chatThreadsByKey = chatThreadsByKey,
                screenSessionsByKey = screenSessionsByKey,
                lastClientListUrl = lastClientListUrl,
                lastActiveMonitoringUrl = lastActiveMonitoringUrl,
                showDefaultPinGloballyState = showDefaultPinGloballyState,
                perCardPinVisibility = perCardPinVisibility,
                onClearAllFilters = {
                    focusManager.clearFocus(force = true)
                    viewModel.clearAllFilters()
                },
                onOpenCloudPanel = onOpenCloudPanel,
                onOpenCloudPanelUrl = onOpenCloudPanelUrl,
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
                onShowMessage = onShowMessage
            )
        }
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
                                    .background(RocketNavy)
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
                setColorSchemeColors(0xFF1D63ED.toInt(), 0xFF38BDF8.toInt())
                setProgressBackgroundColorSchemeColor(0xFF0F294A.toInt())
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
    chatThreadsByKey: Map<String, SupportChatThread>,
    screenSessionsByKey: Map<String, ScreenShareSession>,
    lastClientListUrl: String,
    lastActiveMonitoringUrl: String,
    showDefaultPinGloballyState: androidx.compose.runtime.MutableState<Boolean>,
    perCardPinVisibility: SnapshotStateMap<String, Boolean>,
    onClearAllFilters: () -> Unit,
    onOpenCloudPanel: () -> Unit,
    onOpenCloudPanelUrl: (String?) -> Unit,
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
        if (pendingTxnCount > 0) {
            item(key = "pending_txn_alert_banner") {
                Surface(
                    color = StatusWarning.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, StatusWarning.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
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
                                    color = PureWhite,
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
                    color = RocketCyan.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, RocketCyan.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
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
                                tint = RocketCyan,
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
                                    color = PureWhite,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Tap to open Inbox for live chat or remote screen view",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RocketCyan
                                )
                            }
                        }
                        Text(
                            text = "Open ->",
                            style = MaterialTheme.typography.labelLarge,
                            color = RocketCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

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

        item(key = "kpi_strip") {
            DashboardMetricsStrip(
                uiState = uiState,
                onSelectFilter = onSelectFilter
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
                    PppoeAccountFilter.ACTIVE ->
                        "Connected from MACResellerMonitoring • Tap to open Monitoring in Panel"
                    PppoeAccountFilter.OFFLINE -> if (uiState.hasMonitoringData) {
                        "Disconnected on MACResellerMonitoring • Tap to open Monitoring in Panel"
                    } else {
                        "Active package awaiting live Monitoring check • Tap to open Monitoring"
                    }
                    else ->
                        "Synced from Client List M. Status / State • Tap to open Client List in Panel"
                }
                Surface(
                    color = sectionColor.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, sectionColor.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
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
                                    color = PureWhite,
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
                Text(
                    text = if (uiState.searchQuery.isBlank() && uiState.selectedFilter == PppoeAccountFilter.ALL) {
                        stringResource(R.string.dashboard_all_accounts_count, uiState.filteredSubscribers.size)
                    } else {
                        stringResource(
                            R.string.dashboard_filtered_accounts_count,
                            uiState.filteredSubscribers.size,
                            uiState.totalCount
                        )
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = PureWhite,
                    fontWeight = FontWeight.Bold
                )

                if (uiState.searchQuery.isNotBlank() || uiState.selectedFilter != PppoeAccountFilter.ALL) {
                    Text(
                        text = stringResource(R.string.dashboard_clear_filters),
                        style = MaterialTheme.typography.labelLarge,
                        color = RocketCyan,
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
                    onOpenAdminSync = onOpenAdminSync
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
    onRefreshFromPanel: () -> Unit,
    onAddUser: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    onOpenAdminSync: () -> Unit,
    onSearchSubmitted: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(RocketNavyDeep, RocketNavy)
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
                    color = RocketBlue.copy(alpha = 0.22f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Router,
                            contentDescription = null,
                            tint = RocketCyan,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = stringResource(R.string.dashboard_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.dashboard_subtitle, uiState.totalCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = RocketCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onRefreshFromPanel,
                    enabled = !isRefreshing,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("dashboard_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.dashboard_refresh_button_cd),
                        tint = if (isRefreshing) LightTextSecondary else RocketCyan,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(
                    onClick = onCheckAppUpdate,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("dashboard_check_update_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = stringResource(R.string.action_check_updates),
                            tint = if (hasAppUpdateAvailable) StatusSuccess else PureWhite,
                            modifier = Modifier.size(22.dp)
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
                        .size(48.dp)
                        .testTag("dashboard_add_user_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PersonAdd,
                        contentDescription = stringResource(R.string.dashboard_add_user_cd),
                        tint = PureWhite,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(
                    onClick = onOpenAdminSync,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("dashboard_admin_sync_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.CloudSync,
                            contentDescription = stringResource(R.string.action_admin_sync),
                            tint = if (pendingTxnCount > 0) StatusWarning else RocketCyan,
                            modifier = Modifier.size(22.dp)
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
                                    color = RocketNavyDeep,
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
                    color = LightTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.cd_dashboard_search),
                    tint = RocketCyan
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
                focusedContainerColor = RocketNavySurface,
                unfocusedContainerColor = RocketNavySurface,
                focusedBorderColor = RocketCyan,
                unfocusedBorderColor = RocketNavyElevated,
                focusedTextColor = PureWhite,
                unfocusedTextColor = PureWhite,
                cursorColor = RocketCyan
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_search_input")
        )

        Spacer(modifier = Modifier.height(10.dp))

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_filter_row")
        ) {
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_all, uiState.totalCount),
                    selected = uiState.selectedFilter == PppoeAccountFilter.ALL,
                    accentColor = RocketBlue,
                    onClick = { onSelectFilter(PppoeAccountFilter.ALL) },
                    testTag = "dashboard_filter_all"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_active, uiState.activeCount),
                    selected = uiState.selectedFilter == PppoeAccountFilter.ACTIVE,
                    accentColor = StatusSuccess,
                    onClick = { onSelectFilter(PppoeAccountFilter.ACTIVE) },
                    testTag = "dashboard_filter_active"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_offline, uiState.offlineCount),
                    selected = uiState.selectedFilter == PppoeAccountFilter.OFFLINE,
                    accentColor = StatusWarning,
                    onClick = { onSelectFilter(PppoeAccountFilter.OFFLINE) },
                    testTag = "dashboard_filter_offline"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_suspended, uiState.suspendedCount),
                    selected = uiState.selectedFilter == PppoeAccountFilter.SUSPENDED,
                    accentColor = StatusError,
                    onClick = { onSelectFilter(PppoeAccountFilter.SUSPENDED) },
                    testTag = "dashboard_filter_suspended"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_expired, uiState.expiredCount),
                    selected = uiState.selectedFilter == PppoeAccountFilter.EXPIRED,
                    accentColor = StatusWarning,
                    onClick = { onSelectFilter(PppoeAccountFilter.EXPIRED) },
                    testTag = "dashboard_filter_expired"
                )
            }
            item {
                DashboardFilterChip(
                    label = stringResource(R.string.dashboard_filter_due, uiState.dueCount),
                    selected = uiState.selectedFilter == PppoeAccountFilter.DUE,
                    accentColor = RocketCyan,
                    onClick = { onSelectFilter(PppoeAccountFilter.DUE) },
                    testTag = "dashboard_filter_due"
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
            selectedContainerColor = accentColor,
            selectedLabelColor = PureWhite,
            containerColor = RocketNavySurface,
            labelColor = LightTextSecondary
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = RocketNavyElevated,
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
        color = RocketNavySurface,
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(
                    colors = listOf(RocketCyan.copy(alpha = 0.7f), RocketBlue.copy(alpha = 0.7f))
                ),
                shape = RoundedCornerShape(18.dp)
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
                    color = RocketCyan.copy(alpha = 0.16f),
                    shape = CircleShape,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = RocketCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = stringResource(R.string.dashboard_default_password_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.dashboard_default_password_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary
                    )
                }
            }

            Surface(
                color = RocketNavyDeep,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, RocketNavyElevated, RoundedCornerShape(12.dp))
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
                            color = LightTextSecondary
                        )
                        Text(
                            text = if (isRevealed) defaultPassword else "•".repeat(defaultPassword.length.coerceAtLeast(4)),
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.titleLarge,
                            color = RocketCyan,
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
                                tint = PureWhite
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
                                tint = RocketCyan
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
    onSelectFilter: (PppoeAccountFilter) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_total),
                value = uiState.totalCount.toString(),
                accentColor = RocketCyan,
                selected = uiState.selectedFilter == PppoeAccountFilter.ALL,
                onClick = { onSelectFilter(PppoeAccountFilter.ALL) },
                testTag = "dashboard_kpi_total_tile",
                modifier = Modifier.weight(1f)
            )
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_active),
                value = uiState.activeCount.toString(),
                accentColor = StatusSuccess,
                selected = uiState.selectedFilter == PppoeAccountFilter.ACTIVE,
                onClick = { onSelectFilter(PppoeAccountFilter.ACTIVE) },
                testTag = "dashboard_kpi_active_tile",
                modifier = Modifier.weight(1f)
            )
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_offline),
                value = uiState.offlineCount.toString(),
                accentColor = if (uiState.offlineCount > 0) StatusWarning else StatusSuccess,
                selected = uiState.selectedFilter == PppoeAccountFilter.OFFLINE,
                onClick = { onSelectFilter(PppoeAccountFilter.OFFLINE) },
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
                value = uiState.suspendedCount.toString(),
                accentColor = if (uiState.suspendedCount > 0) StatusError else StatusSuccess,
                selected = uiState.selectedFilter == PppoeAccountFilter.SUSPENDED,
                onClick = { onSelectFilter(PppoeAccountFilter.SUSPENDED) },
                testTag = "dashboard_kpi_suspended_tile",
                modifier = Modifier.weight(1f)
            )
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_expired),
                value = uiState.expiredCount.toString(),
                accentColor = if (uiState.expiredCount > 0) StatusWarning else StatusSuccess,
                selected = uiState.selectedFilter == PppoeAccountFilter.EXPIRED,
                onClick = { onSelectFilter(PppoeAccountFilter.EXPIRED) },
                testTag = "dashboard_kpi_expired_tile",
                modifier = Modifier.weight(1f)
            )
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_total_due),
                value = "৳${uiState.totalDueBdt}",
                accentColor = if (uiState.totalDueBdt > 0L) StatusWarning else StatusSuccess,
                selected = uiState.selectedFilter == PppoeAccountFilter.DUE,
                onClick = { onSelectFilter(PppoeAccountFilter.DUE) },
                testTag = "dashboard_kpi_due_tile",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            DashboardKpiTile(
                label = stringResource(R.string.dashboard_kpi_monthly_billing),
                value = "৳${uiState.monthlyRecurringTotalBdt}",
                accentColor = PureWhite,
                selected = false,
                onClick = null,
                testTag = "dashboard_kpi_monthly_tile",
                modifier = Modifier.weight(1f)
            )
        }
    }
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
    val borderColor = if (selected) accentColor else RocketNavyElevated
    val bgColor = if (selected) accentColor.copy(alpha = 0.14f) else RocketNavySurface
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = LightTextSecondary,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PppoeUserAccountCard(
    subscriber: SyncedSubscriber,
    selectedFilter: PppoeAccountFilter,
    unreadChatCount: Int,
    screenSession: ScreenShareSession?,
    defaultPassword: String,
    usesDefaultPassword: Boolean,
    isPasswordVisible: Boolean,
    isBusy: Boolean,
    onTogglePasswordVisibility: () -> Unit,
    onCopyUsername: () -> Unit,
    onCopyLiveIp: (String) -> Unit,
    onCopyCredentials: () -> Unit,
    onMarkPaid: () -> Unit,
    onToggleSuspend: () -> Unit,
    onCallSubscriber: () -> Unit,
    onShareSubscriber: () -> Unit,
    onEditSubscriber: () -> Unit,
    onUnlinkCustomer: () -> Unit,
    onOpenChat: () -> Unit,
    onScreenShareAction: () -> Unit,
    onOpenPanelPage: () -> Unit
) {
    val status = ConnectionStatus.fromRaw(subscriber.connectionStatus)
    val isSuspended = remember(subscriber.connectionStatus, subscriber.rawPanelStatus) {
        PppoeDashboardViewModel.isSubscriberSuspended(subscriber)
    }
    val isExpired = remember(subscriber.connectionStatus, subscriber.billingCycle) {
        PppoeDashboardViewModel.isSubscriberExpired(subscriber)
    }
    val statusColor = when {
        isSuspended -> StatusError
        isExpired || status == ConnectionStatus.DUE -> StatusWarning
        else -> StatusSuccess
    }

    Surface(
        color = RocketNavySurface,
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, RocketNavyElevated, RoundedCornerShape(18.dp))
            .testTag("dashboard_user_card_${subscriber.subscriberKey}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
                        color = statusColor.copy(alpha = 0.16f),
                        shape = CircleShape,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = subscriber.customerName.ifBlank { subscriber.subscriberId },
                            style = MaterialTheme.typography.titleMedium,
                            color = PureWhite,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Surface(
                            color = RocketBlue.copy(alpha = 0.22f),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onCopyUsername() }
                        ) {
                            Text(
                                text = "ID/IP: ${subscriber.subscriberId}",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = RocketCyan,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isExpired) {
                        Surface(
                            color = StatusWarning.copy(alpha = 0.18f),
                            shape = CircleShape,
                            modifier = Modifier
                                .border(1.dp, StatusWarning.copy(alpha = 0.65f), CircleShape)
                                .testTag("dashboard_card_expired_badge_${subscriber.subscriberKey}")
                        ) {
                            Text(
                                text = stringResource(R.string.dashboard_status_expired),
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusWarning,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }

                    if (!isExpired || status != ConnectionStatus.SUSPENDED || !subscriber.billingCycle.equals("Expired", ignoreCase = true)) {
                        Surface(
                            color = statusColor.copy(alpha = 0.16f),
                            shape = CircleShape,
                            modifier = Modifier.border(1.dp, statusColor.copy(alpha = 0.55f), CircleShape)
                        ) {
                            Text(
                                text = status.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = RocketCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = subscriber.packageName.ifBlank { "Rocket Fiber Broadband" },
                        style = MaterialTheme.typography.bodySmall,
                        color = PureWhite
                    )
                }
                if (subscriber.phoneNumber.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Phone,
                            contentDescription = null,
                            tint = LightTextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = subscriber.phoneNumber,
                            style = MaterialTheme.typography.bodySmall,
                            color = LightTextSecondary
                        )
                    }
                }
                if (subscriber.billingCycle.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = LightTextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = subscriber.billingCycle,
                            style = MaterialTheme.typography.bodySmall,
                            color = LightTextSecondary
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.dashboard_monthly_fee_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = LightTextSecondary
                    )
                    Text(
                        text = "৳${subscriber.monthlyFeeBdt}",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.bodyLarge,
                        color = PureWhite,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.dashboard_due_amount_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = LightTextSecondary
                    )
                    Text(
                        text = "৳${subscriber.dueAmountBdt}",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (subscriber.dueAmountBdt > 0L) StatusWarning else StatusSuccess,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            HorizontalDivider(color = RocketNavyElevated)

            val showMonitoringSection = selectedFilter == PppoeAccountFilter.ACTIVE ||
                selectedFilter == PppoeAccountFilter.OFFLINE ||
                subscriber.hasMonitoringSnapshot ||
                subscriber.activeOnline
            if (showMonitoringSection) {
                val monAccent = if (subscriber.activeOnline) StatusSuccess else StatusWarning
                Surface(
                    color = monAccent.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, monAccent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .testTag("dashboard_card_monitoring_${subscriber.subscriberKey}")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Lan,
                                    contentDescription = null,
                                    tint = monAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Active Client Monitoring",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = monAccent,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Surface(
                                color = if (subscriber.activeOnline) StatusSuccess.copy(alpha = 0.2f) else StatusWarning.copy(alpha = 0.2f),
                                shape = CircleShape
                            ) {
                                Text(
                                    text = if (subscriber.activeOnline) "ONLINE" else "OFFLINE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (subscriber.activeOnline) StatusSuccess else StatusWarning,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (subscriber.liveIp.isNotBlank()) {
                                Surface(
                                    color = RocketNavyDeep,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { onCopyLiveIp(subscriber.liveIp) }
                                ) {
                                    Text(
                                        text = "Live IP: ${subscriber.liveIp} (Copy)",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RocketCyan,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            if (subscriber.uptime.isNotBlank()) {
                                Text(
                                    text = "Uptime: ${subscriber.uptime}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PureWhite
                                )
                            }
                            if (subscriber.callerIdMac.isNotBlank()) {
                                Text(
                                    text = "MAC/Caller: ${subscriber.callerIdMac}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LightTextSecondary
                                )
                            }
                            if (subscriber.rxRate.isNotBlank() || subscriber.txRate.isNotBlank()) {
                                Text(
                                    text = "Rate: ↓${subscriber.rxRate.ifBlank { "—" }} / ↑${subscriber.txRate.ifBlank { "—" }}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RocketCyan
                                )
                            }
                            if (subscriber.rxTotal.isNotBlank() || subscriber.txTotal.isNotBlank()) {
                                Text(
                                    text = "Traffic: ↓${subscriber.rxTotal.ifBlank { "—" }} / ↑${subscriber.txTotal.ifBlank { "—" }}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LightTextSecondary
                                )
                            }
                            if (subscriber.nasInterface.isNotBlank()) {
                                Text(
                                    text = "NAS/Iface: ${subscriber.nasInterface}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LightTextSecondary
                                )
                            }
                            if (subscriber.liveIp.isBlank() &&
                                subscriber.uptime.isBlank() &&
                                subscriber.callerIdMac.isBlank() &&
                                subscriber.rxRate.isBlank() &&
                                subscriber.txRate.isBlank()
                            ) {
                                Text(
                                    text = if (subscriber.activeOnline) {
                                        "Connected session synced from Active Client Monitoring"
                                    } else {
                                        "Offline / Disconnected in Active Client Monitoring"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LightTextSecondary
                                )
                            }
                        }
                    }
                }
            }

            val hasClientListMeta = subscriber.rawPanelStatus.isNotBlank() ||
                subscriber.zoneArea.isNotBlank() ||
                subscriber.subZoneBox.isNotBlank() ||
                subscriber.connectionType.isNotBlank() ||
                subscriber.ipAddress.isNotBlank() ||
                subscriber.macAddress.isNotBlank()
            val showClientListSection = selectedFilter == PppoeAccountFilter.SUSPENDED || hasClientListMeta
            if (showClientListSection) {
                Surface(
                    color = if (selectedFilter == PppoeAccountFilter.SUSPENDED) {
                        StatusError.copy(alpha = 0.08f)
                    } else {
                        RocketNavyDeep
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (selectedFilter == PppoeAccountFilter.SUSPENDED) {
                                StatusError.copy(alpha = 0.35f)
                            } else {
                                RocketNavyElevated
                            },
                            RoundedCornerShape(12.dp)
                        )
                        .testTag("dashboard_card_client_meta_${subscriber.subscriberKey}")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Text(
                            text = "Client List Details",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selectedFilter == PppoeAccountFilter.SUSPENDED) StatusError else RocketCyan,
                            fontWeight = FontWeight.Bold
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (subscriber.rawPanelStatus.isNotBlank()) {
                                Text(
                                    text = "Panel Status: ${subscriber.rawPanelStatus}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSuspended) StatusError else PureWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (subscriber.zoneArea.isNotBlank()) {
                                Text(
                                    text = "Zone: ${subscriber.zoneArea}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LightTextSecondary
                                )
                            }
                            if (subscriber.subZoneBox.isNotBlank()) {
                                Text(
                                    text = "Box/Sub-zone: ${subscriber.subZoneBox}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LightTextSecondary
                                )
                            }
                            if (subscriber.connectionType.isNotBlank()) {
                                Text(
                                    text = "Type: ${subscriber.connectionType}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LightTextSecondary
                                )
                            }
                            if (subscriber.ipAddress.isNotBlank()) {
                                Surface(
                                    color = RocketNavySurface,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { onCopyLiveIp(subscriber.ipAddress) }
                                ) {
                                    Text(
                                        text = "IP: ${subscriber.ipAddress} (Copy)",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RocketCyan,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (subscriber.macAddress.isNotBlank()) {
                                Text(
                                    text = "MAC: ${subscriber.macAddress}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LightTextSecondary
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                color = RocketNavyDeep,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = if (usesDefaultPassword) RocketCyan else StatusSuccess,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = if (usesDefaultPassword) {
                                    stringResource(R.string.dashboard_card_default_pass_label)
                                } else {
                                    stringResource(R.string.dashboard_card_custom_pass_label)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = LightTextSecondary
                            )
                            AnimatedVisibility(visible = usesDefaultPassword) {
                                Text(
                                    text = if (isPasswordVisible) defaultPassword else "•".repeat(defaultPassword.length.coerceAtLeast(4)),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = RocketCyan,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.testTag("dashboard_card_password_${subscriber.subscriberKey}")
                                )
                            }
                            if (!usesDefaultPassword) {
                                Text(
                                    text = stringResource(R.string.dashboard_card_custom_pass_value),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StatusSuccess,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (usesDefaultPassword) {
                            IconButton(
                                onClick = onTogglePasswordVisibility,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("dashboard_card_toggle_pass_${subscriber.subscriberKey}")
                            ) {
                                Icon(
                                    imageVector = if (isPasswordVisible) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = stringResource(
                                        if (isPasswordVisible) R.string.cd_hide_password else R.string.cd_show_password
                                    ),
                                    tint = PureWhite,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = onCopyCredentials,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("dashboard_card_copy_${subscriber.subscriberKey}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.cd_copy_credentials),
                                tint = RocketCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (subscriber.dueAmountBdt > 0L) {
                    DashboardCardActionChip(
                        label = stringResource(R.string.dashboard_action_mark_paid),
                        icon = Icons.Rounded.CheckCircle,
                        accentColor = StatusSuccess,
                        enabled = !isBusy,
                        onClick = onMarkPaid,
                        testTag = "dashboard_mark_paid_${subscriber.subscriberKey}"
                    )
                }

                DashboardCardActionChip(
                    label = if (isSuspended) {
                        stringResource(R.string.dashboard_action_activate)
                    } else {
                        stringResource(R.string.dashboard_action_suspend)
                    },
                    icon = if (isSuspended) {
                        Icons.Rounded.PlayCircle
                    } else {
                        Icons.Rounded.PauseCircle
                    },
                    accentColor = if (isSuspended) StatusSuccess else StatusError,
                    enabled = !isBusy,
                    onClick = onToggleSuspend,
                    testTag = "dashboard_toggle_status_${subscriber.subscriberKey}"
                )

                DashboardCardActionChip(
                    label = if (unreadChatCount > 0) "Live Chat ($unreadChatCount)" else "Live Chat",
                    icon = Icons.AutoMirrored.Rounded.Chat,
                    accentColor = if (unreadChatCount > 0) StatusWarning else RocketCyan,
                    enabled = true,
                    onClick = onOpenChat,
                    testTag = "dashboard_chat_${subscriber.subscriberKey}"
                )

                val isSharing = screenSession?.status == "SHARING"
                val isRequested = screenSession?.status == "REQUESTED"
                DashboardCardActionChip(
                    label = when {
                        isSharing -> "View Live Screen"
                        isRequested -> "Screen Requested"
                        else -> "Screen Share"
                    },
                    icon = if (isSharing) Icons.Rounded.CastConnected else Icons.Rounded.ScreenShare,
                    accentColor = when {
                        isSharing -> StatusSuccess
                        isRequested -> StatusWarning
                        else -> RocketBlue
                    },
                    enabled = true,
                    onClick = onScreenShareAction,
                    testTag = "dashboard_screen_share_${subscriber.subscriberKey}"
                )

                DashboardCardActionChip(
                    label = "Open Panel",
                    icon = Icons.Rounded.Language,
                    accentColor = RocketCyan,
                    enabled = true,
                    onClick = onOpenPanelPage,
                    testTag = "dashboard_open_panel_${subscriber.subscriberKey}"
                )

                if (subscriber.phoneNumber.isNotBlank()) {
                    DashboardCardActionChip(
                        label = stringResource(R.string.dashboard_action_call),
                        icon = Icons.Rounded.Phone,
                        accentColor = RocketCyan,
                        enabled = true,
                        onClick = onCallSubscriber,
                        testTag = "dashboard_call_${subscriber.subscriberKey}"
                    )
                }

                DashboardCardActionChip(
                    label = stringResource(R.string.dashboard_action_share),
                    icon = Icons.Rounded.Share,
                    accentColor = RocketBlue,
                    enabled = true,
                    onClick = onShareSubscriber,
                    testTag = "dashboard_share_${subscriber.subscriberKey}"
                )

                DashboardCardActionChip(
                    label = stringResource(R.string.dashboard_action_edit),
                    icon = Icons.Rounded.Edit,
                    accentColor = PureWhite,
                    enabled = !isBusy,
                    onClick = onEditSubscriber,
                    testTag = "dashboard_edit_${subscriber.subscriberKey}"
                )

                if (subscriber.linkedUserId.isNotBlank()) {
                    DashboardCardActionChip(
                        label = stringResource(R.string.dashboard_action_reset_link),
                        icon = Icons.Rounded.LinkOff,
                        accentColor = StatusWarning,
                        enabled = !isBusy,
                        onClick = onUnlinkCustomer,
                        testTag = "dashboard_reset_link_${subscriber.subscriberKey}"
                    )
                }
            }
        }
    }
}

@Composable
private fun DashboardCardActionChip(
    label: String,
    icon: ImageVector,
    accentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        color = accentColor.copy(alpha = 0.14f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = PureWhite,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditDashboardSubscriberDialog(
    existing: SyncedSubscriber?,
    defaultPassword: String,
    isBusy: Boolean,
    onSave: (
        subscriberId: String,
        pppoePassword: String,
        customerName: String,
        phoneNumber: String,
        packageName: String,
        monthlyFeeText: String,
        dueAmountText: String,
        billingCycle: String,
        connectionStatus: ConnectionStatus
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val isEditMode = existing != null
    var subscriberId by remember(existing) { mutableStateOf(existing?.subscriberId.orEmpty()) }
    var pppoePassword by remember(existing) { mutableStateOf(defaultPassword) }
    var passwordVisible by remember { mutableStateOf(false) }
    var customerName by remember(existing) { mutableStateOf(existing?.customerName.orEmpty()) }
    var phoneNumber by remember(existing) { mutableStateOf(existing?.phoneNumber.orEmpty()) }
    var packageName by remember(existing) {
        mutableStateOf(existing?.packageName?.ifBlank { "Rocket Fiber 50 Mbps" } ?: "Rocket Fiber 50 Mbps")
    }
    var monthlyFeeText by remember(existing) {
        mutableStateOf(existing?.monthlyFeeBdt?.toString() ?: "1000")
    }
    var dueAmountText by remember(existing) {
        mutableStateOf(existing?.dueAmountBdt?.toString() ?: "0")
    }
    var billingCycle by remember(existing) {
        mutableStateOf(existing?.billingCycle?.ifBlank { "Monthly • Due 10th" } ?: "Monthly • Due 10th")
    }
    var connectionStatus by remember(existing) {
        mutableStateOf(ConnectionStatus.fromRaw(existing?.connectionStatus))
    }

    val focusManager = LocalFocusManager.current
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = RocketCyan,
        unfocusedBorderColor = RocketNavyElevated,
        focusedLabelColor = RocketCyan,
        unfocusedLabelColor = LightTextSecondary,
        focusedTextColor = PureWhite,
        unfocusedTextColor = PureWhite,
        cursorColor = RocketCyan
    )

    AlertDialog(
        onDismissRequest = {
            if (!isBusy) {
                focusManager.clearFocus(force = true)
                onDismiss()
            }
        },
        containerColor = RocketNavySurface,
        titleContentColor = PureWhite,
        textContentColor = PureWhite,
        title = {
            Text(
                text = if (isEditMode) {
                    stringResource(R.string.dashboard_dialog_edit_title)
                } else {
                    stringResource(R.string.dashboard_dialog_add_title)
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            ProvideSafeTextToolbar {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    OutlinedTextField(
                        value = subscriberId,
                        onValueChange = { if (!isEditMode) subscriberId = it },
                        readOnly = isEditMode,
                        label = { Text(stringResource(R.string.label_id_ip_pppoe)) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_id_input")
                    )

                    OutlinedTextField(
                        value = pppoePassword,
                        onValueChange = { pppoePassword = it },
                        label = { Text("Portal Password (Default $defaultPassword) *") },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(
                                onClick = { passwordVisible = !passwordVisible },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = stringResource(
                                        if (passwordVisible) R.string.cd_hide_password else R.string.cd_show_password
                                    ),
                                    tint = RocketCyan
                                )
                            }
                        },
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_password_input")
                    )

                    FilterChip(
                        selected = pppoePassword == defaultPassword,
                        onClick = { pppoePassword = defaultPassword },
                        label = { Text("Use Default Password ($defaultPassword)") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = RocketBlue,
                            selectedLabelColor = PureWhite,
                            containerColor = RocketNavyElevated,
                            labelColor = RocketCyan
                        )
                    )

                    OutlinedTextField(
                        value = customerName,
                        onValueChange = { customerName = it },
                        label = { Text("Customer Name *") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_name_input")
                    )

                    OutlinedTextField(
                        value = phoneNumber,
                        onValueChange = { phoneNumber = it },
                        label = { Text("Phone Number") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_phone_input")
                    )

                    OutlinedTextField(
                        value = packageName,
                        onValueChange = { packageName = it },
                        label = { Text("Package Name *") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_package_input")
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = monthlyFeeText,
                            onValueChange = { monthlyFeeText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Monthly (৳)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = fieldColors,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dashboard_dialog_fee_input")
                        )
                        OutlinedTextField(
                            value = dueAmountText,
                            onValueChange = { dueAmountText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Due (৳)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = fieldColors,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("dashboard_dialog_due_input")
                        )
                    }

                    OutlinedTextField(
                        value = billingCycle,
                        onValueChange = { billingCycle = it },
                        label = { Text("Billing Cycle / Expiry") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_dialog_cycle_input")
                    )

                    Text(
                        text = "Connection Status",
                        style = MaterialTheme.typography.labelMedium,
                        color = RocketCyan
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val isMarkedExpired = PppoeDashboardViewModel.isSubscriberExpired(
                            (existing ?: SyncedSubscriber()).copy(
                                connectionStatus = connectionStatus.name,
                                billingCycle = billingCycle
                            )
                        )

                        ConnectionStatus.entries.forEach { item ->
                            val chipSelected = connectionStatus == item && !(item == ConnectionStatus.SUSPENDED && isMarkedExpired)
                            FilterChip(
                                selected = chipSelected,
                                onClick = {
                                    connectionStatus = item
                                    if (item != ConnectionStatus.SUSPENDED && isMarkedExpired) {
                                        billingCycle = "Monthly • Due 10th"
                                    } else if (item == ConnectionStatus.SUSPENDED && billingCycle.equals("Expired", ignoreCase = true)) {
                                        billingCycle = "Monthly • Due 10th"
                                    }
                                },
                                label = { Text(item.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = RocketBlue,
                                    selectedLabelColor = PureWhite,
                                    containerColor = RocketNavyElevated,
                                    labelColor = LightTextSecondary
                                )
                            )
                        }
                        FilterChip(
                            selected = isMarkedExpired,
                            onClick = {
                                connectionStatus = ConnectionStatus.SUSPENDED
                                if (!isMarkedExpired) {
                                    billingCycle = if (billingCycle.isBlank() || billingCycle == "Monthly • Due 10th") {
                                        "Expired"
                                    } else {
                                        "$billingCycle • Expired".take(40)
                                    }
                                }
                            },
                            label = { Text(stringResource(R.string.dashboard_status_expired)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = StatusWarning,
                                selectedLabelColor = PureWhite,
                                containerColor = RocketNavyElevated,
                                labelColor = LightTextSecondary
                            ),
                            modifier = Modifier.testTag("dashboard_dialog_status_expired")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onSave(
                        subscriberId,
                        pppoePassword,
                        customerName,
                        phoneNumber,
                        packageName,
                        monthlyFeeText,
                        dueAmountText,
                        billingCycle,
                        connectionStatus
                    )
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RocketBlue,
                    contentColor = PureWhite
                ),
                modifier = Modifier.testTag("dashboard_dialog_save_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = PureWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text(stringResource(R.string.dashboard_dialog_save))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onDismiss()
                },
                enabled = !isBusy
            ) {
                Text(stringResource(R.string.js_dialog_cancel), color = RocketCyan)
            }
        }
    )
}

@Composable
private fun DashboardEmptyState(
    onOpenCloudPanel: () -> Unit,
    onOpenAdminSync: () -> Unit
) {
    Surface(
        color = RocketNavySurface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, RocketNavyElevated, RoundedCornerShape(18.dp))
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Surface(
                color = RocketBlue.copy(alpha = 0.2f),
                shape = CircleShape,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Router,
                        contentDescription = null,
                        tint = RocketCyan,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Text(
                text = stringResource(R.string.dashboard_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.dashboard_empty_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = LightTextSecondary,
                textAlign = TextAlign.Center
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onOpenCloudPanel,
                    colors = ButtonDefaults.buttonColors(containerColor = RocketBlue, contentColor = PureWhite),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dashboard_empty_open_panel_button")
                ) {
                    Icon(imageVector = Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.nav_cloud_panel), maxLines = 1)
                }
                OutlinedButton(
                    onClick = onOpenAdminSync,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dashboard_empty_admin_sync_button")
                ) {
                    Icon(imageVector = Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.dashboard_admin_sync_short), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun DashboardNoSearchMatchState(
    query: String,
    selectedFilter: PppoeAccountFilter,
    onClearFilters: () -> Unit
) {
    Surface(
        color = RocketNavySurface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, RocketNavyElevated, RoundedCornerShape(18.dp))
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.SearchOff,
                contentDescription = null,
                tint = StatusWarning,
                modifier = Modifier.size(38.dp)
            )
            Text(
                text = stringResource(R.string.dashboard_no_match_title),
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (query.isNotBlank()) {
                    stringResource(R.string.dashboard_no_match_query_subtitle, query)
                } else {
                    stringResource(R.string.dashboard_no_match_filter_subtitle, selectedFilter.label)
                },
                style = MaterialTheme.typography.bodySmall,
                color = LightTextSecondary,
                textAlign = TextAlign.Center
            )
            OutlinedButton(
                onClick = onClearFilters,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                modifier = Modifier.height(48.dp)
            ) {
                Text(stringResource(R.string.dashboard_clear_filters))
            }
        }
    }
}

private fun dialPhone(context: Context, phone: String, onShowMessage: (String) -> Unit) {
    val cleaned = phone.trim()
    if (cleaned.isBlank()) return
    runCatching {
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$cleaned"))
        context.startActivity(intent)
    }.onFailure {
        onShowMessage(context.getString(R.string.external_app_unavailable))
    }
}

private fun shareSubscriberInfo(
    context: Context,
    subscriber: SyncedSubscriber,
    defaultPassword: String,
    usesDefaultPass: Boolean,
    onShowMessage: (String) -> Unit
) {
    val statusLabel = ConnectionStatus.fromRaw(subscriber.connectionStatus).label
    val passLine = if (usesDefaultPass) {
        "Portal Password: $defaultPassword"
    } else {
        "Portal Password: Custom password set"
    }
    val summary = buildString {
        appendLine("Rocket ISP Billing & Portal Summary")
        appendLine("Customer: ${subscriber.customerName.ifBlank { subscriber.subscriberId }}")
        appendLine("ID/IP (PPPoE): ${subscriber.subscriberId}")
        appendLine(passLine)
        appendLine("Package: ${subscriber.packageName}")
        appendLine("Monthly Fee: ৳${subscriber.monthlyFeeBdt}")
        appendLine("Current Due: ৳${subscriber.dueAmountBdt}")
        append("Status: $statusLabel")
    }
    runCatching {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Rocket ISP Account - ${subscriber.subscriberId}")
            putExtra(Intent.EXTRA_TEXT, summary)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Share PPPoE Account"))
    }.onFailure {
        onShowMessage(context.getString(R.string.external_app_unavailable))
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
