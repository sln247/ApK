package com.rocketisp.customer.data

import android.content.Context
import com.rocketisp.customer.model.BillingProfile
import com.rocketisp.customer.model.ConnectionStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    fun clearSession(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .remove(KEY_SUBSCRIBER_KEY)
            .remove(KEY_SUBSCRIBER_ID)
        prefs.all.keys.filter { it.startsWith(KEY_CACHED_PROFILE_PREFIX) }.forEach {
            editor.remove(it)
        }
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
