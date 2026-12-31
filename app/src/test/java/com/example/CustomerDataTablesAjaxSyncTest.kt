package com.example

import com.example.customer.ConnectionStatus
import com.example.customer.CustomerLocalBridgeStore
import com.example.customer.HttpFetchOutcome
import com.example.customer.PppoeClientListSyncService
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.URLDecoder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomerDataTablesAjaxSyncTest {

    @Test
    fun parseClientListAndMonitoringJson_supportsAaDataAoColumnsAndFailsClosedWithoutHeaders() {
        val aaDataJson = """
            {
              "iTotalRecords": 2,
              "aoColumns": [
                { "sTitle": "SL" },
                { "sTitle": "User Name / IP" },
                { "sTitle": "Client Name" },
                { "sTitle": "Contact No" },
                { "sTitle": "Package" },
                { "sTitle": "Monthly Bill" },
                { "sTitle": "Due" },
                { "sTitle": "Status" }
              ],
              "aaData": [
                ["1", "<a href='/x'>pppoe_a1</a>", "<b>Alpha User</b>", "01710000001", "20Mbps", "800", "0", "Active"],
                ["2", "pppoe_a2", "Beta User", "01710000002", "30Mbps", "1000", "250", "Due"]
              ]
            }
        """.trimIndent()
        val parsed = PppoeClientListSyncService.parseClientListJson(aaDataJson)
        assertEquals(2, parsed.size)
        assertEquals("pppoe_a1", parsed[0].subscriberId)
        assertEquals("Alpha User", parsed[0].customerName)
        assertEquals("01710000001", parsed[0].phoneNumber)
        assertEquals(800L, parsed[0].monthlyFeeBdt)
        assertEquals(ConnectionStatus.ACTIVE, parsed[0].connectionStatus)
        assertEquals("pppoe_a2", parsed[1].subscriberId)
        assertEquals(250L, parsed[1].dueAmountBdt)
        assertEquals(ConnectionStatus.DUE, parsed[1].connectionStatus)

        val unknownArraysJson = """
            {
              "iTotalRecords": 1,
              "aaData": [["1", "unknown_1", "unknown_2"]]
            }
        """.trimIndent()
        assertTrue(PppoeClientListSyncService.parseClientListJson(unknownArraysJson).isEmpty())

        val monJson = """
            {
              "aoColumns": [
                { "sTitle": "PPPoE Username" },
                { "sTitle": "Online Status" },
                { "sTitle": "Live IP" }
              ],
              "aaData": [
                ["pppoe_a1", "Connected", "10.0.0.11"],
                ["pppoe_a2", "Offline", ""],
                ["pppoe_a3", "Active", "10.0.0.13"]
              ]
            }
        """.trimIndent()
        val parsedMon = PppoeClientListSyncService.parseMonitoringJson(monJson)
        assertEquals(3, parsedMon.size)
        assertTrue(parsedMon.first { it.subscriberId == "pppoe_a1" }.isConnected)
        assertFalse(parsedMon.first { it.subscriberId == "pppoe_a2" }.isConnected)
        assertFalse(parsedMon.first { it.subscriberId == "pppoe_a3" }.isConnected)
    }

    @Test
    fun synchronizeFromEndpoint_recoversFromGet500ViaPostPaginatesOffsetsAndPreservesCacheOnMidPaginationError() = runTest {
        val tempFile = File.createTempFile("dt_ajax_sync_", ".json")
        tempFile.deleteOnExit()
        val store = CustomerLocalBridgeStore(tempFile)
        store.upsertLocalSubscriber(
            subscriberId = "cached_prev_1",
            pppoePassword = "1133",
            customerName = "Preserved Cached Client",
            phoneNumber = "01711110000",
            packageName = "20 Mbps",
            monthlyFeeBdt = 800L,
            dueAmountBdt = 0L,
            billingCycle = "Monthly",
            connectionStatus = ConnectionStatus.ACTIVE
        )

        val indexHtml = """
            <html><body>
              <input name="__RequestVerificationToken" value="tok_android_1" />
              <table id="tblClients">
                <thead><tr><th>SL</th><th>User Name / IP</th><th>Client Name</th><th>Contact No</th><th>Package</th><th>Bill</th><th>Due</th><th>Status</th></tr></thead>
                <tbody></tbody>
              </table>
              <script>
                $('#tblClients').DataTable({
                  processing: true,
                  serverSide: true,
                  ajax: {
                    type: "POST",
                    url: "/MACResellerClient/AjaxCustomerList"
                  }
                });
              </script>
            </body></html>
        """.trimIndent()

        var failSecondOffset = true
        val recordedPostCalls = mutableListOf<Map<String, String>>()
        var cacheClears = 0

        val service = PppoeClientListSyncService(
            localStore = store,
            adminSyncRepository = null,
            cacheClearer = {
                cacheClears++
                Result.success(Unit)
            },
            cookieProvider = { ".AspNet.ApplicationCookie=ok" },
            htmlFetcher = { url, _ ->
                if (url.endsWith("/MACResellerClient/Index")) {
                    HttpFetchOutcome(finalUrl = url, statusCode = 200, body = indexHtml)
                } else {
                    HttpFetchOutcome(finalUrl = url, statusCode = 500, body = "GET not allowed")
                }
            },
            httpRequester = { method, url, _, formBody, headers ->
                if (!url.contains("/MACResellerClient/AjaxCustomerList")) {
                    HttpFetchOutcome(finalUrl = url, statusCode = 404)
                } else if (method != "POST" || formBody.isNullOrBlank()) {
                    HttpFetchOutcome(finalUrl = url, statusCode = 500, body = "Missing DataTables POST payload")
                } else {
                    val params = formBody.split("&").mapNotNull { kv ->
                        val eq = kv.indexOf('=')
                        if (eq > 0) {
                            URLDecoder.decode(kv.substring(0, eq), "UTF-8") to
                                URLDecoder.decode(kv.substring(eq + 1), "UTF-8")
                        } else null
                    }.toMap()
                    recordedPostCalls += params + mapOf(
                        "X-Requested-With" to (headers["X-Requested-With"] ?: ""),
                        "RequestVerificationToken" to (headers["RequestVerificationToken"] ?: "")
                    )
                    val start = params["start"]?.toIntOrNull() ?: 0
                    if (failSecondOffset && start >= 25) {
                        HttpFetchOutcome(finalUrl = url, statusCode = 500, body = "Simulated mid-pagination HTTP 500")
                    } else {
                        val end = minOf(start + 25, 52)
                        val rowsJson = (start until end).joinToString(",") { idx ->
                            val n = idx + 1
                            "[\"$n\",\"pppoe_u$n\",\"Client $n\",\"0172000${"%04d".format(n)}\",\"20Mbps\",\"800\",\"0\",\"Active\"]"
                        }
                        HttpFetchOutcome(
                            finalUrl = url,
                            statusCode = 200,
                            contentType = "application/json",
                            body = """{"recordsTotal":52,"recordsFiltered":52,"data":[$rowsJson]}"""
                        )
                    }
                }
            }
        )

        // Part 1: If offset start=25 HTTP 500s after start=0 returned 25 rows, existing cache MUST be preserved!
        val partialResult = service.synchronizeFromEndpoint()
        assertFalse(partialResult.success)
        assertEquals(0, cacheClears)
        assertTrue(partialResult.errorMessage.orEmpty().contains("preserved", ignoreCase = true))
        assertEquals(listOf("cached_prev_1"), store.getLocalSubscribersSnapshot().map { it.subscriberKey })

        // Part 2: Once all 3 offsets succeed, all 52 rows are retrieved and saved without bare GET failure
        failSecondOffset = false
        recordedPostCalls.clear()
        val okResult = service.synchronizeFromEndpoint()
        assertEquals(52, okResult.syncedCount)
        assertEquals(1, cacheClears)
        assertEquals(3, recordedPostCalls.size)
        assertEquals(listOf("0", "25", "50"), recordedPostCalls.map { it["start"] })
        assertTrue(recordedPostCalls.all { it["X-Requested-With"] == "XMLHttpRequest" })
        assertTrue(recordedPostCalls.all { it["__RequestVerificationToken"] == "tok_android_1" })
        assertEquals(52, store.getLocalSubscribersSnapshot().size)
    }
}
