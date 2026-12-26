# Release Verification Report

**Apps Audited:**
- `:app` — **Rocket ISP Manager** (`com.rocketisp.manager`, `app/version.properties` = `VERSION_CODE=35`, `VERSION_NAME=1.3.0`)
- `:customerapp` — **Rocket Care** (`com.rocketisp.customer`, `customerapp/version.properties` = `VERSION_CODE=37`, `VERSION_NAME=1.3.0`)

---

## 1. Local APK Build & Signing Audit

| Check | `:app` (Manager) | `:customerapp` (Care) | Status |
|---|---|---|---|
| **Debug APK Assembly** | `app/build/outputs/apk/debug/app-debug.apk` (27 MB) | `customerapp/build/outputs/apk/debug/customerapp-debug.apk` (26 MB) | **BUILT & VERIFIED** |
| **Debug Signing Keystore** | `debug.keystore` present (`androiddebugkey`) | `debug.keystore` present (`androiddebugkey`) | **INTACT** |
| **Release Signing Config (`build.gradle.kts`)** | Reads `KEYSTORE_PATH` (fallback `my-upload-key.jks`), `STORE_PASSWORD`, `KEY_PASSWORD`, alias `upload` | Identical release signing config | **VALID** |
| **Local Upload Keystore (`my-upload-key.jks`)** | Not present on disk (injected only in CI from `RELEASE_KEYSTORE_BASE64`) | Same | **SECURE / CI-ONLY** |
| **Google Services Config** | Valid `app/google-services.json` present | Valid `customerapp/google-services.json` present | **VERIFIED** |

---

## 2. In-App Updater & Release Pipeline Verification

1. **Rocket ISP Manager (`app/.../GitHubReleaseUpdater.kt` + `InAppUpdateManager.kt`):**
   - Multi-page release pagination (`per_page=100`, `Link: rel="next"`), `draft` and `prerelease` filtering, cross-app tag separation (`manager-*` vs `care-*`), SHA-256 + signing certificate pinning verified via `InAppUpdateTest.kt` (**17/17 PASSED**).
2. **Rocket Care (`customerapp/.../GitHubReleaseUpdater.kt` — Fixed in `F-05`):**
   - Upgraded to match Manager's pagination (`MAX_RELEASE_PAGES=5`), `prerelease` skip, cross-app `manager-versionCode` rejection in body parser, HTTP `429` handling, and `loadManifest()` error propagation. Verified via `CustomerInAppUpdateTest.kt` (**12/12 PASSED**).
3. **CI Workflows (`.github/workflows/release-manager.yml`, `release-care.yml`, `release-apps.yml`):**
   - Dynamically enforce monotonic `versionCode = max(base_code, max_published_code + 1)`, verify `apksigner` SHA-256 digest & `aapt2` badging + Firebase resources, emit separate manifests (`manager-release-manifest.json`, `care-release-manifest.json`) + combined `latest-build/release-manifest.json`, and publish to Render Central Update Server when `CLOUD_CONNECT_CI_TOKEN` is set.

---

## 3. Open GitHub PR Disposition (`sln247/ApK`)

| PR | Branch / Topic | Audit Disposition |
|---|---|---|
| `#19` | `audit/empty-snapshot-preservation-regression` | **Integrated cleanly & Close** — ported `resolveIncompleteEndpointSnapshotReason()`, non-empty partial snapshot Android tests, and `empty_snapshot` backend regression test. |
| `#17` | Partial `IndividualMacAddressCheck` filter | **Supersede & Close** — superseded by full read-only allowlists + DataTables `AjaxCustomerList` POST/offset pagination on BOTH backend and Android. |
| `#15` | `feature/cloud-autopilot-browser` | **Hold / Do Not Merge** — uses Chromium `--no-sandbox` and introduces DNS-rebinding TOCTOU risk. |
| `#11` | `fix/manager-snapshot-success-time` | **Close** — `lastSuccessfulSnapshotAtMs` separation already present on `main` & verified in `DashboardSnapshotIntegrityTest.kt`. |
| `#10`, `#9` | Older snapshot/sync patches | **Close** — superseded by `main` + current audit fixes. |
| `#5` | `fix/cloud-sync-status` | **Integrated cleanly & Close** — ported into `PppoeClientListSyncService.kt`, fixed `MainViewModel.kt` `ADMIN_AUTH_REQUIRED` ordering, added `CustomerCloudSyncStatusTest.kt`. |
| `#1` | Stale 31-file WIP | **Reject & Close** — obsolete and conflicting. |

---

## 4. Not Executed / Blocked Release Actions

- Signed `:app:assembleRelease` and `:customerapp:assembleRelease` were **Not Executed** locally because `my-upload-key.jks` (`RELEASE_KEYSTORE_BASE64`) exists exclusively in GitHub Actions Secrets. Push the verified changes to `sln247/ApK` `main` to trigger `release-apps.yml` and `cloud-backend.yml`.
