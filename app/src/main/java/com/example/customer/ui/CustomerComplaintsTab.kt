package com.example.customer.ui

import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.customer.BillingProfile
import com.example.customer.ComplaintCategory
import com.example.customer.ComplaintPriority
import com.example.customer.ComplaintStatus
import com.example.customer.CustomerComplaint
import com.example.customer.CustomerUiState
import com.example.ui.theme.LightTextSecondary
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RocketBlue
import com.example.ui.theme.RocketCyan
import com.example.ui.theme.RocketNavyDeep
import com.example.ui.theme.RocketNavyElevated
import com.example.ui.theme.RocketNavySurface
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun CustomerComplaintsTab(
    profile: BillingProfile?,
    complaintsState: CustomerUiState<List<CustomerComplaint>>,
    statusFilter: ComplaintStatus?,
    unreadChatCount: Int = 0,
    onSelectFilter: (ComplaintStatus?) -> Unit,
    onOpenNewComplaint: () -> Unit,
    onOpenLiveChat: () -> Unit = {},
    onSelectComplaint: (CustomerComplaint) -> Unit,
    modifier: Modifier = Modifier
) {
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
            .testTag("customer_complaints_tab")
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = RocketNavySurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, RocketNavyElevated, RoundedCornerShape(20.dp))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(18.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = RocketBlue.copy(alpha = 0.25f),
                            shape = CircleShape,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.SupportAgent,
                                    contentDescription = null,
                                    tint = RocketCyan,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.complaint_center_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite,
                                fontWeight = FontWeight.Bold
                            )
                            val activeId = profile?.subscriberId?.takeIf { it.isNotBlank() }
                            Text(
                                text = if (activeId != null) {
                                    "PPPoE / Subscriber ID: $activeId"
                                } else {
                                    "Report speed, LOS red light, or billing issues"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = RocketCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Button(
                        onClick = onOpenNewComplaint,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RocketBlue,
                            contentColor = PureWhite
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("new_complaint_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.complaint_new_button),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    OutlinedButton(
                        onClick = onOpenLiveChat,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("support_tab_live_chat_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Chat,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (unreadChatCount > 0) {
                                "Live Chat with ISP Admin ($unreadChatCount new)"
                            } else {
                                "Live Chat with ISP Admin"
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }

        item {
            Surface(
                color = RocketNavySurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, RocketNavyElevated, RoundedCornerShape(16.dp))
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.padding(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Router,
                        contentDescription = null,
                        tint = RocketCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Quick Connection Self-Check",
                            style = MaterialTheme.typography.labelLarge,
                            color = PureWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "1. Check if ONU shows a blinking red LOS light (fiber cut).\n2. Restart router & ONU for 30 seconds.\n3. Verify due bill is cleared in Bill & Pay.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LightTextSecondary
                        )
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Your Complaint Tickets",
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${filteredComplaints.size} tickets",
                        style = MaterialTheme.typography.labelMedium,
                        color = LightTextSecondary
                    )
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = statusFilter == null,
                            onClick = { onSelectFilter(null) },
                            label = { Text("All") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RocketBlue,
                                selectedLabelColor = PureWhite,
                                containerColor = RocketNavySurface,
                                labelColor = LightTextSecondary
                            )
                        )
                    }
                    items(ComplaintStatus.entries) { st ->
                        FilterChip(
                            selected = statusFilter == st,
                            onClick = { onSelectFilter(st) },
                            label = { Text(st.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RocketBlue,
                                selectedLabelColor = PureWhite,
                                containerColor = RocketNavySurface,
                                labelColor = LightTextSecondary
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
                        CircularProgressIndicator(color = RocketCyan)
                    }
                }
            }

            is CustomerUiState.Error -> {
                item {
                    Text(
                        text = complaintsState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = StatusError
                    )
                }
            }

            is CustomerUiState.Success -> {
                if (filteredComplaints.isEmpty()) {
                    item {
                        Surface(
                            color = RocketNavySurface,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, RocketNavyElevated, RoundedCornerShape(16.dp))
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SupportAgent,
                                    contentDescription = null,
                                    tint = RocketCyan,
                                    modifier = Modifier.size(32.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = stringResource(R.string.complaint_empty_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PureWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.complaint_empty_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LightTextSecondary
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

    Surface(
        color = RocketNavySurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, RocketNavyElevated, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("complaint_item_${complaint.id}")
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
                    color = RocketNavyDeep,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = category.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = RocketCyan,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (priority == ComplaintPriority.URGENT) {
                        Surface(
                            color = StatusWarning.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "URGENT",
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusWarning,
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
                        tint = if (status == ComplaintStatus.RESOLVED) StatusSuccess else RocketCyan,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = status.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (status == ComplaintStatus.RESOLVED) StatusSuccess else RocketCyan
                    )
                }
            }

            Text(
                text = complaint.subject,
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = complaint.description,
                style = MaterialTheme.typography.bodyMedium,
                color = LightTextSecondary,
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
                    color = LightTextSecondary
                )
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = LightTextSecondary
                )
            }
        }
    }
}
