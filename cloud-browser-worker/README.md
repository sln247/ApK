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
