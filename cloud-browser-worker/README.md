# Rocket Cloud Autopilot Browser Worker

This package is isolated from the production Cloud Connect API process. It launches real headless Playwright Chromium and creates one Playwright Page per registered panel page. It extracts structured DOM table text only. It contains no screenshot, image capture or OCR code.

## Current status

Phase C foundation only. This is not yet a runnable production worker:
- Browser launch and separate-page primitives are implemented.
- HTTPS origin checks, task bounds, canonical JSON hashing and conservative generic table extraction are implemented.
- Authenticated task lease retrieval, existing panel login/session bootstrap, menu discovery, page registry persistence, page-specific parsers, ingestion API and acknowledgement are not implemented yet.
- Generic table extraction intentionally marks empty or duplicate-key results incomplete. It does not invent identifiers or treat arbitrary row positions/names as identity.
- Do not connect this package to a live ISP panel until the remaining auth, SSRF/DNS/IP checks, task lease and synthetic test work is complete.

## Run locally

`npm install`, `npx playwright install --with-deps chromium`, `npm run typecheck`, `npm run build`.

The package must be built and tested independently. Do not add it to the Render Free service or enable a production workflow yet.

## Phase C progress update (2026-12-24)

- Added `PageMonitor`: keeps one Playwright Page open per registered page in a supplied authenticated BrowserContext, reloads each page on its own bounded timer, and emits DOM-only structured snapshots.
- Added record-level change classification (added, modified, unchanged, missing). Missing is diagnostic only; it is not an instruction to delete or deactivate a subscriber.
- Added same-origin navigation discovery for menu anchors, with conservative filtering of mutation, logout, payment and account-management paths.
- Generic table extraction still marks every result incomplete. Page-specific adapters must prove pagination and completeness before any result can enter CloudSyncEngine.
- BrowserContext authentication/bootstrap, worker lease protocol, persistent registry, Cloud Connect ingestion and actual page-specific adapters remain blocked/pending. No live ISP session is used.
- CI workflow is active in GitHub, but no workflow run/status has been returned for the feature commits yet. Build/test status is therefore unverified.

## Network boundary hardening (2026-12-24)

- Added DNS resolution checks for every intercepted HTTPS request. The worker rejects localhost/local hostnames, private, link-local, loopback, CGNAT, documentation, multicast and other reserved IP ranges.
- All A/AAAA answers are checked and the request is failed closed if DNS fails, returns no address, or includes any non-public answer.
- These checks supplement, and do not replace, the existing exact-origin allowlist.
- Residual limitation: Chromium's connection-time DNS lookup can theoretically differ from the preflight result (DNS rebinding/time-of-check-to-time-of-use). Production enablement still requires network-level egress enforcement or DNS pinning/proxy controls, plus review of redirects and browser subresources.
- Added address-policy unit tests and expanded the worker test command to include all compiled test files.

## Signed task lease verification (2026-12-24)

- Added HMAC-SHA256 verification for short-lived Cloud Connect worker leases.
- Claims bind task ID, panel ID, account ID, authorized origin, issue/expiry timestamps and nonce.
- Rejects weak signing secrets, malformed claims, altered signatures, expired leases, future-issued leases and leases longer than five minutes.
- Signature comparison uses constant-time comparison.
- IMPORTANT: this is worker-side verification only. Cloud Connect lease issuance, durable single-use nonce/replay prevention, authenticated task polling and result acknowledgement are not implemented yet. Do not enable the worker in production until those server-side controls exist.

## Worker runtime orchestration (2026-12-24)

- Added `src/workerRuntime.ts` with an explicit, abortable polling loop and a single-task processor.
- Runtime claims one task at a time, verifies the full signed lease, invokes an injected browser executor, validates registered-page membership and incomplete-only result shape, posts the result, and acknowledges sanitized failure codes.
- Runtime does not start on module import and has no default browser executor. Session acquisition and browser execution must be explicitly supplied by a future, reviewed integration.
- Added synthetic tests for successful claim/execute/submit, execution failure acknowledgement, rejected result acknowledgement, loop cancellation and poll interval bounds.
- This closes the orchestration code gap only. It does not provide browser authentication/session bootstrap, a production identity provider, page-specific completeness or an authoritative CloudSyncEngine handoff.
- Added `runCloudWorker()` to connect the explicit polling loop to the HTTPS `CloudBackendClient`.
- The runtime remains opt-in: it is not started by package import, CI, or the production Cloud Backend. The caller must provide the worker signing secret, cancellation signal and an explicitly reviewed browser executor.
- No built-in executor currently performs ISP login. An executor that cannot establish an authorized authenticated session must fail closed rather than attempt credential guessing or submit empty data as complete.