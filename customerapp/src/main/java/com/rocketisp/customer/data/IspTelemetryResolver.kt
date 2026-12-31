package com.rocketisp.customer.data

import com.rocketisp.customer.model.SyncedSubscriber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

enum class IspTelemetrySourceStatus {
    LIVE_ISP_PANEL,
    STALE_DATA,
    DISCONNECTED,
    UNKNOWN,
    UNAVAILABLE
}

enum class MonitoringClassification {
    ONLINE,
    OFFLINE,
    UNKNOWN
}

data class IspTrafficGraphPoint(
    val rxBps: Long,
    val txBps: Long,
    val rxMbps: Float,
    val txMbps: Float,
    val timestampMs: Long
)

data class CachedIspTelemetrySnapshot(
    val subscriberKey: String = "",
    val rxRate: String = "",
    val txRate: String = "",
    val rxTotal: String = "",
    val txTotal: String = "",
    val peakRxRate: String = "",
    val peakTxRate: String = "",
    val ispPing: String = "",
    val uptime: String = "",
    val liveIp: String = "",
    val nasInterface: String = "",
    val trafficSamplesCsv: String = "",
    val lastValidTimestampMs: Long = 0L
)

data class IspTelemetrySnapshot(
    val status: IspTelemetrySourceStatus = IspTelemetrySourceStatus.UNAVAILABLE,
    val isPppoeOnline: Boolean = false,
    val hasMonitoringSnapshot: Boolean = false,
    val isRatesStale: Boolean = false,
    val liveRxRate: String = "",
    val liveTxRate: String = "",
    val liveRxBps: Long? = null,
    val liveTxBps: Long? = null,
    val totalRxData: String = "",
    val totalTxData: String = "",
    val peakRxRate: String = "",
    val peakTxRate: String = "",
    val ispPing: String = "",
    val uptime: String = "",
    val liveIp: String = "",
    val nasInterface: String = "",
    val graphSamples: List<IspTrafficGraphPoint> = emptyList(),
    val measurementTimestampMs: Long = 0L,
    val lastValidRateTimestampMs: Long = 0L
) {
    val hasAnyTrafficData: Boolean
        get() = liveRxRate.isNotBlank() ||
            liveTxRate.isNotBlank() ||
            totalRxData.isNotBlank() ||
            totalTxData.isNotBlank() ||
            peakRxRate.isNotBlank() ||
            peakTxRate.isNotBlank() ||
            graphSamples.isNotEmpty()
}

/**
 * Pure Kotlin resolver for customer ISP telemetry originating exclusively from
 * https://rocketinternet.ispdigital.cloud (synced via Firestore).
 *
 * Strictly forbids fabrication, interpolation, or Android TrafficStats fallbacks.
 */
object IspTelemetryResolver {

    // Cloud Connect scheduler runs every 180s; allow 300s before flagging a live snapshot stale.
    const val STALE_THRESHOLD_MS: Long = 300_000L
    private const val MAX_GRAPH_SAMPLES = 12
    private const val MAX_CSV_CHARS = 512

    private val RATE_REGEX = Regex(
        """^\s*([0-9]+(?:\.[0-9]+)?)\s*([kKmMgGtT]?(?:bps|b/s|B/s|Bps|bit/s|bits/s)|[kKmMgG])\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun normalizeMonitoringStatus(rawStatus: String?): String =
        (rawStatus ?: "")
            .trim()
            .lowercase(Locale.US)
            .replace(Regex("\\s+"), " ")

    fun classifyMonitoringStatus(rawStatus: String?): MonitoringClassification =
        when (normalizeMonitoringStatus(rawStatus)) {
            "online", "connected" -> MonitoringClassification.ONLINE
            "offline", "disconnected" -> MonitoringClassification.OFFLINE
            else -> MonitoringClassification.UNKNOWN
        }

    fun parseRateToBps(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val match = RATE_REGEX.find(trimmed) ?: return null
        val number = match.groupValues[1].toDoubleOrNull() ?: return null
        if (number < 0.0 || number.isNaN() || number.isInfinite()) return null
        val unit = match.groupValues[2].trim()
        val unitLower = unit.lowercase(Locale.US)
        val isBytePerSec = unit.contains("B/s") || unit.contains("Bps")
        val multiplier = when {
            unitLower.startsWith("t") -> if (isBytePerSec) 8_000_000_000_000.0 else 1_000_000_000_000.0
            unitLower.startsWith("g") -> if (isBytePerSec) 8_000_000_000.0 else 1_000_000_000.0
            unitLower.startsWith("m") -> if (isBytePerSec) 8_000_000.0 else 1_000_000.0
            unitLower.startsWith("k") -> if (isBytePerSec) 8_000.0 else 1_000.0
            isBytePerSec -> 8.0
            else -> 1.0
        }
        return (number * multiplier).roundToLong().coerceAtLeast(0L)
    }

    fun pickHigherRate(first: String, second: String): String {
        val a = first.trim().take(32)
        val b = second.trim().take(32)
        if (a.isBlank()) return b
        if (b.isBlank()) return a
        val aBps = parseRateToBps(a)
        val bBps = parseRateToBps(b)
        return when {
            aBps == null && bBps == null -> a
            aBps == null -> b
            bBps == null -> a
            aBps >= bBps -> a
            else -> b
        }
    }

    fun parseTrafficSamples(csv: String): List<IspTrafficGraphPoint> {
        if (csv.isBlank()) return emptyList()
        return csv.split(',')
            .mapNotNull { token ->
                val parts = token.trim().split('|')
                if (parts.size != 3) return@mapNotNull null
                val rx = parts[0].toLongOrNull() ?: return@mapNotNull null
                val tx = parts[1].toLongOrNull() ?: return@mapNotNull null
                val ts = parts[2].toLongOrNull() ?: return@mapNotNull null
                if (rx < 0L || tx < 0L || ts <= 0L) return@mapNotNull null
                IspTrafficGraphPoint(
                    rxBps = rx,
                    txBps = tx,
                    rxMbps = (rx / 1_000_000f).coerceAtLeast(0f),
                    txMbps = (tx / 1_000_000f).coerceAtLeast(0f),
                    timestampMs = ts
                )
            }
            .sortedBy { it.timestampMs }
            .distinctBy { it.timestampMs }
            .takeLast(MAX_GRAPH_SAMPLES)
    }

    fun mergeTrafficSampleCsv(
        baseCsv: String,
        incomingCsv: String,
        rxRate: String,
        txRate: String,
        timestampMs: Long
    ): String {
        val merged = (parseTrafficSamples(baseCsv) + parseTrafficSamples(incomingCsv))
            .toMutableList()
        val rxBps = parseRateToBps(rxRate)
        val txBps = parseRateToBps(txRate)
        if (timestampMs > 0L && (rxBps != null || txBps != null)) {
            merged += IspTrafficGraphPoint(
                rxBps = rxBps ?: 0L,
                txBps = txBps ?: 0L,
                rxMbps = ((rxBps ?: 0L) / 1_000_000f),
                txMbps = ((txBps ?: 0L) / 1_000_000f),
                timestampMs = timestampMs
            )
        }
        val clean = merged
            .sortedBy { it.timestampMs }
            .distinctBy { it.timestampMs }
            .takeLast(MAX_GRAPH_SAMPLES)
            .toMutableList()

        fun encode(items: List<IspTrafficGraphPoint>) =
            items.joinToString(",") { "${it.rxBps}|${it.txBps}|${it.timestampMs}" }

        var encoded = encode(clean)
        while (encoded.length > MAX_CSV_CHARS && clean.size > 1) {
            clean.removeAt(0)
            encoded = encode(clean)
        }
        return if (encoded.length <= MAX_CSV_CHARS) encoded else ""
    }

    fun updateCachedSnapshot(
        existing: CachedIspTelemetrySnapshot?,
        synced: SyncedSubscriber,
        fallbackNowMs: Long = System.currentTimeMillis()
    ): CachedIspTelemetrySnapshot? {
        if (!synced.hasMonitoringSnapshot) return existing
        if (classifyMonitoringStatus(synced.monitoringStatus) != MonitoringClassification.ONLINE) {
            return existing
        }
        val ts = synced.monitoringUpdatedAtMs.takeIf { it > 0L } ?: return existing

        val cleanRx = synced.rxRate.trim().take(32)
        val cleanTx = synced.txRate.trim().take(32)
        val cleanRxTot = synced.rxTotal.trim().take(32)
        val cleanTxTot = synced.txTotal.trim().take(32)
        val cleanPing = synced.pingDetails.trim().take(120)
        val cleanPeakRx = pickHigherRate(
            pickHigherRate(synced.peakRxRate, cleanRx),
            existing?.peakRxRate.orEmpty()
        )
        val cleanPeakTx = pickHigherRate(
            pickHigherRate(synced.peakTxRate, cleanTx),
            existing?.peakTxRate.orEmpty()
        )
        val nextCsv = mergeTrafficSampleCsv(
            baseCsv = existing?.trafficSamplesCsv.orEmpty(),
            incomingCsv = synced.trafficSamplesCsv,
            rxRate = cleanRx,
            txRate = cleanTx,
            timestampMs = ts
        )
        val hasValidMetricsNow = cleanRx.isNotBlank() ||
            cleanTx.isNotBlank() ||
            cleanRxTot.isNotBlank() ||
            cleanTxTot.isNotBlank() ||
            cleanPing.isNotBlank()

        if (!hasValidMetricsNow && existing == null) {
            return if (synced.liveIp.isNotBlank() || synced.uptime.isNotBlank()) {
                CachedIspTelemetrySnapshot(
                    subscriberKey = synced.subscriberKey,
                    peakRxRate = cleanPeakRx,
                    peakTxRate = cleanPeakTx,
                    uptime = synced.uptime.trim().take(40),
                    liveIp = synced.liveIp.trim().take(64),
                    nasInterface = synced.nasInterface.trim().take(60),
                    trafficSamplesCsv = nextCsv,
                    lastValidTimestampMs = ts
                )
            } else {
                null
            }
        }

        val prevTs = existing?.lastValidTimestampMs ?: 0L
        return CachedIspTelemetrySnapshot(
            subscriberKey = synced.subscriberKey,
            rxRate = cleanRx.ifBlank { existing?.rxRate.orEmpty() },
            txRate = cleanTx.ifBlank { existing?.txRate.orEmpty() },
            rxTotal = cleanRxTot.ifBlank { existing?.rxTotal.orEmpty() },
            txTotal = cleanTxTot.ifBlank { existing?.txTotal.orEmpty() },
            peakRxRate = cleanPeakRx,
            peakTxRate = cleanPeakTx,
            ispPing = cleanPing.ifBlank { existing?.ispPing.orEmpty() },
            uptime = synced.uptime.trim().take(40).ifBlank { existing?.uptime.orEmpty() },
            liveIp = synced.liveIp.trim().take(64).ifBlank { existing?.liveIp.orEmpty() },
            nasInterface = synced.nasInterface.trim().take(60).ifBlank { existing?.nasInterface.orEmpty() },
            trafficSamplesCsv = nextCsv,
            lastValidTimestampMs = if (hasValidMetricsNow) maxOf(ts, prevTs) else prevTs
        )
    }

    fun resolve(
        synced: SyncedSubscriber?,
        cached: CachedIspTelemetrySnapshot?,
        nowMs: Long = System.currentTimeMillis()
    ): IspTelemetrySnapshot {
        val validCache = cached?.takeIf {
            synced == null ||
                synced.subscriberKey.isBlank() ||
                it.subscriberKey.isBlank() ||
                it.subscriberKey == synced.subscriberKey
        }

        if (synced == null || !synced.hasMonitoringSnapshot) {
            if (validCache != null && (validCache.rxRate.isNotBlank() || validCache.txRate.isNotBlank() || validCache.rxTotal.isNotBlank() || validCache.txTotal.isNotBlank())) {
                val graph = parseTrafficSamples(validCache.trafficSamplesCsv)
                return IspTelemetrySnapshot(
                    status = IspTelemetrySourceStatus.STALE_DATA,
                    isPppoeOnline = false,
                    hasMonitoringSnapshot = false,
                    isRatesStale = true,
                    liveRxRate = validCache.rxRate,
                    liveTxRate = validCache.txRate,
                    liveRxBps = parseRateToBps(validCache.rxRate),
                    liveTxBps = parseRateToBps(validCache.txRate),
                    totalRxData = validCache.rxTotal,
                    totalTxData = validCache.txTotal,
                    peakRxRate = validCache.peakRxRate,
                    peakTxRate = validCache.peakTxRate,
                    ispPing = validCache.ispPing,
                    uptime = validCache.uptime,
                    liveIp = validCache.liveIp,
                    nasInterface = validCache.nasInterface,
                    graphSamples = graph,
                    measurementTimestampMs = validCache.lastValidTimestampMs,
                    lastValidRateTimestampMs = validCache.lastValidTimestampMs
                )
            }
            return IspTelemetrySnapshot(
                status = IspTelemetrySourceStatus.UNAVAILABLE,
                isPppoeOnline = false,
                hasMonitoringSnapshot = false
            )
        }

        val snapshotTs = synced.monitoringUpdatedAtMs.takeIf { it > 0L } ?: 0L
        val ageMs = if (snapshotTs > 0L) (nowMs - snapshotTs).coerceAtLeast(0L) else Long.MAX_VALUE
        val isFresh = snapshotTs > 0L && ageMs <= STALE_THRESHOLD_MS

        val mergedSamples = parseTrafficSamples(
            mergeTrafficSampleCsv(
                baseCsv = validCache?.trafficSamplesCsv.orEmpty(),
                incomingCsv = synced.trafficSamplesCsv,
                rxRate = synced.rxRate,
                txRate = synced.txRate,
                timestampMs = snapshotTs
            )
        )
        val resolvedPeakRx = pickHigherRate(
            pickHigherRate(synced.peakRxRate, synced.rxRate),
            validCache?.peakRxRate.orEmpty()
        )
        val resolvedPeakTx = pickHigherRate(
            pickHigherRate(synced.peakTxRate, synced.txRate),
            validCache?.peakTxRate.orEmpty()
        )

        when (classifyMonitoringStatus(synced.monitoringStatus)) {
            MonitoringClassification.OFFLINE -> {
                return IspTelemetrySnapshot(
                    status = if (isFresh) IspTelemetrySourceStatus.DISCONNECTED else IspTelemetrySourceStatus.STALE_DATA,
                    isPppoeOnline = false,
                    hasMonitoringSnapshot = true,
                    isRatesStale = true,
                    liveRxRate = validCache?.rxRate.orEmpty(),
                    liveTxRate = validCache?.txRate.orEmpty(),
                    liveRxBps = validCache?.rxRate?.let { parseRateToBps(it) },
                    liveTxBps = validCache?.txRate?.let { parseRateToBps(it) },
                    totalRxData = synced.rxTotal.trim().ifBlank { validCache?.rxTotal.orEmpty() },
                    totalTxData = synced.txTotal.trim().ifBlank { validCache?.txTotal.orEmpty() },
                    peakRxRate = resolvedPeakRx,
                    peakTxRate = resolvedPeakTx,
                    ispPing = "",
                    uptime = "",
                    liveIp = "",
                    nasInterface = synced.nasInterface.trim().ifBlank { validCache?.nasInterface.orEmpty() },
                    graphSamples = mergedSamples,
                    measurementTimestampMs = snapshotTs,
                    lastValidRateTimestampMs = validCache?.lastValidTimestampMs ?: snapshotTs
                )
            }
            MonitoringClassification.UNKNOWN -> {
                return IspTelemetrySnapshot(
                    status = if (snapshotTs > 0L && !isFresh) {
                        IspTelemetrySourceStatus.STALE_DATA
                    } else {
                        IspTelemetrySourceStatus.UNKNOWN
                    },
                    isPppoeOnline = false,
                    hasMonitoringSnapshot = true,
                    isRatesStale = true,
                    liveRxRate = validCache?.rxRate.orEmpty(),
                    liveTxRate = validCache?.txRate.orEmpty(),
                    liveRxBps = validCache?.rxRate?.let { parseRateToBps(it) },
                    liveTxBps = validCache?.txRate?.let { parseRateToBps(it) },
                    totalRxData = synced.rxTotal.trim().ifBlank { validCache?.rxTotal.orEmpty() },
                    totalTxData = synced.txTotal.trim().ifBlank { validCache?.txTotal.orEmpty() },
                    peakRxRate = resolvedPeakRx,
                    peakTxRate = resolvedPeakTx,
                    ispPing = "",
                    uptime = "",
                    liveIp = "",
                    nasInterface = synced.nasInterface.trim().ifBlank { validCache?.nasInterface.orEmpty() },
                    graphSamples = mergedSamples,
                    measurementTimestampMs = snapshotTs,
                    lastValidRateTimestampMs = validCache?.lastValidTimestampMs ?: snapshotTs
                )
            }
            MonitoringClassification.ONLINE -> Unit
        }

        // Explicitly Online / Connected in ISP monitoring snapshot
        val currentRx = synced.rxRate.trim()
        val currentTx = synced.txRate.trim()
        val hasCurrentRates = currentRx.isNotBlank() || currentTx.isNotBlank()
        val totalRx = synced.rxTotal.trim().ifBlank { validCache?.rxTotal.orEmpty() }
        val totalTx = synced.txTotal.trim().ifBlank { validCache?.txTotal.orEmpty() }
        val ispPing = synced.pingDetails.trim().ifBlank { if (!isFresh) validCache?.ispPing.orEmpty() else "" }

        val effectiveRx = if (hasCurrentRates) currentRx else validCache?.rxRate.orEmpty()
        val effectiveTx = if (hasCurrentRates) currentTx else validCache?.txRate.orEmpty()
        val ratesAreStale = !isFresh || !hasCurrentRates
        val rateTimestamp = if (hasCurrentRates && snapshotTs > 0L) snapshotTs else (validCache?.lastValidTimestampMs ?: snapshotTs)

        val resolvedStatus = when {
            isFresh && (hasCurrentRates || totalRx.isNotBlank() || totalTx.isNotBlank() || ispPing.isNotBlank() || synced.uptime.isNotBlank() || synced.liveIp.isNotBlank()) ->
                if (!hasCurrentRates && validCache != null && (validCache.rxRate.isNotBlank() || validCache.txRate.isNotBlank())) {
                    IspTelemetrySourceStatus.STALE_DATA
                } else {
                    IspTelemetrySourceStatus.LIVE_ISP_PANEL
                }
            effectiveRx.isNotBlank() || effectiveTx.isNotBlank() || totalRx.isNotBlank() || totalTx.isNotBlank() || resolvedPeakRx.isNotBlank() ->
                IspTelemetrySourceStatus.STALE_DATA
            snapshotTs <= 0L -> IspTelemetrySourceStatus.STALE_DATA
            else -> IspTelemetrySourceStatus.UNAVAILABLE
        }

        return IspTelemetrySnapshot(
            status = resolvedStatus,
            isPppoeOnline = isFresh,
            hasMonitoringSnapshot = true,
            isRatesStale = ratesAreStale,
            liveRxRate = effectiveRx,
            liveTxRate = effectiveTx,
            liveRxBps = parseRateToBps(effectiveRx),
            liveTxBps = parseRateToBps(effectiveTx),
            totalRxData = totalRx,
            totalTxData = totalTx,
            peakRxRate = resolvedPeakRx,
            peakTxRate = resolvedPeakTx,
            ispPing = ispPing,
            uptime = synced.uptime.trim().ifBlank { validCache?.uptime.orEmpty() },
            liveIp = synced.liveIp.trim().ifBlank { validCache?.liveIp.orEmpty() },
            nasInterface = synced.nasInterface.trim().ifBlank { validCache?.nasInterface.orEmpty() },
            graphSamples = mergedSamples,
            measurementTimestampMs = snapshotTs,
            lastValidRateTimestampMs = rateTimestamp
        )
    }

    fun formatTimestampLabel(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return ""
        val diffSec = ((nowMs - timestampMs).coerceAtLeast(0L)) / 1000L
        val timeFmt = SimpleDateFormat("hh:mm:ss a", Locale.US).format(Date(timestampMs))
        return when {
            diffSec < 10L -> "$timeFmt (Just now)"
            diffSec < 60L -> "$timeFmt (${diffSec}s ago)"
            diffSec < 3600L -> "$timeFmt (${diffSec / 60L}m ago)"
            else -> SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(Date(timestampMs))
        }
    }
}
