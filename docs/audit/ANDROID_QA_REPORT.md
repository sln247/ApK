# Android QA & Automated Verification Report

**Modules Verified:**
- `:app` — Rocket ISP Manager (`com.rocketisp.manager`)
- `:customerapp` — Rocket Care (`com.rocketisp.customer`)
**Toolchain:** Gradle 9.3.1, JDK 21.0.13.1, Compile/Target SDK 36, Min SDK 24.

---

## 1. Test Execution Summary (Post-Fix)

Command executed:
```bash
./gradlew :app:testDebugUnitTest :customerapp:testDebugUnitTest :app:assembleDebug :customerapp:assembleDebug --no-daemon
```
Outcome: **BUILD SUCCESSFUL** (`0` failures, `0` errors, `0` skipped).

### `:app` (Rocket ISP Manager) — **119 / 119 PASSED**

| Test Suite | Tests | Failed | Errors | Key Coverage |
|---|---:|---:|---:|---|
| `ActivityLaunchTest` | 2 | 0 | 0 | Launcher activity startup |
| `BrowserAndNoticesTest` | 5 | 0 | 0 | WebView & notices UI |
| `CloudConnectTest` | 16 | 0 | 0 | Cloud Connect client, error mapping, vault/status parsing |
| `CustomerAuthComposeTest` | 2 | 0 | 0 | Google & PPPoE auth Compose UI |
| `CustomerCloudSyncStatusTest` *(EXPANDED)* | 5 | 0 | 0 | `resolveCustomerCloudSyncError`, PR `#19` partial-snapshot rejection, read-only pagination/`AjaxCustomerList` POST extraction |
| `CustomerDataTablesAjaxSyncTest` *(NEW)* | 2 | 0 | 0 | DataTables `aaData`/`aoColumns` fail-closed parsing, GET 500 -> POST CSRF recovery, multi-offset pagination & mid-pagination cache preservation |
| `CustomerPortalLogicTest` | 43 | 0 | 0 | Local bridge, sync service, redirect cookies, monitoring merge |
| `DashboardSnapshotIntegrityTest` | 7 | 0 | 0 | Partial/empty snapshot gating, `lastSuccessfulSnapshotAtMs`, zero hallucination |
| `ExampleRobolectricTest` | 1 | 0 | 0 | Robolectric environment smoke |
| `ExampleUnitTest` | 1 | 0 | 0 | JVM baseline |
| `InAppUpdateTest` | 17 | 0 | 0 | Manager GitHub updater, pagination, manifest validation, APK signature check |
| `MonitoringTelemetryExtractionTest` | 3 | 0 | 0 | Monitoring DOM/JSON extraction & status rules |
| `PppoeClientListTableSelectionTest` | 2 | 0 | 0 | Client table disambiguation |
| `StartupSafetyTest` | 6 | 0 | 0 | Crash/startup safety guards |
| `UrlPolicyTest` | 7 | 0 | 0 | HTTPS & trusted host URL policy |

### `:customerapp` (Rocket Care) — **46 / 46 PASSED**

| Test Suite | Tests | Failed | Errors | Key Coverage |
|---|---:|---:|---:|---|
| `CustomerActivityLaunchTest` | 2 | 0 | 0 | Care main activity launch |
| `CustomerAppLogicTest` | 11 | 0 | 0 | Portal login, billing/monitoring derivations |
| `CustomerCloudRecoveryTest` | 2 | 0 | 0 | Cloud link & recovery flows |
| `CustomerInAppUpdateTest` *(EXPANDED)* | 12 | 0 | 0 | `GitHubReleaseUpdater` pagination (`Link: rel="next"`), `prerelease`/`draft` filter, cross-app `versionCode` guard, manifest error propagation |
| `CustomerLoginComposeTest` | 3 | 0 | 0 | Login Compose UI & update CTA |
| `CustomerNoticeAndBannerTest` | 2 | 0 | 0 | Notice banner rendering |
| `CustomerRedesignAndTelemetryTest` | 9 | 0 | 0 | Monitoring telemetry & UI |
| `CustomerStartupSafetyTest` | 5 | 0 | 0 | Startup Firebase safety |

---

## 2. Debug Build Verification

| Module | Artifact Path | Size | Result |
|---|---|---|---|
| `:app` | `app/build/outputs/apk/debug/app-debug.apk` | 27 MB | **BUILT** |
| `:customerapp` | `customerapp/build/outputs/apk/debug/customerapp-debug.apk` | 26 MB | **BUILT** |

---

## 3. UI & Accessibility Changes Verified

- Fixed `PppoeDashboardComponents.kt:315`: upgraded router remote action `IconButton` container from `.size(30.dp)` to `.size(48.dp)` (retaining inner `18.dp` `Icon`), ensuring Material Design 3 minimum touch target compliance.
- Verified Compose UI tests across `CustomerAuthComposeTest`, `CustomerLoginComposeTest`, `InAppUpdateTest`, and `CustomerInAppUpdateTest` via Robolectric.
- Physical emulator/ADB UI screenshots of live runtime were **Not Executed** (no Android emulator / ADB available in build container).
