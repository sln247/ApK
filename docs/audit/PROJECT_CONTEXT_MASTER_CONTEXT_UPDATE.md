# Project Context Update — `sln247/rocket-isp-project-context` (`MASTER_CONTEXT.md` Delta)

> **Delivery Note:** Direct read/push to `sln247/rocket-isp-project-context` returned `HTTP 404` (private repository without token). Apply or append this verified update block to `MASTER_CONTEXT.md`.

---

## Verified Ecosystem Status Snapshot (2026-12-24)

### 1. Repositories & Modules
- **Application Monorepo:** `https://github.com/sln247/ApK.git`
  - `:app` — Rocket ISP Manager (`com.rocketisp.manager`, `app/version.properties`: Build `35` / `1.3.0`; latest live GitHub Release observed: `manager-v1.3.23` Build `58`).
  - `:customerapp` — Rocket Care (`com.rocketisp.customer`, `customerapp/version.properties`: Build `37` / `1.3.0`).
  - `cloud-backend` — Node 20 TypeScript Express / Firebase Functions v2 (`asia-southeast1`), Firestore named DB `ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971` in project `gen-lang-client-0311178457`.

### 2. Root Causes Repaired in Current Audit
1. **Blocked Action Endpoints in Crawler (`F-01`):** Added `BLOCKED_PANEL_ACTION_RE` / `BLOCKED_PANEL_ACTION_REGEX` + strict `isSafeReadOnlyClientPath()` / `isSafeReadOnlyMonitoringPath()` across BOTH pagination and DataTables AJAX extractors in `cloud-backend/src/panel/ispPanelClient.ts` and `app/.../PppoeClientListSyncService.kt`. Stops HTTP 500 `CLIENT_PAGE_FETCH_ERROR` caused by hitting `/MACResellerClient/IndividualMacAddressCheck/{id}` or `/MonthlyBillGenerationAsync`.
2. **Sub-Page DataTables AJAX Fallback (`F-03`):** Added `extractClientDataTableAjaxUrls` fallback on paginated HTML sub-pages in `ispPanelClient.ts` when inline `<tbody>` is empty.
3. **Strict `firestore.rules` Schema Clamping (`F-02`):** Aligned `subZoneBox<=60`, `connectionType<=30`, `macAddress<=32`, `callerIdMac<=40`, `nasInterface<=60`, `connectionDate<=48`, `address<=180`, `panelCustomerId` digits-only, and `0..1_000_000` BDT bounds in `ispPanelClient.ts`, `syncEngine.ts`, and `AdminSyncRepository.kt:602-603`.
4. **Customer Cloud-Sync Error Propagation (`F-04`):** Integrated PR `#5` cleanly with corrected `MainViewModel.kt` ordering (`needsAdminGoogleAuth` checked before `!syncResult.success`), allowing local monitoring enrichment on `syncedCount > 0` while flagging missing cloud sync via `resolveCustomerCloudSyncError()`.
5. **Rocket Care Updater Parity (`F-05`):** Upgraded `customerapp/.../GitHubReleaseUpdater.kt` with `per_page=100` + `Link: rel="next"` pagination (max 5 pages), `prerelease` skipping, cross-app `versionCode` guard, `429` handling, and manifest error propagation.
6. **UI Accessibility (`F-06`):** Fixed `PppoeDashboardComponents.kt:315` router remote `IconButton` touch target from `30.dp` to `48.dp`.

### 3. Latest Observed Verification Results (Local)
- `cloud-backend` (`npm run typecheck && npm run build && npm test`): **34 / 34 PASSED**
- Firestore Security Rules Emulator (`firestore.test.js`): **17 / 17 PASSED**
- Android `:app` (`./gradlew :app:testDebugUnitTest`): **114 / 114 PASSED** (`app-debug.apk` built: 27 MB)
- Android `:customerapp` (`./gradlew :customerapp:testDebugUnitTest`): **46 / 46 PASSED** (`customerapp-debug.apk` built: 26 MB)
- **Live Render Backend (`/health`):** HTTP `200 OK` (`vaultConfigured: true`), while `/v1/updates/*` remains stale (`34`/`1.2.6` Manager, `36`/`1.2.7` Care) until CI publish token syncs & new CI run executes.

### 4. Pending Operational Actions
1. Push updated `sln247/ApK` source files to `main` (local workspace lacks `.git` / `GITHUB_TOKEN`).
2. Verify `CLOUD_CONNECT_CI_TOKEN` secret matches between GitHub Actions and Render env vars so Central Update Server stays synchronized on releases.
3. Let Render & `cloud-backend.yml` deploy updated `cloud-backend` + `firestore.rules`, then trigger a live authenticated Admin Cloud Sync (`Cloud Sync Now`) to replace any prior stale `EMPTY_SNAPSHOT • Pages 4/4` state.
4. Trigger `release-apps.yml` on GitHub Actions to publish newly signed `Rocket-ISP-Manager.apk` and `Rocket-Care.apk`.
5. Close superseded PRs `#17`, `#11`, `#10`, `#9`, `#5`, `#1`; keep PR `#15` blocked pending Chromium sandbox/SSRF fixes.
