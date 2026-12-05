package com.rocketisp.customer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rocketisp.customer.R
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ComplaintCategory
import com.rocketisp.customer.model.ComplaintPriority
import com.rocketisp.customer.model.ComplaintStatus
import com.rocketisp.customer.model.CustomerComplaint
import com.rocketisp.customer.ui.components.RocketGradientButton
import com.rocketisp.customer.ui.components.RocketSurfaceCard
import com.rocketisp.customer.ui.theme.CardBorderBlue
import com.rocketisp.customer.ui.theme.DeepNavy
import com.rocketisp.customer.ui.theme.InkSecondary
import com.rocketisp.customer.ui.theme.LightBackground
import com.rocketisp.customer.ui.theme.LocalAppStrings
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RoyalBlue
import com.rocketisp.customer.ui.theme.SoftBlueTint
import com.rocketisp.customer.ui.theme.StatusSuccess
import com.rocketisp.customer.ui.theme.StatusWarning
import com.rocketisp.customer.ui.theme.StatusWarningSoft
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun CustomerSupportTab(
    profile: BillingProfile?,
    complaintsState: CustomerUiState<List<CustomerComplaint>>,
    statusFilter: ComplaintStatus?,
    unreadChatCount: Int,
    isScreenSharing: Boolean,
    onSelectFilter: (ComplaintStatus?) -> Unit,
    onOpenNewComplaint: () -> Unit,
    onOpenLiveChat: () -> Unit,
    onToggleScreenShare: () -> Unit,
    onSelectComplaint: (CustomerComplaint) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val allComplaints = (complaintsState as? CustomerUiState.Success)?.data.orEmpty()
    val filteredComplaints = remember(allComplaints, statusFilter) {
        if (statusFilter == null) allComplaints
        else allComplaints.filter { ComplaintStatus.fromRaw(it.status) == statusFilter }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .background(LightBackground)
            .testTag("customer_complaints_tab")
    ) {
        // Support Hero Card with Support Agent Artwork (matches bottom-right mockup)
        item {
            RocketSurfaceCard(cornerRadius = 22.dp) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_support_agent),
                            contentDescription = strings.supportCenterTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(92.dp)
                                .clip(RoundedCornerShape(18.dp))
                        )
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = strings.supportCenterTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = DeepNavy,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                color = SoftBlueTint,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, CardBorderBlue)
                            ) {
                                Text(
                                    text = strings.supportHeroQuote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DeepNavy,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                            profile?.subscriberId?.takeIf { it.isNotBlank() }?.let { activeId ->
                                Text(
                                    text = "${strings.subscriberIdPrefix}: $activeId",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RoyalBlue,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    RocketGradientButton(
                        onClick = onOpenNewComplaint,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_complaint_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.newTicketCta, fontWeight = FontWeight.Bold)
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = onOpenLiveChat,
                            border = BorderStroke(1.dp, RoyalBlue),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = RoyalBlue),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("complaints_live_chat_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Chat,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (unreadChatCount > 0) "${strings.liveChatCta} ($unreadChatCount)" else strings.liveChatCta,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = onToggleScreenShare,
                            border = BorderStroke(
                                1.dp,
                                if (isScreenSharing) StatusWarning else RoyalBlue
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (isScreenSharing) StatusWarning else RoyalBlue
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("complaints_screen_share_button")
                        ) {
                            Icon(
                                imageVector = if (isScreenSharing) {
                                    Icons.Rounded.StopScreenShare
                                } else {
                                    Icons.Rounded.ScreenShare
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isScreenSharing) strings.stopShareCta else strings.shareScreenCta,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Quick Self Check Guide
        item {
            Surface(
                color = SoftBlueTint,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, CardBorderBlue),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.padding(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Router,
                        contentDescription = null,
                        tint = RoyalBlue,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = strings.quickSelfCheckTitle,
                            style = MaterialTheme.typography.labelLarge,
                            color = DeepNavy,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = strings.quickSelfCheckSteps,
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary
                        )
                    }
                }
            }
        }

        // Ticket Filter Header
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = strings.yourTicketsTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = DeepNavy,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${filteredComplaints.size} ${strings.ticketsSuffix}",
                        style = MaterialTheme.typography.labelMedium,
                        color = InkSecondary
                    )
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = statusFilter == null,
                            onClick = { onSelectFilter(null) },
                            label = { Text(strings.allFilter) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RoyalBlue,
                                selectedLabelColor = PureWhite,
                                containerColor = PureWhite,
                                labelColor = InkSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = statusFilter == null,
                                borderColor = CardBorderBlue
                            )
                        )
                    }
                    items(ComplaintStatus.entries) { st ->
                        FilterChip(
                            selected = statusFilter == st,
                            onClick = { onSelectFilter(st) },
                            label = { Text(st.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RoyalBlue,
                                selectedLabelColor = PureWhite,
                                containerColor = PureWhite,
                                labelColor = InkSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = statusFilter == st,
                                borderColor = CardBorderBlue
                            )
                        )
                    }
                }
            }
        }

        when (complaintsState) {
            CustomerUiState.Loading -> {
                item {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp)
                    ) {
                        CircularProgressIndicator(color = RoyalBlue)
                    }
                }
            }

            is CustomerUiState.Error -> {
                item { ErrorBannerCard(message = complaintsState.message) }
            }

            is CustomerUiState.Success -> {
                if (filteredComplaints.isEmpty()) {
                    item {
                        RocketSurfaceCard(cornerRadius = 18.dp) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp)
                            ) {
                                Surface(
                                    color = SoftBlueTint,
                                    shape = CircleShape,
                                    modifier = Modifier.size(52.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.SupportAgent,
                                            contentDescription = null,
                                            tint = RoyalBlue,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = strings.noTicketsTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = DeepNavy,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = strings.noTicketsSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkSecondary
                                )
                            }
                        }
                    }
                } else {
                    items(filteredComplaints, key = { it.id }) { complaint ->
                        ComplaintRow(
                            complaint = complaint,
                            onClick = { onSelectComplaint(complaint) }
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun ComplaintRow(
    complaint: CustomerComplaint,
    onClick: () -> Unit
) {
    val category = ComplaintCategory.fromRaw(complaint.category)
    val priority = ComplaintPriority.fromRaw(complaint.priority)
    val status = ComplaintStatus.fromRaw(complaint.status)
    val dateLabel = remember(complaint.createdAt) {
        val date = complaint.createdAt?.toDate()
        if (date != null) SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(date) else "Pending sync"
    }

    RocketSurfaceCard(
        cornerRadius = 18.dp,
        onClick = onClick,
        modifier = Modifier.testTag("complaint_item_${complaint.id}")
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
                Surface(
                    color = SoftBlueTint,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = category.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = RoyalBlue,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (priority == ComplaintPriority.URGENT) {
                        Surface(
                            color = StatusWarningSoft,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "URGENT",
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusWarning,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Icon(
                        imageVector = if (status == ComplaintStatus.RESOLVED) {
                            Icons.Rounded.CheckCircle
                        } else {
                            Icons.Rounded.Schedule
                        },
                        contentDescription = null,
                        tint = if (status == ComplaintStatus.RESOLVED) StatusSuccess else RoyalBlue,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = status.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (status == ComplaintStatus.RESOLVED) StatusSuccess else RoyalBlue,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Text(
                text = complaint.subject,
                style = MaterialTheme.typography.titleMedium,
                color = DeepNavy,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = complaint.description,
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "ID: ${complaint.subscriberId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkSecondary
                )
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = InkSecondary
                )
            }
        }
    }
}
