package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun TopStatusBar(
    isOnline: Boolean,
    isLoading: Boolean,
    loadingProgress: Int,
    isDesktopMode: Boolean,
    autoSyncedCount: Int = 0,
    pendingTxnCount: Int = 0,
    onToggleDesktopMode: () -> Unit,
    onAdminSyncClick: () -> Unit,
    onRefresh: () -> Unit,
    onHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedProgress by animateFloatAsState(
        targetValue = (loadingProgress / 100f).coerceIn(0f, 1f),
        label = "webview_progress"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.horizontalGradient(
                    colors = listOf(DeepNavy, RoyalBlue, ElectricBlue)
                )
            )
            .windowInsetsPadding(WindowInsets.statusBars)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(start = 14.dp, end = 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    color = PureWhite.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .size(36.dp)
                        .border(1.dp, CyanAccent.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_foreground),
                        contentDescription = stringResource(R.string.cd_brand_logo),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isOnline) StatusSuccess else StatusWarning)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = buildString {
                                append(
                                    stringResource(
                                        if (isOnline) R.string.status_online else R.string.status_offline
                                    )
                                )
                                if (autoSyncedCount > 0) {
                                    append(" • ")
                                    append("$autoSyncedCount synced")
                                }
                                if (isDesktopMode) {
                                    append(" • ")
                                    append(stringResource(R.string.status_desktop_view))
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOnline) CyanAccent else StatusWarning,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onToggleDesktopMode,
                    colors = if (isDesktopMode) {
                        IconButtonDefaults.iconButtonColors(
                            containerColor = PureWhite.copy(alpha = 0.18f),
                            contentColor = CyanAccent
                        )
                    } else {
                        IconButtonDefaults.iconButtonColors(
                            contentColor = PureWhite.copy(alpha = 0.92f)
                        )
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("toolbar_desktop_mode_button")
                ) {
                    Icon(
                        imageVector = if (isDesktopMode) {
                            Icons.Rounded.DesktopWindows
                        } else {
                            Icons.Rounded.Smartphone
                        },
                        contentDescription = stringResource(
                            if (isDesktopMode) {
                                R.string.action_desktop_view_disable
                            } else {
                                R.string.action_desktop_view_enable
                            }
                        ),
                        modifier = Modifier.size(21.dp)
                    )
                }

                IconButton(
                    onClick = onAdminSyncClick,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("toolbar_admin_sync_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.CloudSync,
                            contentDescription = stringResource(R.string.action_admin_sync),
                            tint = if (pendingTxnCount > 0) StatusWarning else CyanAccent,
                            modifier = Modifier.size(21.dp)
                        )
                        if (pendingTxnCount > 0) {
                            Surface(
                                color = StatusWarning,
                                shape = CircleShape,
                                modifier = Modifier.align(Alignment.TopEnd)
                            ) {
                                Text(
                                    text = if (pendingTxnCount > 9) "9+" else pendingTxnCount.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = DeepNavy,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }
                }

                IconButton(
                    onClick = onHome,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("toolbar_home_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Home,
                        contentDescription = stringResource(R.string.action_home),
                        tint = PureWhite.copy(alpha = 0.92f),
                        modifier = Modifier.size(22.dp)
                    )
                }

                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("toolbar_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.action_refresh),
                        tint = PureWhite,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(DeepNavy.copy(alpha = 0.5f))
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = isLoading && loadingProgress in 1..99,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    color = CyanAccent,
                    trackColor = PureWhite.copy(alpha = 0.2f),
                    strokeCap = StrokeCap.Butt,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .testTag("webview_progress_bar")
                )
            }
        }
    }
}
