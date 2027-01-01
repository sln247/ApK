# SLN ISP Manager — Implementation Plan & Verification Gates

## 1. Scope

Redesign the existing Android manager app `:app` from Rocket ISP Manager to SLN ISP Manager. The work is a staged Compose UI/UX transformation and navigation cleanup.

Out of scope:
- `:customerapp` / Rocket Care redesign.
- Backend API or database schema changes.
- Firebase/Firestore rules or collection changes.
- Credential migration or application ID migration.
- Production release, signing or Play Store publication.

## 2. Branch and delivery policy

- Working branch: `feat/sln-isp-manager-ia-design-system`
- Base: `main` at `e212d5871169e09d29e5116130d81468eef9d37a`
- Never push design work directly to `main`.
- Keep each stage reviewable and independently testable.
- Open a PR for review; do not merge automatically.
- Do not claim a build/test passed unless it was actually executed.

## 3. Stage gates

### Gate A — Complete screen and action inventory
Deliver:
- All Compose screen and dialog entry points.
- Navigation state and route map.
- Each visible button/action -> callback -> ViewModel -> repository/API mapping.
- State model and data provenance map for every metric/status.
- Risk register for destructive/security-sensitive operations.

Pass criteria:
- Every currently reachable feature has a new destination.
- No undocumented action disappears.
- Sensitive operations are identified.

### Gate B — Design system
Deliver:
- SLN brand header and app naming strings.
- Color tokens for light/dark modes (dark-first, but preserve system/light preference if supported).
- Type scale, spacing, shape, elevation and component tokens.
- Reusable status, metric, list row, form, empty/loading/error and confirmation components.
- Preview states for stale, offline, authentication-required and empty.

Pass criteria:
- No screen-specific arbitrary color values where a shared token applies.
- Critical status uses icon + text, not color alone.
- Touch targets meet 48dp guidance.

### Gate C — App shell and navigation
Deliver:
- Five-destination phone navigation: Home, PPPoE, Cloud, Browser, More.
- Adaptive navigation rail for expanded width when appropriate.
- State restoration for search/filter/scroll where practical.
- Existing routes and callbacks preserved.

Pass criteria:
- Every previous destination and action remains reachable.
- Back navigation, WebView state and app lifecycle remain correct.
- Existing activity launch and navigation tests pass.

### Gate D — Feature screen redesign
Order:
1. Home
2. PPPoE
3. Cloud Connect / Sync / Backups / Devices
4. Browser
5. Inbox / Notices / Support / Screen Share
6. Settings / Security / Updates

Pass criteria for each screen:
- Uses existing ViewModel state and callbacks.
- No hard-coded operational values.
- Loading/empty/error/offline/stale/auth-required states tested.
- Critical actions and confirmation paths tested.

### Gate E — Regression and release readiness
Run at minimum:
```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

Run full ecosystem regression when shared code or integration boundaries are affected:
```bash
./gradlew :app:testDebugUnitTest :customerapp:testDebugUnitTest :app:assembleDebug :customerapp:assembleDebug --no-daemon
```

Also verify:
- Browser URL policy and WebView bridge tests.
- Cloud authentication-required and stale sync handling.
- Subscriber snapshot integrity and monitoring classification.
- Payment review, notices and support workflows.
- Backup/restore and device revocation.
- In-app update version/signature validation.
- Narrow phone layout, large font scale and accessibility.

## 4. High-risk areas

- MainActivity app shell combines lifecycle, WebView holders, activity result handling, connectivity and navigation. Refactor incrementally; avoid broad rewrites.
- PPPoE dashboard has data integrity and monitoring semantics. UI must not infer or recalculate server truth incorrectly.
- Cloud Connect has authentication, encrypted credentials and session expiry. Do not expose secrets or change vault behaviour.
- Browser has URL policy, WebView lifecycle, cookies and external navigation. Styling changes must not weaken restrictions.
- Screen sharing and payment operations are sensitive workflows. Keep explicit user intent and backend confirmation.

## 5. Required tests

Add or extend Compose/Robolectric tests for:
- New bottom navigation destinations and reachability of legacy features.
- Home metric empty/unknown/stale state rendering.
- PPPoE filter combinations and subscriber action callbacks.
- Cloud auth-required, stale, sync-running, failure and success states.
- Backup restore confirmation and cancellation.
- Device revocation confirmation and result.
- Payment approve/reject callback and reject reason validation.
- Notice create/edit/toggle/push/delete paths.
- Support chat send and screen-share session controls.
- Browser URL blocked state, navigation and WebView state preservation.
- Accessibility semantics and 48dp interactive targets.

## 6. Rollback strategy

- Keep original feature logic and repository/ViewModel interfaces intact.
- Prefer new Compose presentation components over modifying data/business layers.
- Keep commits small and reversible.
- If a screen fails regression, revert that screen stage without rolling back unrelated screens.
- Do not delete legacy components until all call sites are migrated and tests confirm parity.

## 7. Definition of done

- Product name and visual identity consistently show SLN ISP Manager / By SL Network.
- All legacy `:app` features remain available.
- Navigation is understandable and consistent.
- No fake operational data is displayed.
- Security, authentication, WebView and data-integrity invariants remain intact.
- Tests and debug build pass on the final PR head.
- PR documents screenshots, changed screens, test commands and known limitations.
- `:customerapp` and backend contracts remain unchanged.


## 8. Stage 1 implementation record — product identity foundation

Implemented on the redesign branch:
- Renamed Android launcher/app label string to **SLN ISP Manager**.
- Introduced a dedicated product palette: deep navy surfaces, electric blue primary, cyan information accent, and restrained orange brand accent.
- Updated Material 3 dark/light color schemes and shape scale.
- Replaced the launcher foreground artwork with a distinct router + wireless-signal product mark. This is intentionally not a copy of the SL Network company logo.
- Updated the splash overlay and main status header to use the new product mark.
- Kept the existing application ID `com.rocketisp.manager`.

Not yet implemented:
- The five-destination navigation redesign.
- New Home/PPPoE/Cloud screen layouts.
- Feature route migration and the complete action-to-ViewModel mapping.
- Fresh Gradle build/test verification.

The existing three-destination navigation remains in place during this identity foundation stage so that no current workflow is hidden before the full route map is complete.


## 9. Stage 2 implementation record — Home and primary navigation

Implemented on the redesign branch:
- Added a dedicated ManagerHomeScreen with premium Material 3 cards and operational quick access.
- Added five primary destinations: Home, Cloud, PPPoE, Browser and More.
- Added a ManagerMoreScreen linking to the existing Sync, Inbox, Notices and App Updates flows.
- Home metrics are sourced only from existing MainUiState fields: pending payment requests, unread support chats, active screen-share sessions, device connectivity and cloud sync status.
- Cloud status distinguishes synced, syncing, authentication-required, offline, error and not-yet-synced states. It does not infer ISP panel authentication from generic backend reachability.
- Existing PPPoE dashboard, ISP browser, main panel WebView, admin sync dialog, update dialog and their ViewModel/repository wiring are retained.
- Back navigation returns to Home from primary destinations and uses the existing exit confirmation from Home.

Verification status:
- Source files and branch commits were read back from GitHub after updates.
- No GitHub Actions run or commit status check was available for the latest branch head at the time of this record (zero workflow runs/status entries returned).
- No local Gradle build, emulator test, or physical-device installation was executed. Do not describe this stage as build-verified or release-ready.
- Next gate: obtain a real CI Gradle compile/test result, then address any compiler/test failures before proceeding to detailed Cloud Connect and PPPoE screen redesign.
