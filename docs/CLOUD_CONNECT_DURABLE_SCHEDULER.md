# Cloud Connect durable scheduled sync

Status: IMPLEMENTED ON FEATURE BRANCH; NOT DEPLOYED.

## Why this exists

The Render web service currently runs an in-process 3-minute scheduler. The service is configured on Render Free. Render Free web services can sleep after periods without inbound traffic; an in-process timer cannot be relied on as an independent durable scheduler. The last inspected production app log showed a scheduled sync at 2026-12-31T03:50:00Z, and a subsequent query through approximately 05:44Z returned no later app logs. This observation is a trigger to verify lifecycle behavior, not proof by itself that Render slept.

## Implementation

- New workflow `.github/workflows/cloud-connect-scheduled-sync.yml` runs every five minutes and can also be manually dispatched.
- Workflow requests a short-lived GitHub Actions OIDC token with audience `rocket-cloud-sync`; token stays within one step and is never saved as an output or artifact.
- Backend endpoint `POST /internal/v1/cloud/scheduled-sync` validates issuer, signature, audience, expiry, repository, branch ref and exact workflow ref using GitHub's JWKS.
- Endpoint is inert unless `CLOUD_SYNC_SCHEDULER_MODE=external` is explicitly set.
- `serverEntry.ts` disables its in-process 3-minute timer when external mode is selected, preventing two scheduler loops from running together.
- `/health` already reports in-memory sync freshness/status; the workflow only confirms that a trigger was accepted. Follow-up operational verification must inspect `/health` and Render logs.
- Existing CloudSyncEngine remains the only path for subscriber reconciliation and Firestore writes. The GitHub runner receives no ISP credentials, cookies, CSRF tokens, vault data or customer records.

## Exact Render environment policy required before enabling

Set these only as part of a separately approved deployment:

- `CLOUD_SYNC_SCHEDULER_MODE=external`
- `CLOUD_SYNC_OIDC_AUDIENCE=rocket-cloud-sync`
- `CLOUD_SYNC_OIDC_REPOSITORY=sln247/ApK`
- `CLOUD_SYNC_OIDC_REF=refs/heads/main`
- `CLOUD_SYNC_OIDC_WORKFLOW_REF=sln247/ApK/.github/workflows/cloud-connect-scheduled-sync.yml@refs/heads/main`

Do not set these on production until the PR has been reviewed and the user separately approves merge/deployment. The repository variable `CLOUD_CONNECT_BASE_URL` is optional; the workflow defaults to the existing Render backend URL.

## Safety and verification

- No panel Sync button or mutating ISP route is called by this scheduler workflow.
- No Firebase/Render paid resource is created or upgraded.
- No production environment variable is changed by this branch.
- Tests cover OIDC token signature and identity claims, expiry, wrong audience/issuer/repository/ref/workflow, and endpoint disabled/fail-closed behavior.
- After CI passes, the remaining release gate is separate approval to merge/deploy, followed by setting the exact environment policy and verifying consecutive scheduler cycles and `/health.sync` freshness.

## Monitoring data blocker remains separate

Live logs still show 52 subscribers parsed from Client List, while monitoring is incomplete because the legacy monitoring request receives HTTP 500 with required `macResellerId` null. Draft PR #36 prevents guessed IDs but does not yet discover the live page's actual request parameters. Do not mark Monitoring fixed based on scheduler work.

## Existing Firebase scheduled function must be checked

The repository also contains `scheduledCloudSync` in `cloud-backend/src/functions.ts` using Firebase `onSchedule("every 5 minutes")`. The current GitHub deployment workflow defaults to deploying Firestore Rules on push; it does not establish whether that scheduled function is currently deployed. Before enabling this external Render trigger, an authorized read-only Firebase Functions inventory must confirm whether `scheduledCloudSync` is active. If it is active, choose exactly one scheduler and explicitly disable the other in a separately reviewed deployment. Do not assume there is only one scheduler.
