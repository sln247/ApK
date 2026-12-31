package com.example.customer

import androidx.annotation.Keep
import androidx.compose.ui.graphics.Color
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class MfsGateway(
    val displayName: String,
    val brandColor: Color,
    val accentSurface: Color,
    val instructions: String
) {
    BKASH(
        displayName = "bKash",
        brandColor = Color(0xFFE2136E),
        accentSurface = Color(0xFF3A0E24),
        instructions = "Open bKash App -> Send Money -> Send bill amount to ISP bKash Number -> Use PPPoE Username / Customer ID as Reference -> Verify below using TxnID & Sender Account Number."
    ),
    NAGAD(
        displayName = "Nagad",
        brandColor = Color(0xFFF26522),
        accentSurface = Color(0xFF3D1D0D),
        instructions = "Open Nagad App -> Send Money -> Send bill amount to ISP Nagad Number -> Use PPPoE Username / Customer ID as Reference -> Verify below using TxnID & Sender Account Number."
    ),
    ROCKET(
        displayName = "Rocket",
        brandColor = Color(0xFF8C3494),
        accentSurface = Color(0xFF2D1234),
        instructions = "Open Rocket App -> Send Money -> Send bill amount to ISP Rocket Account Number -> Use PPPoE Username / Customer ID as Reference -> Verify below using TxnID & Sender Account Number."
    );

    companion object {
        fun fromRaw(raw: String?): MfsGateway {
            return entries.firstOrNull { it.name == raw } ?: BKASH
        }
    }
}

enum class ConnectionStatus(val label: String) {
    ACTIVE("Active"),
    DUE("Bill Due"),
    SUSPENDED("Suspended"),
    EXPIRED("Expired"),
    UNKNOWN("Unknown");

    companion object {
        fun fromRaw(raw: String?): ConnectionStatus {
            val clean = raw?.trim()?.uppercase(java.util.Locale.US) ?: return UNKNOWN
            return when {
                clean == "ACTIVE" -> ACTIVE
                clean == "DUE" -> DUE
                clean == "SUSPENDED" -> SUSPENDED
                clean == "EXPIRED" -> EXPIRED
                clean == "UNKNOWN" -> UNKNOWN
                clean.contains("EXPIRE") -> EXPIRED
                clean.contains("SUSPEND") || clean.contains("INACTIVE") || clean.contains("DISABLE") || clean.contains("LOCK") || clean.contains("BLOCK") -> SUSPENDED
                clean.contains("DUE") || clean.contains("UNPAID") || clean.contains("OVERDUE") -> DUE
                clean.contains("ACTIVE") || clean.contains("PAID") || clean.contains("ONLINE") || clean.contains("ENABLE") || clean.contains("OK") -> ACTIVE
                else -> UNKNOWN
            }
        }
    }
}

enum class PaymentCategory(val label: String) {
    MONTHLY_BILL("Monthly Bill"),
    DUE_CLEARANCE("Due Clearance"),
    RECHARGE("Advance Recharge"),
    INSTALLATION("Installation Fee");

    companion object {
        fun fromRaw(raw: String?): PaymentCategory {
            return entries.firstOrNull { it.name == raw } ?: MONTHLY_BILL
        }
    }
}

enum class PaymentStatus(val label: String) {
    SUBMITTED("Pending Admin Verify"),
    VERIFIED("Paid / Verified"),
    REJECTED("Rejected by Admin");

    companion object {
        fun fromRaw(raw: String?): PaymentStatus {
            return entries.firstOrNull { it.name == raw } ?: SUBMITTED
        }
    }
}

enum class ComplaintCategory(val label: String) {
    CONNECTION_DOWN("No Internet / LOS Red"),
    SLOW_SPEED("Slow Speed / High Ping"),
    BILLING_ISSUE("Billing / TxnID Issue"),
    ROUTER_ONU("Router / ONU Setup"),
    PACKAGE_CHANGE("Package Change"),
    OTHER("Other Issue");

    companion object {
        fun fromRaw(raw: String?): ComplaintCategory {
            return entries.firstOrNull { it.name == raw } ?: SLOW_SPEED
        }
    }
}

enum class ComplaintPriority(val label: String) {
    NORMAL("Normal"),
    URGENT("Urgent");

    companion object {
        fun fromRaw(raw: String?): ComplaintPriority {
            return entries.firstOrNull { it.name == raw } ?: NORMAL
        }
    }
}

enum class ComplaintStatus(val label: String) {
    OPEN("Open"),
    IN_PROGRESS("In Progress"),
    RESOLVED("Resolved");

    companion object {
        fun fromRaw(raw: String?): ComplaintStatus {
            return entries.firstOrNull { it.name == raw } ?: OPEN
        }
    }
}

@Keep
@IgnoreExtraProperties
data class BillingProfile(
    val userId: String = "",
    val customerName: String = "",
    val subscriberId: String = "",
    val linkedSubscriberKey: String = "",
    val phoneNumber: String = "",
    val packageName: String = "",
    val monthlyFeeBdt: Long = 0L,
    val dueAmountBdt: Long = 0L,
    val billingCycle: String = "Monthly • Due 10th",
    val connectionStatus: String = ConnectionStatus.ACTIVE.name,
    val remainingDaysText: String = "",
    val remainingDaysCount: Int? = null,
    val bkashMerchantNumber: String = "",
    val nagadMerchantNumber: String = "",
    val rocketMerchantNumber: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun merchantNumberFor(gateway: MfsGateway): String {
        return when (gateway) {
            MfsGateway.BKASH -> bkashMerchantNumber
            MfsGateway.NAGAD -> nagadMerchantNumber
            MfsGateway.ROCKET -> rocketMerchantNumber
        }
    }
}

@Keep
@IgnoreExtraProperties
data class MfsPayment(
    @DocumentId val id: String = "",
    val userId: String = "",
    val subscriberId: String = "",
    val gateway: String = MfsGateway.BKASH.name,
    val amountBdt: Long = 0L,
    val transactionId: String = "",
    val senderNumber: String = "",
    val billingMonth: String = "",
    val paymentType: String = PaymentCategory.MONTHLY_BILL.name,
    val status: String = PaymentStatus.SUBMITTED.name,
    val note: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CustomerComplaint(
    @DocumentId val id: String = "",
    val userId: String = "",
    val subscriberId: String = "",
    val phoneNumber: String = "",
    val category: String = ComplaintCategory.SLOW_SPEED.name,
    val priority: String = ComplaintPriority.NORMAL.name,
    val subject: String = "",
    val description: String = "",
    val status: String = ComplaintStatus.OPEN.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class IspPublicConfig(
    val ispName: String = "Rocket Internet ISP",
    val bkashMerchantNumber: String = "",
    val nagadMerchantNumber: String = "",
    val rocketMerchantNumber: String = "",
    val supportNotice: String = "",
    val updatedByUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun merchantNumberFor(gateway: MfsGateway): String {
        return when (gateway) {
            MfsGateway.BKASH -> bkashMerchantNumber
            MfsGateway.NAGAD -> nagadMerchantNumber
            MfsGateway.ROCKET -> rocketMerchantNumber
        }
    }
}

@Keep
@IgnoreExtraProperties
data class SyncedSubscriber(
    val subscriberKey: String = "",
    val subscriberId: String = "",
    // Panel identity fields are distinct from the PPPoE ID/IP.
    val clientCode: String = "",
    val panelCustomerId: String = "",
    val connectionDate: String = "",
    val address: String = "",
    val customerName: String = "",
    val phoneNumber: String = "",
    val packageName: String = "",
    val monthlyFeeBdt: Long = 0L,
    val dueAmountBdt: Long = 0L,
    val billingCycle: String = "Monthly • Due 10th",
    val connectionStatus: String = ConnectionStatus.ACTIVE.name,
    val remainingDaysText: String = "",
    val remainingDaysCount: Int? = null,
    val claimToken: String = "",
    val linkedUserId: String = "",
    val syncedByAdminUid: String = "",
    val rawPanelStatus: String = "",
    val zoneArea: String = "",
    val subZoneBox: String = "",
    val connectionType: String = "",
    val ipAddress: String = "",
    val macAddress: String = "",
    val activeOnline: Boolean = false,
    val hasMonitoringSnapshot: Boolean = false,
    val monitoringStatus: String = "",
    val liveIp: String = "",
    val uptime: String = "",
    val callerIdMac: String = "",
    val rxRate: String = "",
    val txRate: String = "",
    val rxTotal: String = "",
    val txTotal: String = "",
    val nasInterface: String = "",
    val pingDetails: String = "",
    val peakRxRate: String = "",
    val peakTxRate: String = "",
    val monitoringUpdatedAtMs: Long = 0L,
    val trafficSamplesCsv: String = "",
    val panelId: String = "",
    val syncBatchId: String = "",
    val previousSyncBatchId: String = "",
    val isMonitoringOnly: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SubscriberClaim(
    val subscriberKey: String = "",
    val subscriberId: String = "",
    val linkedUserId: String = "",
    val syncedByAdminUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SupportChatThread(
    @DocumentId val id: String = "",
    val subscriberKey: String = "",
    val subscriberId: String = "",
    val customerName: String = "",
    val linkedUserId: String = "",
    val lastMessage: String = "",
    val lastSenderRole: String = "CUSTOMER",
    val unreadForAdmin: Long = 0L,
    val unreadForCustomer: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SupportChatMessage(
    @DocumentId val id: String = "",
    val subscriberKey: String = "",
    val senderUid: String = "",
    val senderRole: String = "CUSTOMER",
    val senderName: String = "",
    val text: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ScreenShareSession(
    @DocumentId val id: String = "",
    val subscriberKey: String = "",
    val subscriberId: String = "",
    val customerName: String = "",
    val linkedUserId: String = "",
    val status: String = "ENDED",
    val requestedByAdminUid: String = "",
    val frameBase64: String = "",
    val frameSeq: Long = 0L,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val deviceInfo: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class ExtractedMainPanelSubscriber(
    val subscriberId: String,
    val customerName: String,
    val phoneNumber: String,
    val packageName: String,
    val monthlyFeeBdt: Long,
    val dueAmountBdt: Long,
    val connectionStatus: ConnectionStatus,
    val pppoePassword: String = "",
    val billingCycle: String = "",
    val rawPanelStatus: String = "",
    val remainingDaysText: String = "",
    val remainingDaysCount: Int? = null,
    val zoneArea: String = "",
    val subZoneBox: String = "",
    val connectionType: String = "",
    val ipAddress: String = "",
    val macAddress: String = "",
    val connectionDate: String = "",
    val address: String = ""
)

data class ActiveMonitoringEntry(
    val subscriberId: String,
    val customerName: String = "",
    val packageName: String = "",
    val liveIp: String = "",
    val uptime: String = "",
    val callerIdMac: String = "",
    val rxRate: String = "",
    val txRate: String = "",
    val rxTotal: String = "",
    val txTotal: String = "",
    val nasInterface: String = "",
    val isConnected: Boolean = true,
    val monitoringStatus: String = "",
    val pingDetails: String = ""
)

data class AutoSyncSnapshot(
    val ispName: String = "",
    val bkashNumber: String = "",
    val nagadNumber: String = "",
    val rocketNumber: String = "",
    val supportNotice: String = "",
    val subscribers: List<ExtractedMainPanelSubscriber> = emptyList(),
    val isAuthoritativeClientList: Boolean = false,
    val hasActiveMonitoringSnapshot: Boolean = false,
    val activeMonitoringEntries: List<ActiveMonitoringEntry> = emptyList(),
    val clientListUrl: String = "",
    val activeMonitoringUrl: String = "",
    val discoveredUrls: List<String> = emptyList(),
    val sourceUrl: String = ""
)

data class AutoSyncApplyResult(
    val totalSubscribersSynced: Int = 0,
    val newSubscribersAdded: Int = 0,
    val prunedSubscribersCount: Int = 0,
    val activeMonitoringCount: Int = 0,
    val walletsUpdated: Boolean = false,
    val subscribersNeedingPasswordCount: Int = 0
)

data class CustomerSession(
    val subscriberKey: String,
    val subscriberId: String,
    val isCloudCustomTokenSession: Boolean = false
) {
    val localUserId: String
        get() = "pppoe_$subscriberKey"
}

@Keep
@IgnoreExtraProperties
data class IspNotice(
    @DocumentId
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val publishedDateLabel: String = "",
    val publishedAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val active: Boolean = true,
    val pushSequence: Long = 0L,
    val createdByUid: String = "",
    val updatedByUid: String = "",
    @ServerTimestamp
    val createdAt: Timestamp? = null,
    @ServerTimestamp
    val updatedAt: Timestamp? = null
) {
    companion object {
        const val MIN_TITLE_LEN = 2
        const val MAX_TITLE_LEN = 120
        const val MIN_DESC_LEN = 2
        const val MAX_DESC_LEN = 1500
        const val MAX_DATE_LABEL_LEN = 40

        fun formatTodayLabel(nowMs: Long = System.currentTimeMillis()): String {
            return java.text.SimpleDateFormat("dd MMM yyyy", java.util.Locale.US)
                .format(java.util.Date(nowMs))
        }

        fun validateInput(
            title: String,
            description: String,
            publishedDateLabel: String
        ): String? {
            val t = title.trim()
            val d = description.trim()
            val p = publishedDateLabel.trim()
            return when {
                t.length < MIN_TITLE_LEN -> "Notice title must be at least $MIN_TITLE_LEN characters."
                t.length > MAX_TITLE_LEN -> "Notice title cannot exceed $MAX_TITLE_LEN characters."
                d.length < MIN_DESC_LEN -> "Notice description must be at least $MIN_DESC_LEN characters."
                d.length > MAX_DESC_LEN -> "Notice description cannot exceed $MAX_DESC_LEN characters."
                p.length > MAX_DATE_LABEL_LEN -> "Published date cannot exceed $MAX_DATE_LABEL_LEN characters."
                else -> null
            }
        }
    }
}

object SubscriberStatusClassifier {
    data class ParsedRemainingDays(
        val remainingDaysText: String,
        val remainingDaysCount: Int?,
        val isExpired: Boolean
    )

    fun parseRemainingDays(raw: String?, nowMs: Long = System.currentTimeMillis()): ParsedRemainingDays {
        val trimmed = (raw ?: "").trim()
        if (trimmed.isEmpty()) {
            return ParsedRemainingDays(remainingDaysText = "", remainingDaysCount = null, isExpired = false)
        }

        val lower = trimmed.lowercase(java.util.Locale.US)
        if (lower.contains("expired") || lower.contains("expire")) {
            val numMatch = Regex("-?\\d+").find(trimmed)?.value?.toIntOrNull()
            val count = if (numMatch != null && numMatch < 0) numMatch else -1
            return ParsedRemainingDays(remainingDaysText = trimmed, remainingDaysCount = count, isExpired = true)
        }

        val pureInt = trimmed.toIntOrNull()
        if (pureInt != null) {
            val isExp = pureInt < 0
            val text = when {
                pureInt < 0 -> "Expired (${pureInt}d)"
                pureInt == 0 -> "Today (0 Days)"
                pureInt == 1 -> "1 Day"
                else -> "$pureInt Days"
            }
            return ParsedRemainingDays(remainingDaysText = text, remainingDaysCount = pureInt, isExpired = isExp)
        }

        val daysMatch = Regex("(-?\\d+)\\s*d(?:ays?)?", RegexOption.IGNORE_CASE).find(trimmed)
        if (daysMatch != null) {
            val num = daysMatch.groupValues[1].toIntOrNull()
            if (num != null) {
                return ParsedRemainingDays(
                    remainingDaysText = trimmed,
                    remainingDaysCount = num,
                    isExpired = num < 0 || lower.contains("expired")
                )
            }
        }

        val dateMatch = Regex("(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})").find(trimmed)
        if (dateMatch != null) {
            try {
                val cal = java.util.Calendar.getInstance()
                cal.set(
                    dateMatch.groupValues[1].toInt(),
                    dateMatch.groupValues[2].toInt() - 1,
                    dateMatch.groupValues[3].toInt(),
                    23,
                    59,
                    59
                )
                val targetMs = cal.timeInMillis
                val diffDays = ((targetMs - nowMs) / (24 * 60 * 60 * 1000L)).toInt()
                return ParsedRemainingDays(
                    remainingDaysText = trimmed,
                    remainingDaysCount = diffDays,
                    isExpired = diffDays < 0
                )
            } catch (_: Exception) {}
        }

        return ParsedRemainingDays(remainingDaysText = trimmed, remainingDaysCount = null, isExpired = false)
    }

    fun classifySubscriberAccountStatus(
        rawStatus: String? = null,
        bStatus: String? = null,
        mStatus: String? = null,
        dueAmount: Long = 0L,
        rDaysRaw: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<ConnectionStatus, ParsedRemainingDays> {
        val parsedDays = parseRemainingDays(rDaysRaw, nowMs)
        val cleanB = (bStatus ?: "").trim().lowercase(java.util.Locale.US)
        val cleanM = (mStatus ?: "").trim().lowercase(java.util.Locale.US)
        val cleanRaw = (rawStatus ?: "").trim().lowercase(java.util.Locale.US)

        fun isSuspensionToken(str: String): Boolean =
            str.contains("suspend") || str.contains("inactive") || str.contains("disable") ||
                str.contains("lock") || str.contains("block") || str.contains("disconnect") || str == "off"

        // 1. Explicit billing suspension takes top priority (never "expire")
        if (isSuspensionToken(cleanB)) {
            return Pair(ConnectionStatus.SUSPENDED, parsedDays)
        }

        // 2. R.Days expired or explicit "expire" in status takes priority over active badges/toggles
        if (parsedDays.isExpired || cleanB.contains("expire") || cleanM.contains("expire") || cleanRaw.contains("expire")) {
            return Pair(ConnectionStatus.EXPIRED, parsedDays)
        }

        // 3. Explicit monitoring toggle/status suspension
        if (isSuspensionToken(cleanM) || isSuspensionToken(cleanRaw)) {
            return Pair(ConnectionStatus.SUSPENDED, parsedDays)
        }

        // 4. Due amount or due status tokens
        if (dueAmount > 0L || cleanB.contains("due") || cleanB.contains("unpaid") ||
            cleanRaw.contains("due") || cleanRaw.contains("unpaid")
        ) {
            return Pair(ConnectionStatus.DUE, parsedDays)
        }

        // 5. Active tokens
        fun isActiveToken(str: String): Boolean =
            str.contains("active") || str.contains("paid") || str.contains("online") ||
                str.contains("enable") || str.contains("ok") || str == "on"

        if (isActiveToken(cleanB) || isActiveToken(cleanM) || isActiveToken(cleanRaw)) {
            return Pair(ConnectionStatus.ACTIVE, parsedDays)
        }

        // 6. Unknown fallback
        if (cleanB.isNotBlank() || cleanM.isNotBlank() || cleanRaw.isNotBlank()) {
            return Pair(ConnectionStatus.UNKNOWN, parsedDays)
        }

        return Pair(ConnectionStatus.UNKNOWN, parsedDays)
    }
}



