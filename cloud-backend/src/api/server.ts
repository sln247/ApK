import { syncHealth, expectedSyncIntervalMs } from "../sync/syncHealth";
import crypto from "crypto";
import express, { Request, Response, NextFunction } from "express";
import { Auth } from "firebase-admin/auth";
import { FieldValue, Firestore } from "firebase-admin/firestore";
import { Messaging } from "firebase-admin/messaging";
import {
  CloudConnectLifecycleState,
  CloudDataHealth,
  CloudSyncEngine,
  formatCloudConnectStateLabel,
  isPanelAuthError,
  isPanelSessionExpiredError,
} from "../sync/syncEngine";
import { assertSafePanelUrl, isMasterKeyConfigured } from "../crypto/vault";
import { IspPanelClient, PanelDiagnosticError } from "../panel/ispPanelClient";
import { isSupportedAppId, UpdateManager } from "../updates/updateManager";

export interface AuthenticatedUser {
  uid: string;
  email: string;
  emailVerified: boolean;
  name: string;
}

interface AuthenticatedRequest extends Request {
  authUser?: AuthenticatedUser;
}

export class SlidingWindowRateLimiter {
  private readonly hits = new Map<string, number[]>();

  constructor(
    private readonly maxRequests: number,
    private readonly windowMs: number
  ) {}

  allow(key: string, nowMs: number = Date.now()): boolean {
    const cutoff = nowMs - this.windowMs;
    const recent = (this.hits.get(key) || []).filter((ts) => ts > cutoff);
    if (recent.length >= this.maxRequests) {
      this.hits.set(key, recent);
      return false;
    }
    recent.push(nowMs);
    this.hits.set(key, recent);
    return true;
  }
}

export function createCloudConnectApp(deps: {
  db: Firestore;
  auth: Auth;
  messaging?: Messaging | null;
  panelClient?: IspPanelClient;
}): express.Express {
  const app = express();
  app.use(express.json({ limit: "256kb" }));

  const panelClient = deps.panelClient || new IspPanelClient();
  const syncEngine = new CloudSyncEngine(deps.db, deps.messaging || null, panelClient);
  const updateManager = new UpdateManager(deps.db);
  const limiter = new SlidingWindowRateLimiter(60, 60_000);
  const publicUpdateLimiter = new SlidingWindowRateLimiter(120, 60_000);

  const isValidCiPublishToken = (req: Request): boolean => {
    const expected = (process.env.CLOUD_CONNECT_CI_TOKEN || "").trim();
    if (expected.length < 16) return false;
    const rawHeader = String(req.headers["x-ci-publish-token"] || "").trim() ||
      (String(req.headers.authorization || "").startsWith("Bearer ")
        ? String(req.headers.authorization || "").slice(7).trim()
        : "");
    if (!rawHeader) return false;
    const a = Buffer.from(rawHeader, "utf8");
    const b = Buffer.from(expected, "utf8");
    if (a.length !== b.length) return false;
    return crypto.timingSafeEqual(a, b);
  };

  const requireAuth = async (req: AuthenticatedRequest, res: Response, next: NextFunction) => {
    try {
      const authHeader = req.headers.authorization || "";
      if (!authHeader.startsWith("Bearer ")) {
        res.status(401).json({ error: "Missing Bearer ID token." });
        return;
      }
      const idToken = authHeader.slice(7).trim();
      const decoded = await deps.auth.verifyIdToken(idToken, true);
      if (!limiter.allow(decoded.uid)) {
        res.status(429).json({ error: "Rate limit exceeded. Retry shortly." });
        return;
      }
      req.authUser = {
        uid: decoded.uid,
        email: decoded.email || "",
        emailVerified: Boolean(decoded.email_verified),
        name: (decoded.name as string) || decoded.email || "Rocket User",
      };
      next();
    } catch (err) {
      const msg = err instanceof Error ? err.message : "Unauthorized";
      res.status(401).json({ error: msg });
    }
  };

  const isVerifiedAdmin = async (user: AuthenticatedUser): Promise<boolean> => {
    const allowlist = (process.env.ADMIN_EMAILS || "sidratulmuntahahumaysha@gmail.com")
      .split(",")
      .map((s) => s.trim().toLowerCase())
      .filter(Boolean);
    if (user.emailVerified && allowlist.includes(user.email.toLowerCase())) {
      return true;
    }
    const adminDoc = await deps.db.collection("admins").doc(user.uid).get();
    return adminDoc.exists;
  };

  const recordAuditEvent = async (params: {
    userId: string;
    panelId?: string;
    eventType: string;
    status: "SUCCESS" | "ERROR";
    message: string;
  }): Promise<void> => {
    try {
      const nowMs = Date.now();
      const suffix = crypto.randomBytes(3).toString("hex");
      const logId = `audit_${params.eventType.toLowerCase()}_${nowMs}_${suffix}`;
      await deps.db
        .collection("cloud_accounts")
        .doc(params.userId)
        .collection("sync_logs")
        .doc(logId)
        .set({
          logId,
          userId: params.userId,
          panelId: String(params.panelId || ""),
          eventType: params.eventType,
          status: params.status,
          syncedCount: 0,
          onlineCount: 0,
          offlineCount: 0,
          message: params.message.slice(0, 300),
          source: "API_ADMIN",
          timestampMs: nowMs,
          createdAt: FieldValue.serverTimestamp(),
        });
    } catch {
      // Best-effort audit write must not break completed state transitions.
    }
  };

  const configuredDatabaseId =
    process.env.FIRESTORE_DATABASE_ID ||
    "ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971";

  app.get("/health", (_req, res) => {
    const sync = syncHealth.snapshot(Date.now(), expectedSyncIntervalMs());
    const vaultConfigured = isMasterKeyConfigured();
    const status = !vaultConfigured
      ? "degraded"
      : sync.status === "OK"
      ? "ok"
      : sync.status === "NOT_STARTED"
      ? "starting"
      : sync.status === "DISABLED"
      ? "disabled"
      : "degraded";
    res.json({
      ok: true, // process liveness only; see `status`, `vaultConfigured`, and `sync`
      status,
      sync,
      service: "rocket-cloud-connect",
      region: "asia-southeast1",
      databaseId: configuredDatabaseId,
      vaultConfigured,
      commitSha: (process.env.RENDER_GIT_COMMIT || "").trim(),
      timestampMs: Date.now(),
    });
  });

  app.get("/v1/cloud/status", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    const admin = await isVerifiedAdmin(user);
    const accountRef = deps.db.collection("cloud_accounts").doc(user.uid);
    const snap = await accountRef.get();
    const panelsSnap = await accountRef.collection("panels").get();
    const MONITORING_STALE_MS = 12 * 60 * 60 * 1000;
    const nowMs = Date.now();
    const panels = panelsSnap.docs.map((doc) => {
      const data = doc.data() || {};
      const panelLastSyncAtMs = Number(data.lastSyncAtMs || 0);
      const onlineCount = Number(data.onlineCount || 0);
      const offlineCount = Number(data.offlineCount || 0);
      const unknownCount = Number(data.unknownCount || 0);
      const totalMonitored =
        data.totalMonitored !== undefined
          ? Number(data.totalMonitored || 0)
          : onlineCount + offlineCount + unknownCount;
      const subscriberCount = Number(data.subscriberCount || 0);
      const unmonitoredCount =
        data.unmonitoredCount !== undefined
          ? Number(data.unmonitoredCount || 0)
          : Math.max(0, subscriberCount - totalMonitored);
      const monitoringComplete = data.monitoringComplete !== false;
      const panelIsStale =
        panelLastSyncAtMs <= 0 ||
        nowMs - panelLastSyncAtMs > MONITORING_STALE_MS ||
        !monitoringComplete ||
        data.isStale === true ||
        String(data.status || "") === "AUTH_REQUIRED";
      const monitoringFreshness =
        panelLastSyncAtMs <= 0 ? "UNAVAILABLE" : panelIsStale ? "STALE" : "FRESH";
      const panelId = String(data.panelId || doc.id);
      const panelStatus = String(data.status || "DISCONNECTED");
      const credentialStatus = String(data.credentialStatus || "UNSET");
      const panelLastSyncStatus = String(data.lastSyncStatus || "");
      const panelLastSyncError = String(data.lastSyncError || "");
      const storedLifecycle = String(data.cloudConnectState || "").toUpperCase();
      const rawSessionState = String(data.sessionState || "").toUpperCase();
      const hasEncryptedSession = Boolean(data.hasEncryptedSession);
      const sessionState =
        rawSessionState ||
        (panelStatus === "DISCONNECTED"
          ? "NONE"
          : storedLifecycle === "SESSION_EXPIRED" || isPanelSessionExpiredError(panelLastSyncError)
          ? "EXPIRED"
          : panelStatus === "AUTH_REQUIRED" || credentialStatus === "AUTH_FAILED"
          ? "INVALID"
          : hasEncryptedSession || panelLastSyncAtMs > 0
          ? "ACTIVE"
          : "NONE");
      const panelCloudConnectState: CloudConnectLifecycleState = (() => {
        if (syncEngine.isSyncInFlight(user.uid, panelId)) {
          return "SYNCING";
        }
        if (
          storedLifecycle === "SESSION_EXPIRED" ||
          sessionState === "EXPIRED" ||
          isPanelSessionExpiredError(panelLastSyncError)
        ) {
          return "SESSION_EXPIRED";
        }
        if (
          panelStatus === "AUTH_REQUIRED" ||
          credentialStatus === "AUTH_FAILED" ||
          storedLifecycle === "AUTH_REQUIRED"
        ) {
          return "AUTH_REQUIRED";
        }
        if (panelStatus === "DISCONNECTED" || !String(data.panelUrl || "")) {
          return "NOT_CONNECTED";
        }
        if (panelLastSyncAtMs <= 0 && panelLastSyncStatus === "SYNCING") {
          return "SYNCING";
        }
        if (panelLastSyncAtMs <= 0 && storedLifecycle === "AUTHENTICATED") {
          return "AUTHENTICATED";
        }
        if (monitoringComplete && !panelIsStale && panelLastSyncAtMs > 0) {
          return "CONNECTED";
        }
        return "DEGRADED";
      })();
      const panelDataHealth: CloudDataHealth =
        panelCloudConnectState === "CONNECTED" &&
        monitoringComplete &&
        !panelIsStale &&
        panelLastSyncAtMs > 0
          ? "HEALTHY"
          : panelCloudConnectState === "NOT_CONNECTED" ||
            panelCloudConnectState === "AUTH_REQUIRED" ||
            panelCloudConnectState === "SESSION_EXPIRED" ||
            panelCloudConnectState === "AUTHENTICATED" ||
            panelLastSyncAtMs <= 0
          ? "UNAUTHENTICATED"
          : "DEGRADED";

      return {
        panelId,
        userId: String(data.userId || user.uid),
        panelName: String(data.panelName || ""),
        panelUrl: String(data.panelUrl || ""),
        panelUsername: String(data.panelUsername || ""),
        status: panelStatus,
        credentialStatus,
        cloudConnectState: panelCloudConnectState,
        cloudConnectStateLabel: formatCloudConnectStateLabel(panelCloudConnectState),
        dataHealth: panelDataHealth,
        sessionState,
        hasEncryptedSession,
        lastSessionValidatedAtMs: Number(data.lastSessionValidatedAtMs || 0),
        lastSuccessfulConnectionMs: Number(data.lastSuccessfulConnectionMs || 0),
        lastSyncAtMs: panelLastSyncAtMs,
        lastSyncStatus: panelLastSyncStatus,
        lastSyncError: panelLastSyncError,
        subscriberCount,
        onlineCount,
        offlineCount,
        unknownCount,
        totalMonitored,
        unmonitoredCount,
        monitoringComplete,
        isStale: panelIsStale,
        monitoringFreshness,
        lastSyncBatchId: String(data.lastSyncBatchId || ""),
        lastSuccessfulSnapshotAtMs: Number(data.lastSuccessfulSnapshotAtMs || 0),
        lastSuccessfulSubscriberSnapshotAtMs: Number(data.lastSuccessfulSubscriberSnapshotAtMs || 0),
        completenessReason: String(data.completenessReason || ""),
        snapshotDiagnostics: {
          headerFound: Boolean(data.headerFound),
          usedAjaxFallback: Boolean(data.usedAjaxFallback),
          completenessReason: String(data.completenessReason || ""),
          expectedPages: Number(data.clientExpectedPages || 0),
          pagesFetched: Number(data.clientPagesFetched || 0),
          expectedTotalEntries: Number(data.clientExpectedTotalEntries || 0),
          rowsParsed: Number(data.clientRowsParsed || 0),
          uniqueSubscribers: Number(data.clientUniqueSubscribers || 0),
          rejectedRows: Number(data.clientRejectedRows || 0),
          duplicateRows: Number(data.clientDuplicateRows || 0),
          panelBatchCount: Number(data.panelBatchCount || 0),
          globalBatchCount: Number(data.globalBatchCount || 0),
          monitoringPagesFetched: Number(data.monitoringPagesFetched || 0),
          monitoringDiagnostics: {
            recordsTotal: Number(data.monitoringRecordsTotal || 0),
            rowsParsed: Number(data.monitoringRowsParsed || 0),
            uniqueMonitored: Number(data.monitoringUniqueMonitored || totalMonitored),
            rejectedRows: Number(data.monitoringRejectedRows || 0),
            duplicateRows: Number(
              data.monitoringDuplicateRows ??
                Math.max(
                  0,
                  Number(data.monitoringRowsParsed || 0) -
                    Number(data.monitoringUniqueMonitored || totalMonitored)
                )
            ),
            monitoringComplete,
            matchedSubscribersCount: Number(data.monitoringMatchedCount || 0),
            matchedByAliasCount: Number(data.monitoringMatchedByAliasCount || 0),
            unmatchedMonitoringCount: Number(data.monitoringUnmatchedCount || 0),
            unmonitoredSubscribersCount: Number(data.unmonitoredSubscribersCount ?? unmonitoredCount),
            unmonitoredByConnectionStatus: {
              ACTIVE: Number(data.unmonitoredActiveCount || 0),
              DUE: Number(data.unmonitoredDueCount || 0),
              SUSPENDED: Number(data.unmonitoredSuspendedCount || 0),
              EXPIRED: Number(data.unmonitoredExpiredCount || 0),
              UNKNOWN: Number(data.unmonitoredUnknownCount || 0),
            },
            pingPopulatedCount: Number(data.pingPopulatedCount || 0),
            rxRatePopulatedCount: Number(data.rxRatePopulatedCount || 0),
            txRatePopulatedCount: Number(data.txRatePopulatedCount || 0),
            rxTotalPopulatedCount: Number(data.rxTotalPopulatedCount || 0),
            txTotalPopulatedCount: Number(data.txTotalPopulatedCount || 0),
          },
          endpointDiscovery: data.endpointDiscovery || null,
        },
        archivedAtMs: Number(data.archivedAtMs || 0),
      };
    });

    const recordedActiveId = snap.exists ? String(snap.get("activePanelId") || "") : "";
    const activePanel =
      panels.find((p) => recordedActiveId && p.panelId === recordedActiveId) ||
      panels.find((p) => p.status === "ACTIVE" || p.status === "AUTH_REQUIRED") ||
      null;
    const effectiveActivePanelId = activePanel?.panelId || recordedActiveId;
    const rawSyncStatus = snap.exists ? String(snap.get("syncStatus") || "DISCONNECTED") : "DISCONNECTED";
    const rawConnectionStatus = snap.exists ? String(snap.get("connectionStatus") || "") : "";
    const rawCloudConnectState = snap.exists
      ? String(snap.get("cloudConnectState") || "").toUpperCase()
      : "";
    const rawSessionState = snap.exists ? String(snap.get("sessionState") || "").toUpperCase() : "";
    const syncErrorMessage = String(
      activePanel?.lastSyncError || (snap.exists ? snap.get("syncErrorMessage") || "" : "")
    );
    const lastSyncAtMs = Math.max(
      snap.exists ? Number(snap.get("lastSyncAtMs") || 0) : 0,
      activePanel?.lastSyncAtMs || 0
    );

    const connectionStatus = (() => {
      if (
        activePanel?.status === "AUTH_REQUIRED" ||
        activePanel?.credentialStatus === "AUTH_FAILED" ||
        rawConnectionStatus === "AUTH_REQUIRED" ||
        rawSyncStatus === "PANEL_AUTH_REQUIRED" ||
        rawCloudConnectState === "SESSION_EXPIRED" ||
        rawCloudConnectState === "AUTH_REQUIRED"
      ) {
        return "AUTH_REQUIRED";
      }
      if (
        activePanel?.status === "ACTIVE" ||
        (effectiveActivePanelId &&
          (rawConnectionStatus === "CONNECTED" ||
            rawSyncStatus === "CONNECTED" ||
            rawSyncStatus === "SYNCING"))
      ) {
        return "CONNECTED";
      }
      if (rawConnectionStatus) return rawConnectionStatus;
      return "DISCONNECTED";
    })();

    const lastSyncStatus = (() => {
      const stored = snap.exists ? String(snap.get("lastSyncStatus") || "") : "";
      if (connectionStatus === "AUTH_REQUIRED") return "AUTH_REQUIRED";
      if (stored) return stored;
      if (syncErrorMessage) return "FAILED";
      if (lastSyncAtMs > 0) return "SYNCED";
      if (rawSyncStatus === "ERROR") return "FAILED";
      return "IDLE";
    })();

    const isStale =
      lastSyncAtMs <= 0 ||
      nowMs - lastSyncAtMs > MONITORING_STALE_MS ||
      lastSyncStatus === "FAILED" ||
      lastSyncStatus === "AUTH_REQUIRED" ||
      (activePanel ? activePanel.isStale : true);
    const monitoringFreshness =
      lastSyncAtMs <= 0 ? "UNAVAILABLE" : isStale ? "STALE" : "FRESH";
    const monitoringComplete = activePanel?.monitoringComplete ?? false;

    const cloudConnectState: CloudConnectLifecycleState = (() => {
      if (effectiveActivePanelId && syncEngine.isSyncInFlight(user.uid, effectiveActivePanelId)) {
        return "SYNCING";
      }
      if (
        activePanel?.cloudConnectState === "SESSION_EXPIRED" ||
        rawCloudConnectState === "SESSION_EXPIRED" ||
        rawSessionState === "EXPIRED" ||
        isPanelSessionExpiredError(syncErrorMessage)
      ) {
        return "SESSION_EXPIRED";
      }
      if (connectionStatus === "AUTH_REQUIRED" || rawCloudConnectState === "AUTH_REQUIRED") {
        return "AUTH_REQUIRED";
      }
      if (connectionStatus === "DISCONNECTED" || !effectiveActivePanelId) {
        return "NOT_CONNECTED";
      }
      if (activePanel?.cloudConnectState === "SYNCING" || lastSyncStatus === "SYNCING") {
        return "SYNCING";
      }
      if (
        activePanel?.cloudConnectState === "AUTHENTICATED" ||
        (rawCloudConnectState === "AUTHENTICATED" && lastSyncAtMs <= 0)
      ) {
        return "AUTHENTICATED";
      }
      if (monitoringComplete && !isStale && lastSyncAtMs > 0) {
        return "CONNECTED";
      }
      return "DEGRADED";
    })();

    const dataHealth: CloudDataHealth =
      cloudConnectState === "CONNECTED" && monitoringComplete && !isStale && lastSyncAtMs > 0
        ? "HEALTHY"
        : cloudConnectState === "NOT_CONNECTED" ||
          cloudConnectState === "AUTH_REQUIRED" ||
          cloudConnectState === "SESSION_EXPIRED" ||
          cloudConnectState === "AUTHENTICATED" ||
          lastSyncAtMs <= 0
        ? "UNAUTHENTICATED"
        : "DEGRADED";
    const sessionState =
      activePanel?.sessionState ||
      rawSessionState ||
      (cloudConnectState === "SESSION_EXPIRED"
        ? "EXPIRED"
        : cloudConnectState === "AUTH_REQUIRED"
        ? "INVALID"
        : cloudConnectState === "NOT_CONNECTED"
        ? "NONE"
        : "ACTIVE");

    res.json({
      ok: true,
      userId: user.uid,
      email: user.email,
      emailVerified: user.emailVerified,
      role: admin ? "ADMIN" : "CUSTOMER",
      adminAuthorized: admin,
      activePanelId: effectiveActivePanelId,
      connectionStatus,
      syncStatus: connectionStatus === "AUTH_REQUIRED"
        ? "PANEL_AUTH_REQUIRED"
        : connectionStatus === "CONNECTED"
        ? "CONNECTED"
        : rawSyncStatus,
      lastSyncStatus,
      cloudConnectState,
      cloudConnectStateLabel: formatCloudConnectStateLabel(cloudConnectState),
      dataHealth,
      sessionState,
      sessionExpired: cloudConnectState === "SESSION_EXPIRED",
      hasEncryptedSession: activePanel?.hasEncryptedSession ?? false,
      lastSessionValidatedAtMs: activePanel?.lastSessionValidatedAtMs ?? 0,
      syncErrorMessage,
      lastSyncAtMs,
      lastBackupAtMs: snap.exists ? Number(snap.get("lastBackupAtMs") || 0) : 0,
      unknownCount: activePanel?.unknownCount ?? 0,
      totalMonitored: activePanel?.totalMonitored ?? 0,
      unmonitoredCount: activePanel?.unmonitoredCount ?? 0,
      monitoringComplete,
      isStale,
      monitoringFreshness,
      monitoringDiagnostics: activePanel?.snapshotDiagnostics?.monitoringDiagnostics || null,
      endpointDiscovery: activePanel?.snapshotDiagnostics?.endpointDiscovery || null,
      activePanel,
      panels,
      vaultConfigured: isMasterKeyConfigured(),
      region: "asia-southeast1",
      databaseId: configuredDatabaseId,
      timestampMs: nowMs,
    });
  });

  // Read-only admin audit endpoint for the existing per-account Firestore sync_logs collection.
  app.get("/v1/cloud/sync-logs", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }

    const rawLimit = req.query.limit === undefined ? "25" : String(req.query.limit);
    if (!/^\d+$/.test(rawLimit)) {
      res.status(400).json({ error: "limit must be an integer between 1 and 100." });
      return;
    }
    const requestedLimit = Number(rawLimit);
    if (!Number.isSafeInteger(requestedLimit) || requestedLimit < 1 || requestedLimit > 100) {
      res.status(400).json({ error: "limit must be an integer between 1 and 100." });
      return;
    }

    try {
      const snapshot = await deps.db
        .collection("cloud_accounts")
        .doc(user.uid)
        .collection("sync_logs")
        .orderBy("timestampMs", "desc")
        .limit(requestedLimit)
        .get();

      const logs = snapshot.docs.map((doc) => {
        const data = doc.data() || {};
        return {
          logId: String(data.logId || doc.id),
          panelId: String(data.panelId || ""),
          eventType: String(data.eventType || ""),
          status: String(data.status || "UNKNOWN"),
          syncedCount: Number(data.syncedCount || 0),
          onlineCount: Number(data.onlineCount || 0),
          offlineCount: Number(data.offlineCount || 0),
          unknownCount: Number(data.unknownCount || 0),
          totalMonitored: Number(data.totalMonitored || 0),
          unmonitoredCount: Number(data.unmonitoredCount || 0),
          monitoringComplete: data.monitoringComplete === true,
          monitoringRecordsTotal: Number(data.monitoringRecordsTotal || 0),
          monitoringDuplicateRows: Number(data.monitoringDuplicateRows || 0),
          monitoringMatchedCount: Number(data.monitoringMatchedCount || 0),
          monitoringMatchedByAliasCount: Number(data.monitoringMatchedByAliasCount || 0),
          unmonitoredActiveCount: Number(data.unmonitoredActiveCount || 0),
          unmonitoredDueCount: Number(data.unmonitoredDueCount || 0),
          unmonitoredSuspendedCount: Number(data.unmonitoredSuspendedCount || 0),
          unmonitoredExpiredCount: Number(data.unmonitoredExpiredCount || 0),
          unmonitoredUnknownCount: Number(data.unmonitoredUnknownCount || 0),
          message: String(data.message || "").slice(0, 400),
          source: String(data.source || ""),
          timestampMs: Number(data.timestampMs || 0),
        };
      });

      res.set("Cache-Control", "no-store");
      res.json({ ok: true, count: logs.length, logs });
    } catch {
      res.status(500).json({ ok: false, error: "Failed to load sync history." });
    }
  });

  app.post("/v1/cloud/account/bootstrap", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    const admin = await isVerifiedAdmin(user);
    const accountRef = deps.db.collection("cloud_accounts").doc(user.uid);
    const snap = await accountRef.get();
    if (!snap.exists) {
      await accountRef.set({
        userId: user.uid,
        email: user.email,
        displayName: user.name.slice(0, 80),
        role: admin ? "ADMIN" : "CUSTOMER",
        activePanelId: "",
        syncStatus: "DISCONNECTED",
        connectionStatus: "DISCONNECTED",
        cloudConnectState: "NOT_CONNECTED",
        dataHealth: "UNAUTHENTICATED",
        sessionState: "NONE",
        lastSyncStatus: "IDLE",
        syncErrorMessage: "",
        lastSyncAtMs: 0,
        lastBackupAtMs: 0,
        autoBackupEnabled: true,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      });
    }
    res.json({
      ok: true,
      userId: user.uid,
      role: admin ? "ADMIN" : "CUSTOMER",
      activePanelId: snap.exists ? (snap.get("activePanelId") as string) || "" : "",
    });
  });

  app.post("/v1/cloud/panels/connect", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const { panelName, panelUrl, panelUsername, panelPassword, apiKey } = req.body || {};
    if (
      typeof panelUrl !== "string" ||
      typeof panelUsername !== "string" ||
      typeof panelPassword !== "string" ||
      panelUsername.trim().length < 1 ||
      panelPassword.length < 1
    ) {
      res.status(400).json({ error: "panelUrl, panelUsername, and panelPassword are required." });
      return;
    }
    try {
      const result = await syncEngine.connectOrReplacePanel({
        userId: user.uid,
        email: user.email,
        displayName: user.name,
        panelName: typeof panelName === "string" ? panelName : "",
        panelUrl,
        username: panelUsername,
        password: panelPassword,
        apiKey: typeof apiKey === "string" ? apiKey : undefined,
      });
      res.json({ ok: true, ...result });
    } catch (err) {
      const diagErr = err instanceof PanelDiagnosticError ? err : null;
      const sessionExpired = isPanelSessionExpiredError(err);
      const authRequired = isPanelAuthError(err);
      const cloudConnectState: CloudConnectLifecycleState = sessionExpired
        ? "SESSION_EXPIRED"
        : authRequired
        ? "AUTH_REQUIRED"
        : "NOT_CONNECTED";
      res.status(400).json({
        ok: false,
        authRequired,
        sessionExpired,
        cloudConnectState,
        cloudConnectStateLabel: formatCloudConnectStateLabel(cloudConnectState),
        dataHealth: "UNAUTHENTICATED" as CloudDataHealth,
        code: diagErr?.code || (authRequired ? "INVALID_CREDENTIALS" : "BACKEND_API_ERROR"),
        statusLabel: diagErr?.statusLabel || (authRequired ? "Invalid Credentials" : "Backend/API Error"),
        failedStep: diagErr?.failedStep || "PANEL_CONNECT",
        error: err instanceof Error ? err.message : "Panel authentication failed.",
      });
    }
  });

  app.post("/v1/cloud/panels/test", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({
        ok: false,
        code: "BACKEND_API_ERROR",
        statusLabel: "Backend/API Error",
        failedStep: "ADMIN_AUTH",
        error: "Admin authorization required.",
      });
      return;
    }
    const { panelUrl, panelUsername, panelPassword, apiKey } = req.body || {};
    if (
      typeof panelUrl !== "string" ||
      typeof panelUsername !== "string" ||
      typeof panelPassword !== "string" ||
      panelUrl.trim().length < 1 ||
      panelUsername.trim().length < 1 ||
      panelPassword.length < 1
    ) {
      res.status(400).json({
        ok: false,
        code: "LOGIN_FORM_MISMATCH",
        statusLabel: "Login Form Mismatch",
        failedStep: "INPUT_VALIDATION",
        error: "panelUrl, panelUsername, and panelPassword are required.",
      });
      return;
    }
    try {
      assertSafePanelUrl(panelUrl);
      const probe = await panelClient.verifyAndProbe({
        panelUrl,
        username: panelUsername,
        password: panelPassword,
        apiKey: typeof apiKey === "string" ? apiKey : undefined,
      });
      res.json({
        ok: true,
        ...probe,
        code: probe.code || "AUTH_SUCCESS",
        statusLabel: probe.statusLabel || "Authentication Successful",
      });
    } catch (err) {
      if (err instanceof PanelDiagnosticError) {
        const httpStatus =
          err.code === "CONNECTION_TIMEOUT"
            ? 504
            : err.code === "DASHBOARD_ACCESS_FAILED" || err.code === "BACKEND_API_ERROR"
            ? 502
            : err.code === "INVALID_CREDENTIALS" ||
              err.code === "CSRF_VALIDATION_FAILED" ||
              err.code === "SESSION_COOKIE_FAILED"
            ? 401
            : 400;
        res.status(httpStatus).json({
          ok: false,
          authenticated: false,
          code: err.code,
          statusLabel: err.statusLabel,
          failedStep: err.failedStep,
          error: err.message,
          diagnostics: err.diagnostics || null,
        });
        return;
      }
      const msg = err instanceof Error ? err.message : "Connection test failed.";
      const lower = msg.toLowerCase();
      const fallbackCode = lower.includes("timeout")
        ? "CONNECTION_TIMEOUT"
        : isPanelAuthError(err)
        ? "INVALID_CREDENTIALS"
        : "BACKEND_API_ERROR";
      const fallbackLabel =
        fallbackCode === "CONNECTION_TIMEOUT"
          ? "Connection Timeout"
          : fallbackCode === "INVALID_CREDENTIALS"
          ? "Invalid Credentials"
          : "Backend/API Error";
      res.status(400).json({
        ok: false,
        authenticated: false,
        code: fallbackCode,
        statusLabel: fallbackLabel,
        failedStep: "PANEL_TEST",
        error: msg,
      });
    }
  });

  app.post("/v1/cloud/panels/switch", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const panelId = String(req.body?.panelId || "").trim();
    if (!panelId) {
      res.status(400).json({ error: "panelId is required." });
      return;
    }
    const accountRef = deps.db.collection("cloud_accounts").doc(user.uid);
    const targetRef = accountRef.collection("panels").doc(panelId);
    const targetSnap = await targetRef.get();
    if (!targetSnap.exists) {
      res.status(404).json({ error: "Target panel configuration not found." });
      return;
    }
    const activePanels = await accountRef.collection("panels").get();
    const nowMs = Date.now();
    for (const doc of activePanels.docs) {
      const st = String(doc.get("status") || "");
      if (doc.id !== panelId && (st === "ACTIVE" || st === "AUTH_REQUIRED")) {
        await doc.ref.update({
          status: "ARCHIVED",
          archivedAtMs: nowMs,
          updatedAt: FieldValue.serverTimestamp(),
        });
      }
    }
    const targetLastSyncAtMs = Number(targetSnap.get("lastSyncAtMs") || 0);
    const targetMonitoringComplete = targetSnap.get("monitoringComplete") !== false && targetLastSyncAtMs > 0;
    const targetSessionState = String(targetSnap.get("sessionState") || "NONE").toUpperCase();
    const targetLifecycle: CloudConnectLifecycleState =
      targetSessionState === "EXPIRED"
        ? "SESSION_EXPIRED"
        : targetSessionState === "INVALID"
        ? "AUTH_REQUIRED"
        : targetMonitoringComplete
        ? "CONNECTED"
        : targetLastSyncAtMs > 0
        ? "DEGRADED"
        : "AUTHENTICATED";
    const targetHealth: CloudDataHealth =
      targetLifecycle === "CONNECTED"
        ? "HEALTHY"
        : targetLifecycle === "DEGRADED"
        ? "DEGRADED"
        : "UNAUTHENTICATED";
    const targetConnectionStatus =
      targetLifecycle === "SESSION_EXPIRED" || targetLifecycle === "AUTH_REQUIRED"
        ? "AUTH_REQUIRED"
        : "CONNECTED";

    await targetRef.update({
      status: targetConnectionStatus === "AUTH_REQUIRED" ? "AUTH_REQUIRED" : "ACTIVE",
      cloudConnectState: targetLifecycle,
      dataHealth: targetHealth,
      archivedAtMs: 0,
      updatedAt: FieldValue.serverTimestamp(),
    });
    await accountRef.update({
      activePanelId: panelId,
      syncStatus: targetConnectionStatus === "AUTH_REQUIRED" ? "PANEL_AUTH_REQUIRED" : "CONNECTED",
      connectionStatus: targetConnectionStatus,
      cloudConnectState: targetLifecycle,
      dataHealth: targetHealth,
      sessionState: targetSessionState,
      syncErrorMessage: String(targetSnap.get("lastSyncError") || ""),
      updatedAt: FieldValue.serverTimestamp(),
    });
    await recordAuditEvent({
      userId: user.uid,
      panelId,
      eventType: "PANEL_SWITCH",
      status: "SUCCESS",
      message: `Switched active ISP panel to ${panelId}.`,
    });
    res.json({
      ok: true,
      activePanelId: panelId,
      connectionStatus: targetConnectionStatus,
      cloudConnectState: targetLifecycle,
      cloudConnectStateLabel: formatCloudConnectStateLabel(targetLifecycle),
      dataHealth: targetHealth,
    });
  });

  app.post("/v1/cloud/panels/disconnect", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const panelId = String(req.body?.panelId || "").trim();
    if (!panelId) {
      res.status(400).json({ error: "panelId is required." });
      return;
    }
    const accountRef = deps.db.collection("cloud_accounts").doc(user.uid);
    const panelRef = accountRef.collection("panels").doc(panelId);
    const panelSnap = await panelRef.get();
    if (!panelSnap.exists) {
      res.status(404).json({ error: "Target panel configuration not found." });
      return;
    }
    await panelRef.update({
      status: "DISCONNECTED",
      credentialStatus: "UNSET",
      cloudConnectState: "NOT_CONNECTED",
      dataHealth: "UNAUTHENTICATED",
      sessionState: "NONE",
      hasEncryptedSession: false,
      updatedAt: FieldValue.serverTimestamp(),
    });
    await deps.db.collection("server_vault").doc(user.uid).collection("panels").doc(panelId).delete();
    await accountRef.update({
      activePanelId: "",
      syncStatus: "DISCONNECTED",
      connectionStatus: "DISCONNECTED",
      cloudConnectState: "NOT_CONNECTED",
      dataHealth: "UNAUTHENTICATED",
      sessionState: "NONE",
      lastSyncStatus: "IDLE",
      syncErrorMessage: "",
      updatedAt: FieldValue.serverTimestamp(),
    });
    await recordAuditEvent({
      userId: user.uid,
      panelId,
      eventType: "PANEL_DISCONNECT",
      status: "SUCCESS",
      message: `Disconnected ISP panel ${panelId} and cleared vault credentials.`,
    });
    res.json({
      ok: true,
      cloudConnectState: "NOT_CONNECTED",
      cloudConnectStateLabel: formatCloudConnectStateLabel("NOT_CONNECTED"),
      dataHealth: "UNAUTHENTICATED",
    });
  });

  app.post("/v1/cloud/sync/trigger", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const accountRef = deps.db.collection("cloud_accounts").doc(user.uid);
    const accountSnap = await accountRef.get();
    const panelId = String(req.body?.panelId || accountSnap.get("activePanelId") || "").trim();
    if (!panelId) {
      res.status(400).json({ error: "No active ISP Panel configured." });
      return;
    }
    const panelSnap = await accountRef.collection("panels").doc(panelId).get();
    const panelStatus = panelSnap.exists ? String(panelSnap.get("status") || "") : "";
    const panelLifecycle = panelSnap.exists
      ? String(panelSnap.get("cloudConnectState") || "").toUpperCase()
      : "";
    const panelSessionState = panelSnap.exists
      ? String(panelSnap.get("sessionState") || "").toUpperCase()
      : "";
    if (
      panelStatus === "AUTH_REQUIRED" ||
      panelStatus === "DISCONNECTED" ||
      panelLifecycle === "SESSION_EXPIRED" ||
      panelLifecycle === "AUTH_REQUIRED" ||
      panelLifecycle === "NOT_CONNECTED" ||
      panelSessionState === "EXPIRED" ||
      panelSessionState === "INVALID"
    ) {
      const state: CloudConnectLifecycleState =
        panelStatus === "DISCONNECTED" || panelLifecycle === "NOT_CONNECTED"
          ? "NOT_CONNECTED"
          : panelLifecycle === "SESSION_EXPIRED" || panelSessionState === "EXPIRED"
          ? "SESSION_EXPIRED"
          : "AUTH_REQUIRED";
      const sessionExpired = state === "SESSION_EXPIRED";
      res.status(401).json({
        ok: false,
        authRequired: state !== "NOT_CONNECTED",
        sessionExpired,
        cloudConnectState: state,
        cloudConnectStateLabel: formatCloudConnectStateLabel(state),
        dataHealth: "UNAUTHENTICATED" as CloudDataHealth,
        connectionStatus: state === "NOT_CONNECTED" ? "DISCONNECTED" : "AUTH_REQUIRED",
        syncStatus: state === "NOT_CONNECTED" ? "DISCONNECTED" : "AUTH_REQUIRED",
        error: sessionExpired
          ? "ISP Panel session expired. Sign in again via Cloud Connect to resume sync."
          : "ISP Panel authentication required. Connect and verify panel credentials first.",
      });
      return;
    }

    try {
      const outcome = await syncEngine.syncPanelWithRetry(user.uid, panelId, "MANUAL_ADMIN_TRIGGER");
      const lifecycle: CloudConnectLifecycleState = outcome.monitoringComplete ? "CONNECTED" : "DEGRADED";
      const health: CloudDataHealth = outcome.monitoringComplete ? "HEALTHY" : "DEGRADED";
      res.json({
        ok: true,
        connectionStatus: "CONNECTED",
        syncStatus: outcome.monitoringComplete ? "SYNCED" : "PARTIAL",
        cloudConnectState: lifecycle,
        cloudConnectStateLabel: formatCloudConnectStateLabel(lifecycle),
        dataHealth: health,
        sessionExpired: false,
        ...outcome,
      });
    } catch (err) {
      const sessionExpired = isPanelSessionExpiredError(err);
      const authRequired = isPanelAuthError(err);
      const lifecycle: CloudConnectLifecycleState = sessionExpired
        ? "SESSION_EXPIRED"
        : authRequired
        ? "AUTH_REQUIRED"
        : "DEGRADED";
      const health: CloudDataHealth = authRequired ? "UNAUTHENTICATED" : "DEGRADED";
      res.status(502).json({
        ok: false,
        authRequired,
        sessionExpired,
        cloudConnectState: lifecycle,
        cloudConnectStateLabel: formatCloudConnectStateLabel(lifecycle),
        dataHealth: health,
        connectionStatus: authRequired ? "AUTH_REQUIRED" : "CONNECTED",
        syncStatus: authRequired ? "AUTH_REQUIRED" : "FAILED",
        error: err instanceof Error ? err.message : "Sync failed.",
      });
    }
  });

  app.post("/v1/cloud/backup/create", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const accountSnap = await deps.db.collection("cloud_accounts").doc(user.uid).get();
    const panelId = String(req.body?.panelId || accountSnap.get("activePanelId") || "").trim();
    if (!panelId) {
      res.status(400).json({ error: "No panel selected for backup." });
      return;
    }
    const backupId = await syncEngine.createBackupSnapshot({
      userId: user.uid,
      panelId,
      backupType: "MANUAL",
      reason: "Admin-triggered cloud backup",
    });
    await recordAuditEvent({
      userId: user.uid,
      panelId,
      eventType: "BACKUP_CREATE",
      status: "SUCCESS",
      message: `Created manual backup ${backupId}.`,
    });
    res.json({ ok: true, backupId });
  });

  app.post("/v1/cloud/backup/restore", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const accountSnap = await deps.db.collection("cloud_accounts").doc(user.uid).get();
    const panelId = String(req.body?.panelId || accountSnap.get("activePanelId") || "").trim();
    const backupId = String(req.body?.backupId || "").trim();
    if (!panelId || !backupId) {
      res.status(400).json({ error: "panelId and backupId are required." });
      return;
    }
    try {
      const outcome = await syncEngine.restoreBackupSnapshot({
        userId: user.uid,
        panelId,
        backupId,
      });
      await recordAuditEvent({
        userId: user.uid,
        panelId,
        eventType: "BACKUP_RESTORE",
        status: "SUCCESS",
        message: `Restored backup ${backupId}.`,
      });
      res.json({ ok: true, ...outcome });
    } catch (err) {
      res.status(404).json({
        ok: false,
        error: err instanceof Error ? err.message : "Restore failed.",
      });
    }
  });

  app.post("/v1/cloud/devices/revoke", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    const deviceId = String(req.body?.deviceId || "").trim();
    const revokeTokens = Boolean(req.body?.revokeAllTokens);
    if (!deviceId) {
      res.status(400).json({ error: "deviceId is required." });
      return;
    }
    await deps.db
      .collection("cloud_accounts")
      .doc(user.uid)
      .collection("devices")
      .doc(deviceId)
      .set(
        {
          authorized: false,
          revoked: true,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
    if (revokeTokens) {
      await deps.auth.revokeRefreshTokens(user.uid);
    }
    await recordAuditEvent({
      userId: user.uid,
      eventType: "DEVICE_REVOKE",
      status: "SUCCESS",
      message: revokeTokens
        ? `Revoked device ${deviceId} and refresh tokens.`
        : `Revoked device ${deviceId}.`,
    });
    res.json({ ok: true, revokedDeviceId: deviceId });
  });

  // Public Update Metadata endpoint (zero secrets or admin credentials)
  app.get("/v1/updates/:appId", async (req: Request, res: Response) => {
    const appId = String(req.params.appId || "").trim();
    if (!isSupportedAppId(appId)) {
      res.status(400).json({ error: "Invalid appId. Expected rocket_isp_manager or rocket_care." });
      return;
    }
    const clientIp = String(req.ip || req.headers["x-forwarded-for"] || "public").slice(0, 64);
    if (!publicUpdateLimiter.allow(`pub:${clientIp}`)) {
      res.status(429).json({ error: "Too many update checks. Retry shortly." });
      return;
    }
    try {
      const result = await updateManager.getPublicCurrentUpdate(appId);
      res.json({ ok: true, ...result });
    } catch (err) {
      res.status(500).json({ ok: false, error: err instanceof Error ? err.message : "Failed to load update." });
    }
  });

  app.get("/v1/updates/:appId/history", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const appId = String(req.params.appId || "").trim();
    if (!isSupportedAppId(appId)) {
      res.status(400).json({ error: "Invalid appId." });
      return;
    }
    try {
      const history = await updateManager.getReleaseHistory(appId);
      res.json({ ok: true, ...history });
    } catch (err) {
      res.status(500).json({ ok: false, error: err instanceof Error ? err.message : "Failed to load release history." });
    }
  });

  app.get("/v1/updates/:appId/rollback", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const appId = String(req.params.appId || "").trim();
    if (!isSupportedAppId(appId)) {
      res.status(400).json({ error: "Invalid appId." });
      return;
    }
    try {
      const rollbackState = await updateManager.getRollbackState(appId);
      res.json({ ok: true, ...rollbackState });
    } catch (err) {
      res.status(500).json({ ok: false, error: err instanceof Error ? err.message : "Failed to load rollback info." });
    }
  });

  app.post("/v1/updates/:appId/publish", async (req: AuthenticatedRequest, res: Response) => {
    const appId = String(req.params.appId || "").trim();
    if (!isSupportedAppId(appId)) {
      res.status(400).json({ error: "Invalid appId." });
      return;
    }
    let actorUid = "";
    if (isValidCiPublishToken(req)) {
      actorUid = "github_actions_ci";
    } else {
      const authHeader = String(req.headers.authorization || "");
      if (!authHeader.startsWith("Bearer ")) {
        res.status(401).json({ error: "Admin Bearer token or CI publish token required." });
        return;
      }
      try {
        const decoded = await deps.auth.verifyIdToken(authHeader.slice(7).trim(), true);
        const user: AuthenticatedUser = {
          uid: decoded.uid,
          email: decoded.email || "",
          emailVerified: Boolean(decoded.email_verified),
          name: (decoded.name as string) || decoded.email || "Rocket Admin",
        };
        if (!(await isVerifiedAdmin(user))) {
          res.status(403).json({ error: "Admin authorization required to publish updates." });
          return;
        }
        actorUid = user.uid;
      } catch (err) {
        res.status(401).json({ error: err instanceof Error ? err.message : "Unauthorized." });
        return;
      }
    }

    try {
      const body = req.body || {};
      const published = await updateManager.publishRelease({
        appId,
        versionCode: Number(body.versionCode),
        versionName: String(body.versionName || ""),
        releaseTag: typeof body.releaseTag === "string" ? body.releaseTag : undefined,
        apkDownloadUrl: typeof body.apkDownloadUrl === "string" ? body.apkDownloadUrl : undefined,
        apkSha256: typeof body.apkSha256 === "string" ? body.apkSha256 : undefined,
        apkSizeBytes: Number(body.apkSizeBytes || 0),
        signingCertSha256: typeof body.signingCertSha256 === "string" ? body.signingCertSha256 : undefined,
        releaseNotes: typeof body.releaseNotes === "string" ? body.releaseNotes : undefined,
        mandatory: Boolean(body.mandatory),
        minSupportedVersionCode: Number(body.minSupportedVersionCode || 0),
        deliveryMode: body.deliveryMode === "FIRESTORE_CHUNKS" ? "FIRESTORE_CHUNKS" : "DIRECT_HTTPS",
        packageBundleId: typeof body.packageBundleId === "string" ? body.packageBundleId : undefined,
        chunkCount: Number(body.chunkCount || 0),
        actorUid,
        isRollback: Boolean(body.isRollback),
        rollbackFromVersionCode: Number(body.rollbackFromVersionCode || 0),
        rollbackTargetVersionId: typeof body.rollbackTargetVersionId === "string" ? body.rollbackTargetVersionId : undefined,
      });
      res.json({ ok: true, release: published });
    } catch (err) {
      res.status(400).json({ ok: false, error: err instanceof Error ? err.message : "Publish failed." });
    }
  });

  app.post("/v1/updates/:appId/rollback", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const appId = String(req.params.appId || "").trim();
    if (!isSupportedAppId(appId)) {
      res.status(400).json({ error: "Invalid appId." });
      return;
    }
    try {
      const body = req.body || {};
      const outcome = await updateManager.rollbackRelease({
        appId,
        targetVersionId: typeof body.targetVersionId === "string" ? body.targetVersionId : undefined,
        newVersionCode: body.newVersionCode ? Number(body.newVersionCode) : undefined,
        newVersionName: typeof body.newVersionName === "string" ? body.newVersionName : undefined,
        newReleaseTag: typeof body.newReleaseTag === "string" ? body.newReleaseTag : undefined,
        newApkDownloadUrl: typeof body.newApkDownloadUrl === "string" ? body.newApkDownloadUrl : undefined,
        newApkSha256: typeof body.newApkSha256 === "string" ? body.newApkSha256 : undefined,
        signingCertSha256: typeof body.signingCertSha256 === "string" ? body.signingCertSha256 : undefined,
        mandatory: body.mandatory !== undefined ? Boolean(body.mandatory) : undefined,
        reason: typeof body.reason === "string" ? body.reason : undefined,
        actorUid: user.uid,
      });
      res.json({ ok: true, ...outcome });
    } catch (err) {
      res.status(400).json({ ok: false, error: err instanceof Error ? err.message : "Rollback failed." });
    }
  });

  app.post("/v1/updates/:appId/status", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const appId = String(req.params.appId || "").trim();
    if (!isSupportedAppId(appId)) {
      res.status(400).json({ error: "Invalid appId." });
      return;
    }
    try {
      const body = req.body || {};
      const status = typeof body.releaseStatus === "string" ? body.releaseStatus.toUpperCase() : undefined;
      if (status && status !== "ACTIVE" && status !== "DISABLED") {
        res.status(400).json({ error: "releaseStatus must be ACTIVE or DISABLED." });
        return;
      }
      const outcome = await updateManager.updateReleaseStatus({
        appId,
        releaseStatus: status as "ACTIVE" | "DISABLED" | undefined,
        mandatory: body.mandatory !== undefined ? Boolean(body.mandatory) : undefined,
        minSupportedVersionCode:
          body.minSupportedVersionCode !== undefined ? Number(body.minSupportedVersionCode) : undefined,
        actorUid: user.uid,
      });
      res.json({ ok: true, ...outcome });
    } catch (err) {
      res.status(400).json({ ok: false, error: err instanceof Error ? err.message : "Status update failed." });
    }
  });

  app.post("/v1/cloud/account/delete", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (req.body?.confirmPhrase !== "DELETE_MY_CLOUD_DATA") {
      res.status(400).json({ error: "Explicit confirmation phrase required." });
      return;
    }
    const accountRef = deps.db.collection("cloud_accounts").doc(user.uid);
    await deps.db.recursiveDelete(accountRef);
    await deps.db.recursiveDelete(deps.db.collection("server_vault").doc(user.uid));
    res.json({ ok: true, deletedUserId: user.uid });
  });

  return app;
}
