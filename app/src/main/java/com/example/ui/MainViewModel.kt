package com.example.ui

import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.customer.AdminSyncRepository
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.MainPanelDomBridge
import com.example.customer.PaymentStatus
import com.example.customer.authStateFlow
import com.example.network.ConnectivityObserver
import com.example.webview.UrlPolicy
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class WebErrorState(
    val errorCode: Int,
    val description: String,
    val failingUrl: String,
    val isSslError: Boolean = false
)

sealed interface JsDialogState {
    val message: String

    data class Alert(
        override val message: String,
        val result: JsResult
    ) : JsDialogState

    data class Confirm(
        override val message: String,
        val result: JsResult
    ) : JsDialogState

    data class Prompt(
        override val message: String,
        val defaultValue: String,
        val result: JsPromptResult
    ) : JsDialogState
}

sealed interface WebCommand {
    data object Reload : WebCommand
    data object LoadHome : WebCommand
    data object GoBack : WebCommand
    data class SetDesktopMode(val enabled: Boolean) : WebCommand
}

data class SnackbarNotification(
    val id: Long = System.currentTimeMillis(),
    val message: String,
    val actionLabel: String? = null,
    val fileUriString: String? = null,
    val mimeType: String? = null
)

data class MainUiState(
    val isOnline: Boolean = true,
    val isSplashVisible: Boolean = true,
    val isLoading: Boolean = true,
    val loadingProgress: Int = 0,
    val isRefreshing: Boolean = false,
    val currentUrl: String = UrlPolicy.BASE_URL,
    val pageTitle: String = "Rocket ISP Manager",
    val canGoBack: Boolean = false,
    val errorState: WebErrorState? = null,
    val jsDialog: JsDialogState? = null,
    val showExitDialog: Boolean = false,
    val popupWebView: WebView? = null,
    val isDesktopMode: Boolean = false,
    val autoSyncedCount: Int = 0,
    val pendingTxnCount: Int = 0
)

class MainViewModel(
    private val connectivityObserver: ConnectivityObserver,
    private val localBridgeStoreProvider: (() -> CustomerLocalBridgeStore)? = null,
    private val adminSyncRepositoryProvider: (() -> AdminSyncRepository)? = null
) : ViewModel() {

    private val localBridgeStore: CustomerLocalBridgeStore? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        localBridgeStoreProvider?.invoke()
    }

    private val adminSyncRepository: AdminSyncRepository? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        adminSyncRepositoryProvider?.invoke()
    }

    private val _uiState = MutableStateFlow(
        MainUiState(isOnline = connectivityObserver.isOnline.value)
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _commands = MutableSharedFlow<WebCommand>(extraBufferCapacity = 8)
    val commands: SharedFlow<WebCommand> = _commands.asSharedFlow()

    private val _snackbarEvents = MutableSharedFlow<SnackbarNotification>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<SnackbarNotification> = _snackbarEvents.asSharedFlow()

    private val _autoSyncCompletedEvents = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val autoSyncCompletedEvents: SharedFlow<Int> = _autoSyncCompletedEvents.asSharedFlow()

    private val autoSyncMutex = Mutex()
    private var wasOffline = !connectivityObserver.isOnline.value
    private var minSplashElapsed = false
    private var initialPageSettled = false

    init {
        observeConnectivity()
        observeSyncedSubscriberCount()
        observePendingTxnRequests()
        startSplashTimers()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observePendingTxnRequests() {
        if (adminSyncRepositoryProvider == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val repo = adminSyncRepository ?: return@launch
            var previousPendingCount: Int? = null
            Firebase.auth.authStateFlow()
                .flatMapLatest { user ->
                    if (user != null && repo.verifyAdminStatus(user)) {
                        repo.observeAllCustomerPayments()
                            .catch { emit(emptyList()) }
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collect { payments ->
                    val pending = payments.count { PaymentStatus.fromRaw(it.status) == PaymentStatus.SUBMITTED }
                    _uiState.update { it.copy(pendingTxnCount = pending) }
                    val prev = previousPendingCount
                    if (prev != null && pending > prev) {
                        emitSnackbar("New customer TxnID payment verification request ($pending pending)")
                    }
                    previousPendingCount = pending
                }
        }
    }

    private fun observeSyncedSubscriberCount() {
        if (localBridgeStoreProvider == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val store = localBridgeStore ?: return@launch
            val defaultPassword = MainPanelDomBridge.defaultPppoePortalPassword()
            if (store.getLocalSubscribersSnapshot().any { it.claimToken.isBlank() }) {
                val repo = adminSyncRepository
                if (repo != null) {
                    repo.applyPortalPasswordToUnclaimed(defaultPassword)
                } else {
                    store.applyPortalPasswordToUnclaimed(defaultPassword)
                }
            }
            store.observeLocalSubscribers().collect { list ->
                _uiState.update { it.copy(autoSyncedCount = list.size) }
            }
        }
    }

    fun onMainPanelAutoSyncPayload(rawJson: String) {
        if (localBridgeStoreProvider == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val store = localBridgeStore ?: return@launch
            val snapshot = MainPanelDomBridge.parseAutoSyncSnapshotJson(rawJson) ?: run {
                _autoSyncCompletedEvents.tryEmit(0)
                return@launch
            }
            val hasUsefulData = snapshot.subscribers.isNotEmpty() ||
                snapshot.bkashNumber.isNotBlank() ||
                snapshot.nagadNumber.isNotBlank() ||
                snapshot.rocketNumber.isNotBlank()
            if (!hasUsefulData) {
                _autoSyncCompletedEvents.tryEmit(0)
                return@launch
            }

            val defaultPassword = MainPanelDomBridge.defaultPppoePortalPassword()
            val result = autoSyncMutex.withLock {
                val applied = store.applyAutoSyncSnapshot(
                    snapshot = snapshot,
                    fallbackPortalPassword = defaultPassword
                )
                adminSyncRepository?.syncAutoCapturedSnapshotToCloud(
                    snapshot = snapshot,
                    fallbackPortalPassword = defaultPassword
                )
                applied
            }
            _autoSyncCompletedEvents.tryEmit(result.totalSubscribersSynced)

            if (result.newSubscribersAdded > 0 || result.walletsUpdated) {
                val msg = buildString {
                    append("Auto-synced ")
                    if (result.totalSubscribersSynced > 0) {
                        append("${result.totalSubscribersSynced} customer(s)")
                    }
                    if (result.walletsUpdated) {
                        if (result.totalSubscribersSynced > 0) append(" & ")
                        append("MFS wallet numbers")
                    }
                    append(" to Customer Portal.")
                }
                emitSnackbar(msg)
            }
        }
    }

    private fun observeConnectivity() {
        viewModelScope.launch {
            connectivityObserver.isOnline.collect { online ->
                _uiState.update { it.copy(isOnline = online) }
                if (!online) {
                    wasOffline = true
                    _uiState.update { it.copy(isRefreshing = false) }
                } else if (wasOffline) {
                    wasOffline = false
                    _uiState.update { it.copy(errorState = null) }
                    _commands.tryEmit(WebCommand.Reload)
                }
            }
        }
    }

    private fun startSplashTimers() {
        viewModelScope.launch {
            delay(1050L)
            minSplashElapsed = true
            maybeDismissSplash()
        }
        viewModelScope.launch {
            delay(4200L)
            initialPageSettled = true
            minSplashElapsed = true
            maybeDismissSplash()
        }
    }

    private fun maybeDismissSplash() {
        if (minSplashElapsed && (initialPageSettled || !_uiState.value.isOnline || _uiState.value.errorState != null)) {
            _uiState.update { it.copy(isSplashVisible = false) }
        }
    }

    fun onPageStarted(url: String?, canGoBack: Boolean) {
        _uiState.update {
            it.copy(
                isLoading = true,
                currentUrl = url ?: it.currentUrl,
                canGoBack = canGoBack,
                errorState = null
            )
        }
    }

    fun onProgressChanged(progress: Int) {
        _uiState.update {
            it.copy(
                loadingProgress = progress.coerceIn(0, 100),
                isLoading = progress < 100
            )
        }
        if (progress >= 95) {
            initialPageSettled = true
            maybeDismissSplash()
        }
    }

    fun onPageFinished(url: String?, title: String?, canGoBack: Boolean) {
        initialPageSettled = true
        _uiState.update {
            it.copy(
                isLoading = false,
                isRefreshing = false,
                loadingProgress = 100,
                currentUrl = url ?: it.currentUrl,
                pageTitle = title?.takeIf { t -> t.isNotBlank() && !t.startsWith("http") } ?: it.pageTitle,
                canGoBack = canGoBack
            )
        }
        maybeDismissSplash()
    }

    fun onTitleChanged(title: String?) {
        if (!title.isNullOrBlank() && !title.startsWith("http")) {
            _uiState.update { it.copy(pageTitle = title) }
        }
    }

    fun onMainFrameError(errorCode: Int, description: String, failingUrl: String, isSslError: Boolean = false) {
        initialPageSettled = true
        _uiState.update {
            it.copy(
                isLoading = false,
                isRefreshing = false,
                errorState = WebErrorState(
                    errorCode = errorCode,
                    description = description,
                    failingUrl = failingUrl,
                    isSslError = isSslError
                )
            )
        }
        maybeDismissSplash()
    }

    fun triggerRefresh() {
        val online = connectivityObserver.checkNow()
        if (!online) {
            _uiState.update { it.copy(isOnline = false, isRefreshing = false) }
            return
        }
        _uiState.update { it.copy(isRefreshing = true, errorState = null) }
        _commands.tryEmit(WebCommand.Reload)
    }

    fun onSwipeRefreshTriggered() {
        triggerRefresh()
    }

    fun loadHome() {
        val online = connectivityObserver.checkNow()
        if (!online) {
            _uiState.update { it.copy(isOnline = false, isRefreshing = false) }
            return
        }
        _uiState.update { it.copy(errorState = null, isLoading = true) }
        _commands.tryEmit(WebCommand.LoadHome)
    }

    fun toggleDesktopMode() {
        val nextMode = !_uiState.value.isDesktopMode
        _uiState.update {
            it.copy(
                isDesktopMode = nextMode,
                errorState = null,
                isLoading = true
            )
        }
        _commands.tryEmit(WebCommand.SetDesktopMode(nextMode))
        emitSnackbar(if (nextMode) "Desktop View enabled" else "Mobile View enabled")
    }

    fun retryConnection() {
        val online = connectivityObserver.checkNow()
        _uiState.update { it.copy(isOnline = online) }
        if (online) {
            wasOffline = false
            _uiState.update { it.copy(errorState = null, isLoading = true) }
            _commands.tryEmit(WebCommand.Reload)
        } else {
            emitSnackbar("Still offline. Check Wi-Fi or mobile data.")
        }
    }

    fun showJsDialog(dialog: JsDialogState) {
        _uiState.value.jsDialog?.let { existing ->
            when (existing) {
                is JsDialogState.Alert -> existing.result.cancel()
                is JsDialogState.Confirm -> existing.result.cancel()
                is JsDialogState.Prompt -> existing.result.cancel()
            }
        }
        _uiState.update { it.copy(jsDialog = dialog) }
    }

    fun dismissJsDialog(confirmed: Boolean, promptInput: String = "") {
        val current = _uiState.value.jsDialog ?: return
        when (current) {
            is JsDialogState.Alert -> if (confirmed) current.result.confirm() else current.result.cancel()
            is JsDialogState.Confirm -> if (confirmed) current.result.confirm() else current.result.cancel()
            is JsDialogState.Prompt -> if (confirmed) current.result.confirm(promptInput) else current.result.cancel()
        }
        _uiState.update { it.copy(jsDialog = null) }
    }

    fun openPopupWebView(webView: WebView) {
        _uiState.value.popupWebView?.destroy()
        _uiState.update { it.copy(popupWebView = webView) }
    }

    fun closePopupWebView() {
        _uiState.value.popupWebView?.let { popup ->
            runCatching {
                popup.stopLoading()
                popup.destroy()
            }
        }
        _uiState.update { it.copy(popupWebView = null) }
    }

    fun requestExitConfirmation() {
        _uiState.update { it.copy(showExitDialog = true) }
    }

    fun dismissExitConfirmation() {
        _uiState.update { it.copy(showExitDialog = false) }
    }

    fun emitSnackbar(
        message: String,
        actionLabel: String? = null,
        fileUriString: String? = null,
        mimeType: String? = null
    ) {
        _snackbarEvents.tryEmit(
            SnackbarNotification(
                message = message,
                actionLabel = actionLabel,
                fileUriString = fileUriString,
                mimeType = mimeType
            )
        )
    }

    override fun onCleared() {
        super.onCleared()
        closePopupWebView()
        connectivityObserver.unregister()
    }
}
