ROCKET ISP ECOSYSTEM

FINAL MASTER AUDIT & CROSS-SESSION HANDOVER

Consolidated evidence-based project record | 09 December 2026

IMPORTANT: This is a consolidated handover, not proof that the whole product is implemented. Audit evidence, implementation state and production verification are kept separate.

Primary panel: https://rocketinternet.ispdigital.cloud/MACResellerClient/Index

Previously observed panel version: v8.2.4 (historical observation; current version not rechecked).

## 0. Executive status and operating rules

Project goal: connect Rocket ISP Manager (Admin), Rocket Care (Customer), the existing SL Network / ISP Digital Cloud panel, the Rocket Cloud Backend and supported MikroTik/network interfaces through a secure, maintainable integration.

### 0.1 Evidence labels

### 0.2 Non-negotiable safety rules

- Do not modify production customer data, payments, invoices, billing settings, packages, zones, router configuration or live services without separate explicit approval.

- Do not click or invoke Delete, Clear, Import, Upload, Approve, Receive, Submit, Sync, Enable, Disable, Generate, Execute, Cancel or other state-changing controls during read-only audit.

- A GET request is not automatically read-only. Treat endpoints with generation/fixer/maintenance names as potentially state-changing.

- Never replay, resend or manually call MonthlyBillGenerationAsync, PrepaidMACClientsRemainingDaysFixerandRechargeLogFixerAsync or unknown POST endpoints.

- Never put panel cookies, session tokens, passwords, router credentials, provider secrets, NID or full customer records in prompts, source code, logs or this document.

- The user previously pasted session cookies/auth tokens in cURL. Do not repeat them. User should log out and establish a fresh panel session; change password if compromise is suspected.

- Use synthetic/anonymized test data. Keep historical evidence append-only and preserve original audit files.

- Before any separately approved production change: capture current state, impact assessment, backup/version, rollback plan and post-change verification.

## 1. Project structure and source-of-truth rules

Source-of-truth is not yet defined for customers, packages, PPPoE credentials, invoices, payments, router sessions and service status. Do not assume the panel, router or Firebase is authoritative for every field. Establish field-level ownership and conflict rules before sync.

## 2. Historical panel navigation inventory

## 3. MikroTik Client and bulk import audit

OBSERVED table columns: Name, Password, Service, Package, Profile, Server Name, R. Days, Enabled, Export.

OBSERVED controls: Download Importable Clients (Excel), Clear All Clients, Upload Importable Clients (Excel), Download Edited Data, Delete All Invalid, Only Invalid ID Customers.

OBSERVED Excel headings: C.Code, Name, Mobile, Email, NationalID, Address, Zone, Conn.Type, Server, Prot.Type, Profile, UserName, Password, C.Type, Package.

USER-PROVIDED workflow: PPPoE clients may be created directly on MikroTik and then brought into the panel for review/import. This workflow was not independently verified.

USER-PROVIDED current panel state (08 Dec 2026): Importable Clients list showed no importable clients.

No import, upload, delete, clear or sync action was performed. Import workflow, validation rules, duplicate behavior, router-to-panel mapping and write API are NOT AUDITED.

## 4. Client List and Client Details

OBSERVED Client List columns: C.Code, Username, Password, Client Name, Mobile, Zone, Connection Type, Client Type, Package/Profile, K.Days (meaning UNKNOWN), M.Status, MAC Address, Server, B.Status, Action.

Actions seen: View Details, Edit, mail/message, enable/disable toggles. No toggles or write actions used.

Client Details tabs: Service Information; Personal Information; Generated & Updated Bill/Invoices; Received Bill History; Customer Change Log; Customer Enable/Disable Log.

Privacy note: field labels include highly sensitive values. This handover intentionally contains no actual customer PII or credentials. Backend integration must minimize fields and never expose customer passwords or login-encrypted secrets to the customer app.

## 5. Add Client form

Additional controls: Want to Create as Disable Client?; Send Greetings SMS?; Back; Submit. Form was not submitted.

Partial dropdown values observed: Package: 10MB-INT, 8Mbps, 10Mbps, 15Mbps, 20Mbps, 30Mbps, Public-ip. Zone: Member Bari Road, Polagach Road. Connection Type: UTP, Optical Fiber, Wireless. Client Type: Home, Corporate. Billing Status: Active, Inactive, Personal, Free, Left.

USER-PROVIDED: Sub Zone list empty; Box depends on Sub Zone; Device and Vendor not configured yet. UNKNOWN: reason Server/Protocol Type/Profile were greyed out.

## 6. Left Clients

Filters: Zone, Connection Type, Client Type, Package, Protocol Type, From Date, To Date, Search, Show Entries. Actions: Generate Excel, Generate PDF, row Action menu.

Columns: C.Code, ID/IP, Client Name, Mobile, Zone, Connection Type, Client Type, Package/Speed, M.Bill, Due, Server, B.Status, Left Date, Action.

A historical screenshot showed 15 records, M.Bill total 8250 and Due total 66900. Snapshot only, not current truth. Reactivation workflow NOT AUDITED.

## 7. Scheduler

Page: Client → Scheduler (Package & Status). Controls: Cancel Schedules, Create Schedule, Generate PDF, Generate CSV. Filters: Scheduler Type, Activity Status, From Date, To Date, Created By, Search, Show Entries.

Columns: Code, ID/IP, CustomerName, Mobile, Zone, PreviousInfo, ScheduleInfo, Remarks/Note, CreatedBy, CreatedDate, ScheduleDate, Status, selection checkbox.

Historical snapshot 01-12-2026 to 08-12-2026 showed 0 entries. Modal: Client Package/Status Scheduler; fields User Name (ID), Scheduler Type; options Package Scheduler and Status Scheduler. No additional fields observed after selecting type.

OBSERVED APIs: GET /generic/CrmValidityCheck (HTTP 200); GET /MACResellerClientScheduler/AjaxCustomerScheduler?... (HTTP 200; URL truncated; JSON response). No schedule created, submitted, cancelled or executed.

## 8. Change Request and Portal Manage

Change Request types: Status Change; Package Change; Billing Expiry Date Extend; Billing Expiry Date Change. Status options: Requested; Canceled; Rejected; Approved; Completed.

UI help text states Status/Package Change route to Scheduler; Billing Expiry Date Extend/Change take immediate effect after approval. This is UI text only, live behavior NOT tested.

Filters: Request Type, Request Status, From Date, To Date, Occurred Date, Created By. Created By dropdown showed Select; sln@rana. Buttons: Cancel Request, Approve Request, Generate PDF, Generate CSV. None used.

OBSERVED APIs: GET /generic/CrmValidityCheck (HTTP 200); GET /MACResellerClientChangeRequest/AjaxChangeRequests?... (HTTP 200, URL truncated). Response: sEcho=1, iTotalRecords=0, iTotalDisplayRecords=0, data=[].

Portal Manage UI said current package feature unavailable and advised contacting SoftifyBD / Packages. Package-level restriction OBSERVED; exact entitlement UNKNOWN; internals NOT AUDITED. No new API captured on page load.

## 9. Billing audit

### 9.1 Billing List

Top-level buttons observed: Generate Excel; Generate PDF; SMS Selected Clients; Bulk Clients Disable; Bulk Clients Enable; Bulk Status Change; Bulk Zone Change; Sync Clients & Servers; Download Invoice; Bulk Client Recharge; Bulk Package Change; Bulk R.Days Revert.

Filters: Server, Zone, Sub Zone, Box, Package, Client Type, Connection Type, Billing Status, Payment Statuses, Mikrotik Statuses, From Expire Date, To Expire Date, Custom Status, R. Days, From Date, To Date, From Effectiveto, To Effectiveto; Show Entries, Search, Hide/Show filters.

Snapshot cards: Paid Client 0; Due Client 52; Paid Amount 0; Due Amount 116550. Snapshot only.

Columns: C.Code, ID/IP, Client Name, Mobile, Zone, Package, Speed, Ex.Date, M.Bill, Received, VAT, Due, Advance, Bill Status, E.Date, Server, P.Status, C.Status, Action.

No buttons, filter apply, billing generation, invoice, payment, client status, package, zone, server sync or R.Days operation was performed.

### 9.2 Billing → Invoice

User confirmed Invoice UI and API capture both examined. Exact Invoice UI filter/button/table labels are not preserved in the source handover; do not invent them.

AjaxMacClientBillList response schema (field names as captured): CustomerHeaderId, CustomerId, UserName, CustomerName, RoadNo, HouseNo, NationalId, Address, MobileNumber, Zone, SubZoneName, BoxName, Package, PackageId, ConnectionType, Speed, BillingLastDate, PayabaleBill, PaidAmount, BalanceDue, AdvancePayemnt, PaymentDate, Server, Disabled, Status, PaymentStatus, Comments, PackageUpdate, IsAutoRenewal, RemainingDays, RemainingDate, ProcessingBill, ValidityToDate, ClientJoiningDate, EffectiveTo, DynamicRowCounter, LoginUserId, LoginUserName, LoginEncryptedPassword, HasLoginAccess, RegistrationDate, VatAmount, IsOnline, ConnectivityStatus.

Security finding: response schema includes NationalId and LoginEncryptedPassword. A sample LoginEncryptedPassword was blank, but this cannot be generalized. Data minimization, access control, server-side redaction and audit are required.

GetAjaxInvoice response schema: HeaderId, ID, UserID, CustomerName, Zone, Server, Mobile, BillingLastDate, MonthlyBill, DueAmount, CollectedAmount.

### 9.3 Daily Bill Collection

Three tabs observed: Collected Bills, Webhook Payments, Paybill Payments.

Screenshots showed no rows for the date 09-12-2026. This is a dated UI snapshot, not evidence that no transactions exist generally. User stated Paybill Payment had no further API; record this as USER-PROVIDED.

Daily Bill Collection completion: UI and six request captures documented, including one shared CrmValidityCheck. Dropdown option sources, approval/receive/delete semantics, row action endpoints, role matrix, non-empty transaction examples, webhook signature verification, Paybill provider validation, duplicate handling, errors and backend side effects remain NOT AUDITED. The module is evidence-documented, not fully verified or production-integration-ready.

## 10. Backend, Firebase and Cloud Connect project history

Previously reported repository structure: /cloud-backend TypeScript/Express with Firebase Functions v2; region asia-southeast1. Android monorepo includes :app and :customerapp. Exact current source must be checked.

Prior implementation discussions included a Cloud Connect design in which an authorized Gmail/Google account could establish a persistent cloud account for panel data/config across reinstall, update, restart or another device; panel account switching was also discussed. This is a DESIGN REQUIREMENT / USER-PROVIDED project history, not verified production behavior.

Prior Firestore conceptual areas included users, billing_profile, payments, complaints, isp_config/public_wallets, subscribers, subscriber_claims and an admin sync claim token. Treat these as historical design notes, not proof that the collections/rules exist in production.

Prior deployment notes: Firebase service account workflow secret, Firebase Blaze plan, Cloud Functions v2 region asia-southeast1 and Cloud Connect health URL were discussed. Do not claim deploy success without current workflow logs and live health verification.

No evidence in the available master audit proves completed end-to-end Cloud Connect, persistent authentication, panel synchronization or production deployment.

## 11. Android application requirements and prior change requests

### 11.1 Rocket ISP Manager (Admin)

- Keep the existing panel logged-in workflow only if it is supported and secure; do not extract or persist raw browser cookies as an integration strategy.

- Centralize panel/cloud synchronization through the backend using vendor-supported, least-privilege credentials or supported APIs.

- Admin monitoring should cover customer, PPPoE, package/profile, billing/invoice/payment status, online sessions and network metrics.

- Live Upload/Download/Ping/Uptime must use verified network-side telemetry, not Android TrafficStats as a substitute.

- Prior UI request: replace Customer Portal option with a Chrome-like browser experience (WebView/Custom Tabs with navigation controls) was discussed. Current implementation status UNKNOWN.

- Prior UI request: Manager Push Notice field labelled Push/Send to Rocket Care, with a persistent notice until turned off, was discussed. Current implementation status UNKNOWN.

### 11.2 Rocket Care (Customer)

- Existing tabs/features previously described: Home, Usage, Billing, Support, Profile; bilingual EN/বাংলা; authentication; billing; MFS verification; support; screen sharing; updater. Treat as prior project description, not a fresh source audit.

- Customer must see only their own profile, usage, bills, payment status and support cases.

- Never expose admin payment controls, other customers, National ID, passwords, panel cookies, router credentials or internal admin data.

- Customer payment requests must use server-side verification, idempotency and auditable status transitions; do not trust client-side success flags.

## 12. MikroTik and real-time network integration

Required outcomes: PPPoE client synchronization, online session monitoring, interface/client traffic, upload/download rates, ping, uptime, connection state, package/profile mapping and lifecycle actions. These are project goals, not verified capabilities.

UNKNOWN: RouterOS version, enabled management interfaces, API/SSH/SNMP availability, router identities, network topology, permissions, polling limits, traffic counter semantics, time zone, session-to-customer mapping and vendor support.

Do not assume RouterOS API, SSH, SNMP or a specific provider endpoint is enabled. Do not modify live router configuration without separate explicit approval. Prefer read-only credentials and network segmentation.

## 13. API inventory and safety register

API capture counts are evidence counts, not complete module inventories. Query strings for some endpoints are truncated in the source evidence. Do not fabricate missing parameters.

## 14. Integration architecture recommendations

The following are recommendations, not observations of existing production implementation.

- Use a server-side integration boundary: Android apps call Rocket Cloud Backend; backend communicates with vendor-supported panel APIs and supported router interfaces.

- Maintain explicit source-of-truth ownership per entity and field: customer identity, PPPoE account, package/profile, invoice, payment, service status, router session and traffic.

- Create typed DTOs and versioned services only after real request/response schemas are verified. Preserve unknown fields as unmapped evidence; do not guess.

- Separate read/report services from write/command services. Write paths require explicit approval, role checks, idempotency, audit log, confirmation and rollback/reversal strategy.

- Use customer-scoped authorization for Rocket Care and role-based authorization for Rocket ISP Manager.

- Minimize stored PII. Prefer stable internal IDs; mask mobile/MSISDN; exclude NID, passwords, LoginEncryptedPassword, session cookies and router secrets.

- For payment reconciliation, keep Collected Bills, Webhook Payments and Paybill Payments as distinct source types until stable transaction identity and provider reconciliation rules are confirmed.

- Webhook security must verify signature/HMAC where supported, timestamp tolerance, replay protection, source authenticity, amount/reference consistency and idempotency. These are requirements, not claims of existing implementation.

- Use bounded polling, pagination, backoff, retry limits, observability, UTC timestamps plus explicit local timezone display, and rate-limit awareness.

- Use synthetic test data and test environments. Never use production write endpoints for integration tests.

## 15. Remaining audit work and project roadmap

## 16. Resume point and instructions to Google AI Studio

Resume Point: Start with complete Master Document + Repository Reconciliation. Do not restart Invoice or Daily Bill Collection audit. The next work should be the next genuinely incomplete Billing/panel module after verifying the current repository and source documents. If no exact next Billing page is discoverable, report the ambiguity and propose the next read-only audit target without inventing it.

### 16.1 Required AI Studio execution sequence

1. Read this entire file before acting. Then inspect the repository and all other supplied audit files. This document is a handover index, not a replacement for raw evidence or source code.

1. Create a Master Status Board with separate columns for AUDIT, API EVIDENCE, IMPLEMENTATION, TESTING and PRODUCTION VERIFICATION.

1. Reconcile every historical finding with the current repository. Mark stale, conflicting, missing or unverifiable details explicitly.

1. Do not repeat completed audits unless a documented evidence gap or new source requires it.

1. Do not make production changes. Start with read-only inspection, architecture and a prioritized implementation plan.

1. Before editing files, show the exact file list, intended changes, dependencies and rollback approach. Do not edit secrets or production configuration.

1. Implement only when source contracts are verified and the task is safe. Run builds/tests and report exact logs/results. Never label code VERIFIED merely because it compiles.

1. Do not deploy, publish, synchronize live data, execute payments or change router/panel state without a separate explicit approval.

### 16.2 Required status report format

## 17. Source documents and provenance

Primary historical source: ROCKET_ISP_ECOSYSTEM_MASTER_AUDIT_HANDOVER_2026-12-08.docx (6 pages, 271 extracted lines). The PDF copy exists but DOCX was the preferred readable source.

Daily Bill Collection source: ROCKET_ISP_DAILY_BILL_COLLECTION_AUDIT_ADDENDUM_2026-12-09.docx (6 pages). Duplicate library copies were present; content was treated as the same addendum.

Additional project history: prior user-provided repository audit, cloud backend/deployment discussions, Android feature requirements and MikroTik traffic requirements. These are identified as historical/user-provided requirements where not independently verified.

This consolidated file does not include raw browser HAR exports, complete cURL requests, actual source code, secrets, customer records, full screenshots or vendor API documentation. AI Studio must inspect the connected repository and supplied original documents for details not reproduced here.

## 18. Final conclusion

This is the single consolidated handover for the entire Rocket ISP Ecosystem as of 09 December 2026. It preserves the historical panel audit, Invoice evidence, Daily Bill Collection evidence, Android app scope, cloud/backend history, MikroTik requirements, security rules and next work plan.

The ecosystem is NOT declared complete. Panel audit is partial; several modules and API contracts remain unverified; backend and Android implementation must be confirmed from the live repository; production deployment and end-to-end integration are not proven by the available evidence.

The controlling principle is continuity without fabrication: preserve prior work, verify the current code, document unknowns, implement safely, test with synthetic data and obtain separate approval before any production-changing operation.

| Document purpose | Scope | Authority |

| --- | --- | --- |

| Single uploadable reference for Google AI Studio to continue the existing project. | Panel audit, API evidence, Android apps, cloud backend, Firebase, CI/CD, MikroTik, risks and remaining work. | Historical audit DOCX + Daily Bill Collection Addendum + user-provided project history summarized in this handover. |

| Area | Current evidence-based status | Important limitation |

| --- | --- | --- |

| Panel UI/API audit | PARTIAL. Several modules and screens documented; Invoice and Daily Bill Collection have captured evidence. | Not every module, dropdown, action, role or endpoint is audited. |

| Rocket Cloud Backend | Project architecture and deployment plan discussed; repository has a /cloud-backend TypeScript/Express/Firebase Functions v2 component. | Do not assume deployment, production integration or all APIs are complete. |

| Rocket ISP Manager | Existing Android module :app; package/application identity previously reported as com.rocketisp.manager (audit also noted namespace com.example). | Current source/build state must be inspected; do not infer working integration from project plans. |

| Rocket Care | Existing Android module :customerapp; applicationId previously reported as com.rocketisp.customer. | Current source/build/test state must be inspected. |

| Firebase / Cloud Connect | Cloud Connect, persistent auth and Firestore design were planned/discussed. | Production backend activation and end-to-end verification are not established by the available audit. |

| CI/CD and signing | GitHub Actions workflow and release-signing topics were discussed. | Successful production deployment/release signing must be independently verified. |

| MikroTik | Network-side traffic and PPPoE integration are requirements. | Actual supported router protocol, credentials, permissions and telemetry source are UNKNOWN. |

| Production changes | No production changes are recorded as completed in these audits. | Maintain read-only policy unless a separate explicit approval is provided. |

| Label | Meaning |

| --- | --- |

| OBSERVED | Directly visible in UI or captured request/response. |

| USER-PROVIDED | Supplied by the user, not independently verified by the assistant. |

| INFERENCE | Reasoned interpretation, not confirmed by backend code or vendor documentation. |

| UNKNOWN | Not enough evidence to determine. |

| NOT AUDITED | Not examined yet. |

| IMPLEMENTED | Code exists in the repository; this alone does not mean tested. |

| VERIFIED | Tested with evidence in the stated environment; production verification requires explicit proof. |

| Component | Known location / identity | Status / notes |

| --- | --- | --- |

| Android monorepo | Root Gradle settings.gradle.kts includes :app and :customerapp | USER-PROVIDED / prior repository audit summary; inspect current branch before edits. |

| Rocket ISP Manager | :app; applicationId com.rocketisp.manager; audit also noted namespace com.example | Admin app. Preserve existing features. |

| Rocket Care | :customerapp; applicationId com.rocketisp.customer | Customer app. Keep admin data isolated. |

| Cloud backend | /cloud-backend; TypeScript / Express / Firebase Functions v2; region asia-southeast1 previously specified | Inspect exact functions, routes, dependencies and deploy config. |

| Panel | rocketinternet.ispdigital.cloud | Existing third-party panel. Vendor-supported API contract not supplied. |

| GitHub | User-provided account/repository context: sln247 | Inspect repository permissions, branches, workflows and actual files; never expose secrets. |

| Top-level module | Known submenu / screens | Audit state |

| --- | --- | --- |

| Dashboard | Dashboard metrics | Navigation OBSERVED; detailed metrics NOT AUDITED. |

| Configuration | Zone, Package, District, Upazila, Department, Designation, Sub Zone, Box, Device | Navigation OBSERVED; field-level CRUD, dependencies and permissions NOT AUDITED. |

| MikroTik Client | Client table, importable clients, Excel operations | Partially audited; see section 3. |

| Employee | Employee module | Navigation OBSERVED; permissions and details NOT AUDITED. |

| Client | Client List, Add Client, Left Clients, Scheduler, Change Request, Portal Manage | Partially audited; see sections 4-8. |

| Billing | Billing List, Invoice, Daily Bill Collection | Partially audited; see section 9. |

| Monitoring | Monitoring module | Navigation OBSERVED; internals NOT AUDITED. |

| Client Support | Support module | Navigation OBSERVED; internals NOT AUDITED. |

| Report | Report module | Navigation OBSERVED; internals NOT AUDITED. |

| System | System module | Navigation OBSERVED; internals NOT AUDITED. |

| Fund History | Fund History module | Navigation OBSERVED; internals NOT AUDITED. |

| Tutorials | Tutorials module | Navigation OBSERVED; internals NOT AUDITED. |

| Release | Release; panel v8.2.4 observed historically | Navigation OBSERVED; release API/workflow NOT AUDITED. |

| Tab | Observed fields / contents |

| --- | --- |

| Service Information | Package, Joining Date, Server, Customer Status, Profile, Client Type, Billing Start Month, Username/IP, Expire Date, Password, Monthly Bill, Balance Due, Connection Type, Note/Remark. |

| Personal Information | Date of Birth, NID, Registration/SignUp Form No., Email, Gender, Occupation, Mobile No., Phone Number, Facebook, Present Address, District, Upazila, Road Number, House Number. |

| Generated & Updated Bill/Invoices | Date, Billing Month, Package, Speed, Bill Amount, Action; expanded fields: Updated Bill, Reason/Note, Action Property, Process By. “System Generated” was a sample label only. |

| Received Bill History | Receive Date, Received By, PaymentInfo, Created By, Note/Remark, Discount, Received Bill, Total Bill, Action; summary totals, Generated Bill, Balance Due. |

| Customer Change Log | C.Code, UserName, Password, Name, Mobile, Service, Remarks, B.Status, M.Status, Server, Speed, Package, Protocol, Conn.Type, Cus.Type, M.Bill, Ex.Date, E.Date, Zone, SubZone, Box, ChangedBy, ChangedDate. |

| Enable/Disable Log | C.Code, UserName, Password, Name, Mobile, Remarks, M.Status, ChangedBy, ChangedDate. |

| Section | Observed fields |

| --- | --- |

| Client Information | Client Name (required), Mobile Number (required), Phone Number, Date of Birth, Email, Facebook ID Link, Gender, Occupation, District, Upazila, Profile Picture, Road Number, House Number, Address, Remarks/Note, NID/Birth Certificate No. (required), NID/Birth Certificate Picture, Registration Form No., Registration Form Picture. |

| Network & Product Info | Server, Protocol Type, Profile, Zone (required), Sub Zone, Box, Connection Type (required), Cable Required in Metre, Fiber Code, Number of Core, Core Color, Device, Device MAC/Serial No., Vendor, Purchase Date. |

| Service Information | Package (required), Activation Days, Per Day Charge, Creditable Amount, Validity To Date, Auto Renewal, Username/IP (required), Password (required), Billing Start Month, Monthly Bill (required), Client Code (required), Client Type (required), Billing Status (required), Expire Date (required), Joining Date (No Relation in Billing). |

| API | Evidence / response | Safety and limitation |

| --- | --- | --- |

| GET /MacResellerBilling/GetBillingListOtherData | HTTP 200. Aggregates: TotalActiveClinetForBilling=52; TotalPaidClient=0; TotalUnpaidClient=52; PaidAmount=0; DueAmount=116550.00; MonthlyGeneratedBill=0; TotalAdvancedBill=0; MonthlyBill=0. | API-reported aggregates only; not independently reconciled to financial ledger. |

| GET /MacResellerBilling/PrepaidMACClientsRemainingDaysFixerandRechargeLogFixerAsync | HTTP 200; sucMessage and errMessage empty strings. | Endpoint name suggests fixer/maintenance. Side effects unknown. Never replay/resend/manual call. |

| GET /generic/CrmValidityCheck | HTTP 200; selected response fields: Eligible=true, PaymentStatus=Unpaid, IsAdmin=false, NextPaymetDueDateString=21 Dec 2026. | Shared endpoint also seen in Scheduler, Change Request and Daily Bill Collection. Not a full billing ledger. |

| GET /MacResellerBilling/AjaxMacClientBillList?... | HTTP 200; sEcho=1, iTotalRecords=52, iTotalDisplayRecords=52, aaData 52 rows. | Detailed billing response. User/customer values omitted from this handover. |

| GET /MACResellerInvoice/GetAjaxInvoice?paymentStatus=&zoneId=&serverId=&billingDateFrom=&billingDateTo=&_=1 | USER-PROVIDED URL and JSON; HTTP status not independently confirmed. sEcho=0; iTotalRecords=52; iTotalDisplayRecords=52; data 52 rows. | Shorter response than AjaxMacClientBillList; semantic difference remains INFERENCE, not backend-confirmed. |

| Tab | UI controls and filters | Table columns |

| --- | --- | --- |

| Collected Bills | Generate PDF/CSV; Delete Selected Transaction; Approve Selected Transaction; Receive Bill. Filters: Username, From Date, To Date, Received By, Approved By, Created By, Transaction Status, Search, Show Entries. | Date, C.Code, User Name, Name, Mobile No., Note/Remarks, M.Bill, Received, VAT, Discount, Balance Due, Received By, Approved By, Created By, Action. |

| Webhook Payments | Generate PDF/CSV; From Date, To Date, Payment Status, Payment From, Show Entries, Search. | Tran.Date, Trxn.ID, From Wallet, Amount, Trxn.Status, Trxn.Ref., TimeStamp, TypeFor, Status, UpdateBy, UpdatedOn, Action. |

| Paybill Payments | Generate PDF/CSV; From Date, To Date, Payment Status, Payment From, Show Entries, Search. | Tran.Date, Trxn.ID, From Wallet, Amount, PaymentStatus, Ref/Code, TimeStamp, ForType, Status, UpdateBy, UpdatedOn, Action. |

| Captured endpoint | Request / response | Status and safety |

| --- | --- | --- |

| GET /generic/CrmValidityCheck | Shared endpoint. Fields included Eligible=true, PaymentStatus=Unpaid, IsAdmin=false, NextPaymetDueDateString=21 Dec 2026; other private fields omitted. | HTTP 200 in user capture; shared across modules. |

| GET /MacResellerBilling/MonthlyBillGenerationAsync | Response body true. | HTTP 200 in user capture. Potentially state-changing despite GET. Exact trigger/side effect unknown. Never call/replay/resend. |

| GET /MACResellerDailyBill/AjaxDailyBill | Query: draw=1, start=0, length=100, id=0, fromDateString=09-12-2026, toDateString=09-12-2026, empHeaderId=, createdBy=, approvedById=, transStatus= plus DataTables metadata. Response sEcho=1, iTotalRecords=0, iTotalDisplayRecords=0, data=[]. | HTTP 200 in user capture. Likely Collected Bills listing; exact trigger is inference. Column metadata: CreationTime, CustomerId, UserName, CustomerName, MobileNumber, Description, MonthlyBill, ReceiveAmount, VatAmount, DiscountAmount, BalanceDue, ReceivedBy, ApprovedBy, CreatedBy; numeric columns 14/15 UNKNOWN. |

| POST /MACResellerDailyBill/GetCustomerOtherData/ | Request body empty string ''; response body empty string ''. | HTTP 200 in user capture. Purpose, UI trigger and side-effect risk UNKNOWN. Do not replay/resend. |

| GET /MACResellerDailyBill/WebhookPaymentNotifications | Query: draw=1, start=0, length=50, fromDateString=09-12-2026, toDateString=09-12-2026, statusId=, transTypeId= plus DataTables metadata. Response sEcho=1, iTotalRecords=0, iTotalDisplayRecords=0, aaData=[]. | Individual HTTP status not separately confirmed. Column mapping: CreatedOn, TrxId, FromWallet, Amount, TrxStatus, TrxRef, NotiTimeStamp, numeric 7/8 UNKNOWN, UpdateBy, UpdatedDate, numeric 11 UNKNOWN. |

| GET /MACResellerDailyBill/PaybillPaymentTransactions | Query: draw=1, start=0, length=50, fromDateString=09-12-2026, toDateString=09-12-2026, statusId=, transTypeId= plus DataTables metadata. Response sEcho=0, iTotalRecords=0, iTotalDisplayRecords=0, aaData=[]. | Individual HTTP status not separately confirmed. Column mapping: CreatedOn, TrxID, DebitMSISDN, Amount, TransactionStatus, numeric 5 UNKNOWN, TimeStamp, TypeFor, numeric 8 UNKNOWN, UpdateBy, UpdateDate, numeric 11 UNKNOWN. |

| Endpoint | Method | Observed context | Disposition |

| --- | --- | --- | --- |

| /generic/CrmValidityCheck | GET | Shared status/eligibility response in Scheduler, Change Request, Invoice and Daily Bill Collection. | Candidate read path; do not treat as billing ledger. Minimize fields. |

| /MACResellerClientScheduler/AjaxCustomerScheduler | GET | Scheduler listing; query URL truncated. | Candidate read path; exact schema/auth/permissions incomplete. |

| /MACResellerClientChangeRequest/AjaxChangeRequests | GET | Change Request listing; query URL truncated. | Candidate read path; exact schema/auth/permissions incomplete. |

| /MacResellerBilling/GetBillingListOtherData | GET | Invoice/Billing aggregate data. | Candidate read path; reconcile aggregate semantics. |

| /MacResellerBilling/PrepaidMACClientsRemainingDaysFixerandRechargeLogFixerAsync | GET | Fixer/recharge-log endpoint; empty messages. | BLOCK from integration until vendor confirms behavior; never replay. |

| /MacResellerBilling/AjaxMacClientBillList | GET | Detailed billing list; 52 rows in captured snapshot. | Candidate read path; sensitive fields need minimization. |

| /MACResellerInvoice/GetAjaxInvoice | GET | Invoice rows; 52 rows in user-provided response. | Candidate read path; HTTP status not independently confirmed. |

| /MacResellerBilling/MonthlyBillGenerationAsync | GET | Daily Bill Collection page load capture; body true. | POTENTIALLY STATE-CHANGING. Never invoke/replay/resend. |

| /MACResellerDailyBill/AjaxDailyBill | GET | Collected Bills listing candidate. | Candidate read path; column indexes 14/15 unresolved. |

| /MACResellerDailyBill/GetCustomerOtherData/ | POST | Empty body and empty response. | BLOCK pending purpose, body contract and side-effect analysis. |

| /MACResellerDailyBill/WebhookPaymentNotifications | GET | Webhook transaction listing candidate. | Candidate read path; status values and numeric columns unresolved. |

| /MACResellerDailyBill/PaybillPaymentTransactions | GET | Paybill transaction listing candidate. | Candidate read path; status values and numeric columns unresolved. |

| Priority | Workstream | Remaining work | Exit criteria |

| --- | --- | --- | --- |

| P0 | Master reconciliation | Inspect all available audit docs, current Git branch, source files and workflow state; reconcile conflicts and stale assumptions. | One evidence-linked status board; no unsupported claims. |

| P1 | Panel audit | Complete Configuration, Dashboard, Employee, Monitoring, Client Support, Report, System, Fund History, Tutorials, Release; finish field-level Client, Left Clients/reactivation, Scheduler, Change Request and Portal Manage gaps. | UI/API/permissions/side-effect evidence for each in-scope page. |

| P1 | Billing | Complete missing Billing List and Invoice UI field detail where source evidence is absent; investigate remaining billing screens; vendor-confirm payment semantics. | Billing API inventory and lifecycle verified without production writes. |

| P1 | Vendor contract | Obtain official API docs, auth method, roles, status dictionaries, webhook docs, rate limits, supported router interface and write semantics from vendor. | Written/official contract or clearly marked blocked dependencies. |

| P1 | Backend | Inspect existing functions/routes/rules; map existing collections; implement only verified read services and secure data projection. | Unit/integration tests pass using synthetic data; security review. |

| P1 | Cloud Connect | Verify auth persistence, account linking/switching, token refresh, cross-device behavior, Firestore rules and health endpoint. | Repeatable end-to-end test in non-production environment. |

| P1 | MikroTik | Confirm router version/protocol/credentials and read-only telemetry path; map sessions to customers. | Read-only telemetry validated against router UI/API. |

| P2 | Android Admin | Inspect :app; implement verified backend screens/services without removing working features. | Build and tests pass; manual QA documented. |

| P2 | Android Customer | Inspect :customerapp; implement customer-scoped data and notices/support/usage as authorized. | Authorization tests prove tenant/customer isolation. |

| P2 | CI/CD & signing | Inspect workflow, secrets, build variants, keystore handling, artifact retention and release process. | Debug/release builds reproducible; signing secret never committed. |

| P3 | Release readiness | Backup, staged rollout plan, rollback, monitoring, operational runbook. | Separate explicit production deployment approval and post-deploy checks. |

| Field | Required content |

| --- | --- |

| Previously completed | Only findings supported by historical evidence. |

| Newly verified | Evidence, file path, API capture or test proving the result. |

| Newly implemented | Exact files changed and code behavior. |

| Tests | Commands, environment, pass/fail and limitations. |

| Security | PII exposure, authorization, secrets, side effects, unresolved risks. |

| Not completed | Explicit blockers and UNKNOWN/NOT AUDITED items. |

| Next Resume Point | One exact next task and prerequisites. |