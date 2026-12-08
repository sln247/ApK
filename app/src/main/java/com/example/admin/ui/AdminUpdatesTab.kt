package com.example.admin.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.updater.ApkFileInspection
import com.example.updater.ApkUploadProgress
import com.example.updater.AppReleaseInfo
import com.example.updater.AppUpdateConstants
import com.example.updater.CentralAppReleaseStatus
import com.example.updater.GitHubReleaseSnapshot
import com.example.updater.GitHubReleaseUpdater
import com.example.updater.InAppUpdateManager
import com.example.updater.ReleaseHistoryItem
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Restore
import kotlinx.coroutines.launch
import java.io.File

private const val MODE_GITHUB_AUTO = "GITHUB_AUTO"

@Composable
fun AdminUpdatesTab(
    releases: List<AppReleaseInfo>,
    isBusy: Boolean,
    uploadProgress: ApkUploadProgress?,
    uploadError: String? = null,
    uploadSuccess: String? = null,
    inspectedApk: ApkFileInspection? = null,
    githubSnapshot: GitHubReleaseSnapshot? = null,
    managerHistory: CentralAppReleaseStatus? = null,
    careHistory: CentralAppReleaseStatus? = null,
    onRefreshHistory: () -> Unit = {},
    onToggleReleaseStatus: (appId: String, enabled: Boolean?, mandatory: Boolean?, minSupportedCode: Int?) -> Unit = { _, _, _, _ -> },
    onRollbackRelease: (appId: String, targetVersionId: String, newVersionCodeText: String, newVersionName: String, reason: String) -> Unit = { _, _, _, _, _ -> },
    onSetInspectedApk: (ApkFileInspection?) -> Unit = {},
    onResetUploadCache: () -> Unit = {},
    onSyncGitHubReleases: (repo: String, pushToCloud: Boolean, isMandatory: Boolean) -> Unit = { _, _, _ -> },
    onPublishChunkedApk: (
        appId: String,
        appName: String,
        packageName: String,
        versionCodeText: String,
        versionName: String,
        releaseNotes: String,
        isMandatory: Boolean,
        apkFile: File,
        apkSha256: String,
        onSuccess: () -> Unit
    ) -> Unit,
    onPublishDirectHttps: (
        appId: String,
        appName: String,
        packageName: String,
        versionCodeText: String,
        versionName: String,
        releaseNotes: String,
        apkDownloadUrl: String,
        apkSizeMbText: String,
        apkSha256: String,
        isMandatory: Boolean,
        onSuccess: () -> Unit
    ) -> Unit,
    onDeleteRelease: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val managerRelease = remember(releases) {
        releases.firstOrNull { it.appId == AppUpdateConstants.APP_ID_MANAGER }
    }
    val careRelease = remember(releases) {
        releases.firstOrNull { it.appId == AppUpdateConstants.APP_ID_CARE }
    }
    val detectedRepo = remember(releases) {
        GitHubReleaseUpdater.resolveEffectiveGitHubRepo(
            context = context,
            builtInRepo = BuildConfig.GITHUB_RELEASES_REPO,
            careRelease,
            managerRelease
        ).orEmpty()
    }

    var selectedAppId by rememberSaveable { mutableStateOf(AppUpdateConstants.APP_ID_CARE) }
    var deliveryMode by rememberSaveable { mutableStateOf(MODE_GITHUB_AUTO) }
    var githubRepoInput by rememberSaveable(detectedRepo) {
        mutableStateOf(detectedRepo)
    }
    var versionCodeText by rememberSaveable { mutableStateOf(BuildConfig.VERSION_CODE.toString()) }
    var versionName by rememberSaveable { mutableStateOf(BuildConfig.VERSION_NAME) }
    var releaseNotes by rememberSaveable {
        mutableStateOf("Performance improvements, cloud sync enhancements, and bug fixes.")
    }
    var apkUrl by rememberSaveable { mutableStateOf("") }
    var sizeMbText by rememberSaveable { mutableStateOf("25.0") }
    var customSha256 by rememberSaveable { mutableStateOf("") }
    var isMandatory by rememberSaveable { mutableStateOf(false) }

    var isInspectingApk by remember { mutableStateOf(false) }
    var localInspectionError by remember { mutableStateOf<String?>(null) }

    val apkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        isInspectingApk = true
        localInspectionError = null
        scope.launch {
            val res = InAppUpdateManager.inspectApkUri(context, uri)
            isInspectingApk = false
            res.fold(
                onSuccess = { info ->
                    onSetInspectedApk(info)
                    selectedAppId = info.suggestedAppId
                    versionCodeText = info.versionCode.toString()
                    versionName = info.versionName
                    customSha256 = info.sha256Hex
                    onShowMessage("Loaded APK: ${info.displayFileName} (${InAppUpdateManager.formatBytes(info.sizeBytes)})")
                },
                onFailure = { err ->
                    val errMsg = err.message ?: "Failed to read selected APK."
                    localInspectionError = errMsg
                    onShowMessage(errMsg)
                }
            )
        }
    }

    val selectedExistingRelease = if (selectedAppId == AppUpdateConstants.APP_ID_CARE) careRelease else managerRelease
    val parsedVersionCode = versionCodeText.trim().toIntOrNull()

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.background,
        unfocusedContainerColor = MaterialTheme.colorScheme.background,
        focusedBorderColor = RoyalBlue,
        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        focusedLabelColor = RoyalBlue,
        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        cursorColor = RoyalBlue
    )

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("admin_updates_tab")
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(18.dp),
            shadowElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = RoyalBlue,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Live Cloud Releases (Installed App Popups)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold
                    )
                }

                PublishedReleaseStatusRow(
                    title = "Rocket ISP Manager",
                    subtitle = "Installed version: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    release = managerRelease,
                    isBusy = isBusy,
                    onDelete = { onDeleteRelease(AppUpdateConstants.APP_ID_MANAGER) }
                )

                PublishedReleaseStatusRow(
                    title = "Rocket Care",
                    subtitle = "Package: com.rocketisp.customer",
                    release = careRelease,
                    isBusy = isBusy,
                    onDelete = { onDeleteRelease(AppUpdateConstants.APP_ID_CARE) }
                )
            }
        }

        val combinedError = localInspectionError ?: uploadError
        if (!combinedError.isNullOrBlank()) {
            Surface(
                color = StatusError.copy(alpha = 0.12f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, StatusError.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .testTag("admin_upload_error_banner")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = StatusError,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Cloud Update Push Failed",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = combinedError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    OutlinedButton(
                        onClick = onResetUploadCache,
                        enabled = !isBusy && uploadProgress == null,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("admin_reset_upload_cache_button")
                    ) {
                        Text("Reset Stuck Cloud Upload Queue & Retry")
                    }
                }
            }
        }

        if (!uploadSuccess.isNullOrBlank()) {
            Surface(
                color = StatusSuccess.copy(alpha = 0.12f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, StatusSuccess.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .testTag("admin_upload_success_banner")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = StatusSuccess,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = uploadSuccess,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(18.dp),
            shadowElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(14.dp)
            ) {
                Text(
                    text = "Push Built-In Cloud Update",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Installed apps check GitHub Releases & Cloud automatically, show the popup, and install inside the app — zero third-party sites.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    FilterChip(
                        selected = deliveryMode == MODE_GITHUB_AUTO,
                        onClick = { deliveryMode = MODE_GITHUB_AUTO },
                        label = { Text("GitHub Auto", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = RoyalBlue,
                            selectedLabelColor = PureWhite
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("admin_mode_github_auto")
                    )
                    FilterChip(
                        selected = deliveryMode == AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS,
                        onClick = { deliveryMode = AppUpdateConstants.DELIVERY_MODE_DIRECT_HTTPS },
                        label = { Text("Direct URL", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = RoyalBlue,
                            selectedLabelColor = PureWhite
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = deliveryMode == AppUpdateConstants.DELIVERY_MODE_FIRESTORE_CHUNKS,
                        onClick = { deliveryMode = AppUpdateConstants.DELIVERY_MODE_FIRESTORE_CHUNKS },
                        label = { Text("APK File", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = RoyalBlue,
                            selectedLabelColor = PureWhite
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }

                if (deliveryMode == MODE_GITHUB_AUTO) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = RoyalBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Push code to your public GitHub repo -> GitHub Actions builds RocketCare.apk & RocketISP-Manager.apk automatically. Sync once here so all installed phones remember your GitHub repo.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedTextField(
                        value = githubRepoInput,
                        onValueChange = { githubRepoInput = it },
                        label = { Text("GitHub Repository (username/repo)") },
                        placeholder = { Text("e.g. yourname/rocket-isp-apps") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_github_repo_input")
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Force Mandatory Update",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Hide 'Later' button until user installs this release",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = isMandatory,
                            onCheckedChange = { isMandatory = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = PureWhite,
                                checkedTrackColor = RoyalBlue
                            )
                        )
                    }

                    githubSnapshot?.let { snap ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, StatusSuccess.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                .testTag("admin_github_snapshot_card")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(10.dp)
                            ) {
                                Text(
                                    text = "Latest on GitHub (${snap.repo} • ${snap.tagName})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = RoyalBlue,
                                    fontWeight = FontWeight.Bold
                                )
                                snap.careRelease?.let { care ->
                                    Text(
                                        text = "Rocket Care: v${care.versionName} (${care.versionCode}) • ${InAppUpdateManager.formatBytes(care.apkSizeBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = StatusSuccess
                                    )
                                } ?: Text(
                                    text = "Rocket Care APK not found in this release",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StatusWarning
                                )
                                snap.managerRelease?.let { mgr ->
                                    Text(
                                        text = "Rocket ISP Manager: v${mgr.versionName} (${mgr.versionCode}) • ${InAppUpdateManager.formatBytes(mgr.apkSizeBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = StatusSuccess
                                    )
                                } ?: Text(
                                    text = "Rocket ISP Manager APK not found in this release",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StatusWarning
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            localInspectionError = null
                            onSyncGitHubReleases(githubRepoInput, true, isMandatory)
                        },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RoyalBlue,
                            contentColor = PureWhite
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("admin_github_sync_push_button")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                color = PureWhite,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Syncing GitHub Release…", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.CloudSync,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Fetch & Push GitHub Update Now", fontWeight = FontWeight.Bold)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            localInspectionError = null
                            onSyncGitHubReleases(githubRepoInput, false, isMandatory)
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("admin_github_preview_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Check Latest GitHub Release")
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilterChip(
                            selected = selectedAppId == AppUpdateConstants.APP_ID_CARE,
                            onClick = { selectedAppId = AppUpdateConstants.APP_ID_CARE },
                            label = { Text("Rocket Care", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RoyalBlue,
                                selectedLabelColor = PureWhite
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = selectedAppId == AppUpdateConstants.APP_ID_MANAGER,
                            onClick = { selectedAppId = AppUpdateConstants.APP_ID_MANAGER },
                            label = { Text("Rocket ISP Manager", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RoyalBlue,
                                selectedLabelColor = PureWhite
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (deliveryMode == AppUpdateConstants.DELIVERY_MODE_FIRESTORE_CHUNKS) {
                        OutlinedButton(
                            onClick = {
                                apkPickerLauncher.launch(
                                    arrayOf(
                                        "application/vnd.android.package-archive",
                                        "application/octet-stream",
                                        "*/*"
                                    )
                                )
                            },
                            enabled = !isBusy && !isInspectingApk,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("admin_select_apk_button")
                        ) {
                            if (isInspectingApk) {
                                CircularProgressIndicator(
                                    color = RoyalBlue,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Reading APK package…")
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.FileOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = inspectedApk?.displayFileName ?: "Choose .apk File from Device",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        inspectedApk?.let { apk ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, StatusSuccess.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = StatusSuccess,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = "${apk.packageName} • v${apk.versionName} (${apk.versionCode})",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Size: ${InAppUpdateManager.formatBytes(apk.sizeBytes)} • SHA-256: ${apk.sha256Hex.take(16)}…",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = apkUrl,
                            onValueChange = { apkUrl = it },
                            label = { Text("Direct HTTPS APK File URL (https://.../app.apk)") },
                            singleLine = true,
                            colors = fieldColors,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = sizeMbText,
                                onValueChange = { sizeMbText = it },
                                label = { Text("Size (MB)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                colors = fieldColors,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = customSha256,
                                onValueChange = { customSha256 = it },
                                label = { Text("SHA-256 (optional)") },
                                singleLine = true,
                                colors = fieldColors,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1.5f)
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = versionCodeText,
                            onValueChange = { versionCodeText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Version Code") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            colors = fieldColors,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = versionName,
                            onValueChange = { versionName = it },
                            label = { Text("Version Name") },
                            singleLine = true,
                            colors = fieldColors,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    val versionWarningText = when {
                        parsedVersionCode == null -> null
                        parsedVersionCode < BuildConfig.VERSION_CODE ->
                            "Version Code $parsedVersionCode will NOT trigger the popup on installed v${BuildConfig.VERSION_NAME} apps! Use a Version Code higher than what users currently have installed."
                        selectedExistingRelease != null && parsedVersionCode <= selectedExistingRelease.versionCode ->
                            "Live cloud release already has Code ${selectedExistingRelease.versionCode}. Bump appVersionCode above ${selectedExistingRelease.versionCode} when releasing updates."
                        else -> null
                    }

                    if (versionWarningText != null) {
                        Surface(
                            color = StatusWarning.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, StatusWarning.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = StatusWarning,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = versionWarningText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = releaseNotes,
                        onValueChange = { releaseNotes = it },
                        label = { Text("What's New / Release Notes") },
                        minLines = 2,
                        maxLines = 4,
                        colors = fieldColors,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Force Mandatory Update",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Hide 'Later' button until user installs this release",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = isMandatory,
                            onCheckedChange = { isMandatory = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = PureWhite,
                                checkedTrackColor = RoyalBlue
                            )
                        )
                    }

                    uploadProgress?.let { prog ->
                        val frac = if (prog.totalChunks > 0) {
                            (prog.currentChunk.toFloat() / prog.totalChunks.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        val pct = (frac * 100f).toInt().coerceIn(0, 100)
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, RoyalBlue.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = prog.stageLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RoyalBlue,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "$pct%",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { frac },
                                    color = RoyalBlue,
                                    trackColor = MaterialTheme.colorScheme.outline,
                                    strokeCap = StrokeCap.Round,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(7.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                )
                                Text(
                                    text = "Uploading 3 parts at a time — keep this dialog open.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    val targetName = if (selectedAppId == AppUpdateConstants.APP_ID_CARE) {
                        "Rocket Care"
                    } else {
                        "Rocket ISP Manager"
                    }
                    val targetPkg = if (selectedAppId == AppUpdateConstants.APP_ID_CARE) {
                        "com.rocketisp.customer"
                    } else {
                        "com.rocketisp.manager"
                    }

                    Button(
                        onClick = {
                            localInspectionError = null
                            if (deliveryMode == AppUpdateConstants.DELIVERY_MODE_FIRESTORE_CHUNKS) {
                                val apk = inspectedApk
                                val staged = InAppUpdateManager.getStagedUploadApkFile(context)
                                if (apk == null || !staged.exists()) {
                                    val msg = "Select an .apk file first using 'Choose .apk File from Device'."
                                    localInspectionError = msg
                                    onShowMessage(msg)
                                } else {
                                    onPublishChunkedApk(
                                        selectedAppId,
                                        targetName,
                                        apk.packageName.ifBlank { targetPkg },
                                        versionCodeText,
                                        versionName,
                                        releaseNotes,
                                        isMandatory,
                                        staged,
                                        apk.sha256Hex
                                    ) {
                                        onSetInspectedApk(null)
                                    }
                                }
                            } else {
                                onPublishDirectHttps(
                                    selectedAppId,
                                    targetName,
                                    targetPkg,
                                    versionCodeText,
                                    versionName,
                                    releaseNotes,
                                    apkUrl,
                                    sizeMbText,
                                    customSha256,
                                    isMandatory
                                ) {
                                    apkUrl = ""
                                }
                            }
                        },
                        enabled = !isBusy && !isInspectingApk,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RoyalBlue,
                            contentColor = PureWhite
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("admin_push_update_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudUpload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (uploadProgress != null) "Uploading $targetName…" else "Push Cloud Update for $targetName",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        ReleaseHistoryAndRollbackCard(
            selectedAppId = selectedAppId,
            onSelectAppId = { selectedAppId = it },
            history = if (selectedAppId == AppUpdateConstants.APP_ID_CARE) careHistory else managerHistory,
            isBusy = isBusy,
            fieldColors = fieldColors,
            onRefreshHistory = onRefreshHistory,
            onToggleReleaseStatus = onToggleReleaseStatus,
            onRollbackRelease = onRollbackRelease
        )
    }
}

@Composable
private fun ReleaseHistoryAndRollbackCard(
    selectedAppId: String,
    onSelectAppId: (String) -> Unit,
    history: CentralAppReleaseStatus?,
    isBusy: Boolean,
    fieldColors: androidx.compose.material3.TextFieldColors,
    onRefreshHistory: () -> Unit,
    onToggleReleaseStatus: (appId: String, enabled: Boolean?, mandatory: Boolean?, minSupportedCode: Int?) -> Unit,
    onRollbackRelease: (appId: String, targetVersionId: String, newVersionCodeText: String, newVersionName: String, reason: String) -> Unit
) {
    var pendingRollbackTarget by remember { mutableStateOf<ReleaseHistoryItem?>(null) }
    var forwardVersionCodeText by rememberSaveable { mutableStateOf("") }
    var forwardVersionName by rememberSaveable { mutableStateOf("") }
    var rollbackReason by rememberSaveable { mutableStateOf("Restoring previous verified stable release.") }

    val currentItem = history?.current
    val currentStatus = currentItem?.releaseStatus ?: "ACTIVE"
    val isCurrentlyEnabled = currentStatus != "DISABLED"
    val isCurrentlyMandatory = currentItem?.mandatory ?: false

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
            .testTag("admin_release_history_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = RoyalBlue,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Release History & Safe Rollback",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(
                    onClick = onRefreshHistory,
                    enabled = !isBusy,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("admin_refresh_history_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh release history",
                        tint = RoyalBlue
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilterChip(
                    selected = selectedAppId == AppUpdateConstants.APP_ID_CARE,
                    onClick = {
                        onSelectAppId(AppUpdateConstants.APP_ID_CARE)
                        pendingRollbackTarget = null
                    },
                    label = { Text("Rocket Care", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = RoyalBlue,
                        selectedLabelColor = PureWhite
                    ),
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = selectedAppId == AppUpdateConstants.APP_ID_MANAGER,
                    onClick = {
                        onSelectAppId(AppUpdateConstants.APP_ID_MANAGER)
                        pendingRollbackTarget = null
                    },
                    label = { Text("Rocket ISP Manager", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = RoyalBlue,
                        selectedLabelColor = PureWhite
                    ),
                    modifier = Modifier.weight(1f)
                )
            }

            if (currentItem != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = "Current: v${currentItem.versionName} (${currentItem.versionCode}) • ${currentItem.releaseTag.ifBlank { currentItem.versionId }} • $currentStatus",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isCurrentlyEnabled) StatusSuccess else StatusError,
                            fontWeight = FontWeight.Bold
                        )
                        if (history.lastStableVersionCode > 0) {
                            Text(
                                text = "Last Stable: v${history.lastStableVersionName} (${history.lastStableVersionCode})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (history.rollbackGuidance.isNotBlank()) {
                            Text(
                                text = history.rollbackGuidance,
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusWarning
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onToggleReleaseStatus(selectedAppId, !isCurrentlyEnabled, null, null)
                                },
                                enabled = !isBusy,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("admin_toggle_release_enabled_button")
                            ) {
                                Text(if (isCurrentlyEnabled) "Disable Update" else "Enable Update")
                            }
                            OutlinedButton(
                                onClick = {
                                    onToggleReleaseStatus(selectedAppId, null, !isCurrentlyMandatory, null)
                                },
                                enabled = !isBusy,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("admin_toggle_release_mandatory_button")
                            ) {
                                Text(if (isCurrentlyMandatory) "Make Optional" else "Make Mandatory")
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "Tap Refresh above to load version history & rollback controls from Central Update Server / Firestore.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            pendingRollbackTarget?.let { target ->
                Surface(
                    color = StatusWarning.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, StatusWarning.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                        .testTag("admin_rollback_confirm_panel")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = "Rollback to v${target.versionName} (${target.versionCode})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Android prevents downgrading a lower versionCode on devices already updated. Enter a higher Forward Rollback Build versionCode (> ${currentItem?.versionCode ?: 0}) to push a rollback APK build to everyone, or leave blank to restore server pointer for older devices.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = forwardVersionCodeText,
                                onValueChange = { forwardVersionCodeText = it.filter { ch -> ch.isDigit() } },
                                label = { Text("New Code (optional)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                colors = fieldColors,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = forwardVersionName,
                                onValueChange = { forwardVersionName = it },
                                label = { Text("New Name (opt)") },
                                singleLine = true,
                                colors = fieldColors,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        OutlinedTextField(
                            value = rollbackReason,
                            onValueChange = { rollbackReason = it },
                            label = { Text("Rollback Reason") },
                            singleLine = true,
                            colors = fieldColors,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { pendingRollbackTarget = null },
                                enabled = !isBusy,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text("Cancel")
                            }
                            Button(
                                onClick = {
                                    onRollbackRelease(
                                        selectedAppId,
                                        target.versionId,
                                        forwardVersionCodeText,
                                        forwardVersionName,
                                        rollbackReason
                                    )
                                    pendingRollbackTarget = null
                                },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StatusWarning,
                                    contentColor = PureWhite
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("admin_confirm_rollback_button")
                            ) {
                                Text("Confirm Rollback", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            val versions = history?.versions.orEmpty()
            versions.take(8).forEach { item ->
                val isCurrent = currentItem?.versionCode == item.versionCode
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "v${item.versionName} (${item.versionCode}) • ${item.releaseStatus}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = buildString {
                                    if (item.releaseTag.isNotBlank()) append("${item.releaseTag} • ")
                                    if (item.mandatory) append("Mandatory • ")
                                    if (item.apkSha256.isNotBlank()) append("SHA ${item.apkSha256.take(10)}…")
                                    else append("No checksum")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!isCurrent) {
                            OutlinedButton(
                                onClick = {
                                    pendingRollbackTarget = item
                                    val suggestedNext = ((currentItem?.versionCode ?: item.versionCode) + 1).toString()
                                    forwardVersionCodeText = suggestedNext
                                    forwardVersionName = "${item.versionName}-rb"
                                },
                                enabled = !isBusy,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .height(40.dp)
                                    .testTag("admin_rollback_btn_${item.versionId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Restore,
                                    contentDescription = "Rollback to v${item.versionName}",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Rollback")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PublishedReleaseStatusRow(
    title: String,
    subtitle: String,
    release: AppReleaseInfo?,
    isBusy: Boolean,
    onDelete: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(RoyalBlue.copy(alpha = 0.14f))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Android,
                        contentDescription = null,
                        tint = RoyalBlue,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (release != null) {
                            "Cloud: v${release.versionName} (${release.versionCode}) • ${if (release.isMandatory) "Required" else "Optional"} • ${InAppUpdateManager.formatBytes(release.apkSizeBytes)}"
                        } else {
                            "No cloud update pushed • $subtitle"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (release != null) StatusSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (release != null) {
                IconButton(
                    onClick = onDelete,
                    enabled = !isBusy,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove cloud update notice for $title",
                        tint = StatusWarning
                    )
                }
            }
        }
    }
}
