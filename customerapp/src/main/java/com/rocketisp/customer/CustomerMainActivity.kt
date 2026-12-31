package com.rocketisp.customer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rocketisp.customer.data.CustomerAuthHelper
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.ui.CustomerPortalScreen
import com.rocketisp.customer.ui.CustomerPppoeLoginScreen
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.theme.AppLanguage
import com.rocketisp.customer.ui.theme.AppLanguagePrefs
import com.rocketisp.customer.ui.theme.LightBackground
import com.rocketisp.customer.ui.theme.RocketCareTheme
import com.rocketisp.customer.updater.AppReleaseInfo
import com.rocketisp.customer.updater.AppUpdateConstants
import com.rocketisp.customer.updater.GitHubReleaseUpdater
import com.rocketisp.customer.updater.InAppUpdateDialog
import com.rocketisp.customer.updater.InAppUpdateManager
import com.rocketisp.customer.updater.VersionCheckDialog
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

class CustomerMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!isChangingConfigurations &&
            !intent.getBooleanExtra(CrashActivity.EXTRA_SKIP_CRASH_CHECK, false)
        ) {
            RocketCareCrashHandler.consumePendingCrashIntent(this)?.let { crashIntent ->
                if (runCatching { startActivity(crashIntent) }.isSuccess) {
                    finish()
                    return
                }
            }
        }

        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(0xFF071B55.toInt()),
                navigationBarStyle = SystemBarStyle.light(
                    0xFFFFFFFF.toInt(),
                    0xFF071B55.toInt()
                )
            )
        }

        AppLanguagePrefs.getLanguage(applicationContext)

        setContent {
            val scope = rememberCoroutineScope()
            val snackbarHostState = remember { SnackbarHostState() }
            val credentialManager = remember {
                runCatching { CredentialManager.create(this@CustomerMainActivity) }.getOrNull()
            }
            val firestore = remember(applicationContext) {
                FirebaseSafety.safeFirestoreOrNull(applicationContext)
            }
            val appLanguage by AppLanguagePrefs.languageFlow.collectAsStateWithLifecycle()
            val currentUser by remember { FirebaseSafety.safeAuthStateFlow(applicationContext) }
                .collectAsStateWithLifecycle(initialValue = FirebaseSafety.safeCurrentUser(applicationContext))
            val activeSession by remember {
                CustomerSessionPrefs.observeActiveSession(applicationContext)
            }.collectAsStateWithLifecycle(
                initialValue = CustomerSessionPrefs.getCurrentSession(applicationContext)
            )
            val latestCareRelease by remember(currentUser?.uid) {
                if (currentUser != null) {
                    InAppUpdateManager.observeAppRelease(firestore, AppUpdateConstants.APP_ID_CARE)
                } else {
                    flowOf(null)
                }
            }.collectAsStateWithLifecycle(initialValue = null)

            val repository = remember(applicationContext, firestore) {
                CustomerPortalRepository(db = firestore)
            }
            val currentDeviceId = remember(applicationContext) {
                repository.resolveCustomerDeviceId(applicationContext)
            }
            val isDeviceRevoked by remember(currentUser?.uid, currentDeviceId) {
                val uid = currentUser?.uid
                if (uid.isNullOrBlank()) flowOf(false)
                else repository.observeDeviceRevoked(uid, currentDeviceId)
            }.collectAsStateWithLifecycle(initialValue = false)
            val cloudPreferences by remember(currentUser?.uid) {
                val uid = currentUser?.uid
                if (uid.isNullOrBlank()) flowOf(null)
                else repository.observeCloudPreferences(uid)
            }.collectAsStateWithLifecycle(initialValue = null)

            var dismissedUpdateVersion by rememberSaveable { mutableStateOf(0) }
            var forceShowUpdateDialog by remember { mutableStateOf(false) }
            var manuallyFetchedRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
            var githubCareRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
            var centralCareRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
            var showVersionCheckScreen by remember { mutableStateOf(false) }
            var isAutoSigningIn by remember { mutableStateOf(FirebaseSafety.safeCurrentUser(applicationContext) == null) }
            var isRestoringCloudSession by remember(currentUser?.uid) { mutableStateOf(false) }

            val effectiveGitHubRepo = remember(latestCareRelease, centralCareRelease, manuallyFetchedRelease) {
                GitHubReleaseUpdater.resolveEffectiveGitHubRepo(
                    context = applicationContext,
                    builtInRepo = BuildConfig.GITHUB_RELEASES_REPO,
                    centralCareRelease,
                    latestCareRelease,
                    manuallyFetchedRelease
                )
            }

            LaunchedEffect(BuildConfig.CLOUD_CONNECT_BASE_URL) {
                InAppUpdateManager.fetchFromCentralUpdateServer(
                    baseUrl = BuildConfig.CLOUD_CONNECT_BASE_URL,
                    appId = AppUpdateConstants.APP_ID_CARE
                ).onSuccess { fetched ->
                    centralCareRelease = fetched
                }
            }

            LaunchedEffect(effectiveGitHubRepo) {
                val repo = effectiveGitHubRepo ?: return@LaunchedEffect
                GitHubReleaseUpdater.fetchLatestReleaseForApp(
                    repo = repo,
                    appId = AppUpdateConstants.APP_ID_CARE,
                    currentVersionCode = BuildConfig.VERSION_CODE,
                    currentVersionName = BuildConfig.VERSION_NAME
                ).onSuccess { fetched ->
                    if (fetched != null) {
                        githubCareRelease = fetched
                    }
                }
            }

            LaunchedEffect(Unit) {
                CustomerAuthHelper.attemptAutoSignIn(
                    context = this@CustomerMainActivity,
                    credentialManager = credentialManager,
                    scope = scope,
                    onAuthSuccess = { isAutoSigningIn = false },
                    onUnauthenticated = { isAutoSigningIn = false }
                )
            }

            // Persistent Google Cloud recovery across app reinstall or new devices + device registration
            LaunchedEffect(currentUser?.uid) {
                val user = currentUser ?: return@LaunchedEffect
                repository.ensureCustomerCloudAccountAndDevice(
                    context = applicationContext,
                    userId = user.uid,
                    email = user.email.orEmpty(),
                    displayName = user.displayName.orEmpty(),
                    appVersionName = BuildConfig.VERSION_NAME,
                    initialLanguageCode = if (appLanguage == AppLanguage.BENGALI) "BN" else "EN"
                )
                if (CustomerSessionPrefs.getCurrentSession(applicationContext) == null) {
                    isRestoringCloudSession = true
                    val restored = repository.restorePppoeSessionFromCloud(user.uid)
                    isRestoringCloudSession = false
                    if (restored != null) {
                        CustomerSessionPrefs.saveSession(
                            context = applicationContext,
                            subscriberKey = restored.subscriberKey,
                            subscriberId = restored.subscriberId
                        )
                    }
                }
            }

            // Enforce remote device revocation cleanly
            LaunchedEffect(isDeviceRevoked) {
                if (isDeviceRevoked && FirebaseSafety.safeCurrentUser(applicationContext) != null) {
                    CustomerSessionPrefs.clearSession(applicationContext)
                    CustomerAuthHelper.signOut(credentialManager, scope) {
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                message = getString(R.string.cloud_connect_device_revoked),
                                duration = SnackbarDuration.Long
                            )
                        }
                    }
                }
            }

            // Hydrate saved cloud language preference when signed in on a fresh device
            LaunchedEffect(cloudPreferences?.language) {
                val lang = cloudPreferences?.language ?: return@LaunchedEffect
                val target = if (lang.equals("BN", ignoreCase = true)) AppLanguage.BENGALI else AppLanguage.ENGLISH
                if (target != AppLanguagePrefs.getLanguage(applicationContext)) {
                    AppLanguagePrefs.setLanguage(applicationContext, target)
                }
            }

            val effectiveCareRelease = GitHubReleaseUpdater.pickBestRelease(
                centralCareRelease,
                GitHubReleaseUpdater.pickBestRelease(
                    githubCareRelease,
                    GitHubReleaseUpdater.pickBestRelease(latestCareRelease, manuallyFetchedRelease)
                )
            )
            val runManualUpdateCheck: () -> Unit = {
                showVersionCheckScreen = true
            }
            val hasUpdateAvailable = (effectiveCareRelease?.versionCode ?: 0) > BuildConfig.VERSION_CODE &&
                !effectiveCareRelease?.releaseStatus.equals("DISABLED", ignoreCase = true)

            RocketCareTheme(
                darkTheme = false,
                appLanguage = appLanguage,
                onLanguageChange = { selected ->
                    AppLanguagePrefs.setLanguage(applicationContext, selected)
                    val uid = currentUser?.uid
                    if (!uid.isNullOrBlank()) {
                        scope.launch {
                            repository.saveCloudLanguagePreference(
                                userId = uid,
                                languageCode = if (selected == AppLanguage.BENGALI) "BN" else "EN"
                            )
                        }
                    }
                }
            ) {
                ProvideSafeTextToolbar {
                    Scaffold(
                        containerColor = LightBackground,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        snackbarHost = {
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.imePadding()
                            )
                        }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            val activeUser = currentUser
                            val session = activeSession
                            if (activeUser == null || session == null) {
                                CustomerPppoeLoginScreen(
                                    currentCloudUser = activeUser,
                                    credentialManager = credentialManager,
                                    isAutoSigningIn = isAutoSigningIn || isRestoringCloudSession,
                                    onLoginSuccess = { subId ->
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                message = "Logged in as PPPoE: $subId",
                                                duration = SnackbarDuration.Short
                                            )
                                        }
                                    },
                                    hasAppUpdateAvailable = hasUpdateAvailable,
                                    onCheckAppUpdate = runManualUpdateCheck
                                )
                            } else {
                                key(activeUser.uid, session.subscriberKey) {
                                    CustomerPortalScreen(
                                        currentUserId = activeUser.uid,
                                        userDisplayName = session.subscriberId,
                                        userEmail = "PPPoE / ID: ${session.subscriberId}",
                                        fallbackSubscriberKey = session.subscriberKey,
                                        credentialManager = credentialManager,
                                        hasAppUpdateAvailable = hasUpdateAvailable,
                                        onCheckAppUpdate = runManualUpdateCheck,
                                        onShowMessage = { message ->
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    message = message,
                                                    duration = SnackbarDuration.Short
                                                )
                                            }
                                        }
                                    )
                                }
                            }

                            if (showVersionCheckScreen) {
                                VersionCheckDialog(
                                    firestore = firestore,
                                    builtInRepo = BuildConfig.GITHUB_RELEASES_REPO,
                                    centralBaseUrl = BuildConfig.CLOUD_CONNECT_BASE_URL,
                                    currentVersionCode = BuildConfig.VERSION_CODE,
                                    currentVersionName = BuildConfig.VERSION_NAME,
                                    initialKnownRelease = effectiveCareRelease,
                                    onPromptDownload = { rel ->
                                        showVersionCheckScreen = false
                                        manuallyFetchedRelease = rel
                                        forceShowUpdateDialog = true
                                    },
                                    onDismiss = { showVersionCheckScreen = false }
                                )
                            }

                            val pendingUpdate = effectiveCareRelease
                            if (pendingUpdate != null &&
                                (
                                    InAppUpdateManager.shouldPromptUpdate(
                                        release = pendingUpdate,
                                        currentVersionCode = BuildConfig.VERSION_CODE,
                                        dismissedVersionCode = dismissedUpdateVersion,
                                        expectedPackageName = applicationContext.packageName
                                    ) || (forceShowUpdateDialog && pendingUpdate.versionCode > BuildConfig.VERSION_CODE)
                                )
                            ) {
                                InAppUpdateDialog(
                                    release = pendingUpdate,
                                    currentVersionName = BuildConfig.VERSION_NAME,
                                    currentVersionCode = BuildConfig.VERSION_CODE,
                                    firestore = firestore,
                                    onShowMessage = { message ->
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                message = message,
                                                duration = SnackbarDuration.Short
                                            )
                                        }
                                    },
                                    onDismissLater = {
                                        dismissedUpdateVersion = pendingUpdate.versionCode
                                        forceShowUpdateDialog = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
