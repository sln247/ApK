package com.example.customer

import java.util.Locale
import kotlin.math.roundToLong

/**
 * Pure Kotlin utilities for parsing genuine ISP throughput strings reported by
 * https://rocketinternet.ispdigital.cloud, selecting peak rates, and maintaining
 * a bounded ring-buffer CSV of real panel traffic samples.
 *
 * Never fabricates, interpolates, or estimates speeds.
 */
object IspRateUtils {

    private val RATE_REGEX = Regex(
        """^\s*([0-9]+(?:\.[0-9]+)?)\s*([kKmMgGtT]?(?:bps|b/s|B/s|Bps|bit/s|bits/s)|[kKmMgG])\s*$""",
        RegexOption.IGNORE_CASE
    )

    data class TrafficSamplePoint(
        val rxBps: Long,
        val txBps: Long,
        val timestampMs: Long
    )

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

    fun pickHigherRate(currentRate: String, existingPeak: String): String {
        val cleanCurrent = currentRate.trim().take(32)
        val cleanExisting = existingPeak.trim().take(32)
        if (cleanCurrent.isBlank()) return cleanExisting
        if (cleanExisting.isBlank()) return cleanCurrent
        val currentBps = parseRateToBps(cleanCurrent)
        val existingBps = parseRateToBps(cleanExisting)
        return when {
            currentBps == null && existingBps == null -> cleanCurrent
            currentBps == null -> cleanExisting
            existingBps == null -> cleanCurrent
            currentBps >= existingBps -> cleanCurrent
            else -> cleanExisting
        }
    }

    fun parseTrafficSamples(csv: String): List<TrafficSamplePoint> {
        if (csv.isBlank()) return emptyList()
        return csv.split(',')
            .mapNotNull { token ->
                val parts = token.trim().split('|')
                if (parts.size != 3) return@mapNotNull null
                val rx = parts[0].toLongOrNull() ?: return@mapNotNull null
                val tx = parts[1].toLongOrNull() ?: return@mapNotNull null
                val ts = parts[2].toLongOrNull() ?: return@mapNotNull null
                if (rx < 0L || tx < 0L || ts <= 0L) return@mapNotNull null
                TrafficSamplePoint(rxBps = rx, txBps = tx, timestampMs = ts)
            }
    }

    fun appendTrafficSample(
        existingCsv: String,
        rxRate: String,
        txRate: String,
        timestampMs: Long,
        maxSamples: Int = 12,
        maxLengthChars: Int = 512
    ): String {
        if (timestampMs <= 0L) return existingCsv.take(maxLengthChars)
        val rxBps = parseRateToBps(rxRate)
        val txBps = parseRateToBps(txRate)
        if (rxBps == null && txBps == null) {
            return existingCsv.take(maxLengthChars)
        }
        val list = parseTrafficSamples(existingCsv).toMutableList()
        val nextSample = TrafficSamplePoint(
            rxBps = rxBps ?: 0L,
            txBps = txBps ?: 0L,
            timestampMs = timestampMs
        )
        val last = list.lastOrNull()
        if (last != null && last.timestampMs == timestampMs) {
            list[list.lastIndex] = nextSample
        } else if (last == null || timestampMs > last.timestampMs) {
            list += nextSample
        } else {
            return existingCsv.take(maxLengthChars)
        }
        while (list.size > maxSamples) {
            list.removeAt(0)
        }
        var encoded = encodeSamples(list)
        while (encoded.length > maxLengthChars && list.size > 1) {
            list.removeAt(0)
            encoded = encodeSamples(list)
        }
        return if (encoded.length <= maxLengthChars) encoded else ""
    }

    private fun encodeSamples(samples: List<TrafficSamplePoint>): String =
        samples.joinToString(",") { "${it.rxBps}|${it.txBps}|${it.timestampMs}" }
}
