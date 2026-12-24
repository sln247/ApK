# Cloud Connect & Snapshot Integrity Report

**Scope:** Authoritative data pipeline from ISP Panel HTML/DataTables AJAX -> `IspPanelClient` (`ispPanelClient.ts`) -> `CloudSyncEngine` (`syncEngine.ts`) -> Firestore (`panels`, `panel/subscribers`, `subscribers`) -> `AdminSyncRepository.observeSyncedSubscribers()` -> `PppoeDashboardViewModel`.

---

## 1. End-to-End Snapshot Pipeline Verification

1. **Authentication & Session Continuity (`IspPanelClient.authenticateJar`):**
   - `SimpleCookieJar` splits multi-cookie `Set-Cookie` headers without breaking `Expires=Wed, ...` commas and evicts `Max-Age=0`/expired cookies.
   - `parseLoginForm` extracts SoftifyBD CSRF tokens and desktop `Username`/`Password` field names accurately without duplicating inputs, performing pre-check `/Account/UserCredentialsCheck` when present before `POST /Account/LoginChecker`.
   - Fails closed on session expiry (`SESSION_COOKIE_FAILED`) without corrupting existing vault credentials or active panel state (`F-01`, `cloudConnect.test.js` #7, #13).

2. **Safe Read-Only Pagination & DataTables AJAX Traversal (`F-01`, `F-03`, `F-10`):**
   - **Root cause of `EMPTY_SNAPSHOT • Pages 4/4` / partial 500s:** Panel pages embed action URLs (`/MACResellerClient/IndividualMacAddressCheck/{id}`, `/MonthlyBillGenerationAsync`, `/Details/{id}`, `/Edit/{id}`, `/Fixer`) matching broad link/JS substrings, while ASP.NET MVC DataTables endpoints like `/MACResellerClient/AjaxCustomerList` require `POST`/`GET` DataTables parameters (`draw`, `start`, `length`, `iDisplayStart`, `iDisplayLength`, `sEcho`), `__RequestVerificationToken`, `Origin`, and `Referer` (failing with HTTP 500 on bare GET).
   - **Fix:** `BLOCKED_PANEL_ACTION_RE` + `isSafeReadOnlyClientPath()` + `isSafeReadOnlyMonitoringPath()` strictly block mutating/action URLs while allowing read-only client (`AjaxCustomerList`, `GetLegacyClients`, `LoadClients`, `Index?page=N`) and monitoring (`AjaxOnlineList`, `GetOnlineJson`, `GetOnlineClientsJson`, `MACResellerMonitoring/Index?page=N`) paths. Both `ispPanelClient.ts` and Android `PppoeClientListSyncService.kt` detect `{ type: "POST", url: ... }` / `sServerMethod`, execute `fetchDataTableAjaxPage()` with `POST`/`GET` fallback, and paginate `start += pageRowCount` across all server-side offsets until `expectedTotalEntries`.
   - **Sub-page AJAX Support (`F-03`):** Triggers DataTables AJAX when HTML rows are empty OR `expectedTotalEntries > rows` with no HTML pagination links.
   - **Android Partial-Snapshot Guard (PR `#19`):** `PppoeClientListSyncService.resolveIncompleteEndpointSnapshotReason()` rejects non-empty incomplete multi-page responses BEFORE `clearCachesAndSaveRetrievedRecordsLocked()`, preserving prior local and Firestore caches.

3. **Schema Fail-Closed & Legacy Alias Handling:**
   - Scans up to 5 header rows in HTML tables and legacy DataTables (`aaData`, `iTotalRecords`, `iTotalDisplayRecords`, `aoColumns`, array-of-arrays + HTML fallback headers) across both backend (`ispPanelClient.ts`) and Android (`PppoeClientListSyncService.kt`).
   - Rejects unknown schemas cleanly (`headerFound=false`, `completenessReason=SCHEMA_HEADER_MISMATCH`) instead of mis-indexing arbitrary columns.
   - No subscriber count (e.g., `52` or `60`) is hardcoded anywhere; counts reflect dynamic deduplication (`normalizeSubscriberKey`) and completeness checks (`expectedTotalEntries > uniqueSubscribers` -> `ENTRY_COUNT_BELOW_EXPECTED`).

4. **Strict Monitoring Classification:**
   - `classifyMonitoringStatus()` recognizes ONLY explicit connected labels (`online`, `connected`, `running`, `session active`) as `ONLINE`, and explicit disconnected labels (`offline`, `disconnected`, `not connected`, `down`, `closed`, `inactive`, `disabled`) as `OFFLINE`.
   - Non-standard client-account words like `"Active"` in a status column remain `UNKNOWN` (`activeOnline = false`), preventing inflated online counts (`cloudConnect.test.js` #19, #20, #33).

5. **Atomic Snapshot Replacement, Stale Guard & Mirror Verification:**
   - When `clientListComplete == false` or `subscribers.length == 0`:
     - Engine **aborts replacement** of `lastSyncBatchId` and `lastSuccessfulSnapshotAtMs`.
     - Existing valid `subscriberCount` and subscriber documents remain intact while setting `lastSyncStatus = "PARTIAL"` / `isStale = true` and recording PII-free parser diagnostics (`completenessReason`, `pagesFetched`, `expectedPages`, `rowsParsed`, `headerFound`, `usedAjaxFallback`).
   - When `clientListComplete == true` and `subscribers.length > 0`:
     - Writes both per-panel collection and global `subscribers` mirror tagged with candidate `syncBatchId`.
     - Queries both collections after commit; if `globalBatchCount < panelBatchCount`, flags `MIRROR_COUNT_MISMATCH` and refuses to advance `lastSyncBatchId`.

---

## 2. Live Render Backend Observations (Read-Only)

- `GET https://rocket-isp-cloud-backend.onrender.com/health` -> **HTTP 200**: `{"ok":true,"service":"rocket-cloud-connect","region":"asia-southeast1","databaseId":"ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971","vaultConfigured":true}`
- Live panel sync (`trigger`) was **Not Executed** because no reseller credentials are stored or permitted in this environment.
