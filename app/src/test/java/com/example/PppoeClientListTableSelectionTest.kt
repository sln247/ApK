package com.example

import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.ExtractedMainPanelSubscriber
import com.example.customer.PppoeClientListSyncService
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PppoeClientListTableSelectionTest {


    @Test
    fun localBridgePersistsConnectionDateAndAddressAcrossReload() = runTest {
        val file = File.createTempFile("customer_metadata_", ".json")
        file.deleteOnExit()
        val store = CustomerLocalBridgeStore(file)

        store.saveAuthoritativeRetrievedSubscribers(
            rows = listOf(
                ExtractedMainPanelSubscriber(
                    subscriberId = "SL@101",
                    customerName = "Test Customer",
                    phoneNumber = "01700000000",
                    packageName = "20 Mbps",
                    monthlyFeeBdt = 800L,
                    dueAmountBdt = 0L,
                    connectionStatus = com.example.customer.ConnectionStatus.ACTIVE,
                    connectionDate = "1 January 2026",
                    address = "Member Bari Road"
                )
            )
        )

        val reloaded = CustomerLocalBridgeStore(file)
        val subscriber = reloaded.getLocalSubscribersSnapshot().single()
        assertEquals("1 January 2026", subscriber.connectionDate)
        assertEquals("Member Bari Road", subscriber.address)
    }

    @Test
    fun parserUsesTheMainClientListTableAndDoesNotAppendAuxiliaryTableRows() {
        val mainRows = (1..52).joinToString("") { index ->
            """
            <tr>
              <td>SL@$index</td>
              <td>Customer $index</td>
              <td>0170000${index.toString().padStart(4, '0')}</td>
              <td>Member Bari Road</td>
              <td>Optical Fiber</td>
              <td>20 Mbps</td>
              <td>AA:BB:CC:DD:EE:${index.toString().padStart(2, '0')}</td>
              <td>Online</td>
            </tr>
            """.trimIndent()
        }
        val auxiliaryRows = (1..8).joinToString("") { index ->
            "<tr><td>EXTRA@$index</td><td>Auxiliary $index</td></tr>"
        }
        val html = """
            <html><body>
              <table id="client-list">
                <thead><tr>
                  <th>Username</th><th>Client Name</th><th>Mobile</th><th>Zone</th>
                  <th>Connection Type</th><th>Package</th><th>MAC Address</th><th>M.Status</th>
                </tr></thead>
                <tbody>$mainRows</tbody>
              </table>
              <table id="auxiliary-list">
                <thead><tr><th>Username</th><th>Client Name</th></tr></thead>
                <tbody>$auxiliaryRows</tbody>
              </table>
            </body></html>
        """.trimIndent()

        val parsed = PppoeClientListSyncService.parseClientListHtml(html)

        assertEquals(52, parsed.subscribers.size)
        assertEquals("SL@1", parsed.subscribers.first().subscriberId)
        assertEquals("SL@52", parsed.subscribers.last().subscriberId)
    }
}
