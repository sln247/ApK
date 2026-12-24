# Cloud Autopilot Browser Integration
## Phase B: Worker Architecture and Communication Contract

Status: DESIGN RECORDED; no production runtime changes in this phase.
Base commit: 7b812277f2f243322828879d62601a82c1cf6371
Branch: feature/cloud-autopilot-browser

### Verified current implementation

- `cloud-backend/src/panel/ispPanelClient.ts` contains the existing HTTP/cookie/CSRF authentication flow, Client List parsing, pagination/AJAX fallback, and monitoring extraction. It is not a Playwright browser.
- `cloud-backend/src/sync/syncEngine.ts` owns encrypted credential storage/retrieval, scheduled panel selection, retry, snapshot validation, reconciliation, backups and Firestore writes.
- `cloud-backend/src/api/server.ts` creates the Cloud Connect Express API, verifies Firebase ID tokens, and has admin authorization. Existing APIs include `/health`, `/v1/cloud/status`, `/v1/cloud/sync-logs`, and panel connect/test/sync controls.
- `cloud-backend/src/serverEntry.ts` starts an in-process scheduled loop using `CLOUD_SYNC_INTERVAL_MS` (default 180000 ms).
- `cloud-backend/src/functions.ts` exports a separate Firebase scheduled function every 5 minutes.
- `cloud-backend/package.json` targets Node >=20 and has no Playwright dependency.
- Firestore rules globally deny by default and explicitly deny client SDK access to `server_vault`. The encrypted vault is server-side only.
- Existing panel metadata is under `cloud_accounts/{uid}/panels/{panelId}`; encrypted credentials are under `server_vault/{uid}/panels/{panelId}`.
- Existing subscriber records and reconciliation must remain owned by CloudSyncEngine. No second subscriber collection is proposed.

### Important integration findings / risks

1. There are two existing scheduler entry points (serverEntry 180s and Firebase scheduled function 5m). Deployment configuration must determine which is active. Do not add a competing scheduler or enable browser and legacy HTTP collection simultaneously for the same panel.
2. The API's Firebase ID-token authentication is appropriate for Android clients, but a GitHub Actions worker must not impersonate an Android user. A separate short-lived worker identity/lease is required.
3. The worker must never receive or write Firestore Admin credentials. It must not access `server_vault` directly.
4. Browser sessions cannot survive a GitHub-hosted runner shutdown. Persist only a safe page registry and resumable job metadata; after each new run, launch Chromium, authenticate via a Cloud Connect-issued short-lived lease, and reopen registered pages. This is restart recovery, not continuous persistent tabs.
5. Public repository status and GitHub-hosted runner eligibility/usage must be checked against repository settings before relying on unlimited standard runner usage. No paid runner, paid API, or paid hosting is authorized.
6. Current package scripts compile `src/**/*.ts`; worker code should be isolated under its own directory and test configuration so Playwright is not imported by the production API process.
7. SSRF protection must reuse `assertSafePanelUrl` and additionally enforce exact authorized origin on every navigation/redirect/request. Block private, loopback, link-local, metadata and unapproved destinations.
8. No screenshots, image capture, OCR, page screenshot APIs, or customer write actions are allowed.

### Proposed execution model

- Cloud Connect remains the controller and source of truth.
- A Firebase-authenticated admin authorization and existing active panel metadata determine eligibility.
- Cloud Connect creates a single-use, expiring worker lease scoped to one uid + panelId + taskId + authorized origin. Lease redemption is authenticated using GitHub Actions OIDC (repository, owner, workflow/ref, audience and issuer claims validated server-side); no long-lived shared worker secret is embedded in the repository.
- Lease redemption returns only the minimum task data and short-lived panel credential material required for that one job. Credential material is never logged, persisted in workflow artifacts/cache, or returned to Android.
- Worker runs Playwright Chromium in an ephemeral runner. It creates one Page per registered read-only panel page, discovers navigation links only within the authorized origin, applies per-page intervals during the job, waits for DOM readiness and relevant content, and extracts structured DOM data only.
- Each page extraction produces pageId, canonical URL, collectedAt, status, schemaVersion, record keys, canonical hash, completeness diagnostics and structured records. It rejects login pages, redirects, incomplete/empty/malformed results and duplicate stable IDs.
- Worker posts the structured result to an authenticated Cloud Connect ingestion endpoint using the same single-use task lease. Cloud Connect validates ownership, task state, origin, schema, limits, idempotency and snapshot completeness.
- Only Cloud Connect calls the existing CloudSyncEngine reconciliation path. The browser worker cannot write Firestore.
- Tasks are claimed atomically, have bounded retries with exponential backoff, lease expiry, heartbeat/timeout, idempotency key and terminal acknowledgement. Duplicate task claims are rejected.
- Browser mode remains behind a feature flag and OFF by default. Legacy HTTP sync remains the only production path until synthetic tests pass and an explicit controlled cutover is approved.

### Initial task/result contract (version 1)

Task:
- protocolVersion: 1
- taskId: opaque random identifier
- idempotencyKey: unique per panel + task
- ownerUid: server-derived; never accepted from worker body as authority
- panelId: server-verified active panel
- authorizedOrigin: normalized HTTPS origin from the encrypted panel config
- issuedAtMs, expiresAtMs
- requestedPageIds: optional allowlist; otherwise worker uses saved page registry
- pageIntervalMs: bounded per-page interval, defaulting to existing CLOUD_SYNC_INTERVAL_MS
- lease: opaque single-use short-lived token; secret values excluded from logs

Result:
- protocolVersion: 1
- taskId, panelId, pageId
- canonicalUrl, pageTitle, collectedAtMs
- pageStatus: SUCCESS | AUTH_REQUIRED | INCOMPLETE | FAILED
- schemaVersion, canonicalHash
- completeness: complete boolean, expectedCount, extractedCount, diagnostics
- records: structured records with stable recordKey; no screenshots or binary payloads
- errorCode: sanitized enum only; no HTML dumps, cookies, tokens, passwords or customer secrets

### Safe rollout / rollback

1. Add worker-only code and synthetic fixtures without changing legacy sync.
2. Add lease/task API behind `CLOUD_AUTOPILOT_ENABLED=false`.
3. Run tests using synthetic panel pages only.
4. Verify duplicate, partial, empty, expired-session, restart and cross-account isolation behavior.
5. Keep browser results in a staging/task namespace until CloudSyncEngine compatibility is demonstrated.
6. Enable for one controlled test panel only after explicit approval; immediately roll back by disabling the flag and stopping task issuance. Existing subscriber records remain untouched.

### Free-tier decision

Render Free is unsuitable for persistent Chromium sessions because instances sleep and local state is ephemeral. A GitHub-hosted ephemeral runner is the proposed free execution option for this public repository, subject to repository Actions settings and current GitHub usage policy. It provides a real cloud browser during each workflow run, but not a continuously running browser or permanently live tabs. The browser context and tabs must be recreated on each run. No paid plan is to be enabled.

### Phase B exit criteria

- [x] Latest remote main commit inspected and branch created from it.
- [x] Existing API, vault, sync engine, scheduler entry points, package and Firestore rules inspected.
- [x] Worker/task contract and rollback recorded.
- [ ] OIDC lease verification implemented and tested.
- [ ] Synthetic browser worker implemented and tested.
- [ ] DOM extraction and page registry implemented and tested.
- [ ] Cloud Connect ingestion/reconciliation contract implemented and tested.
- [ ] No production deployment or live ISP login performed.
