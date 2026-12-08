package com.example

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.credentials.CredentialManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import com.example.admin.PanelRefreshOutcome
import com.example.admin.ui.AdminSyncDialog
import com.example.admin.ui.AdminSyncTab
import com.example.admin.ui.PppoeDashboardScreen
import com.example.browser.BrowserWebViewHolder
import com.example.browser.IspBrowserScreen
import com.example.cloudconnect.CloudConnectRepository
import com.example.customer.AdminSyncRepository
import com.example.customer.AutoSyncSnapshot
import com.example.customer.CustomerAuthHelper
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.FirestoreCacheManager
import com.example.customer.MainPanelDomBridge
import com.example.customer.MonitoringBackgroundSyncService
import com.example.customer.PppoeClientListSyncService
import com.example.customer.PppoeEndpointSyncResult
import com.example.customer.authStateFlow
import com.example.network.AndroidConnectivityObserver
import com.example.ui.CloudPanelSyncStatus
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.WebCommand
import com.example.ui.components.ErrorScreen
import com.example.ui.components.ExitConfirmationDialog
import com.example.ui.components.JsBridgeDialog
import com.example.ui.components.MainStatusDashboard
import com.example.ui.components.OfflineScreen
import com.example.ui.components.PopupWebViewDialog
import com.example.ui.components.ProvideSafeTextToolbar
import com.example.ui.components.SplashOverlay
import com.example.ui.components.TopStatusBar
import com.example.ui.theme.RocketIspTheme
import com.example.ui.theme.RoyalBlue
import com.example.updater.AppReleaseInfo
import com.example.updater.AppUpdateConstants
import com.example.updater.GitHubReleaseUpdater
import com.example.updater.InAppUpdateDialog
import com.example.updater.InAppUpdateManager
import kotlinx.coroutines.async
import com.example.webview.DownloadHelper
import com.example.webview.HeadlessPanelExtractor
import com.example.webview.RocketWebViewContainer
import com.example.webview.UrlPolicy
import com.example.webview.WebViewHolder
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {

    private val webViewHolder = WebViewHolder(initialUrl = UrlPolicy.BASE_URL)
    private val browserWebViewHolder = BrowserWebViewHolder()
    private var pendingFilePathCallback: ValueCallback<Array<Uri>>? = null
    private var downloadReceiver: BroadcastReceiver? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingFilePathCallback
        pendingFilePathCallback = null
        if (callback == null) return@registerForActivityResult

        val uris = extractSelectedUris(result.resultCode, result.data)
        callback.onReceiveValue(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF0A1C32.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF0A1C32.toInt())
        )

        setContent {
            val viewModel: MainViewModel = viewModel(
                factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        val appCtx = applicationContext
                        return MainViewModel(
                            connectivityObserver = AndroidConnectivityObserver(appCtx),
                            localBridgeStoreProvider = { CustomerLocalBridgeStore.getInstance(appCtx) },
                            adminSyncRepositoryProvider = { AdminSyncRepository(appCtx) },
                            clientListSyncServiceProvider = { PppoeClientListSyncService(context = appCtx) }
                        ) as T
                    }
                }
            )

            DisposableEffect(Unit) {
                downloadReceiver = DownloadHelper.registerDownloadReceiver(this@MainActivity) { downloadId ->
                    val completed = DownloadHelper.queryCompletedDownload(this@MainActivity, downloadId)
                    if (completed != null) {
                        viewModel.emitSnackbar(
                            message = getString(R.string.download_complete, completed.fileName),
                            actionLabel = getString(R.string.download_action_open),
                            fileUriString = completed.uri.toString(),
                            mimeType = completed.mimeType
                        )
                    } else {
                        viewModel.emitSnackbar(getString(R.string.download_failed))
                    }
                }
                onDispose {
                    downloadReceiver?.let { receiver ->
                        runCatching { unregisterReceiver(receiver) }
                    }
                    downloadReceiver = null
                }
            }

            RocketIspTheme {
                ProvideSafeTextToolbar {
                    RocketIspApp(
                        viewModel = viewModel,
                        webViewHolder = webViewHolder,
                        browserWebViewHolder = browserWebViewHolder,
                        onLaunchFileChooser = { callback, params ->
                            launchFilePicker(callback, params)
                        },
                        onOpenDownloadedFile = { uriString, mimeType ->
                            openFileSafely(uriString, mimeType, viewModel)
                        },
                        onExitApp = { finish() }
                    )
                }
            }
        }
    }

    private fun launchFilePicker(
        filePathCallback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams?
    ): Boolean {
        pendingFilePathCallback?.onReceiveValue(null)
        pendingFilePathCallback = filePathCallback

        val baseIntent = runCatching { params?.createIntent() }.getOrNull()
            ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }

        return try {
            fileChooserLauncher.launch(Intent.createChooser(baseIntent, getString(R.string.app_name)))
            true
        } catch (_: ActivityNotFoundException) {
            pendingFilePathCallback?.onReceiveValue(null)
            pendingFilePathCallback = null
            false
        }
    }

    private fun extractSelectedUris(resultCode: Int, data: Intent?): Array<Uri>? {
        if (resultCode != Activity.RESULT_OK || data == null) return null

        val clipData = data.clipData
        if (clipData != null && clipData.itemCount > 0) {
            return Array(clipData.itemCount) { index -> clipData.getItemAt(index).uri }
        }

        val parsed = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
        if (parsed != null && parsed.isNotEmpty()) {
            return parsed
        }

        return data.data?.let { arrayOf(it) }
    }

    private fun openFileSafely(uriString: String, mimeType: String, viewModel: MainViewModel) {
        val intent = DownloadHelper.openFileIntent(this, Uri.parse(uriString), mimeType)
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            viewModel.emitSnackbar(getString(R.string.external_app_unavailable))
        } catch (_: SecurityException) {
            viewModel.emitSnackbar(getString(R.string.external_app_unavailable))
        }
    }

    override fun onDestroy() {
        pendingFilePathCallback?.onReceiveValue(null)
        pendingFilePathCallback = null
        if (isFinishing) {
            webViewHolder.destroy()
            browserWebViewHolder.destroy()
        }
        super.onDestroy()
    }
}

enum class PortalTab {
    CLOUD_PANEL,
    PPPOE_DASHBOARD,
    BROWSER
}

@Composable
private fun RocketIspApp(
    viewModel: MainViewModel,
    webViewHolder: WebViewHolder,
    browserWebViewHolder: BrowserWebViewHolder,
    onLaunchFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams?) -> Boolean,
    onOpenDownloadedFile: (uriString: String, mimeType: String) -> Unit,
    onExitApp: () -> Unit
) {
    val uiState: MainUiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val appContext = LocalContext.current.applicationContext
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(appContext) { CredentialManager.create(appContext) }
    val firestore = remember(appContext) { FirestoreCacheManager.getFirestore(appContext) }
    val cloudConnectRepo = remember(appContext, firestore) { CloudConnectRepository(appContext, firestore) }
    val adminSyncRepo = remember(appContext) { AdminSyncRepository(appContext) }
    val currentCloudUser by remember { Firebase.auth.authStateFlow() }
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)
    val isCurrentDeviceRevoked by remember(currentCloudUser?.uid) {
        val uid = currentCloudUser?.uid
        if (uid.isNullOrBlank()) flowOf(false)
        else cloudConnectRepo.observeCurrentDeviceRevoked(uid)
    }.collectAsStateWithLifecycle(initialValue = false)

    LaunchedEffect(currentCloudUser?.uid) {
        val user = currentCloudUser ?: return@LaunchedEffect
        if (adminSyncRepo.verifyAdminStatus(user)) {
            cloudConnectRepo.bootstrapAccountAndRegisterDevice(user)
        }
    }

    LaunchedEffect(isCurrentDeviceRevoked) {
        if (isCurrentDeviceRevoked && Firebase.auth.currentUser != null) {
            CustomerAuthHelper.signOut(credentialManager, scope) {
                viewModel.emitSnackbar("This device was remotely revoked from Rocket Cloud Connect.")
            }
        }
    }
    val latestManagerRelease by remember(currentCloudUser?.uid) {
        if (currentCloudUser != null) {
            InAppUpdateManager.observeAppRelease(firestore, AppUpdateConstants.APP_ID_MANAGER)
        } else {
            flowOf(null)
        }
    }.collectAsStateWithLifecycle(initialValue = null)
    var dismissedUpdateVersion by rememberSaveable { mutableStateOf(0) }
    var forceShowUpdateDialog by remember { mutableStateOf(false) }
    var manuallyFetchedRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var githubManagerRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var centralManagerRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    val effectiveGitHubRepo = remember(latestManagerRelease, centralManagerRelease, manuallyFetchedRelease) {
        GitHubReleaseUpdater.resolveEffectiveGitHubRepo(
            context = appContext,
            builtInRepo = BuildConfig.GITHUB_RELEASES_REPO,
            centralManagerRelease,
            latestManagerRelease,
            manuallyFetchedRelease
        )
    }

    LaunchedEffect(BuildConfig.CLOUD_CONNECT_BASE_URL) {
        InAppUpdateManager.fetchFromCentralUpdateServer(
            baseUrl = BuildConfig.CLOUD_CONNECT_BASE_URL,
            appId = AppUpdateConstants.APP_ID_MANAGER
        ).onSuccess { fetched ->
            centralManagerRelease = fetched
        }
    }

    LaunchedEffect(effectiveGitHubRepo) {
        val repo = effectiveGitHubRepo ?: return@LaunchedEffect
        GitHubReleaseUpdater.fetchLatestReleaseForApp(
            repo = repo,
            appId = AppUpdateConstants.APP_ID_MANAGER,
            currentVersionCode = BuildConfig.VERSION_CODE,
            currentVersionName = BuildConfig.VERSION_NAME
        ).onSuccess { fetched ->
            if (fetched != null) {
                githubManagerRelease = fetched
            }
        }
    }

    val effectiveManagerRelease = GitHubReleaseUpdater.pickBestRelease(
        centralManagerRelease,
        GitHubReleaseUpdater.pickBestRelease(
            githubManagerRelease,
            GitHubReleaseUpdater.pickBestRelease(latestManagerRelease, manuallyFetchedRelease)
        )
    )
    var activePortal by rememberSaveable { mutableStateOf(PortalTab.CLOUD_PANEL) }
    var showAdminSyncDialog by remember { mutableStateOf(false) }
    var adminSyncInitialTab by remember { mutableStateOf(AdminSyncTab.SYNC) }
    var isWebViewReadyToMount by remember { mutableStateOf(false) }

    LaunchedEffect(activePortal, showAdminSyncDialog) {
        focusManager.clearFocus(force = true)
    }

    LaunchedEffect(Unit) {
        CustomerAuthHelper.attemptAutoSignIn(
            context = appContext,
            credentialManager = credentialManager,
            scope = scope,
            onAuthSuccess = {},
            onUnauthenticated = {}
        )
        withFrameNanos { }
        withContext(Dispatchers.IO) {
            runCatching { WebSettings.getDefaultUserAgent(appContext) }
        }
        delay(100L)
        isWebViewReadyToMount = true
    }

    var askedPostNotifications by rememberSaveable { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        MonitoringBackgroundSyncService.start(appContext)
    }

    LaunchedEffect(uiState.autoSyncedCount, uiState.isAdminCloudConnected) {
        if (uiState.autoSyncedCount > 0 || uiState.isAdminCloudConnected) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !askedPostNotifications
            ) {
                askedPostNotifications = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                MonitoringBackgroundSyncService.start(appContext)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    webViewHolder.onResume()
                    browserWebViewHolder.onResume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    webViewHolder.onPause()
                    browserWebViewHolder.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.commands.collect { command ->
            when (command) {
                WebCommand.Reload -> webViewHolder.reloadOrLoadHome()
                WebCommand.LoadHome -> webViewHolder.loadHome()
                WebCommand.GoBack -> webViewHolder.goBack()
                is WebCommand.SetDesktopMode -> webViewHolder.setDesktopMode(command.enabled)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { event ->
            val result = snackbarHostState.showSnackbar(
                message = event.message,
                actionLabel = event.actionLabel,
                duration = if (event.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed && event.fileUriString != null) {
                onOpenDownloadedFile(
                    event.fileUriString,
                    event.mimeType ?: "application/octet-stream"
                )
            }
        }
    }

    BackHandler {
        when {
            showAdminSyncDialog -> showAdminSyncDialog = false
            uiState.popupWebView != null -> viewModel.closePopupWebView()
            uiState.jsDialog != null -> viewModel.dismissJsDialog(confirmed = false)
            uiState.showExitDialog -> viewModel.dismissExitConfirmation()
            activePortal == PortalTab.BROWSER -> {
                if (browserWebViewHolder.canGoBack()) {
                    browserWebViewHolder.goBack()
                } else {
                    activePortal = PortalTab.CLOUD_PANEL
                }
            }
            activePortal == PortalTab.PPPOE_DASHBOARD -> {
                activePortal = PortalTab.CLOUD_PANEL
            }
            uiState.isOnline && uiState.errorState == null && webViewHolder.canGoBack() -> {
                webViewHolder.goBack()
            }
            else -> viewModel.requestExitConfirmation()
        }
    }

    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background)
    ) {
        Scaffold(
            containerColor = colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState)
            },
            bottomBar = {
                NavigationBar(
                    containerColor = colorScheme.surface,
                    contentColor = colorScheme.onSurface,
                    windowInsets = NavigationBarDefaults.windowInsets
                ) {
                    NavigationBarItem(
                        selected = activePortal == PortalTab.CLOUD_PANEL,
                        onClick = { activePortal = PortalTab.CLOUD_PANEL },
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = stringResource(R.string.nav_cloud_panel)
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.nav_cloud_panel),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colorScheme.primary,
                            selectedTextColor = colorScheme.primary,
                            indicatorColor = colorScheme.primaryContainer,
                            unselectedIconColor = colorScheme.onSurfaceVariant,
                            unselectedTextColor = colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier.testTag("nav_cloud_panel")
                    )
                    NavigationBarItem(
                        selected = activePortal == PortalTab.PPPOE_DASHBOARD,
                        onClick = { activePortal = PortalTab.PPPOE_DASHBOARD },
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Dashboard,
                                contentDescription = stringResource(R.string.nav_pppoe_dashboard)
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.nav_pppoe_dashboard),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colorScheme.primary,
                            selectedTextColor = colorScheme.primary,
                            indicatorColor = colorScheme.primaryContainer,
                            unselectedIconColor = colorScheme.onSurfaceVariant,
                            unselectedTextColor = colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier.testTag("nav_pppoe_dashboard")
                    )
                    NavigationBarItem(
                        selected = activePortal == PortalTab.BROWSER,
                        onClick = { activePortal = PortalTab.BROWSER },
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Explore,
                                contentDescription = stringResource(R.string.nav_browser)
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.nav_browser),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colorScheme.primary,
                            selectedTextColor = colorScheme.primary,
                            indicatorColor = colorScheme.primaryContainer,
                            unselectedIconColor = colorScheme.onSurfaceVariant,
                            unselectedTextColor = colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier.testTag("nav_browser")
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding()
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (activePortal == PortalTab.CLOUD_PANEL) {
                        TopStatusBar(
                            isOnline = uiState.isOnline,
                            isLoading = uiState.isLoading,
                            loadingProgress = uiState.loadingProgress,
                            isDesktopMode = uiState.isDesktopMode,
                            autoSyncedCount = uiState.autoSyncedCount,
                            pendingTxnCount = uiState.pendingTxnCount + uiState.unreadChatCount + uiState.activeScreenShareCount,
                            onToggleDesktopMode = viewModel::toggleDesktopMode,
                            onAdminSyncClick = {
                                adminSyncInitialTab = if (uiState.pendingTxnCount + uiState.unreadChatCount + uiState.activeScreenShareCount > 0) {
                                    AdminSyncTab.INBOX
                                } else {
                                    AdminSyncTab.SYNC
                                }
                                showAdminSyncDialog = true
                            },
                            onRefresh = viewModel::triggerRefresh,
                            onHome = viewModel::loadHome
                        )

                        MainStatusDashboard(
                            isOnline = uiState.isOnline,
                            networkTransportLabel = uiState.networkTransportLabel,
                            cloudSyncStatus = uiState.cloudSyncStatus,
                            autoSyncedCount = uiState.autoSyncedCount,
                            pendingTxnCount = uiState.pendingTxnCount,
                            lastSyncedAtMillis = uiState.lastSyncedAtMillis,
                            isWebLoading = uiState.isLoading,
                            onCheckNetwork = viewModel::retryConnection,
                            onCloudStatusClick = {
                                when {
                                    !uiState.isOnline -> viewModel.retryConnection()
                                    uiState.cloudSyncStatus == CloudPanelSyncStatus.ADMIN_AUTH_REQUIRED ||
                                        uiState.pendingTxnCount > 0 ||
                                        uiState.autoSyncedCount == 0 -> {
                                        adminSyncInitialTab = if (uiState.pendingTxnCount > 0) {
                                            AdminSyncTab.INBOX
                                        } else {
                                            AdminSyncTab.SYNC
                                        }
                                        showAdminSyncDialog = true
                                    }
                                    else -> viewModel.syncLocalCapturedToCloudNow()
                                }
                            }
                        )
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        if (isWebViewReadyToMount) {
                            RocketWebViewContainer(
                                webViewHolder = webViewHolder,
                                isRefreshing = uiState.isRefreshing,
                                isRefreshEnabled = uiState.isOnline && uiState.errorState == null && !uiState.isSplashVisible,
                                isDesktopMode = uiState.isDesktopMode,
                                isVisible = activePortal == PortalTab.CLOUD_PANEL,
                                onSwipeRefresh = viewModel::onSwipeRefreshTriggered,
                                onPageStarted = viewModel::onPageStarted,
                                onProgressChanged = viewModel::onProgressChanged,
                                onPageFinished = viewModel::onPageFinished,
                                onTitleChanged = viewModel::onTitleChanged,
                                onMainFrameError = viewModel::onMainFrameError,
                                onShowJsDialog = viewModel::showJsDialog,
                                onOpenFileChooser = onLaunchFileChooser,
                                onCreatePopupWindow = viewModel::openPopupWebView,
                                onClosePopupWindow = viewModel::closePopupWebView,
                                onDownloadStarted = { fileName ->
                                    viewModel.emitSnackbar("Downloading $fileName…")
                                },
                                onBlobSaved = { info ->
                                    viewModel.emitSnackbar(
                                        message = "Downloaded ${info.fileName}",
                                        actionLabel = "Open",
                                        fileUriString = info.uri.toString(),
                                        mimeType = info.mimeType
                                    )
                                },
                                onDownloadFailed = {
                                    viewModel.emitSnackbar("Download failed. Please try again.")
                                },
                                onExternalIntentError = { msg ->
                                    viewModel.emitSnackbar(msg)
                                },
                                onAutoSyncPayload = viewModel::onMainPanelAutoSyncPayload,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(colorScheme.background)
                            )
                        }

                        if (activePortal == PortalTab.CLOUD_PANEL) {
                            if (!uiState.isOnline) {
                                OfflineScreen(
                                    onRetry = viewModel::retryConnection,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else if (uiState.errorState != null) {
                                ErrorScreen(
                                    errorState = uiState.errorState!!,
                                    onReload = viewModel::triggerRefresh,
                                    onReturnHome = viewModel::loadHome,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }

                if (activePortal == PortalTab.PPPOE_DASHBOARD) {
                    val buildClientListWebViewFallback: () -> (suspend () -> AutoSyncSnapshot?) = {
                        suspend {
                            val currentUrl = withContext(Dispatchers.Main) {
                                webViewHolder.webView?.url.orEmpty()
                            }
                            val currentHost = runCatching {
                                Uri.parse(currentUrl).host.orEmpty()
                            }.getOrDefault("")
                            val isPanelReady = currentUrl.isNotBlank() &&
                                UrlPolicy.isTrustedHost(currentHost) &&
                                !UrlPolicy.isLoginPageUrl(currentUrl)
                            val monUrl = uiState.lastActiveMonitoringUrl.ifBlank { UrlPolicy.ACTIVE_MONITORING_URL }
                            if (!isPanelReady) {
                                HeadlessPanelExtractor.extractSnapshot(
                                    context = appContext,
                                    targetUrl = UrlPolicy.CLIENT_LIST_URL,
                                    preferredClientListUrl = UrlPolicy.CLIENT_LIST_URL,
                                    preferredMonitoringUrl = monUrl
                                )
                            } else {
                                val waiter = viewModel.beginWebViewFallbackWaiter()
                                val jsTriggered = withContext(Dispatchers.Main) {
                                    val wv = webViewHolder.webView
                                    if (wv == null) {
                                        false
                                    } else {
                                        webViewHolder.evaluateJs(
                                            MainPanelDomBridge.buildAutoSyncSnapshotJs(
                                                includeSameOriginDiscovery = true,
                                                forceRefetchCurrentUrl = true,
                                                preferredClientListUrl = UrlPolicy.CLIENT_LIST_URL,
                                                preferredMonitoringUrl = monUrl
                                            )
                                        ) { evalResult ->
                                            if (evalResult == "\"login_page\"" || evalResult == "\"error\"" || evalResult == "null") {
                                                viewModel.cancelWebViewFallbackWaiter()
                                            }
                                        }
                                        true
                                    }
                                }
                                if (!jsTriggered) {
                                    viewModel.cancelWebViewFallbackWaiter()
                                    HeadlessPanelExtractor.extractSnapshot(
                                        context = appContext,
                                        targetUrl = UrlPolicy.CLIENT_LIST_URL,
                                        preferredClientListUrl = UrlPolicy.CLIENT_LIST_URL,
                                        preferredMonitoringUrl = monUrl
                                    )
                                } else {
                                    val quickSnap = withTimeoutOrNull(9500L) {
                                        waiter.await()
                                    } ?: run {
                                        viewModel.cancelWebViewFallbackWaiter()
                                        null
                                    }
                                    if (quickSnap != null && quickSnap.subscribers.isNotEmpty()) {
                                        quickSnap
                                    } else {
                                        HeadlessPanelExtractor.extractSnapshot(
                                            context = appContext,
                                            targetUrl = UrlPolicy.CLIENT_LIST_URL,
                                            preferredClientListUrl = UrlPolicy.CLIENT_LIST_URL,
                                            preferredMonitoringUrl = monUrl
                                        ) ?: quickSnap
                                    }
                                }
                            }
                        }
                    }
                    val buildMonitoringWebViewFallback: () -> (suspend () -> List<com.example.customer.ActiveMonitoringEntry>) = {
                        suspend {
                            val monUrl = uiState.lastActiveMonitoringUrl.ifBlank { UrlPolicy.ACTIVE_MONITORING_URL }
                            HeadlessPanelExtractor.extractMonitoringEntries(
                                context = appContext,
                                monitoringUrl = monUrl
                            )
                        }
                    }

                    PppoeDashboardScreen(
                        pendingTxnCount = uiState.pendingTxnCount,
                        unreadChatCount = uiState.unreadChatCount,
                        activeScreenShareCount = uiState.activeScreenShareCount,
                        lastClientListUrl = uiState.lastClientListUrl,
                        lastActiveMonitoringUrl = uiState.lastActiveMonitoringUrl,
                        needsPanelLogin = uiState.needsPanelLogin,
                        onOpenCloudPanel = { activePortal = PortalTab.CLOUD_PANEL },
                        onOpenCloudPanelUrl = { targetUrl ->
                            activePortal = PortalTab.CLOUD_PANEL
                            if (!targetUrl.isNullOrBlank()) {
                                webViewHolder.loadUrl(targetUrl)
                            }
                        },
                        onOpenAdminSync = {
                            adminSyncInitialTab = AdminSyncTab.SYNC
                            showAdminSyncDialog = true
                        },
                        onOpenPaymentInbox = {
                            adminSyncInitialTab = AdminSyncTab.INBOX
                            showAdminSyncDialog = true
                        },
                        onOpenNotices = {
                            adminSyncInitialTab = AdminSyncTab.NOTICES
                            showAdminSyncDialog = true
                        },
                        hasAppUpdateAvailable = (effectiveManagerRelease?.versionCode ?: 0) > BuildConfig.VERSION_CODE &&
                            !effectiveManagerRelease?.releaseStatus.equals("DISABLED", ignoreCase = true),
                        onCheckAppUpdate = {
                            val current = Firebase.auth.currentUser
                            val repoNow = GitHubReleaseUpdater.resolveEffectiveGitHubRepo(
                                context = appContext,
                                builtInRepo = BuildConfig.GITHUB_RELEASES_REPO,
                                centralManagerRelease,
                                latestManagerRelease,
                                manuallyFetchedRelease
                            )
                            if (current == null && repoNow.isNullOrBlank() && BuildConfig.CLOUD_CONNECT_BASE_URL.isBlank()) {
                                adminSyncInitialTab = AdminSyncTab.UPDATES
                                showAdminSyncDialog = true
                            } else {
                                scope.launch {
                                    val centralDeferred = async {
                                        InAppUpdateManager.fetchFromCentralUpdateServer(
                                            baseUrl = BuildConfig.CLOUD_CONNECT_BASE_URL,
                                            appId = AppUpdateConstants.APP_ID_MANAGER
                                        )
                                    }
                                    val fsDeferred = if (current != null) {
                                        async {
                                            InAppUpdateManager.fetchLatestReleaseOnce(
                                                db = firestore,
                                                appId = AppUpdateConstants.APP_ID_MANAGER
                                            )
                                        }
                                    } else null
                                    val centralResult = centralDeferred.await()
                                    val centralFetched = centralResult.getOrNull()
                                    if (centralFetched != null) {
                                        centralManagerRelease = centralFetched
                                    }
                                    val fsResult = fsDeferred?.await()
                                    val fsFetched = fsResult?.getOrNull()
                                    val refreshedRepo = GitHubReleaseUpdater.resolveEffectiveGitHubRepo(
                                        context = appContext,
                                        builtInRepo = BuildConfig.GITHUB_RELEASES_REPO,
                                        centralFetched,
                                        fsFetched,
                                        latestManagerRelease,
                                        manuallyFetchedRelease
                                    )
                                    val ghResult = if (!refreshedRepo.isNullOrBlank()) {
                                        GitHubReleaseUpdater.fetchLatestReleaseForApp(
                                            repo = refreshedRepo,
                                            appId = AppUpdateConstants.APP_ID_MANAGER,
                                            currentVersionCode = BuildConfig.VERSION_CODE,
                                            currentVersionName = BuildConfig.VERSION_NAME
                                        )
                                    } else null
                                    val ghFetched = ghResult?.getOrNull()
                                    if (ghFetched != null) {
                                        githubManagerRelease = ghFetched
                                    }
                                    val resolved = GitHubReleaseUpdater.pickBestRelease(
                                        centralFetched ?: centralManagerRelease,
                                        GitHubReleaseUpdater.pickBestRelease(
                                            ghFetched ?: githubManagerRelease,
                                            fsFetched ?: latestManagerRelease
                                        )
                                    )
                                    if (resolved != null && resolved.versionCode > BuildConfig.VERSION_CODE &&
                                        !resolved.releaseStatus.equals("DISABLED", ignoreCase = true)
                                    ) {
                                        manuallyFetchedRelease = resolved
                                        forceShowUpdateDialog = true
                                    } else {
                                        val ghErr = ghResult?.exceptionOrNull()?.message
                                        val fsErr = fsResult?.exceptionOrNull()?.message
                                        val message = when {
                                            !ghErr.isNullOrBlank() && fsFetched == null && centralFetched == null && latestManagerRelease == null -> ghErr
                                            !fsErr.isNullOrBlank() && ghResult == null && centralFetched == null -> fsErr
                                            else -> appContext.getString(R.string.updater_up_to_date, BuildConfig.VERSION_NAME)
                                        }
                                        viewModel.emitSnackbar(message)
                                    }
                                }
                            }
                        },
                        onShowMessage = { msg -> viewModel.emitSnackbar(msg) },
                        onSyncLatestFromPanel = {
                            if (!uiState.isOnline) {
                                PanelRefreshOutcome(
                                    panelSyncedCount = 0,
                                    note = appContext.getString(R.string.dashboard_refresh_offline)
                                )
                            } else {
                                val syncResult = viewModel.synchronizeClientListEndpoint(
                                    webViewFallbackFetcher = buildClientListWebViewFallback(),
                                    monitoringWebViewFallback = buildMonitoringWebViewFallback()
                                )
                                when {
                                    syncResult.success -> PanelRefreshOutcome(
                                        panelSyncedCount = syncResult.syncedCount,
                                        alreadySyncedAuthoritatively = true
                                    )
                                    syncResult.needsPanelLogin -> PanelRefreshOutcome(
                                        panelSyncedCount = 0,
                                        note = appContext.getString(R.string.dashboard_refresh_open_panel_hint)
                                    )
                                    else -> PanelRefreshOutcome(
                                        panelSyncedCount = 0,
                                        note = syncResult.errorMessage
                                            ?: appContext.getString(R.string.dashboard_refresh_open_panel_hint)
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                if (activePortal == PortalTab.BROWSER) {
                    IspBrowserScreen(
                        browserHolder = browserWebViewHolder,
                        onShowMessage = { msg -> viewModel.emitSnackbar(msg) },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        SplashOverlay(visible = uiState.isSplashVisible)

        uiState.popupWebView?.let { popup ->
            PopupWebViewDialog(
                popupWebView = popup,
                onClose = viewModel::closePopupWebView
            )
        }

        uiState.jsDialog?.let { dialogState ->
            JsBridgeDialog(
                dialogState = dialogState,
                onDismiss = viewModel::dismissJsDialog
            )
        }

        if (showAdminSyncDialog) {
            AdminSyncDialog(
                initialTab = adminSyncInitialTab,
                onCaptureFromMainPanel = { onCaptured ->
                    webViewHolder.evaluateJs(MainPanelDomBridge.EXTRACT_SUBSCRIBERS_JS) { result ->
                        onCaptured(result)
                    }
                },
                onFreshResyncFromPanel = {
                    if (!uiState.isOnline) {
                        PppoeEndpointSyncResult(
                            success = false,
                            errorMessage = appContext.getString(R.string.dashboard_refresh_offline)
                        )
                    } else {
                        val monUrl = uiState.lastActiveMonitoringUrl.ifBlank { UrlPolicy.ACTIVE_MONITORING_URL }
                        viewModel.synchronizeClientListEndpoint(
                            webViewFallbackFetcher = suspend {
                                val currentUrl = withContext(Dispatchers.Main) {
                                    webViewHolder.webView?.url.orEmpty()
                                }
                                val currentHost = runCatching {
                                    Uri.parse(currentUrl).host.orEmpty()
                                }.getOrDefault("")
                                val isPanelReady = currentUrl.isNotBlank() &&
                                    UrlPolicy.isTrustedHost(currentHost) &&
                                    !UrlPolicy.isLoginPageUrl(currentUrl)
                                if (!isPanelReady) {
                                    HeadlessPanelExtractor.extractSnapshot(
                                        context = appContext,
                                        targetUrl = UrlPolicy.CLIENT_LIST_URL,
                                        preferredClientListUrl = UrlPolicy.CLIENT_LIST_URL,
                                        preferredMonitoringUrl = monUrl
                                    )
                                } else {
                                    val waiter = viewModel.beginWebViewFallbackWaiter()
                                    val jsTriggered = withContext(Dispatchers.Main) {
                                        val wv = webViewHolder.webView
                                        if (wv == null) {
                                            false
                                        } else {
                                            webViewHolder.evaluateJs(
                                                MainPanelDomBridge.buildAutoSyncSnapshotJs(
                                                    includeSameOriginDiscovery = true,
                                                    forceRefetchCurrentUrl = true,
                                                    preferredClientListUrl = UrlPolicy.CLIENT_LIST_URL,
                                                    preferredMonitoringUrl = monUrl
                                                )
                                            ) { evalResult ->
                                                if (evalResult == "\"login_page\"" || evalResult == "\"error\"" || evalResult == "null") {
                                                    viewModel.cancelWebViewFallbackWaiter()
                                                }
                                            }
                                            true
                                        }
                                    }
                                    if (!jsTriggered) {
                                        viewModel.cancelWebViewFallbackWaiter()
                                        HeadlessPanelExtractor.extractSnapshot(
                                            context = appContext,
                                            targetUrl = UrlPolicy.CLIENT_LIST_URL,
                                            preferredClientListUrl = UrlPolicy.CLIENT_LIST_URL,
                                            preferredMonitoringUrl = monUrl
                                        )
                                    } else {
                                        val quickSnap = withTimeoutOrNull(9500L) {
                                            waiter.await()
                                        } ?: run {
                                            viewModel.cancelWebViewFallbackWaiter()
                                            null
                                        }
                                        if (quickSnap != null && quickSnap.subscribers.isNotEmpty()) {
                                            quickSnap
                                        } else {
                                            HeadlessPanelExtractor.extractSnapshot(
                                                context = appContext,
                                                targetUrl = UrlPolicy.CLIENT_LIST_URL,
                                                preferredClientListUrl = UrlPolicy.CLIENT_LIST_URL,
                                                preferredMonitoringUrl = monUrl
                                            ) ?: quickSnap
                                        }
                                    }
                                }
                            },
                            monitoringWebViewFallback = suspend {
                                HeadlessPanelExtractor.extractMonitoringEntries(
                                    context = appContext,
                                    monitoringUrl = monUrl
                                )
                            }
                        )
                    }
                },
                onShowMessage = { msg -> viewModel.emitSnackbar(msg) },
                onDismiss = { showAdminSyncDialog = false }
            )
        }

        if (uiState.showExitDialog) {
            ExitConfirmationDialog(
                onConfirmExit = {
                    viewModel.dismissExitConfirmation()
                    onExitApp()
                },
                onDismiss = viewModel::dismissExitConfirmation
            )
        }

        val pendingManagerUpdate = effectiveManagerRelease
        if (!uiState.isSplashVisible &&
            pendingManagerUpdate != null &&
            (
                InAppUpdateManager.shouldPromptUpdate(
                    release = pendingManagerUpdate,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    dismissedVersionCode = dismissedUpdateVersion
                ) || (forceShowUpdateDialog && pendingManagerUpdate.versionCode > BuildConfig.VERSION_CODE)
            )
        ) {
            InAppUpdateDialog(
                release = pendingManagerUpdate,
                currentVersionName = BuildConfig.VERSION_NAME,
                currentVersionCode = BuildConfig.VERSION_CODE,
                firestore = firestore,
                onShowMessage = { msg -> viewModel.emitSnackbar(msg) },
                onDismissLater = {
                    dismissedUpdateVersion = pendingManagerUpdate.versionCode
                    forceShowUpdateDialog = false
                }
            )
        }
    }
}


