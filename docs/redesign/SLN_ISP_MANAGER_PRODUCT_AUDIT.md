# SLN ISP Manager — Product & Feature Audit

**Target:** `:app` (currently Rocket ISP Manager, `com.rocketisp.manager`)  
**Parent brand:** SL Network (এস এল নেটওয়ার্ক)  
**Proposed product name:** SLN ISP Manager  
**Audit baseline:** `main` at `e212d5871169e09d29e5116130d81468eef9d37a`  
**Scope:** Discovery and redesign planning only. No production Kotlin or backend code changed in this phase.

## 1. Executive summary

The repository is an Android multi-module project. The redesign target is the ISP/admin application module `:app`, not the separate `:customerapp` Rocket Care application. The current manager app is a Kotlin + Jetpack Compose application with embedded WebView experiences, cloud synchronization, ISP panel access, subscriber management, browser, admin communication and support features.

The correct strategy is a **feature-preserving information-architecture and visual redesign**, not a rewrite of business logic. Preserve repository, ViewModel, backend, Firebase/Firestore, WebView, authentication, updater and data-integrity boundaries while reorganizing how users reach those features.

## 2. Confirmed project facts

- Repository: `sln247/ApK`
- Manager module: `:app`
- Existing application ID: `com.rocketisp.manager`
- Separate customer module: `:customerapp`, application ID `com.rocketisp.customer`
- Android UI: Kotlin, Jetpack Compose, Material 3
- Browser and ISP panel experiences use Android WebView.
- Cloud/backend integration and Firebase/Firestore are present.
- Existing test sources cover activity launch, browser/notices, Cloud Connect, auth Compose UI, cloud sync status, DataTables sync, dashboard snapshot integrity, updater, monitoring extraction, table selection, startup safety and URL policy.
- The committed Android QA report records a historical result of 119/119 `:app` tests and 46/46 `:customerapp` tests, plus debug APK builds. This is historical evidence from the report, not a fresh run in this redesign phase.

## 3. Existing feature inventory

### A. Main app shell and navigation
- Main activity and Compose app shell.
- Existing primary destinations: Cloud Panel, PPPoE Dashboard, Browser.
- App-level status, connectivity, lifecycle and snackbar/error handling.
- Exit confirmation and WebView-related dialogs.

### B. Cloud Panel / ISP panel
- ISP main panel WebView.
- Panel URL/session and authentication handling.
- Panel refresh and cloud status.
- Popup WebView and JavaScript bridge-related dialogs.
- Panel connectivity and status reporting.

### C. PPPoE dashboard and subscriber operations
- Subscriber/client list and search.
- Filters and table selection/disambiguation.
- Subscriber sync and snapshot integrity handling.
- Monitoring extraction and classification.
- Customer/account details and available account operations.
- Payment/billing-related information and due/submitted payment workflows.
- Router-related remote actions.
- Cloud sync status and error presentation.

### D. Cloud Connect / admin management
- Cloud backend activation/configuration.
- ISP panel registration/selection and connection status.
- Authentication-required and expired-session states.
- Cloud sync controls and recent sync logs.
- Backup listing and restore-related controls.
- Active device listing and device revocation.
- Panel management and admin authentication.

### E. Communication and support
- Payment inbox and payment review actions.
- Account-link requests.
- Notices: create, edit, activate/deactivate, push and delete.
- Support chat.
- Remote screen-share sessions and screen viewing/request/end actions.

### F. Browser
- Standalone integrated browser.
- URL input/navigation, back/forward, reload/home.
- Desktop/mobile mode controls and external browser handoff.
- URL policy and unsafe scheme blocking.
- WebView lifecycle and cookie/session behaviour.

### G. Security, settings and maintenance
- Credential vault and encrypted credential handling.
- Admin authentication.
- Device/session management.
- In-app update flow and release validation.
- Connectivity and startup safety.

> This inventory is based on repository source and audit documents. Each individual visible control and every route still needs a complete call-site/action map before implementation.

## 4. Critical preservation boundaries

1. Do not modify `:customerapp` as part of the manager redesign.
2. Keep `com.rocketisp.manager` unchanged during the visual redesign. A package/application ID migration is a separate release decision.
3. Do not change backend endpoints, request/response schemas, Firebase collections, Firestore rules or cloud contracts merely to support UI changes.
4. Preserve WebView URL policy, cookie handling, JavaScript bridge restrictions and trusted-host rules.
5. Preserve encrypted credential storage and authentication state semantics. Never display or log secrets.
6. Preserve complete/partial snapshot guards. Never render fabricated totals or convert stale/unknown status into live/healthy status.
7. Keep all current user actions reachable after navigation restructuring.
8. Maintain loading, empty, stale, offline, authentication-required, error and success states distinctly.
9. Do not claim live data or operational success unless confirmed by actual app state.
10. Do not merge or publish a release without explicit approval and verified tests.

## 5. UX problems to investigate and address

- Three primary destinations currently carry broad responsibilities; related admin tools are distributed through secondary tabs/dialogs.
- Cloud connection, panel authentication, backup, devices and sync history should be grouped by user task, not presented as a long undifferentiated settings list.
- Subscriber monitoring and account/payment actions need a clear separation between status filters and actions.
- Status labels must distinguish online/offline, stale/fresh, unknown, unmonitored and authentication-required.
- Repeated cards, forms, buttons and dialog patterns need shared components and spacing rules.
- High-frequency workflows should be one or two predictable taps away; destructive/security-sensitive actions must remain explicit and confirmed.
- Long lists need search, meaningful filters, stable item identity, empty/loading/error states and accessible touch targets.

## 6. Audit gaps before implementation

The following require further source-level mapping and/or runtime confirmation:
- Full list of all routes and dialogs and how each is opened.
- Exact button/action-to-ViewModel callback mapping for every screen.
- All state models and data provenance for dashboard metrics.
- Full cloud backup/restore lifecycle and error cases.
- All payment inbox and support-chat actions.
- Browser session persistence and back-stack behaviour.
- Physical-device screenshots, viewport sizes, font scaling and keyboard/IME behaviour.
- Current app icon, launch screen and all user-visible strings requiring rebranding.
- Fresh Gradle test/build execution on the proposed branch.

## 7. Definition of audit completion

The audit is implementation-ready only when:
- Every current screen/dialog/action is recorded.
- Each action maps to its existing ViewModel/repository/backend path.
- Every feature has a destination in the new information architecture.
- Sensitive and destructive operations are documented.
- A regression test or manual verification case exists for each critical workflow.
- Runtime screenshots or emulator captures have been reviewed for key screens.
