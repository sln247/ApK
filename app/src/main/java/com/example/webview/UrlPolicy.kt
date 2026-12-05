package com.example.webview

import android.net.Uri

sealed interface UriAction {
    data class LoadInWebView(val url: String) : UriAction
    data class OpenExternalApp(val uri: Uri) : UriAction
    data class OpenExternalBrowser(val uri: Uri) : UriAction
    data class BlockUnsafe(val reason: String) : UriAction
}

object UrlPolicy {
    const val BASE_URL = "https://rocketinternet.ispdigital.cloud"
    const val USER_PORTAL_LOGIN_URL = "https://rocketinternet.ispdigital.cloud/Account/Login"
    const val CLIENT_LIST_URL = "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index"
    const val ACTIVE_MONITORING_URL = "https://rocketinternet.ispdigital.cloud/MACResellerMonitoring/Index"
    const val BILL_PAYMENT_URL = "https://rocketinternet.ispdigital.cloud/BillPayment/Index"
    private const val PRIMARY_HOST = "rocketinternet.ispdigital.cloud"
    private const val TRUSTED_PARENT_DOMAIN = "ispdigital.cloud"

    private val WHATSAPP_HOSTS = setOf(
        "wa.me",
        "api.whatsapp.com",
        "chat.whatsapp.com",
        "web.whatsapp.com"
    )

    private val EXTERNAL_APP_SCHEMES = setOf(
        "tel",
        "mailto",
        "sms",
        "smsto",
        "whatsapp"
    )

    fun classifyUri(uri: Uri?): UriAction {
        if (uri == null) return UriAction.BlockUnsafe("Null URI")
        val scheme = uri.scheme?.lowercase()?.trim().orEmpty()
        if (scheme.isEmpty()) return UriAction.BlockUnsafe("Missing scheme")

        if (scheme in EXTERNAL_APP_SCHEMES) {
            return UriAction.OpenExternalApp(uri)
        }

        if (scheme != "https") {
            return UriAction.BlockUnsafe("Only HTTPS connections are permitted ($scheme blocked)")
        }

        val host = uri.host?.lowercase()?.trim().orEmpty()
        if (host.isEmpty()) {
            return UriAction.BlockUnsafe("Missing HTTPS host")
        }

        if (host in WHATSAPP_HOSTS) {
            return UriAction.OpenExternalApp(uri)
        }

        if (isTrustedHost(host)) {
            return UriAction.LoadInWebView(uri.toString())
        }

        return UriAction.OpenExternalBrowser(uri)
    }

    fun isTrustedHost(host: String): Boolean {
        val normalized = host.lowercase().trim()
        return normalized == PRIMARY_HOST || normalized.endsWith(".$TRUSTED_PARENT_DOMAIN")
    }

    fun isAllowedHttpsUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return runCatching {
            val uri = Uri.parse(url)
            uri.scheme?.equals("https", ignoreCase = true) == true && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    fun isLoginPageUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return runCatching {
            val uri = Uri.parse(url)
            val path = uri.path?.lowercase().orEmpty().trimEnd('/')
            val query = uri.query?.lowercase().orEmpty()
            path.contains("/account/login") ||
                path.contains("/account/logon") ||
                path.contains("/auth/login") ||
                path.endsWith("/login") ||
                path.endsWith("/logon") ||
                path.endsWith("/signin") ||
                path.contains("/login/") ||
                ((path.isEmpty() || path == "/account") && query.contains("returnurl="))
        }.getOrDefault(false)
    }
}
