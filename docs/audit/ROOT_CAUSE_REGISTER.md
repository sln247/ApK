# Root Cause Register (All 9 Required Fields Per Finding)

Every finding below reflects verified code inspection and test execution on `sln247/ApK`.

---

### Finding F-01
- **ID:** `F-01`
- **Title:** Panel pagination & DataTables AJAX extractors crawled mutating/action endpoints (`IndividualMacAddressCheck`, `MonthlyBill*`, `Details`, `Edit`, `Fixer`, `Login/Logoff`)
- **Severity:** **CRITICAL**
- **Component / File / Line:** `cloud-backend/src/panel/ispPanelClient.ts:2194-2379`; `app/src/main/java/com/example/customer/PppoeClientListSyncService.kt:724-766, 1572-1601, 1649-1699, 1906-1910`
- **Root Cause:** Permissive regexes matching substrings like `macresellerclient` or `page=` matched action links and AJAX callbacks inside action columns/scripts. Issuing GET requests to endpoints such as `/MACResellerClient/IndividualMacAddressCheck/{id}` or `/MonthlyBillGenerationAsync` returned HTTP 500 or triggered unintended panel actions, causing `CLIENT_PAGE_FETCH_ERROR` or aborting multi-page snapshot collection (`EMPTY_SNAPSHOT • Pages 4/4` / missing rows).
- **Evidence:** Screenshot evidence showing `EMPTY_SNAPSHOT • Pages 4/4` (`PARTIAL` sync); inspection of `extractClientDataTableAjaxUrls` and `extractClientListPaginationUrls` in both backend and Android prior to allowlisting; PR `#17` on `sln247/ApK` attempted only partial filtering on `IndividualMacAddressCheck` in pagination only.
- **Fix Applied:** Added explicit `BLOCKED_PANEL_ACTION_RE` / `BLOCKED_PANEL_ACTION_REGEX` plus strict read-only path allowlists (`isSafeReadOnlyClientPath`, `isSafeReadOnlyMonitoringPath`) across all four extractors (client AJAX, client pagination, monitoring AJAX, monitoring pagination) in both `ispPanelClient.ts` and `PppoeClientListSyncService.kt`. Passed `isMonitoring = true` from monitoring HTML/AJAX callers on Android.
- **Verification Result:** **PASS** — Verified by `cloudConnect.test.js` tests #27 and #33, and `CustomerCloudSyncStatusTest.kt`. Blocked action URLs return empty or are skipped while valid `GetLegacyClients` / `LoadClients` / `Index?page=N` proceed.
- **Remaining Action:** Deploy updated `cloud-backend` to Render and ship updated Manager APK via CI.

---

### Finding F-02
- **ID:** `F-02`
- **Title:** Oversized or non-conforming subscriber string/numeric fields could trigger Firestore Rules rejection during cloud sync
- **Severity:** **HIGH**
- **Component / File / Line:** `cloud-backend/src/panel/ispPanelClient.ts` (bounds), `cloud-backend/src/sync/syncEngine.ts` (`clampStr`, `clampBdt`, `panelCustomerId` check), `app/src/main/java/com/example/customer/AdminSyncRepository.kt:602-603`
- **Root Cause:** `firestore.rules` (`isValidSyncedSubscriber`, lines 121–160) strictly enforces max lengths (`subZoneBox <= 60`, `connectionType <= 30`, `macAddress <= 32`, `callerIdMac <= 40`, `nasInterface <= 60`, `address <= 180`, `connectionDate <= 48`), numeric regex (`panelCustomerId` `^[0-9]{1,20}$`), and BDT range `0..1_000_000`. Prior code sliced `subZoneBox` to `120`, `connectionType` to `40`, `macAddress` to `40`, `nasInterface` to `80` in TS, and `AdminSyncRepository.kt:602-603` sliced `connectionDate` to `40` (shorter than `48`) and `address` to `240` (exceeding `180`), and `syncEngine.ts` lacked final defensive clamping before batch commit.
- **Evidence:** Direct comparison against `firestore.rules:121-160`. While Cloud Backend uses Admin SDK (bypassing client rules), client-side Android writes hit `firestore.rules` directly, and keeping backend documents canonical prevents cross-path validation skew.
- **Fix Applied:** Tightened slices in `ispPanelClient.ts`; added `clampStr` & `clampBdt` + regex guard for `panelCustomerId` in `syncEngine.ts`; aligned `AdminSyncRepository.kt:602-603` to `.take(48)` and `.take(180)`. Added legacy property aliases (`PayabaleBill`/`PayableBill`/`BalanceDue`/`MobileNumber`/`ConnectionStatus`) in `ispPanelClient.ts`.
- **Verification Result:** **PASS** — Verified by `cloudConnect.test.js` test #34 (`CloudSyncEngine clamps all synced subscriber string and numeric fields to firestore.rules bounds`) and `firestore.test.js` (17/17).
- **Remaining Action:** None locally; deploy updated `cloud-backend` to Render.

---

### Finding F-03
- **ID:** `F-03`
- **Title:** Paginated client HTML pages after page 1 lacked DataTables AJAX fallback when `tbody` was AJAX-populated
- **Severity:** **HIGH**
- **Component / File / Line:** `cloud-backend/src/panel/ispPanelClient.ts:1895-1908`
- **Root Cause:** `fetchClientAndMonitoringPages()` checked `extractClientDataTableAjaxUrls` on page 1 (`page1Parsed.subscribers.length === 0`) but only checked `extractClientListPaginationUrls` on subsequent queued HTML pages (`extraParsed.subscribers.length === 0`). If a paginated sub-view rendered an empty DataTable `<tbody>` loaded via AJAX, its AJAX source was never fetched.
- **Evidence:** Observed during Test #33 execution when `page=3` rendered a DataTable shell + `GetLegacyClients` AJAX script and returned `clientListComplete = false`.
- **Fix Applied:** Added DataTables AJAX fallback discovery on `extraParsed.subscribers.length === 0` using `extractClientDataTableAjaxUrls(extraPage.body, nextUrl)` and enqueued with `ajaxClientUrls` (`X-Requested-With` + `Referer` headers).
- **Verification Result:** **PASS** — `cloudConnect.test.js` #33 passes (52 unique subscribers, `clientListComplete = true`).
- **Remaining Action:** Deploy updated `cloud-backend` to Render.

---

### Finding F-04
- **ID:** `F-04`
- **Title:** Customer portal cloud-sync failures masked as `success = true` and `MainViewModel` masked `ADMIN_AUTH_REQUIRED`
- **Severity:** **HIGH**
- **Component / File / Line:** `app/src/main/java/com/example/customer/PppoeClientListSyncService.kt:201-208, 350-415, 728-740`; `app/src/main/java/com/example/ui/MainViewModel.kt`
- **Root Cause:** (1) `clearCachesAndSaveRetrievedRecordsLocked()` returned `PppoeEndpointSyncResult(success = true)` after saving to `localStore` even if `adminSyncRepository` was `null`, user lacked Admin Google Auth, or Firestore sync returned an error. (2) Switching `success = false` then caused `MainViewModel.synchronizeMainPanelPppoeEndpoint()` to hit `when { !syncResult.success -> ERROR ... }` before checking `syncResult.needsAdminGoogleAuth`, hiding Google Sign-In recovery. (3) Gating monitoring updates on `if (result.success ...)` would also skip local monitoring enrichment whenever cloud push failed.
- **Evidence:** GitHub PR `#5` analysis + code inspection of `PppoeClientListSyncService.kt` and `MainViewModel.kt` + 4 tests in `CustomerPortalLogicTest.kt` (`1278, 1871, 2008, 2075`).
- **Fix Applied:** Added `resolveCustomerCloudSyncError()` in `PppoeClientListSyncService.kt`, returned `success = (cloudError == null)` and `errorMessage = cloudError`, updated lines 201 & 208 to check `result.syncedCount > 0`, and reordered `MainViewModel.kt` to evaluate `syncResult.needsAdminGoogleAuth` before `!syncResult.success`. Updated the 4 `adminSyncRepository = null` tests in `CustomerPortalLogicTest.kt` and added `CustomerCloudSyncStatusTest.kt`.
- **Verification Result:** **PASS** — `CustomerCloudSyncStatusTest` (2/2) + `CustomerPortalLogicTest` (43/43) pass.
- **Remaining Action:** Build & distribute updated Manager release APK via CI.

---

### Finding F-05
- **ID:** `F-05`
- **Title:** Rocket Care `GitHubReleaseUpdater` lacked multi-page pagination, `prerelease` filtering, cross-app `versionCode` guard, and manifest download error propagation
- **Severity:** **HIGH**
- **Component / File / Line:** `customerapp/src/main/java/com/rocketisp/customer/updater/GitHubReleaseUpdater.kt:26-350, 587-611, 651-692`
- **Root Cause:** Rocket Care's copy of `GitHubReleaseUpdater` still queried only a single default page of `/releases`, did not filter `prerelease == true`, silently swallowed manifest HTTP errors (`.orEmpty()`), could match `manager-versionCode` in fallback body parsing, and treated HTTP 429 generically.
- **Evidence:** Line-by-line comparison against `:app`'s repaired `GitHubReleaseUpdater.kt`. When GitHub releases exceed page 1 due to numerous `manager-v*` tags, Care could miss valid updates or show inaccurate status.
- **Fix Applied:** Upgraded `:customerapp`'s `GitHubReleaseUpdater.kt` to match Manager's hardened logic: `per_page=100` + `Link: rel="next"` pagination up to 5 pages, `draft` and `prerelease` skipping, `loadManifest()` Result error propagation, cross-app prefix exclusion in `extractVersionCodeFromBody()`, HTTP 429 rate-limit handling, and injectable `fetchLatestReleaseCheckForAppWithFetcher()` for deterministic tests.
- **Verification Result:** **PASS** — `CustomerInAppUpdateTest.kt` (12/12 PASSED, including multi-page, prerelease/draft skip, cross-app rejection, and manifest error propagation).
- **Remaining Action:** Build & distribute updated Care release APK via CI.

---

### Finding F-06
- **ID:** `F-06`
- **Title:** Router remote action `IconButton` used `.size(30.dp)` below Material Design 3 48.dp minimum touch target
- **Severity:** **LOW**
- **Component / File / Line:** `app/src/main/java/com/example/admin/ui/PppoeDashboardComponents.kt:315`
- **Root Cause:** Interactive `IconButton` modifier applied `.size(30.dp)` directly on the touch container instead of sizing only the inner `Icon(modifier = Modifier.size(18.dp))`.
- **Evidence:** Direct inspection of `PppoeDashboardComponents.kt:315`.
- **Fix Applied:** Updated container modifier to `.size(48.dp)` while preserving inner `18.dp` icon geometry.
- **Verification Result:** **PASS** — `:app` compiles cleanly and all 114 UI/Robolectric tests pass.
- **Remaining Action:** None.

---

### Finding F-07
- **ID:** `F-07`
- **Title:** Live Render Central Update API (`/v1/updates/*`) serves stale metadata behind latest GitHub releases
- **Severity:** **MEDIUM**
- **Component / File / Line:** `https://rocket-isp-cloud-backend.onrender.com/v1/updates/rocket_isp_manager` & `rocket_care`; `.github/workflows/release-manager.yml:644-662`, `.github/workflows/release-care.yml:644-662`
- **Root Cause:** Live read-only GET probes during this audit observed `/v1/updates/rocket_isp_manager` returning `versionCode: 34, versionName: "1.2.6"` (while screenshot shows `manager-v1.3.23` Build 58 on GitHub) and `/v1/updates/rocket_care` returning `versionCode: 36, versionName: "1.2.7"` (while `customerapp/version.properties` is `37` / `1.3.0`). Likely `CLOUD_CONNECT_CI_TOKEN` secret mismatch/absence on GitHub Actions or missed CI publish step.
- **Evidence:** Read-only `curl` responses against Render endpoints during audit baseline.
- **Fix Applied:** Verified Express `POST /v1/updates/:appId/publish` & public GET logic via tests #8 and #9 (passing).
- **Remaining Action:** **Not Executed / Blocked locally** — Owner must verify `CLOUD_CONNECT_CI_TOKEN` matches between GitHub Repository Secrets and Render env vars, then run CI release workflows.

---

### Finding F-08
- **ID:** `F-08`
- **Title:** Repository `app/version.properties` (`35`/`1.3.0`) & `customerapp/version.properties` (`37`/`1.3.0`) lag GitHub release history
- **Severity:** **INFO**
- **Component / File / Line:** `app/version.properties:2-3`; `customerapp/version.properties:2-3`; `.github/workflows/release-manager.yml:152-245`
- **Root Cause:** GitHub Actions computes `max_published_code + 1` dynamically at release time rather than committing bumped `version.properties` back to `main`, causing local `assembleDebug` builds to report Build 35 while installed GitHub APK is Build 58.
- **Evidence:** `app/version.properties` lines 2–3 vs latest GitHub release tags (`manager-v1.3.31`, `care-v1.3.20`).
- **Fix Applied:** Documented behavior; CI workflow monotonic guard (`max_published_code + 1`) prevents version regressions during CI releases.
- **Remaining Action:** Optionally sync `version.properties` before next tag push on `main`.

---

### Finding F-09
- **ID:** `F-09`
- **Title:** Open GitHub PR `#19` & stale PRs (`#17`, `#15`, `#11`, `#10`, `#9`, `#5`, `#1`) status relative to `main` (`0cbf012b`)
- **Severity:** **INFO**
- **Component / File / Line:** GitHub `sln247/ApK` open PR branches (`PR #19 @ 8ba09d82`)
- **Root Cause:** PR `#19` (`audit/empty-snapshot-preservation-regression`) added `resolveIncompleteEndpointSnapshotReason()` in `PppoeClientListSyncService.kt` + empty-snapshot regression tests not yet merged into `main`. Older PRs (`#17`, `#11`, `#10`, `#9`, `#5`, `#1`) were superseded on `main`; `#15` (`cloud-autopilot-browser`) introduces Chromium `--no-sandbox` and DNS-rebinding TOCTOU risks.
- **Evidence:** Live GitHub PR & diff inspection vs local workspace.
- **Fix Applied:** Ported PR `#19` completely (`resolveIncompleteEndpointSnapshotReason()`, `CustomerCloudSyncStatusTest` non-empty partial snapshot tests, and `empty_snapshot` test in `cloudConnect.test.js`).
- **Remaining Action:** Close `#19`, `#17`, `#11`, `#10`, `#9`, `#5`, `#1` on GitHub once current fixes are pushed; keep `#15` blocked unless Chromium sandbox & SSRF DNS-pinning are hardened.

---

### Finding F-10
- **ID:** `F-10`
- **Title:** DataTables `/MACResellerClient/AjaxCustomerList` HTTP 500 on bare GET, single-page truncation, and Android `aaData`/partial-snapshot cache-overwrite gap
- **Severity:** **CRITICAL**
- **Component / File / Line:** `cloud-backend/src/panel/ispPanelClient.ts:1767-2378,2497-2695`; `app/src/main/java/com/example/customer/PppoeClientListSyncService.kt:108-124,412-760,828-1450`
- **Root Cause:** (1) ASP.NET MVC DataTables endpoints like `/MACResellerClient/AjaxCustomerList` configured with `{ processing: true, type: "POST", url: "/MACResellerClient/AjaxCustomerList" }` failed extraction when `url` was not the first key in `{ ... }` or path started with `ajaxcustomer*`; sending bare `GET` without `draw`/`start`/`length`/`iDisplayStart`/`iDisplayLength` and `__RequestVerificationToken` caused HTTP 500 (`EMPTY_SNAPSHOT` / `CLIENT_PAGE_FETCH_ERROR`). (2) Multi-offset server-side DataTables paging (`start += pageRowCount` until `recordsTotal`) was missing. (3) Android `PppoeClientListSyncService.kt` lacked `resolveIncompleteEndpointSnapshotReason()`, `aaData`/`aoColumns` array-of-arrays parsing, DataTables POST/CSRF fallback, and offset pagination.
- **Evidence:** Code audit of `ispPanelClient.ts` and `PppoeClientListSyncService.kt` + live `EMPTY_SNAPSHOT` / `52` vs `0` symptoms.
- **Fix Applied:** Added `DataTableAjaxRequestSpec` & `detectDataTableMethodNearIndex()`, `ajaxcustomer*`/`ajaxmonitoring*` read-only path allowlists, `fetchDataTableAjaxPage()` with `POST`/`GET` DataTables params, `X-Requested-With`, `Origin`, `Referer`, `__RequestVerificationToken` + fallback chain (aborting immediately on login redirect), and server-side DataTables offset pagination in both `ispPanelClient.ts` and `PppoeClientListSyncService.kt`, plus `resolveIncompleteEndpointSnapshotReason()` and `aaData`/`aoColumns` array-of-arrays parsing in Android.
- **Verification Result:** **PASS** — `cloudConnect.test.js` #35 (`IspPanelClient extracts AjaxCustomerList POST config...` -> 35/35), `CustomerCloudSyncStatusTest.kt` (5/5), and `CustomerDataTablesAjaxSyncTest.kt` (2/2).
- **Remaining Action:** Push to `main`, deploy `cloud-backend` to Render, and release updated Manager APK via CI.
