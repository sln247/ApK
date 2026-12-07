package com.rocketisp.customer.data

import android.content.Context
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ConnectionStatus
import com.rocketisp.customer.model.IspNotice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class ActivePppoeSession(
    val subscriberKey: String,
    val subscriberId: String
)

object CustomerSessionPrefs {
    private const val PREFS_NAME = "rocket_care_session"
    private const val KEY_SUBSCRIBER_KEY = "subscriber_key"
    private const val KEY_SUBSCRIBER_ID = "subscriber_id"
    private const val KEY_CACHED_PROFILE_PREFIX = "cached_billing_profile_"
    private const val KEY_CACHED_TELEMETRY_PREFIX = "cached_isp_telemetry_"
    private const val KEY_CACHED_NOTICES = "cached_isp_notices_v1"
    private const val KEY_NOTIFIED_NOTICE_REVISIONS = "notified_notice_revisions_v1"
    private const val KEY_PENDING_FCM_TOKEN = "pending_fcm_token_v1"
    private const val MAX_NOTIFIED_REVISIONS = 80

    private val sessionFlow = MutableStateFlow<ActivePppoeSession?>(null)
    @Volatile
    private var loadedFromDisk = false

    fun observeActiveSession(context: Context): Flow<ActivePppoeSession?> {
        ensureLoaded(context.applicationContext)
        return sessionFlow.asStateFlow()
    }

    fun getCurrentSession(context: Context): ActivePppoeSession? {
        ensureLoaded(context.applicationContext)
        return sessionFlow.value
    }

    fun saveSession(context: Context, subscriberKey: String, subscriberId: String) {
        val cleanKey = subscriberKey.trim()
        val cleanId = subscriberId.trim()
        if (cleanKey.isBlank() || cleanId.isBlank()) return
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SUBSCRIBER_KEY, cleanKey)
            .putString(KEY_SUBSCRIBER_ID, cleanId)
            .apply()
        loadedFromDisk = true
        sessionFlow.value = ActivePppoeSession(subscriberKey = cleanKey, subscriberId = cleanId)
    }

    fun saveCachedBillingProfile(context: Context, userId: String, profile: BillingProfile) {
        if (userId.isBlank() || profile.subscriberId.isBlank()) return
        val json = JSONObject().apply {
            put("userId", profile.userId)
            put("customerName", profile.customerName)
            put("subscriberId", profile.subscriberId)
            put("linkedSubscriberKey", profile.linkedSubscriberKey)
            put("phoneNumber", profile.phoneNumber)
            put("packageName", profile.packageName)
            put("monthlyFeeBdt", profile.monthlyFeeBdt)
            put("dueAmountBdt", profile.dueAmountBdt)
            put("billingCycle", profile.billingCycle)
            put("connectionStatus", profile.connectionStatus)
            put("bkashMerchantNumber", profile.bkashMerchantNumber)
            put("nagadMerchantNumber", profile.nagadMerchantNumber)
            put("rocketMerchantNumber", profile.rocketMerchantNumber)
        }.toString()
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("$KEY_CACHED_PROFILE_PREFIX$userId", json)
            .apply()
    }

    fun loadCachedBillingProfile(context: Context, userId: String): BillingProfile? {
        if (userId.isBlank()) return null
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("$KEY_CACHED_PROFILE_PREFIX$userId", null)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val subId = obj.optString("subscriberId").trim()
            if (subId.isBlank()) return null
            BillingProfile(
                userId = obj.optString("userId").ifBlank { userId },
                customerName = obj.optString("customerName").ifBlank { subId },
                subscriberId = subId,
                linkedSubscriberKey = obj.optString("linkedSubscriberKey"),
                phoneNumber = obj.optString("phoneNumber"),
                packageName = obj.optString("packageName").ifBlank { "Rocket Fiber Broadband" },
                monthlyFeeBdt = obj.optLong("monthlyFeeBdt", 0L).coerceAtLeast(0L),
                dueAmountBdt = obj.optLong("dueAmountBdt", 0L).coerceAtLeast(0L),
                billingCycle = obj.optString("billingCycle").ifBlank { "Monthly • Due 10th" },
                connectionStatus = ConnectionStatus.fromRaw(obj.optString("connectionStatus")).name,
                bkashMerchantNumber = obj.optString("bkashMerchantNumber"),
                nagadMerchantNumber = obj.optString("nagadMerchantNumber"),
                rocketMerchantNumber = obj.optString("rocketMerchantNumber")
            )
        }.getOrNull()
    }

    fun saveCachedIspTelemetry(
        context: Context,
        userId: String,
        subscriberKey: String,
        snapshot: CachedIspTelemetrySnapshot
    ) {
        if (userId.isBlank() || subscriberKey.isBlank()) return
        val json = JSONObject().apply {
            put("subscriberKey", snapshot.subscriberKey.ifBlank { subscriberKey })
            put("rxRate", snapshot.rxRate)
            put("txRate", snapshot.txRate)
            put("rxTotal", snapshot.rxTotal)
            put("txTotal", snapshot.txTotal)
            put("peakRxRate", snapshot.peakRxRate)
            put("peakTxRate", snapshot.peakTxRate)
            put("ispPing", snapshot.ispPing)
            put("uptime", snapshot.uptime)
            put("liveIp", snapshot.liveIp)
            put("nasInterface", snapshot.nasInterface)
            put("trafficSamplesCsv", snapshot.trafficSamplesCsv)
            put("lastValidTimestampMs", snapshot.lastValidTimestampMs)
        }.toString()
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("$KEY_CACHED_TELEMETRY_PREFIX${userId}_$subscriberKey", json)
            .apply()
    }

    fun loadCachedIspTelemetry(
        context: Context,
        userId: String,
        subscriberKey: String
    ): CachedIspTelemetrySnapshot? {
        if (userId.isBlank() || subscriberKey.isBlank()) return null
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("$KEY_CACHED_TELEMETRY_PREFIX${userId}_$subscriberKey", null)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            CachedIspTelemetrySnapshot(
                subscriberKey = obj.optString("subscriberKey").ifBlank { subscriberKey },
                rxRate = obj.optString("rxRate"),
                txRate = obj.optString("txRate"),
                rxTotal = obj.optString("rxTotal"),
                txTotal = obj.optString("txTotal"),
                peakRxRate = obj.optString("peakRxRate"),
                peakTxRate = obj.optString("peakTxRate"),
                ispPing = obj.optString("ispPing"),
                uptime = obj.optString("uptime"),
                liveIp = obj.optString("liveIp"),
                nasInterface = obj.optString("nasInterface"),
                trafficSamplesCsv = obj.optString("trafficSamplesCsv"),
                lastValidTimestampMs = obj.optLong("lastValidTimestampMs", 0L).coerceAtLeast(0L)
            )
        }.getOrNull()
    }

    fun saveCachedNotices(context: Context, notices: List<IspNotice>) {
        val array = JSONArray()
        notices.forEach { n ->
            if (n.id.isBlank() || n.title.isBlank()) return@forEach
            array.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("title", n.title)
                    put("description", n.description)
                    put("publishedDateLabel", n.publishedDateLabel)
                    put("publishedAtMs", n.publishedAtMs)
                    put("updatedAtMs", n.updatedAtMs)
                    put("active", n.active)
                    put("pushSequence", n.pushSequence)
                }
            )
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CACHED_NOTICES, array.toString())
            .apply()
    }

    fun loadCachedNotices(context: Context): List<IspNotice> {
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CACHED_NOTICES, null)
            ?.takeIf { it.isNotBlank() }
            ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val title = obj.optString("title").trim()
                    if (id.isBlank() || title.isBlank()) continue
                    add(
                        IspNotice(
                            id = id,
                            title = title,
                            description = obj.optString("description"),
                            publishedDateLabel = obj.optString("publishedDateLabel"),
                            publishedAtMs = obj.optLong("publishedAtMs", 0L).coerceAtLeast(0L),
                            updatedAtMs = obj.optLong("updatedAtMs", 0L).coerceAtLeast(0L),
                            active = obj.optBoolean("active", true),
                            pushSequence = obj.optLong("pushSequence", 0L).coerceAtLeast(0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun buildNoticeRevisionKey(noticeId: String, pushSequence: Long, updatedAtMs: Long): String {
        val cleanId = noticeId.trim().ifBlank { "notice" }
        return "$cleanId#${pushSequence.coerceAtLeast(0L)}#${updatedAtMs.coerceAtLeast(0L)}"
    }

    fun hasNotifiedNotice(
        context: Context,
        noticeId: String,
        pushSequence: Long,
        updatedAtMs: Long
    ): Boolean {
        val revKey = buildNoticeRevisionKey(noticeId, pushSequence, updatedAtMs)
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_NOTIFIED_NOTICE_REVISIONS, null)
            ?: return false
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).any { idx -> array.optString(idx) == revKey }
        }.getOrDefault(false)
    }

    fun markNoticeNotified(
        context: Context,
        noticeId: String,
        pushSequence: Long,
        updatedAtMs: Long
    ) {
        val revKey = buildNoticeRevisionKey(noticeId, pushSequence, updatedAtMs)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = runCatching {
            val arr = JSONArray(prefs.getString(KEY_NOTIFIED_NOTICE_REVISIONS, "[]") ?: "[]")
            MutableList(arr.length()) { idx -> arr.optString(idx) }
                .filter { it.isNotBlank() }
                .toMutableList()
        }.getOrDefault(mutableListOf())
        if (existing.contains(revKey)) return
        existing.add(revKey)
        while (existing.size > MAX_NOTIFIED_REVISIONS) {
            existing.removeAt(0)
        }
        val out = JSONArray()
        existing.forEach { out.put(it) }
        prefs.edit()
            .putString(KEY_NOTIFIED_NOTICE_REVISIONS, out.toString())
            .apply()
    }

    fun savePendingFcmToken(context: Context, token: String) {
        val clean = token.trim()
        if (clean.length < 20) return
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PENDING_FCM_TOKEN, clean)
            .apply()
    }

    fun getPendingFcmToken(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PENDING_FCM_TOKEN, "")
            .orEmpty()
            .trim()
    }

    fun clearSession(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .remove(KEY_SUBSCRIBER_KEY)
            .remove(KEY_SUBSCRIBER_ID)
        prefs.all.keys
            .filter { it.startsWith(KEY_CACHED_PROFILE_PREFIX) || it.startsWith(KEY_CACHED_TELEMETRY_PREFIX) }
            .forEach { editor.remove(it) }
        editor.apply()
        loadedFromDisk = true
        sessionFlow.value = null
    }

    private fun ensureLoaded(appCtx: Context) {
        if (loadedFromDisk) return
        synchronized(this) {
            if (loadedFromDisk) return
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val key = prefs.getString(KEY_SUBSCRIBER_KEY, "").orEmpty().trim()
            val id = prefs.getString(KEY_SUBSCRIBER_ID, "").orEmpty().trim()
            sessionFlow.value = if (key.isNotBlank() && id.isNotBlank()) {
                ActivePppoeSession(subscriberKey = key, subscriberId = id)
            } else {
                null
            }
            loadedFromDisk = true
        }
    }
}
