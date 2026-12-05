package com.example

import com.example.customer.ActiveMonitoringEntry
import com.example.customer.AutoSyncSnapshot
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.ExtractedMainPanelSubscriber
import com.example.customer.MainPanelDomBridge
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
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
    fun localBridgeStore_preservesExistingLiveTrafficAndPingWhenSubsequentSweepOmitsThem() = runTest {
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

        // First sweep captures full Ping + Live Traffic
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
        assertEquals("Avg 4 ms • 0% loss", firstSub.pingDetails)

        // Second monitoring sweep sees user still Connected, but AJAX ping/traffic timed out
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
        assertEquals("45.2 Mbps", secondSub.rxRate)
        assertEquals("18.6 Mbps", secondSub.txRate)
        assertEquals("Avg 4 ms • 0% loss", secondSub.pingDetails)

        // Third sweep reports Disconnected -> clears live telemetry cleanly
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
        assertEquals("", offlineSub.pingDetails)
    }
}
