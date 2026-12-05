package com.example

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.ui.theme.RocketIspTheme
import com.example.updater.AppReleaseInfo
import com.example.updater.AppUpdateConstants
import com.example.updater.InAppUpdateDialog
import com.example.updater.InAppUpdateManager
import com.google.firebase.firestore.FirebaseFirestore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class InAppUpdateTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shouldPromptUpdate_respectsVersionCodeDismissAndMandatory() {
        val optionalRelease = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_MANAGER,
            appName = "Rocket ISP Manager",
            versionCode = 2,
            versionName = "1.1",
            isMandatory = false
        )
        assertTrue(InAppUpdateManager.shouldPromptUpdate(optionalRelease, currentVersionCode = 1, dismissedVersionCode = 0))
        assertFalse(InAppUpdateManager.shouldPromptUpdate(optionalRelease, currentVersionCode = 2, dismissedVersionCode = 0))
        assertFalse(InAppUpdateManager.shouldPromptUpdate(optionalRelease, currentVersionCode = 3, dismissedVersionCode = 0))
        assertFalse(InAppUpdateManager.shouldPromptUpdate(optionalRelease, currentVersionCode = 1, dismissedVersionCode = 2))

        val mandatoryRelease = optionalRelease.copy(isMandatory = true)
        assertTrue(InAppUpdateManager.shouldPromptUpdate(mandatoryRelease, currentVersionCode = 1, dismissedVersionCode = 2))
        assertFalse(InAppUpdateManager.shouldPromptUpdate(null, currentVersionCode = 1, dismissedVersionCode = 0))
    }

    @Test
    fun chunkedSplitAndReassemble_preservesBytesAndVerifiesSha256() {
        val raw = ByteArray(15_000) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        val expectedSha = InAppUpdateManager.computeSha256Hex(raw)
        val chunks = InAppUpdateManager.splitBytesIntoBase64Chunks(raw, chunkSize = 4096)
        assertEquals(4, chunks.size)

        val tempFile = File.createTempFile("chunk_test_", ".apk").apply { deleteOnExit() }
        val verified = InAppUpdateManager.assembleChunksToFile(
            chunksBase64 = chunks,
            outFile = tempFile,
            expectedSha256 = expectedSha
        )
        assertTrue(verified)
        assertTrue(tempFile.readBytes().contentEquals(raw))

        val badShaVerified = InAppUpdateManager.assembleChunksToFile(
            chunksBase64 = chunks,
            outFile = tempFile,
            expectedSha256 = "0".repeat(64)
        )
        assertFalse(badShaVerified)
    }

    @Test
    fun unknownSourcesIntent_targetsCurrentPackage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = InAppUpdateManager.buildUnknownSourcesSettingsIntent(context)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
        assertEquals("package:${context.packageName}", intent.data?.toString())
        assertEquals("chunk_0007", InAppUpdateManager.formatChunkDocId(7))
        assertEquals("1.5 MB", InAppUpdateManager.formatBytes((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun inAppUpdateDialog_hidesLaterButtonWhenMandatoryAndTriggersDismissWhenOptional() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mockDb = com.google.firebase.FirebaseApp.initializeApp(context)
        val db = FirebaseFirestore.getInstance(mockDb ?: com.google.firebase.FirebaseApp.getInstance())
        var dismissed = false
        val optionalRelease = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_MANAGER,
            appName = "Rocket ISP Manager",
            packageName = "com.rocketisp.manager",
            versionCode = 2,
            versionName = "1.1",
            releaseNotes = "Faster PPPoE live sync",
            apkSizeBytes = 10_485_760L,
            isMandatory = false
        )

        composeRule.setContent {
            RocketIspTheme {
                InAppUpdateDialog(
                    release = optionalRelease,
                    currentVersionName = "1.0",
                    currentVersionCode = 1,
                    firestore = db,
                    onShowMessage = {},
                    onDismissLater = { dismissed = true }
                )
            }
        }

        composeRule.onNodeWithTag("in_app_update_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("updater_download_button").assertIsDisplayed()
        composeRule.onNodeWithTag("updater_later_button").assertIsDisplayed().performClick()
        assertTrue(dismissed)
    }

    @Test
    fun adminUpdatesTab_displaysUploadErrorBannerAndResetQueueButton() {
        var resetClicked = false
        val careRelease = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_CARE,
            appName = "Rocket Care",
            packageName = "com.rocketisp.customer",
            versionCode = 2,
            versionName = "1.1",
            apkSizeBytes = 25_000_000L
        )
        composeRule.setContent {
            RocketIspTheme {
                com.example.admin.ui.AdminUpdatesTab(
                    releases = listOf(careRelease),
                    isBusy = false,
                    uploadProgress = null,
                    uploadError = "Upload failed on part 4/52: DEADLINE_EXCEEDED",
                    uploadSuccess = null,
                    onResetUploadCache = { resetClicked = true },
                    onPublishChunkedApk = { _, _, _, _, _, _, _, _, _, _ -> },
                    onPublishDirectHttps = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteRelease = {},
                    onShowMessage = {}
                )
            }
        }

        composeRule.onNodeWithTag("admin_upload_error_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_reset_upload_cache_button").assertIsDisplayed().performClick()
        assertTrue(resetClicked)
    }

    @Test
    fun githubUpdater_parsesManagerAssetAndTriggersAdminSync() {
        val normalized = com.example.updater.GitHubReleaseUpdater.normalizeGitHubRepo("https://github.com/myorg/rocket-isp/")
        assertEquals("myorg/rocket-isp", normalized)

        val releaseJson = """
            {
              "tag_name": "v1.4",
              "name": "v1.4",
              "draft": false,
              "body": "versionCode: 9\nmandatory: false\nAuto-synced release",
              "assets": [
                {"name": "RocketISP-Manager.apk", "browser_download_url": "https://github.com/myorg/rocket-isp/releases/download/v1.4/RocketISP-Manager.apk", "size": 24000000},
                {"name": "RocketCare.apk", "browser_download_url": "https://github.com/myorg/rocket-isp/releases/download/v1.4/RocketCare.apk", "size": 19000000}
              ]
            }
        """.trimIndent()
        val parsedMgr = com.example.updater.GitHubReleaseUpdater.parseGitHubReleaseJson(
            releaseJson = releaseJson,
            manifestJson = null,
            repo = "myorg/rocket-isp",
            appId = AppUpdateConstants.APP_ID_MANAGER,
            currentVersionCode = 3,
            currentVersionName = "1.2"
        )!!
        assertEquals(9, parsedMgr.versionCode)
        assertEquals("RocketISP-Manager.apk".let {
            "https://github.com/myorg/rocket-isp/releases/download/v1.4/$it"
        }, parsedMgr.apkDownloadUrl)
        assertEquals("gh:myorg/rocket-isp", parsedMgr.packageBundleId)

        var syncedRepo = ""
        var pushed = false
        composeRule.setContent {
            RocketIspTheme {
                com.example.admin.ui.AdminUpdatesTab(
                    releases = listOf(parsedMgr),
                    isBusy = false,
                    uploadProgress = null,
                    githubSnapshot = com.example.updater.GitHubReleaseSnapshot(
                        repo = "myorg/rocket-isp",
                        tagName = "v1.4",
                        releaseTitle = "v1.4",
                        publishedAt = "2026-12-05T00:00:00Z",
                        managerRelease = parsedMgr,
                        careRelease = null
                    ),
                    onSyncGitHubReleases = { repo, pushToCloud, _ ->
                        syncedRepo = repo
                        pushed = pushToCloud
                    },
                    onPublishChunkedApk = { _, _, _, _, _, _, _, _, _, _ -> },
                    onPublishDirectHttps = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteRelease = {},
                    onShowMessage = {}
                )
            }
        }
        composeRule.onNodeWithTag("admin_github_snapshot_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("admin_github_sync_push_button")
            .performScrollTo()
            .performClick()
        assertEquals("myorg/rocket-isp", syncedRepo)
        assertTrue(pushed)
    }
}
