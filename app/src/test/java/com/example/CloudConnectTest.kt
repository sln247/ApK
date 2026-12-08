package com.example

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.admin.ui.CloudConnectTab
import com.example.cloudconnect.CloudAccountProfile
import com.example.cloudconnect.CloudBackupRecord
import com.example.cloudconnect.CloudConnectRepository
import com.example.cloudconnect.CloudDeviceInfo
import com.example.cloudconnect.CloudSyncLogEntry
import com.example.cloudconnect.IspPanelConfig
import com.example.ui.theme.RocketIspTheme
import com.google.firebase.FirebaseApp
import org.junit.Assert.assertEquals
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
            FirebaseApp.initializeApp(ctx)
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
}
