# Rocket ISP Ecosystem — Master Forensic Audit Report

**Audit Date:** 2026-12-24
**Target Ecosystem:** `sln247/ApK` (`:app` `com.rocketisp.manager`, `:customerapp` `com.rocketisp.customer`, `cloud-backend` Express / Cloud Functions v2 in `asia-southeast1`)
**Post-Fix Verification Totals:** **217 / 217 automated tests PASSED** (`cloud-backend` 35/35, `firestore.test.js` emulator 17/17, `:app` unit/Robolectric 119/119, `:customerapp` unit/Robolectric 46/46) + both debug APKs assembled (`app-debug.apk`, `customerapp-debug.apk`).

---

## 1. Executive Summary

A full-stack forensic audit across `cloud-backend`, Firestore Rules, `:app` (Rocket ISP Manager), `:customerapp` (Rocket Care), and release workflows identified **10 actionable findings** spanning DataTables `AjaxCustomerList` HTTP 500 & server-side offset pagination, PR `#19` partial-snapshot preservation, panel URL extraction, DataTables/AJAX parsing, Firestore schema field bounds, Android cloud-sync error masking, Rocket Care GitHub updater parity, M3 touch-target accessibility, and stale remote deployments/metadata. All code defects have been fixed and verified locally; remote operational actions (Render backend deploy, Firestore rules deploy, signed APK release via GitHub Actions, and private context repo push) remain **Not Executed / Blocked** due to environment credential boundaries.

---

## 2. Complete Finding Register Summary (All 9 Fields)

| ID | Title | Severity | Component / File / Line |
|---|---|---|---|
| `F-01` | Action/mutating panel endpoints accepted by AJAX & pagination extractors | **CRITICAL** | `cloud-backend/src/panel/ispPanelClient.ts:2194-2379`, `app/.../PppoeClientListSyncService.kt:724-766,1572-1601,1649-1699` |
| `F-02` | Oversized subscriber fields violated `firestore.rules` length/regex/range caps | **HIGH** | `cloud-backend/src/panel/ispPanelClient.ts`, `cloud-backend/src/sync/syncEngine.ts`, `app/.../AdminSyncRepository.kt:602-603` |
| `F-03` | Paginated client HTML pages skipped DataTables AJAX fallback when `tbody` empty | **HIGH** | `cloud-backend/src/panel/ispPanelClient.ts:1895-1908` |
| `F-04` | Customer cloud-sync errors masked as `success = true` & hid `ADMIN_AUTH_REQUIRED` | **HIGH** | `app/.../PppoeClientListSyncService.kt:201-208,350-415,728-740`, `app/.../MainViewModel.kt` |
| `F-05` | Rocket Care `GitHubReleaseUpdater` lacked pagination, `prerelease` filter, cross-app guard, manifest error propagation | **HIGH** | `customerapp/.../updater/GitHubReleaseUpdater.kt:26-350,587-611,651-692` |
| `F-06` | Router remote action `IconButton` `.size(30.dp)` violated 48.dp M3 touch target | **LOW** | `app/.../admin/ui/PppoeDashboardComponents.kt:315` |
| `F-07` | Live Render `/v1/updates/*` metadata stale vs latest GitHub releases | **MEDIUM** | Live Render service `https://rocket-isp-cloud-backend.onrender.com/v1/updates/*`, CI workflows |
| `F-08` | `app/version.properties` (`35`/`1.3.0`) & `customerapp/version.properties` (`37`/`1.3.0`) lag published `manager-v1.3.31` & `care-v1.3.20` | **INFO** | `app/version.properties`, `customerapp/version.properties`, `.github/workflows/release-manager.yml` |
| `F-09` | Open GitHub PR `#19` & stale PRs (`#17`, `#15`, `#11`, `#10`, `#9`, `#5`, `#1`) status vs `main` (`0cbf012b`) | **INFO** | GitHub PR audit on `sln247/ApK`, ported PR `#19` locally |
| `F-10` | DataTables `/MACResellerClient/AjaxCustomerList` POST/CSRF/offset pagination HTTP 500 & Android `aaData`/partial-snapshot cache-overwrite gap | **CRITICAL** | `cloud-backend/src/panel/ispPanelClient.ts`, `app/.../PppoeClientListSyncService.kt` |

Detailed 9-field records for every finding are documented in `ROOT_CAUSE_REGISTER.md`.

---

## 3. 20-Scenario Regression Test Matrix

| # | Scenario | Status | Verification Evidence |
|---|---|---|---|
| 1 | Block `IndividualMacAddressCheck` & mutating actions in DataTables AJAX extractor | **PASS** | `cloudConnect.test.js` #33; `CustomerCloudSyncStatusTest.kt` |
| 2 | Block `IndividualMacAddressCheck`, `Details`, `Edit`, `Delete`, `MonthlyBill*`, `Fixer`, `Login/Logoff` in pagination extractor | **PASS** | `cloudConnect.test.js` #27, #33; `CustomerCloudSyncStatusTest.kt` |
| 3 | Safe read-only client AJAX (`AjaxCustomerList`, `GetLegacyClients`, `LoadClients`) recovers from bare GET HTTP 500 via POST/CSRF/DT params | **PASS** | `cloudConnect.test.js` #28, #31, #33, #35; `CustomerDataTablesAjaxSyncTest.kt` |
| 4 | Multi-page HTML + DataTables JSON `aaData`/`iTotalRecords` & paginated `start`/`length` 52-subscriber crawl yields 52 unique subscribers | **PASS** | `cloudConnect.test.js` #30, #33, #35; `CustomerPortalLogicTest.kt`; `CustomerDataTablesAjaxSyncTest.kt` |
| 5 | Duplicate rows across pages deduplicated cleanly while enriching missing fields | **PASS** | `cloudConnect.test.js` #26, #27, #28, #33 |
| 6 | Unknown HTML/JSON table schema fails closed (`headerFound=false`, `SCHEMA_HEADER_MISMATCH`) | **PASS** | `cloudConnect.test.js` #4, #27, #30, #32; `CustomerDataTablesAjaxSyncTest.kt` |
| 7 | Monitoring `Active` never misclassified as `Online`; only `Online`/`Connected` and `Offline`/`Disconnected` | **PASS** | `cloudConnect.test.js` #19, #20, #30, #33, #35; `MonitoringTelemetryExtractionTest.kt` |
| 8 | Monitoring pagination & same-origin `X-Requested-With` + `Referer` headers | **PASS** | `cloudConnect.test.js` #21, #22, #31, #35; `CustomerCloudSyncStatusTest.kt` |
| 9 | Empty or incomplete non-empty snapshot preserves previous `lastSyncBatchId`, `lastSuccessfulSnapshotAtMs`, and counts | **PASS** | `cloudConnect.test.js` #24, #26, #29, #32; `DashboardSnapshotIntegrityTest.kt`; `CustomerCloudSyncStatusTest.kt`; `CustomerDataTablesAjaxSyncTest.kt` |
| 10 | Global mirror batch mismatch (`MIRROR_COUNT_MISMATCH`) blocks advancing `lastSyncBatchId` | **PASS** | `cloudConnect.test.js` #29, #32 |
| 11 | `syncPanelOnce` and Android repos clamp all strings & BDT integers to `firestore.rules` bounds | **PASS** | `cloudConnect.test.js` #34; `firestore.test.js` #1–#17 |
| 12 | Firestore Rules enforce zero-trust (`server_vault` lockout, admin RBAC, customer isolation, anti-tamper) | **PASS** | `firestore.test.js` (17/17 emulator tests) |
| 13 | Decoupled panel connect preserves active panel/vault on transient fail & flags `AUTH_REQUIRED` on expired creds | **PASS** | `cloudConnect.test.js` #7, #13, #16 |
| 14 | Express endpoints enforce `401`/`403`, rate limiting, and zero PII/secret leakage in `/v1/cloud/status` & `sync-logs` | **PASS** | `cloudConnect.test.js` #6, #9, #11, #32 |
| 15 | Customer cloud sync surfaces failure & `ADMIN_AUTH_REQUIRED` cleanly (`MainViewModel` + `PppoeClientListSyncService`) | **PASS** | `CustomerCloudSyncStatusTest.kt`; `CustomerPortalLogicTest.kt` (4 updated cases) |
| 16 | Manager `GitHubReleaseUpdater` & `InAppUpdateManager` version selection and APK SHA-256/cert verification | **PASS** | `InAppUpdateTest.kt` (17/17) |
| 17 | Rocket Care `GitHubReleaseUpdater` pagination (`Link: rel="next"`), `prerelease`/`draft` skip, cross-app guard, error propagation | **PASS** | `CustomerInAppUpdateTest.kt` (12/12) |
| 18 | Panel URL SSRF guard blocks HTTP, loopback, RFC1918 private LAN, metadata IP | **PASS** | `cloudConnect.test.js` #2; `UrlPolicyTest.kt` (7/7) |
| 19 | AES-256-GCM credential vault tamper detection and missing-key fail-closed behavior | **PASS** | `cloudConnect.test.js` #1, #10 |
| 20 | Independent release channels (`rocket_isp_manager` vs `rocket_care`), rollback, and disable controls | **PASS** | `cloudConnect.test.js` #8, #9, #18 |

---

## 4. Not Executed / Blocked Actions

The following live/remote operations could **not** be executed from this sandbox environment:
1. **Remote Render Deployment:** No Render API key / deploy hook available; code changes to `cloud-backend` are verified locally (`35/35`), not pushed or deployed to `https://rocket-isp-cloud-backend.onrender.com`.
2. **Firebase Rules Deploy:** No `FIREBASE_SERVICE_ACCOUNT` credential available locally; `firestore.rules` verified via local Firestore Emulator (`17/17`).
3. **Git Commit / PR Management / Signed APK CI Release:** No `.git` directory (`NO_GIT_DIR`), no `GITHUB_TOKEN`, and no local `my-upload-key.jks` upload keystore. Signed release APKs must be built via `.github/workflows/release-apps.yml` after pushing.
4. **Live ISP Panel Scraping & Credential Verification:** No live reseller credentials or authorized panel test account provided; verified via adversarial HTML/DataTables/mock HTTP test suites.
5. **Private Context Repository Push (`sln247/rocket-isp-project-context`):** Returned `HTTP 404` without token; local updated context deliverable is written to `docs/audit/PROJECT_CONTEXT_MASTER_CONTEXT_UPDATE.md`.
