package com.rocketisp.customer.data

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ActivePppoeSession(
    val subscriberKey: String,
    val subscriberId: String
)

object CustomerSessionPrefs {
    private const val PREFS_NAME = "rocket_care_session"
    private const val KEY_SUBSCRIBER_KEY = "subscriber_key"
    private const val KEY_SUBSCRIBER_ID = "subscriber_id"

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

    fun clearSession(context: Context) {
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SUBSCRIBER_KEY)
            .remove(KEY_SUBSCRIBER_ID)
            .apply()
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
