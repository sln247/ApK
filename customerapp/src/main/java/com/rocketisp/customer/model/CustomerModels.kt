package com.rocketisp.customer.model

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
        instructions = "Open bKash App -> Send Money -> Send bill amount to ISP bKash Number -> Use PPPoE ID/IP as Reference -> Submit TxnID & Sender Number below for Admin verification."
    ),
    NAGAD(
        displayName = "Nagad",
        brandColor = Color(0xFFF26522),
        accentSurface = Color(0xFF3D1D0D),
        instructions = "Open Nagad App -> Send Money -> Send bill amount to ISP Nagad Number -> Use PPPoE ID/IP as Reference -> Submit TxnID & Sender Number below for Admin verification."
    ),
    ROCKET(
        displayName = "Rocket",
        brandColor = Color(0xFF8C3494),
        accentSurface = Color(0xFF2D1234),
        instructions = "Open Rocket App -> Send Money -> Send bill amount to ISP Rocket Account Number -> Use PPPoE ID/IP as Reference -> Submit TxnID & Sender Number below for Admin verification."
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
            val normalized = raw?.trim()?.uppercase() ?: return UNKNOWN
            return when {
                normalized == "ACTIVE" -> ACTIVE
                normalized == "DUE" -> DUE
                normalized == "SUSPENDED" -> SUSPENDED
                normalized == "EXPIRED" || normalized.startsWith("EXPIRE") -> EXPIRED
                normalized == "UNKNOWN" -> UNKNOWN
                else -> entries.firstOrNull { it.name == normalized } ?: UNKNOWN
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
    fun effectiveDateLabel(): String {
        val trimmed = publishedDateLabel.trim()
        if (trimmed.isNotBlank()) return trimmed
        val ts = publishedAtMs.takeIf { it > 0L } ?: updatedAtMs.takeIf { it > 0L } ?: return ""
        return java.text.SimpleDateFormat("dd MMM yyyy", java.util.Locale.US)
            .format(java.util.Date(ts))
    }
}

@Keep
@IgnoreExtraProperties
data class CloudDeviceInfo(
    val deviceId: String = "",
    val userId: String = "",
    val appId: String = "rocket_care",
    val deviceName: String = "",
    val platform: String = "ANDROID",
    val appVersionName: String = "",
    val authorized: Boolean = true,
    val revoked: Boolean = false,
    val lastActiveAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudPreferences(
    val userId: String = "",
    val language: String = "EN",
    val autoBackupEnabled: Boolean = true,
    val monitoringNotificationsEnabled: Boolean = true,
    val noticeAlertsEnabled: Boolean = true,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
