package com.example

import com.example.customer.AdminSyncRepository
import com.example.customer.PppoeClientListSyncService
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomerCloudSyncStatusTest {

    @Test
    fun resolveCustomerCloudSyncError_flagsUnavailableAuthAndRemoteFailures() {
        val unavailable = PppoeClientListSyncService.resolveCustomerCloudSyncError(
            adminSyncRepositoryPresent = false,
            cloudOutcome = null
        )
        assertNotNull(unavailable)
        assertTrue(unavailable!!.contains("unavailable", ignoreCase = true))

        val nullOutcome = PppoeClientListSyncService.resolveCustomerCloudSyncError(
            adminSyncRepositoryPresent = true,
            cloudOutcome = null
        )
        assertNotNull(nullOutcome)

        val authNeeded = PppoeClientListSyncService.resolveCustomerCloudSyncError(
            adminSyncRepositoryPresent = true,
            cloudOutcome = AdminSyncRepository.CloudAutoSyncOutcome(needsAdminAuth = true)
        )
        assertNotNull(authNeeded)
        assertTrue(authNeeded!!.contains("Google Sign-In", ignoreCase = true))

        val firestoreError = PppoeClientListSyncService.resolveCustomerCloudSyncError(
            adminSyncRepositoryPresent = true,
            cloudOutcome = AdminSyncRepository.CloudAutoSyncOutcome(
                errorMessage = "PERMISSION_DENIED: Missing or insufficient permissions"
            )
        )
        assertEquals("PERMISSION_DENIED: Missing or insufficient permissions", firestoreError)

        val success = PppoeClientListSyncService.resolveCustomerCloudSyncError(
            adminSyncRepositoryPresent = true,
            cloudOutcome = AdminSyncRepository.CloudAutoSyncOutcome(uploadedSubscribers = 52)
        )
        assertNull(success)
    }

    @Test
    fun panelLinkAndAjaxExtractors_blockActionEndpointsAndAllowReadOnlyEndpoints() = runTest {
        val baseClientUrl = "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index"
        val html = """
            <html><body>
              <a class="page-link" href="/MACResellerClient/Index?page=2">2</a>
              <a class="page-link" href="/MACResellerClient/IndividualMacAddressCheck?page=2">Check MAC</a>
              <a class="page-link" href="/MACResellerClient/MonthlyBillGenerationAsync?page=2">Gen Bill</a>
              <a class="page-link" href="/MACResellerClient/Details/123?page=2">Details</a>
              <a class="page-link" href="/MACResellerClient/Edit/123?page=2">Edit</a>
              <a class="page-link" href="/MACResellerClient/Delete/123?page=2">Delete</a>
              <a class="page-link" href="/MACResellerClient/Fixer?page=2">Fixer</a>
              <a class="page-link" href="/Account/Logoff?page=2">Logout</a>
              <a class="page-link" href="https://evil.example/MACResellerClient/Index?page=3">OffOrigin</a>
              <script>
                $('#t').DataTable({
                  ajax: '/MACResellerClient/IndividualMacAddressCheck/99',
                  sAjaxSource: '/MACResellerClient/GetLegacyClients',
                  url: '/MACResellerClient/MonthlyBillGenerationAsync'
                });
                $('#t2').DataTable({
                  ajax: { url: '/MACResellerClient/LoadClients' }
                });
              </script>
            </body></html>
        """.trimIndent()

        val pageUrls = PppoeClientListSyncService.extractPaginationUrls(html, baseClientUrl, isMonitoring = false)
        assertEquals(
            listOf("https://rocketinternet.ispdigital.cloud/MACResellerClient/Index?page=2"),
            pageUrls
        )

        val ajaxUrls = PppoeClientListSyncService.extractDataTableAjaxUrls(html, baseClientUrl, isMonitoring = false)
        assertEquals(
            listOf(
                "https://rocketinternet.ispdigital.cloud/MACResellerClient/GetLegacyClients",
                "https://rocketinternet.ispdigital.cloud/MACResellerClient/LoadClients"
            ),
            ajaxUrls
        )
        assertFalse(ajaxUrls.any { it.contains("IndividualMacAddressCheck", ignoreCase = true) })
        assertFalse(ajaxUrls.any { it.contains("MonthlyBillGenerationAsync", ignoreCase = true) })

        val baseMonUrl = "https://rocketinternet.ispdigital.cloud/MACResellerMonitoring/Index"
        val monHtml = """
            <html><body>
              <a class="page-link" href="/MACResellerMonitoring/Index?page=2">2</a>
              <a class="page-link" href="/MACResellerMonitoring/Disconnect/77?page=2">Kick</a>
              <script>
                $('#mon').dataTable({
                  sAjaxSource: '/MACResellerMonitoring/GetOnlineJson'
                });
                $('#mon2').dataTable({
                  ajax: '/MACResellerMonitoring/Kick/55'
                });
              </script>
            </body></html>
        """.trimIndent()
        assertEquals(
            listOf("https://rocketinternet.ispdigital.cloud/MACResellerMonitoring/Index?page=2"),
            PppoeClientListSyncService.extractPaginationUrls(monHtml, baseMonUrl, isMonitoring = true)
        )
        assertEquals(
            listOf("https://rocketinternet.ispdigital.cloud/MACResellerMonitoring/GetOnlineJson"),
            PppoeClientListSyncService.extractDataTableAjaxUrls(monHtml, baseMonUrl, isMonitoring = true)
        )
    }

    @Test
    fun incompleteNonEmptyEndpointSnapshot_isRejectedBeforeCacheReplacement() {
        val pageErrorReason = PppoeClientListSyncService.resolveIncompleteEndpointSnapshotReason(
            isComplete = false,
            completenessReason = "CLIENT_PAGE_FETCH_ERROR",
            subscriberCount = 12
        )
        assertNotNull(pageErrorReason)
        assertTrue(pageErrorReason!!.contains("preserved", ignoreCase = true))

        val sessionExpiredReason = PppoeClientListSyncService.resolveIncompleteEndpointSnapshotReason(
            isComplete = false,
            completenessReason = "SESSION_EXPIRED_MID_PAGINATION",
            subscriberCount = 25
        )
        assertNotNull(sessionExpiredReason)
        assertTrue(sessionExpiredReason!!.contains("expired", ignoreCase = true))

        val belowExpectedReason = PppoeClientListSyncService.resolveIncompleteEndpointSnapshotReason(
            isComplete = false,
            completenessReason = "ENTRY_COUNT_BELOW_EXPECTED",
            subscriberCount = 25
        )
        assertNotNull(belowExpectedReason)
        assertTrue(belowExpectedReason!!.contains("preserved", ignoreCase = true))
    }

    @Test
    fun completeEndpointSnapshot_isAcceptedAndEmptySnapshotIsNotTreatedAsPartial() {
        assertNull(
            PppoeClientListSyncService.resolveIncompleteEndpointSnapshotReason(
                isComplete = true,
                completenessReason = "COMPLETE",
                subscriberCount = 52
            )
        )
        assertNull(
            PppoeClientListSyncService.resolveIncompleteEndpointSnapshotReason(
                isComplete = false,
                completenessReason = "EMPTY_CLIENT_LIST",
                subscriberCount = 0
            )
        )
    }

    @Test
    fun extractDataTableAjaxRequests_detectsMultiKeyPostAjaxCustomerListAndBlocksActions() {
        val baseClientUrl = "https://rocketinternet.ispdigital.cloud/MACResellerClient/Index"
        val html = """
            <html><body>
              <script>
                $('#tblClients').DataTable({
                  processing: true,
                  serverSide: true,
                  ajax: {
                    type: "POST",
                    url: "/MACResellerClient/AjaxCustomerList"
                  }
                });
                function runActions() {
                  $.post('/MACResellerClient/IndividualMacAddressCheck', { id: 10 });
                  $.post('/MACResellerClient/MonthlyBillGenerationAsync', { id: 10 });
                }
              </script>
            </body></html>
        """.trimIndent()

        val specs = PppoeClientListSyncService.extractDataTableAjaxRequests(html, baseClientUrl, isMonitoring = false)
        assertEquals(1, specs.size)
        assertEquals("https://rocketinternet.ispdigital.cloud/MACResellerClient/AjaxCustomerList", specs.first().url)
        assertEquals("POST", specs.first().method)
    }
}

