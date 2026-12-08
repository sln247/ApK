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
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.rocketisp.customer.data.CustomerAuthHelper
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.data.authStateFlow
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
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

class CustomerMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF071B55.toInt()),
            navigationBarStyle = SystemBarStyle.light(
                0xFFFFFFFF.toInt(),
                0xFF071B55.toInt()
            )
        )

        AppLanguagePrefs.getLanguage(applicationContext)

        setContent {
            val scope = rememberCoroutineScope()
            val snackbarHostState = remember { SnackbarHostState() }
            val credentialManager = remember { CredentialManager.create(this) }
            val firestore = remember(applicationContext) {
                FirebaseFirestore.getInstance(
                    applicationContext.getString(R.string.firestore_database_id)
                )
            }
            val appLanguage by AppLanguagePrefs.languageFlow.collectAsStateWithLifecycle()
            val currentUser by remember { Firebase.auth.authStateFlow() }
                .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)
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
            var isAutoSigningIn by remember { mutableStateOf(Firebase.auth.currentUser == null) }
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
                if (isDeviceRevoked && Firebase.auth.currentUser != null) {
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

            val runManualUpdateCheck: () -> Unit = {
                scope.launch {
                    val centralDeferred = async {
                        InAppUpdateManager.fetchFromCentralUpdateServer(
                            baseUrl = BuildConfig.CLOUD_CONNECT_BASE_URL,
                            appId = AppUpdateConstants.APP_ID_CARE
                        )
                    }
                    val fsDeferred = if (currentUser != null) {
                        async {
                            InAppUpdateManager.fetchLatestReleaseOnce(
                                db = firestore,
                                appId = AppUpdateConstants.APP_ID_CARE
                            )
                        }
                    } else null
                    val centralResult = centralDeferred.await()
                    val centralFetched = centralResult.getOrNull()
                    if (centralFetched != null) {
                        centralCareRelease = centralFetched
                    }
                    val fsResult = fsDeferred?.await()
                    val fsFetched = fsResult?.getOrNull()
                    val repoNow = GitHubReleaseUpdater.resolveEffectiveGitHubRepo(
                        context = applicationContext,
                        builtInRepo = BuildConfig.GITHUB_RELEASES_REPO,
                        centralFetched,
                        fsFetched,
                        latestCareRelease,
                        manuallyFetchedRelease
                    )
                    val ghResult = if (!repoNow.isNullOrBlank()) {
                        GitHubReleaseUpdater.fetchLatestReleaseForApp(
                            repo = repoNow,
                            appId = AppUpdateConstants.APP_ID_CARE,
                            currentVersionCode = BuildConfig.VERSION_CODE,
                            currentVersionName = BuildConfig.VERSION_NAME
                        )
                    } else null
                    val ghFetched = ghResult?.getOrNull()
                    if (ghFetched != null) {
                        githubCareRelease = ghFetched
                    }
                    val resolved = GitHubReleaseUpdater.pickBestRelease(
                        centralFetched ?: centralCareRelease,
                        GitHubReleaseUpdater.pickBestRelease(
                            ghFetched ?: githubCareRelease,
                            fsFetched ?: latestCareRelease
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
                            repoNow.isNullOrBlank() && BuildConfig.CLOUD_CONNECT_BASE_URL.isBlank() && currentUser == null ->
                                getString(R.string.updater_sign_in_or_github_hint)
                            !ghErr.isNullOrBlank() && fsFetched == null && centralFetched == null && latestCareRelease == null ->
                                ghErr
                            !fsErr.isNullOrBlank() && ghResult == null && centralFetched == null ->
                                fsErr
                            else ->
                                getString(R.string.updater_up_to_date, BuildConfig.VERSION_NAME)
                        }
                        snackbarHostState.showSnackbar(
                            message = message,
                            duration = SnackbarDuration.Short
                        )
                    }
                }
            }

            val effectiveCareRelease = GitHubReleaseUpdater.pickBestRelease(
                centralCareRelease,
                GitHubReleaseUpdater.pickBestRelease(
                    githubCareRelease,
                    GitHubReleaseUpdater.pickBestRelease(latestCareRelease, manuallyFetchedRelease)
                )
            )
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

                            val pendingUpdate = effectiveCareRelease
                            if (pendingUpdate != null &&
                                (
                                    InAppUpdateManager.shouldPromptUpdate(
                                        release = pendingUpdate,
                                        currentVersionCode = BuildConfig.VERSION_CODE,
                                        dismissedVersionCode = dismissedUpdateVersion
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
