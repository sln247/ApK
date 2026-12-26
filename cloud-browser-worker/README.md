# Rocket Cloud Autopilot Browser Worker

Isolated Node 20+ Playwright worker package for the Rocket Cloud Connect Autopilot task protocol. It is separate from the production Cloud Connect API process. Browser work uses DOM text/structured extraction only; there is no screenshot, image or OCR extraction.

## Implemented foundation

- Playwright browser launch/context and per-page monitoring primitives.
- HTTPS origin/navigation checks and DNS preflight address filtering.
- Signed, short-lived HMAC worker lease verification.
- Cloud Connect task queue, page registry, authenticated worker claim/result/ack API.
- HTTPS-only `CloudBackendClient` for claim, result submission and failure acknowledgement.
- Typed lease/result adapters and an explicit abortable worker runtime loop.
- CI typecheck, build and unit tests.

## Important execution boundary

This package is **not production-ready and does not currently provide a complete runnable ISP browser session**.

- `runCloudWorker()` is opt-in. It never starts on import and requires a caller-supplied `BrowserTaskExecutor`.
- No built-in executor currently creates an authenticated ISP session or performs login. Do not invent credentials, transfer cookies, or attempt live ISP login without explicit authorization.
- Generic DOM table extraction always sets `diagnostics.complete=false`. It is diagnostic only and cannot update Cloud Connect subscriber snapshots.
- No page-specific Client List pagination/completeness adapter or authoritative `CloudSyncEngine` handoff is implemented.
- Worker service-token authentication is transitional. Production requires trusted workload identity and explicit account/panel authorization boundaries.
- DNS preflight does not eliminate DNS rebinding/TOCTOU. Production requires network-level egress enforcement or DNS pinning/proxy controls.
- Render Free does not guarantee a persistent browser process, persistent tabs or 24/7 worker execution. Do not add this worker to the existing Render Free web service as a background browser daemon.

## CI and local checks

The GitHub Actions workflow `.github/workflows/cloud-autopilot-worker-ci.yml` runs worker and backend typecheck, build and tests. Run locally with:

```sh
npm install --package-lock=false
npm run typecheck
npm run build
npm test
```

Install Chromium only when a reviewed executor is ready to be exercised:

```sh
npx playwright install --with-deps chromium
```

## Safety rules

- Only explicitly registered same-origin HTTPS pages are eligible.
- Mutation, logout, payment and account-management routes are excluded conservatively.
- Results must be bounded and explicitly incomplete. They are stored as `INCOMPLETE_DIAGNOSTICS_ONLY` and `authoritative:false`.
- Missing rows are diagnostics only. They are never deletion/deactivation instructions.
- Never replace a valid subscriber snapshot with empty or incomplete extraction.
- No production deployment, live ISP login, credential/session transfer or subscriber snapshot write is authorized by this package or its CI workflow.
