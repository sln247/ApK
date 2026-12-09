package com.example

import com.example.customer.ActiveMonitoringEntry
import com.example.customer.AutoSyncSnapshot
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.ExtractedMainPanelSubscriber
import com.example.customer.IspRateUtils
import com.example.customer.MainPanelDomBridge
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonitoringTelemetryExtractionTest {

    @Test
    fun autoSyncScript_containsTooltipAndOnclickScriptResolverForPingAndLiveTraffic() {
        val script = MainPanelDomBridge.buildAutoSyncSnapshotJs(
            includeSameOriginDiscovery = true,
            forceRefetchCurrentUrl = false
        )
        assertTrue(script.contains("resolveOnclickScriptUrl"))
        assertTrue(script.contains("data-bs-original-title"))
        assertTrue(script.contains("rx_bps"))
        assertTrue(script.contains("tx-bits-per-second"))
        assertTrue(script.contains("emitSnapshot(false)"))
    }

    @Test
    fun ispRateUtils_parsesGenuineRatesSelectsPeaksAndBoundsCsvWithoutFabrication() {
        assertEquals(45_200_000L, IspRateUtils.parseRateToBps("45.2 Mbps"))
        assertEquals(512_000L, IspRateUtils.parseRateToBps("512 Kbps"))
        assertEquals(1_500_000_000L, IspRateUtils.parseRateToBps("1.5 Gbps"))
        assertEquals(8_000_000L, IspRateUtils.parseRateToBps("1.0 MB/s"))
        assertNull(IspRateUtils.parseRateToBps(""))
        assertNull(IspRateUtils.parseRateToBps("Unavailable"))

        assertEquals("72.0 Mbps", IspRateUtils.pickHigherRate("72.0 Mbps", "45.2 Mbps"))
        assertEquals("72.0 Mbps", IspRateUtils.pickHigherRate("18.6 Mbps", "72.0 Mbps"))
        assertEquals("45.2 Mbps", IspRateUtils.pickHigherRate("", "45.2 Mbps"))

        var csv = ""
        for (i in 1..16) {
            csv = IspRateUtils.appendTrafficSample(
                existingCsv = csv,
                rxRate = "${i * 2}.0 Mbps",
                txRate = "${i}.0 Mbps",
                timestampMs = 1_700_000_000_000L + (i * 3_000L)
            )
        }
        val parsed = IspRateUtils.parseTrafficSamples(csv)
        assertEquals(12, parsed.size)
        assertTrue(csv.length <= 512)
        // Oldest 4 samples evicted, newest 12 retained
        assertEquals(10_000_000L, parsed.first().rxBps)
        assertEquals(32_000_000L, parsed.last().rxBps)

        // Blank/invalid sample does not fabricate zero-rate point
        val unchanged = IspRateUtils.appendTrafficSample(csv, "", "bad", 1_700_000_100_000L)
        assertEquals(csv, unchanged)
    }

    @Test
    fun localBridgeStore_tracksPeaksSamplesAndDoesNotTreatOmittedPanelRatesAsFresh() = runTest {
        val tempFile = File.createTempFile("preserve_telemetry_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)

        val baseClients = listOf(
            ExtractedMainPanelSubscriber(
                subscriberId = "JT_102",
                customerName = "Ashraful Islam",
                phoneNumber = "01711000102",
                packageName = "50 Mbps",
                monthlyFeeBdt = 1000L,
                dueAmountBdt = 0L,
                connectionStatus = com.example.customer.ConnectionStatus.ACTIVE
            )
        )

        // Sweep 1 captures full Ping + Live Traffic from panel
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = baseClients,
                hasActiveMonitoringSnapshot = true,
                activeMonitoringEntries = listOf(
                    ActiveMonitoringEntry(
                        subscriberId = "JT_102",
                        liveIp = "10.20.30.102",
                        isConnected = true,
                        monitoringStatus = "Connected",
                        uptime = "0d:01h:32m:19s",
                        rxRate = "45.2 Mbps",
                        txRate = "18.6 Mbps",
                        rxTotal = "3.4 GB",
                        txTotal = "820 MB",
                        pingDetails = "Avg 4 ms • 0% loss"
                    )
                )
            )
        )

        val firstSub = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_102" }
        assertTrue(firstSub.activeOnline)
        assertEquals("45.2 Mbps", firstSub.rxRate)
        assertEquals("18.6 Mbps", firstSub.txRate)
        assertEquals("45.2 Mbps", firstSub.peakRxRate)
        assertEquals("18.6 Mbps", firstSub.peakTxRate)
        assertEquals("Avg 4 ms • 0% loss", firstSub.pingDetails)
        assertTrue(firstSub.monitoringUpdatedAtMs > 0L)
        assertEquals(1, IspRateUtils.parseTrafficSamples(firstSub.trafficSamplesCsv).size)

        // Sweep 2 sees user Connected, but panel AJAX ping/traffic timed out -> omitted rates remain empty (never fabricated/re-stamped as fresh)
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = baseClients,
                hasActiveMonitoringSnapshot = true,
                activeMonitoringEntries = listOf(
                    ActiveMonitoringEntry(
                        subscriberId = "JT_102",
                        liveIp = "10.20.30.102",
                        isConnected = true,
                        monitoringStatus = "Connected",
                        uptime = "0d:01h:35m:00s",
                        rxRate = "",
                        txRate = "",
                        rxTotal = "",
                        txTotal = "",
                        pingDetails = ""
                    )
                )
            )
        )

        val secondSub = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_102" }
        assertTrue(secondSub.activeOnline)
        assertEquals("0d:01h:35m:00s", secondSub.uptime)
        assertEquals("", secondSub.rxRate)
        assertEquals("", secondSub.txRate)
        assertEquals("", secondSub.pingDetails)
        assertEquals("45.2 Mbps", secondSub.peakRxRate)
        assertEquals("18.6 Mbps", secondSub.peakTxRate)
        assertEquals(1, IspRateUtils.parseTrafficSamples(secondSub.trafficSamplesCsv).size)

        // Sweep 3 higher live throughput updates peaks & appends genuine sample
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = baseClients,
                hasActiveMonitoringSnapshot = true,
                activeMonitoringEntries = listOf(
                    ActiveMonitoringEntry(
                        subscriberId = "JT_102",
                        liveIp = "10.20.30.102",
                        isConnected = true,
                        monitoringStatus = "Connected",
                        uptime = "0d:01h:36m:00s",
                        rxRate = "72.0 Mbps",
                        txRate = "28.5 Mbps",
                        rxTotal = "3.6 GB",
                        txTotal = "890 MB",
                        pingDetails = "Avg 3 ms • 0% loss"
                    )
                )
            )
        )

        val peakSub = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_102" }
        assertEquals("72.0 Mbps", peakSub.rxRate)
        assertEquals("72.0 Mbps", peakSub.peakRxRate)
        assertEquals("28.5 Mbps", peakSub.peakTxRate)
        assertTrue(IspRateUtils.parseTrafficSamples(peakSub.trafficSamplesCsv).size >= 1)

        // Sweep 4 reports Disconnected -> clears live telemetry cleanly
        store.applyAutoSyncSnapshot(
            AutoSyncSnapshot(
                subscribers = baseClients,
                hasActiveMonitoringSnapshot = true,
                activeMonitoringEntries = listOf(
                    ActiveMonitoringEntry(
                        subscriberId = "JT_102",
                        isConnected = false,
                        monitoringStatus = "Disconnected"
                    )
                )
            )
        )

        val offlineSub = store.getLocalSubscribersSnapshot().first { it.subscriberKey == "jt_102" }
        assertFalse(offlineSub.activeOnline)
        assertEquals("", offlineSub.rxRate)
        assertEquals("", offlineSub.txRate)
        assertEquals("", offlineSub.pingDetails)
    }
}
