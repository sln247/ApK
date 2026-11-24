package com.example.customer.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.customer.BillingProfile
import com.example.customer.ComplaintCategory
import com.example.customer.ComplaintPriority
import com.example.customer.ComplaintStatus
import com.example.customer.CustomerComplaint
import com.example.ui.components.ProvideSafeTextToolbar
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubmitComplaintDialog(
    profile: BillingProfile?,
    prefilledSubscriberId: String,
    isBusy: Boolean,
    initialCategory: ComplaintCategory = ComplaintCategory.CONNECTION_DOWN,
    initialSubject: String = "",
    initialDescription: String = "",
    onSubmit: (
        subscriberId: String,
        phoneNumber: String,
        category: ComplaintCategory,
        priority: ComplaintPriority,
        subject: String,
        description: String
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var subscriberId by remember(profile, prefilledSubscriberId) {
        mutableStateOf(
            profile?.subscriberId?.takeIf { it.isNotBlank() } ?: prefilledSubscriberId
        )
    }
    var phoneNumber by remember(profile) {
        mutableStateOf(profile?.phoneNumber.orEmpty())
    }
    var category by remember(initialCategory) { mutableStateOf(initialCategory) }
    var priority by remember { mutableStateOf(ComplaintPriority.NORMAL) }
    var subject by remember(initialSubject) { mutableStateOf(initialSubject) }
    var description by remember(initialDescription) { mutableStateOf(initialDescription) }

    val textFieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = RocketCyan,
        unfocusedBorderColor = RocketNavyElevated,
        focusedLabelColor = RocketCyan,
        unfocusedLabelColor = LightTextSecondary,
        focusedTextColor = PureWhite,
        unfocusedTextColor = PureWhite,
        cursorColor = RocketCyan
    )

    val focusManager = LocalFocusManager.current

    AlertDialog(
        onDismissRequest = {
            if (!isBusy) {
                focusManager.clearFocus(force = true)
                onDismiss()
            }
        },
        containerColor = RocketNavySurface,
        titleContentColor = PureWhite,
        textContentColor = PureWhite,
        title = {
            Text(
                text = "Submit ISP Complaint",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            ProvideSafeTextToolbar {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                OutlinedTextField(
                    value = subscriberId,
                    onValueChange = { subscriberId = it },
                    label = { Text("ID/IP (PPPoE Username) *") },
                    singleLine = true,
                    colors = textFieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("complaint_subscriber_input")
                )

                OutlinedTextField(
                    value = phoneNumber,
                    onValueChange = { phoneNumber = it },
                    label = { Text("Callback Mobile Number") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    colors = textFieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("complaint_phone_input")
                )

                Text(
                    text = "Issue Category",
                    style = MaterialTheme.typography.labelMedium,
                    color = RocketCyan
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ComplaintCategory.entries.forEach { item ->
                        FilterChip(
                            selected = category == item,
                            onClick = {
                                category = item
                                if (subject.isBlank()) {
                                    subject = item.label
                                }
                            },
                            label = { Text(item.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RocketBlue,
                                selectedLabelColor = PureWhite,
                                containerColor = RocketNavyElevated,
                                labelColor = LightTextSecondary
                            )
                        )
                    }
                }

                Text(
                    text = "Priority",
                    style = MaterialTheme.typography.labelMedium,
                    color = RocketCyan
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ComplaintPriority.entries.forEach { item ->
                        val selected = priority == item
                        FilterChip(
                            selected = selected,
                            onClick = { priority = item },
                            label = { Text(item.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = if (item == ComplaintPriority.URGENT) {
                                    StatusWarning
                                } else {
                                    RocketBlue
                                },
                                selectedLabelColor = PureWhite,
                                containerColor = RocketNavyElevated,
                                labelColor = LightTextSecondary
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = subject,
                    onValueChange = { subject = it },
                    label = { Text("Complaint Subject *") },
                    singleLine = true,
                    colors = textFieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("complaint_subject_input")
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Describe the Problem (LOS light, speed, TxnID) *") },
                    minLines = 3,
                    maxLines = 5,
                    colors = textFieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("complaint_description_input")
                )
            }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onSubmit(
                        subscriberId,
                        phoneNumber,
                        category,
                        priority,
                        subject,
                        description
                    )
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RocketBlue,
                    contentColor = PureWhite
                ),
                modifier = Modifier.testTag("confirm_submit_complaint_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = PureWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text("Submit Ticket")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onDismiss()
                },
                enabled = !isBusy
            ) {
                Text("Cancel", color = RocketCyan)
            }
        }
    )
}

@Composable
fun ComplaintDetailDialog(
    complaint: CustomerComplaint,
    isBusy: Boolean,
    onResolve: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val category = ComplaintCategory.fromRaw(complaint.category)
    val priority = ComplaintPriority.fromRaw(complaint.priority)
    val status = ComplaintStatus.fromRaw(complaint.status)
    val dateLabel = remember(complaint.createdAt) {
        val date = complaint.createdAt?.toDate()
        if (date != null) SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(date) else "Just now"
    }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        containerColor = RocketNavySurface,
        titleContentColor = PureWhite,
        textContentColor = PureWhite,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = when (status) {
                        ComplaintStatus.RESOLVED -> StatusSuccess.copy(alpha = 0.2f)
                        ComplaintStatus.IN_PROGRESS -> StatusWarning.copy(alpha = 0.2f)
                        ComplaintStatus.OPEN -> RocketBlue.copy(alpha = 0.25f)
                    },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = status.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = when (status) {
                            ComplaintStatus.RESOLVED -> StatusSuccess
                            ComplaintStatus.IN_PROGRESS -> StatusWarning
                            ComplaintStatus.OPEN -> RocketCyan
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    color = RocketNavyDeep,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, RocketNavyElevated, RoundedCornerShape(14.dp))
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Text(
                            text = complaint.subject,
                            style = MaterialTheme.typography.titleMedium,
                            color = PureWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = complaint.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = LightTextSecondary
                        )
                    }
                }

                DetailRow(label = "ID/IP (PPPoE)", value = complaint.subscriberId)
                DetailRow(label = "Priority", value = priority.label)
                if (complaint.phoneNumber.isNotBlank()) {
                    DetailRow(label = "Phone", value = complaint.phoneNumber)
                }
                DetailRow(label = "Submitted", value = dateLabel)

                if (status != ComplaintStatus.RESOLVED) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (status == ComplaintStatus.OPEN) {
                            OutlinedButton(
                                onClick = onDelete,
                                enabled = !isBusy,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Delete")
                            }
                        }

                        Button(
                            onClick = onResolve,
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StatusSuccess,
                                contentColor = PureWhite
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Mark Resolved")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) {
                Text("Close", color = RocketCyan)
            }
        }
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = LightTextSecondary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = PureWhite
        )
    }
}
