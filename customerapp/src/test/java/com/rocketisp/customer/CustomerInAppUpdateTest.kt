package com.rocketisp.customer

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.rocketisp.customer.ui.theme.RocketCareTheme
import com.rocketisp.customer.updater.AppReleaseInfo
import com.rocketisp.customer.updater.AppUpdateConstants
import com.rocketisp.customer.updater.InAppUpdateDialog
import com.rocketisp.customer.updater.InAppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.rocketisp.customer.ui.CustomerLoginContent
import com.rocketisp.customer.ui.CustomerLoginUiState
import com.rocketisp.customer.updater.GitHubReleaseUpdater
import com.rocketisp.customer.updater.VersionCheckScreenContent
import com.rocketisp.customer.updater.VersionCheckSummary
import com.rocketisp.customer.updater.VersionCheckUiState

@RunWith(RobolectricTestRunner::class)
class CustomerInAppUpdateTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shouldPromptUpdate_handlesOptionalAndMandatoryReleases() {
        val release = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_CARE,
            appName = "Rocket Care",
            versionCode = 3,
            versionName = "1.2",
            isMandatory = false
        )
        assertTrue(InAppUpdateManager.shouldPromptUpdate(release, currentVersionCode = 1, dismissedVersionCode = 0))
        assertFalse(InAppUpdateManager.shouldPromptUpdate(release, currentVersionCode = 3, dismissedVersionCode = 0))
        assertFalse(InAppUpdateManager.shouldPromptUpdate(release, currentVersionCode = 2, dismissedVersionCode = 3))

        val forced = release.copy(isMandatory = true)
        assertTrue(InAppUpdateManager.shouldPromptUpdate(forced, currentVersionCode = 2, dismissedVersionCode = 3))
    }

    @Test
    fun settingsIntentAndFormatting_matchCustomerPackage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = InAppUpdateManager.buildUnknownSourcesSettingsIntent(context)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
        assertEquals("package:${context.packageName}", intent.data?.toString())
        assertEquals("chunk_0012", InAppUpdateManager.formatChunkDocId(12))
    }

    @Test
    fun mandatoryUpdateDialog_hidesLaterButtonAndShowsInstallCta() {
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
        val app = FirebaseApp.getInstance()
        val db = FirebaseFirestore.getInstance(app)
        val mandatory = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_CARE,
            appName = "Rocket Care",
            packageName = "com.rocketisp.customer",
            versionCode = 3,
            versionName = "1.2",
            releaseNotes = "Important billing security update",
            apkSizeBytes = 12_582_912L,
            isMandatory = true
        )

        composeRule.setContent {
            RocketCareTheme(darkTheme = true) {
                InAppUpdateDialog(
                    release = mandatory,
                    currentVersionName = "1.1",
                    currentVersionCode = 2,
                    firestore = db,
                    onShowMessage = {},
                    onDismissLater = {}
                )
            }
        }

        composeRule.onNodeWithTag("in_app_update_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("updater_download_button").assertIsDisplayed()
        composeRule.onNodeWithTag("updater_later_button").assertDoesNotExist()
    }

    @Test
    fun v2InstalledApp_receivesPopupForNewlyBuiltV3Release() {
        val release = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_CARE,
            appName = "Rocket Care",
            packageName = "com.rocketisp.customer",
            versionCode = BuildConfig.VERSION_CODE,
            versionName = BuildConfig.VERSION_NAME,
            isMandatory = false
        )
        assertEquals(37, BuildConfig.VERSION_CODE)
        assertEquals("1.3.0", BuildConfig.VERSION_NAME)
        assertTrue(InAppUpdateManager.shouldPromptUpdate(release, currentVersionCode = 36, dismissedVersionCode = 0))
    }

    @Test
    fun githubReleaseParser_extractsRocketCareManifestAndFallbackAssets() {
        assertEquals("rocketisp/apps", GitHubReleaseUpdater.normalizeGitHubRepo("https://github.com/rocketisp/apps.git"))
        assertEquals("rocketisp/apps", GitHubReleaseUpdater.normalizeGitHubRepo("gh:rocketisp/apps"))

        val releaseJson = """
            {
              "tag_name": "v1.3",
              "name": "Rocket ISP v1.3",
              "draft": false,
              "body": "Bug fixes and automatic diagnostics.",
              "assets": [
                {"name": "RocketISP-Manager.apk", "browser_download_url": "https://github.com/rocketisp/apps/releases/download/v1.3/RocketISP-Manager.apk", "size": 22000000},
                {"name": "RocketCare.apk", "browser_download_url": "https://github.com/rocketisp/apps/releases/download/v1.3/RocketCare.apk", "size": 18000000},
                {"name": "release-manifest.json", "browser_download_url": "https://github.com/rocketisp/apps/releases/download/v1.3/release-manifest.json", "size": 900}
              ]
            }
        """.trimIndent()
        val manifestJson = """
            {
              "apps": {
                "rocket_care": {
                  "appId": "rocket_care",
                  "appName": "Rocket Care",
                  "packageName": "com.rocketisp.customer",
                  "versionCode": 14,
                  "versionName": "1.3",
                  "assetName": "RocketCare.apk",
                  "sha256": "${"a".repeat(64)}",
                  "sizeBytes": 18000123,
                  "mandatory": true,
                  "releaseNotes": "Auto GitHub update ready"
                }
              }
            }
        """.trimIndent()

        val parsedManifest = GitHubReleaseUpdater.parseGitHubReleaseJson(
            releaseJson = releaseJson,
            manifestJson = manifestJson,
            repo = "rocketisp/apps",
            appId = AppUpdateConstants.APP_ID_CARE,
            currentVersionCode = 3,
            currentVersionName = "1.2"
        )!!
        assertEquals(14, parsedManifest.versionCode)
        assertEquals("1.3", parsedManifest.versionName)
        assertEquals(AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS, parsedManifest.deliveryMode)
        assertEquals("gh:rocketisp/apps", parsedManifest.packageBundleId)
        assertEquals("https://github.com/rocketisp/apps/releases/download/v1.3/RocketCare.apk", parsedManifest.apkDownloadUrl)
        assertTrue(parsedManifest.isMandatory)

        // Fallback without release-manifest.json bumps above currentVersionCode when tag semver > currentVersionName
        val parsedFallback = GitHubReleaseUpdater.parseGitHubReleaseJson(
            releaseJson = releaseJson,
            manifestJson = null,
            repo = "rocketisp/apps",
            appId = AppUpdateConstants.APP_ID_CARE,
            currentVersionCode = 3,
            currentVersionName = "1.2"
        )!!
        assertEquals(4, parsedFallback.versionCode)
        assertEquals("1.3", parsedFallback.versionName)
        assertEquals("https://github.com/rocketisp/apps/releases/download/v1.3/RocketCare.apk", parsedFallback.apkDownloadUrl)
    }

    @Test
    fun loginScreen_exposesCheckUpdatesButtonBeforeSignIn() {
        var clicked = false
        composeRule.setContent {
            RocketCareTheme(darkTheme = true) {
                CustomerLoginContent(
                    uiState = CustomerLoginUiState(),
                    isAutoSigningIn = false,
                    connectedEmail = null,
                    isCloudConnected = false,
                    ispName = "Rocket ISP",
                    supportNotice = null,
                    onUsernameChange = {},
                    onClearUsername = {},
                    onPasswordChange = {},
                    onTogglePasswordVisibility = {},
                    onSubmit = {},
                    onGoogleSignInClick = {},
                    onSwitchAccountClick = {},
                    hasAppUpdateAvailable = true,
                    onCheckAppUpdate = { clicked = true }
                )
            }
        }
        composeRule.onNodeWithTag("customer_login_check_update_button").assertIsDisplayed().performClick()
        assertTrue(clicked)
    }

    @Test
    fun centralUpdateParser_enforcesMinSupportedDisabledAndSignatureChecks() {
        val centralJson = """
            {
              "ok": true,
              "available": true,
              "releaseStatus": "ACTIVE",
              "release": {
                "appId": "rocket_care",
                "appName": "Rocket Care",
                "packageName": "com.rocketisp.customer",
                "versionCode": 9,
                "versionName": "1.5.0",
                "releaseTag": "care-v1.5.0",
                "apkDownloadUrl": "https://github.com/rocketisp/apps/releases/download/care-v1.5.0/RocketCare.apk",
                "apkSha256": "${"a".repeat(64)}",
                "signingCertSha256": "${"b".repeat(64)}",
                "apkSizeBytes": 18000000,
                "mandatory": false,
                "minSupportedVersionCode": 5,
                "releaseStatus": "ACTIVE",
                "deliveryMode": "DIRECT_HTTPS"
              }
            }
        """.trimIndent()
        val parsed = InAppUpdateManager.parseCentralUpdateJson(centralJson, AppUpdateConstants.APP_ID_CARE)!!
        assertEquals("care-v1.5.0", parsed.releaseTag)
        assertEquals(5, parsed.minSupportedVersionCode)
        assertTrue(InAppUpdateManager.isEffectiveMandatory(parsed, currentVersionCode = 4))
        assertFalse(InAppUpdateManager.isEffectiveMandatory(parsed, currentVersionCode = 5))
        assertTrue(InAppUpdateManager.shouldPromptUpdate(parsed, currentVersionCode = 4, dismissedVersionCode = 9))
        assertFalse(InAppUpdateManager.shouldPromptUpdate(parsed, currentVersionCode = 6, dismissedVersionCode = 9))

        val disabled = parsed.copy(releaseStatus = "DISABLED")
        assertFalse(InAppUpdateManager.shouldPromptUpdate(disabled, currentVersionCode = 1, dismissedVersionCode = 0))
        assertEquals("1.5.0", GitHubReleaseUpdater.extractVersionNameFromTag("care-v1.5.0"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val corruptApk = java.io.File.createTempFile("bad_care_", ".apk").apply {
            writeText("invalid-apk")
            deleteOnExit()
        }
        val verifyRes = InAppUpdateManager.verifyDownloadedApkPackageAndSignature(
            context = context,
            apkFile = corruptApk,
            expectedPackageName = "com.rocketisp.customer",
            expectedCertSha256 = "b".repeat(64)
        )
        assertTrue(verifyRes.isFailure)
    }

    @Test
    fun versionCheckScreen_displaysLatestGitHubTagAndPromptsDownloadForCustomer() {
        val candidate = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_CARE,
            appName = "Rocket Care",
            packageName = "com.rocketisp.customer",
            versionCode = 17,
            versionName = "1.7.0",
            releaseTag = "care-v1.7.0",
            releaseNotes = "Self-service bill receipt & diagnostics",
            apkDownloadUrl = "https://github.com/rocketisp/apps/releases/download/care-v1.7.0/RocketCare.apk",
            apkSizeBytes = 16_000_000L,
            isMandatory = false
        )
        var promptedRelease: AppReleaseInfo? = null
        composeRule.setContent {
            RocketCareTheme(darkTheme = false) {
                VersionCheckScreenContent(
                    appTitle = "Rocket Care",
                    packageName = "com.rocketisp.customer",
                    currentVersionCode = 3,
                    currentVersionName = "1.2",
                    configuredRepo = "rocketisp/apps",
                    uiState = VersionCheckUiState.Loaded(
                        VersionCheckSummary(
                            configuredRepo = "rocketisp/apps",
                            latestReleaseTag = "care-v1.7.0",
                            releaseTitle = "Rocket Care v1.7.0",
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
        composeRule.onNodeWithTag("version_check_update_available_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("version_check_latest_tag")
            .assertTextContains("care-v1.7.0", substring = true)
        composeRule.onNodeWithTag("version_check_download_button")
            .performScrollTo()
            .performClick()
        assertEquals(candidate, promptedRelease)
    }

    @Test
    fun githubUpdater_selectsCareManifestAndCombinedManifestWithoutManagerShadowing() {
        val multiManifestReleaseJson = """
            {
              "tag_name": "latest-build",
              "draft": false,
              "assets": [
                {"name": "manager-release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/manager-release-manifest.json", "size": 520},
                {"name": "care-release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/care-release-manifest.json", "size": 512},
                {"name": "release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/release-manifest.json", "size": 1024},
                {"name": "RocketCare.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketCare.apk", "size": 18000000}
              ]
            }
        """.trimIndent()
        assertEquals(
            "https://github.com/sln247/ApK/releases/download/latest-build/care-release-manifest.json",
            GitHubReleaseUpdater.findManifestAssetUrl(
                multiManifestReleaseJson,
                AppUpdateConstants.APP_ID_CARE
            )
        )

        val managerThenCombinedReleaseJson = """
            {
              "tag_name": "latest-build",
              "draft": false,
              "assets": [
                {"name": "manager-release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/manager-release-manifest.json", "size": 520},
                {"name": "release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/release-manifest.json", "size": 1024},
                {"name": "RocketCare.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketCare.apk", "size": 18000000},
                {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketISPManager.apk", "size": 24000000}
              ]
            }
        """.trimIndent()
        assertEquals(
            "https://github.com/sln247/ApK/releases/download/latest-build/release-manifest.json",
            GitHubReleaseUpdater.findManifestAssetUrl(
                managerThenCombinedReleaseJson,
                AppUpdateConstants.APP_ID_CARE
            )
        )

        val managerOnlyManifestReleaseJson = """
            {
              "tag_name": "manager-v1.5.0",
              "draft": false,
              "assets": [
                {"name": "manager-release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/manager-v1.5.0/manager-release-manifest.json", "size": 520},
                {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/manager-v1.5.0/RocketISPManager.apk", "size": 24000000}
              ]
            }
        """.trimIndent()
        assertNull(
            GitHubReleaseUpdater.findManifestAssetUrl(
                managerOnlyManifestReleaseJson,
                AppUpdateConstants.APP_ID_CARE
            )
        )

        val careSha = "5".repeat(64)
        val careCert = "6".repeat(64)
        val combinedManifest = """
            {
              "repo": "sln247/ApK",
              "tag": "latest-build",
              "apps": {
                "rocket_isp_manager": {
                  "appId": "rocket_isp_manager",
                  "packageName": "com.rocketisp.manager",
                  "versionCode": 25,
                  "versionName": "1.2.15",
                  "assetName": "RocketISPManager.apk"
                },
                "rocket_care": {
                  "appId": "rocket_care",
                  "appName": "Rocket Care",
                  "packageName": "com.rocketisp.customer",
                  "versionCode": 27,
                  "versionName": "1.2.17",
                  "assetName": "RocketCare.apk",
                  "sha256": "$careSha",
                  "sizeBytes": 18000789,
                  "signingCertSha256": "$careCert",
                  "mandatory": false,
                  "minSupportedVersionCode": 11,
                  "releaseNotes": "Combined latest-build Care release"
                }
              }
            }
        """.trimIndent()

        val parsedCare = GitHubReleaseUpdater.parseGitHubReleaseJson(
            releaseJson = managerThenCombinedReleaseJson,
            manifestJson = combinedManifest,
            repo = "sln247/ApK",
            appId = AppUpdateConstants.APP_ID_CARE,
            currentVersionCode = 12,
            currentVersionName = "1.2.0"
        )!!
        assertEquals(27, parsedCare.versionCode)
        assertEquals("1.2.17", parsedCare.versionName)
        assertEquals("com.rocketisp.customer", parsedCare.packageName)
        assertEquals("https://github.com/sln247/ApK/releases/download/latest-build/RocketCare.apk", parsedCare.apkDownloadUrl)
        assertEquals(careSha, parsedCare.apkSha256)
        assertEquals(careCert, parsedCare.signingCertSha256)
        assertEquals(11, parsedCare.minSupportedVersionCode)
    }

    @Test
    fun githubUpdater_rejectsMissingOrInvalidCareManifestEntries() {
        val releaseJson = """
            {
              "tag_name": "latest-build",
              "draft": false,
              "assets": [
                {"name": "RocketCare.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketCare.apk", "size": 18000000},
                {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/latest-build/RocketISPManager.apk", "size": 24000000}
              ]
            }
        """.trimIndent()

        val managerOnlyManifest = """
            {
              "apps": {
                "rocket_isp_manager": {
                  "appId": "rocket_isp_manager",
                  "packageName": "com.rocketisp.manager",
                  "versionCode": 25,
                  "versionName": "1.2.15",
                  "assetName": "RocketISPManager.apk"
                }
              }
            }
        """.trimIndent()
        assertNull(
            GitHubReleaseUpdater.parseGitHubReleaseJson(
                releaseJson = releaseJson,
                manifestJson = managerOnlyManifest,
                repo = "sln247/ApK",
                appId = AppUpdateConstants.APP_ID_CARE,
                currentVersionCode = 3,
                currentVersionName = "1.2"
            )
        )

        val missingApkManifest = """
            {
              "apps": {
                "rocket_care": {
                  "appId": "rocket_care",
                  "packageName": "com.rocketisp.customer",
                  "versionCode": 25,
                  "versionName": "1.2.15",
                  "assetName": "MissingCare.apk"
                }
              }
            }
        """.trimIndent()
        assertNull(
            GitHubReleaseUpdater.parseGitHubReleaseJson(
                releaseJson = releaseJson,
                manifestJson = missingApkManifest,
                repo = "sln247/ApK",
                appId = AppUpdateConstants.APP_ID_CARE,
                currentVersionCode = 3,
                currentVersionName = "1.2"
            )
        )

        val badShaManifest = """
            {
              "apps": {
                "rocket_care": {
                  "appId": "rocket_care",
                  "packageName": "com.rocketisp.customer",
                  "versionCode": 25,
                  "versionName": "1.2.15",
                  "assetName": "RocketCare.apk",
                  "sha256": "invalid-sha"
                }
              }
            }
        """.trimIndent()
        assertNull(
            GitHubReleaseUpdater.parseGitHubReleaseJson(
                releaseJson = releaseJson,
                manifestJson = badShaManifest,
                repo = "sln247/ApK",
                appId = AppUpdateConstants.APP_ID_CARE,
                currentVersionCode = 3,
                currentVersionName = "1.2"
            )
        )
    }

    @Test
    fun monotonicBaselineAndReleaseSelection_preventCareVersionInversion() {
        val staleCare = AppReleaseInfo(
            appId = AppUpdateConstants.APP_ID_CARE,
            packageName = "com.rocketisp.customer",
            versionCode = 36,
            versionName = "1.2.7",
            releaseTag = "care-v1.2.7"
        )
        val sequentialCare = staleCare.copy(
            versionCode = 37,
            versionName = "1.3.0",
            releaseTag = "care-v1.3.0"
        )
        val picked = GitHubReleaseUpdater.pickBestRelease(staleCare, sequentialCare)
        assertEquals(37, picked?.versionCode)
        assertEquals("1.3.0", picked?.versionName)

        assertTrue(InAppUpdateManager.hasVersionNameRegression(staleCare, "1.2.8"))
        assertFalse(InAppUpdateManager.hasVersionNameRegression(sequentialCare, "1.2.8"))
        assertFalse(
            InAppUpdateManager.shouldPromptUpdate(
                release = sequentialCare.copy(packageName = "com.rocketisp.manager"),
                currentVersionCode = 36,
                dismissedVersionCode = 0,
                expectedPackageName = "com.rocketisp.customer"
            )
        )
    }

    @Test
    fun githubUpdater_supportsPaginationPrereleaseSkipCrossAppGuardAndManifestErrorPropagation() =
        kotlinx.coroutines.test.runTest {
            // 1. Cross-app prefix rejection in extractVersionCodeFromBody
            val mixedBody = """
                manager-versionCode: 58
                care-versionCode: 41
            """.trimIndent()
            assertEquals(
                41,
                GitHubReleaseUpdater.extractVersionCodeFromBody(mixedBody, AppUpdateConstants.APP_ID_CARE)
            )
            val managerOnlyBody = "manager-versionCode: 58"
            assertNull(
                GitHubReleaseUpdater.extractVersionCodeFromBody(managerOnlyBody, AppUpdateConstants.APP_ID_CARE)
            )

            // 2. Multi-page Link header + prerelease/draft skipping discovers Care on page 2
            val page1Url = "https://api.github.com/repos/sln247/ApK/releases?per_page=100"
            val page2Url = "https://api.github.com/repos/sln247/ApK/releases?per_page=100&page=2"
            val page1Json = """
                [
                  {
                    "tag_name": "care-v1.4.0-rc1",
                    "name": "Rocket Care RC",
                    "draft": false,
                    "prerelease": true,
                    "published_at": "2026-12-23T00:00:00Z",
                    "assets": [
                      {"name": "RocketCare.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/care-v1.4.0-rc1/RocketCare.apk", "size": 18000000}
                    ]
                  },
                  {
                    "tag_name": "manager-v1.3.23",
                    "name": "Rocket ISP Manager",
                    "draft": false,
                    "prerelease": false,
                    "published_at": "2026-12-22T00:00:00Z",
                    "assets": [
                      {"name": "RocketISPManager.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/manager-v1.3.23/RocketISPManager.apk", "size": 18900000}
                    ]
                  }
                ]
            """.trimIndent()
            val page2Json = """
                [
                  {
                    "tag_name": "care-v1.3.1",
                    "name": "Rocket Care v1.3.1",
                    "draft": false,
                    "prerelease": false,
                    "published_at": "2026-12-21T00:00:00Z",
                    "assets": [
                      {"name": "care-release-manifest.json", "browser_download_url": "https://github.com/sln247/ApK/releases/download/care-v1.3.1/care-release-manifest.json", "size": 500},
                      {"name": "RocketCare.apk", "browser_download_url": "https://github.com/sln247/ApK/releases/download/care-v1.3.1/RocketCare.apk", "size": 17000000}
                    ]
                  }
                ]
            """.trimIndent()
            val careManifestUrl = "https://github.com/sln247/ApK/releases/download/care-v1.3.1/care-release-manifest.json"
            val careManifest = """
                {
                  "apps": {
                    "rocket_care": {
                      "appId": "rocket_care",
                      "appName": "Rocket Care",
                      "packageName": "com.rocketisp.customer",
                      "versionCode": 38,
                      "versionName": "1.3.1",
                      "assetName": "RocketCare.apk",
                      "sha256": "${"a".repeat(64)}",
                      "sizeBytes": 17000000
                    }
                  }
                }
            """.trimIndent()

            val paginatedRes = GitHubReleaseUpdater.fetchLatestReleaseCheckForAppWithFetcher(
                repo = "sln247/ApK",
                appId = AppUpdateConstants.APP_ID_CARE,
                currentVersionCode = 37,
                currentVersionName = "1.3.0"
            ) { url, _ ->
                when (url) {
                    page1Url -> GitHubReleaseUpdater.GitHubHttpResponse(
                        code = 200,
                        body = page1Json,
                        linkHeader = """<$page2Url>; rel="next""""
                    )
                    page2Url -> GitHubReleaseUpdater.GitHubHttpResponse(code = 200, body = page2Json)
                    careManifestUrl -> GitHubReleaseUpdater.GitHubHttpResponse(code = 200, body = careManifest)
                    else -> error("Unexpected URL: $url")
                }
            }
            assertTrue(paginatedRes.isSuccess)
            val checkResult = paginatedRes.getOrThrow()
            assertEquals("care-v1.3.1", checkResult.latestTag)
            assertEquals(38, checkResult.release?.versionCode)

            // 3. Manifest fetch failure propagates Result.failure instead of silently swallowing
            val failedManifestRes = GitHubReleaseUpdater.fetchLatestReleaseCheckForAppWithFetcher(
                repo = "sln247/ApK",
                appId = AppUpdateConstants.APP_ID_CARE,
                currentVersionCode = 37,
                currentVersionName = "1.3.0"
            ) { url, _ ->
                when (url) {
                    page1Url -> GitHubReleaseUpdater.GitHubHttpResponse(code = 200, body = page2Json)
                    careManifestUrl -> throw IllegalStateException("Simulated manifest HTTP 503")
                    else -> error("Unexpected URL: $url")
                }
            }
            assertTrue(failedManifestRes.isFailure)
        }
}
