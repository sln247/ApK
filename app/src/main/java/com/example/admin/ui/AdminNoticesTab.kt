package com.example.admin.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddAlert
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.customer.IspNotice
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminNoticesTab(
    notices: List<IspNotice>,
    isBusy: Boolean,
    onSaveNotice: (
        existing: IspNotice?,
        title: String,
        description: String,
        publishedDateLabel: String,
        active: Boolean,
        onSaved: () -> Unit
    ) -> Unit,
    onToggleActive: (IspNotice, Boolean) -> Unit,
    onPushNotification: (IspNotice) -> Unit,
    onDeleteNotice: (IspNotice) -> Unit,
    modifier: Modifier = Modifier
) {
    var editingNotice by remember { mutableStateOf<IspNotice?>(null) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var publishedDateLabel by remember { mutableStateOf(IspNotice.formatTodayLabel()) }
    var active by remember { mutableStateOf(true) }
    var formError by remember { mutableStateOf<String?>(null) }
    var noticePendingDelete by remember { mutableStateOf<IspNotice?>(null) }

    val colorScheme = MaterialTheme.colorScheme
    val activeCount = remember(notices) { notices.count { it.active } }

    fun resetForm() {
        editingNotice = null
        title = ""
        description = ""
        publishedDateLabel = IspNotice.formatTodayLabel()
        active = true
        formError = null
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxSize()
            .padding(14.dp)
            .testTag("admin_notices_tab")
    ) {
        item {
            Surface(
                color = colorScheme.surface,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = colorScheme.primaryContainer,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Campaign,
                                contentDescription = null,
                                tint = colorScheme.primary,
                                modifier = Modifier
                                    .padding(8.dp)
                                    .size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (editingNotice == null) {
                                    "Create & Push Notice"
                                } else {
                                    "Edit Notice"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Active notices stay pinned as a floating banner inside Rocket Care and notify customers.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedTextField(
                        value = title,
                        onValueChange = {
                            title = it.take(IspNotice.MAX_TITLE_LEN)
                            formError = null
                        },
                        label = { Text("Notice Title *") },
                        placeholder = { Text("e.g., Scheduled Fiber Maintenance") },
                        singleLine = true,
                        colors = noticeFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_notice_title_input")
                    )

                    OutlinedTextField(
                        value = description,
                        onValueChange = {
                            description = it.take(IspNotice.MAX_DESC_LEN)
                            formError = null
                        },
                        label = { Text("Notice Description *") },
                        placeholder = { Text("Write clear details for Rocket Care subscribers...") },
                        minLines = 2,
                        maxLines = 5,
                        colors = noticeFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_notice_description_input")
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = publishedDateLabel,
                            onValueChange = {
                                publishedDateLabel = it.take(IspNotice.MAX_DATE_LABEL_LEN)
                                formError = null
                            },
                            label = { Text("Published Date *") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.CalendarToday,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            colors = noticeFieldColors(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_notice_date_input")
                        )
                        FilterChip(
                            selected = false,
                            onClick = { publishedDateLabel = IspNotice.formatTodayLabel() },
                            label = { Text("Today") },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colorScheme.surfaceVariant,
                                labelColor = colorScheme.primary
                            )
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Active Status",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (active) {
                                    "Visible on Rocket Care floating banner & pushes alert"
                                } else {
                                    "Saved as inactive draft (hidden from Rocket Care)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = active,
                            onCheckedChange = { active = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = PureWhite,
                                checkedTrackColor = StatusSuccess
                            ),
                            modifier = Modifier
                                .testTag("admin_notice_active_switch")
                                .semantics { contentDescription = "Toggle notice active status" }
                        )
                    }

                    if (!formError.isNullOrBlank()) {
                        Text(
                            text = formError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = StatusError,
                            modifier = Modifier.testTag("admin_notice_form_error")
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (editingNotice != null) {
                            OutlinedButton(
                                onClick = { resetForm() },
                                enabled = !isBusy,
                                modifier = Modifier
                                    .weight(0.42f)
                                    .height(48.dp)
                                    .testTag("admin_notice_cancel_edit_button")
                            ) {
                                Text("Cancel Edit")
                            }
                        }
                        Button(
                            onClick = {
                                val err = IspNotice.validateInput(title, description, publishedDateLabel)
                                if (err != null) {
                                    formError = err
                                } else {
                                    onSaveNotice(
                                        editingNotice,
                                        title.trim(),
                                        description.trim(),
                                        publishedDateLabel.trim().ifBlank { IspNotice.formatTodayLabel() },
                                        active
                                    ) {
                                        resetForm()
                                    }
                                }
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RoyalBlue,
                                contentColor = PureWhite
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("admin_notice_save_button")
                        ) {
                            Icon(
                                imageVector = if (editingNotice == null) {
                                    Icons.Rounded.AddAlert
                                } else {
                                    Icons.Rounded.NotificationsActive
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (editingNotice == null) {
                                    "Publish Notice"
                                } else {
                                    "Update Notice"
                                },
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Synced Notices (${notices.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    color = if (activeCount > 0) StatusSuccess.copy(alpha = 0.14f) else colorScheme.surfaceVariant,
                    shape = CircleShape
                ) {
                    Text(
                        text = "$activeCount Active",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (activeCount > 0) StatusSuccess else colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (notices.isEmpty()) {
            item {
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No notices published yet. Create one above to pin a floating banner and notify all Rocket Care customers.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            items(notices, key = { it.id }) { item ->
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        1.dp,
                        if (item.active) StatusSuccess.copy(alpha = 0.55f) else colorScheme.outline
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_notice_card_${item.id}")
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
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        color = if (item.active) {
                                            StatusSuccess.copy(alpha = 0.14f)
                                        } else {
                                            colorScheme.surfaceVariant
                                        },
                                        shape = CircleShape
                                    ) {
                                        Text(
                                            text = if (item.active) "ACTIVE" else "INACTIVE",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (item.active) StatusSuccess else colorScheme.onSurfaceVariant,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    if (item.pushSequence > 0L) {
                                        Text(
                                            text = "Push #${item.pushSequence}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = item.active,
                                onCheckedChange = { checked -> onToggleActive(item, checked) },
                                enabled = !isBusy,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = PureWhite,
                                    checkedTrackColor = StatusSuccess
                                ),
                                modifier = Modifier
                                    .testTag("admin_notice_toggle_${item.id}")
                                    .semantics {
                                        contentDescription = if (item.active) {
                                            "Deactivate ${item.title}"
                                        } else {
                                            "Activate ${item.title}"
                                        }
                                    }
                            )
                        }

                        Text(
                            text = item.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = "Published: ${item.publishedDateLabel.ifBlank { IspNotice.formatTodayLabel(item.publishedAtMs) }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant
                        )

                        HorizontalDivider(color = colorScheme.outline.copy(alpha = 0.6f))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    editingNotice = item
                                    title = item.title
                                    description = item.description
                                    publishedDateLabel = item.publishedDateLabel.ifBlank {
                                        IspNotice.formatTodayLabel(item.publishedAtMs)
                                    }
                                    active = item.active
                                    formError = null
                                },
                                enabled = !isBusy,
                                modifier = Modifier
                                    .height(42.dp)
                                    .testTag("admin_notice_edit_${item.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Edit")
                            }

                            Button(
                                onClick = { onPushNotification(item) },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StatusWarning,
                                    contentColor = PureWhite
                                ),
                                modifier = Modifier
                                    .height(42.dp)
                                    .testTag("admin_notice_push_${item.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Push / Notify")
                            }

                            IconButton(
                                onClick = { noticePendingDelete = item },
                                enabled = !isBusy,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("admin_notice_delete_${item.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete ${item.title}",
                                    tint = StatusError
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    noticePendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!isBusy) noticePendingDelete = null },
            containerColor = colorScheme.surface,
            titleContentColor = colorScheme.onSurface,
            textContentColor = colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "Delete Notice?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Remove \"${target.title}\" permanently? It will immediately disappear from Rocket Care.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteNotice(target)
                        if (editingNotice?.id == target.id) {
                            resetForm()
                        }
                        noticePendingDelete = null
                    },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StatusError,
                        contentColor = PureWhite
                    ),
                    modifier = Modifier.testTag("admin_notice_confirm_delete_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { noticePendingDelete = null },
                    enabled = !isBusy
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun noticeFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    cursorColor = MaterialTheme.colorScheme.primary
)
