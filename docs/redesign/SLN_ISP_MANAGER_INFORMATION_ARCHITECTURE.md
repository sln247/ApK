# SLN ISP Manager — Information Architecture & Screen Specification

**Status:** Proposed structure for review and staged implementation.  
**Principle:** Reorganize access and presentation; preserve current capabilities and business logic.

## 1. Product model

- **Company / parent brand:** SL Network
- **App display name:** SLN ISP Manager
- **Descriptor:** Professional ISP Management
- **Android application ID:** retain `com.rocketisp.manager` for compatibility during redesign.

The app is an ISP operator/admin tool, not a customer self-service app. Its primary jobs are monitoring subscribers, accessing the ISP panel, managing cloud connection and backups, and responding to payment/support work.

## 2. Proposed top-level navigation

Use a five-destination bottom navigation on compact phone layouts:

1. **Home** — operational overview and shortcuts.
2. **PPPoE** — subscriber list, search, filters and subscriber actions.
3. **Cloud** — connection, panel, sync, backups and devices.
4. **Browser** — integrated browser.
5. **More** — Inbox, Notices, Support, Screen Sharing, Settings, Security and Updates.

On larger widths, the same destinations may adapt to a navigation rail; do not create a separate desktop-only information model.

## 3. Screen map

### 3.1 Home
Purpose: answer “Is my ISP operation healthy, and what needs attention?”

Sections:
- App bar: SLN identity, active panel label, notifications entry.
- Connection summary: selected ISP panel and actual authentication/connectivity state.
- Subscriber snapshot: only verified counts exposed by existing state; show stale/unknown explicitly.
- Monitoring summary: online, offline, unknown, unmonitored as separate categories when available.
- Attention queue: authentication required, sync failed/stale, pending payments, pending account links, active support requests where existing state supports them.
- Quick actions: Open Panel, PPPoE, Cloud Sync, Browser.
- Recent activity: concise recent sync/admin events.

Do not invent a “network health percentage” or show sample customer counts. Hide unavailable metrics or show “Not available” with explanation.

### 3.2 PPPoE
Purpose: manage subscriber records and monitoring.

Screen structure:
- App bar with title and sync state.
- Search field.
- Filter chips or filter sheet for existing supported states.
- Summary strip with actual values only.
- Subscriber list/table cards with stable keys.
- Subscriber detail sheet/screen with existing details and actions.
- Clear stale/partial snapshot warning.
- Loading, empty, offline, error and unknown states.

Keep status dimensions separate: account state, monitoring state and data freshness are not interchangeable. Do not change subscriber action semantics.

### 3.3 Cloud
Cloud is a hub with four clearly labelled sections, implemented as a tab row or segmented sub-navigation:
- **Connect:** backend activation, selected panel, authentication and connection status.
- **Sync:** manual/automatic sync controls, last sync, sync outcome and recent logs.
- **Backups:** backup list, timestamps, restore controls and confirmation.
- **Devices:** registered devices, last-seen/status and revoke action with confirmation.

Panel management and admin authentication should be located within Connect, not scattered among unrelated settings.

### 3.4 Browser
Purpose: preserve the existing independent WebView browser.

Retain:
- URL/address input and safe URL resolution.
- Back, forward, reload, home.
- Loading/progress and blocked/error states.
- Desktop/mobile mode controls if currently supported.
- External open action.
- Existing cookie, WebView and URL security policies.

Browser controls should be compact but maintain accessible touch targets. Do not place a second competing app-wide navigation inside the browser.

### 3.5 More
Organize secondary but important workflows into named groups:
- **Communication:** Payment Inbox, Notices.
- **Support:** Support Chat, Screen Sharing.
- **Administration:** ISP Panels, if not fully contained in Cloud Connect; account-link requests.
- **App & Security:** Settings, credential/security controls, active device/session management, updates, About.

Do not move a function until its current entry point and callback have been recorded. If an item is a high-frequency action, it may also appear as a contextual shortcut on Home.

## 4. Detailed workflow principles

### Cloud authentication required
Show a clear warning state with:
- Panel identity.
- “Authentication required” status.
- Short explanation that stored panel session/cookies are expired or missing, if supplied by the existing error state.
- One primary re-authentication action.
- Last successful sync/backup timestamps as historical information, clearly distinguished from current status.

Never present a stale snapshot as live.

### Sync
- Show last attempt and last successful sync separately if state provides both.
- Distinguish running, success, partial, stale, auth-required and failed.
- Keep logs chronological and readable.
- Do not auto-retry destructive or expensive actions without existing policy.

### Backup and restore
- Backup list should show real timestamp/status/metadata.
- Restore must require confirmation and explain scope.
- Show progress and actual completion/failure from repository state.

### Payments
- Separate pending from processed.
- Display subscriber identity and transaction reference safely.
- Verify/reject actions remain explicit; rejection reason remains available where currently required.
- No payment should be silently approved or rejected by UI refactor.

### Notices
- Create/edit form with title, message, publish date and active state.
- Preview and validation.
- Push, activate/deactivate and delete remain separate actions.
- Confirm destructive deletion.

### Support and screen sharing
- Keep chat thread identity and message order.
- Make screen-share request, view and end-session actions explicit.
- Show permission/session state honestly; no implied live session before backend confirmation.

## 5. Design system direction

### Visual identity
- Base: deep navy/ink surfaces with neutral elevated surfaces.
- Primary: electric/royal blue for main actions.
- Accent: cyan for informational highlights.
- Success: emerald; warning: amber; error: restrained red.
- Avoid excessive gradients, glows and decorative borders.

### Typography
- Display: concise, medium-weight page titles.
- Body: readable 14–16sp.
- Metadata: 12–13sp, never used for critical status alone.
- Numeric metrics: tabular figures where possible.
- Use sentence case and consistent English terminology unless app localization is deliberately introduced.

### Components
- App bar and destination navigation.
- Status banner with icon, label and supporting text.
- Metric tile (only when data is available).
- Subscriber row/card.
- Filter chip and filter sheet.
- Section header with optional action.
- Primary/secondary/destructive button.
- Form field and validation message.
- Empty/loading/error/stale-state panels.
- Confirmation dialog and bottom sheet.
- Sync log row and device row.

### Interaction and accessibility
- Minimum 48dp touch targets.
- Icon buttons require content descriptions.
- Do not use color alone to communicate status.
- Maintain readable contrast and support font scaling.
- Use predictable back behaviour and preserve scroll/search state where appropriate.
- Avoid nested scrolling surfaces unless necessary.

## 6. Screen acceptance criteria

Every redesigned screen must:
- Use actual existing state and callbacks.
- Preserve all current actions and permissions.
- Include loading, empty, error and stale/offline states where applicable.
- Avoid fake/demo values in production.
- Have stable test tags for critical UI.
- Pass relevant existing tests and new regression tests.
- Be checked at narrow phone widths and with large font scale.

## 7. Staged implementation order

1. Shared theme, typography, spacing, surfaces and status components.
2. App shell and navigation while preserving existing destination state.
3. Home overview using only existing verified state.
4. PPPoE list and detail experience.
5. Cloud Connect / Sync / Backup / Devices.
6. Browser visual refresh without altering WebView security.
7. Inbox, Notices, Support and Screen Sharing.
8. Settings, security, updates and final accessibility pass.

This sequence is a proposal; each stage requires a route/action map and test gate before proceeding.
