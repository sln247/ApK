# Security Audit Report

**Scope:** Secret hygiene, SSRF defenses, cryptography, authentication & RBAC, Firestore Zero-Trust Rules, APK verification, and Play/OS safety across `sln247/ApK`.

---

## 1. Security Controls Verified

| Domain | Control Verified | Evidence | Status |
|---|---|---|---|
| **AES-256-GCM Credential Vault** | Panel credentials encrypted with `v1` AES-256-GCM using `CLOUD_CONNECT_MASTER_KEY`; tamper detection throws; plaintext never leaves `server_vault` | `cloudConnect.test.js` #1, #10; `vault.ts` | **PASS** |
| **Vault Zero-Trust Isolation** | `firestore.rules` explicitly denies ALL client SDK reads/writes on `server_vault` (`allow read, write: if false`) | `firestore.test.js` #17 | **PASS** |
| **SSRF & Redirect Guard** | `assertSafePanelUrl` & `UrlPolicy` reject `http://`, loopback (`127.0.0.1`), `localhost`, cloud metadata (`169.254.169.254`), RFC1918 (`10.0.0.0/8`, `192.168.0.0/16`), embedded credentials, and off-origin redirects | `cloudConnect.test.js` #2; `UrlPolicyTest.kt` (7/7) | **PASS** |
| **Panel Action Endpoint Blocklist** (`F-01`) | Crawlers refuse GET/AJAX requests to `IndividualMacAddressCheck`, `MonthlyBill*`, `Details`, `Edit`, `Delete`, `Reset`, `Suspend`, `Kick`, `Disconnect`, `Login`, `Logoff` on both Backend & Android | `cloudConnect.test.js` #27, #33; `CustomerCloudSyncStatusTest.kt` | **PASS** |
| **Admin RBAC & Spoof Protection** | Unverified admin emails (`email_verified == false`) cannot elevate; customer tokens blocked (`403`) on panel/backup/update-history/rollback endpoints | `cloudConnect.test.js` #9, #11; `firestore.test.js` | **PASS** |
| **PII & Secret Redaction** | `/v1/cloud/status` and `/v1/cloud/sync-logs` strip credentials & customer PII (`customerName`, `phoneNumber`, passwords) from diagnostic responses | `cloudConnect.test.js` #9, #32 | **PASS** |
| **Schema Injection / Bound Enforcement** (`F-02`) | Backend (`syncEngine.ts`), Android (`AdminSyncRepository.kt`), and `firestore.rules` enforce strict length, charset, and numeric bounds | `cloudConnect.test.js` #34; `firestore.test.js` | **PASS** |
| **OTA APK Integrity** | `InAppUpdateManager` checks HTTPS-only GitHub/Render URLs, expected `packageName`, `sha256` file digest, and 64-hex `signingCertSha256` pinning before installer launch | `InAppUpdateTest.kt`; `CustomerInAppUpdateTest.kt` #6 | **PASS** |

---

## 2. Advisories & Open PR Risk Disposition

1. **PR `#15` (`feature/cloud-autopilot-browser`) — Keep Blocked:** Launches headless Chromium with `--no-sandbox` and increases memory/SSRF attack surface (DNS-rebinding TOCTOU) without fixing core schema/action-endpoint safety. Keep unmerged unless sandboxed and network-pinned.
2. **Release Secret Management:** `.env`, `my-upload-key.jks`, `CLOUD_CONNECT_MASTER_KEY`, `CLOUD_CONNECT_CI_TOKEN`, and `FIREBASE_SERVICE_ACCOUNT` are excluded from the repository and injected cleanly via GitHub Actions Secrets / Render Environment Variables / AI Studio Secrets. No hardcoded credentials or signing secrets exist in tracked files.
3. **Diagnostic Warnings Observed (Non-Security):** Kotlin compiler reported minor redundant `!!` and unused-expression warnings in `GitHubReleaseUpdater.kt` (`194`, `308`), `AdminSyncRepository.kt` (`1671, 1705, 1775, 1801`), and deprecated `Icons.Rounded.ScreenShare` (`PppoeDashboardComponents.kt:557`). Zero lint blockers affect security.
