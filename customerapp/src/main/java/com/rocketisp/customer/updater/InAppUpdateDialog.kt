package com.rocketisp.customer.updater

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.firebase.firestore.FirebaseFirestore
import com.rocketisp.customer.R
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.theme.LightTextSecondary
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RocketBlue
import com.rocketisp.customer.ui.theme.RocketCyan
import com.rocketisp.customer.ui.theme.RocketNavy
import com.rocketisp.customer.ui.theme.RocketNavyDeep
import com.rocketisp.customer.ui.theme.RocketNavyElevated
import com.rocketisp.customer.ui.theme.RocketNavySurface
import com.rocketisp.customer.ui.theme.StatusError
import com.rocketisp.customer.ui.theme.StatusSuccess
import com.rocketisp.customer.ui.theme.StatusWarning
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

@Composable
fun InAppUpdateDialog(
    release: AppReleaseInfo,
    currentVersionName: String,
    currentVersionCode: Int,
    firestore: FirebaseFirestore,
    onShowMessage: (String) -> Unit,
    onDismissLater: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloadState by remember(release.versionCode, release.packageBundleId, release.apkDownloadUrl) {
        mutableStateOf<InAppUpdateDownloadState>(InAppUpdateDownloadState.Idle)
    }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    val triggerApkInstall: (String) -> Unit = { apkPath ->
        val file = File(apkPath)
        if (!file.exists()) {
            downloadState = InAppUpdateDownloadState.Error("Update package was removed from cache. Please tap Retry.")
        } else if (!InAppUpdateManager.canRequestPackageInstalls(context)) {
            downloadState = InAppUpdateDownloadState.PermissionRequired(apkPath)
        } else {
            downloadState = InAppUpdateDownloadState.ReadyToInstall(apkPath)
            InAppUpdateManager.launchApkInstaller(context, file).onFailure { err ->
                downloadState = InAppUpdateDownloadState.Error(
                    err.message ?: "Could not open Android package installer."
                )
            }
        }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val currentState = downloadState
        val path = when (currentState) {
            is InAppUpdateDownloadState.PermissionRequired -> currentState.apkPath
            is InAppUpdateDownloadState.ReadyToInstall -> currentState.apkPath
            else -> null
        }
        if (path != null && InAppUpdateManager.canRequestPackageInstalls(context)) {
            triggerApkInstall(path)
        } else if (path != null) {
            onShowMessage("Please enable 'Allow from this source' to install Rocket Care update.")
        }
    }

    val startDownload: () -> Unit = {
        activeJob?.cancel()
        activeJob = scope.launch {
            downloadState = InAppUpdateDownloadState.Downloading(
                progress = 0f,
                bytesDownloaded = 0L,
                totalBytes = release.apkSizeBytes,
                stageLabel = "Connecting to Rocket Cloud Updater…"
            )
            val result = InAppUpdateManager.downloadUpdateToCache(
                context = context,
                db = firestore,
                release = release,
                onStateChange = { state -> downloadState = state }
            )
            result.fold(
                onSuccess = { apkFile ->
                    triggerApkInstall(apkFile.absolutePath)
                },
                onFailure = { err ->
                    downloadState = InAppUpdateDownloadState.Error(
                        err.message ?: "Failed to download update package."
                    )
                }
            )
        }
    }

    val isDownloadingOrVerifying = downloadState is InAppUpdateDownloadState.Downloading ||
        downloadState is InAppUpdateDownloadState.Verifying

    Dialog(
        onDismissRequest = {
            if (!release.isMandatory && !isDownloadingOrVerifying) {
                onDismissLater()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = !release.isMandatory && !isDownloadingOrVerifying,
            dismissOnClickOutside = !release.isMandatory && !isDownloadingOrVerifying,
            usePlatformDefaultWidth = false
        )
    ) {
        ProvideSafeTextToolbar {
            Surface(
                color = RocketNavy,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .border(1.dp, RocketCyan.copy(alpha = 0.55f), RoundedCornerShape(22.dp))
                    .testTag("in_app_update_dialog")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Surface(
                            color = RocketBlue.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdate,
                                    contentDescription = null,
                                    tint = RocketCyan,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Surface(
                                color = (if (release.isMandatory) StatusWarning else StatusSuccess).copy(alpha = 0.18f),
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        if (release.isMandatory) R.string.updater_mandatory_badge
                                        else R.string.updater_optional_badge
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (release.isMandatory) StatusWarning else StatusSuccess,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.updater_dialog_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${release.appName.ifBlank { "Rocket Care" }} • v$currentVersionName ($currentVersionCode) -> v${release.versionName} (${release.versionCode})",
                                style = MaterialTheme.typography.labelSmall,
                                color = RocketCyan
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Surface(
                        color = RocketNavyDeep,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, RocketNavyElevated, RoundedCornerShape(14.dp))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Built-in Cloud Package",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RocketCyan,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (release.apkSizeBytes > 0L) {
                                    Text(
                                        text = InAppUpdateManager.formatBytes(release.apkSizeBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LightTextSecondary
                                    )
                                }
                            }
                            if (release.releaseNotes.isNotBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 150.dp)
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    Text(
                                        text = release.releaseNotes,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PureWhite.copy(alpha = 0.92f)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    when (val state = downloadState) {
                        is InAppUpdateDownloadState.Idle -> {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (!release.isMandatory) {
                                    OutlinedButton(
                                        onClick = onDismissLater,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("updater_later_button")
                                    ) {
                                        Text(stringResource(R.string.updater_later), color = LightTextSecondary)
                                    }
                                }
                                Button(
                                    onClick = startDownload,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = RocketBlue,
                                        contentColor = PureWhite
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("updater_download_button")
                                ) {
                                    Text(
                                        text = stringResource(R.string.updater_install_now),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        is InAppUpdateDownloadState.Downloading -> {
                            val pct = (state.progress * 100f).roundToInt().coerceIn(0, 100)
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = stringResource(R.string.updater_downloading_progress, pct),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = PureWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { state.progress.coerceIn(0f, 1f) },
                                    color = RocketCyan,
                                    trackColor = RocketNavySurface,
                                    strokeCap = StrokeCap.Round,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = state.stageLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LightTextSecondary
                                    )
                                    if (state.totalBytes > 0L) {
                                        Text(
                                            text = "${InAppUpdateManager.formatBytes(state.bytesDownloaded)} / ${InAppUpdateManager.formatBytes(state.totalBytes)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = RocketCyan
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                OutlinedButton(
                                    onClick = {
                                        activeJob?.cancel()
                                        downloadState = InAppUpdateDownloadState.Idle
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    Text("Cancel Download", color = LightTextSecondary)
                                }
                            }
                        }

                        is InAppUpdateDownloadState.Verifying -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = RocketCyan,
                                    strokeWidth = 3.dp,
                                    modifier = Modifier.size(24.dp)
                                )
                                Text(
                                    text = stringResource(R.string.updater_verifying),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = PureWhite
                                )
                            }
                        }

                        is InAppUpdateDownloadState.PermissionRequired -> {
                            Surface(
                                color = StatusWarning.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, StatusWarning.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Security,
                                        contentDescription = null,
                                        tint = StatusWarning,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = stringResource(R.string.updater_permission_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PureWhite
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = {
                                    runCatching {
                                        unknownSourcesLauncher.launch(
                                            InAppUpdateManager.buildUnknownSourcesSettingsIntent(context)
                                        )
                                    }.onFailure {
                                        onShowMessage("Open Android Settings -> Apps -> Special access -> Install unknown apps to allow updates.")
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StatusWarning,
                                    contentColor = RocketNavyDeep
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("updater_permission_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.updater_allow_install_permission),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        is InAppUpdateDownloadState.ReadyToInstall -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = StatusSuccess,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Update verified and ready to install.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StatusSuccess,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (!release.isMandatory) {
                                    OutlinedButton(
                                        onClick = onDismissLater,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                    ) {
                                        Text(stringResource(R.string.updater_later), color = LightTextSecondary)
                                    }
                                }
                                Button(
                                    onClick = { triggerApkInstall(state.apkPath) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = StatusSuccess,
                                        contentColor = RocketNavyDeep
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("updater_install_apk_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.InstallMobile,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.updater_install_apk),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        is InAppUpdateDownloadState.Error -> {
                            Surface(
                                color = StatusError.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = StatusError,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = state.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PureWhite
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (!release.isMandatory) {
                                    OutlinedButton(
                                        onClick = onDismissLater,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                    ) {
                                        Text(stringResource(R.string.updater_later), color = LightTextSecondary)
                                    }
                                }
                                Button(
                                    onClick = startDownload,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = RocketBlue,
                                        contentColor = PureWhite
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Text("Retry Update", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
