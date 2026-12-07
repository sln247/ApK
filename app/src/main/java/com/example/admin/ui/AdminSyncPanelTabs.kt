package com.example.admin.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Sync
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.customer.ConnectionStatus
import com.example.customer.ExtractedMainPanelSubscriber
import com.example.customer.IspPublicConfig
import com.example.customer.MainPanelDomBridge
import com.example.customer.SyncedSubscriber
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdminSyncMainPanelTab(
    isBusy: Boolean,
    extractedRows: List<ExtractedMainPanelSubscriber>,
    subscribers: List<SyncedSubscriber>,
    canFreshResync: Boolean,
    onCaptureFromMainPanel: () -> Unit,
    onClearCaptured: () -> Unit,
    onSyncCaptured: (String) -> Unit,
    onApplyBatchPassword: (String) -> Unit,
    onSyncLocalToCloud: () -> Unit,
    onDeleteSubscriber: (SyncedSubscriber) -> Unit,
    onDeleteAllSubscribers: (freshResync: Boolean) -> Unit,
    onUnlinkCustomer: (SyncedSubscriber) -> Unit,
    onSaveSingle: (
        subscriberId: String,
        pppoePassword: String,
        customerName: String,
        phoneNumber: String,
        packageName: String,
        monthlyFeeText: String,
        dueAmountText: String,
        billingCycle: String,
        connectionStatus: ConnectionStatus,
        onSuccess: () -> Unit
    ) -> Unit
) {
    var defaultPass by remember { mutableStateOf(MainPanelDomBridge.defaultPppoePortalPassword()) }
    var batchUnclaimedPass by remember { mutableStateOf(MainPanelDomBridge.defaultPppoePortalPassword()) }
    var showAddForm by remember { mutableStateOf(false) }
    var subscriberPendingDelete by remember { mutableStateOf<SyncedSubscriber?>(null) }
    var showClearAllDialog by remember { mutableStateOf(false) }

    var subId by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var custName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var pkg by remember { mutableStateOf("Rocket Fiber 50 Mbps") }
    var fee by remember { mutableStateOf("1000") }
    var due by remember { mutableStateOf("1000") }
    var cycle by remember { mutableStateOf("Monthly • Due 10th") }
    var status by remember { mutableStateOf(ConnectionStatus.DUE) }
    val unclaimedCount = remember(subscribers) { subscribers.count { it.claimToken.isBlank() } }
    val colorScheme = MaterialTheme.colorScheme

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp)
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
                    Text(
                        text = "Capture from Open Main Panel",
                        style = MaterialTheme.typography.titleSmall,
                        color = colorScheme.onSurface,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Open Clients or Due Customers table in Cloud Panel, then tap Capture to pull PPPoE IDs, packages & dues without exposing admin access.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onCaptureFromMainPanel,
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RoyalBlue,
                                contentColor = PureWhite
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("capture_main_panel_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Capture Page")
                        }
                        OutlinedButton(
                            onClick = { showAddForm = !showAddForm },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colorScheme.primary),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (showAddForm) "Hide" else "Manual")
                        }
                    }

                    if (extractedRows.isNotEmpty()) {
                        HorizontalDivider(color = colorScheme.outline)
                        Text(
                            text = "${extractedRows.size} subscriber(s) ready to sync",
                            style = MaterialTheme.typography.labelLarge,
                            color = StatusSuccess,
                            fontWeight = FontWeight.Bold
                        )
                        AdminDialogField(
                            value = defaultPass,
                            onValueChange = { defaultPass = it },
                            label = "Portal Password for Captured Customers *",
                            isPassword = true
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onClearCaptured,
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Clear")
                            }
                            Button(
                                onClick = { onSyncCaptured(defaultPass) },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StatusSuccess,
                                    contentColor = PureWhite
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Sync ${extractedRows.size}")
                            }
                        }
                    }
                }
            }
        }

        if (showAddForm) {
            item {
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Text(
                            text = "Add / Update Subscriber",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        AdminDialogField(
                            value = subId,
                            onValueChange = { subId = it },
                            label = "PPPoE Username / Customer ID *"
                        )
                        AdminDialogField(
                            value = pass,
                            onValueChange = { pass = it },
                            label = "PPPoE / Customer Password *",
                            isPassword = true
                        )
                        AdminDialogField(
                            value = custName,
                            onValueChange = { custName = it },
                            label = "Customer Name *"
                        )
                        AdminDialogField(
                            value = phone,
                            onValueChange = { phone = it },
                            label = "Phone Number",
                            keyboardType = KeyboardType.Phone
                        )
                        AdminDialogField(
                            value = pkg,
                            onValueChange = { pkg = it },
                            label = "Package *"
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AdminDialogField(
                                value = fee,
                                onValueChange = { fee = it.filter(Char::isDigit) },
                                label = "Monthly (৳) *",
                                keyboardType = KeyboardType.Number,
                                modifier = Modifier.weight(1f)
                            )
                            AdminDialogField(
                                value = due,
                                onValueChange = { due = it.filter(Char::isDigit) },
                                label = "Due (৳) *",
                                keyboardType = KeyboardType.Number,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        AdminDialogField(
                            value = cycle,
                            onValueChange = { cycle = it },
                            label = "Billing Cycle *"
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ConnectionStatus.entries.forEach { st ->
                                FilterChip(
                                    selected = status == st,
                                    onClick = { status = st },
                                    label = { Text(st.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = RoyalBlue,
                                        selectedLabelColor = PureWhite,
                                        containerColor = colorScheme.surfaceVariant,
                                        labelColor = colorScheme.onSurfaceVariant
                                    )
                                )
                            }
                        }
                        Button(
                            onClick = {
                                onSaveSingle(subId, pass, custName, phone, pkg, fee, due, cycle, status) {
                                    subId = ""
                                    pass = ""
                                    custName = ""
                                    phone = ""
                                    showAddForm = false
                                }
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RoyalBlue,
                                contentColor = PureWhite
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("admin_save_subscriber_button")
                        ) {
                            Text("Sync Subscriber to Customer Cloud")
                        }
                    }
                }
            }
        }

        if (unclaimedCount > 0) {
            item {
                Surface(
                    color = StatusWarning.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Text(
                            text = "$unclaimedCount Auto-Synced Client(s) Need Portal Password",
                            style = MaterialTheme.typography.titleSmall,
                            color = StatusWarning,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Main Panel hid their PPPoE passwords. Set a portal password once (or tap any client below to set individually).",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                        AdminDialogField(
                            value = batchUnclaimedPass,
                            onValueChange = { batchUnclaimedPass = it },
                            label = "Portal Password for Unclaimed Clients *",
                            isPassword = true
                        )
                        Button(
                            onClick = {
                                onApplyBatchPassword(batchUnclaimedPass)
                                batchUnclaimedPass = ""
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StatusWarning,
                                contentColor = PureWhite
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                        ) {
                            Text("Apply Password to $unclaimedCount Client(s)", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        item {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Synced Subscribers (${subscribers.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                if (subscribers.isNotEmpty() || canFreshResync) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (subscribers.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onSyncLocalToCloud,
                                enabled = !isBusy,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colorScheme.primary),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("admin_sync_local_cloud_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudSync,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Sync Cloud", maxLines = 1)
                            }
                        }
                        OutlinedButton(
                            onClick = { showClearAllDialog = true },
                            enabled = !isBusy,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("admin_clear_all_subscribers_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = null,
                                tint = StatusError,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (canFreshResync) "Clear / Fresh Sync" else "Clear All",
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        items(subscribers, key = { it.subscriberKey }) { item ->
            Surface(
                color = colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        subId = item.subscriberId
                        pass = if (item.claimToken.isBlank()) MainPanelDomBridge.defaultPppoePortalPassword() else ""
                        custName = item.customerName
                        phone = item.phoneNumber
                        pkg = item.packageName
                        fee = item.monthlyFeeBdt.toString()
                        due = item.dueAmountBdt.toString()
                        cycle = item.billingCycle
                        status = ConnectionStatus.fromRaw(item.connectionStatus)
                        showAddForm = true
                    }
                    .testTag("admin_synced_subscriber_${item.subscriberKey}")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 6.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${item.customerName} (${item.subscriberId})",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${item.packageName} • Fee ৳${item.monthlyFeeBdt}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                item.claimToken.isBlank() -> "Auto-synced • Needs Portal Password (tap to set)"
                                item.linkedUserId.isNotBlank() -> "Linked to Customer App"
                                else -> "Ready for customer PPPoE login"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                item.claimToken.isBlank() -> StatusWarning
                                item.linkedUserId.isNotBlank() -> StatusSuccess
                                else -> colorScheme.primary
                            }
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Due ৳${item.dueAmountBdt}",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (item.dueAmountBdt > 0L) StatusWarning else StatusSuccess,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = ConnectionStatus.fromRaw(item.connectionStatus).label,
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant
                        )
                        if (item.linkedUserId.isNotBlank()) {
                            TextButton(
                                onClick = { onUnlinkCustomer(item) },
                                enabled = !isBusy,
                                modifier = Modifier.testTag("admin_reset_link_${item.subscriberKey}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.LinkOff,
                                    contentDescription = null,
                                    tint = StatusWarning,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Reset Link",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StatusWarning
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { subscriberPendingDelete = item },
                        enabled = !isBusy,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("admin_delete_subscriber_${item.subscriberKey}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete ${item.subscriberId}",
                            tint = StatusError
                        )
                    }
                }
            }
        }
    }

    subscriberPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!isBusy) subscriberPendingDelete = null },
            containerColor = colorScheme.surface,
            titleContentColor = colorScheme.onSurface,
            textContentColor = colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "Delete ${target.subscriberId}?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Remove ${target.customerName} (${target.subscriberId}) from Cloud Sync & local cache? They will not appear in Synced Subscribers until synced again.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteSubscriber(target)
                        subscriberPendingDelete = null
                    },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StatusError,
                        contentColor = PureWhite
                    ),
                    modifier = Modifier.testTag("admin_confirm_delete_single_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { subscriberPendingDelete = null },
                    enabled = !isBusy
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { if (!isBusy) showClearAllDialog = false },
            containerColor = colorScheme.surface,
            titleContentColor = colorScheme.onSurface,
            textContentColor = colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "Clear & Fresh Re-Sync",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (canFreshResync) {
                        "Clear all ${subscribers.size} synced subscriber(s) from Cloud & local cache, or wipe old records and immediately re-sync fresh data from Main Panel Client List."
                    } else {
                        "Clear all ${subscribers.size} synced subscriber(s) from Cloud Sync & local cache?"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            onDeleteAllSubscribers(false)
                            showClearAllDialog = false
                        },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("admin_confirm_delete_all_only_button")
                    ) {
                        Text("Delete All", color = StatusError)
                    }
                    if (canFreshResync) {
                        Button(
                            onClick = {
                                onDeleteAllSubscribers(true)
                                showClearAllDialog = false
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RoyalBlue,
                                contentColor = PureWhite
                            ),
                            modifier = Modifier.testTag("admin_confirm_wipe_resync_button")
                        ) {
                            Text("Wipe & Fresh Sync")
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearAllDialog = false },
                    enabled = !isBusy
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
internal fun AdminWalletsTab(
    existing: IspPublicConfig?,
    isBusy: Boolean,
    onSave: (IspPublicConfig?, String, String, String, String, String) -> Unit
) {
    var ispName by remember(existing) { mutableStateOf(existing?.ispName ?: "Rocket Internet ISP") }
    var bkash by remember(existing) { mutableStateOf(existing?.bkashMerchantNumber.orEmpty()) }
    var nagad by remember(existing) { mutableStateOf(existing?.nagadMerchantNumber.orEmpty()) }
    var rocket by remember(existing) { mutableStateOf(existing?.rocketMerchantNumber.orEmpty()) }
    var notice by remember(existing) { mutableStateOf(existing?.supportNotice.orEmpty()) }
    val colorScheme = MaterialTheme.colorScheme

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = "Official ISP Send Money Numbers",
            style = MaterialTheme.typography.titleMedium,
            color = colorScheme.onSurface,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Customers automatically see these bKash, Nagad, and Rocket numbers in their Customer Portal without editing them.",
            style = MaterialTheme.typography.bodySmall,
            color = colorScheme.onSurfaceVariant
        )
        AdminDialogField(value = ispName, onValueChange = { ispName = it }, label = "ISP Name *")
        AdminDialogField(
            value = bkash,
            onValueChange = { bkash = it },
            label = "bKash Send Money No.",
            keyboardType = KeyboardType.Phone
        )
        AdminDialogField(
            value = nagad,
            onValueChange = { nagad = it },
            label = "Nagad Send Money No.",
            keyboardType = KeyboardType.Phone
        )
        AdminDialogField(
            value = rocket,
            onValueChange = { rocket = it },
            label = "Rocket Send Money No.",
            keyboardType = KeyboardType.Phone
        )
        AdminDialogField(
            value = notice,
            onValueChange = { notice = it },
            label = "Customer Notice (Optional)",
            singleLine = false
        )

        Spacer(modifier = Modifier.height(4.dp))
        Button(
            onClick = { onSave(existing, ispName, bkash, nagad, rocket, notice) },
            enabled = !isBusy,
            colors = ButtonDefaults.buttonColors(
                containerColor = RoyalBlue,
                contentColor = PureWhite
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text("Publish Wallets to Customer Portal")
        }
    }
}

@Composable
internal fun AdminDialogField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    isPassword: Boolean = false,
    singleLine: Boolean = true
) {
    val colorScheme = MaterialTheme.colorScheme
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = singleLine,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colorScheme.primary,
            unfocusedBorderColor = colorScheme.outline,
            focusedLabelColor = colorScheme.primary,
            unfocusedLabelColor = colorScheme.onSurfaceVariant,
            focusedTextColor = colorScheme.onSurface,
            unfocusedTextColor = colorScheme.onSurface,
            cursorColor = colorScheme.primary
        ),
        modifier = modifier.fillMaxWidth()
    )
}
