package com.rocketisp.customer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rocketisp.customer.BuildConfig
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ConnectionStatus
import com.rocketisp.customer.model.SyncedSubscriber
import com.rocketisp.customer.ui.components.RocketCareBrandMark
import com.rocketisp.customer.ui.components.RocketSurfaceCard
import com.rocketisp.customer.ui.components.StatusPillBadge
import com.rocketisp.customer.ui.theme.AppLanguage
import com.rocketisp.customer.ui.theme.CardBorderBlue
import com.rocketisp.customer.ui.theme.DeepNavy
import com.rocketisp.customer.ui.theme.InkPrimary
import com.rocketisp.customer.ui.theme.InkSecondary
import com.rocketisp.customer.ui.theme.JetBrainsMonoFontFamily
import com.rocketisp.customer.ui.theme.LightBackground
import com.rocketisp.customer.ui.theme.LocalAppLanguage
import com.rocketisp.customer.ui.theme.LocalAppStrings
import com.rocketisp.customer.ui.theme.LocalSetAppLanguage
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RoyalBlue
import com.rocketisp.customer.ui.theme.SoftBlueTint
import com.rocketisp.customer.ui.theme.StatusError
import com.rocketisp.customer.ui.theme.StatusSuccess
import com.rocketisp.customer.ui.theme.StatusWarning

@Composable
fun CustomerProfileTab(
    profile: BillingProfile?,
    syncedSubscriber: SyncedSubscriber?,
    userDisplayName: String,
    hasAppUpdateAvailable: Boolean,
    onEditContact: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val currentLanguage = LocalAppLanguage.current
    val setLanguage = LocalSetAppLanguage.current

    val status = ConnectionStatus.fromRaw(profile?.connectionStatus)
    val statusLabel = when (status) {
        ConnectionStatus.ACTIVE -> strings.statusActive
        ConnectionStatus.DUE -> strings.statusDue
        ConnectionStatus.SUSPENDED -> strings.statusSuspended
        ConnectionStatus.EXPIRED -> strings.statusExpired
        ConnectionStatus.UNKNOWN -> strings.statusUnknown
    }
    val statusColor = when (status) {
        ConnectionStatus.ACTIVE -> StatusSuccess
        ConnectionStatus.DUE -> StatusWarning
        ConnectionStatus.SUSPENDED -> StatusError
        ConnectionStatus.EXPIRED -> StatusWarning
        ConnectionStatus.UNKNOWN -> InkSecondary
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .background(LightBackground)
    ) {
        // Profile Banner Card
        item {
            RocketSurfaceCard(cornerRadius = 22.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        RocketCareBrandMark(size = 56.dp, cornerRadius = 16.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = profile?.customerName?.ifBlank { userDisplayName } ?: userDisplayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = DeepNavy,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${strings.subscriberIdPrefix}: ${profile?.subscriberId?.ifBlank { userDisplayName } ?: userDisplayName}",
                                style = MaterialTheme.typography.labelMedium,
                                color = RoyalBlue,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            StatusPillBadge(label = statusLabel, accentColor = statusColor)
                        }
                    }
                    IconButton(
                        onClick = onEditContact,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("profile_edit_contact_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = strings.editContact,
                            tint = RoyalBlue
                        )
                    }
                }
            }
        }

        // Bilingual Language Switcher Card (English / বাংলা)
        item {
            RocketSurfaceCard(cornerRadius = 22.dp) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = SoftBlueTint,
                            shape = CircleShape,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Language,
                                    contentDescription = null,
                                    tint = RoyalBlue,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = strings.languageSectionTitle,
                                style = MaterialTheme.typography.titleSmall,
                                color = DeepNavy,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = strings.languageSectionSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            val selected = lang == currentLanguage
                            Surface(
                                color = if (selected) SoftBlueTint else LightBackground,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) RoyalBlue else CardBorderBlue
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { setLanguage(lang) }
                                    .testTag("profile_language_${lang.code}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp)
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = RoyalBlue,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                    }
                                    Text(
                                        text = if (lang == AppLanguage.ENGLISH) strings.englishOption else strings.bengaliOption,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) RoyalBlue else InkPrimary,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Subscriber Information Table
        item {
            RocketSurfaceCard(cornerRadius = 22.dp) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = null,
                            tint = RoyalBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.accountDetailsTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = DeepNavy,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    HorizontalDivider(color = SoftBlueTint)
                    ProfileDetailRow(strings.phoneNumberLabel, profile?.phoneNumber?.ifBlank { "—" } ?: "—")
                    ProfileDetailRow(strings.packageLabel, profile?.packageName?.ifBlank { "Rocket Broadband" } ?: "Rocket Broadband")
                    ProfileDetailRow(strings.monthlyTariff, "৳${profile?.monthlyFeeBdt ?: 0L}")
                    if (!syncedSubscriber?.zoneArea.isNullOrBlank()) {
                        ProfileDetailRow(
                            strings.zoneAreaLabel,
                            listOfNotNull(
                                syncedSubscriber?.zoneArea?.takeIf { it.isNotBlank() },
                                syncedSubscriber?.subZoneBox?.takeIf { it.isNotBlank() }
                            ).joinToString(" • ")
                        )
                    }
                    if (!syncedSubscriber?.connectionType.isNullOrBlank()) {
                        ProfileDetailRow(strings.connectionTypeLabel, syncedSubscriber?.connectionType.orEmpty())
                    }
                    if (!syncedSubscriber?.liveIp.isNullOrBlank() || !syncedSubscriber?.ipAddress.isNullOrBlank()) {
                        ProfileDetailRow(
                            strings.liveIpLabel,
                            syncedSubscriber?.liveIp?.takeIf { it.isNotBlank() } ?: syncedSubscriber?.ipAddress.orEmpty()
                        )
                    }
                    ProfileDetailRow(strings.appVersionLabel, "v${BuildConfig.VERSION_NAME}")
                }
            }
        }

        // Update Check & Sign Out Actions
        item {
            RocketSurfaceCard(cornerRadius = 22.dp) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    OutlinedButton(
                        onClick = onCheckAppUpdate,
                        border = BorderStroke(1.dp, if (hasAppUpdateAvailable) StatusSuccess else RoyalBlue),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (hasAppUpdateAvailable) StatusSuccess else RoyalBlue
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("profile_check_update_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.checkAppUpdateRow, fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = onSignOut,
                        border = BorderStroke(1.dp, StatusError.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("profile_signout_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Logout,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.signOutAccount, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun ProfileDetailRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = InkSecondary
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFontFamily,
            style = MaterialTheme.typography.labelMedium,
            color = InkPrimary,
            fontWeight = FontWeight.SemiBold
        )
    }
}
