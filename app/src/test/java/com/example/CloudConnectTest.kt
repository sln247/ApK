package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.admin.executeClearAllOrSafeResync
import com.example.admin.ui.AdminSyncDialog
import com.example.admin.ui.CloudConnectTab
import com.example.cloudconnect.CloudAccountProfile
import com.example.cloudconnect.CloudBackupRecord
import com.example.cloudconnect.CloudConnectRepository
import com.example.cloudconnect.CloudDeviceInfo
import com.example.cloudconnect.CloudSyncLogEntry
import com.example.cloudconnect.IspPanelConfig
import com.example.cloudconnect.PanelTestOutcome
import com.example.cloudconnect.PanelTestUiState
import com.example.cloudconnect.resolveCloudStatuses
import com.example.customer.AdminSyncRepository
import com.example.customer.CustomerAuthHelper
import com.example.customer.PppoeEndpointSyncResult
import com.example.ui.theme.RocketIspTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CloudConnectTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun initFirebase() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        if (FirebaseApp.getApps(ctx).isEmpty()) {
            FirebaseApp.initializeApp(ctx) ?: FirebaseApp.initializeApp(
                ctx,
                FirebaseOptions.Builder()
                    .setApplicationId("1:577070306230:android:697d9a51cf86cf0ecf2717")
                    .setApiKey("test-api-key")
                    .setProjectId("gen-lang-client-0311178457")
                    .build()
            )
        }
    }

    @Test
    fun resolveCurrentDeviceId_isStable32HexChars() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = CloudConnectRepository(ctx)
        val first = repo.resolveCurrentDeviceId()
        val second = repo.resolveCurrentDeviceId()
        assertEquals(first, second)
        assertEquals(32, first.length)
        assertTrue(first.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun cloudConnectTab_enforcesExplicitDeleteConfirmationPhrase() {
        var deleteInvoked = false
        var switchedPanelId = ""
        var revokedDeviceId = ""

        val account = CloudAccountProfile(
            userId = "admin_1",
            email = "admin@rocket.net",
            displayName = "Rocket Admin",
            role = "ADMIN",
            activePanelId = "pnl_1",
            syncStatus = "CONNECTED",
            lastSyncAtMs = 1_700_000_000_000L
        )
        val panels = listOf(
            IspPanelConfig(
                panelId = "pnl_1",
                userId = "admin_1",
                panelName = "Primary Panel",
                panelUrl = "https://rocketinternet.ispdigital.cloud",
                panelUsername = "admin",
                status = "ACTIVE",
                credentialStatus = "VAULT_ENCRYPTED",
                subscriberCount = 120,
                onlineCount = 95
            ),
            IspPanelConfig(
                panelId = "pnl_2",
                userId = "admin_1",
                panelName = "Backup Panel",
                panelUrl = "https://backup.example.com",
                panelUsername = "admin2",
                status = "ARCHIVED",
                subscriberCount = 80
            )
        )
        val devices = listOf(
            CloudDeviceInfo(
                deviceId = "dev_1",
                userId = "admin_1",
                appId = "rocket_isp_manager",
                deviceName = "Pixel 8 Pro",
                appVersionName = "1.2",
                authorized = true,
                revoked = false
            )
        )
        val backups = listOf(
            CloudBackupRecord(
                backupId = "bk_1",
                userId = "admin_1",
                panelId = "pnl_1",
                backupType = "MANUAL",
                summary = "MANUAL: 120 subscribers",
                createdAtMs = 1_700_000_000_000L
            )
        )
        val logs = listOf(
            CloudSyncLogEntry(
                logId = "log_1",
                eventType = "PANEL_SYNC",
                status = "SUCCESS",
                message = "Synced 120 subscribers",
                timestampMs = 1_700_000_000_000L
            )
        )

        composeRule.setContent {
            RocketIspTheme {
                CloudConnectTab(
                    account = account,
                    panels = panels,
                    devices = devices,
                    backups = backups,
                    syncLogs = logs,
                    currentDeviceId = "dev_1",
                    isBackendConfigured = true,
                    isBusy = false,
                    onTestPanel = { _, _, _, _ -> },
                    onConnectOrReplacePanel = { _, _, _, _, _, _ -> },
                    onSwitchPanel = { switchedPanelId = it },
                    onDisconnectPanel = {},
                    onTriggerServerSync = {},
                    onCreateBackup = {},
                    onRestoreBackup = { _, _ -> },
                    onRevokeDevice = { revokedDeviceId = it },
                    onDeleteCloudData = { deleteInvoked = true }
                )
            }
        }

        // Test panel switch and device revoke callbacks
        val listNode = composeRule.onNodeWithTag("cloud_connect_tab_list")
        listNode.performScrollToNode(hasTestTag("cloud_connect_switch_pnl_2"))
        composeRule.onNodeWithTag("cloud_connect_switch_pnl_2").performClick()
        assertEquals("pnl_2", switchedPanelId)

        listNode.performScrollToNode(hasTestTag("cloud_connect_revoke_dev_1"))
        composeRule.onNodeWithTag("cloud_connect_revoke_dev_1").performClick()
        assertEquals("dev_1", revokedDeviceId)

        // Delete button opens confirmation dialog requiring "DELETE"
        listNode.performScrollToNode(hasTestTag("cloud_connect_delete_data_button"))
        composeRule.onNodeWithTag("cloud_connect_delete_data_button").performClick()
        composeRule.onNodeWithTag("cloud_connect_delete_confirm_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("cloud_connect_delete_confirm_input").performTextInput("DELETE")
        composeRule.onNodeWithTag("cloud_connect_delete_confirm_button").assertIsEnabled()
        composeRule.onNodeWithTag("cloud_connect_delete_confirm_button").performClick()
        assertTrue(deleteInvoked)
    }

    @Test
    fun validateBackendBaseUrl_enforcesHttpsAndBlocksLocalhostOrPrivateIps() {
        assertTrue(CloudConnectRepository.validateBackendBaseUrl("").isFailure)
        assertTrue(CloudConnectRepository.validateBackendBaseUrl("http://example.com/api").isFailure)
        assertTrue(CloudConnectRepository.validateBackendBaseUrl("https://localhost:8080/api").isFailure)
        assertTrue(CloudConnectRepository.validateBackendBaseUrl("https://127.0.0.1/api").isFailure)
        assertTrue(CloudConnectRepository.validateBackendBaseUrl("https://192.168.1.50/api").isFailure)
        assertTrue(CloudConnectRepository.validateBackendBaseUrl("https://169.254.169.254/latest").isFailure)
        assertTrue(CloudConnectRepository.validateBackendBaseUrl("https://user:pass@example.com/api").isFailure)

        val valid = CloudConnectRepository.validateBackendBaseUrl(
            "https://asia-southeast1-gen-lang-client-0311178457.cloudfunctions.net/cloudConnectApi/health/"
        )
        assertTrue(valid.isSuccess)
        assertEquals(
            CloudConnectRepository.DEFAULT_FIREBASE_FUNCTIONS_URL,
            valid.getOrNull()
        )
    }

    @Test
    fun parseHealthResponse_validatesServiceAndVaultFlag() {
        val okJson = """
            {
              "ok": true,
              "service": "rocket-cloud-connect",
              "region": "asia-southeast1",
              "databaseId": "ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971",
              "vaultConfigured": true,
              "timestampMs": 1760000000000
            }
        """.trimIndent()
        val parsed = CloudConnectRepository.parseHealthResponse(
            CloudConnectRepository.DEFAULT_FIREBASE_FUNCTIONS_URL,
            okJson
        )
        assertTrue(parsed.isSuccess)
        val report = parsed.getOrThrow()
        assertTrue(report.ok)
        assertTrue(report.vaultConfigured)
        assertEquals("asia-southeast1", report.region)

        val wrongService = CloudConnectRepository.parseHealthResponse(
            CloudConnectRepository.DEFAULT_FIREBASE_FUNCTIONS_URL,
            """{"ok": true, "service": "other-app"}"""
        )
        assertTrue(wrongService.isFailure)

        val notOk = CloudConnectRepository.parseHealthResponse(
            CloudConnectRepository.DEFAULT_FIREBASE_FUNCTIONS_URL,
            """{"ok": false, "service": "rocket-cloud-connect"}"""
        )
        assertTrue(notOk.isFailure)
    }

    @Test
    fun defaultRenderUrl_isConfiguredInBuildConfigAndValid() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = CloudConnectRepository(ctx)
        repo.clearCustomBackendUrl()
        assertEquals(CloudConnectRepository.DEFAULT_RENDER_BACKEND_URL, BuildConfig.CLOUD_CONNECT_BASE_URL)
        assertTrue(repo.isBackendConfigured())
        assertEquals("https://rocket-isp-cloud-backend.onrender.com", repo.backendBaseUrl)
        assertEquals(
            "https://rocket-isp-cloud-backend.onrender.com",
            CloudConnectRepository.validateBackendBaseUrl("https://rocket-isp-cloud-backend.onrender.com/health").getOrNull()
        )
    }

    @Test
    fun cloudConnectTab_showsDisconnectedAndBackendActivationCardWhenUnconfigured() {
        var verifiedUrl = ""
        composeRule.setContent {
            RocketIspTheme {
                CloudConnectTab(
                    account = null,
                    panels = emptyList(),
                    devices = emptyList(),
                    backups = emptyList(),
                    syncLogs = emptyList(),
                    currentDeviceId = "dev_1",
                    isBackendConfigured = false,
                    isBusy = false,
                    onTestPanel = { _, _, _, _ -> },
                    onConnectOrReplacePanel = { _, _, _, _, _, _ -> },
                    onSwitchPanel = {},
                    onDisconnectPanel = {},
                    onTriggerServerSync = {},
                    onCreateBackup = {},
                    onRestoreBackup = { _, _ -> },
                    onRevokeDevice = {},
                    onDeleteCloudData = {},
                    backendBaseUrl = "",
                    onVerifyAndSaveBackendUrl = { verifiedUrl = it }
                )
            }
        }

        composeRule.onNodeWithText("DISCONNECTED").assertIsDisplayed()
        composeRule.onNodeWithTag("cloud_connect_backend_card").assertIsDisplayed()
        composeRule.onNodeWithTag("cloud_connect_prefill_url_chip")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("cloud_connect_verify_backend_button")
            .performScrollTo()
            .performClick()
        assertEquals(CloudConnectRepository.DEFAULT_FIREBASE_FUNCTIONS_URL, verifiedUrl)
    }

    @Test
    fun resolveCloudStatuses_decouplesConnectionFromSyncStatus() {
        val disconnected = resolveCloudStatuses(account = null, activePanel = null, isSyncing = false)
        assertEquals("DISCONNECTED", disconnected.connectionStatus)
        assertEquals("IDLE", disconnected.syncStatus)

        val connectedSyncFailed = resolveCloudStatuses(
            account = CloudAccountProfile(
                userId = "admin_1",
                activePanelId = "pnl_1",
                syncStatus = "ERROR",
                connectionStatus = "CONNECTED",
                lastSyncStatus = "FAILED",
                syncErrorMessage = "Gateway timeout"
            ),
            activePanel = IspPanelConfig(
                panelId = "pnl_1",
                status = "ACTIVE",
                credentialStatus = "VAULT_ENCRYPTED",
                lastSyncError = "Gateway timeout"
            ),
            isSyncing = false
        )
        assertEquals("CONNECTED", connectedSyncFailed.connectionStatus)
        assertEquals("FAILED", connectedSyncFailed.syncStatus)
        assertEquals("Gateway timeout", connectedSyncFailed.syncError)

        val authRequired = resolveCloudStatuses(
            account = CloudAccountProfile(
                userId = "admin_1",
                activePanelId = "pnl_1",
                syncStatus = "PANEL_AUTH_REQUIRED",
                connectionStatus = "AUTH_REQUIRED"
            ),
            activePanel = IspPanelConfig(
                panelId = "pnl_1",
                status = "AUTH_REQUIRED",
                credentialStatus = "AUTH_FAILED",
                lastSyncError = "ISP Panel rejected credentials"
            ),
            isSyncing = false
        )
        assertEquals("AUTH_REQUIRED", authRequired.connectionStatus)
        assertEquals("AUTH_REQUIRED", authRequired.syncStatus)
    }

    @Test
    fun parseStatusSnapshot_extractsActivePanelAndDecoupledStatuses() {
        val json = JSONObject(
            """
            {
              "ok": true,
              "userId": "admin_uid",
              "email": "admin@rocket.net",
              "role": "ADMIN",
              "adminAuthorized": true,
              "activePanelId": "pnl_1",
              "connectionStatus": "CONNECTED",
              "syncStatus": "CONNECTED",
              "lastSyncStatus": "FAILED",
              "syncErrorMessage": "Timeout reading table",
              "vaultConfigured": true,
              "panels": [
                {
                  "panelId": "pnl_1",
                  "userId": "admin_uid",
                  "panelName": "Rocket Main Panel",
                  "panelUrl": "https://rocketinternet.ispdigital.cloud",
                  "panelUsername": "reseller_admin",
                  "status": "ACTIVE",
                  "credentialStatus": "VAULT_ENCRYPTED",
                  "lastSyncError": "Timeout reading table",
                  "subscriberCount": 42,
                  "onlineCount": 30
                }
              ]
            }
            """.trimIndent()
        )
        val snapshot = CloudConnectRepository.parseStatusSnapshot(
            "https://rocket-isp-cloud-backend.onrender.com",
            json
        )
        assertEquals("CONNECTED", snapshot.account.connectionStatus)
        assertEquals("FAILED", snapshot.account.lastSyncStatus)
        assertEquals(1, snapshot.panels.size)
        assertEquals("ACTIVE", snapshot.panels.first().status)
    }

    @Test
    fun cloudConnectTab_updatesReactivelyFromDisconnectedToConnectedWithFailedSyncAndAuthRequired() {
        var accountState by mutableStateOf<CloudAccountProfile?>(null)
        var panelsState by mutableStateOf<List<IspPanelConfig>>(emptyList())

        composeRule.setContent {
            RocketIspTheme {
                CloudConnectTab(
                    account = accountState,
                    panels = panelsState,
                    devices = emptyList(),
                    backups = emptyList(),
                    syncLogs = emptyList(),
                    currentDeviceId = "dev_1",
                    isBackendConfigured = true,
                    isBusy = false,
                    onTestPanel = { _, _, _, _ -> },
                    onConnectOrReplacePanel = { _, _, _, _, _, _ -> },
                    onSwitchPanel = {},
                    onDisconnectPanel = {},
                    onTriggerServerSync = {},
                    onCreateBackup = {},
                    onRestoreBackup = { _, _ -> },
                    onRevokeDevice = {},
                    onDeleteCloudData = {},
                    backendBaseUrl = "https://rocket-isp-cloud-backend.onrender.com"
                )
            }
        }

        val listNode = composeRule.onNodeWithTag("cloud_connect_tab_list")

        // Initially DISCONNECTED and panel form is open
        composeRule.onNodeWithTag("cloud_connect_connection_status").assertTextContains("DISCONNECTED")
        listNode.performScrollToNode(hasTestTag("cloud_connect_panel_url_input"))
        composeRule.onNodeWithTag("cloud_connect_panel_url_input").assertIsDisplayed()

        // Dynamically connect with ACTIVE panel + FAILED initial sync -> must show CONNECTED + Sync: FAILED and auto-collapse form
        accountState = CloudAccountProfile(
            userId = "admin_1",
            email = "admin@rocket.net",
            activePanelId = "pnl_1",
            syncStatus = "CONNECTED",
            connectionStatus = "CONNECTED",
            lastSyncStatus = "FAILED",
            syncErrorMessage = "Panel HTML parse timeout"
        )
        panelsState = listOf(
            IspPanelConfig(
                panelId = "pnl_1",
                userId = "admin_1",
                panelName = "Rocket Main Panel",
                panelUrl = "https://rocketinternet.ispdigital.cloud",
                panelUsername = "reseller_admin",
                status = "ACTIVE",
                credentialStatus = "VAULT_ENCRYPTED",
                lastSyncError = "Panel HTML parse timeout",
                subscriberCount = 42,
                onlineCount = 30
            )
        )
        composeRule.waitForIdle()

        listNode.performScrollToNode(hasTestTag("cloud_connect_status_card"))
        composeRule.onNodeWithTag("cloud_connect_connection_status").assertTextContains("CONNECTED")
        composeRule.onNodeWithTag("cloud_connect_sync_status").assertTextContains("Sync: FAILED")
        composeRule.onNodeWithTag("cloud_connect_sync_error").assertTextContains("Panel HTML parse timeout", substring = true)
        composeRule.onNodeWithTag("cloud_connect_panel_url_input").assertDoesNotExist()

        // Dynamically transition to AUTH_REQUIRED -> must show AUTH_REQUIRED and reopen form
        accountState = accountState?.copy(
            syncStatus = "PANEL_AUTH_REQUIRED",
            connectionStatus = "AUTH_REQUIRED",
            lastSyncStatus = "AUTH_REQUIRED"
        )
        panelsState = listOf(
            panelsState.first().copy(
                status = "AUTH_REQUIRED",
                credentialStatus = "AUTH_FAILED",
                lastSyncError = "ISP Panel authentication required"
            )
        )
        composeRule.waitForIdle()

        listNode.performScrollToNode(hasTestTag("cloud_connect_status_card"))
        composeRule.onNodeWithTag("cloud_connect_connection_status").assertTextContains("AUTH_REQUIRED")
        composeRule.onNodeWithTag("cloud_connect_sync_status").assertTextContains("Sync: AUTH_REQUIRED")
        listNode.performScrollToNode(hasTestTag("cloud_connect_panel_url_input"))
        composeRule.onNodeWithTag("cloud_connect_panel_url_input").assertIsDisplayed()
    }

    @Test
    fun parsePanelTestResponse_mapsAllDiagnosticCategories() {
        val ok = CloudConnectRepository.parsePanelTestResponse(
            200,
            """{"ok":true,"authenticated":true,"code":"AUTH_SUCCESS","statusLabel":"Authentication Successful","clientCount":45,"onlineCount":32,"message":"Verified"}"""
        )
        assertTrue(ok.authenticated)
        assertEquals("AUTH_SUCCESS", ok.code)
        assertEquals("Authentication Successful", ok.statusLabel)
        assertEquals(45, ok.clientCount)
        assertEquals(32, ok.onlineCount)

        val cases = listOf(
            Triple(401, "INVALID_CREDENTIALS", "Invalid Credentials"),
            Triple(400, "LOGIN_FORM_MISMATCH", "Login Form Mismatch"),
            Triple(401, "CSRF_VALIDATION_FAILED", "CSRF Validation Failed"),
            Triple(401, "SESSION_COOKIE_FAILED", "Session/Cookie Failed"),
            Triple(502, "DASHBOARD_ACCESS_FAILED", "Dashboard Access Failed"),
            Triple(504, "CONNECTION_TIMEOUT", "Connection Timeout"),
            Triple(500, "BACKEND_API_ERROR", "Backend/API Error")
        )
        for ((status, code, label) in cases) {
            val outcome = CloudConnectRepository.parsePanelTestResponse(
                status,
                """{"ok":false,"authenticated":false,"code":"$code","failedStep":"STEP","error":"Failure $code"}"""
            )
            assertFalse(outcome.authenticated)
            assertEquals(code, outcome.code)
            assertEquals(label, outcome.statusLabel)
            assertEquals("STEP", outcome.failedStep)
            assertEquals("Failure $code", outcome.message)
        }
    }

    @Test
    fun cloudConnectTab_rendersLoadingAndPersistentTestResultsWhileKeepingStatusDisconnectedUntilConnect() {
        var testState by mutableStateOf<PanelTestUiState>(PanelTestUiState.Idle)
        var dismissed = false

        composeRule.setContent {
            RocketIspTheme {
                CloudConnectTab(
                    account = null,
                    panels = emptyList(),
                    devices = emptyList(),
                    backups = emptyList(),
                    syncLogs = emptyList(),
                    currentDeviceId = "dev_1",
                    isBackendConfigured = true,
                    isBusy = testState is PanelTestUiState.Testing,
                    onTestPanel = { _, _, _, _ -> },
                    onConnectOrReplacePanel = { _, _, _, _, _, _ -> },
                    onSwitchPanel = {},
                    onDisconnectPanel = {},
                    onTriggerServerSync = {},
                    onCreateBackup = {},
                    onRestoreBackup = { _, _ -> },
                    onRevokeDevice = {},
                    onDeleteCloudData = {},
                    backendBaseUrl = "https://rocket-isp-cloud-backend.onrender.com",
                    panelTestState = testState,
                    onDismissTestResult = {
                        dismissed = true
                        testState = PanelTestUiState.Idle
                    },
                    panelConnectionError = "Vault write rejected"
                )
            }
        }

        val listNode = composeRule.onNodeWithTag("cloud_connect_tab_list")
        listNode.performScrollToNode(hasTestTag("cloud_connect_connection_error"))
        composeRule.onNodeWithTag("cloud_connect_connection_error").performScrollTo().assertIsDisplayed()

        // 1. Testing loading state
        testState = PanelTestUiState.Testing("https://rocketinternet.ispdigital.cloud")
        composeRule.waitForIdle()
        listNode.performScrollToNode(hasTestTag("cloud_connect_test_result_card"))
        composeRule.onNodeWithTag("cloud_connect_test_panel_button").performScrollTo().assertTextContains("Testing...")
        composeRule.onNodeWithTag("cloud_connect_test_result_status").performScrollTo().assertTextContains("Testing ISP Panel Authentication...")

        // 2. Authentication Successful result persists AND top Cloud Connect status stays DISCONNECTED
        testState = PanelTestUiState.Result(
            PanelTestOutcome(
                authenticated = true,
                code = "AUTH_SUCCESS",
                statusLabel = "Authentication Successful",
                message = "Authentication Successful for https://rocketinternet.ispdigital.cloud",
                clientCount = 42,
                onlineCount = 30
            )
        )
        composeRule.waitForIdle()
        listNode.performScrollToNode(hasTestTag("cloud_connect_test_result_card"))
        composeRule.onNodeWithTag("cloud_connect_test_result_status").performScrollTo().assertTextContains("Authentication Successful")
        composeRule.onNodeWithTag("cloud_connect_test_result_counts").performScrollTo().assertTextContains("Clients Found: 42  •  Online: 30")
        listNode.performScrollToNode(hasTestTag("cloud_connect_status_card"))
        composeRule.onNodeWithTag("cloud_connect_connection_status").performScrollTo().assertTextContains("DISCONNECTED")

        // 3. Failure diagnostic result persists until dismissed
        testState = PanelTestUiState.Result(
            PanelTestOutcome(
                authenticated = false,
                code = "SESSION_COOKIE_FAILED",
                statusLabel = "Session/Cookie Failed",
                failedStep = "DASHBOARD_PROBE",
                message = "ISP Panel session cookie was rejected when opening /MACResellerClient/Index."
            )
        )
        composeRule.waitForIdle()
        listNode.performScrollToNode(hasTestTag("cloud_connect_test_result_card"))
        composeRule.onNodeWithTag("cloud_connect_test_result_status").performScrollTo().assertTextContains("Session/Cookie Failed")
        composeRule.onNodeWithTag("cloud_connect_test_result_message").performScrollTo().assertTextContains("/MACResellerClient/Index", substring = true)

        composeRule.onNodeWithTag("cloud_connect_test_result_dismiss").performScrollTo().performClick()
        assertTrue(dismissed)
        composeRule.onNodeWithTag("cloud_connect_test_result_card").assertDoesNotExist()
    }

    @Test
    fun parseStatusSnapshot_setsDiagnosticStatusApiReachableFromOkFlag() {
        val okSnapshot = CloudConnectRepository.parseStatusSnapshot(
            "https://rocket-isp-cloud-backend.onrender.com",
            JSONObject(
                """
                {
                  "ok": true,
                  "userId": "u1",
                  "email": "sidratulmuntahahumaysha@gmail.com",
                  "role": "ADMIN",
                  "adminAuthorized": true,
                  "vaultConfigured": true
                }
                """.trimIndent()
            )
        )
        assertTrue(okSnapshot.diagnostic.healthReachable)
        assertTrue(okSnapshot.diagnostic.authVerified)
        assertTrue(okSnapshot.diagnostic.statusApiReachable)
        assertTrue(okSnapshot.diagnostic.adminAuthorized)
        assertTrue(okSnapshot.diagnostic.vaultConfigured)

        val failSnapshot = CloudConnectRepository.parseStatusSnapshot(
            "https://rocket-isp-cloud-backend.onrender.com",
            JSONObject("""{"ok": false, "adminAuthorized": false, "vaultConfigured": false}""")
        )
        assertFalse(failSnapshot.diagnostic.healthReachable)
        assertFalse(failSnapshot.diagnostic.authVerified)
        assertFalse(failSnapshot.diagnostic.statusApiReachable)
        assertFalse(failSnapshot.diagnostic.adminAuthorized)
    }

    @Test
    fun tokenRefreshRetry_andBootstrapErrorCombination_behaveStrictly() {
        assertTrue(CloudConnectRepository.shouldRetryWithRefreshedToken(401, alreadyRetried = false))
        assertFalse(CloudConnectRepository.shouldRetryWithRefreshedToken(401, alreadyRetried = true))
        assertFalse(CloudConnectRepository.shouldRetryWithRefreshedToken(403, alreadyRetried = false))
        assertFalse(CloudConnectRepository.shouldRetryWithRefreshedToken(500, alreadyRetried = false))
        assertFalse(CloudConnectRepository.shouldRetryWithRefreshedToken(200, alreadyRetried = false))

        assertEquals(
            "Bootstrap failed: Token expired | Status failed: Missing Bearer ID token.",
            CloudConnectRepository.resolveBootstrapAndStatusFailureMessage(
                "Token expired",
                "Missing Bearer ID token."
            )
        )
        assertEquals(
            "Unauthorized",
            CloudConnectRepository.resolveBootstrapAndStatusFailureMessage("Unauthorized", "Unauthorized")
        )
        assertEquals(
            "Bootstrap failed: Network down",
            CloudConnectRepository.resolveBootstrapAndStatusFailureMessage("Network down", "")
        )
        assertEquals(
            "HTTP 503",
            CloudConnectRepository.resolveBootstrapAndStatusFailureMessage(null, "HTTP 503")
        )
    }

    @Test
    fun customerAuthHelper_isDeveloperErrorMessage_avoidsSubstringFalsePositives() {
        assertTrue(CustomerAuthHelper.isDeveloperErrorMessage("DEVELOPER_ERROR"))
        assertTrue(CustomerAuthHelper.isDeveloperErrorMessage("10: Developer error occurred"))
        assertTrue(CustomerAuthHelper.isDeveloperErrorMessage("Google API status code 10"))
        assertTrue(CustomerAuthHelper.isDeveloperErrorMessage("10"))
        assertFalse(CustomerAuthHelper.isDeveloperErrorMessage("Request failed with HTTP 510"))
        assertFalse(CustomerAuthHelper.isDeveloperErrorMessage("Timed out after 10000ms"))
        assertFalse(CustomerAuthHelper.isDeveloperErrorMessage("Network unavailable"))
        assertFalse(CustomerAuthHelper.isDeveloperErrorMessage(""))
    }

    @Test
    fun adminAllowlist_requiresEmailVerifiedAndSupportsConfiguredList() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = AdminSyncRepository(ctx)

        assertTrue(repo.isAllowlistedAdminEmail("sidratulmuntahahumaysha@gmail.com", emailVerified = true, configuredAdminEmailsCsv = ""))
        assertTrue(repo.isAllowlistedAdminEmail("  SIDRATULMUNTAHAHUMAYSHA@GMAIL.COM  ", emailVerified = true, configuredAdminEmailsCsv = ""))
        assertFalse(repo.isAllowlistedAdminEmail("sidratulmuntahahumaysha@gmail.com", emailVerified = false, configuredAdminEmailsCsv = ""))

        assertTrue(repo.isAllowlistedAdminEmail("ops@example.com", emailVerified = true, configuredAdminEmailsCsv = "owner@example.com, ops@example.com"))
        assertFalse(repo.isAllowlistedAdminEmail("ops@example.com", emailVerified = false, configuredAdminEmailsCsv = "ops@example.com"))
        assertFalse(repo.isAllowlistedAdminEmail("random@example.com", emailVerified = true, configuredAdminEmailsCsv = "ops@example.com"))
        assertFalse(repo.isAllowlistedAdminEmail("", emailVerified = true, configuredAdminEmailsCsv = "ops@example.com"))
    }

    @Test
    fun adminSyncDialog_rendersSignInGateWhenUnauthenticated() {
        composeRule.setContent {
            RocketIspTheme {
                AdminSyncDialog(
                    onShowMessage = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("admin_header_subtitle").assertTextContains("Admin Google Sign-In Required")
        composeRule.onNodeWithTag("admin_signin_google_button").assertIsDisplayed()
    }

    @Test
    fun triggerServerSyncResponse_http200Partial52_returnsResultFailureWithoutThrowing() {
        val partialJson = JSONObject(
            """
            {
              "ok": false,
              "syncStatus": "PARTIAL",
              "syncedCount": 52,
              "onlineCount": 0
            }
            """.trimIndent()
        )
        var capturedError: Throwable? = null
        var successReached = false

        val result = CloudConnectRepository.parseTriggerServerSyncResponse(Result.success(partialJson))
        result.fold(
            onSuccess = { successReached = true },
            onFailure = { error -> capturedError = error }
        )

        assertFalse(successReached)
        assertTrue(result.isFailure)
        assertTrue(capturedError is IllegalStateException)
        assertEquals(
            "Cloud sync was not completed (status=PARTIAL, parsed=52). The ISP Panel did not return a complete, non-empty subscriber snapshot.",
            capturedError?.message
        )

        // Even if backend returns ok=true with PARTIAL, validation still fails safely via Result.
        val okTruePartial = CloudConnectRepository.parseTriggerServerSyncResponse(
            Result.success(
                JSONObject(
                    """{"ok":true,"syncStatus":"partial","syncedCount":52,"completenessReason":"INCOMPLETE_MONITORING"}"""
                )
            )
        )
        assertTrue(okTruePartial.isFailure)
        assertEquals(
            "Cloud sync was not completed (status=PARTIAL, parsed=52). INCOMPLETE_MONITORING",
            okTruePartial.exceptionOrNull()?.message
        )

        // Empty SYNCED snapshot must also return Result.failure without throwing.
        val emptySynced = CloudConnectRepository.parseTriggerServerSyncResponse(
            Result.success(
                JSONObject("""{"ok":true,"syncStatus":"SYNCED","syncedCount":0,"onlineCount":0}""")
            )
        )
        assertTrue(emptySynced.isFailure)
        assertTrue(emptySynced.exceptionOrNull() is IllegalStateException)
        assertTrue(emptySynced.exceptionOrNull()?.message.orEmpty().contains("status=SYNCED, parsed=0"))

        // Upstream transport failure passes through untouched.
        val transportError = IllegalStateException("HTTP 503")
        val passthrough = CloudConnectRepository.parseTriggerServerSyncResponse(Result.failure(transportError))
        assertTrue(passthrough.isFailure)
        assertEquals("HTTP 503", passthrough.exceptionOrNull()?.message)

        // Complete, non-empty SYNCED response succeeds with the exact expected message.
        val synced = CloudConnectRepository.parseTriggerServerSyncResponse(
            Result.success(
                JSONObject("""{"ok":true,"syncStatus":"SYNCED","syncedCount":52,"onlineCount":30}""")
            )
        )
        assertTrue(synced.isSuccess)
        assertEquals("Cloud Worker synced 52 subscribers (30 online).", synced.getOrNull())
    }

    @Test
    fun clearAllOrSafeResync_preservesExistingSubscribersWhenSyncIsPartialOrFails() = runBlocking {
        val existingSubscribers = (1..52).map { "sub_$it" }.toMutableList()
        var deleteCalls = 0
        val deleteAction: suspend () -> Result<Int> = {
            deleteCalls += 1
            val cleared = existingSubscribers.size
            existingSubscribers.clear()
            Result.success(cleared)
        }

        // 1. HTTP 200 PARTIAL (parsed=52) flows through repository Result.failure -> fold -> resync failure.
        val partialJson = JSONObject(
            """{"ok":false,"syncStatus":"PARTIAL","syncedCount":52,"onlineCount":0}"""
        )
        val partialMessage = executeClearAllOrSafeResync(
            deleteAllSubscribers = deleteAction,
            onFreshResync = {
                CloudConnectRepository.parseTriggerServerSyncResponse(Result.success(partialJson)).fold(
                    onSuccess = { msg -> PppoeEndpointSyncResult(success = true, errorMessage = msg) },
                    onFailure = { err -> PppoeEndpointSyncResult(success = false, errorMessage = err.message) }
                )
            }
        )
        assertEquals(0, deleteCalls)
        assertEquals(52, existingSubscribers.size)
        assertTrue(partialMessage.contains("Existing subscribers preserved."))
        assertTrue(partialMessage.contains("status=PARTIAL, parsed=52"))

        // 2. needsPanelLogin preserves all existing subscribers.
        val loginMessage = executeClearAllOrSafeResync(
            deleteAllSubscribers = deleteAction,
            onFreshResync = { PppoeEndpointSyncResult(success = false, needsPanelLogin = true) }
        )
        assertEquals(0, deleteCalls)
        assertEquals(52, existingSubscribers.size)
        assertTrue(loginMessage.contains("Existing subscribers preserved."))

        // 3. Exception thrown by resync callback preserves all existing subscribers.
        val throwingMessage = executeClearAllOrSafeResync(
            deleteAllSubscribers = deleteAction,
            onFreshResync = { throw IllegalStateException("Unexpected network failure") }
        )
        assertEquals(0, deleteCalls)
        assertEquals(52, existingSubscribers.size)
        assertTrue(throwingMessage.contains("Existing subscribers preserved."))
        assertTrue(throwingMessage.contains("Unexpected network failure"))

        // 4. Successful complete fresh sync also avoids destructive delete-all.
        val successMessage = executeClearAllOrSafeResync(
            deleteAllSubscribers = deleteAction,
            onFreshResync = {
                CloudConnectRepository.parseTriggerServerSyncResponse(
                    Result.success(JSONObject("""{"ok":true,"syncStatus":"SYNCED","syncedCount":52,"onlineCount":30}"""))
                ).fold(
                    onSuccess = { msg -> PppoeEndpointSyncResult(success = true, errorMessage = msg) },
                    onFailure = { err -> PppoeEndpointSyncResult(success = false, errorMessage = err.message) }
                )
            }
        )
        assertEquals(0, deleteCalls)
        assertEquals(52, existingSubscribers.size)
        assertEquals("Cloud Worker synced 52 subscribers (30 online).", successMessage)

        // 5. Explicit delete-all (onFreshResync = null) continues to delete as requested.
        val deleteMessage = executeClearAllOrSafeResync(
            deleteAllSubscribers = deleteAction,
            onFreshResync = null
        )
        assertEquals(1, deleteCalls)
        assertEquals(0, existingSubscribers.size)
        assertEquals("Cleared 52 subscriber(s) from Cloud & local cache.", deleteMessage)
    }

    @Test
    fun parseHealthAndStatus_surfacesDegradedSyncAndMonitoringFreshness() {
        val healthJson = """
            {
              "ok": true,
              "status": "degraded",
              "service": "rocket-cloud-connect",
              "region": "asia-southeast1",
              "databaseId": "test-db",
              "vaultConfigured": false,
              "timestampMs": 1700000000000,
              "sync": {
                "status": "DEGRADED",
                "lastError": "PARTIAL: INCOMPLETE_MONITORING"
              }
            }
        """.trimIndent()
        val health = CloudConnectRepository.parseHealthResponse("https://example.com", healthJson).getOrThrow()
        assertEquals("degraded", health.healthStatus)
        assertFalse(health.vaultConfigured)
        assertEquals("DEGRADED", health.syncHealthStatus)
        assertEquals("PARTIAL: INCOMPLETE_MONITORING", health.syncLastError)

        val statusJson = JSONObject(
            """
            {
              "ok": true,
              "userId": "admin_1",
              "email": "admin@rocket.net",
              "role": "ADMIN",
              "adminAuthorized": true,
              "activePanelId": "pnl_1",
              "syncStatus": "CONNECTED",
              "connectionStatus": "CONNECTED",
              "lastSyncStatus": "PARTIAL",
              "vaultConfigured": true,
              "panels": [
                {
                  "panelId": "pnl_1",
                  "userId": "admin_1",
                  "panelName": "Rocket Main",
                  "panelUrl": "https://rocketinternet.ispdigital.cloud",
                  "status": "ACTIVE",
                  "subscriberCount": 52,
                  "onlineCount": 31,
                  "offlineCount": 14,
                  "unknownCount": 5,
                  "totalMonitored": 50,
                  "unmonitoredCount": 2,
                  "monitoringComplete": false,
                  "isStale": true,
                  "monitoringFreshness": "STALE"
                }
              ]
            }
            """.trimIndent()
        )
        val snapshot = CloudConnectRepository.parseStatusSnapshot("https://example.com", statusJson)
        val panel = snapshot.panels.single()
        assertEquals(52, panel.subscriberCount)
        assertEquals(31, panel.onlineCount)
        assertEquals(14, panel.offlineCount)
        assertEquals(5, panel.unknownCount)
        assertEquals(50, panel.totalMonitored)
        assertEquals(2, panel.unmonitoredCount)
        assertFalse(panel.monitoringComplete)
        assertTrue(panel.isStale)
        assertEquals("STALE", panel.monitoringFreshness)
    }

    @Test
    fun cloudConnectTab_displaysMonitoringFreshnessAndCounts() {
        val account = CloudAccountProfile(
            userId = "admin_1",
            email = "admin@rocket.net",
            displayName = "Rocket Admin",
            role = "ADMIN",
            activePanelId = "pnl_1",
            syncStatus = "CONNECTED",
            lastSyncStatus = "PARTIAL",
            lastSyncAtMs = 1_700_000_000_000L
        )
        val panel = IspPanelConfig(
            panelId = "pnl_1",
            userId = "admin_1",
            panelName = "Rocket Main",
            panelUrl = "https://rocketinternet.ispdigital.cloud",
            status = "ACTIVE",
            subscriberCount = 52,
            onlineCount = 31,
            offlineCount = 14,
            unknownCount = 5,
            totalMonitored = 50,
            unmonitoredCount = 2,
            monitoringComplete = false,
            isStale = true,
            monitoringFreshness = "STALE"
        )
        composeRule.setContent {
            RocketIspTheme {
                CloudConnectTab(
                    account = account,
                    panels = listOf(panel),
                    devices = emptyList(),
                    backups = emptyList(),
                    syncLogs = emptyList(),
                    currentDeviceId = "dev_1",
                    isBackendConfigured = true,
                    isBusy = false,
                    onTestPanel = { _, _, _, _ -> },
                    onConnectOrReplacePanel = { _, _, _, _, _, _ -> },
                    onSwitchPanel = {},
                    onDisconnectPanel = {},
                    onTriggerServerSync = {},
                    onCreateBackup = {},
                    onRestoreBackup = { _, _ -> },
                    onRevokeDevice = {},
                    onDeleteCloudData = {},
                    backendBaseUrl = "https://rocket-isp-cloud-backend.onrender.com"
                )
            }
        }
        composeRule.onNodeWithTag("cloud_connect_monitoring_freshness")
            .assertIsDisplayed()
            .assertTextContains("STALE (Incomplete)", substring = true)
            .assertTextContains("Monitored: 50", substring = true)
            .assertTextContains("Unknown: 5", substring = true)
            .assertTextContains("Unmonitored: 2", substring = true)
    }

    @Test
    fun cloudConnectTab_surfacesStartingAndDisabledSchedulerHealthInsteadOfGreenOk() {
        val startingHealthJson = """
            {
              "ok": true,
              "status": "starting",
              "service": "rocket-cloud-connect",
              "vaultConfigured": true,
              "sync": {
                "status": "NOT_STARTED",
                "schedulerEnabled": true,
                "inProgress": false,
                "lastSkipReason": "LOCK_HELD",
                "lastError": ""
              }
            }
        """.trimIndent()
        val parsed = CloudConnectRepository.parseHealthResponse("https://example.com", startingHealthJson).getOrThrow()
        assertEquals("starting", parsed.healthStatus)
        assertEquals("NOT_STARTED", parsed.syncHealthStatus)
        assertTrue(parsed.schedulerEnabled)
        assertEquals("LOCK_HELD", parsed.syncSkipReason)

        composeRule.setContent {
            RocketIspTheme {
                CloudConnectTab(
                    account = null,
                    panels = emptyList(),
                    devices = emptyList(),
                    backups = emptyList(),
                    syncLogs = emptyList(),
                    currentDeviceId = "dev_1",
                    isBackendConfigured = true,
                    isBusy = false,
                    onTestPanel = { _, _, _, _ -> },
                    onConnectOrReplacePanel = { _, _, _, _, _, _ -> },
                    onSwitchPanel = {},
                    onDisconnectPanel = {},
                    onTriggerServerSync = {},
                    onCreateBackup = {},
                    onRestoreBackup = { _, _ -> },
                    onRevokeDevice = {},
                    onDeleteCloudData = {},
                    backendBaseUrl = "https://rocket-isp-cloud-backend.onrender.com",
                    backendHealth = parsed
                )
            }
        }
        composeRule.onNodeWithText("FAIL: API /health (starting)").assertIsDisplayed()
        composeRule.onNodeWithText("FAIL: Scheduler: NOT_STARTED").assertIsDisplayed()
        composeRule.onNodeWithTag("cloud_connect_backend_diag_note")
            .assertIsDisplayed()
            .assertTextContains("not completed an initial cycle", substring = true)
    }

    @Test
    fun resolveCloudStatuses_coversAllSevenLifecycleStatesAndStrictDataHealthGating() {
        // 1. NOT_CONNECTED
        val notConnected = resolveCloudStatuses(account = null, activePanel = null, isSyncing = false)
        assertEquals("NOT_CONNECTED", notConnected.cloudConnectState)
        assertEquals("Not Connected", notConnected.cloudConnectStateLabel)
        assertEquals("UNAUTHENTICATED", notConnected.dataHealth)

        // 2. AUTHENTICATED (session created, initial sync not finished yet)
        val authenticated = resolveCloudStatuses(
            account = CloudAccountProfile(
                userId = "a1",
                activePanelId = "p1",
                syncStatus = "CONNECTED",
                connectionStatus = "CONNECTED",
                cloudConnectState = "AUTHENTICATED",
                sessionState = "ACTIVE",
                lastSyncAtMs = 0L
            ),
            activePanel = IspPanelConfig(
                panelId = "p1",
                status = "ACTIVE",
                cloudConnectState = "AUTHENTICATED",
                sessionState = "ACTIVE",
                hasEncryptedSession = true,
                lastSyncAtMs = 0L,
                monitoringComplete = false
            )
        )
        assertEquals("AUTHENTICATED", authenticated.cloudConnectState)
        assertEquals("Authenticated", authenticated.cloudConnectStateLabel)
        assertEquals("UNAUTHENTICATED", authenticated.dataHealth)

        // 3. SYNCING
        val syncing = resolveCloudStatuses(
            account = CloudAccountProfile(userId = "a1", activePanelId = "p1", connectionStatus = "CONNECTED"),
            activePanel = IspPanelConfig(panelId = "p1", status = "ACTIVE", lastSyncAtMs = 0L),
            isSyncing = true
        )
        assertEquals("SYNCING", syncing.cloudConnectState)
        assertEquals("Syncing", syncing.cloudConnectStateLabel)
        assertEquals("UNAUTHENTICATED", syncing.dataHealth)

        // 4. CONNECTED -> HEALTHY only when monitoringComplete && !isStale && lastSyncAtMs > 0
        val connected = resolveCloudStatuses(
            account = CloudAccountProfile(
                userId = "a1",
                activePanelId = "p1",
                connectionStatus = "CONNECTED",
                lastSyncStatus = "SYNCED",
                lastSyncAtMs = 1_700_000_000_000L
            ),
            activePanel = IspPanelConfig(
                panelId = "p1",
                status = "ACTIVE",
                sessionState = "ACTIVE",
                hasEncryptedSession = true,
                lastSyncAtMs = 1_700_000_000_000L,
                monitoringComplete = true,
                isStale = false
            )
        )
        assertEquals("CONNECTED", connected.cloudConnectState)
        assertEquals("Connected", connected.cloudConnectStateLabel)
        assertEquals("HEALTHY", connected.dataHealth)
        assertEquals("ACTIVE", connected.sessionState)

        // 5. DEGRADED
        val degraded = resolveCloudStatuses(
            account = CloudAccountProfile(
                userId = "a1",
                activePanelId = "p1",
                connectionStatus = "CONNECTED",
                lastSyncStatus = "PARTIAL",
                lastSyncAtMs = 1_700_000_000_000L
            ),
            activePanel = IspPanelConfig(
                panelId = "p1",
                status = "ACTIVE",
                lastSyncAtMs = 1_700_000_000_000L,
                monitoringComplete = false,
                isStale = true
            )
        )
        assertEquals("DEGRADED", degraded.cloudConnectState)
        assertEquals("Degraded", degraded.cloudConnectStateLabel)
        assertEquals("DEGRADED", degraded.dataHealth)

        // 6. AUTH_REQUIRED
        val authReq = resolveCloudStatuses(
            account = CloudAccountProfile(userId = "a1", activePanelId = "p1", connectionStatus = "AUTH_REQUIRED"),
            activePanel = IspPanelConfig(panelId = "p1", status = "AUTH_REQUIRED", credentialStatus = "AUTH_FAILED")
        )
        assertEquals("AUTH_REQUIRED", authReq.cloudConnectState)
        assertEquals("Authentication Required", authReq.cloudConnectStateLabel)
        assertEquals("UNAUTHENTICATED", authReq.dataHealth)
        assertEquals("INVALID", authReq.sessionState)

        // 7. SESSION_EXPIRED
        val sessionExpired = resolveCloudStatuses(
            account = CloudAccountProfile(
                userId = "a1",
                activePanelId = "p1",
                connectionStatus = "AUTH_REQUIRED",
                cloudConnectState = "SESSION_EXPIRED",
                sessionState = "EXPIRED"
            ),
            activePanel = IspPanelConfig(
                panelId = "p1",
                status = "AUTH_REQUIRED",
                cloudConnectState = "SESSION_EXPIRED",
                sessionState = "EXPIRED",
                lastSyncError = "ISP Panel session expired"
            )
        )
        assertEquals("SESSION_EXPIRED", sessionExpired.cloudConnectState)
        assertEquals("Session Expired", sessionExpired.cloudConnectStateLabel)
        assertEquals("UNAUTHENTICATED", sessionExpired.dataHealth)
        assertEquals("EXPIRED", sessionExpired.sessionState)
    }

    @Test
    fun cloudConnectTab_displaysSessionExpiredLifecycleAndDataHealthAndReopensCredentialForm() {
        val account = CloudAccountProfile(
            userId = "admin_1",
            email = "admin@rocket.net",
            activePanelId = "pnl_exp",
            syncStatus = "PANEL_AUTH_REQUIRED",
            connectionStatus = "AUTH_REQUIRED",
            lastSyncStatus = "AUTH_REQUIRED",
            cloudConnectState = "SESSION_EXPIRED",
            dataHealth = "UNAUTHENTICATED",
            sessionState = "EXPIRED",
            syncErrorMessage = "ISP Panel session expired during monitoring fetch"
        )
        val panel = IspPanelConfig(
            panelId = "pnl_exp",
            userId = "admin_1",
            panelName = "Rocket Main",
            panelUrl = "https://rocketinternet.ispdigital.cloud",
            panelUsername = "reseller_admin",
            status = "AUTH_REQUIRED",
            credentialStatus = "AUTH_FAILED",
            cloudConnectState = "SESSION_EXPIRED",
            dataHealth = "UNAUTHENTICATED",
            sessionState = "EXPIRED",
            lastSyncError = "ISP Panel session expired during monitoring fetch"
        )
        composeRule.setContent {
            RocketIspTheme {
                CloudConnectTab(
                    account = account,
                    panels = listOf(panel),
                    devices = emptyList(),
                    backups = emptyList(),
                    syncLogs = emptyList(),
                    currentDeviceId = "dev_1",
                    isBackendConfigured = true,
                    isBusy = false,
                    onTestPanel = { _, _, _, _ -> },
                    onConnectOrReplacePanel = { _, _, _, _, _, _ -> },
                    onSwitchPanel = {},
                    onDisconnectPanel = {},
                    onTriggerServerSync = {},
                    onCreateBackup = {},
                    onRestoreBackup = { _, _ -> },
                    onRevokeDevice = {},
                    onDeleteCloudData = {},
                    backendBaseUrl = "https://rocket-isp-cloud-backend.onrender.com"
                )
            }
        }
        composeRule.onNodeWithTag("cloud_connect_lifecycle_state")
            .assertIsDisplayed()
            .assertTextContains("State: Session Expired")
        composeRule.onNodeWithTag("cloud_connect_data_health")
            .assertIsDisplayed()
            .assertTextContains("Data Health: Unauthenticated")
        composeRule.onNodeWithTag("cloud_connect_session_state")
            .assertIsDisplayed()
            .assertTextContains("Session: Expired")
        composeRule.onNodeWithTag("cloud_connect_tab_list")
            .performScrollToNode(hasTestTag("cloud_connect_panel_url_input"))
        composeRule.onNodeWithTag("cloud_connect_panel_url_input").assertIsDisplayed()
    }
}
