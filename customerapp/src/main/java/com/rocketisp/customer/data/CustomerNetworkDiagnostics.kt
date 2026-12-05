package com.rocketisp.customer.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

data class LiveTrafficSample(
    val rxBps: Long = 0L,
    val txBps: Long = 0L,
    val rxRateLabel: String = "0 Kbps",
    val txRateLabel: String = "0 Kbps",
    val rxTotalBytes: Long = 0L,
    val txTotalBytes: Long = 0L,
    val rxTotalLabel: String = "",
    val txTotalLabel: String = ""
)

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
    val pingAvgMs: Long? = null,
    val pingMinMs: Long? = null,
    val pingMaxMs: Long? = null,
    val packetLossPct: Int = if (serverReachable) 0 else 100,
    val pingSummary: String = "",
    val measuredRxRate: String = "",
    val measuredTxRate: String = "",
    val errorDetail: String? = null
)

object CustomerNetworkDiagnostics {

    private const val ISP_PANEL_URL = "https://rocketinternet.ispdigital.cloud"
    private const val ISP_PANEL_HOST = "rocketinternet.ispdigital.cloud"

    fun observeLiveTrafficSpeed(intervalMs: Long = 1500L): Flow<LiveTrafficSample> = flow {
        val safeInterval = intervalMs.coerceAtLeast(500L)
        var prevRx = safeTrafficBytes(TrafficStats.getTotalRxBytes())
        var prevTx = safeTrafficBytes(TrafficStats.getTotalTxBytes())
        var prevTime = SystemClock.elapsedRealtime()

        emit(
            LiveTrafficSample(
                rxTotalBytes = prevRx.coerceAtLeast(0L),
                txTotalBytes = prevTx.coerceAtLeast(0L),
                rxTotalLabel = formatByteTotal(prevRx),
                txTotalLabel = formatByteTotal(prevTx)
            )
        )

        while (currentCoroutineContext().isActive) {
            delay(safeInterval)
            val nowRx = safeTrafficBytes(TrafficStats.getTotalRxBytes())
            val nowTx = safeTrafficBytes(TrafficStats.getTotalTxBytes())
            val nowTime = SystemClock.elapsedRealtime()
            val dtMs = (nowTime - prevTime).coerceAtLeast(1L)

            val rxDelta = if (prevRx >= 0L && nowRx >= prevRx) nowRx - prevRx else 0L
            val txDelta = if (prevTx >= 0L && nowTx >= prevTx) nowTx - prevTx else 0L

            val rxBps = (rxDelta * 8_000L) / dtMs
            val txBps = (txDelta * 8_000L) / dtMs

            emit(
                LiveTrafficSample(
                    rxBps = rxBps,
                    txBps = txBps,
                    rxRateLabel = formatBitsPerSecond(rxBps),
                    txRateLabel = formatBitsPerSecond(txBps),
                    rxTotalBytes = nowRx.coerceAtLeast(0L),
                    txTotalBytes = nowTx.coerceAtLeast(0L),
                    rxTotalLabel = formatByteTotal(nowRx),
                    txTotalLabel = formatByteTotal(nowTx)
                )
            )

            prevRx = nowRx
            prevTx = nowTx
            prevTime = nowTime
        }
    }.flowOn(Dispatchers.IO)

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

        val rxStart = safeTrafficBytes(TrafficStats.getTotalRxBytes())
        val txStart = safeTrafficBytes(TrafficStats.getTotalTxBytes())
        val measureStart = SystemClock.elapsedRealtime()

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

            // Run 3 lightweight TCP RTT probes for accurate PING min/avg/max & packet loss %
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

        val elapsedMeasureMs = (SystemClock.elapsedRealtime() - measureStart).coerceAtLeast(1L)
        if (elapsedMeasureMs < 400L) {
            delay(400L - elapsedMeasureMs)
        }
        val rxEnd = safeTrafficBytes(TrafficStats.getTotalRxBytes())
        val txEnd = safeTrafficBytes(TrafficStats.getTotalTxBytes())
        val totalWindowMs = (SystemClock.elapsedRealtime() - measureStart).coerceAtLeast(1L)
        val rxDelta = if (rxStart >= 0L && rxEnd >= rxStart) rxEnd - rxStart else 0L
        val txDelta = if (txStart >= 0L && txEnd >= txStart) txEnd - txStart else 0L
        val measuredRxBps = (rxDelta * 8_000L) / totalWindowMs
        val measuredTxBps = (txDelta * 8_000L) / totalWindowMs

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
            downstreamKbps = downstream,
            upstreamKbps = upstream,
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
            measuredRxRate = formatBitsPerSecond(measuredRxBps),
            measuredTxRate = formatBitsPerSecond(measuredTxBps),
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

    private fun safeTrafficBytes(raw: Long): Long =
        if (raw == TrafficStats.UNSUPPORTED.toLong() || raw < 0L) -1L else raw

    fun formatBitsPerSecond(bps: Long): String {
        val safe = bps.coerceAtLeast(0L)
        return when {
            safe >= 1_000_000L -> String.format(Locale.US, "%.1f Mbps", safe / 1_000_000.0)
            safe >= 1_000L -> String.format(Locale.US, "%.0f Kbps", safe / 1_000.0)
            safe > 0L -> "$safe bps"
            else -> "0 Kbps"
        }
    }

    fun formatByteTotal(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            else -> String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
        }
    }
}
