# Firebase Integration Report

**Project ID:** `gen-lang-client-0311178457`
**Firestore Database ID:** `ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971`
**Functions Region:** `asia-southeast1` (`node20`)
**Cloud Run / Render Architecture:** Spark-compatible Render Express service (`cloud-backend/dist/serverEntry.js`) + optional Blaze Cloud Functions (`cloud-backend/dist/index.js`).

---

## 1. Configuration & Schema Alignment Audit

| Artifact | Verified Configuration | Status |
|---|---|---|
| `.firebaserc` | Default project = `gen-lang-client-0311178457` | **PASS** |
| `firebase.json` | Named Firestore database `ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971`, rules = `firestore.rules`, emulator port `127.0.0.1:8085` | **PASS** |
| `app/google-services.json` | Package `com.rocketisp.manager` mapped to project `gen-lang-client-0311178457` | **PASS** |
| `customerapp/google-services.json` | Package `com.rocketisp.customer` mapped to project `gen-lang-client-0311178457` | **PASS** |
| `cloud-backend/src/serverEntry.ts` | Defaults to `gen-lang-client-0311178457` and `ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971`; supports JSON/Base64 `FIREBASE_SERVICE_ACCOUNT`, file path `GOOGLE_APPLICATION_CREDENTIALS`, or ADC | **PASS** |
| `firestore.rules` | Named zero-trust rules enforcing `isAdmin()`, `server_vault` complete client deny, strict `isValidSyncedSubscriber()` field bounds, owner-only `fcm_tokens`, signed-in read-only `app_releases` | **PASS** |

---

## 2. Authentication & Cloud Connect Flow Audit

1. **Google Sign-In via Credential Manager (`GetSignInWithGoogleOption`):** Both `:app` and `:customerapp` use Firebase Auth + Credential Manager (`androidx.credentials`, `googleid`); no prohibited anonymous auth (`signInAnonymously()`) exists.
2. **Admin Authorization:** Backed by BOTH verified bootstrap email allowlist + `admins/{uid}` Firestore lookup in `cloud-backend/src/api/server.ts`, `AdminSyncRepository.kt`, and `firestore.rules`. Unverified email claims (`email_verified == false`) cannot elevate (`cloudConnect.test.js` #11).
3. **Cloud Connect Data Isolation:**
   - `server_vault/{adminUid}/panels/{panelId}`: **100% locked against client SDK reads/writes** (`allow read, write: if false`). Managed exclusively via backend Admin SDK with AES-256-GCM encryption (`CLOUD_CONNECT_MASTER_KEY`).
   - `cloud_accounts/{adminUid}/panels/{panelId}/subscribers/{subscriberKey}` + global mirror `subscribers/{subscriberKey}`: Batch-written atomically on complete snapshots only.
   - **Customer Claim Mirror (`subscriber_claims/{claimToken}`):** Preserves linked customer UIDs & custom passwords across admin panel re-syncs (`cloudConnect.test.js` #10).

---

## 3. Schema Bounds Defect & Fix (`F-02`)

- **Finding:** `firestore.rules` (`isValidSyncedSubscriber`, lines 121–160) caps `subZoneBox` at 60 chars, `connectionType` at 30 chars, `macAddress` at 32 chars, `callerIdMac` at 40 chars, `nasInterface` at 60 chars, `connectionDate` at 48 chars, `address` at 180 chars, `pingDetails` at 120 chars, `panelCustomerId` at `^[0-9]{1,20}$`, and `monthlyFeeBdt`/`dueAmountBdt` at `0..1_000_000`.
- **Repairs Applied:**
  - Updated `cloud-backend/src/panel/ispPanelClient.ts` string slicing to exact rule limits (`subZoneBox<=60`, `connectionType<=30`, `macAddress<=32`, `nasInterface<=60`).
  - Added `clampStr()` and `clampBdt()` plus `^[0-9]{1,20}$` filter in `cloud-backend/src/sync/syncEngine.ts`.
  - Fixed `app/src/main/java/com/example/customer/AdminSyncRepository.kt` lines `602–603` (`connectionDate` `.take(48)` and `address` `.take(180)`).

---

## 4. Verification Summary

- **Firestore Security Rules Emulator (`firestore.test.js`):** Executed live on Firebase CLI `15.38.1` (`firebase emulators:exec --only firestore --project demo-no-project`): **17 / 17 tests PASSED**.
- **Backend Firebase Admin Init & Express RBAC Tests:** **34 / 34 tests PASSED**.
- **Not Executed / Blocked:** Live `firebase deploy --only firestore:rules` was not executed because `FIREBASE_SERVICE_ACCOUNT` is absent from this environment.
