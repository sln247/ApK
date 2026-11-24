package com.example.customer.ui

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.customer.BillingProfile
import com.example.customer.ConnectionStatus
import com.example.customer.MfsGateway
import com.example.customer.MfsPayment
import com.example.customer.PaymentCategory
import com.example.customer.PaymentStatus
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillingProfileDialog(
    existingProfile: BillingProfile?,
    defaultName: String,
    prefilledSubscriberId: String = "",
    isBusy: Boolean,
    onSave: (
        customerName: String,
        subscriberId: String,
        phoneNumber: String,
        packageName: String,
        monthlyFeeText: String,
        dueAmountText: String,
        billingCycle: String,
        connectionStatus: ConnectionStatus,
        bkashMerchant: String,
        nagadMerchant: String,
        rocketMerchant: String
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var customerName by remember(existingProfile) {
        mutableStateOf(existingProfile?.customerName ?: defaultName)
    }
    var subscriberId by remember(existingProfile, prefilledSubscriberId) {
        mutableStateOf(
            existingProfile?.subscriberId?.takeIf { it.isNotBlank() } ?: prefilledSubscriberId
        )
    }
    var phoneNumber by remember(existingProfile) {
        mutableStateOf(existingProfile?.phoneNumber.orEmpty())
    }
    var packageName by remember(existingProfile) {
        mutableStateOf(existingProfile?.packageName ?: "Rocket Fiber 50 Mbps")
    }
    var monthlyFeeText by remember(existingProfile) {
        mutableStateOf(existingProfile?.monthlyFeeBdt?.toString() ?: "1000")
    }
    var dueAmountText by remember(existingProfile) {
        mutableStateOf(existingProfile?.dueAmountBdt?.toString() ?: "1000")
    }
    var billingCycle by remember(existingProfile) {
        mutableStateOf(existingProfile?.billingCycle ?: "Monthly • Due 10th")
    }
    var connectionStatus by remember(existingProfile) {
        mutableStateOf(ConnectionStatus.fromRaw(existingProfile?.connectionStatus))
    }
    var bkashMerchant by remember(existingProfile) {
        mutableStateOf(existingProfile?.bkashMerchantNumber.orEmpty())
    }
    var nagadMerchant by remember(existingProfile) {
        mutableStateOf(existingProfile?.nagadMerchantNumber.orEmpty())
    }
    var rocketMerchant by remember(existingProfile) {
        mutableStateOf(existingProfile?.rocketMerchantNumber.orEmpty())
    }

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
                text = stringResource(R.string.billing_profile_dialog_title),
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
                    value = customerName,
                    onValueChange = { customerName = it },
                    label = "Customer Name *",
                    tag = "profile_name_input"
                )
                PortalTextField(
                    value = subscriberId,
                    onValueChange = { subscriberId = it },
                    label = "ID/IP (PPPoE Username) *",
                    tag = "profile_subscriber_id_input"
                )
                PortalTextField(
                    value = phoneNumber,
                    onValueChange = { phoneNumber = it },
                    label = "Contact Phone Number",
                    keyboardType = KeyboardType.Phone,
                    tag = "profile_phone_input"
                )
                PortalTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = "Internet Package *",
                    tag = "profile_package_input"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PortalTextField(
                        value = monthlyFeeText,
                        onValueChange = { monthlyFeeText = it.filter { ch -> ch.isDigit() } },
                        label = "Monthly (৳) *",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(1f),
                        tag = "profile_monthly_fee_input"
                    )
                    PortalTextField(
                        value = dueAmountText,
                        onValueChange = { dueAmountText = it.filter { ch -> ch.isDigit() } },
                        label = "Current Due (৳) *",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(1f),
                        tag = "profile_due_amount_input"
                    )
                }
                PortalTextField(
                    value = billingCycle,
                    onValueChange = { billingCycle = it },
                    label = "Billing Cycle *",
                    tag = "profile_cycle_input"
                )

                Text(
                    text = "Connection Status",
                    style = MaterialTheme.typography.labelMedium,
                    color = RocketCyan
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConnectionStatus.entries.forEach { status ->
                        FilterChip(
                            selected = connectionStatus == status,
                            onClick = { connectionStatus = status },
                            label = { Text(status.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RocketBlue,
                                selectedLabelColor = PureWhite,
                                containerColor = RocketNavyElevated,
                                labelColor = LightTextSecondary
                            )
                        )
                    }
                }

                HorizontalDivider(color = RocketNavyElevated)

                Text(
                    text = "ISP Send Money Wallet Numbers (Optional)",
                    style = MaterialTheme.typography.labelMedium,
                    color = RocketCyan
                )
                PortalTextField(
                    value = bkashMerchant,
                    onValueChange = { bkashMerchant = it },
                    label = "bKash Send Money No.",
                    keyboardType = KeyboardType.Phone,
                    tag = "profile_bkash_merchant_input"
                )
                PortalTextField(
                    value = nagadMerchant,
                    onValueChange = { nagadMerchant = it },
                    label = "Nagad Send Money No.",
                    keyboardType = KeyboardType.Phone,
                    tag = "profile_nagad_merchant_input"
                )
                PortalTextField(
                    value = rocketMerchant,
                    onValueChange = { rocketMerchant = it },
                    label = "Rocket Send Money No.",
                    keyboardType = KeyboardType.Phone,
                    tag = "profile_rocket_merchant_input"
                )
            }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onSave(
                        customerName,
                        subscriberId,
                        phoneNumber,
                        packageName,
                        monthlyFeeText,
                        dueAmountText,
                        billingCycle,
                        connectionStatus,
                        bkashMerchant,
                        nagadMerchant,
                        rocketMerchant
                    )
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RocketBlue,
                    contentColor = PureWhite
                ),
                modifier = Modifier.testTag("save_billing_profile_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = PureWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text("Save Details")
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
    ispConfig: com.example.customer.IspPublicConfig? = null,
    prefilledSubscriberId: String = "",
    isBusy: Boolean,
    onCopyMerchantNumber: ((gatewayName: String, number: String) -> Unit)? = null,
    onSubmit: (
        subscriberId: String,
        gateway: MfsGateway,
        amountText: String,
        transactionId: String,
        senderNumber: String,
        billingMonth: String,
        paymentType: PaymentCategory,
        note: String,
        verifyImmediately: Boolean
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val defaultMonth = remember {
        SimpleDateFormat("MMMM yyyy", Locale.US).format(Date())
    }
    var gateway by remember(initialGateway) { mutableStateOf(initialGateway) }
    var subscriberId by remember(profile, prefilledSubscriberId) {
        mutableStateOf(
            profile?.subscriberId?.takeIf { it.isNotBlank() } ?: prefilledSubscriberId
        )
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
    var verifyImmediately by remember { mutableStateOf(true) }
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
                            if (onCopyMerchantNumber != null) {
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

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { verifyImmediately = !verifyImmediately }
                        .padding(vertical = 4.dp)
                        .testTag("payment_verify_immediately_checkbox")
                ) {
                    Checkbox(
                        checked = verifyImmediately,
                        onCheckedChange = { verifyImmediately = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = StatusSuccess,
                            uncheckedColor = LightTextSecondary,
                            checkmarkColor = PureWhite
                        )
                    )
                    Text(
                        text = "Verify TxnID & Account Number now and mark bill Paid",
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary
                    )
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
                        note,
                        verifyImmediately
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
                    Text(if (verifyImmediately) "Verify & Pay Bill" else "Submit Pending")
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
fun VerifyPaymentDialog(
    payment: MfsPayment,
    isBusy: Boolean,
    onVerify: (enteredTrxId: String, enteredAccountNumber: String) -> Unit,
    onDismiss: () -> Unit
) {
    val gateway = MfsGateway.fromRaw(payment.gateway)
    var trxInput by remember(payment.id) { mutableStateOf("") }
    var accountInput by remember(payment.id) { mutableStateOf("") }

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
                text = "Verify ${gateway.displayName} Send Money",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            ProvideSafeTextToolbar {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Confirm your ${gateway.displayName} TxnID and Sender Account Number to mark ৳${payment.amountBdt} (${payment.billingMonth}) as Paid.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LightTextSecondary
                    )
                    Surface(
                        color = RocketNavyDeep,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Text(
                                text = "PPPoE / Subscriber ID: ${payment.subscriberId}",
                                style = MaterialTheme.typography.labelMedium,
                                color = RocketCyan
                            )
                            Text(
                                text = "Submitted TxnID: ${payment.transactionId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = LightTextSecondary
                            )
                        }
                    }
                    PortalTextField(
                        value = trxInput,
                        onValueChange = { trxInput = it.uppercase() },
                        label = "Confirm Send Money TxnID *",
                        capitalization = KeyboardCapitalization.Characters,
                        tag = "verify_trx_input"
                    )
                    PortalTextField(
                        value = accountInput,
                        onValueChange = { accountInput = it },
                        label = "Confirm Sender Account Number *",
                        keyboardType = KeyboardType.Phone,
                        tag = "verify_account_input"
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onVerify(trxInput, accountInput)
                },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = StatusSuccess,
                    contentColor = PureWhite
                ),
                modifier = Modifier.testTag("confirm_verify_payment_button")
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        color = PureWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text("Verify & Mark Paid")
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
    onShareReceipt: ((MfsPayment) -> Unit)? = null,
    onVerify: () -> Unit,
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
                    color = if (status == PaymentStatus.VERIFIED) {
                        StatusSuccess.copy(alpha = 0.2f)
                    } else {
                        RocketBlue.copy(alpha = 0.25f)
                    },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = status.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (status == PaymentStatus.VERIFIED) StatusSuccess else RocketCyan,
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

                ReceiptRow(label = "ID/IP (PPPoE)", value = payment.subscriberId)
                ReceiptRow(label = "Send Money TxnID", value = payment.transactionId)
                ReceiptRow(label = "Account Number", value = payment.senderNumber)
                ReceiptRow(label = "Submitted At", value = timestampText)
                if (payment.note.isNotBlank()) {
                    ReceiptRow(label = "Note", value = payment.note)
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
                    if (onShareReceipt != null) {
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
                }

                if (status != PaymentStatus.VERIFIED) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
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

                        Button(
                            onClick = onVerify,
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
                            Text("Verify TxnID")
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
private fun ReceiptRow(label: String, value: String) {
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
                text = "Connect Main Panel PPPoE Account",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            ProvideSafeTextToolbar {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter your ID/IP (PPPoE Username) and Portal Password to sync your live package, due bill, and Send Money wallets.",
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
                            androidx.compose.ui.text.input.VisualTransformation.None
                        } else {
                            androidx.compose.ui.text.input.PasswordVisualTransformation()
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
