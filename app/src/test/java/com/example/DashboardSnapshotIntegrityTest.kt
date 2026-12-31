package com.example

import com.example.admin.PppoeAccountFilter
import com.example.admin.PppoeDashboardViewModel
import com.example.customer.AdminSyncRepository
import com.example.customer.ConnectionStatus
import com.example.customer.SyncedSubscriber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardSnapshotIntegrityTest {

    private fun sub(
        key: String,
        name: String = "Customer $key",
        adminUid: String = "admin_1",
        panelId: String = "panel_a",
        syncBatchId: String = "sync_100",
        previousSyncBatchId: String = "",
        isMonitoringOnly: Boolean = false,
        hasMonitoringSnapshot: Boolean = false,
        monitoringStatus: String = "",
        activeOnline: Boolean = false,
        monitoringUpdatedAtMs: Long = 0L,
        phone: String = "",
        address: String = ""
    ) = SyncedSubscriber(
        subscriberKey = key,
        subscriberId = key,
        customerName = name,
        phoneNumber = phone,
        address = address,
        packageName = "20Mbps",
        monthlyFeeBdt = 500L,
        dueAmountBdt = 0L,
        connectionStatus = ConnectionStatus.ACTIVE.name,
        syncedByAdminUid = adminUid,
        panelId = panelId,
        syncBatchId = syncBatchId,
        previousSyncBatchId = previousSyncBatchId,
        isMonitoringOnly = isMonitoringOnly,
        hasMonitoringSnapshot = hasMonitoringSnapshot,
        monitoringStatus = monitoringStatus,
        activeOnline = activeOnline,
        monitoringUpdatedAtMs = monitoringUpdatedAtMs
    )

    @Test
    fun filterAndDeduplicateSubscribers_excludesMonitoringOnlyCrossPanelWrongAdminAndStaleRows() {
        val candidates = listOf(
            sub(key = "u_valid_1", syncBatchId = "sync_200", previousSyncBatchId = "sync_100"),
            // Duplicate preferring current batch over older batch
            sub(key = "u_valid_1", name = "Older Copy", syncBatchId = "sync_100", monitoringUpdatedAtMs = 10L),
            // Legacy doc with blank panelId stays visible for same admin & batch
            sub(key = "u_legacy", panelId = "", syncBatchId = "sync_200"),
            // Monitoring-only row must never inflate subscriber count
            sub(key = "u_mon_only", syncBatchId = "", previousSyncBatchId = "sync_200", isMonitoringOnly = true),
            // Wrong admin UID excluded
            sub(key = "u_other_admin", adminUid = "admin_2", syncBatchId = "sync_200"),
            // Different panelId excluded
            sub(key = "u_other_panel", panelId = "panel_b", syncBatchId = "sync_200"),
            // Stale unrelated batch excluded
            sub(key = "u_stale_old", syncBatchId = "sync_050", previousSyncBatchId = "sync_040"),
            // Transitioning row from next batch linked to sync_200 stays visible once
            sub(key = "u_transition", syncBatchId = "sync_210", previousSyncBatchId = "sync_200")
        )

        val result = AdminSyncRepository.filterAndDeduplicateSubscribers(
            candidates = candidates,
            adminUid = "admin_1",
            activePanelId = "panel_a",
            expectedBatchId = "sync_200"
        )

        assertEquals(listOf("u_legacy", "u_transition", "u_valid_1"), result.map { it.subscriberKey })
        assertEquals("Customer u_valid_1", result.first { it.subscriberKey == "u_valid_1" }.customerName)
        assertTrue(AdminSyncRepository.filterAndDeduplicateSubscribers(candidates, "").isEmpty())
    }

    @Test
    fun preserveLastValidSnapshot_keepsPreviousRowsOnEmptyOrPartialUpdateAndResetsOnPanelSwitch() {
        val valid = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = listOf(sub("u1"), sub("u2")),
            activePanelId = "panel_a",
            lastSyncBatchId = "sync_100",
            lastSyncStatus = "SYNCED",
            lastSyncAtMs = 1_000L,
            reportedSubscriberCount = 2,
            isStale = false,
            monitoringComplete = true,
            dataSource = AdminSyncRepository.SubscriberDataSource.AUTHORITATIVE_BATCH
        )

        val partialEmpty = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = emptyList(),
            activePanelId = "panel_a",
            lastSyncBatchId = "",
            lastSyncStatus = "PARTIAL",
            lastSyncError = "Empty client list snapshot",
            reportedSubscriberCount = 2,
            isStale = true,
            monitoringComplete = false,
            dataSource = AdminSyncRepository.SubscriberDataSource.UNAVAILABLE
        )

        val preserved = PppoeDashboardViewModel.preserveLastValidSnapshot(valid, partialEmpty)
        assertEquals(2, preserved.subscribers.size)
        assertTrue(preserved.isStale)
        assertTrue(preserved.isUsingFallback)
        assertEquals("Empty client list snapshot", preserved.lastSyncError)
        assertEquals(1_000L, preserved.lastSyncAtMs)

        val otherPanel = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = emptyList(),
            activePanelId = "panel_b",
            dataSource = AdminSyncRepository.SubscriberDataSource.UNAVAILABLE
        )
        val switched = PppoeDashboardViewModel.preserveLastValidSnapshot(valid, otherPanel)
        assertTrue(switched.subscribers.isEmpty())
        assertEquals("panel_b", switched.activePanelId)
    }

    @Test
    fun buildDashboardUiState_distinguishesAwaitingSnapshotMissingTelemetryAndMissingFields() {
        val now = 1_700_000_000_000L

        val awaiting = PppoeDashboardViewModel.buildDashboardUiState(
            snapshotState = AdminSyncRepository.ActivePanelSnapshotState(
                activePanelId = "panel_a",
                lastSyncBatchId = "",
                lastSyncStatus = "PARTIAL",
                reportedSubscriberCount = 5,
                isStale = true,
                monitoringComplete = false,
                dataSource = AdminSyncRepository.SubscriberDataSource.UNAVAILABLE
            ),
            query = "",
            nowMillis = now
        )
        assertFalse(awaiting.hasSubscriberSnapshot)
        assertTrue(awaiting.isSnapshotAwaitingData)
        assertTrue(awaiting.isSnapshotPartialOrStale)
        assertFalse(awaiting.hasMonitoringData)
        assertEquals(0L, awaiting.lastMonitoringSyncAtMs)
        assertEquals(5, awaiting.panelReportedSubscriberCount)

        // Missing telemetry with activeOnline=true must NOT count as online or fabricate timestamp
        val missingTelemetry = PppoeDashboardViewModel.buildDashboardUiState(
            snapshotState = AdminSyncRepository.ActivePanelSnapshotState(
                subscribers = listOf(
                    sub(
                        key = "u_no_mon",
                        hasMonitoringSnapshot = false,
                        activeOnline = true,
                        monitoringStatus = "Online",
                        monitoringUpdatedAtMs = 0L,
                        phone = "",
                        address = ""
                    )
                ),
                activePanelId = "panel_a",
                lastSyncBatchId = "sync_1",
                lastSyncStatus = "SYNCED",
                monitoringComplete = true,
                dataSource = AdminSyncRepository.SubscriberDataSource.AUTHORITATIVE_BATCH
            ),
            query = "",
            nowMillis = now
        )
        assertTrue(missingTelemetry.hasSubscriberSnapshot)
        assertFalse(missingTelemetry.hasMonitoringData)
        assertEquals(0, missingTelemetry.activeCount)
        assertEquals(0, missingTelemetry.offlineCount)
        assertEquals(1, missingTelemetry.unmonitoredCount)
        assertEquals(0L, missingTelemetry.lastMonitoringSyncAtMs)
        assertEquals("", missingTelemetry.allSubscribers.single().phoneNumber)
        assertEquals("", missingTelemetry.allSubscribers.single().address)

        // Exact normalized status matching with valid fresh telemetry
        val mixedTelemetry = PppoeDashboardViewModel.buildDashboardUiState(
            snapshotState = AdminSyncRepository.ActivePanelSnapshotState(
                subscribers = listOf(
                    sub("u_on", hasMonitoringSnapshot = true, monitoringStatus = "Connected", monitoringUpdatedAtMs = now - 10_000L),
                    sub("u_off", hasMonitoringSnapshot = true, monitoringStatus = "Disconnected", monitoringUpdatedAtMs = now - 10_000L),
                    sub("u_unk", hasMonitoringSnapshot = true, monitoringStatus = "Active", monitoringUpdatedAtMs = now - 10_000L, activeOnline = true),
                    sub("u_on", hasMonitoringSnapshot = true, monitoringStatus = "Connected", monitoringUpdatedAtMs = now - 10_000L)
                ),
                activePanelId = "panel_a",
                lastSyncBatchId = "sync_2",
                lastSyncStatus = "PARTIAL",
                isStale = true,
                monitoringComplete = false,
                dataSource = AdminSyncRepository.SubscriberDataSource.PANEL_SUBCOLLECTION_FALLBACK,
                isUsingFallback = true
            ),
            query = "",
            accountFilter = PppoeAccountFilter.ALL,
            nowMillis = now
        )
        assertEquals(3, mixedTelemetry.totalCount)
        assertEquals(1, mixedTelemetry.activeCount)
        assertEquals(1, mixedTelemetry.offlineCount)
        assertEquals(1, mixedTelemetry.unknownCount)
        assertEquals(3, mixedTelemetry.totalMonitoredCount)
        assertTrue(mixedTelemetry.isSnapshotPartialOrStale)
    }

    @Test
    fun filterAndDeduplicateSubscribersWithDiagnostics_reportsExactDropCounts() {
        val candidates = listOf(
            sub(key = "", syncBatchId = "sync_200"),
            sub(key = "u_valid", name = "Valid Customer", phone = "01712345678", syncBatchId = "sync_200"),
            sub(key = "u_valid", name = "Older Copy", phone = "", syncBatchId = "sync_210", previousSyncBatchId = "sync_200"),
            sub(key = "u_mon_only", syncBatchId = "", previousSyncBatchId = "sync_200", isMonitoringOnly = true),
            sub(key = "u_wrong_admin", adminUid = "admin_2", syncBatchId = "sync_200"),
            sub(key = "u_other_panel", panelId = "panel_b", syncBatchId = "sync_200"),
            sub(key = "u_stale_batch", syncBatchId = "sync_050", previousSyncBatchId = "sync_040")
        )
        val (result, diag) = AdminSyncRepository.filterAndDeduplicateSubscribersWithDiagnostics(
            candidates = candidates,
            adminUid = "admin_1",
            activePanelId = "panel_a",
            expectedBatchId = "sync_200",
            baseDiagnostics = AdminSyncRepository.SnapshotFilterDiagnostics(
                batchQueryCount = candidates.size,
                clientExpectedPages = 3,
                clientPagesFetched = 3,
                panelBatchCount = 1,
                globalBatchCount = 1
            )
        )
        assertEquals(listOf("u_valid"), result.map { it.subscriberKey })
        assertEquals("Valid Customer", result.single().customerName)
        assertEquals("01712345678", result.single().phoneNumber)
        assertEquals(1, diag.postFilterCount)
        assertEquals(1, diag.droppedBlankKey)
        assertEquals(1, diag.droppedWrongAdmin)
        assertEquals(1, diag.droppedMonitoringOnly)
        assertEquals(1, diag.droppedCrossPanel)
        assertEquals(1, diag.droppedStaleBatch)
        assertEquals(1, diag.dedupedDuplicates)
        assertEquals("Pages 3/3 • Rows 0 • Mirror 1/1 • Filtered 1", PppoeDashboardViewModel.formatDiagnosticsSummary(diag))
    }

    @Test
    fun formatSnapshotAge_andPreservedDiagnosticsRenderAccurately() {
        val now = 1_700_000_000_000L
        assertEquals("", PppoeDashboardViewModel.formatSnapshotAge(0L, now))
        assertEquals("just now", PppoeDashboardViewModel.formatSnapshotAge(now - 20_000L, now))
        assertEquals("15m ago", PppoeDashboardViewModel.formatSnapshotAge(now - 15 * 60_000L, now))
        assertEquals("2h ago", PppoeDashboardViewModel.formatSnapshotAge(now - 2 * 3_600_000L, now))
        assertEquals("3d ago", PppoeDashboardViewModel.formatSnapshotAge(now - 3 * 86_400_000L, now))

        val previous = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = listOf(sub("u1", phone = "01700000001")),
            activePanelId = "panel_a",
            lastSyncBatchId = "sync_100",
            lastSyncStatus = "SYNCED",
            lastSyncAtMs = now - 2 * 3_600_000L,
            lastSuccessfulSnapshotAtMs = now - 2 * 3_600_000L,
            monitoringComplete = true,
            dataSource = AdminSyncRepository.SubscriberDataSource.AUTHORITATIVE_BATCH
        )
        val incoming = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = emptyList(),
            activePanelId = "panel_a",
            lastSyncStatus = "PARTIAL",
            lastSyncError = "Page 2 fetch failed",
            isStale = true,
            monitoringComplete = false,
            dataSource = AdminSyncRepository.SubscriberDataSource.UNAVAILABLE,
            diagnostics = AdminSyncRepository.SnapshotFilterDiagnostics(
                completenessReason = "CLIENT_PAGE_FETCH_ERROR",
                clientExpectedPages = 3,
                clientPagesFetched = 2,
                clientRejectedRows = 1
            )
        )
        val preserved = PppoeDashboardViewModel.preserveLastValidSnapshot(previous, incoming)
        val uiState = PppoeDashboardViewModel.buildDashboardUiState(preserved, query = "", nowMillis = now)
        assertEquals(now - 2 * 3_600_000L, uiState.lastSuccessfulSnapshotAtMs)
        assertEquals("2h ago", uiState.snapshotAgeLabel)
        assertEquals(1, uiState.totalCount)
        assertTrue(uiState.isSnapshotPartialOrStale)
        assertTrue(uiState.diagnosticsSummary.contains("CLIENT_PAGE_FETCH_ERROR"))
        assertTrue(uiState.diagnosticsSummary.contains("Pages 2/3"))
        assertTrue(uiState.diagnosticsSummary.contains("Rejected 1"))
    }

    @Test
    fun formatDiagnosticsSummary_andPreserveLastValidSnapshot_exposeParserDiagnosticsWithoutPii() {
        val now = 1_700_000_000_000L
        val validPrevious = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = listOf(sub("u1", name = "Secret Customer Name", phone = "01799999999")),
            activePanelId = "panel_a",
            lastSyncBatchId = "sync_prev",
            lastSyncStatus = "SYNCED",
            lastSyncAtMs = now - 3_600_000L,
            lastSuccessfulSnapshotAtMs = now - 3_600_000L,
            reportedSubscriberCount = 1,
            monitoringComplete = true,
            dataSource = AdminSyncRepository.SubscriberDataSource.AUTHORITATIVE_BATCH
        )
        val schemaMismatchIncoming = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = emptyList(),
            activePanelId = "panel_a",
            lastSyncStatus = "PARTIAL",
            lastSyncError = "ISP Panel returned an empty snapshot (SCHEMA_HEADER_MISMATCH); previous valid counts preserved.",
            isStale = true,
            monitoringComplete = false,
            dataSource = AdminSyncRepository.SubscriberDataSource.UNAVAILABLE,
            diagnostics = AdminSyncRepository.SnapshotFilterDiagnostics(
                completenessReason = "SCHEMA_HEADER_MISMATCH",
                clientExpectedPages = 4,
                clientPagesFetched = 4,
                clientRowsParsed = 0,
                clientRejectedRows = 0,
                panelBatchCount = 0,
                globalBatchCount = 0,
                monitoringPagesFetched = 1,
                headerFound = false,
                usedAjaxFallback = true,
                batchQueryCount = 0
            )
        )

        val preserved = PppoeDashboardViewModel.preserveLastValidSnapshot(validPrevious, schemaMismatchIncoming)
        assertEquals(1, preserved.subscribers.size)
        assertEquals("sync_prev", preserved.lastSyncBatchId)
        assertEquals(false, preserved.diagnostics.headerFound)
        assertEquals(true, preserved.diagnostics.usedAjaxFallback)
        assertEquals(1, preserved.diagnostics.monitoringPagesFetched)
        assertEquals("SCHEMA_HEADER_MISMATCH", preserved.diagnostics.completenessReason)

        val summary = PppoeDashboardViewModel.formatDiagnosticsSummary(preserved.diagnostics)
        assertTrue(summary.contains("SCHEMA_HEADER_MISMATCH"))
        assertTrue(summary.contains("Pages 4/4"))
        assertTrue(summary.contains("Rows 0"))
        assertTrue(summary.contains("Header: no"))
        assertTrue(summary.contains("AJAX: yes"))
        assertTrue(summary.contains("MonPages 1"))
        assertTrue(summary.contains("Mirror 0/0"))
        assertFalse(summary.contains("Secret Customer Name"))
        assertFalse(summary.contains("01799999999"))
    }

    @Test
    fun partialSnapshotPreservesClientCompletenessCountersAndShowsThemInSummary() {
        val previous = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = listOf(sub("u1")),
            activePanelId = "panel_a",
            lastSyncBatchId = "sync_valid",
            lastSyncStatus = "SYNCED",
            monitoringComplete = true,
            dataSource = AdminSyncRepository.SubscriberDataSource.AUTHORITATIVE_BATCH
        )
        val incoming = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = emptyList(),
            activePanelId = "panel_a",
            lastSyncStatus = "PARTIAL",
            isStale = true,
            monitoringComplete = false,
            dataSource = AdminSyncRepository.SubscriberDataSource.UNAVAILABLE,
            diagnostics = AdminSyncRepository.SnapshotFilterDiagnostics(
                completenessReason = "",
                clientRowsParsed = 47,
                clientExpectedTotalEntries = 52,
                clientUniqueSubscribers = 46,
                clientRejectedRows = 1,
                clientDuplicateRows = 1
            )
        )

        val preserved = PppoeDashboardViewModel.preserveLastValidSnapshot(previous, incoming)
        assertEquals(1, preserved.subscribers.size)
        assertEquals("sync_valid", preserved.lastSyncBatchId)
        assertEquals(52, preserved.diagnostics.clientExpectedTotalEntries)
        assertEquals(46, preserved.diagnostics.clientUniqueSubscribers)
        assertEquals(1, preserved.diagnostics.clientDuplicateRows)

        val summary = PppoeDashboardViewModel.formatDiagnosticsSummary(preserved.diagnostics)
        assertTrue(summary.contains("Unique 46/52"))
        assertTrue(summary.contains("Duplicates 1"))
        assertTrue(summary.contains("Rejected 1"))
    }

    @Test
    fun partialSnapshotPreservesClientCompletenessCountersAndShowsThemInSummary() {
        val previous = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = listOf(sub("u1")),
            activePanelId = "panel_a",
            lastSyncBatchId = "sync_valid",
            lastSyncStatus = "SYNCED",
            monitoringComplete = true,
            dataSource = AdminSyncRepository.SubscriberDataSource.AUTHORITATIVE_BATCH
        )
        val incoming = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = emptyList(),
            activePanelId = "panel_a",
            lastSyncStatus = "PARTIAL",
            isStale = true,
            monitoringComplete = false,
            dataSource = AdminSyncRepository.SubscriberDataSource.UNAVAILABLE,
            diagnostics = AdminSyncRepository.SnapshotFilterDiagnostics(
                completenessReason = "",
                clientRowsParsed = 47,
                clientExpectedTotalEntries = 52,
                clientUniqueSubscribers = 46,
                clientRejectedRows = 1,
                clientDuplicateRows = 1
            )
        )

        val preserved = PppoeDashboardViewModel.preserveLastValidSnapshot(previous, incoming)
        assertEquals(1, preserved.subscribers.size)
        assertEquals("sync_valid", preserved.lastSyncBatchId)
        assertEquals(52, preserved.diagnostics.clientExpectedTotalEntries)
        assertEquals(46, preserved.diagnostics.clientUniqueSubscribers)
        assertEquals(1, preserved.diagnostics.clientDuplicateRows)

        val summary = PppoeDashboardViewModel.formatDiagnosticsSummary(preserved.diagnostics)
        assertTrue(summary.contains("Unique 46/52"))
        assertTrue(summary.contains("Duplicates 1"))
        assertTrue(summary.contains("Rejected 1"))
    }

    @Test
    fun failedSyncDoesNotRefreshSuccessfulSnapshotAge() {
        val now = 1_700_000_000_000L
        val previous = AdminSyncRepository.ActivePanelSnapshotState(
            subscribers = listOf(sub("u1")),
            activePanelId = "panel_a",
            lastSyncAtMs = now - 60_000L,
            lastSuccessfulSnapshotAtMs = now - 7_200_000L
        )
        val incoming = AdminSyncRepository.ActivePanelSnapshotState(
            activePanelId = "panel_a",
            lastSyncAtMs = now,
            lastSyncStatus = "PARTIAL",
            isStale = true
        )
        val preserved = PppoeDashboardViewModel.preserveLastValidSnapshot(previous, incoming)
        assertEquals(now - 7_200_000L, preserved.lastSuccessfulSnapshotAtMs)
        assertEquals("2h ago", PppoeDashboardViewModel.buildDashboardUiState(preserved, "", nowMillis = now).snapshotAgeLabel)
        val unknown = PppoeDashboardViewModel.buildDashboardUiState(
            incoming, "", nowMillis = now
        )
        assertEquals(0L, unknown.lastSuccessfulSnapshotAtMs)
        assertEquals("", unknown.snapshotAgeLabel)
    }

}
