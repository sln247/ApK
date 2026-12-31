package com.rocketisp.customer.data

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

data class ActivePppoeSession(
    val subscriberKey: String,
    val subscriberId: String
)

/**
 * Keeps only transient UI session state in memory.
 *
 * Subscriber profile, telemetry and notice content must always be read from
 * Cloud Connect. Older persisted copies are removed when this class is first used.
 */
object CustomerSessionPrefs {
    private const val PREFS_NAME = "rocket_care_session"
    private const val KEY_SUBSCRIBER_KEY = "subscriber_key"
    private const val KEY_SUBSCRIBER_ID = "subscriber_id"
    private const val KEY_NOTIFIED_NOTICE_REVISIONS = "notified_notice_revisions_v1"
    private const val KEY_PENDING_FCM_TOKEN = "pending_fcm_token_v1"
    private const val MAX_NOTIFIED_REVISIONS = 80

    private val sessionFlow = MutableStateFlow<ActivePppoeSession?>(null)

    @Volatile
    private var legacyDataPurged = false

    fun observeActiveSession(context: Context): Flow<ActivePppoeSession?> {
        ensureLegacyDataPurged(context.applicationContext)
        return sessionFlow.asStateFlow()
    }

    fun getCurrentSession(context: Context): ActivePppoeSession? {
        ensureLegacyDataPurged(context.applicationContext)
        return sessionFlow.value
    }

    /** Session identifiers remain in memory only; Firebase/Cloud Connect restores them after restart. */
    fun saveSession(context: Context, subscriberKey: String, subscriberId: String) {
        ensureLegacyDataPurged(context.applicationContext)
        val cleanKey = subscriberKey.trim()
        val cleanId = subscriberId.trim()
        if (cleanKey.isBlank() || cleanId.isBlank()) return
        sessionFlow.value = ActivePppoeSession(subscriberKey = cleanKey, subscriberId = cleanId)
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
        ensureLegacyDataPurged(context.applicationContext)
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
        ensureLegacyDataPurged(context.applicationContext)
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
        prefs.edit().putString(KEY_NOTIFIED_NOTICE_REVISIONS, out.toString()).apply()
    }

    fun savePendingFcmToken(context: Context, token: String) {
        ensureLegacyDataPurged(context.applicationContext)
        val clean = token.trim()
        if (clean.length < 20) return
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PENDING_FCM_TOKEN, clean)
            .apply()
    }

    fun getPendingFcmToken(context: Context): String {
        ensureLegacyDataPurged(context.applicationContext)
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PENDING_FCM_TOKEN, "")
            .orEmpty()
            .trim()
    }

    fun clearSession(context: Context) {
        synchronized(this) {
            purgeLegacySubscriberData(context.applicationContext)
            legacyDataPurged = true
        }
        sessionFlow.value = null
    }

    private fun ensureLegacyDataPurged(appCtx: Context) {
        if (legacyDataPurged) return
        synchronized(this) {
            if (legacyDataPurged) return
            purgeLegacySubscriberData(appCtx)
            legacyDataPurged = true
        }
    }

    private fun purgeLegacySubscriberData(appCtx: Context) {
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .remove(KEY_SUBSCRIBER_KEY)
            .remove(KEY_SUBSCRIBER_ID)
        prefs.all.keys
            .filter {
                it.startsWith("cached_billing_profile_") ||
                    it.startsWith("cached_isp_telemetry_") ||
                    it == "cached_isp_notices_v1"
            }
            .forEach { editor.remove(it) }
        editor.apply()
    }
}
