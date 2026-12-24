# Deployment Verification Report

**Target Environments:**
- **Cloud Backend (Render Web Service):** `https://rocket-isp-cloud-backend.onrender.com`
- **Firebase Project:** `gen-lang-client-0311178457` (Database: `ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971`)
- **CI/CD Pipelines:** `.github/workflows/cloud-backend.yml`, `release-manager.yml`, `release-care.yml`, `release-apps.yml`

---

## 1. Live Read-Only Infrastructure Checks

| Endpoint | HTTP Status | Observed Response Summary | Disposition |
|---|---|---|---|
| `GET /health` | **200 OK** | `ok: true`, `service: "rocket-cloud-connect"`, `region: "asia-southeast1"`, `databaseId: "ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971"`, `vaultConfigured: true` | **LIVE & HEALTHY** |
| `GET /v1/updates/rocket_isp_manager` | **200 OK** | Reports `versionCode: 34, versionName: "1.2.6"` | **STALE (`F-07`)** — lags GitHub `manager-v1.3.23` (`58`) |
| `GET /v1/updates/rocket_care` | **200 OK** | Reports `versionCode: 36, versionName: "1.2.7"` | **STALE (`F-07`)** — lags repo `37`/`1.3.0` |

---

## 2. CI/CD & Configuration Validation

- **Render vs Firebase Plan Alignment (`cloud-backend.yml`):** Supports Spark Plan + Render mode (`deploy_target: firestore:rules`) as well as Blaze `functions` target. Validates `firebase.json`, `.firebaserc`, `cloud-backend/dist/index.js`, `cloud-backend/dist/serverEntry.js`, `npm ci`, `npm run typecheck`, `npm run build`, `npm test`, and Java 21 Firestore Emulator rules tests before deployment.
- **Local Artifact Build Check:**
  - `npm --prefix cloud-backend run typecheck`: **PASSED**
  - `npm --prefix cloud-backend run build`: **PASSED** (`dist/` compiled cleanly)
  - `npm --prefix cloud-backend test`: **PASSED (34/34)**
  - `firestore.test.js` on Firebase Emulator: **PASSED (17/17)**

---

## 3. Not Executed / Blocked Deployment Actions

1. **Render Service Redeploy:** Blocked — no Render deploy hook or API key available, and workspace has no `.git` remote to push commits to `main`.
2. **Firebase Rules Push (`firebase deploy --only firestore:rules`):** Blocked — `FIREBASE_SERVICE_ACCOUNT` secret not present locally.
3. **Central Update Server Metadata Sync (`POST /v1/updates/*/publish`):** Requires matching `CLOUD_CONNECT_CI_TOKEN` secret configured in both GitHub Actions Secrets and Render environment variables.
4. **Post-Deploy Live Panel Sync Smoke Test:** Blocked — no live reseller credentials in environment.
