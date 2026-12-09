package com.rocketisp.customer.updater

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.firebase.firestore.FirebaseFirestore
import com.rocketisp.customer.BuildConfig
import com.rocketisp.customer.FirebaseSafety
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.theme.CardBorderBlue
import com.rocketisp.customer.ui.theme.CyanAccent
import com.rocketisp.customer.ui.theme.DeepNavy
import com.rocketisp.customer.ui.theme.ElectricBlue
import com.rocketisp.customer.ui.theme.InkPrimary
import com.rocketisp.customer.ui.theme.InkSecondary
import com.rocketisp.customer.ui.theme.LightBackground
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RoyalBlue
import com.rocketisp.customer.ui.theme.SoftBlueTint
import com.rocketisp.customer.ui.theme.StatusError
import com.rocketisp.customer.ui.theme.StatusErrorSoft
import com.rocketisp.customer.ui.theme.StatusSuccess
import com.rocketisp.customer.ui.theme.StatusSuccessSoft
import com.rocketisp.customer.ui.theme.StatusWarning
import com.rocketisp.customer.ui.theme.StatusWarningSoft
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

data class VersionCheckSummary(
    val configuredRepo: String,
    val latestReleaseTag: String,
    val releaseTitle: String,
    val publishedAt: String,
    val candidateRelease: AppReleaseInfo?,
    val isUpdateAvailable: Boolean,
    val isTagNewerWithoutApk: Boolean = false,
    val sourceLabel: String = "GitHub Releases"
)

sealed interface VersionCheckUiState {
    data class Checking(val repo: String) : VersionCheckUiState
    data class Loaded(val summary: VersionCheckSummary) : VersionCheckUiState
    data class Error(val repo: String, val message: String) : VersionCheckUiState
}

@Composable
fun VersionCheckDialog(
    firestore: FirebaseFirestore?,
    builtInRepo: String = BuildConfig.GITHUB_RELEASES_REPO,
    centralBaseUrl: String = BuildConfig.CLOUD_CONNECT_BASE_URL,
    currentVersionCode: Int = BuildConfig.VERSION_CODE,
    currentVersionName: String = BuildConfig.VERSION_NAME,
    initialKnownRelease: AppReleaseInfo? = null,
    onPromptDownload: (AppReleaseInfo) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeRepo by remember {
        mutableStateOf(
            GitHubReleaseUpdater.resolveEffectiveGitHubRepo(
                context = context,
                builtInRepo = builtInRepo,
                initialKnownRelease
            ).orEmpty()
        )
    }
    var uiState by remember {
        mutableStateOf<VersionCheckUiState>(VersionCheckUiState.Checking(activeRepo))
    }

    val executeCheck: (String) -> Unit = { repoOverride ->
        scope.launch {
            val cleanRepo = GitHubReleaseUpdater.normalizeGitHubRepo(repoOverride)
                ?: GitHubReleaseUpdater.resolveEffectiveGitHubRepo(
                    context = context,
                    builtInRepo = builtInRepo,
                    initialKnownRelease
                ).orEmpty()
            activeRepo = cleanRepo
            uiState = VersionCheckUiState.Checking(cleanRepo)

            val centralDeferred = async {
                InAppUpdateManager.fetchFromCentralUpdateServer(
                    baseUrl = centralBaseUrl,
                    appId = AppUpdateConstants.APP_ID_CARE
                )
            }
            val fsDeferred = if (firestore != null && FirebaseSafety.safeCurrentUser(context) != null) {
                async {
                    InAppUpdateManager.fetchLatestReleaseOnce(
                        db = firestore,
                        appId = AppUpdateConstants.APP_ID_CARE
                    )
                }
            } else null

            val ghResult = if (cleanRepo.isNotBlank()) {
                GitHubReleaseUpdater.fetchLatestReleaseCheckForApp(
                    repo = cleanRepo,
                    appId = AppUpdateConstants.APP_ID_CARE,
                    currentVersionCode = currentVersionCode,
                    currentVersionName = currentVersionName
                )
            } else null

            val centralRel = centralDeferred.await().getOrNull()
            val fsRel = fsDeferred?.await()?.getOrNull()
            val ghSnap = ghResult?.getOrNull()
            val ghRel = ghSnap?.release

            val effectiveRepoAfterResolve = GitHubReleaseUpdater.resolveEffectiveGitHubRepo(
                context = context,
                builtInRepo = builtInRepo,
                centralRel,
                fsRel,
                ghRel,
                initialKnownRelease
            ).orEmpty().ifBlank { cleanRepo }
            if (effectiveRepoAfterResolve.isNotBlank()) {
                activeRepo = effectiveRepoAfterResolve
            }

            val bestRelease = GitHubReleaseUpdater.pickBestRelease(
                centralRel,
                GitHubReleaseUpdater.pickBestRelease(ghRel, fsRel ?: initialKnownRelease)
            )
            val resolvedTag = ghSnap?.latestTag?.takeIf { it.isNotBlank() }
                ?: bestRelease?.releaseTag?.takeIf { it.isNotBlank() }
                ?: bestRelease?.versionName?.let { "v$it" }
                .orEmpty()

            if (bestRelease == null && ghResult == null && effectiveRepoAfterResolve.isBlank()) {
                uiState = VersionCheckUiState.Error(
                    repo = "",
                    message = "No GitHub repository is configured in project settings (GITHUB_RELEASES_REPO). Enter owner/repo below to check updates."
                )
                return@launch
            }

            if (bestRelease == null && ghResult?.isFailure == true && resolvedTag.isBlank()) {
                uiState = VersionCheckUiState.Error(
                    repo = effectiveRepoAfterResolve,
                    message = ghResult.exceptionOrNull()?.message
                        ?: "Unable to fetch latest release tag from GitHub."
                )
                return@launch
            }

            val isActiveDownloadableUpdate = bestRelease != null &&
                bestRelease.versionCode > currentVersionCode &&
                !bestRelease.releaseStatus.equals("DISABLED", ignoreCase = true)

            val isTagNewerWithoutApk = !isActiveDownloadableUpdate &&
                resolvedTag.isNotBlank() &&
                GitHubReleaseUpdater.compareSemanticVersions(
                    GitHubReleaseUpdater.extractVersionNameFromTag(resolvedTag),
                    currentVersionName
                ) > 0

            val sourceLabel = when {
                bestRelease == ghRel && ghRel != null -> "GitHub Releases ($effectiveRepoAfterResolve)"
                bestRelease == centralRel && centralRel != null -> "Central Cloud Update Server"
                bestRelease != null -> "Cloud Release Registry"
                else -> "GitHub Releases ($effectiveRepoAfterResolve)"
            }

            uiState = VersionCheckUiState.Loaded(
                VersionCheckSummary(
                    configuredRepo = effectiveRepoAfterResolve,
                    latestReleaseTag = resolvedTag,
                    releaseTitle = ghSnap?.releaseTitle.orEmpty().ifBlank { bestRelease?.appName.orEmpty() },
                    publishedAt = ghSnap?.publishedAt.orEmpty(),
                    candidateRelease = bestRelease,
                    isUpdateAvailable = isActiveDownloadableUpdate,
                    isTagNewerWithoutApk = isTagNewerWithoutApk,
                    sourceLabel = sourceLabel
                )
            )
        }
    }

    LaunchedEffect(Unit) {
        executeCheck(activeRepo)
    }

    BackHandler { onDismiss() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ProvideSafeTextToolbar {
            Surface(
                color = LightBackground,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, CardBorderBlue),
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .fillMaxHeight(0.88f)
            ) {
                VersionCheckScreenContent(
                    appTitle = "Rocket Care",
                    packageName = context.packageName,
                    currentVersionCode = currentVersionCode,
                    currentVersionName = currentVersionName,
                    configuredRepo = activeRepo,
                    uiState = uiState,
                    onSaveRepoAndCheck = { raw ->
                        val normalized = GitHubReleaseUpdater.saveGitHubRepo(context, raw)
                        if (normalized != null) {
                            executeCheck(normalized)
                        } else {
                            uiState = VersionCheckUiState.Error(
                                repo = activeRepo,
                                message = "Enter a valid GitHub repository in owner/repo format."
                            )
                        }
                    },
                    onRefreshCheck = { executeCheck(activeRepo) },
                    onPromptDownload = onPromptDownload,
                    onClose = onDismiss
                )
            }
        }
    }
}

@Composable
fun VersionCheckScreenContent(
    appTitle: String,
    packageName: String,
    currentVersionCode: Int,
    currentVersionName: String,
    configuredRepo: String,
    uiState: VersionCheckUiState,
    onSaveRepoAndCheck: (String) -> Unit,
    onRefreshCheck: () -> Unit,
    onPromptDownload: (AppReleaseInfo) -> Unit,
    onClose: () -> Unit
) {
    var editingRepo by remember(configuredRepo) { mutableStateOf(configuredRepo.isBlank()) }
    var repoInput by remember(configuredRepo) { mutableStateOf(configuredRepo) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LightBackground)
            .testTag("version_check_screen")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(listOf(DeepNavy, RoyalBlue, ElectricBlue)))
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("version_check_close_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = PureWhite
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Version Check",
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "$appTitle • GitHub Release Verifier",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    tint = CyanAccent,
                    modifier = Modifier.size(26.dp)
                )
            }
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Surface(
                color = PureWhite,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, CardBorderBlue),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Installed App Version",
                        style = MaterialTheme.typography.labelMedium,
                        color = InkSecondary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "v$currentVersionName (Build $currentVersionCode)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = InkPrimary,
                        modifier = Modifier.testTag("version_check_current_version")
                    )
                    Text(
                        text = packageName,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = InkSecondary
                    )
                }
            }

            Surface(
                color = PureWhite,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, CardBorderBlue),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                tint = RoyalBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Project GitHub Repository",
                                style = MaterialTheme.typography.titleSmall,
                                color = InkPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        TextButton(
                            onClick = { editingRepo = !editingRepo },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("version_check_edit_repo_button")
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (editingRepo) "Done" else "Edit")
                        }
                    }

                    Text(
                        text = if (configuredRepo.isNotBlank()) {
                            "github.com/$configuredRepo"
                        } else {
                            "Not configured yet (set GITHUB_RELEASES_REPO in .env / project settings)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = if (configuredRepo.isNotBlank()) FontFamily.Monospace else MaterialTheme.typography.bodySmall.fontFamily,
                        color = if (configuredRepo.isNotBlank()) RoyalBlue else StatusWarning,
                        modifier = Modifier.testTag("version_check_configured_repo")
                    )

                    if (editingRepo) {
                        OutlinedTextField(
                            value = repoInput,
                            onValueChange = { repoInput = it },
                            label = { Text("GitHub Repository (owner/repo)") },
                            placeholder = { Text("username/rocket-isp") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("version_check_repo_input")
                        )
                        Button(
                            onClick = {
                                editingRepo = false
                                onSaveRepoAndCheck(repoInput)
                            },
                            enabled = repoInput.isNotBlank() && uiState !is VersionCheckUiState.Checking,
                            colors = ButtonDefaults.buttonColors(containerColor = RoyalBlue, contentColor = PureWhite),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("version_check_save_repo_button")
                        ) {
                            Text("Save Repository & Check Releases", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            when (uiState) {
                is VersionCheckUiState.Checking -> {
                    Surface(
                        color = PureWhite,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, RoyalBlue.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("version_check_loading")
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(24.dp)
                        ) {
                            CircularProgressIndicator(color = RoyalBlue, strokeWidth = 3.dp)
                            Text(
                                text = "Fetching latest release tag from GitHub…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                is VersionCheckUiState.Error -> {
                    Surface(
                        color = StatusErrorSoft,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, StatusError.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("version_check_error_card")
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = StatusError,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Unable to Check Release",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = StatusError,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = uiState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkPrimary
                                )
                            }
                        }
                    }
                }

                is VersionCheckUiState.Loaded -> {
                    val summary = uiState.summary
                    val rel = summary.candidateRelease
                    if (summary.isUpdateAvailable && rel != null) {
                        Surface(
                            color = PureWhite,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.5.dp, StatusSuccess),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("version_check_update_available_card")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        color = StatusSuccessSoft,
                                        shape = CircleShape
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.NewReleases,
                                            contentDescription = null,
                                            tint = StatusSuccess,
                                            modifier = Modifier
                                                .padding(8.dp)
                                                .size(22.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = "New Version Available",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = StatusSuccess,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = summary.sourceLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = InkSecondary
                                        )
                                    }
                                }

                                Surface(
                                    color = SoftBlueTint,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(12.dp)
                                    ) {
                                        Text(
                                            text = "Latest Release Tag: ${summary.latestReleaseTag.ifBlank { "v${rel.versionName}" }}",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontFamily = FontFamily.Monospace,
                                            color = RoyalBlue,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.testTag("version_check_latest_tag")
                                        )
                                        Text(
                                            text = "v$currentVersionName ($currentVersionCode) → v${rel.versionName} (${rel.versionCode})",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = InkPrimary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (rel.apkSizeBytes > 0L) {
                                            Text(
                                                text = "APK Size: ${InAppUpdateManager.formatBytes(rel.apkSizeBytes)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = InkSecondary
                                            )
                                        }
                                        if (rel.releaseNotes.isNotBlank()) {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = rel.releaseNotes,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = InkPrimary
                                            )
                                        }
                                    }
                                }

                                Button(
                                    onClick = { onPromptDownload(rel) },
                                    colors = ButtonDefaults.buttonColors(containerColor = RoyalBlue, contentColor = PureWhite),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("version_check_download_button")
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (rel.isMandatory) "Download Required Update" else "Download Update",
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    } else if (summary.isTagNewerWithoutApk) {
                        Surface(
                            color = StatusWarningSoft,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("version_check_tag_without_apk_card")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Text(
                                    text = "Latest Release Tag: ${summary.latestReleaseTag}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = DeepNavy,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.testTag("version_check_latest_tag")
                                )
                                Text(
                                    text = "A newer release tag (${summary.latestReleaseTag}) exists on GitHub, but no RocketCare APK asset is attached yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkPrimary
                                )
                            }
                        }
                    } else {
                        Surface(
                            color = PureWhite,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("version_check_uptodate_card")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = StatusSuccess,
                                    modifier = Modifier.size(26.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "You're Up to Date",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = StatusSuccess,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (summary.latestReleaseTag.isNotBlank()) {
                                        Text(
                                            text = "Latest GitHub Tag: ${summary.latestReleaseTag}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = FontFamily.Monospace,
                                            color = RoyalBlue,
                                            modifier = Modifier.testTag("version_check_latest_tag")
                                        )
                                    }
                                    Text(
                                        text = "Running v$currentVersionName (Build $currentVersionCode).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = InkSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onRefreshCheck,
                enabled = uiState !is VersionCheckUiState.Checking,
                border = BorderStroke(1.dp, CardBorderBlue),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("version_check_refresh_button")
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = RoyalBlue, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Check Latest Release Again", color = RoyalBlue, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
