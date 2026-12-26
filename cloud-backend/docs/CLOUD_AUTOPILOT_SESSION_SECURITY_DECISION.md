# Cloud Autopilot Browser Session Security Decision

Date: 2026-12-25
Application repository: sln247/ApK
Branch: feature/cloud-autopilot-browser
Status: SECURITY DECISION RECORDED; no runtime, infrastructure, or production changes.

## Decision

The GitHub-hosted Playwright worker must never receive ISP usernames, passwords, API keys, CSRF tokens, session cookies, browser storage, or an authenticated browser profile. The earlier Phase B proposal to return short-lived panel credential material in a worker lease is superseded and must not be implemented.

A short-lived task lease is authorization to execute a bounded task, not a credential-delivery mechanism. OIDC proves the caller's workload identity; it does not make it safe to disclose panel credentials to that workload.

## Verified current trust boundaries

- CloudSyncEngine in `cloud-backend/src/sync/syncEngine.ts` owns credential decryption, panel authentication, sync validation, reconciliation, backup and Firestore writes.
- Encrypted panel credentials are stored in server-only `server_vault/{uid}/panels/{panelId}`. Firestore rules deny client access to this collection.
- `IspPanelClient` currently performs HTTP/CSRF/cookie authentication inside Cloud Backend. It is not a Playwright browser session.
- The GitHub-hosted worker is a separate execution environment. Any credential or cookie sent to it would cross the existing server-side vault trust boundary.
- The current worker runtime has an injected executor and no default browser executor. It must remain non-operational until the session boundary is redesigned and reviewed.
- `CLOUD_AUTOPILOT_ENABLED` remains OFF by default. No runtime workflow with `id-token: write` is enabled.

## Approved target architecture

1. Cloud Connect remains the only owner of panel credentials, session creation, subscriber reconciliation and Firestore writes.
2. A trusted server-side browser execution boundary must be created inside the Cloud Connect security perimeter. The preferred candidate is a separately isolated Google Cloud Run service/job with a dedicated workload identity, private task invocation, least-privilege access to only the required vault records, and access to the decryption key through a managed secret/KMS boundary.
3. That trusted runtime reads the encrypted vault record and decrypts credentials only in its own memory, then launches Playwright and authenticates the ISP panel locally. Credentials, CSRF values, cookies, local/session storage and authenticated browser contexts must never be returned to GitHub Actions, Android, task documents, artifacts, logs, or the general worker queue.
4. The GitHub Actions OIDC worker may remain a non-secret orchestration/test client if useful, but it must only receive opaque task metadata and sanitized diagnostics. It must not receive an authenticated browser context or credential material.
5. The browser runtime returns only schema-validated, redacted, incomplete diagnostic results to Cloud Connect. Only Cloud Connect may pass a verified complete snapshot through the existing CloudSyncEngine validation/reconciliation path.
6. The browser runtime must be isolated per account/panel/task, have a maximum task lifetime, no shared persistent browser profile, no artifact/cache persistence, no cross-panel context reuse, and must close browser/context on success, failure, cancellation or lease expiry.
7. All browser navigation, redirects, frames, subresources and DNS resolutions require exact authorized-origin and public-egress enforcement. Application-level URL checks alone do not eliminate DNS rebinding/TOCTOU.
8. The legacy HTTP sync and browser sync must not run concurrently for the same panel. A server-side single-flight/lock and explicit controlled cutover are required.

## Deployment and cost boundary

- Render Free must not host a persistent Chromium worker or be treated as an always-on execution guarantee. It may continue to host the existing Cloud Connect API subject to its current plan limits.
- Do not provision Cloud Run, enable paid APIs, increase quotas, change billing, create paid secrets/KMS resources, or deploy new infrastructure without explicit user approval after presenting verified pricing and a cost ceiling.
- No paid GitHub runner or TinyFish top-up is authorized.
- Until a trusted browser runtime is approved and provisioned, the safe state is to keep browser task execution disabled and continue the existing CloudSyncEngine HTTP path.

## Required implementation gates

- [ ] Confirm the actual Google Cloud project, enabled APIs, IAM and current billing/free-tier constraints using read-only inspection.
- [ ] Design least-privilege service identity and vault/key access. Do not grant project-wide Editor or broad Firestore access.
- [ ] Implement a server-side session broker/executor that never serializes credentials or browser state across the trust boundary.
- [ ] Add tests proving secrets/cookies are absent from task leases, HTTP responses, logs, Firestore task/result documents and CI artifacts.
- [ ] Add isolation tests for cross-account/panel access, cancellation, expiry, retry and browser teardown.
- [ ] Add egress enforcement/DNS pinning and test redirect/subresource/IPv4/IPv6 bypass cases.
- [ ] Reuse the existing ISP parsing contract and synthetic fixtures; retain `complete:false` until every page and expected total reconcile.
- [ ] Add a guarded CloudSyncEngine handoff only after complete snapshot, expected-total, duplicate-ID, partial-page and empty-snapshot safety tests pass.
- [ ] Obtain explicit approval before enabling the runtime, switching a panel, or performing live ISP login.

## Current status

Completed:
- OIDC worker identity verification and tests.
- Worker queue/result isolation and server-side sensitive-key rejection.
- Browser task execution remains disabled by default.
- This security decision explicitly prohibits the previous proposal to send panel credential material to the GitHub-hosted worker.

Pending:
- Trusted server-side browser runtime and session broker.
- Runtime IAM, secret/key access, egress enforcement and deployment approval.
- Complete-snapshot proof and CloudSyncEngine handoff.
- Verified Live Traffic and Connection IP response schemas.

No production deployment, live ISP login, credential/cookie transfer, subscriber write, live Firestore Rules deployment, APK release, Render billing change, Cloud Run provisioning or TinyFish top-up was performed.
