package com.example.customer

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

data class NetworkDiagnosticReport(
    val isConnected: Boolean,
    val transportLabel: String,
    val isValidated: Boolean,
    val isUnmetered: Boolean,
    val downstreamKbps: Int,
    val upstreamKbps: Int,
    val interfaceName: String,
    val dnsServers: List<String>,
    val portalLatencyMs: Long?,
    val portalHttpCode: Int?,
    val serverReachable: Boolean,
    val errorDetail: String? = null
)

object CustomerNetworkDiagnostics {

    private const val ISP_PANEL_URL = "https://rocketinternet.ispdigital.cloud"

    suspend fun runFullCheck(context: Context): NetworkDiagnosticReport = withContext(Dispatchers.IO) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val capabilities = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val linkProps = activeNetwork?.let { cm.getLinkProperties(it) }

        val hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val isValidated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val isUnmetered = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true

        val transportLabel = when {
            capabilities == null -> "Disconnected"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet / LAN"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN Tunnel"
            else -> "Active Network"
        }

        val downstream = capabilities?.linkDownstreamBandwidthKbps ?: 0
        val upstream = capabilities?.linkUpstreamBandwidthKbps ?: 0
        val ifaceName = linkProps?.interfaceName.orEmpty()
        val dnsList = linkProps?.dnsServers
            ?.mapNotNull { it.hostAddress }
            ?.distinct()
            .orEmpty()

        var latencyMs: Long? = null
        var httpCode: Int? = null
        var serverReachable = false
        var errorDetail: String? = null

        if (hasInternet) {
            val started = SystemClock.elapsedRealtime()
            var conn: HttpsURLConnection? = null
            try {
                conn = (URL(ISP_PANEL_URL).openConnection() as? HttpsURLConnection)
                if (conn != null) {
                    conn.requestMethod = "HEAD"
                    conn.instanceFollowRedirects = true
                    conn.connectTimeout = 5000
                    conn.readTimeout = 5000
                    conn.setRequestProperty("Cache-Control", "no-cache")
                    val code = conn.responseCode
                    latencyMs = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
                    httpCode = code
                    serverReachable = code in 200..499
                } else {
                    errorDetail = "HTTPS connection unavailable"
                }
            } catch (headErr: Exception) {
                // Retry with lightweight GET if HEAD is disallowed by upstream firewall
                var getConn: HttpURLConnection? = null
                try {
                    val retryStart = SystemClock.elapsedRealtime()
                    getConn = (URL(ISP_PANEL_URL).openConnection() as? HttpURLConnection)
                    if (getConn != null) {
                        getConn.requestMethod = "GET"
                        getConn.instanceFollowRedirects = true
                        getConn.connectTimeout = 5000
                        getConn.readTimeout = 5000
                        val code = getConn.responseCode
                        latencyMs = (SystemClock.elapsedRealtime() - retryStart).coerceAtLeast(1L)
                        httpCode = code
                        serverReachable = code in 200..499
                    } else {
                        errorDetail = headErr.localizedMessage ?: "Connection failed"
                    }
                } catch (getErr: Exception) {
                    errorDetail = getErr.localizedMessage ?: "ISP server unreachable"
                } finally {
                    getConn?.disconnect()
                }
            } finally {
                conn?.disconnect()
            }
        } else {
            errorDetail = "No active internet transport"
        }

        NetworkDiagnosticReport(
            isConnected = hasInternet,
            transportLabel = transportLabel,
            isValidated = isValidated,
            isUnmetered = isUnmetered,
            downstreamKbps = downstream,
            upstreamKbps = upstream,
            interfaceName = ifaceName,
            dnsServers = dnsList,
            portalLatencyMs = latencyMs,
            portalHttpCode = httpCode,
            serverReachable = serverReachable,
            errorDetail = errorDetail
        )
    }
}
