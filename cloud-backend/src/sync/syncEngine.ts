import crypto from "node:crypto";
import { syncHealth } from "./syncHealth";
import { FieldValue, Firestore } from "firebase-admin/firestore";
import { Messaging } from "firebase-admin/messaging";
import {
  assertSafePanelUrl,
  decryptVaultSecret,
  encryptVaultSecret,
  sha256Hex,
} from "../crypto/vault";
import {
  AccountStatus,
  classifyMonitoringStatus,
  IspPanelClient,
  MonitoringSnapshotDiagnostics,
  normalizeStoredAccountStatus,
  PanelCredentials,
  PanelDiagnosticError,
  PanelEndpointDiscovery,
  PanelMonitoringRow,
  PanelSubscriberRow,
  reconcileSubscribersAndMonitoring,
  SerializedPanelSession,
} from "../panel/ispPanelClient";

export type CloudConnectLifecycleState =
  | "NOT_CONNECTED"
  | "AUTH_REQUIRED"
  | "AUTHENTICATED"
  | "SYNCING"
  | "CONNECTED"
  | "DEGRADED"
  | "SESSION_EXPIRED";

export type CloudDataHealth = "HEALTHY" | "DEGRADED" | "UNAUTHENTICATED";

export function formatCloudConnectStateLabel(state: CloudConnectLifecycleState): string {
  switch (state) {
    case "NOT_CONNECTED":
      return "Not Connected";
    case "AUTH_REQUIRED":
      return "Authentication Required";
    case "AUTHENTICATED":
      return "Authenticated";
    case "SYNCING":
      return "Syncing";
    case "CONNECTED":
      return "Connected";
    case "DEGRADED":
      return "Degraded";
    case "SESSION_EXPIRED":
      return "Session Expired";
  }
}

export const SCHEDULER_LOCK_COLLECTION = "system_locks";
export const SCHEDULER_LOCK_DOC_ID = "cloud_sync_scheduler";
export const SCHEDULER_LOCK_TTL_MS = 4 * 60 * 1000;

export function isBackgroundSchedulerEnabled(env: NodeJS.ProcessEnv = process.env): boolean {
  const raw = String(env.ENABLE_BACKGROUND_SYNC_SCHEDULER ?? "").trim().toLowerCase();
  if (raw === "false" || raw === "0" || raw === "no") return false;
  return true;
}

export function isFirebaseSchedulerEnabled(env: NodeJS.ProcessEnv = process.env): boolean {
  const raw = String(env.ENABLE_FIREBASE_SCHEDULED_SYNC ?? "").trim().toLowerCase();
  return raw === "true" || raw === "1" || raw === "yes";
}

/**
 * Extracts strictly structured, non-PII tokens from monitoringNote for unauthenticated /health.
 * Never emits raw HTML excerpts, query strings, cookies, tokens, credentials, or subscriber data.
 */
export function sanitizeMonitoringHealthNote(rawNote: string | undefined | null): string {
  const note = String(rawNote || "");
  if (!note) return "";
  const tokens: string[] = [];
  const resellerMatch = note.match(/macResellerId=(missing|invalid)/i);
  if (resellerMatch) tokens.push(`macResellerId=${resellerMatch[1].toLowerCase()}`);
  const httpMatch = note.match(/HTTP\s+(\d{3})/i);
  if (httpMatch) tokens.push(`HTTP ${httpMatch[1]}`);
  const paramsMatch = note.match(/params=([a-z_]+\/[a-z_]+\/[a-z_]+)/i);
  if (paramsMatch) tokens.push(`params=${paramsMatch[1]}`);
  const pathMatch = note.match(/(\/MACResellerMonitoring\/[A-Za-z0-9_\/]{1,60})/i);
  if (pathMatch) tokens.push(`path=${pathMatch[1]}`);
  return tokens.join(" ");
}

export interface ConflictMergeInput {
  existingMonitoringUpdatedAtMs?: number;
  incomingMonitoringUpdatedAtMs?: number;
  existingRxRate?: string;
  incomingRxRate?: string;
}

export function shouldAcceptMonitoringUpdate(input: ConflictMergeInput): boolean {
  const existingTs = input.existingMonitoringUpdatedAtMs || 0;
  const incomingTs = input.incomingMonitoringUpdatedAtMs || 0;
  if (incomingTs <= 0) return false;
  return incomingTs >= existingTs;
}

export function isPanelSessionExpiredError(err: unknown): boolean {
  if (err instanceof PanelDiagnosticError) {
    if (err.code === "SESSION_EXPIRED") return true;
    if (
      err.code === "SESSION_COOKIE_FAILED" &&
      err.failedStep !== "LOGIN_POST" &&
      err.failedStep !== "SESSION_COOKIE_CHECK"
    ) {
      return true;
    }
  }
  const msg = (err instanceof Error ? err.message : String(err || "")).toLowerCase();
  return (
    msg.includes("session expired") ||
    msg.includes("session_expired") ||
    msg.includes("auto logout") ||
    msg.includes("logged out") ||
    msg.includes("re-authentication required")
  );
}

export function isPanelAuthError(err: unknown): boolean {
  if (isPanelSessionExpiredError(err)) return true;
  if (err instanceof PanelDiagnosticError) {
    return (
      err.code === "INVALID_CREDENTIALS" ||
      err.code === "CSRF_VALIDATION_FAILED" ||
      err.code === "SESSION_COOKIE_FAILED" ||
      err.code === "SESSION_EXPIRED" ||
      err.code === "LOGIN_FORM_MISMATCH"
    );
  }
  const msg = (err instanceof Error ? err.message : String(err || "")).toLowerCase();
  return (
    msg.includes("rejected credentials") ||
    msg.includes("authentication required") ||
    msg.includes("session expired") ||
    msg.includes("invalid credentials") ||
    msg.includes("login failed")
  );
}

export function buildPanelNamespaceId(panelUrl: string, username: string): string {
  const cleanUrl = panelUrl.trim().toLowerCase().replace(/\/+$/, "");
  const cleanUser = username.trim().toLowerCase();
  const suffix = sha256Hex(`${cleanUrl}|${cleanUser}|${Date.now()}`).slice(0, 10);
  const hostSlug = new URL(cleanUrl).host
    .replace(/[^a-z0-9]+/g, "_")
    .replace(/^_+|_+$/g, "")
    .slice(0, 18);
  return `pnl_${hostSlug}_${suffix}`;
}

export interface SyncSnapshotDiagnostics {
  expectedPages: number;
  pagesFetched: number;
  expectedTotalEntries: number;
  rowsParsed: number;
  uniqueSubscribers: number;
  rejectedRows: number;
  duplicateRows: number;
  headerFound: boolean;
  usedAjaxFallback: boolean;
  panelBatchCount: number;
  globalBatchCount: number;
  monitoringPagesFetched: number;
  lastSuccessfulSnapshotAtMs: number;
  monitoringDiagnostics?: MonitoringSnapshotDiagnostics;
  endpointDiscovery?: PanelEndpointDiscovery;
}

export interface ResolvedClaimToken {
  claimToken: string;
  hasExistingValidToken: boolean;
}

/**
 * Resolves a subscriber's claimToken without falling back to any shared default password.
 * Existing valid 64-hex claim tokens are preserved verbatim for backward compatibility.
 * Subscribers without a valid token receive a cryptographically random 64-hex placeholder
 * (no subscriber_claims entry is created until an admin provisions a per-subscriber password).
 */
export function resolveSubscriberClaimToken(existingClaimTokenRaw: unknown): ResolvedClaimToken {
  const existingClaimToken = String(existingClaimTokenRaw ?? "").trim();
  if (/^[a-f0-9]{64}$/.test(existingClaimToken)) {
    return { claimToken: existingClaimToken, hasExistingValidToken: true };
  }
  return {
    claimToken: crypto.randomBytes(32).toString("hex"),
    hasExistingValidToken: false,
  };
}

export interface ClaimProvisioningSummary {
  preservedExisting: number;
  pendingAdminProvision: number;
}

export interface SyncPanelResult {
  syncedCount: number;
  onlineCount: number;
  offlineCount: number;
  unknownCount: number;
  totalMonitored: number;
  unmonitoredCount: number;
  accountActiveCount?: number;
  accountDueCount?: number;
  accountSuspendedCount?: number;
  accountExpiredCount?: number;
  accountUnknownCount?: number;
  monitoringComplete: boolean;
  completenessReason: string;
  /** Short, credential-free note from the panel client about why monitoring was incomplete. */
  monitoringNote?: string;
  claimProvisioning?: ClaimProvisioningSummary;
  snapshotDiagnostics: SyncSnapshotDiagnostics;
}

export class CloudSyncEngine {
  private readonly inFlightPanelSyncs = new Map<string, Promise<SyncPanelResult>>();
  private scheduledSyncInFlight = false;

  constructor(
    private readonly db: Firestore,
    private readonly messaging: Messaging | null = null,
    private readonly panelClient: IspPanelClient = new IspPanelClient()
  ) {}

  isSyncInFlight(userId: string, panelId: string): boolean {
    if (!userId || !panelId) return false;
    return this.inFlightPanelSyncs.has(`${userId}:${panelId}`);
  }

  async connectOrReplacePanel(params: {
    userId: string;
    email: string;
    displayName: string;
    panelName: string;
    panelUrl: string;
    username: string;
    password: string;
    apiKey?: string;
  }): Promise<{
    panelId: string;
    archivedPanelIds: string[];
    verificationMessage: string;
    connectionStatus: "CONNECTED" | "AUTH_REQUIRED";
    cloudConnectState: CloudConnectLifecycleState;
    cloudConnectStateLabel: string;
    dataHealth: CloudDataHealth;
    initialSyncStatus: "SYNCED" | "PARTIAL" | "FAILED" | "AUTH_REQUIRED";
    initialSyncError: string;
    syncedCount: number;
    onlineCount: number;
    offlineCount: number;
    unknownCount: number;
    totalMonitored: number;
    unmonitoredCount: number;
  }> {
    const parsedUrl = assertSafePanelUrl(params.panelUrl);
    const cleanUrl = `${parsedUrl.protocol}//${parsedUrl.host}`;
    const creds: PanelCredentials = {
      panelUrl: cleanUrl,
      username: params.username.trim(),
      password: params.password,
      apiKey: params.apiKey?.trim() || undefined,
    };

    // CRITICAL RULE: Authentication MUST succeed BEFORE switching/archiving active panel or storing authenticated state.
    const clientWithSession = this.panelClient as IspPanelClient & {
      verifyAndOpenSession?: (c: PanelCredentials) => Promise<{
        verification: Awaited<ReturnType<IspPanelClient["verifyAndProbe"]>>;
        session: SerializedPanelSession;
      }>;
    };
    let probe: Awaited<ReturnType<IspPanelClient["verifyAndProbe"]>>;
    let initialSession: SerializedPanelSession | null = null;
    if (typeof clientWithSession.verifyAndOpenSession === "function") {
      const opened = await clientWithSession.verifyAndOpenSession(creds);
      probe = opened.verification;
      initialSession = opened.session;
    } else {
      probe = await this.panelClient.verifyAndProbe(creds);
    }

    const accountRef = this.db.collection("cloud_accounts").doc(params.userId);
    const accountSnap = await accountRef.get();
    const allPanelsSnap = await accountRef.collection("panels").get();
    const existingPanels = allPanelsSnap.docs.filter((doc) => {
      const st = String(doc.get("status") || "");
      return st === "ACTIVE" || st === "AUTH_REQUIRED";
    });

    const nowMs = Date.now();
    const archivedPanelIds: string[] = [];

    // Backup & archive any previously active/auth-required panels cleanly without deleting history.
    for (const prevDoc of existingPanels) {
      const prevId = prevDoc.id;
      archivedPanelIds.push(prevId);
      await this.createBackupSnapshot({
        userId: params.userId,
        panelId: prevId,
        backupType: "PRE_PANEL_SWITCH",
        reason: `Pre-switch backup before activating ${cleanUrl}`,
      });
      await prevDoc.ref.update({
        status: "ARCHIVED",
        archivedAtMs: nowMs,
        updatedAt: FieldValue.serverTimestamp(),
      });
    }

    const newPanelId = buildPanelNamespaceId(cleanUrl, creds.username);
    const encryptedPayload = encryptVaultSecret(JSON.stringify(creds));
    const encryptedSessionPayload = initialSession
      ? encryptVaultSecret(JSON.stringify(initialSession))
      : "";

    const batch = this.db.batch();
    batch.set(
      this.db
        .collection("server_vault")
        .doc(params.userId)
        .collection("panels")
        .doc(newPanelId),
      {
        panelId: newPanelId,
        userId: params.userId,
        encryptedCredentials: encryptedPayload,
        ...(encryptedSessionPayload
          ? {
              encryptedSession: encryptedSessionPayload,
              sessionState: "ACTIVE",
              sessionEstablishedAtMs: initialSession?.establishedAtMs || nowMs,
              lastSessionValidatedAtMs: initialSession?.lastValidatedAtMs || nowMs,
            }
          : {
              sessionState: "NONE",
            }),
        updatedAt: FieldValue.serverTimestamp(),
      }
    );

    batch.set(accountRef.collection("panels").doc(newPanelId), {
      panelId: newPanelId,
      userId: params.userId,
      panelName: params.panelName.trim().slice(0, 80) || parsedUrl.host,
      panelUrl: cleanUrl,
      panelUsername: creds.username.slice(0, 120),
      status: "ACTIVE",
      credentialStatus: "VAULT_ENCRYPTED",
      cloudConnectState: "AUTHENTICATED",
      dataHealth: "UNAUTHENTICATED",
      sessionState: initialSession ? "ACTIVE" : "NONE",
      hasEncryptedSession: Boolean(initialSession),
      sessionEstablishedAtMs: initialSession ? initialSession.establishedAtMs : 0,
      lastSessionValidatedAtMs: initialSession ? initialSession.lastValidatedAtMs : 0,
      lastSuccessfulConnectionMs: nowMs,
      lastSyncAtMs: 0,
      lastSyncError: "",
      subscriberCount: probe.clientCount,
      onlineCount: probe.onlineCount,
      offlineCount: probe.offlineCount,
      unknownCount: probe.unknownCount ?? 0,
      totalMonitored: probe.totalMonitored ?? (probe.onlineCount + probe.offlineCount + (probe.unknownCount ?? 0)),
      unmonitoredCount: Math.max(0, probe.clientCount - (probe.totalMonitored ?? (probe.onlineCount + probe.offlineCount))),
      monitoringComplete: probe.monitoringComplete !== false,
      archivedAtMs: 0,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    if (!accountSnap.exists) {
      batch.set(accountRef, {
        userId: params.userId,
        email: params.email,
        displayName: params.displayName || params.email,
        role: "ADMIN",
        activePanelId: newPanelId,
        syncStatus: "CONNECTED",
        connectionStatus: "CONNECTED",
        cloudConnectState: "AUTHENTICATED",
        dataHealth: "UNAUTHENTICATED",
        sessionState: initialSession ? "ACTIVE" : "NONE",
        lastSyncStatus: "SYNCING",
        syncErrorMessage: "",
        lastSyncAtMs: 0,
        lastBackupAtMs: 0,
        autoBackupEnabled: true,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
    } else {
      batch.update(accountRef, {
        activePanelId: newPanelId,
        syncStatus: "CONNECTED",
        connectionStatus: "CONNECTED",
        cloudConnectState: "AUTHENTICATED",
        dataHealth: "UNAUTHENTICATED",
        sessionState: initialSession ? "ACTIVE" : "NONE",
        lastSyncStatus: "SYNCING",
        syncErrorMessage: "",
        updatedAt: FieldValue.serverTimestamp(),
      });
    }

    const logId = `log_${nowMs}`;
    batch.set(accountRef.collection("sync_logs").doc(logId), {
      logId,
      userId: params.userId,
      panelId: newPanelId,
      eventType: archivedPanelIds.length > 0 ? "PANEL_REPLACED" : "PANEL_CONNECTED",
      status: "SUCCESS",
      syncedCount: probe.clientCount,
      onlineCount: probe.onlineCount,
      offlineCount: probe.offlineCount,
      message: probe.message,
      source: "CLOUD_BACKEND",
      timestampMs: nowMs,
      createdAt: FieldValue.serverTimestamp(),
    });

    await batch.commit();

    // Perform initial server-side sync independently so sync errors never erase a valid panel connection or vault entry.
    let connectionStatus: "CONNECTED" | "AUTH_REQUIRED" = "CONNECTED";
    let cloudConnectState: CloudConnectLifecycleState = "CONNECTED";
    let dataHealth: CloudDataHealth = "HEALTHY";
    let initialSyncStatus: "SYNCED" | "PARTIAL" | "FAILED" | "AUTH_REQUIRED" = "SYNCED";
    let initialSyncError = "";
    let syncedCount = probe.clientCount;
    let onlineCount = probe.onlineCount;
    let offlineCount = probe.offlineCount;
    let unknownCount = probe.unknownCount ?? 0;
    let totalMonitored = probe.totalMonitored ?? (onlineCount + offlineCount + unknownCount);
    let unmonitoredCount = Math.max(0, syncedCount - totalMonitored);

    try {
      const syncOutcome = await this.syncPanelWithRetry(
        params.userId,
        newPanelId,
        "CLOUD_CONNECT_INIT",
        2
      );
      syncedCount = syncOutcome.syncedCount;
      onlineCount = syncOutcome.onlineCount;
      offlineCount = syncOutcome.offlineCount;
      unknownCount = syncOutcome.unknownCount;
      totalMonitored = syncOutcome.totalMonitored;
      unmonitoredCount = syncOutcome.unmonitoredCount;
      if (!syncOutcome.monitoringComplete || syncedCount <= 0) {
        initialSyncStatus = "PARTIAL";
        cloudConnectState = "DEGRADED";
        dataHealth = "DEGRADED";
        initialSyncError = (
          syncOutcome.monitoringNote ||
          syncOutcome.completenessReason ||
          "Initial sync completed partially."
        ).slice(0, 300);
      }
    } catch (syncErr) {
      initialSyncError = (
        syncErr instanceof Error ? syncErr.message : String(syncErr || "Initial cloud sync failed")
      ).slice(0, 300);
      if (isPanelSessionExpiredError(syncErr)) {
        connectionStatus = "AUTH_REQUIRED";
        cloudConnectState = "SESSION_EXPIRED";
        dataHealth = "UNAUTHENTICATED";
        initialSyncStatus = "AUTH_REQUIRED";
      } else if (isPanelAuthError(syncErr)) {
        connectionStatus = "AUTH_REQUIRED";
        cloudConnectState = "AUTH_REQUIRED";
        dataHealth = "UNAUTHENTICATED";
        initialSyncStatus = "AUTH_REQUIRED";
      } else {
        connectionStatus = "CONNECTED";
        cloudConnectState = "DEGRADED";
        dataHealth = "DEGRADED";
        initialSyncStatus = "FAILED";
      }
    }

    return {
      panelId: newPanelId,
      archivedPanelIds,
      verificationMessage: probe.message,
      connectionStatus,
      cloudConnectState,
      cloudConnectStateLabel: formatCloudConnectStateLabel(cloudConnectState),
      dataHealth,
      initialSyncStatus,
      initialSyncError,
      syncedCount,
      onlineCount,
      offlineCount,
      unknownCount,
      totalMonitored,
      unmonitoredCount,
    };
  }

  async syncPanelWithRetry(
    userId: string,
    panelId: string,
    source: string,
    maxAttempts = 3
  ): Promise<SyncPanelResult> {
    const lockKey = `${userId}:${panelId}`;
    const existingInFlight = this.inFlightPanelSyncs.get(lockKey);
    if (existingInFlight) {
      return existingInFlight;
    }

    const syncTask = this.executeSyncPanelWithRetry(userId, panelId, source, maxAttempts);
    this.inFlightPanelSyncs.set(lockKey, syncTask);
    try {
      return await syncTask;
    } finally {
      if (this.inFlightPanelSyncs.get(lockKey) === syncTask) {
        this.inFlightPanelSyncs.delete(lockKey);
      }
    }
  }

  private async executeSyncPanelWithRetry(
    userId: string,
    panelId: string,
    source: string,
    maxAttempts = 3
  ): Promise<SyncPanelResult> {
    let lastError: unknown;
    for (let attempt = 1; attempt <= maxAttempts; attempt += 1) {
      try {
        const result = await this.syncPanelOnce(userId, panelId, source);
        // Secret-free operational log so sync outcomes can be checked in the hosting logs.
        console.log(
          "[cloud-sync]",
          JSON.stringify({
            source,
            attempt,
            ok: true,
            syncedCount: result.syncedCount,
            monitoringComplete: result.monitoringComplete,
            completenessReason: String(result.completenessReason || "").slice(0, 200),
            monitoringNote: result.monitoringNote || "",
            online: result.onlineCount,
            offline: result.offlineCount,
            unknown: result.unknownCount,
            totalMonitored: result.totalMonitored,
            unmonitored: result.unmonitoredCount,
            clientPages: `${result.snapshotDiagnostics.pagesFetched}/${result.snapshotDiagnostics.expectedPages}`,
            rowsParsed: result.snapshotDiagnostics.rowsParsed,
            uniqueSubscribers: result.snapshotDiagnostics.uniqueSubscribers,
            duplicateRows: result.snapshotDiagnostics.duplicateRows,
            monitoringPagesFetched: result.snapshotDiagnostics.monitoringPagesFetched,
            monitoringRecordsTotal:
              result.snapshotDiagnostics.monitoringDiagnostics?.recordsTotal ?? 0,
            monitoringDuplicateRows:
              result.snapshotDiagnostics.monitoringDiagnostics?.duplicateRows ?? 0,
            monitoringMatchedByAlias:
              result.snapshotDiagnostics.monitoringDiagnostics?.matchedByAliasCount ?? 0,
            unmonitoredByStatus:
              result.snapshotDiagnostics.monitoringDiagnostics?.unmonitoredByConnectionStatus ?? null,
            usedAjaxFallback: result.snapshotDiagnostics.usedAjaxFallback,
          })
        );
        return result;
      } catch (err) {
        console.log(
          "[cloud-sync]",
          JSON.stringify({
            source,
            attempt,
            ok: false,
            authError: isPanelAuthError(err),
            error: (err instanceof Error ? err.message : "sync failed").slice(0, 200),
          })
        );
        lastError = err;
        if (isPanelAuthError(err)) {
          break;
        }
        if (attempt < maxAttempts) {
          await new Promise((resolve) => setTimeout(resolve, 1000 * attempt));
        }
      }
    }

    const errMsg =
      lastError instanceof Error ? lastError.message : "Cloud sync failed";
    const nowMs = Date.now();
    const isSessionExpired = isPanelSessionExpiredError(lastError);
    const isAuthFailure = isSessionExpired || isPanelAuthError(lastError);
    const nextCloudConnectState: CloudConnectLifecycleState = isSessionExpired
      ? "SESSION_EXPIRED"
      : isAuthFailure
      ? "AUTH_REQUIRED"
      : "DEGRADED";
    const nextDataHealth: CloudDataHealth = isAuthFailure ? "UNAUTHENTICATED" : "DEGRADED";
    const nextSessionState = isSessionExpired
      ? "EXPIRED"
      : isAuthFailure
      ? "INVALID"
      : "ACTIVE";

    const accountRef = this.db.collection("cloud_accounts").doc(userId);
    const panelRef = accountRef.collection("panels").doc(panelId);

    if (isAuthFailure) {
      const vaultRef = this.db
        .collection("server_vault")
        .doc(userId)
        .collection("panels")
        .doc(panelId);
      const vaultCheck = await vaultRef.get();
      if (vaultCheck.exists) {
        await vaultRef.update({
          encryptedSession: "",
          sessionState: nextSessionState,
          sessionInvalidatedAtMs: nowMs,
          updatedAt: FieldValue.serverTimestamp(),
        });
      }
    }

    await panelRef.update({
      status: isAuthFailure ? "AUTH_REQUIRED" : "ACTIVE",
      credentialStatus: isAuthFailure ? "AUTH_FAILED" : "VAULT_ENCRYPTED",
      cloudConnectState: nextCloudConnectState,
      dataHealth: nextDataHealth,
      ...(isAuthFailure ? { sessionState: nextSessionState, hasEncryptedSession: false } : {}),
      lastSyncError: errMsg.slice(0, 300),
      isStale: true,
      monitoringFreshness: "STALE",
      updatedAt: FieldValue.serverTimestamp(),
    });
    await accountRef.update({
      syncStatus: isAuthFailure ? "PANEL_AUTH_REQUIRED" : "CONNECTED",
      connectionStatus: isAuthFailure ? "AUTH_REQUIRED" : "CONNECTED",
      cloudConnectState: nextCloudConnectState,
      dataHealth: nextDataHealth,
      ...(isAuthFailure ? { sessionState: nextSessionState } : {}),
      lastSyncStatus: isAuthFailure ? "AUTH_REQUIRED" : "FAILED",
      syncErrorMessage: errMsg.slice(0, 300),
      isStale: true,
      monitoringFreshness: "STALE",
      updatedAt: FieldValue.serverTimestamp(),
    });
    const logId = `err_${nowMs}`;
    await accountRef.collection("sync_logs").doc(logId).set({
      logId,
      userId,
      panelId,
      eventType: isSessionExpired
        ? "PANEL_SESSION_EXPIRED"
        : isAuthFailure
        ? "PANEL_AUTH_FAILURE"
        : "PANEL_SYNC_FAILURE",
      status: "ERROR",
      syncedCount: 0,
      onlineCount: 0,
      offlineCount: 0,
      message: errMsg.slice(0, 400),
      source,
      timestampMs: nowMs,
      createdAt: FieldValue.serverTimestamp(),
    });

    throw lastError instanceof Error ? lastError : new Error(errMsg);
  }

  private async syncPanelOnce(
    userId: string,
    panelId: string,
    source: string
  ): Promise<SyncPanelResult> {
    const vaultRef = this.db
      .collection("server_vault")
      .doc(userId)
      .collection("panels")
      .doc(panelId);
    const vaultSnap = await vaultRef.get();

    if (!vaultSnap.exists) {
      throw new Error("Encrypted panel credentials not found in server vault.");
    }
    const storedSessionState = String(vaultSnap.get("sessionState") || "");
    if (storedSessionState === "EXPIRED") {
      throw new PanelDiagnosticError(
        "SESSION_EXPIRED",
        "Session Expired",
        "SESSION_VALIDATION",
        "ISP Panel session expired or was logged out. Re-authentication required."
      );
    }
    if (storedSessionState === "INVALID") {
      throw new PanelDiagnosticError(
        "INVALID_CREDENTIALS",
        "Invalid Credentials",
        "SESSION_VALIDATION",
        "ISP Panel authentication required. Re-enter valid credentials in Cloud Connect."
      );
    }

    const encrypted = vaultSnap.get("encryptedCredentials") as string;
    const creds = JSON.parse(decryptVaultSecret(encrypted)) as PanelCredentials;
    const encryptedSessionRaw = String(vaultSnap.get("encryptedSession") || "");
    let persistedSession: SerializedPanelSession | null = null;
    if (encryptedSessionRaw) {
      try {
        persistedSession = JSON.parse(decryptVaultSecret(encryptedSessionRaw)) as SerializedPanelSession;
      } catch {
        persistedSession = null;
      }
    }

    const snapshot = await this.panelClient.fetchFullSnapshot(
      creds,
      persistedSession
        ? { persistedSession, allowAutoReLogin: false }
        : undefined
    );

    if (
      snapshot.clientDiagnostics?.completenessReason === "SESSION_EXPIRED_MID_PAGINATION" ||
      snapshot.clientDiagnostics?.sessionExpiredOnPage
    ) {
      throw new PanelDiagnosticError(
        "SESSION_EXPIRED",
        "Session Expired",
        "CLIENT_PAGINATION",
        snapshot.clientListError ||
          "ISP Panel session expired while reading paginated subscriber list."
      );
    }

    if (snapshot.sessionSnapshot) {
      await vaultRef.update({
        encryptedSession: encryptVaultSecret(JSON.stringify(snapshot.sessionSnapshot)),
        sessionState: "ACTIVE",
        sessionEstablishedAtMs: snapshot.sessionSnapshot.establishedAtMs,
        lastSessionValidatedAtMs: snapshot.sessionSnapshot.lastValidatedAtMs,
        updatedAt: FieldValue.serverTimestamp(),
      });
    }

    const accountRef = this.db.collection("cloud_accounts").doc(userId);
    const panelRef = accountRef.collection("panels").doc(panelId);
    const panelSubsCol = panelRef.collection("subscribers");
    const activePanelSnapshot = await panelRef.get();
    const previousActiveBatchId = String(activePanelSnapshot.get("lastSyncBatchId") || "");
    const previousLastSuccessfulAtMs = Number(
      activePanelSnapshot.get("lastSuccessfulSnapshotAtMs") || 0
    );

    let batch = this.db.batch();
    let ops = 0;
    let onlineCount = 0;
    let offlineCount = 0;
    let unknownCount = 0;
    let unmonitoredCount = 0;
    let accountActiveCount = 0;
    let accountDueCount = 0;
    let accountSuspendedCount = 0;
    let accountExpiredCount = 0;
    let accountUnknownCount = 0;
    const monitoringComplete = snapshot.monitoringComplete !== false;
    // Deduplicate incoming subscribers by non-blank subscriberKey before counting or writing.
    const seenSubscriberKeys = new Set<string>();
    const dedupedSubscribers: PanelSubscriberRow[] = [];
    for (const sub of snapshot.subscribers) {
      const key = String(sub.subscriberKey || "").trim();
      if (!key || seenSubscriberKeys.has(key)) continue;
      seenSubscriberKeys.add(key);
      dedupedSubscribers.push(sub);
    }
    const isSubscriberListEmpty = dedupedSubscribers.length === 0;
    const isTransientEmpty =
      isSubscriberListEmpty && Object.keys(snapshot.monitoringByKey).length === 0;
    const clientListComplete =
      snapshot.clientListComplete !== false && !isSubscriberListEmpty;
    const effectiveMonitoringComplete =
      monitoringComplete && clientListComplete && !isTransientEmpty && !isSubscriberListEmpty;
    // Only a complete, non-empty client-list snapshot becomes the dashboard's authoritative row set.
    const syncBatchId =
      effectiveMonitoringComplete ? `sync_${snapshot.fetchedAtMs}` : "";
    // Subscriber-list completeness is independent from monitoring completeness.
    // A complete client list may refresh the displayed subscriber count even when
    // the monitoring endpoint is unavailable; it must not advance the full sync batch.
    const subscriberSnapshotBatchId =
      clientListComplete ? `subs_${snapshot.fetchedAtMs}` : "";
    // Never overwrite valid subscriber profiles with a truncated/partial multi-page client list.
    // Still allow fresh monitoring updates to flow for existing subscribers when monitoring completed cleanly.
    const shouldWriteClientProfiles = clientListComplete;

    const flushBatch = async () => {
      if (ops > 0) {
        await batch.commit();
        batch = this.db.batch();
        ops = 0;
      }
    };

    // Reconcile monitoring records against authoritative subscribers (exact key + unambiguous 1-to-1 alias fallback).
    const reconciled = reconcileSubscribersAndMonitoring(
      dedupedSubscribers,
      snapshot.monitoringByKey,
      snapshot.monitoringDiagnostics
    );
    const additionalMonitoringRows = shouldWriteClientProfiles
      ? reconciled.unmatchedMonitoringRows
      : Object.values(snapshot.monitoringByKey);

    const combinedRows: Array<{
      row: Omit<PanelSubscriberRow, "connectionStatus"> & {
        connectionStatus: PanelSubscriberRow["connectionStatus"] | "";
      };
      mon?: PanelMonitoringRow;
      isMonitoringOnly: boolean;
    }> = [
      ...(shouldWriteClientProfiles
        ? dedupedSubscribers.map((row) => ({
            row,
            mon: reconciled.matchedBySubscriberKey[row.subscriberKey],
            isMonitoringOnly: false,
          }))
        : []),
      ...additionalMonitoringRows.map((mon) => ({
        row: {
          subscriberKey: mon.subscriberKey,
          subscriberId: mon.subscriberId,
          // Monitoring-only rows contain telemetry, not authoritative subscriber profile data.
          customerName: "",
          phoneNumber: "",
          packageName: "",
          monthlyFeeBdt: 0,
          dueAmountBdt: 0,
          billingCycle: "",
          remainingDaysText: "",
          remainingDaysCount: null,
          connectionStatus: "" as const,
          rawPanelStatus: "",
          zoneArea: "",
          subZoneBox: "",
          connectionType: "",
          ipAddress: mon.liveIp,
          macAddress: mon.callerIdMac,
          connectionDate: "",
          address: "",
        },
        mon,
        isMonitoringOnly: true,
      })),
    ];

    let preservedClaimTokenCount = 0;
    let pendingAdminProvisionCount = 0;

    for (const item of combinedRows) {
      const { row, mon, isMonitoringOnly } = item;
      if (mon) {
        const classification = classifyMonitoringStatus(mon.monitoringStatus);
        if (classification === "ONLINE") {
          onlineCount += 1;
        } else if (classification === "OFFLINE") {
          offlineCount += 1;
        } else {
          unknownCount += 1;
        }
      } else {
        unmonitoredCount += 1;
      }

      const existingSubSnap = await panelSubsCol.doc(row.subscriberKey).get();
      const globalSubRef = this.db.collection("subscribers").doc(row.subscriberKey);
      const globalSubSnap = await globalSubRef.get();

      // A monitoring-only key must never create a synthetic customer profile.
      if (isMonitoringOnly && !existingSubSnap.exists && !globalSubSnap.exists) {
        continue;
      }

      const existingMonTs = Math.max(
        Number(existingSubSnap.get("monitoringUpdatedAtMs") || 0),
        Number(globalSubSnap.get("monitoringUpdatedAtMs") || 0)
      );
      const incomingMonTs = mon && mon.observedAtMs > 0 ? mon.observedAtMs : 0;

      const resolvedClaim = resolveSubscriberClaimToken(
        existingSubSnap.get("claimToken") || globalSubSnap.get("claimToken")
      );
      const resolvedClaimToken = resolvedClaim.claimToken;
      if (!isMonitoringOnly) {
        if (resolvedClaim.hasExistingValidToken) {
          preservedClaimTokenCount += 1;
        } else {
          pendingAdminProvisionCount += 1;
        }
      }
      const resolvedLinkedUserId = String(
        globalSubSnap.get("linkedUserId") || existingSubSnap.get("linkedUserId") || ""
      );

      const clampStr = (v: unknown, max: number): string => String(v ?? "").trim().slice(0, max);
      const clampBdt = (v: unknown): number => {
        const n = Math.trunc(Number(v) || 0);
        return Math.max(0, Math.min(1_000_000, n));
      };
      const safePanelCustId = String(row.panelCustomerId || "").trim();

      const hasExistingAuthoritativeProfile =
        (existingSubSnap.exists && existingSubSnap.get("isMonitoringOnly") !== true) ||
        (globalSubSnap.exists && globalSubSnap.get("isMonitoringOnly") !== true);

      const pickHistoricalStr = (incoming: unknown, field: string, max: number): string => {
        const clean = clampStr(incoming, max);
        if (clean) return clean;
        return (
          clampStr(existingSubSnap.get(field), max) ||
          clampStr(globalSubSnap.get(field), max)
        );
      };

      const incomingRemainingText = clampStr(row.remainingDaysText, 40);
      const hasIncomingRemainingCount =
        typeof row.remainingDaysCount === "number" && Number.isFinite(row.remainingDaysCount);
      const incomingRemainingCount = hasIncomingRemainingCount
        ? Math.max(-36500, Math.min(36500, Math.trunc(row.remainingDaysCount!)))
        : null;
      const existingRemainingText =
        clampStr(existingSubSnap.get("remainingDaysText"), 40) ||
        clampStr(globalSubSnap.get("remainingDaysText"), 40);
      const existingRemainingCountRaw =
        existingSubSnap.get("remainingDaysCount") ?? globalSubSnap.get("remainingDaysCount");
      const existingRemainingCount =
        typeof existingRemainingCountRaw === "number" && Number.isFinite(existingRemainingCountRaw)
          ? Math.max(-36500, Math.min(36500, Math.trunc(existingRemainingCountRaw)))
          : null;

      const resolvedRemainingText = incomingRemainingText || existingRemainingText;
      const resolvedRemainingCount = incomingRemainingText
        ? incomingRemainingCount
        : incomingRemainingCount ?? existingRemainingCount;

      const incomingRawPanelStatus = clampStr(row.rawPanelStatus, 40);
      const resolvedRawPanelStatus = pickHistoricalStr(row.rawPanelStatus, "rawPanelStatus", 40);
      const resolvedBillingCycle =
        clampStr(row.billingCycle, 40) ||
        resolvedRemainingText ||
        pickHistoricalStr("", "billingCycle", 40);
      const incomingMonthly = clampBdt(row.monthlyFeeBdt);
      const existingMonthly = Math.max(
        clampBdt(existingSubSnap.get("monthlyFeeBdt")),
        clampBdt(globalSubSnap.get("monthlyFeeBdt"))
      );
      const resolvedMonthly = incomingMonthly > 0 ? incomingMonthly : existingMonthly;

      const existingConnRaw =
        clampStr(existingSubSnap.get("connectionStatus"), 20) ||
        clampStr(globalSubSnap.get("connectionStatus"), 20);
      const normalizedIncomingConn: AccountStatus = isMonitoringOnly
        ? "UNKNOWN"
        : normalizeStoredAccountStatus(row.connectionStatus);
      const incomingOmittedStatusAndRDays =
        !incomingRawPanelStatus && !incomingRemainingText && !hasIncomingRemainingCount;
      const resolvedConnectionStatus: AccountStatus =
        !isMonitoringOnly &&
        normalizedIncomingConn === "UNKNOWN" &&
        incomingOmittedStatusAndRDays &&
        existingConnRaw
          ? normalizeStoredAccountStatus(existingConnRaw)
          : normalizedIncomingConn;

      if (!isMonitoringOnly) {
        switch (resolvedConnectionStatus) {
          case "ACTIVE":
            accountActiveCount += 1;
            break;
          case "DUE":
            accountDueCount += 1;
            break;
          case "SUSPENDED":
            accountSuspendedCount += 1;
            break;
          case "EXPIRED":
            accountExpiredCount += 1;
            break;
          case "UNKNOWN":
            accountUnknownCount += 1;
            break;
        }
      }

      const resolvedConnectionDate = pickHistoricalStr(row.connectionDate, "connectionDate", 48);
      const resolvedAddress = pickHistoricalStr(row.address, "address", 180);

      const payload: Record<string, unknown> =
        isMonitoringOnly
          ? {
              subscriberKey: row.subscriberKey,
              syncedByAdminUid: userId,
              // Never flip an existing authoritative subscriber record to monitoring-only.
              ...(hasExistingAuthoritativeProfile ? {} : { isMonitoringOnly: true }),
              // Only clear syncBatchId when a complete authoritative batch replaced the roster.
              ...(syncBatchId ? { syncBatchId: "" } : {}),
              updatedAt: FieldValue.serverTimestamp(),
            }
          : {
              subscriberKey: clampStr(row.subscriberKey, 40),
              panelId,
              ...(syncBatchId ? { syncBatchId, previousSyncBatchId: previousActiveBatchId } : {}),
              ...(subscriberSnapshotBatchId ? { subscriberSnapshotBatchId } : {}),
              subscriberId: clampStr(row.subscriberId, 40),
              clientCode: pickHistoricalStr(row.clientCode, "clientCode", 40),
              ...(/^[0-9]{1,20}$/.test(safePanelCustId) ? { panelCustomerId: safePanelCustId } : {}),
              customerName: clampStr(row.customerName, 80) || pickHistoricalStr("", "customerName", 80) || clampStr(row.subscriberId, 40),
              phoneNumber: pickHistoricalStr(row.phoneNumber, "phoneNumber", 20),
              packageName: pickHistoricalStr(row.packageName, "packageName", 60),
              monthlyFeeBdt: resolvedMonthly,
              dueAmountBdt: clampBdt(row.dueAmountBdt),
              billingCycle: resolvedBillingCycle,
              remainingDaysText: resolvedRemainingText,
              remainingDaysCount: resolvedRemainingCount,
              connectionStatus: resolvedConnectionStatus,
              claimToken: resolvedClaimToken,
              linkedUserId: resolvedLinkedUserId,
              syncedByAdminUid: userId,
              rawPanelStatus: resolvedRawPanelStatus,
              zoneArea: pickHistoricalStr(row.zoneArea, "zoneArea", 60),
              subZoneBox: pickHistoricalStr(row.subZoneBox, "subZoneBox", 60),
              connectionType: pickHistoricalStr(row.connectionType, "connectionType", 30),
              ipAddress: pickHistoricalStr(row.ipAddress, "ipAddress", 64),
              macAddress: pickHistoricalStr(row.macAddress, "macAddress", 32),
              ...(resolvedConnectionDate ? { connectionDate: resolvedConnectionDate } : {}),
              ...(resolvedAddress ? { address: resolvedAddress } : {}),
              isMonitoringOnly: false,
              updatedAt: FieldValue.serverTimestamp(),
            };

      // Atomically update monitoring status, boolean, telemetry, and timestamp together ONLY
      // when a real monitoring record exists and is at least as fresh as the existing record.
      if (
        mon &&
        shouldAcceptMonitoringUpdate({
          existingMonitoringUpdatedAtMs: existingMonTs,
          incomingMonitoringUpdatedAtMs: incomingMonTs,
        })
      ) {
        const classification = classifyMonitoringStatus(mon.monitoringStatus);
        payload.activeOnline = classification === "ONLINE";
        payload.hasMonitoringSnapshot = true;
        payload.monitoringStatus = clampStr(mon.monitoringStatus, 32);
        payload.liveIp = clampStr(mon.liveIp, 64);
        payload.uptime = clampStr(mon.uptime, 40);
        payload.callerIdMac = clampStr(mon.callerIdMac, 40);
        payload.rxRate = clampStr(mon.rxRate, 32);
        payload.txRate = clampStr(mon.txRate, 32);
        payload.rxTotal = clampStr(mon.rxTotal, 32);
        payload.txTotal = clampStr(mon.txTotal, 32);
        payload.nasInterface = clampStr(mon.nasInterface, 60);
        payload.pingDetails = clampStr(mon.pingDetails, 120);
        if (mon.lastLinkUpOrDownTime) payload.lastLinkUpOrDownTime = clampStr(mon.lastLinkUpOrDownTime, 80);
        if (typeof mon.lastLinkUpOrDownTimeMs === "number") payload.lastLinkUpOrDownTimeMs = mon.lastLinkUpOrDownTimeMs;
        if (mon.lastLogOutTime) payload.lastLogOutTime = clampStr(mon.lastLogOutTime, 80);
        if (typeof mon.lastLogOutTimeMs === "number") payload.lastLogOutTimeMs = mon.lastLogOutTimeMs;
        if (mon.serverId) payload.monitoringServerId = clampStr(mon.serverId, 40);
        if (mon.service) payload.monitoringService = clampStr(mon.service, 60);
        if (mon.profile) payload.monitoringProfile = clampStr(mon.profile, 60);
        payload.monitoringUpdatedAtMs = incomingMonTs;
      } else if (!mon && !existingSubSnap.exists && !globalSubSnap.exists) {
        // Brand-new subscriber absent from monitoring: initialize explicit unmonitored defaults
        // without fabricating monitoringUpdatedAtMs. Existing monitoring docs are never overwritten.
        payload.activeOnline = false;
        payload.hasMonitoringSnapshot = false;
        payload.monitoringStatus = "";
      }

      if (!existingSubSnap.exists) {
        payload.createdAt = FieldValue.serverTimestamp();
      }

      batch.set(panelSubsCol.doc(row.subscriberKey), payload, { merge: true });
      ops += 1;

      // Mirror active panel subscribers and claim index for Rocket Care live telemetry & login
      const globalPayload: Record<string, unknown> = {
        ...payload,
      };
      if (!globalSubSnap.exists) {
        globalPayload.createdAt = FieldValue.serverTimestamp();
      } else {
        delete globalPayload.createdAt;
      }
      batch.set(globalSubRef, globalPayload, { merge: true });
      ops += 1;

      if (!isMonitoringOnly && resolvedClaim.hasExistingValidToken) {
        const claimRef = this.db.collection("subscriber_claims").doc(resolvedClaimToken);
        const claimSnap = await claimRef.get();
        // Only mirror existing claim index docs or repair docs for already-linked subscribers.
        // Never create a claimable index entry for an unprovisioned/random token.
        if (claimSnap.exists || resolvedLinkedUserId.length > 0) {
          const claimPayload: Record<string, unknown> = {
            subscriberKey: row.subscriberKey,
            subscriberId: row.subscriberId,
            linkedUserId: resolvedLinkedUserId,
            syncedByAdminUid: userId,
            updatedAt: FieldValue.serverTimestamp(),
          };
          if (!claimSnap.exists) {
            claimPayload.createdAt = FieldValue.serverTimestamp();
          }
          batch.set(claimRef, claimPayload, { merge: true });
          ops += 1;
        }
      }

      if (ops >= 390) {
        await flushBatch();
      }
    }
    await flushBatch();

    // Verify a complete subscriber-list snapshot independently from monitoring.
    // This allows Panel Settings to show the real subscriber count during a monitoring outage,
    // without advancing the authoritative full-sync batch or fabricating online/offline data.
    let subscriberSnapshotCount = 0;
    let subscriberSnapshotMirrorMatches = false;
    if (subscriberSnapshotBatchId) {
      const [panelSubscriberSnapshot, globalSubscriberSnapshot] = await Promise.all([
        panelSubsCol.where("subscriberSnapshotBatchId", "==", subscriberSnapshotBatchId).get(),
        this.db.collection("subscribers").where("subscriberSnapshotBatchId", "==", subscriberSnapshotBatchId).get(),
      ]);
      const panelSnapshotKeys = panelSubscriberSnapshot.docs
        .filter((d) => d.get("isMonitoringOnly") !== true)
        .map((d) => d.id)
        .sort();
      const globalSnapshotKeys = globalSubscriberSnapshot.docs
        .filter((d) =>
          d.get("isMonitoringOnly") !== true &&
          String(d.get("syncedByAdminUid") || "") === userId &&
          String(d.get("panelId") || "") === panelId
        )
        .map((d) => d.id)
        .sort();
      subscriberSnapshotCount = panelSnapshotKeys.length;
      subscriberSnapshotMirrorMatches =
        subscriberSnapshotCount === dedupedSubscribers.length &&
        globalSnapshotKeys.length === dedupedSubscribers.length &&
        panelSnapshotKeys.every((key, index) => key === globalSnapshotKeys[index]);
    }

    // Verify per-panel vs global mirror counts for the exact same candidate batch before advancing lastSyncBatchId.
    let panelBatchCount = 0;
    let globalBatchCount = 0;
    let mirrorCountsMatch = true;
    if (syncBatchId) {
      const [panelBatchSnap, globalBatchSnap] = await Promise.all([
        panelSubsCol.where("syncBatchId", "==", syncBatchId).get(),
        this.db.collection("subscribers").where("syncBatchId", "==", syncBatchId).get(),
      ]);
      panelBatchCount = panelBatchSnap.docs.filter(
        (d) => d.get("isMonitoringOnly") !== true
      ).length;
      globalBatchCount = globalBatchSnap.docs.filter(
        (d) =>
          d.get("isMonitoringOnly") !== true &&
          String(d.get("syncedByAdminUid") || "") === userId &&
          String(d.get("panelId") || "") === panelId
      ).length;
      mirrorCountsMatch =
        panelBatchCount === globalBatchCount &&
        panelBatchCount === dedupedSubscribers.length;
    }

    const finalSnapshotComplete = effectiveMonitoringComplete && mirrorCountsMatch;
    const rawDiag = snapshot.clientDiagnostics;
    const clientExpectedPages = rawDiag?.expectedPages ?? (isSubscriberListEmpty ? 0 : 1);
    const clientPagesFetched = rawDiag?.pagesFetched ?? (isSubscriberListEmpty ? 0 : 1);
    const clientExpectedTotalEntries = rawDiag?.expectedTotalEntries ?? 0;
    const clientRowsParsed = rawDiag?.rowsParsed ?? snapshot.subscribers.length;
    const clientRejectedRows = rawDiag?.rejectedRows ?? 0;
    const clientDuplicateRows =
      rawDiag?.duplicateRows ?? Math.max(0, snapshot.subscribers.length - dedupedSubscribers.length);
    const specificClientReason =
      rawDiag?.completenessReason && rawDiag.completenessReason !== "COMPLETE"
        ? rawDiag.completenessReason
        : "";
    const completenessReason = finalSnapshotComplete
      ? "COMPLETE"
      : !mirrorCountsMatch
      ? "MIRROR_COUNT_MISMATCH"
      : isTransientEmpty
      ? specificClientReason || "EMPTY_SNAPSHOT"
      : isSubscriberListEmpty
      ? specificClientReason || "EMPTY_CLIENT_LIST"
      : !clientListComplete
      ? specificClientReason || "INCOMPLETE_CLIENT_LIST"
      : "INCOMPLETE_MONITORING";

    const lastSuccessfulSnapshotAtMs = finalSnapshotComplete
      ? snapshot.fetchedAtMs
      : previousLastSuccessfulAtMs;
    const totalMonitored = onlineCount + offlineCount + unknownCount;
    const freshness = finalSnapshotComplete ? "FRESH" : "STALE";
    const statusNote = !mirrorCountsMatch
      ? `Mirror batch count mismatch (panel=${panelBatchCount}, global=${globalBatchCount}, expected=${dedupedSubscribers.length}); previous valid batch preserved.`
      : isTransientEmpty
      ? snapshot.clientListError ||
        snapshot.monitoringError ||
        (specificClientReason
          ? `ISP Panel returned an empty snapshot (${specificClientReason}); previous valid counts preserved.`
          : "ISP Panel returned an empty snapshot; previous valid counts preserved.")
      : isSubscriberListEmpty
      ? snapshot.clientListError ||
        snapshot.monitoringError ||
        "ISP Panel returned an empty client list snapshot; previous valid counts preserved."
      : !clientListComplete
      ? snapshot.clientListError ||
        `ISP Panel returned an incomplete client list (${completenessReason}); previous valid snapshot preserved.`
      : snapshot.monitoringError || "";

    const diagnosticFields: Record<string, unknown> = {
      clientExpectedPages,
      clientPagesFetched,
      clientExpectedTotalEntries,
      clientRowsParsed,
      clientUniqueSubscribers: dedupedSubscribers.length,
      clientRejectedRows,
      clientDuplicateRows,
      headerFound: Boolean(rawDiag?.headerFound),
      usedAjaxFallback: Boolean(rawDiag?.usedAjaxFallback),
      completenessReason,
      panelBatchCount: syncBatchId ? panelBatchCount : Number(activePanelSnapshot.get("panelBatchCount") || 0),
      globalBatchCount: syncBatchId ? globalBatchCount : Number(activePanelSnapshot.get("globalBatchCount") || 0),
      monitoringPagesFetched: snapshot.monitoringPagesFetched || 0,
      monitoringRecordsTotal: reconciled.diagnostics.recordsTotal,
      monitoringRowsParsed: reconciled.diagnostics.rowsParsed,
      monitoringUniqueMonitored: reconciled.diagnostics.uniqueMonitored,
      monitoringRejectedRows: reconciled.diagnostics.rejectedRows,
      monitoringDuplicateRows: reconciled.diagnostics.duplicateRows,
      monitoringMatchedCount: reconciled.diagnostics.matchedSubscribersCount,
      monitoringMatchedByAliasCount: reconciled.diagnostics.matchedByAliasCount,
      monitoringUnmatchedCount: reconciled.diagnostics.unmatchedMonitoringCount,
      unmonitoredSubscribersCount: reconciled.diagnostics.unmonitoredSubscribersCount,
      unmonitoredActiveCount: reconciled.diagnostics.unmonitoredByConnectionStatus.ACTIVE,
      unmonitoredDueCount: reconciled.diagnostics.unmonitoredByConnectionStatus.DUE,
      unmonitoredSuspendedCount: reconciled.diagnostics.unmonitoredByConnectionStatus.SUSPENDED,
      unmonitoredExpiredCount: reconciled.diagnostics.unmonitoredByConnectionStatus.EXPIRED,
      unmonitoredUnknownCount: reconciled.diagnostics.unmonitoredByConnectionStatus.UNKNOWN,
      accountActiveCount,
      accountDueCount,
      accountSuspendedCount,
      accountExpiredCount,
      accountUnknownCount,
      pingPopulatedCount: reconciled.diagnostics.pingPopulatedCount,
      rxRatePopulatedCount: reconciled.diagnostics.rxRatePopulatedCount,
      txRatePopulatedCount: reconciled.diagnostics.txRatePopulatedCount,
      rxTotalPopulatedCount: reconciled.diagnostics.rxTotalPopulatedCount,
      txTotalPopulatedCount: reconciled.diagnostics.txTotalPopulatedCount,
      ...(snapshot.endpointDiscovery ? { endpointDiscovery: snapshot.endpointDiscovery } : {}),
      lastSuccessfulSnapshotAtMs,
    };

    const hasActiveSession = Boolean(snapshot.sessionSnapshot || persistedSession);
    const sessionValidatedMs =
      snapshot.sessionSnapshot?.lastValidatedAtMs ||
      persistedSession?.lastValidatedAtMs ||
      snapshot.fetchedAtMs;

    if (finalSnapshotComplete) {
      await panelRef.update({
        status: "ACTIVE",
        credentialStatus: "VAULT_ENCRYPTED",
        cloudConnectState: "CONNECTED",
        dataHealth: "HEALTHY",
        sessionState: hasActiveSession ? "ACTIVE" : "NONE",
        hasEncryptedSession: hasActiveSession,
        ...(hasActiveSession ? { lastSessionValidatedAtMs: sessionValidatedMs } : {}),
        lastSuccessfulConnectionMs: snapshot.fetchedAtMs,
        lastSyncAtMs: snapshot.fetchedAtMs,
        ...(syncBatchId ? { lastSyncBatchId: syncBatchId } : {}),
        lastSyncStatus: "SYNCED",
        lastSyncError: "",
        subscriberCount: dedupedSubscribers.length,
        lastSuccessfulSubscriberSnapshotAtMs: snapshot.fetchedAtMs,
        onlineCount,
        offlineCount,
        unknownCount,
        totalMonitored,
        unmonitoredCount,
        monitoringComplete: true,
        isStale: false,
        monitoringFreshness: freshness,
        ...diagnosticFields,
        updatedAt: FieldValue.serverTimestamp(),
      });
      await accountRef.update({
        syncStatus: "CONNECTED",
        connectionStatus: "CONNECTED",
        cloudConnectState: "CONNECTED",
        dataHealth: "HEALTHY",
        sessionState: hasActiveSession ? "ACTIVE" : "NONE",
        lastSyncStatus: "SYNCED",
        syncErrorMessage: "",
        lastSyncAtMs: snapshot.fetchedAtMs,
        isStale: false,
        monitoringFreshness: freshness,
        updatedAt: FieldValue.serverTimestamp(),
      });
    } else {
      // Preserve last valid subscriberCount, lastSyncBatchId, lastSyncAtMs, & lastSuccessfulSnapshotAtMs
      // when client list is empty/incomplete, monitoring is incomplete, or mirror counts mismatch.
      // When monitoring itself completed cleanly with non-empty rows (even though the client list was empty/incomplete),
      // keep the refreshed monitoring counts while still reporting PARTIAL/STALE.
      const shouldUpdateMonitoringCounts =
        monitoringComplete && !clientListComplete && !isTransientEmpty && mirrorCountsMatch;
      await panelRef.update({
        status: "ACTIVE",
        credentialStatus: "VAULT_ENCRYPTED",
        cloudConnectState: "DEGRADED",
        dataHealth: "DEGRADED",
        sessionState: hasActiveSession ? "ACTIVE" : "NONE",
        hasEncryptedSession: hasActiveSession,
        ...(hasActiveSession ? { lastSessionValidatedAtMs: sessionValidatedMs } : {}),
        lastSyncStatus: "PARTIAL",
        lastSyncError: statusNote.slice(0, 300),
        ...(subscriberSnapshotMirrorMatches
          ? {
              subscriberCount: subscriberSnapshotCount,
              lastSuccessfulSubscriberSnapshotAtMs: snapshot.fetchedAtMs,
              subscriberSnapshotBatchId,
            }
          : {}),
        ...(shouldUpdateMonitoringCounts
          ? { onlineCount, offlineCount, unknownCount, totalMonitored }
          : {}),
        monitoringComplete: false,
        isStale: true,
        monitoringFreshness: "STALE",
        ...diagnosticFields,
        updatedAt: FieldValue.serverTimestamp(),
      });
      await accountRef.update({
        syncStatus: "CONNECTED",
        connectionStatus: "CONNECTED",
        cloudConnectState: "DEGRADED",
        dataHealth: "DEGRADED",
        sessionState: hasActiveSession ? "ACTIVE" : "NONE",
        lastSyncStatus: "PARTIAL",
        syncErrorMessage: statusNote.slice(0, 300),
        isStale: true,
        monitoringFreshness: "STALE",
        updatedAt: FieldValue.serverTimestamp(),
      });
    }

    const logId = `sync_${snapshot.fetchedAtMs}`;
    await accountRef.collection("sync_logs").doc(logId).set({
      logId,
      userId,
      panelId,
      eventType: "PANEL_SYNC",
      status: finalSnapshotComplete ? "SUCCESS" : "PARTIAL",
      batchId: finalSnapshotComplete ? syncBatchId : previousActiveBatchId,
      candidateBatchId: syncBatchId,
      syncedCount: dedupedSubscribers.length,
      onlineCount,
      offlineCount,
      unknownCount,
      totalMonitored,
      unmonitoredCount,
      monitoringComplete: finalSnapshotComplete,
      ...diagnosticFields,
      message: statusNote
        ? `Partial sync (${statusNote.slice(0, 180)}).`
        : `Server worker synced ${dedupedSubscribers.length} subscribers (${onlineCount} online, ${offlineCount} offline, ${unknownCount} unknown, ${unmonitoredCount} unmonitored).`,
      source,
      timestampMs: snapshot.fetchedAtMs,
      createdAt: FieldValue.serverTimestamp(),
    });

    return {
      syncedCount: dedupedSubscribers.length,
      onlineCount,
      offlineCount,
      unknownCount,
      totalMonitored,
      unmonitoredCount,
      accountActiveCount,
      accountDueCount,
      accountSuspendedCount,
      accountExpiredCount,
      accountUnknownCount,
      monitoringComplete: finalSnapshotComplete,
      completenessReason,
      monitoringNote: String(snapshot.monitoringError || "").slice(0, 900),
      claimProvisioning: {
        preservedExisting: preservedClaimTokenCount,
        pendingAdminProvision: pendingAdminProvisionCount,
      },
      snapshotDiagnostics: {
        expectedPages: clientExpectedPages,
        pagesFetched: clientPagesFetched,
        expectedTotalEntries: clientExpectedTotalEntries,
        rowsParsed: clientRowsParsed,
        uniqueSubscribers: dedupedSubscribers.length,
        rejectedRows: clientRejectedRows,
        duplicateRows: clientDuplicateRows,
        headerFound: Boolean(rawDiag?.headerFound),
        usedAjaxFallback: Boolean(rawDiag?.usedAjaxFallback),
        panelBatchCount: Number(diagnosticFields.panelBatchCount || 0),
        globalBatchCount: Number(diagnosticFields.globalBatchCount || 0),
        monitoringPagesFetched: snapshot.monitoringPagesFetched || 0,
        lastSuccessfulSnapshotAtMs,
        monitoringDiagnostics: reconciled.diagnostics,
        ...(snapshot.endpointDiscovery ? { endpointDiscovery: snapshot.endpointDiscovery } : {}),
      },
    };
  }

  async runScheduledSyncAll(opts?: { ownerId?: string; nowMs?: number }): Promise<number> {
    if (this.scheduledSyncInFlight) {
      syncHealth.recordSkippedCycle(Date.now(), "IN_FLIGHT");
      return 0;
    }
    this.scheduledSyncInFlight = true;
    try {
      const ownerId = opts?.ownerId || `scheduler_${crypto.randomBytes(4).toString("hex")}`;
      const lockNowMs = opts?.nowMs ?? Date.now();
      const lockRef = this.db.collection(SCHEDULER_LOCK_COLLECTION).doc(SCHEDULER_LOCK_DOC_ID);
      syncHealth.setLeaseOwnerId(ownerId);
      let lockAcquired = false;

      try {
        const dbWithTx = this.db as Firestore & {
          runTransaction?: <T>(fn: (tx: { get: (r: typeof lockRef) => Promise<{ exists: boolean; get: (f: string) => unknown }>; set: (r: typeof lockRef, d: Record<string, unknown>) => void }) => Promise<T>) => Promise<T>;
        };
        if (typeof dbWithTx.runTransaction === "function") {
          lockAcquired = await dbWithTx.runTransaction(async (tx) => {
            const snap = await tx.get(lockRef);
            const expiresAtMs = snap.exists ? Number(snap.get("expiresAtMs") || 0) : 0;
            if (snap.exists && expiresAtMs > lockNowMs) {
              return false;
            }
            tx.set(lockRef, {
              ownerId,
              acquiredAtMs: lockNowMs,
              expiresAtMs: lockNowMs + SCHEDULER_LOCK_TTL_MS,
            });
            return true;
          });
        } else {
          const snap = await lockRef.get();
          const expiresAtMs = snap.exists ? Number(snap.get("expiresAtMs") || 0) : 0;
          if (snap.exists && expiresAtMs > lockNowMs) {
            lockAcquired = false;
          } else {
            await lockRef.set({
              ownerId,
              acquiredAtMs: lockNowMs,
              expiresAtMs: lockNowMs + SCHEDULER_LOCK_TTL_MS,
            });
            lockAcquired = true;
          }
        }
        if (!lockAcquired) {
          syncHealth.recordSkippedCycle(Date.now(), "LOCK_HELD");
          console.log("[cloud-scheduler] Skipped cycle: another scheduler instance holds an active lease.");
          return 0;
        }
      } catch (lockErr) {
        const rawMsg = lockErr instanceof Error ? lockErr.message : "Scheduler lock acquisition failed";
        const safeMsg = sanitizeMonitoringHealthNote(rawMsg) || rawMsg.replace(/[\r\n\t]+/g, " ").slice(0, 160);
        syncHealth.recordPreCycleError(Date.now(), `LOCK_ERROR: ${safeMsg}`);
        throw lockErr;
      }

      syncHealth.startCycle(Date.now());
      let attempted = 0;
      let succeeded = 0;
      let lastCycleError = "";
      try {
        const accountsSnap = await this.db
          .collection("cloud_accounts")
          .where("role", "==", "ADMIN")
          .get();
        let syncedAccounts = 0;

        for (const acc of accountsSnap.docs) {
          const activePanelId = acc.get("activePanelId") as string;
          if (!activePanelId) continue;

          // Never trigger repeated background logins or sync loops when panel awaits authentication/re-login.
          const accLifecycle = String(acc.get("cloudConnectState") || "");
          const accSyncStatus = String(acc.get("syncStatus") || "");
          if (
            accLifecycle === "AUTH_REQUIRED" ||
            accLifecycle === "SESSION_EXPIRED" ||
            accLifecycle === "NOT_CONNECTED" ||
            accSyncStatus === "PANEL_AUTH_REQUIRED" ||
            accSyncStatus === "DISCONNECTED"
          ) {
            continue;
          }
          const panelSnap = await this.db
            .collection("cloud_accounts")
            .doc(acc.id)
            .collection("panels")
            .doc(activePanelId)
            .get();
          if (panelSnap.exists) {
            const pnlStatus = String(panelSnap.get("status") || "");
            const pnlLifecycle = String(panelSnap.get("cloudConnectState") || "");
            const pnlSessionState = String(panelSnap.get("sessionState") || "");
            if (
              pnlStatus === "AUTH_REQUIRED" ||
              pnlStatus === "DISCONNECTED" ||
              pnlLifecycle === "AUTH_REQUIRED" ||
              pnlLifecycle === "SESSION_EXPIRED" ||
              pnlLifecycle === "NOT_CONNECTED" ||
              pnlSessionState === "EXPIRED" ||
              pnlSessionState === "INVALID"
            ) {
              continue;
            }
          }

          attempted += 1;
          try {
            const syncResult = await this.syncPanelWithRetry(acc.id, activePanelId, "CLOUD_SCHEDULER", 2);
            // A PARTIAL sync (monitoring incomplete) is not a healthy cycle.
            if (syncResult.monitoringComplete) {
              succeeded += 1;
            } else {
              const safeDetail = sanitizeMonitoringHealthNote(syncResult.monitoringNote);
              lastCycleError = `PARTIAL: ${String(syncResult.completenessReason || "monitoring incomplete")}${safeDetail ? ` (${safeDetail})` : ""}`;
            }
            // Never create an automatic backup from an empty or partial snapshot.
            // This prevents transient ISP panel responses from filling backup history
            // with zero-subscriber backups while preserving the last valid records.
            if (
              acc.get("autoBackupEnabled") === true &&
              syncResult.syncedCount > 0 &&
              syncResult.monitoringComplete
            ) {
              await this.createBackupSnapshot({
                userId: acc.id,
                panelId: activePanelId,
                backupType: "AUTO",
                reason: "Automated scheduled backup after complete subscriber sync",
              });
            }
            syncedAccounts += 1;
          } catch (err) {
            // Error already logged to sync_logs and account syncStatus.
            lastCycleError = err instanceof Error ? err.message : "sync failed";
          }
        }
        syncHealth.finishCycle(Date.now(), attempted, succeeded, lastCycleError);
        return syncedAccounts;
      } catch (err) {
        syncHealth.finishCycle(Date.now(), Math.max(attempted, 1), 0, err instanceof Error ? err.message : "cycle failed");
        throw err;
      } finally {
        if (lockAcquired) {
          await this.releaseSchedulerLease(ownerId, lockNowMs);
        }
      }
    } finally {
      this.scheduledSyncInFlight = false;
    }
  }

  async releaseSchedulerLease(ownerId: string, acquiredAtMs = 0): Promise<boolean> {
    if (!ownerId) return false;
    const lockRef = this.db.collection(SCHEDULER_LOCK_COLLECTION).doc(SCHEDULER_LOCK_DOC_ID);
    try {
      const dbWithTx = this.db as Firestore & {
        runTransaction?: <T>(fn: (tx: { get: (r: typeof lockRef) => Promise<{ exists: boolean; get: (f: string) => unknown }>; set: (r: typeof lockRef, d: Record<string, unknown>) => void }) => Promise<T>) => Promise<T>;
      };
      if (typeof dbWithTx.runTransaction === "function") {
        return await dbWithTx.runTransaction(async (tx) => {
          const snap = await tx.get(lockRef);
          if (snap.exists && String(snap.get("ownerId") || "") === ownerId) {
            tx.set(lockRef, {
              ownerId,
              acquiredAtMs: acquiredAtMs || Number(snap.get("acquiredAtMs") || 0),
              expiresAtMs: 0,
              releasedAtMs: Date.now(),
            });
            return true;
          }
          return false;
        });
      }
      const snap = await lockRef.get();
      if (snap.exists && String(snap.get("ownerId") || "") === ownerId) {
        await lockRef.set({
          ownerId,
          acquiredAtMs: acquiredAtMs || Number(snap.get("acquiredAtMs") || 0),
          expiresAtMs: 0,
          releasedAtMs: Date.now(),
        });
        return true;
      }
      return false;
    } catch {
      return false;
    }
  }

  async createBackupSnapshot(params: {
    userId: string;
    panelId: string;
    backupType: "AUTO" | "MANUAL" | "PRE_PANEL_SWITCH";
    reason?: string;
  }): Promise<string> {
    const accountRef = this.db.collection("cloud_accounts").doc(params.userId);
    const panelRef = accountRef.collection("panels").doc(params.panelId);
    const panelSnap = await panelRef.get();
    if (!panelSnap.exists) {
      throw new Error(`Panel ${params.panelId} not found.`);
    }

    const subsSnap = await panelRef.collection("subscribers").get();
    const noticesSnap = await this.db
      .collection("notices")
      .where("active", "==", true)
      .get();
    const prefsSnap = await accountRef.collection("preferences").doc("default").get();

    const nowMs = Date.now();
    const backupId = `bk_${nowMs}`;
    const payloadJson = JSON.stringify({
      panelName: panelSnap.get("panelName") || "",
      panelUrl: panelSnap.get("panelUrl") || "",
      panelUsername: panelSnap.get("panelUsername") || "",
      subscriberIds: subsSnap.docs.map((d) => d.id),
      preferences: prefsSnap.exists ? prefsSnap.data() : {},
      reason: params.reason || "",
    }).slice(0, 195_000);

    await panelRef.collection("backups").doc(backupId).set({
      backupId,
      userId: params.userId,
      panelId: params.panelId,
      panelUrl: (panelSnap.get("panelUrl") as string) || "",
      backupType: params.backupType,
      subscriberCount: subsSnap.size,
      activeNoticeCount: noticesSnap.size,
      summary: `${params.backupType}: ${subsSnap.size} subscribers, ${noticesSnap.size} active notices`,
      payloadJson,
      createdAtMs: nowMs,
      createdAt: FieldValue.serverTimestamp(),
    });
    await accountRef.update({
      lastBackupAtMs: nowMs,
      updatedAt: FieldValue.serverTimestamp(),
    });
    return backupId;
  }

  async restoreBackupSnapshot(params: {
    userId: string;
    panelId: string;
    backupId: string;
  }): Promise<{
    restoredPanelId: string;
    subscriberCount: number;
    backupType: string;
  }> {
    const accountRef = this.db.collection("cloud_accounts").doc(params.userId);
    const panelRef = accountRef.collection("panels").doc(params.panelId);
    const backupRef = panelRef.collection("backups").doc(params.backupId);
    const backupSnap = await backupRef.get();
    if (!backupSnap.exists) {
      throw new Error(`Backup ${params.backupId} not found.`);
    }

    const rawJson = String(backupSnap.get("payloadJson") || "{}");
    let parsed: { preferences?: Record<string, unknown> } = {};
    try {
      parsed = JSON.parse(rawJson);
    } catch {
      parsed = {};
    }

    const nowMs = Date.now();
    if (parsed.preferences && typeof parsed.preferences === "object") {
      const prefs = parsed.preferences;
      const safeLanguage =
        String(prefs.language || "EN").toUpperCase() === "BN" ? "BN" : "EN";
      await accountRef
        .collection("preferences")
        .doc("default")
        .set(
          {
            userId: params.userId,
            language: safeLanguage,
            autoBackupEnabled:
              typeof prefs.autoBackupEnabled === "boolean" ? prefs.autoBackupEnabled : true,
            monitoringNotificationsEnabled:
              typeof prefs.monitoringNotificationsEnabled === "boolean"
                ? prefs.monitoringNotificationsEnabled
                : true,
            noticeAlertsEnabled:
              typeof prefs.noticeAlertsEnabled === "boolean" ? prefs.noticeAlertsEnabled : true,
            updatedAt: FieldValue.serverTimestamp(),
          },
          { merge: true }
        );
    }

    // Activate restored panel while archiving other active panels cleanly
    const activePanels = await accountRef
      .collection("panels")
      .where("status", "==", "ACTIVE")
      .get();
    for (const doc of activePanels.docs) {
      if (doc.id !== params.panelId) {
        await doc.ref.update({
          status: "ARCHIVED",
          archivedAtMs: nowMs,
          updatedAt: FieldValue.serverTimestamp(),
        });
      }
    }
    await panelRef.update({
      status: "ACTIVE",
      archivedAtMs: 0,
      updatedAt: FieldValue.serverTimestamp(),
    });
    await accountRef.update({
      activePanelId: params.panelId,
      syncStatus: "CONNECTED",
      connectionStatus: "CONNECTED",
      updatedAt: FieldValue.serverTimestamp(),
    });

    const subscriberCount = Number(backupSnap.get("subscriberCount") || 0);
    const backupType = String(backupSnap.get("backupType") || "MANUAL");
    const logId = `restore_${nowMs}`;
    await accountRef.collection("sync_logs").doc(logId).set({
      logId,
      userId: params.userId,
      panelId: params.panelId,
      eventType: "BACKUP_RESTORED",
      status: "SUCCESS",
      syncedCount: subscriberCount,
      onlineCount: 0,
      offlineCount: 0,
      message: `Restored backup ${params.backupId} (${backupType}).`,
      source: "CLOUD_BACKEND",
      timestampMs: nowMs,
      createdAt: FieldValue.serverTimestamp(),
    });

    return {
      restoredPanelId: params.panelId,
      subscriberCount,
      backupType,
    };
  }

  async sendNoticeFcmPush(noticeId: string, title: string, description: string, pushSequence: number): Promise<number> {
    if (!this.messaging) return 0;
    const tokensSnap = await this.db.collectionGroup("fcm_tokens").get();
    const tokens = Array.from(
      new Set(
        tokensSnap.docs
          .map((d) => (d.get("token") as string) || "")
          .filter((t) => t.length >= 20)
      )
    );
    if (tokens.length === 0) return 0;

    let sent = 0;
    for (let i = 0; i < tokens.length; i += 500) {
      const chunk = tokens.slice(i, i + 500);
      const res = await this.messaging.sendEachForMulticast({
        tokens: chunk,
        notification: {
          title,
          body: description.slice(0, 200),
        },
        data: {
          noticeId,
          title,
          description: description.slice(0, 500),
          pushSequence: String(pushSequence),
          updatedAtMs: String(Date.now()),
        },
        android: {
          priority: "high",
          notification: {
            channelId: "rocket_care_notices",
          },
        },
      });
      sent += res.successCount;
    }
    return sent;
  }
}
