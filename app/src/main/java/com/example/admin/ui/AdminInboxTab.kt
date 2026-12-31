package com.example.admin.ui

import com.example.customer.LinkRequest
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.customer.ComplaintStatus
import com.example.customer.CustomerComplaint
import com.example.customer.MfsGateway
import com.example.customer.MfsPayment
import com.example.customer.PaymentStatus
import com.example.customer.ScreenShareSession
import com.example.customer.SupportChatThread
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalBlue
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
internal fun AdminInboxTab(
    payments: List<MfsPayment>,
    complaints: List<CustomerComplaint>,
    chatThreads: List<SupportChatThread>,
    screenSessions: List<ScreenShareSession>,
    isBusy: Boolean,
    onCopyTrxId: (String) -> Unit,
    onVerifyPayment: (MfsPayment) -> Unit,
    onRejectPayment: (MfsPayment, String) -> Unit,
    onUpdateComplaint: (CustomerComplaint, ComplaintStatus) -> Unit,
    onOpenChatThread: (SupportChatThread) -> Unit,
    onOpenScreenViewer: (String) -> Unit,
    onRequestScreenShare: (String, String, String, String) -> Unit,
    onEndScreenShare: (String) -> Unit,
    linkRequests: List<LinkRequest> = emptyList(),
    onApproveLink: (LinkRequest) -> Unit = {},
    onRejectLink: (LinkRequest) -> Unit = {}
) {
    val pendingPayments = remember(payments) {
        payments.filter { PaymentStatus.fromRaw(it.status) == PaymentStatus.SUBMITTED }
    }
    val processedPayments = remember(payments) {
        payments.filter { PaymentStatus.fromRaw(it.status) != PaymentStatus.SUBMITTED }
    }
    var paymentToReject by remember { mutableStateOf<MfsPayment?>(null) }
    var rejectReason by remember { mutableStateOf("") }
    val colorScheme = MaterialTheme.colorScheme

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp)
    ) {
        if (linkRequests.isNotEmpty()) {
            item {
                Text(
                    text = "Account Link Requests (${linkRequests.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
            items(linkRequests, key = { "link_${it.userId}" }) { request ->
                Column {
                    Text("Subscriber: ${request.subscriberKey}", color = colorScheme.onSurface)
                    Text(
                        request.email.ifBlank { "No email" },
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    Row {
                        TextButton(onClick = { onApproveLink(request) }, enabled = !isBusy) { Text("Approve") }
                        TextButton(onClick = { onRejectLink(request) }, enabled = !isBusy) { Text("Reject") }
                    }
                }
            }
        }

        if (screenSessions.isNotEmpty()) {
            item {
                Text(
                    text = "Remote Screen Share Sessions (${screenSessions.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
            items(screenSessions, key = { "screen_${it.subscriberKey}" }) { session ->
                val statusColor = when (session.status) {
                    "SHARING" -> StatusSuccess
                    "REQUESTED" -> StatusWarning
                    else -> colorScheme.onSurfaceVariant
                }
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${session.customerName.ifBlank { session.subscriberId }} (${session.subscriberId})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${session.deviceInfo.ifBlank { "Rocket Care" }} • Frame #${session.frameSeq}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = session.status,
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { onOpenScreenViewer(session.subscriberKey) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = RoyalBlue,
                                    contentColor = PureWhite
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .testTag("inbox_view_screen_${session.subscriberKey}")
                            ) {
                                Icon(
                                    imageVector = if (session.status == "SHARING") Icons.Rounded.CastConnected else Icons.Rounded.ScreenShare,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (session.status == "SHARING") "View Live" else "Open Viewer")
                            }
                            if (session.status != "ENDED") {
                                OutlinedButton(
                                    onClick = { onEndScreenShare(session.subscriberKey) },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                                    modifier = Modifier
                                        .weight(0.6f)
                                        .height(44.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.StopScreenShare,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("End")
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Customer Live Chats (${chatThreads.size})",
                style = MaterialTheme.typography.titleSmall,
                color = colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
        }
        if (chatThreads.isEmpty()) {
            item {
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No customer chat conversations yet. Messages sent from Rocket Care will appear here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        } else {
            items(chatThreads, key = { "chat_${it.subscriberKey}" }) { thread ->
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        1.dp,
                        if (thread.unreadForAdmin > 0) StatusWarning.copy(alpha = 0.6f) else colorScheme.outline
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenChatThread(thread) }
                        .testTag("inbox_chat_thread_${thread.subscriberKey}")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${thread.customerName.ifBlank { thread.subscriberId }} (${thread.subscriberId})",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            if (thread.unreadForAdmin > 0) {
                                Surface(color = StatusWarning, shape = CircleShape) {
                                    Text(
                                        text = "${thread.unreadForAdmin} New",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PureWhite,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        if (thread.lastMessage.isNotBlank()) {
                            Text(
                                text = thread.lastMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { onOpenChatThread(thread) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = RoyalBlue,
                                    contentColor = PureWhite
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Chat,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Reply")
                            }
                            OutlinedButton(
                                onClick = {
                                    onRequestScreenShare(
                                        thread.subscriberKey,
                                        thread.subscriberId,
                                        thread.customerName,
                                        thread.linkedUserId
                                    )
                                },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colorScheme.primary),
                                modifier = Modifier
                                    .weight(0.75f)
                                    .height(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ScreenShare,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Screen")
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Pending TxnID Verification (${pendingPayments.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (pendingPayments.isNotEmpty()) StatusWarning else colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                if (pendingPayments.isNotEmpty()) {
                    Text(
                        text = "Due clears on Verify",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (pendingPayments.isEmpty()) {
            item {
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No pending customer TxnID requests right now. New payments from Rocket Care will appear here automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        } else {
            items(pendingPayments, key = { "pending_${it.userId}_${it.id}" }) { payment ->
                val gw = MfsGateway.fromRaw(payment.gateway)
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${gw.displayName} ৳${payment.amountBdt} • ${payment.subscriberId}",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = PaymentStatus.SUBMITTED.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusWarning
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "TxnID: ${payment.transactionId}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Sender: ${payment.senderNumber} • ${payment.billingMonth}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { onCopyTrxId(payment.transactionId) },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy TxnID",
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (payment.note.isNotBlank()) {
                            Text(
                                text = "Customer Note: ${payment.note}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    rejectReason = "TxnID did not match merchant statement."
                                    paymentToReject = payment
                                },
                                enabled = !isBusy,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                                modifier = Modifier
                                    .weight(0.4f)
                                    .height(44.dp)
                                    .testTag("admin_reject_payment_${payment.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Cancel,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Reject")
                            }
                            Button(
                                onClick = { onVerifyPayment(payment) },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StatusSuccess,
                                    contentColor = PureWhite
                                ),
                                modifier = Modifier
                                    .weight(0.6f)
                                    .height(44.dp)
                                    .testTag("admin_verify_payment_${payment.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Verify & Clear Due")
                            }
                        }
                    }
                }
            }
        }

        if (processedPayments.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Processed TxnID History (${processedPayments.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
            items(processedPayments, key = { "proc_${it.userId}_${it.id}" }) { payment ->
                val gw = MfsGateway.fromRaw(payment.gateway)
                val st = PaymentStatus.fromRaw(payment.status)
                Surface(
                    color = colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "${gw.displayName} ৳${payment.amountBdt} • ${payment.subscriberId}",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = st.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (st == PaymentStatus.VERIFIED) StatusSuccess else StatusError
                            )
                        }
                        Text(
                            text = "TxnID: ${payment.transactionId} • From: ${payment.senderNumber}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.primary
                        )
                        if (st == PaymentStatus.REJECTED && payment.note.isNotBlank()) {
                            Text(
                                text = "Reason: ${payment.note}",
                                style = MaterialTheme.typography.bodySmall,
                                color = StatusError
                            )
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Customer Complaints (${complaints.size})",
                style = MaterialTheme.typography.titleSmall,
                color = colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
        }
        items(complaints, key = { "comp_${it.userId}_${it.id}" }) { ticket ->
            val st = ComplaintStatus.fromRaw(ticket.status)
            Surface(
                color = colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "${ticket.subject} (${ticket.subscriberId})",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = st.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = when (st) {
                                ComplaintStatus.OPEN -> StatusWarning
                                ComplaintStatus.IN_PROGRESS -> colorScheme.primary
                                ComplaintStatus.RESOLVED -> StatusSuccess
                            }
                        )
                    }
                    Text(
                        text = ticket.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    if (st != ComplaintStatus.RESOLVED) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (st == ComplaintStatus.OPEN) {
                                OutlinedButton(
                                    onClick = { onUpdateComplaint(ticket, ComplaintStatus.IN_PROGRESS) },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("In Progress")
                                }
                            }
                            Button(
                                onClick = { onUpdateComplaint(ticket, ComplaintStatus.RESOLVED) },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StatusSuccess,
                                    contentColor = PureWhite
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Resolve")
                            }
                        }
                    }
                }
            }
        }
    }

    paymentToReject?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!isBusy) paymentToReject = null },
            containerColor = colorScheme.surface,
            titleContentColor = colorScheme.onSurface,
            textContentColor = colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "Reject TxnID ${target.transactionId}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Customer due (৳${target.amountBdt} for ${target.subscriberId}) will NOT be cleared. Add a reason visible to the customer:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    AdminDialogField(
                        value = rejectReason,
                        onValueChange = { rejectReason = it },
                        label = "Rejection Reason",
                        singleLine = false
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRejectPayment(target, rejectReason)
                        paymentToReject = null
                    },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StatusError,
                        contentColor = PureWhite
                    )
                ) {
                    Text("Reject Request")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { paymentToReject = null },
                    enabled = !isBusy
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}
