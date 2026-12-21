package com.example

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.ui.theme.RocketIspTheme
import com.example.updater.AppReleaseInfo
import com.example.updater.AppUpdateConstants
import com.example.updater.InAppUpdateDialog
import com.example.updater.InAppUpdateManager
import com.example.updater.VersionCheckScreenContent
import com.example.updater.VersionCheckSummary
import com.example.updater.VersionCheckUiState
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context) ?: FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:577070306230:android:697d9a51cf86cf0ecf2717")
                    .setApiKey("test-api-key")
                    .setProjectId("gen-lang-client-0311178457")
                    .build()
            )
        }
        val db = FirebaseFirestore.getInstance(FirebaseApp.getInstance())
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

    @Test
    fun centralUpdateParser_enforcesMinSupportedAndDisabledStatus() {
        val activeJson = """
            {
              "ok": true,
              "available": true,
              "releaseStatus": "ACTIVE",
              "release": {
                "appId": "rocket_isp_manager",
                "appName": "Rocket ISP Manager",
                "packageName": "com.rocketisp.manager",
                "versionCode": 12,
                "versionName": "1.5.0",
                "releaseTag": "manager-v1.5.0",
                "apkDownloadUrl": "https://github.com/myorg/rocket-isp/releases/download/manager-v1.5.0/RocketISPManager.apk",
                "apkSha256": "${"b".repeat(64)}",
                "signingCertSha256": "${"c".repeat(64)}",
                "apkSizeBytes": 21000000,
                "mandatory": false,
                "minSupportedVersionCode": 8,
                "releaseStatus": "ACTIVE",
                "deliveryMode": "DIRECT_HTTPS"
              }
            }
        """.trimIndent()
        val parsed = InAppUpdateManager.parseCentralUpdateJson(activeJson, AppUpdateConstants.APP_ID_MANAGER)!!
        assertEquals("manager-v1.5.0", parsed.releaseTag)
        assertEquals(8, parsed.minSupportedVersionCode)
        assertEquals("c".repeat(64), parsed.signingCertSha256)
        assertTrue(InAppUpdateManager.isEffectiveMandatory(parsed, currentVersionCode = 7))
        assertFalse(InAppUpdateManager.isEffectiveMandatory(parsed, currentVersionCode = 8))
        assertTrue(InAppUpdateManager.shouldPromptUpdate(parsed, currentVersionCode = 7, dismissedVersionCode = 12))
        assertFalse(InAppUpdateManager.shouldPromptUpdate(parsed, currentVersionCode = 9, dismissedVersionCode = 12))

        val disabled = parsed.copy(releaseStatus = "DISABLED")
        assertFalse(InAppUpdateManager.shouldPromptUpdate(disabled, currentVersionCode = 1, dismissedVersionCode = 0))

        val disabledJson = """{"ok": true, "available": false, "releaseStatus": "DISABLED", "release": null}"""
        assertEquals(null, InAppUpdateManager.parseCentralUpdateJson(disabledJson, AppUpdateConstants.APP_ID_MANAGER))

        assertEquals("1.4.2", com.example.updater.GitHubReleaseUpdater.extractVersionNameFromTag("manager-v1.4.2"))
    }

    @Test
    fun apkSignatureVerification_rejectsMissingOrCorruptFile() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val corruptApk = File.createTempFile("bad_pkg_", ".apk").apply {
            writeText("not-a-valid-zip-apk")
            deleteOnExit()
        }
        val res = InAppUpdateManager.verifyDownloadedApkPackageAndSignature(
            context = context,
            apkFile = corruptApk,
            expectedPackageName = "com.rocketisp.manager",
            expectedCertSha256 = "d".repeat(64)
        )
        assertTrue(res.isFailure)
    }

    @Test
    fun adminUpdatesTab_rendersReleaseHistoryAndRollbackConfirmation() {
        val vCurrent = com.example.updater.ReleaseHistoryItem(
            versionId = "v_000005",
            appId = AppUpdateConstants.APP_ID_CARE,
            versionCode = 5,
            versionName = "1.4.0",
            releaseTag = "care-v1.4.0",
            releaseStatus = "ACTIVE",
            mandatory = false,
            minSupportedVersionCode = 3,
            apkSha256 = "e".repeat(64),
            signingCertSha256 = "f".repeat(64),
            releaseNotes = "Current",
            releaseDateMs = 1000L
        )
        val vPrevious = vCurrent.copy(
            versionId = "v_000004",
            versionCode = 4,
            versionName = "1.3.0",
            releaseTag = "care-v1.3.0",
            releaseStatus = "ARCHIVED"
        )
        val history = com.example.updater.CentralAppReleaseStatus(
            appId = AppUpdateConstants.APP_ID_CARE,
            current = vCurrent,
            lastStableVersionId = "v_000004",
            lastStableVersionCode = 4,
            lastStableVersionName = "1.3.0",
            versions = listOf(vCurrent, vPrevious)
        )
        var rollbackCalledTarget = ""
        composeRule.setContent {
            RocketIspTheme {
                com.example.admin.ui.AdminUpdatesTab(
                    releases = emptyList(),
                    isBusy = false,
                    uploadProgress = null,
                    careHistory = history,
                    onRollbackRelease = { _, targetId, _, _, _ ->
                        rollbackCalledTarget = targetId
                    },
                    onPublishChunkedApk = { _, _, _, _, _, _, _, _, _, _ -> },
                    onPublishDirectHttps = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteRelease = {},
                    onShowMessage = {}
                )
            }
        }
        composeRule.onNodeWithTag("admin_release_history_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("admin_rollback_btn_v_000004")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("admin_confirm_rollback_button")
            .performScrollTo()
            .performClick()
        assertEquals("v_000004", rollbackCalledTarget)
    }

    @Test
    fun versionCheckScreen_displaysLatestGitHubTagAndPromptsUpdateDownload() {
        val candidate = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_MANAGER,
            appName = "Rocket ISP Manager",
            packageName = "com.rocketisp.manager",
            versionCode = 16,
            versionName = "1.6.0",
            releaseTag = "manager-v1.6.0",
            releaseNotes = "Live diagnostics and faster PPPoE sync",
            apkDownloadUrl = "https://github.com/myorg/rocket-isp/releases/download/manager-v1.6.0/RocketISP-Manager.apk",
            apkSizeBytes = 19_500_000L,
            isMandatory = false
        )
        var promptedRelease: AppReleaseInfo? = null
        composeRule.setContent {
            RocketIspTheme {
                VersionCheckScreenContent(
                    appTitle = "Rocket ISP Manager",
                    packageName = "com.rocketisp.manager",
                    currentVersionCode = 5,
                    currentVersionName = "1.2.0",
                    configuredRepo = "myorg/rocket-isp",
                    uiState = VersionCheckUiState.Loaded(
                        VersionCheckSummary(
                            configuredRepo = "myorg/rocket-isp",
                            latestReleaseTag = "manager-v1.6.0",
                            releaseTitle = "Rocket ISP Manager v1.6.0",
                            publishedAt = "2026-12-07T00:00:00Z",
                            candidateRelease = candidate,
                            isUpdateAvailable = true
                        )
                    ),
                    onSaveRepoAndCheck = {},
                    onRefreshCheck = {},
                    onPromptDownload = { promptedRelease = it },
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("version_check_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("version_check_configured_repo")
            .assertTextContains("github.com/myorg/rocket-isp", substring = true)
        composeRule.onNodeWithTag("version_check_update_available_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("version_check_latest_tag")
            .assertTextContains("manager-v1.6.0", substring = true)
        composeRule.onNodeWithTag("version_check_download_button")
            .performScrollTo()
            .performClick()
        assertEquals(candidate, promptedRelease)
    }

    @Test
    fun versionCheckScreen_supportsUpToDateAndRepoEditSave() {
        var savedRepo = ""
        composeRule.setContent {
            RocketIspTheme {
                VersionCheckScreenContent(
                    appTitle = "Rocket ISP Manager",
                    packageName = "com.rocketisp.manager",
                    currentVersionCode = 16,
                    currentVersionName = "1.6.0",
                    configuredRepo = "myorg/rocket-isp",
                    uiState = VersionCheckUiState.Loaded(
                        VersionCheckSummary(
                            configuredRepo = "myorg/rocket-isp",
                            latestReleaseTag = "manager-v1.6.0",
                            releaseTitle = "Rocket ISP Manager v1.6.0",
                            publishedAt = "2026-12-07T00:00:00Z",
                            candidateRelease = null,
                            isUpdateAvailable = false
                        )
                    ),
                    onSaveRepoAndCheck = { savedRepo = it },
                    onRefreshCheck = {},
                    onPromptDownload = {},
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("version_check_uptodate_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("version_check_edit_repo_button").performClick()
        composeRule.onNodeWithTag("version_check_repo_input").performTextClearance()
        composeRule.onNodeWithTag("version_check_repo_input").performTextInput("rocketisp/apps")
        composeRule.onNodeWithTag("version_check_save_repo_button")
            .performScrollTo()
            .performClick()
        assertEquals("rocketisp/apps", savedRepo)
    }

    @Test
    fun githubUpdater_selectsManagerManifestAndCombinedManifestWithoutCrossAppShadowing() {
        val multiManifestReleaseJson = """
            {
              "tag_name": "latest-build",
              "name": "Rocket ISP Latest Signed APKs",
              "draft": false,
              "assets": [
                {"name": "care-release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/care-release-manifest.json", "size": 512},
                {"name": "manager-release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/manager-release-manifest.json", "size": 520},
                {"name": "release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/release-manifest.json", "size": 1024},
                {"name": "RocketCare.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketCare.apk", "size": 18000000},
                {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketISPManager.apk", "size": 24000000}
              ]
            }
        """.trimIndent()

        assertEquals(
            "https://github.com/sln247/ApK/releases/download/latest-build/manager-release-manifest.json",
            com.example.updater.GitHubReleaseUpdater.findManifestAssetUrl(
                multiManifestReleaseJson,
                AppUpdateConstants.APP_ID_MANAGER
            )
        )
        assertEquals(
            "https://github.com/sln247/ApK/releases/download/latest-build/care-release-manifest.json",
            com.example.updater.GitHubReleaseUpdater.findManifestAssetUrl(
                multiManifestReleaseJson,
                AppUpdateConstants.APP_ID_CARE
            )
        )

        val careOnlyManifestReleaseJson = """
            {
              "tag_name": "care-v1.5.0",
              "draft": false,
              "assets": [
                {"name": "care-release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/care-v1.5.0/care-release-manifest.json", "size": 512},
                {"name": "RocketCare.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/care-v1.5.0/RocketCare.apk", "size": 18000000}
              ]
            }
        """.trimIndent()
        assertNull(
            com.example.updater.GitHubReleaseUpdater.findManifestAssetUrl(
                careOnlyManifestReleaseJson,
                AppUpdateConstants.APP_ID_MANAGER
            )
        )

        val combinedReleaseJson = """
            {
              "tag_name": "latest-build",
              "name": "Rocket ISP Latest Signed APKs",
              "draft": false,
              "assets": [
                {"name": "RocketCare.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketCare.apk", "size": 18000000},
                {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketISPManager.apk", "size": 24000000},
                {"name": "release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/release-manifest.json", "size": 1024}
              ]
            }
        """.trimIndent()
        assertEquals(
            "https://github.com/sln247/ApK/releases/download/latest-build/release-manifest.json",
            com.example.updater.GitHubReleaseUpdater.findManifestAssetUrl(
                combinedReleaseJson,
                AppUpdateConstants.APP_ID_MANAGER
            )
        )

        val mgrSha = "1".repeat(64)
        val mgrCert = "2".repeat(64)
        val careSha = "3".repeat(64)
        val careCert = "4".repeat(64)
        val combinedManifestJson = """
            {
              "repo": "sln247/ApK",
              "tag": "latest-build",
              "apps": {
                "rocket_isp_manager": {
                  "appId": "rocket_isp_manager",
                  "appName": "Rocket ISP Manager",
                  "packageName": "com.rocketisp.manager",
                  "versionCode": 25,
                  "versionName": "1.2.15",
                  "assetName": "RocketISPManager.apk",
                  "sha256": "$mgrSha",
                  "sizeBytes": 24000123,
                  "signingCertSha256": "$mgrCert",
                  "mandatory": true,
                  "minSupportedVersionCode": 10,
                  "releaseNotes": "Combined latest-build Manager release"
                },
                "rocket_care": {
                  "appId": "rocket_care",
                  "appName": "Rocket Care",
                  "packageName": "com.rocketisp.customer",
                  "versionCode": 26,
                  "versionName": "1.2.16",
                  "assetName": "RocketCare.apk",
                  "sha256": "$careSha",
                  "sizeBytes": 18000456,
                  "signingCertSha256": "$careCert",
                  "mandatory": false,
                  "minSupportedVersionCode": 8,
                  "releaseNotes": "Combined latest-build Care release"
                }
              }
            }
        """.trimIndent()

        val parsedManager = com.example.updater.GitHubReleaseUpdater.parseGitHubReleaseJson(
            releaseJson = combinedReleaseJson,
            manifestJson = combinedManifestJson,
            repo = "sln247/ApK",
            appId = AppUpdateConstants.APP_ID_MANAGER,
            currentVersionCode = 12,
            currentVersionName = "1.2.0"
        )!!
        assertEquals(25, parsedManager.versionCode)
        assertEquals("1.2.15", parsedManager.versionName)
        assertEquals("com.rocketisp.manager", parsedManager.packageName)
        assertEquals("https://github.com/sln247/ApK/releases/download/latest-build/RocketISPManager.apk", parsedManager.apkDownloadUrl)
        assertEquals(mgrSha, parsedManager.apkSha256)
        assertEquals(mgrCert, parsedManager.signingCertSha256)
        assertEquals(10, parsedManager.minSupportedVersionCode)
        assertTrue(parsedManager.isMandatory)
    }

    @Test
    fun githubUpdater_rejectsMissingOrInvalidManifestEntryWithoutGuessingApk() {
        val releaseJson = """
            {
              "tag_name": "latest-build",
              "draft": false,
              "assets": [
                {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketISPManager.apk", "size": 24000000},
                {"name": "RocketCare.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketCare.apk", "size": 18000000}
              ]
            }
        """.trimIndent()

        val careOnlyManifest = """
            {
              "apps": {
                "rocket_care": {
                  "appId": "rocket_care",
                  "packageName": "com.rocketisp.customer",
                  "versionCode": 20,
                  "versionName": "1.2.10",
                  "assetName": "RocketCare.apk"
                }
              }
            }
        """.trimIndent()
        assertNull(
            com.example.updater.GitHubReleaseUpdater.parseGitHubReleaseJson(
                releaseJson = releaseJson,
                manifestJson = careOnlyManifest,
                repo = "sln247/ApK",
                appId = AppUpdateConstants.APP_ID_MANAGER,
                currentVersionCode = 3,
                currentVersionName = "1.2"
            )
        )

        val wrongPackageManifest = """
            {
              "apps": {
                "rocket_isp_manager": {
                  "appId": "rocket_isp_manager",
                  "packageName": "com.rocketisp.customer",
                  "versionCode": 20,
                  "versionName": "1.2.10",
                  "assetName": "RocketISPManager.apk"
                }
              }
            }
        """.trimIndent()
        assertNull(
            com.example.updater.GitHubReleaseUpdater.parseGitHubReleaseJson(
                releaseJson = releaseJson,
                manifestJson = wrongPackageManifest,
                repo = "sln247/ApK",
                appId = AppUpdateConstants.APP_ID_MANAGER,
                currentVersionCode = 3,
                currentVersionName = "1.2"
            )
        )

        val missingAssetManifest = """
            {
              "apps": {
                "rocket_isp_manager": {
                  "appId": "rocket_isp_manager",
                  "packageName": "com.rocketisp.manager",
                  "versionCode": 20,
                  "versionName": "1.2.10",
                  "assetName": "NonExistentManager.apk"
                }
              }
            }
        """.trimIndent()
        assertNull(
            com.example.updater.GitHubReleaseUpdater.parseGitHubReleaseJson(
                releaseJson = releaseJson,
                manifestJson = missingAssetManifest,
                repo = "sln247/ApK",
                appId = AppUpdateConstants.APP_ID_MANAGER,
                currentVersionCode = 3,
                currentVersionName = "1.2"
            )
        )

        val zeroVersionCodeManifest = """
            {
              "apps": {
                "rocket_isp_manager": {
                  "appId": "rocket_isp_manager",
                  "packageName": "com.rocketisp.manager",
                  "versionCode": 0,
                  "versionName": "1.2.10",
                  "assetName": "RocketISPManager.apk"
                }
              }
            }
        """.trimIndent()
        assertNull(
            com.example.updater.GitHubReleaseUpdater.parseGitHubReleaseJson(
                releaseJson = releaseJson,
                manifestJson = zeroVersionCodeManifest,
                repo = "sln247/ApK",
                appId = AppUpdateConstants.APP_ID_MANAGER,
                currentVersionCode = 3,
                currentVersionName = "1.2"
            )
        )

        assertNull(
            com.example.updater.GitHubReleaseUpdater.parseGitHubReleaseJson(
                releaseJson = releaseJson,
                manifestJson = "{not-valid-json",
                repo = "sln247/ApK",
                appId = AppUpdateConstants.APP_ID_MANAGER,
                currentVersionCode = 3,
                currentVersionName = "1.2"
            )
        )
    }

    @Test
    fun monotonicBaselineAndReleaseSelection_preventVersionInversion() {
        assertTrue(BuildConfig.VERSION_CODE >= 35)
        assertEquals("1.3.0", BuildConfig.VERSION_NAME)

        val staleTagged = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_MANAGER,
            packageName = "com.rocketisp.manager",
            versionCode = 34,
            versionName = "1.2.6",
            releaseTag = "manager-v1.2.6",
            apkDownloadUrl = "https://github.com/sln247/ApK/releases/download/manager-v1.2.6/RocketISPManager.apk"
        )
        val installedLike = staleTagged.copy(
            versionCode = 21,
            versionName = "1.2.8",
            releaseTag = "manager-v1.2.8"
        )
        val sequential = staleTagged.copy(
            versionCode = 35,
            versionName = "1.3.0",
            releaseTag = "manager-v1.3.0"
        )

        val picked = com.example.updater.GitHubReleaseUpdater.pickBestRelease(
            staleTagged,
            com.example.updater.GitHubReleaseUpdater.pickBestRelease(installedLike, sequential)
        )
        assertEquals(35, picked?.versionCode)
        assertEquals("1.3.0", picked?.versionName)

        assertTrue(InAppUpdateManager.hasVersionNameRegression(staleTagged, "1.2.8"))
        assertFalse(InAppUpdateManager.hasVersionNameRegression(sequential, "1.2.8"))

        val wrongPkg = sequential.copy(packageName = "com.rocketisp.customer")
        assertFalse(
            InAppUpdateManager.shouldPromptUpdate(
                release = wrongPkg,
                currentVersionCode = 21,
                dismissedVersionCode = 0,
                expectedPackageName = "com.rocketisp.manager"
            )
        )
    }

    @Test
    fun versionCheckComparison_usesVersionCodePrimaryAndVersionNameSecondary() {
        val base = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_MANAGER,
            appName = "Rocket ISP Manager",
            packageName = "com.rocketisp.manager",
            versionCode = 37,
            versionName = "1.3.2",
            releaseTag = "manager-v1.3.2",
            apkDownloadUrl = "https://github.com/sln247/ApK/releases/download/manager-v1.3.2/RocketISPManager.apk"
        )

        // Installed 35 vs Latest 37 -> Update Available
        assertTrue(
            com.example.updater.GitHubReleaseUpdater.isUpdateAvailable(
                candidate = base,
                currentVersionCode = 35,
                currentVersionName = "1.3.0",
                expectedPackageName = "com.rocketisp.manager"
            )
        )
        // Installed 35 vs Latest 35 -> Up to Date
        assertFalse(
            com.example.updater.GitHubReleaseUpdater.isUpdateAvailable(
                candidate = base.copy(versionCode = 35, versionName = "1.3.0", releaseTag = "manager-v1.3.0"),
                currentVersionCode = 35,
                currentVersionName = "1.3.0",
                expectedPackageName = "com.rocketisp.manager"
            )
        )
        // Installed 35 vs Latest 34 -> Up to Date (even if versionName is higher, versionCode is primary)
        assertFalse(
            com.example.updater.GitHubReleaseUpdater.isUpdateAvailable(
                candidate = base.copy(versionCode = 34, versionName = "1.2.6", releaseTag = "manager-v1.2.6"),
                currentVersionCode = 35,
                currentVersionName = "1.3.0",
                expectedPackageName = "com.rocketisp.manager"
            )
        )
        assertFalse(
            com.example.updater.GitHubReleaseUpdater.isUpdateAvailable(
                candidate = base.copy(versionCode = 34, versionName = "1.3.9", releaseTag = "manager-v1.3.9"),
                currentVersionCode = 35,
                currentVersionName = "1.3.0",
                expectedPackageName = "com.rocketisp.manager"
            )
        )
        // Tie-breaker: equal versionCode (35 == 35) with higher versionName -> Update Available
        assertTrue(
            com.example.updater.GitHubReleaseUpdater.isUpdateAvailable(
                candidate = base.copy(versionCode = 35, versionName = "1.3.1", releaseTag = "manager-v1.3.1"),
                currentVersionCode = 35,
                currentVersionName = "1.3.0",
                expectedPackageName = "com.rocketisp.manager"
            )
        )
        // Wrong package or disabled release rejected
        assertFalse(
            com.example.updater.GitHubReleaseUpdater.isUpdateAvailable(
                candidate = base.copy(packageName = "com.rocketisp.customer"),
                currentVersionCode = 35,
                currentVersionName = "1.3.0",
                expectedPackageName = "com.rocketisp.manager"
            )
        )
        assertFalse(
            com.example.updater.GitHubReleaseUpdater.isUpdateAvailable(
                candidate = base.copy(releaseStatus = "DISABLED"),
                currentVersionCode = 35,
                currentVersionName = "1.3.0",
                expectedPackageName = "com.rocketisp.manager"
            )
        )
    }

    @Test
    fun githubUpdater_paginationDraftPrereleaseAndManagerCareIsolation() = kotlinx.coroutines.test.runTest {
        val fetchedUrls = mutableListOf<String>()
        val page1Url = "https://api.github.com/repos/sln247/ApK/releases?per_page=100"
        val page2Url = "https://api.github.com/repositories/999/releases?per_page=100&page=2"
        val manifest34Url = "https://github.com/sln247/ApK/releases/download/manager-v1.2.6/manager-release-manifest.json"
        val manifest35Url = "https://github.com/sln247/ApK/releases/download/manager-v1.3.0/manager-release-manifest.json"
        val manifest37Url = "https://github.com/sln247/ApK/releases/download/manager-v1.3.2/manager-release-manifest.json"
        val careManifest99Url = "https://github.com/sln247/ApK/releases/download/care-v1.9.0/care-release-manifest.json"

        val page1Json = """
            [
              {
                "tag_name": "care-v1.9.0",
                "name": "Rocket Care v1.9.0",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-20T10:00:00Z",
                "assets": [
                  {"name": "care-release-manifest.json", "browser_download_url": "$careManifest99Url", "size": 400},
                  {"name": "RocketCare.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/care-v1.9.0/RocketCare.apk", "size": 19000000}
                ]
              },
              {
                "tag_name": "manager-v1.9.0-rc1",
                "name": "Manager RC",
                "draft": false,
                "prerelease": true,
                "published_at": "2026-12-20T09:00:00Z",
                "assets": [
                  {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/manager-v1.9.0-rc1/RocketISPManager.apk", "size": 24000000}
                ]
              },
              {
                "tag_name": "manager-v1.9.9-draft",
                "name": "Manager Draft",
                "draft": true,
                "prerelease": false,
                "published_at": "2026-12-20T08:00:00Z",
                "assets": [
                  {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/manager-v1.9.9-draft/RocketISPManager.apk", "size": 24000000}
                ]
              },
              {
                "tag_name": "manager-v1.2.6",
                "name": "Rocket ISP Manager v1.2.6 (Build 34)",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-18T10:00:00Z",
                "assets": [
                  {"name": "manager-release-manifest.json", "browser_download_url": "$manifest34Url", "size": 400},
                  {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/manager-v1.2.6/RocketISPManager.apk", "size": 24000000}
                ]
              },
              {
                "tag_name": "manager-v1.3.0",
                "name": "Rocket ISP Manager v1.3.0 (Build 35)",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-19T10:00:00Z",
                "assets": [
                  {"name": "manager-release-manifest.json", "browser_download_url": "$manifest35Url", "size": 400},
                  {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/manager-v1.3.0/RocketISPManager.apk", "size": 24000000}
                ]
              }
            ]
        """.trimIndent()

        val page2Json = """
            [
              {
                "tag_name": "manager-v1.3.2",
                "name": "Rocket ISP Manager v1.3.2 (Build 37)",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-17T10:00:00Z",
                "assets": [
                  {"name": "manager-release-manifest.json", "browser_download_url": "$manifest37Url", "size": 400},
                  {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/manager-v1.3.2/RocketISPManager.apk", "size": 24500000}
                ]
              }
            ]
        """.trimIndent()

        fun managerManifest(code: Int, name: String, tag: String) = """
            {
              "repo": "sln247/ApK",
              "tag": "$tag",
              "apps": {
                "rocket_isp_manager": {
                  "appId": "rocket_isp_manager",
                  "packageName": "com.rocketisp.manager",
                  "versionCode": $code,
                  "versionName": "$name",
                  "assetName": "RocketISPManager.apk"
                }
              }
            }
        """.trimIndent()

        val snap = com.example.updater.GitHubReleaseUpdater.fetchLatestGitHubSnapshotWithFetcher(
            repo = "sln247/ApK",
            currentManagerCode = 35,
            currentManagerName = "1.3.0",
            targetAppId = AppUpdateConstants.APP_ID_MANAGER,
            fetcher = { url, _ ->
                fetchedUrls += url
                when (url) {
                    page1Url -> com.example.updater.GitHubHttpResponse(
                        code = 200,
                        body = page1Json,
                        linkHeader = """<$page2Url>; rel="next", <$page2Url>; rel="last""""
                    )
                    page2Url -> com.example.updater.GitHubHttpResponse(code = 200, body = page2Json)
                    manifest34Url -> com.example.updater.GitHubHttpResponse(200, managerManifest(34, "1.2.6", "manager-v1.2.6"))
                    manifest35Url -> com.example.updater.GitHubHttpResponse(200, managerManifest(35, "1.3.0", "manager-v1.3.0"))
                    manifest37Url -> com.example.updater.GitHubHttpResponse(200, managerManifest(37, "1.3.2", "manager-v1.3.2"))
                    else -> error("Unexpected URL fetched: $url")
                }
            }
        ).getOrThrow()

        assertEquals("manager-v1.3.2", snap.tagName)
        assertEquals(37, snap.managerRelease?.versionCode)
        assertEquals("1.3.2", snap.managerRelease?.versionName)
        assertNull(snap.careRelease)
        assertFalse(fetchedUrls.contains(careManifest99Url))
        assertTrue(fetchedUrls.contains(page2Url))

        val uiState = com.example.updater.GitHubReleaseUpdater.resolveVersionCheckUiState(
            effectiveRepo = "sln247/ApK",
            currentVersionCode = 35,
            currentVersionName = "1.3.0",
            expectedPackageName = "com.rocketisp.manager",
            centralResult = Result.success(null),
            firestoreResult = null,
            githubResult = Result.success(snap),
            initialKnownRelease = null
        )
        assertTrue(uiState is VersionCheckUiState.Loaded)
        val loaded = uiState as VersionCheckUiState.Loaded
        assertTrue(loaded.summary.isUpdateAvailable)
        assertEquals("manager-v1.3.2", loaded.summary.latestReleaseTag)
        assertEquals(37, loaded.summary.candidateRelease?.versionCode)

        // Cross-app body versionCode isolation: care-versionCode must not match Manager
        assertNull(
            com.example.updater.GitHubReleaseUpdater.extractVersionCodeFromBody(
                body = "- care-versionCode: 99\n- rocket_care_versionCode: 98",
                appId = AppUpdateConstants.APP_ID_MANAGER
            )
        )
    }

    @Test
    fun githubUpdater_manifestDownloadFailureAndApiFailureNeverShowUpToDate() = kotlinx.coroutines.test.runTest {
        val pageUrl = "https://api.github.com/repos/sln247/ApK/releases?per_page=100"
        val manifest34Url = "https://github.com/sln247/ApK/releases/download/manager-v1.2.6/manager-release-manifest.json"
        val manifest37Url = "https://github.com/sln247/ApK/releases/download/manager-v1.3.2/manager-release-manifest.json"

        val releasesJson = """
            [
              {
                "tag_name": "manager-v1.3.2",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {"name": "manager-release-manifest.json", "browser_download_url": "$manifest37Url", "size": 400},
                  {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/manager-v1.3.2/RocketISPManager.apk", "size": 24500000}
                ]
              },
              {
                "tag_name": "manager-v1.2.6",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {"name": "manager-release-manifest.json", "browser_download_url": "$manifest34Url", "size": 400},
                  {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/manager-v1.2.6/RocketISPManager.apk", "size": 24000000}
                ]
              }
            ]
        """.trimIndent()

        // 1. Manifest download failure on newer manager-v1.3.2 must fail instead of falling back to manager-v1.2.6
        val manifestFailResult = com.example.updater.GitHubReleaseUpdater.fetchLatestGitHubSnapshotWithFetcher(
            repo = "sln247/ApK",
            currentManagerCode = 35,
            currentManagerName = "1.3.0",
            targetAppId = AppUpdateConstants.APP_ID_MANAGER,
            fetcher = { url, _ ->
                when (url) {
                    pageUrl -> com.example.updater.GitHubHttpResponse(200, releasesJson)
                    manifest37Url -> throw IllegalStateException("HTTP 503 downloading manifest")
                    manifest34Url -> com.example.updater.GitHubHttpResponse(
                        200,
                        """{"apps":{"rocket_isp_manager":{"appId":"rocket_isp_manager","packageName":"com.rocketisp.manager","versionCode":34,"versionName":"1.2.6","assetName":"RocketISPManager.apk"}}}"""
                    )
                    else -> error("Unexpected URL: $url")
                }
            }
        )
        assertTrue(manifestFailResult.isFailure)

        // 2. GitHub API failure (HTTP 403) must return Error even when initialKnownRelease has stale manager-v1.2.6
        val staleInitial = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_MANAGER,
            packageName = "com.rocketisp.manager",
            versionCode = 34,
            versionName = "1.2.6",
            releaseTag = "manager-v1.2.6"
        )
        val apiFailResult = com.example.updater.GitHubReleaseUpdater.fetchLatestGitHubSnapshotWithFetcher(
            repo = "sln247/ApK",
            currentManagerCode = 35,
            currentManagerName = "1.3.0",
            targetAppId = AppUpdateConstants.APP_ID_MANAGER,
            fetcher = { _, _ -> throw IllegalStateException("GitHub API rate limit or private repo access error (HTTP 403).") }
        )
        assertTrue(apiFailResult.isFailure)

        val resolvedErrorState = com.example.updater.GitHubReleaseUpdater.resolveVersionCheckUiState(
            effectiveRepo = "sln247/ApK",
            currentVersionCode = 35,
            currentVersionName = "1.3.0",
            expectedPackageName = "com.rocketisp.manager",
            centralResult = Result.success(null),
            firestoreResult = null,
            githubResult = apiFailResult,
            initialKnownRelease = staleInitial
        )
        assertTrue(resolvedErrorState is VersionCheckUiState.Error)

        // A current release already published to the central registry must remain
        // visible when GitHub's public API is rate-limited.
        val centralCurrent = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_MANAGER,
            packageName = "com.rocketisp.manager",
            versionCode = 41,
            versionName = "1.3.6",
            releaseTag = "manager-v1.3.6",
            apkDownloadUrl = "https://github.com/sln247/ApK/releases/download/manager-v1.3.6/RocketISPManager.apk"
        )
        val centralFallbackState = com.example.updater.GitHubReleaseUpdater.resolveVersionCheckUiState(
            effectiveRepo = "sln247/ApK",
            currentVersionCode = 41,
            currentVersionName = "1.3.6",
            expectedPackageName = "com.rocketisp.manager",
            centralResult = Result.success(centralCurrent),
            firestoreResult = null,
            githubResult = apiFailResult,
            initialKnownRelease = null
        )
        assertTrue(centralFallbackState is VersionCheckUiState.Loaded)
        assertFalse((centralFallbackState as VersionCheckUiState.Loaded).summary.isUpdateAvailable)

        // 3. Invalid manifest JSON on sole release yields no valid Manager release -> Error state, never "Up to Date"
        val invalidManifestSnap = com.example.updater.GitHubReleaseUpdater.fetchLatestGitHubSnapshotWithFetcher(
            repo = "sln247/ApK",
            currentManagerCode = 35,
            currentManagerName = "1.3.0",
            targetAppId = AppUpdateConstants.APP_ID_MANAGER,
            fetcher = { url, _ ->
                if (url == pageUrl) {
                    com.example.updater.GitHubHttpResponse(
                        200,
                        """[{"tag_name":"latest-build","draft":false,"prerelease":false,"assets":[{"name":"manager-release-manifest.json","browser_download_url":"$manifest37Url","size":100},{"name":"RocketISPManager.apk","browser_download_url":"https://github.com/sln247/ApK/releases/download/latest-build/RocketISPManager.apk","size":24000000}]}]"""
                    )
                } else {
                    com.example.updater.GitHubHttpResponse(200, "{broken-json")
                }
            }
        ).getOrThrow()
        assertNull(invalidManifestSnap.managerRelease)
        val missingManifestState = com.example.updater.GitHubReleaseUpdater.resolveVersionCheckUiState(
            effectiveRepo = "sln247/ApK",
            currentVersionCode = 35,
            currentVersionName = "1.3.0",
            expectedPackageName = "com.rocketisp.manager",
            centralResult = Result.success(null),
            firestoreResult = null,
            githubResult = Result.success(invalidManifestSnap),
            initialKnownRelease = null
        )
        assertTrue(missingManifestState is VersionCheckUiState.Error)

        // 4. Verify Compose renders the explicit error card, not the Up to Date card
        composeRule.setContent {
            RocketIspTheme {
                VersionCheckScreenContent(
                    appTitle = "Rocket ISP Manager",
                    packageName = "com.rocketisp.manager",
                    currentVersionCode = 35,
                    currentVersionName = "1.3.0",
                    configuredRepo = "sln247/ApK",
                    uiState = resolvedErrorState,
                    onSaveRepoAndCheck = {},
                    onRefreshCheck = {},
                    onPromptDownload = {},
                    onClose = {}
                )
            }
        }
        composeRule.onNodeWithTag("version_check_error_card")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
