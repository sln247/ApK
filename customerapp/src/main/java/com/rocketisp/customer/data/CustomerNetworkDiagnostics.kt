package com.rocketisp.customer.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Device-side network diagnostic report (Phone Wi-Fi / DNS / ISP server reachability & Device Ping).
 *
 * NOTE: This class intentionally contains NO Android TrafficStats / NetworkStatsManager or
 * phone-level RX/TX traffic counters. Customer ISP Download/Upload Traffic must come exclusively
 * from the verified ISP Digital Cloud Panel monitoring system via Firestore.
 */
data class NetworkDiagnosticReport(
    val isConnected: Boolean,
    val transportLabel: String,
    val isValidated: Boolean,
    val isUnmetered: Boolean,
    val interfaceName: String,
    val dnsServers: List<String>,
    val portalLatencyMs: Long?,
    val portalHttpCode: Int?,
    val serverReachable: Boolean,
    val pingAvgMs: Long? = null,
    val pingMinMs: Long? = null,
    val pingMaxMs: Long? = null,
    val packetLossPct: Int = if (serverReachable) 0 else 100,
    val pingSummary: String = "",
    val errorDetail: String? = null
)

object CustomerNetworkDiagnostics {

    private const val ISP_PANEL_URL = "https://rocketinternet.ispdigital.cloud"
    private const val ISP_PANEL_HOST = "rocketinternet.ispdigital.cloud"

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

        val ifaceName = linkProps?.interfaceName.orEmpty()
        val dnsList = linkProps?.dnsServers
            ?.mapNotNull { it.hostAddress }
            ?.distinct()
            .orEmpty()

        var latencyMs: Long? = null
        var httpCode: Int? = null
        var serverReachable = false
        var errorDetail: String? = null

        val pingRtts = mutableListOf<Long>()
        var totalProbes = 0

        if (hasInternet) {
            val started = SystemClock.elapsedRealtime()
            var conn: HttpsURLConnection? = null
            try {
                conn = (URL(ISP_PANEL_URL).openConnection() as? HttpsURLConnection)
                if (conn != null) {
                    conn.requestMethod = "HEAD"
                    conn.instanceFollowRedirects = true
                    conn.connectTimeout = 4500
                    conn.readTimeout = 4500
                    conn.setRequestProperty("Cache-Control", "no-cache")
                    val code = conn.responseCode
                    latencyMs = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
                    httpCode = code
                    serverReachable = code in 200..499
                } else {
                    errorDetail = "HTTPS connection unavailable"
                }
            } catch (headErr: Exception) {
                var getConn: HttpURLConnection? = null
                try {
                    val retryStart = SystemClock.elapsedRealtime()
                    getConn = (URL(ISP_PANEL_URL).openConnection() as? HttpURLConnection)
                    if (getConn != null) {
                        getConn.requestMethod = "GET"
                        getConn.instanceFollowRedirects = true
                        getConn.connectTimeout = 4500
                        getConn.readTimeout = 4500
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

            // Lightweight device TCP RTT probes (clearly surfaced only as Device Ping, never ISP Ping).
            val probeTargets = listOf(
                ISP_PANEL_HOST to 443,
                "1.1.1.1" to 443,
                "8.8.8.8" to 443
            )
            for ((host, port) in probeTargets) {
                totalProbes++
                val rtt = measureTcpConnectRttMs(host, port, timeoutMs = 2000)
                if (rtt != null) {
                    pingRtts += rtt
                }
            }
            if (pingRtts.isEmpty() && latencyMs != null) {
                totalProbes = 1
                pingRtts += latencyMs
            }
        } else {
            errorDetail = "No active internet transport"
        }

        val pingAvg = if (pingRtts.isNotEmpty()) pingRtts.average().toLong().coerceAtLeast(1L) else latencyMs
        val pingMin = pingRtts.minOrNull() ?: pingAvg
        val pingMax = pingRtts.maxOrNull() ?: pingAvg
        val lossPct = when {
            totalProbes > 0 -> (((totalProbes - pingRtts.size) * 100) / totalProbes).coerceIn(0, 100)
            serverReachable -> 0
            else -> 100
        }
        val pingSummary = when {
            pingAvg != null && pingMin != null && pingMax != null ->
                "Avg ${pingAvg} ms (${pingMin}-${pingMax} ms) • ${lossPct}% loss"
            pingAvg != null -> "${pingAvg} ms • ${lossPct}% loss"
            hasInternet -> "Timeout • 100% loss"
            else -> "Offline"
        }

        NetworkDiagnosticReport(
            isConnected = hasInternet,
            transportLabel = transportLabel,
            isValidated = isValidated,
            isUnmetered = isUnmetered,
            interfaceName = ifaceName,
            dnsServers = dnsList,
            portalLatencyMs = latencyMs ?: pingAvg,
            portalHttpCode = httpCode,
            serverReachable = serverReachable || pingRtts.isNotEmpty(),
            pingAvgMs = pingAvg,
            pingMinMs = pingMin,
            pingMaxMs = pingMax,
            packetLossPct = lossPct,
            pingSummary = pingSummary,
            errorDetail = errorDetail
        )
    }

    private fun measureTcpConnectRttMs(host: String, port: Int, timeoutMs: Int): Long? {
        return runCatching {
            val socket = Socket()
            val start = SystemClock.elapsedRealtime()
            try {
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
            } finally {
                runCatching { socket.close() }
            }
        }.getOrNull()
    }
}
