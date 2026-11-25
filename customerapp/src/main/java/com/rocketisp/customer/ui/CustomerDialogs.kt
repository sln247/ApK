package com.rocketisp.customer.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.rocketisp.customer.R
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ComplaintCategory
import com.rocketisp.customer.model.ComplaintPriority
import com.rocketisp.customer.model.ComplaintStatus
import com.rocketisp.customer.model.CustomerComplaint
import com.rocketisp.customer.model.IspPublicConfig
import com.rocketisp.customer.model.MfsGateway
import com.rocketisp.customer.model.MfsPayment
import com.rocketisp.customer.model.PaymentCategory
import com.rocketisp.customer.model.PaymentStatus
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.theme.LightTextSecondary
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RocketBlue
import com.rocketisp.customer.ui.theme.RocketCyan
import com.rocketisp.customer.ui.theme.RocketNavyDeep
import com.rocketisp.customer.ui.theme.RocketNavyElevated
import com.rocketisp.customer.ui.theme.RocketNavySurface
import com.rocketisp.customer.ui.theme.StatusError
import com.rocketisp.customer.ui.theme.StatusSuccess
import com.rocketisp.customer.ui.theme.StatusWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LinkPppoeAccountDialog(
    isBusy: Boolean,
    initialUsername: String = "",
    onLink: (pppoeUsername: String, pppoePassword: String) -> Unit,
    onDismiss: () -> Unit
) {
    var username by remember(initialUsername) { mutableStateOf(initialUsername) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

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
                text = "Connect PPPoE Account",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            ProvideSafeTextToolbar {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter your ID/IP (PPPoE Username) and Portal Password to sync your live package, due bill, and Send Money wallets from Admin Panel.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LightTextSecondary
                    )
                    PortalTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = "ID/IP (PPPoE Username) *",
                        tag = "link_pppoe_username_input"
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("PPPoE / Portal Password *") },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { passwordVisible = !passwordVisible },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = if (passwordVisible) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = stringResource(
                                        if (passwordVisible) R.string.cd_hide_password else R.string.cd_show_password
                                    ),
                                    tint = LightTextSecondary
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RocketCyan,
                            unfocusedBorderColor = RocketNavyElevated,
                            focusedLabelColor = RocketCyan,
                            unfocusedLabelColor = LightTextSecondary,
                            focusedTextColor = PureWhite,
                            unfocusedTextColor = PureWhite,
                            cursorColor = RocketCyan
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("link_pppoe_password_input")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onLink(username, password)
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RocketBlue,
                    contentColor = PureWhite
                ),
                modifier = Modifier.testTag("confirm_link_pppoe_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = PureWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text("Connect Account")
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
fun ContactProfileDialog(
    existingProfile: BillingProfile,
    isBusy: Boolean,
    onSave: (customerName: String, phoneNumber: String) -> Unit,
    onDismiss: () -> Unit
) {
    var customerName by remember(existingProfile) { mutableStateOf(existingProfile.customerName) }
    var phoneNumber by remember(existingProfile) { mutableStateOf(existingProfile.phoneNumber) }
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
                text = "Edit Contact Details",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            ProvideSafeTextToolbar {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Package, Monthly Tariff, and Due Balance are synced directly from Rocket ISP Admin Panel.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary
                    )
                    PortalTextField(
                        value = customerName,
                        onValueChange = { customerName = it },
                        label = "Customer Name *",
                        tag = "contact_name_input"
                    )
                    PortalTextField(
                        value = phoneNumber,
                        onValueChange = { phoneNumber = it },
                        label = "Contact Phone Number",
                        keyboardType = KeyboardType.Phone,
                        tag = "contact_phone_input"
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onSave(customerName, phoneNumber)
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RocketBlue,
                    contentColor = PureWhite
                ),
                modifier = Modifier.testTag("save_contact_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = PureWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text("Save Contact")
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubmitPaymentDialog(
    initialGateway: MfsGateway,
    profile: BillingProfile?,
    fallbackSubscriberId: String = "",
    ispConfig: IspPublicConfig? = null,
    isBusy: Boolean,
    onCopyMerchantNumber: (gatewayName: String, number: String) -> Unit,
    onSubmit: (
        subscriberId: String,
        gateway: MfsGateway,
        amountText: String,
        transactionId: String,
        senderNumber: String,
        billingMonth: String,
        paymentType: PaymentCategory,
        note: String
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val defaultMonth = remember {
        SimpleDateFormat("MMMM yyyy", Locale.US).format(Date())
    }
    var gateway by remember(initialGateway) { mutableStateOf(initialGateway) }
    var subscriberId by remember(profile, fallbackSubscriberId) {
        mutableStateOf(profile?.subscriberId?.takeIf { it.isNotBlank() } ?: fallbackSubscriberId)
    }
    var amountText by remember(profile) {
        val suggested = when {
            (profile?.dueAmountBdt ?: 0L) > 0L -> profile!!.dueAmountBdt
            (profile?.monthlyFeeBdt ?: 0L) > 0L -> profile!!.monthlyFeeBdt
            else -> 1000L
        }
        mutableStateOf(suggested.toString())
    }
    var transactionId by remember { mutableStateOf("") }
    var senderNumber by remember(profile) { mutableStateOf(profile?.phoneNumber.orEmpty()) }
    var billingMonth by remember { mutableStateOf(defaultMonth) }
    var paymentType by remember { mutableStateOf(PaymentCategory.MONTHLY_BILL) }
    var note by remember { mutableStateOf("") }

    val sendMoneyNumber = ispConfig?.merchantNumberFor(gateway)?.takeIf { it.isNotBlank() }
        ?: profile?.merchantNumberFor(gateway).orEmpty()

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
                text = "${gateway.displayName} Send Money Verify",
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
                    Text(
                        text = "Select Send Money Method",
                        style = MaterialTheme.typography.labelMedium,
                        color = RocketCyan
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MfsGateway.entries.forEach { item ->
                            val selected = item == gateway
                            Surface(
                                color = if (selected) item.brandColor else RocketNavyElevated,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { gateway = item }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = item.displayName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = PureWhite
                                    )
                                }
                            }
                        }
                    }

                    if (sendMoneyNumber.isNotBlank()) {
                        Surface(
                            color = RocketNavyDeep,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    1.dp,
                                    gateway.brandColor.copy(alpha = 0.5f),
                                    RoundedCornerShape(12.dp)
                                )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "ISP ${gateway.displayName} Send Money No.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LightTextSecondary
                                    )
                                    Text(
                                        text = sendMoneyNumber,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = PureWhite,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        onCopyMerchantNumber(gateway.displayName, sendMoneyNumber)
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy ${gateway.displayName} number",
                                        tint = RocketCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Copy", color = RocketCyan)
                                }
                            }
                        }
                    }

                    PortalTextField(
                        value = subscriberId,
                        onValueChange = { subscriberId = it },
                        label = "ID/IP (PPPoE Username) *",
                        tag = "payment_subscriber_id_input"
                    )
                    PortalTextField(
                        value = amountText,
                        onValueChange = { amountText = it.filter { ch -> ch.isDigit() } },
                        label = "Send Money Amount (৳ BDT) *",
                        keyboardType = KeyboardType.Number,
                        tag = "payment_amount_input"
                    )
                    PortalTextField(
                        value = transactionId,
                        onValueChange = { transactionId = it.uppercase() },
                        label = "${gateway.displayName} TxnID *",
                        capitalization = KeyboardCapitalization.Characters,
                        tag = "payment_trx_input"
                    )
                    PortalTextField(
                        value = senderNumber,
                        onValueChange = { senderNumber = it },
                        label = "Sender Account Number (01XXXXXXXXX) *",
                        keyboardType = KeyboardType.Phone,
                        tag = "payment_sender_input"
                    )
                    PortalTextField(
                        value = billingMonth,
                        onValueChange = { billingMonth = it },
                        label = "Billing Month *",
                        tag = "payment_month_input"
                    )

                    Text(
                        text = "Payment Purpose",
                        style = MaterialTheme.typography.labelMedium,
                        color = RocketCyan
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PaymentCategory.entries.forEach { category ->
                            FilterChip(
                                selected = paymentType == category,
                                onClick = { paymentType = category },
                                label = { Text(category.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = RocketBlue,
                                    selectedLabelColor = PureWhite,
                                    containerColor = RocketNavyElevated,
                                    labelColor = LightTextSecondary
                                )
                            )
                        }
                    }

                    PortalTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = "Reference Note (Optional)",
                        tag = "payment_note_input"
                    )

                    Surface(
                        color = RocketNavyDeep,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, RocketBlue.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = RocketCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Your TxnID & Account Number will be sent directly to Rocket ISP Admin. Your Due Balance clears automatically once Admin verifies.",
                                style = MaterialTheme.typography.bodySmall,
                                color = LightTextSecondary
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onSubmit(
                        subscriberId,
                        gateway,
                        amountText,
                        transactionId,
                        senderNumber,
                        billingMonth,
                        paymentType,
                        note
                    )
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = gateway.brandColor,
                    contentColor = PureWhite
                ),
                modifier = Modifier.testTag("confirm_submit_payment_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = PureWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text("Submit TxnID for Admin Verify")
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
fun PaymentReceiptDialog(
    payment: MfsPayment,
    isBusy: Boolean,
    onCopyTrxId: (String) -> Unit,
    onShareReceipt: (MfsPayment) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val gateway = MfsGateway.fromRaw(payment.gateway)
    val status = PaymentStatus.fromRaw(payment.status)
    val category = PaymentCategory.fromRaw(payment.paymentType)
    val timestampText = remember(payment.createdAt) {
        val date = payment.createdAt?.toDate()
        if (date != null) {
            SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(date)
        } else {
            "Just now"
        }
    }
    val statusBgColor = when (status) {
        PaymentStatus.VERIFIED -> StatusSuccess.copy(alpha = 0.2f)
        PaymentStatus.REJECTED -> StatusError.copy(alpha = 0.2f)
        PaymentStatus.SUBMITTED -> StatusWarning.copy(alpha = 0.2f)
    }
    val statusFgColor = when (status) {
        PaymentStatus.VERIFIED -> StatusSuccess
        PaymentStatus.REJECTED -> StatusError
        PaymentStatus.SUBMITTED -> StatusWarning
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
                    text = "${gateway.displayName} Receipt",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    color = statusBgColor,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = status.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = statusFgColor,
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
                        .border(1.dp, gateway.brandColor.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "৳${payment.amountBdt}",
                            style = MaterialTheme.typography.headlineLarge,
                            color = PureWhite,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${category.label} • ${payment.billingMonth}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RocketCyan
                        )
                    }
                }

                DetailRow(label = "ID/IP (PPPoE)", value = payment.subscriberId)
                DetailRow(label = "Send Money TxnID", value = payment.transactionId)
                DetailRow(label = "Account Number", value = payment.senderNumber)
                DetailRow(label = "Submitted At", value = timestampText)
                if (payment.note.isNotBlank()) {
                    DetailRow(
                        label = if (status == PaymentStatus.REJECTED) "Admin Reason" else "Note",
                        value = payment.note
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = { onCopyTrxId(payment.transactionId) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RocketCyan),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy TxnID")
                    }
                    OutlinedButton(
                        onClick = { onShareReceipt(payment) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = PureWhite),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("share_receipt_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Share")
                    }
                }

                if (status != PaymentStatus.VERIFIED) {
                    OutlinedButton(
                        onClick = onDelete,
                        enabled = !isBusy,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (status == PaymentStatus.REJECTED) {
                                "Remove Rejected Record"
                            } else {
                                "Cancel Verification Request"
                            }
                        )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubmitComplaintDialog(
    profile: BillingProfile?,
    fallbackSubscriberId: String = "",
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
    var subscriberId by remember(profile, fallbackSubscriberId) {
        mutableStateOf(profile?.subscriberId?.takeIf { it.isNotBlank() } ?: fallbackSubscriberId)
    }
    var phoneNumber by remember(profile) { mutableStateOf(profile?.phoneNumber.orEmpty()) }
    var category by remember(initialCategory) { mutableStateOf(initialCategory) }
    var priority by remember { mutableStateOf(ComplaintPriority.NORMAL) }
    var subject by remember(initialSubject) { mutableStateOf(initialSubject) }
    var description by remember(initialDescription) { mutableStateOf(initialDescription) }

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
                text = "Submit Support Ticket",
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
                    PortalTextField(
                        value = subscriberId,
                        onValueChange = { subscriberId = it },
                        label = "ID/IP (PPPoE Username) *",
                        tag = "complaint_subscriber_input"
                    )
                    PortalTextField(
                        value = phoneNumber,
                        onValueChange = { phoneNumber = it },
                        label = "Callback Mobile Number",
                        keyboardType = KeyboardType.Phone,
                        tag = "complaint_phone_input"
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
                            FilterChip(
                                selected = priority == item,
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

                    PortalTextField(
                        value = subject,
                        onValueChange = { subject = it },
                        label = "Ticket Subject *",
                        tag = "complaint_subject_input"
                    )
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Describe the Problem (LOS light, speed, TxnID) *") },
                        minLines = 3,
                        maxLines = 5,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RocketCyan,
                            unfocusedBorderColor = RocketNavyElevated,
                            focusedLabelColor = RocketCyan,
                            unfocusedLabelColor = LightTextSecondary,
                            focusedTextColor = PureWhite,
                            unfocusedTextColor = PureWhite,
                            cursorColor = RocketCyan
                        ),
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
                    onSubmit(subscriberId, phoneNumber, category, priority, subject, description)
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

@Composable
private fun PortalTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    tag: String = ""
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            capitalization = capitalization
        ),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = RocketCyan,
            unfocusedBorderColor = RocketNavyElevated,
            focusedLabelColor = RocketCyan,
            unfocusedLabelColor = LightTextSecondary,
            focusedTextColor = PureWhite,
            unfocusedTextColor = PureWhite,
            cursorColor = RocketCyan
        ),
        modifier = modifier
            .fillMaxWidth()
            .then(if (tag.isNotBlank()) Modifier.testTag(tag) else Modifier)
    )
}
