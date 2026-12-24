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
2. The API's Firebase ID-token authentication is appropriate for Android clients, but a GitHub Actions worker must not impersonate an Android user. A separate short-lived workload identity is required.
3. The worker must never receive or write Firestore Admin credentials. It must not access `server_vault` directly.
4. Browser sessions cannot survive an ephemeral runner shutdown. More importantly, an external runner must not receive panel credentials, CSRF values, cookies, browser storage or an authenticated browser profile.
5. Public repository status and GitHub-hosted runner eligibility/usage must be checked against repository settings before relying on standard runner usage. No paid runner, paid API, or paid hosting is authorized.
6. Worker code remains isolated so Playwright is not imported by the production API process.
7. SSRF protection must reuse `assertSafePanelUrl` and additionally enforce exact authorized origin on every navigation/redirect/request. Block private, loopback, link-local, metadata and unapproved destinations. Application checks alone do not eliminate DNS rebinding/TOCTOU.
8. No screenshots, image capture, OCR, page screenshot APIs, or customer write actions are allowed.

### Security correction: session bootstrap

The earlier proposal in this document to return short-lived panel credential material in a GitHub-hosted worker lease is SUPERSEDED and PROHIBITED. OIDC authenticates the runner; it does not justify disclosing ISP credentials or session material to it.

The controlling decision is `CLOUD_AUTOPILOT_SESSION_SECURITY_DECISION.md`. The approved direction is a trusted server-side browser runtime within the Cloud Connect security perimeter. That runtime reads the encrypted vault record and decrypts credentials locally in its own memory, launches Playwright and authenticates locally. Credentials, CSRF values, cookies, browser storage and authenticated contexts must never be serialized into worker leases, Firestore task/result documents, HTTP responses to GitHub Actions, logs, CI artifacts or caches.

GitHub Actions OIDC may be retained only for non-secret orchestration/test operations. An external worker may receive opaque task metadata and sanitized diagnostics, never an authenticated browser session. A candidate isolated Google Cloud Run runtime requires read-only project/IAM/API/billing inspection and explicit approval before provisioning or deployment. No paid resource is authorized by this design note.

### Safe execution and data ownership

- Cloud Connect remains the controller and sole owner of panel credentials, session creation, subscriber reconciliation and Firestore writes.
- The browser runtime must be isolated per account/panel/task, time-bounded, and close browser/context on success, failure, cancellation or lease expiry.
- The browser runtime returns only schema-validated, redacted diagnostics. Results remain incomplete/non-authoritative until all required pages and expected totals reconcile.
- Only Cloud Connect may hand a verified complete snapshot to the existing CloudSyncEngine reconciliation path.
- Tasks are atomically claimed, bounded by expiry/retries and idempotency. Cross-account/panel scope must be independently enforced.
- Browser mode remains behind a feature flag and OFF by default. Legacy HTTP sync remains the only production path until synthetic tests pass and an explicit controlled cutover is approved.

### Initial task/result contract (version 1)

Task:
- protocolVersion: 1
- taskId: opaque random identifier
- idempotencyKey: unique per panel + task
- ownerUid: server-derived; never accepted from worker body as authority
- panelId: server-verified active panel
- authorizedOrigin: normalized HTTPS origin from the server-side panel config
- issuedAtMs, expiresAtMs
- requestedPageIds: optional allowlist; otherwise runtime uses saved page registry
- pageIntervalMs: bounded per-page interval, defaulting to existing CLOUD_SYNC_INTERVAL_MS
- lease: opaque single-use short-lived authorization only; no credential/session material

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

1. Keep the external worker unable to access the panel vault or authenticated browser state.
2. Inspect Google Cloud project, APIs, IAM, secret/KMS boundaries and billing without making changes.
3. Implement a least-privilege server-side browser runtime/session broker only after architecture and cost approval.
4. Run tests using synthetic panel pages only.
5. Verify duplicate, partial, empty, expired-session, restart, teardown and cross-account isolation behavior.
6. Keep browser results diagnostic-only until CloudSyncEngine compatibility and complete-snapshot proof are demonstrated.
7. Enable for one controlled test panel only after explicit approval; rollback by disabling the feature flag and stopping task issuance. Existing subscriber records remain untouched.

### Free-tier decision

Render Free is unsuitable for persistent Chromium sessions because instances sleep and local state is ephemeral. A GitHub-hosted ephemeral runner may run non-secret tests/orchestration, but it is NOT an approved ISP browser session host because the panel session must remain inside the Cloud Connect trust boundary. No paid plan or cloud resource may be enabled without explicit user approval and a verified cost ceiling.

### Phase B exit criteria

- [x] Latest remote main commit inspected and branch created from it.
- [x] Existing API, vault, sync engine, scheduler entry points, package and Firestore rules inspected.
- [x] Worker/task contract and rollback recorded.
- [x] OIDC lease verification implemented and tested.
- [x] Synthetic browser worker foundation, DOM extraction and page registry implemented and tested.
- [ ] Trusted server-side browser session broker/runtime implemented and tested.
- [ ] Egress enforcement/DNS rebinding protection implemented and tested.
- [ ] Cloud Connect complete-snapshot ingestion/reconciliation contract implemented and tested.
- [x] No production deployment or live ISP login performed.
