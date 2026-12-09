import crypto from "crypto";
import express, { Request, Response, NextFunction } from "express";
import { Auth } from "firebase-admin/auth";
import { FieldValue, Firestore } from "firebase-admin/firestore";
import { Messaging } from "firebase-admin/messaging";
import { CloudSyncEngine } from "../sync/syncEngine";
import { assertSafePanelUrl, isMasterKeyConfigured } from "../crypto/vault";
import { IspPanelClient } from "../panel/ispPanelClient";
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

  const configuredDatabaseId =
    process.env.FIRESTORE_DATABASE_ID ||
    "ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971";

  app.get("/health", (_req, res) => {
    res.json({
      ok: true,
      service: "rocket-cloud-connect",
      region: "asia-southeast1",
      databaseId: configuredDatabaseId,
      vaultConfigured: isMasterKeyConfigured(),
      timestampMs: Date.now(),
    });
  });

  app.get("/v1/cloud/status", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    const admin = await isVerifiedAdmin(user);
    const snap = await deps.db.collection("cloud_accounts").doc(user.uid).get();
    res.json({
      ok: true,
      userId: user.uid,
      email: user.email,
      emailVerified: user.emailVerified,
      role: admin ? "ADMIN" : "CUSTOMER",
      adminAuthorized: admin,
      activePanelId: snap.exists ? String(snap.get("activePanelId") || "") : "",
      syncStatus: snap.exists ? String(snap.get("syncStatus") || "DISCONNECTED") : "DISCONNECTED",
      lastSyncAtMs: snap.exists ? Number(snap.get("lastSyncAtMs") || 0) : 0,
      lastBackupAtMs: snap.exists ? Number(snap.get("lastBackupAtMs") || 0) : 0,
      vaultConfigured: isMasterKeyConfigured(),
      region: "asia-southeast1",
      databaseId: configuredDatabaseId,
      timestampMs: Date.now(),
    });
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
      res.status(400).json({
        ok: false,
        error: err instanceof Error ? err.message : "Panel authentication failed.",
      });
    }
  });

  app.post("/v1/cloud/panels/test", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const { panelUrl, panelUsername, panelPassword, apiKey } = req.body || {};
    try {
      assertSafePanelUrl(String(panelUrl || ""));
      const probe = await panelClient.verifyAndProbe({
        panelUrl: String(panelUrl),
        username: String(panelUsername || ""),
        password: String(panelPassword || ""),
        apiKey: typeof apiKey === "string" ? apiKey : undefined,
      });
      res.json({ ok: true, ...probe });
    } catch (err) {
      res.status(400).json({
        ok: false,
        error: err instanceof Error ? err.message : "Connection test failed.",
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
    const activePanels = await accountRef.collection("panels").where("status", "==", "ACTIVE").get();
    const nowMs = Date.now();
    for (const doc of activePanels.docs) {
      if (doc.id !== panelId) {
        await doc.ref.update({
          status: "ARCHIVED",
          archivedAtMs: nowMs,
          updatedAt: FieldValue.serverTimestamp(),
        });
      }
    }
    await targetRef.update({
      status: "ACTIVE",
      archivedAtMs: 0,
      updatedAt: FieldValue.serverTimestamp(),
    });
    await accountRef.update({
      activePanelId: panelId,
      syncStatus: "CONNECTED",
      updatedAt: FieldValue.serverTimestamp(),
    });
    res.json({ ok: true, activePanelId: panelId });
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
      updatedAt: FieldValue.serverTimestamp(),
    });
    await deps.db.collection("server_vault").doc(user.uid).collection("panels").doc(panelId).delete();
    await accountRef.update({
      activePanelId: "",
      syncStatus: "DISCONNECTED",
      updatedAt: FieldValue.serverTimestamp(),
    });
    res.json({ ok: true });
  });

  app.post("/v1/cloud/sync/trigger", requireAuth, async (req: AuthenticatedRequest, res: Response) => {
    const user = req.authUser!;
    if (!(await isVerifiedAdmin(user))) {
      res.status(403).json({ error: "Admin authorization required." });
      return;
    }
    const accountSnap = await deps.db.collection("cloud_accounts").doc(user.uid).get();
    const panelId = String(req.body?.panelId || accountSnap.get("activePanelId") || "").trim();
    if (!panelId) {
      res.status(400).json({ error: "No active ISP Panel configured." });
      return;
    }
    try {
      const outcome = await syncEngine.syncPanelWithRetry(user.uid, panelId, "MANUAL_ADMIN_TRIGGER");
      res.json({ ok: true, ...outcome });
    } catch (err) {
      res.status(502).json({
        ok: false,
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
