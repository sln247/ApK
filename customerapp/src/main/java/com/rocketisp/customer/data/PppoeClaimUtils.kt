package com.rocketisp.customer.data

import java.security.MessageDigest
import java.util.Locale

object PppoeClaimUtils {

    fun normalizeSubscriberKey(rawId: String): String {
        return rawId.trim()
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .take(40)
    }

    fun computeClaimToken(subscriberIdOrKey: String, pppoePassword: String): String {
        val key = normalizeSubscriberKey(subscriberIdOrKey)
        val pass = pppoePassword.trim()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$key::$pass".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
