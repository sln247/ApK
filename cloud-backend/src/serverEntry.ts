import crypto from "node:crypto";
import fs from "node:fs";
import {
  AppOptions,
  cert,
  getApp,
  getApps,
  initializeApp,
  ServiceAccount,
} from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import { createCloudConnectApp } from "./api/server";
import { CloudSyncEngine, isBackgroundSchedulerEnabled } from "./sync/syncEngine";
import { expectedSyncIntervalMs, syncHealth } from "./sync/syncHealth";
import { IspPanelClient } from "./panel/ispPanelClient";
import { isMasterKeyConfigured } from "./crypto/vault";

export const DEFAULT_FIREBASE_PROJECT_ID = "gen-lang-client-0311178457";
export const DEFAULT_FIRESTORE_DATABASE_ID =
  "ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971";

type RawServiceAccountJson = ServiceAccount & {
  project_id?: string;
  client_email?: string;
  private_key?: string;
};

export type CredentialSource =
  | "FIREBASE_SERVICE_ACCOUNT"
  | "GOOGLE_APPLICATION_CREDENTIALS"
  | "ADC_DEFAULT";

export interface ResolvedFirebaseAdminConfig {
  options: AppOptions;
  projectId: string;
  databaseId: string;
  credentialSource: CredentialSource;
}

export function resolveFirebaseProjectId(env: NodeJS.ProcessEnv = process.env): string {
  return (
    (env.FIREBASE_PROJECT_ID || "").trim() ||
    (env.GCLOUD_PROJECT || "").trim() ||
    (env.GOOGLE_CLOUD_PROJECT || "").trim() ||
    DEFAULT_FIREBASE_PROJECT_ID
  );
}

function toServiceAccount(parsed: RawServiceAccountJson): {
  account: ServiceAccount;
  resolvedProjectId?: string;
} | null {
  const clientEmail = (parsed.clientEmail || parsed.client_email || "").trim();
  const rawPrivateKey = parsed.privateKey || parsed.private_key;
  const resolvedProjectId = (parsed.projectId || parsed.project_id || "").trim() || undefined;
  if (!clientEmail || typeof rawPrivateKey !== "string" || !rawPrivateKey.trim()) {
    return null;
  }
  const privateKey = rawPrivateKey.includes("\\n")
    ? rawPrivateKey.replace(/\\n/g, "\n")
    : rawPrivateKey;
  return {
    account: {
      projectId: resolvedProjectId,
      clientEmail,
      privateKey,
    },
    resolvedProjectId,
  };
}

function decodeServiceAccountPayload(rawSa: string): RawServiceAccountJson {
  const trimmed = rawSa.trim();
  const jsonText = trimmed.startsWith("{")
    ? trimmed
    : Buffer.from(trimmed.replace(/\s+/g, ""), "base64").toString("utf8").trim();
  return JSON.parse(jsonText) as RawServiceAccountJson;
}

export function resolveFirebaseAdminConfig(
  env: NodeJS.ProcessEnv = process.env
): ResolvedFirebaseAdminConfig {
  const explicitProjectId = (env.FIREBASE_PROJECT_ID || "").trim();
  const fallbackProjectId = resolveFirebaseProjectId(env);
  const databaseId = (env.FIRESTORE_DATABASE_ID || "").trim() || DEFAULT_FIRESTORE_DATABASE_ID;
  const options: AppOptions = { projectId: fallbackProjectId };

  const rawSa = (env.FIREBASE_SERVICE_ACCOUNT || "").trim();
  if (rawSa) {
    try {
      const sa = toServiceAccount(decodeServiceAccountPayload(rawSa));
      if (sa) {
        const finalProjectId = explicitProjectId || sa.resolvedProjectId || fallbackProjectId;
        options.credential = cert(sa.account);
        options.projectId = finalProjectId;
        return {
          options,
          projectId: finalProjectId,
          databaseId,
          credentialSource: "FIREBASE_SERVICE_ACCOUNT",
        };
      }
      console.error(
        "FIREBASE_SERVICE_ACCOUNT env var is missing required service account fields (client_email/private_key)."
      );
    } catch {
      console.error(
        "Failed to parse FIREBASE_SERVICE_ACCOUNT env var; verify JSON or Base64 encoding."
      );
    }
  }

  const credsPath = (env.GOOGLE_APPLICATION_CREDENTIALS || "").trim();
  if (credsPath) {
    if (fs.existsSync(credsPath)) {
      try {
        const fileContents = fs.readFileSync(credsPath, "utf8");
        const sa = toServiceAccount(JSON.parse(fileContents) as RawServiceAccountJson);
        if (sa) {
          const finalProjectId = explicitProjectId || sa.resolvedProjectId || fallbackProjectId;
          options.credential = cert(sa.account);
          options.projectId = finalProjectId;
          return {
            options,
            projectId: finalProjectId,
            databaseId,
            credentialSource: "GOOGLE_APPLICATION_CREDENTIALS",
          };
        }
      } catch {
        console.warn(
          "GOOGLE_APPLICATION_CREDENTIALS file could not be parsed as a static service account JSON; falling back to ADC."
        );
      }
    } else {
      console.warn(
        "GOOGLE_APPLICATION_CREDENTIALS path does not exist on disk; falling back to default Firebase Admin options."
      );
    }
  }

  return {
    options,
    projectId: fallbackProjectId,
    databaseId,
    credentialSource: "ADC_DEFAULT",
  };
}

export function startServer(): void {
  const resolved = resolveFirebaseAdminConfig(process.env);
  if (!process.env.GCLOUD_PROJECT) {
    process.env.GCLOUD_PROJECT = resolved.projectId;
  }
  if (!process.env.GOOGLE_CLOUD_PROJECT) {
    process.env.GOOGLE_CLOUD_PROJECT = resolved.projectId;
  }

  const firebaseApp = getApps().length > 0 ? getApp() : initializeApp(resolved.options);
  console.log(
    `Firebase Admin initialized (projectId=${resolved.projectId}, databaseId=${resolved.databaseId}, credentialSource=${resolved.credentialSource})`
  );

  const db = getFirestore(firebaseApp, resolved.databaseId);
  const auth = getAuth(firebaseApp);
  const messaging = getMessaging(firebaseApp);

  // One panel client shared by API-triggered and scheduled syncs so they reuse one panel login.
  const panelClient = new IspPanelClient();
  const app = createCloudConnectApp({ db, auth, messaging, panelClient });
  const syncEngine = new CloudSyncEngine(db, messaging, panelClient);

  const port = Number.parseInt(process.env.PORT || "8080", 10);
  if (!isMasterKeyConfigured()) {
    console.warn(
      "READINESS WARNING: CLOUD_CONNECT_MASTER_KEY is not configured; /health will report degraded and vault operations will fail closed."
    );
  }
  if (process.env.RENDER && resolved.credentialSource === "ADC_DEFAULT") {
    console.warn(
      "READINESS WARNING: Running on Render without FIREBASE_SERVICE_ACCOUNT; ADC_DEFAULT is typically unavailable on Render."
    );
  }
  app.listen(port, "0.0.0.0", () => {
    console.log(`Rocket Cloud Connect server listening on 0.0.0.0:${port}`);
  });

  // Background worker loop when hosted on Render / Cloud Run / VPS
  const controller = startBackgroundSchedulerLoop(syncEngine, process.env);
  const shutdown = () => {
    void controller.stop();
  };
  process.once("SIGTERM", shutdown);
  process.once("SIGINT", shutdown);
}

export interface BackgroundSchedulerController {
  enabled: boolean;
  ownerId: string;
  stop: () => Promise<void>;
}

export function startBackgroundSchedulerLoop(
  syncEngine: Pick<CloudSyncEngine, "runScheduledSyncAll" | "releaseSchedulerLease">,
  env: NodeJS.ProcessEnv = process.env,
  opts?: {
    initialDelayMs?: number;
    intervalMs?: number;
    lockRetryDelayMs?: number;
    maxLockRetries?: number;
    ownerId?: string;
  }
): BackgroundSchedulerController {
  if (!isBackgroundSchedulerEnabled(env)) {
    syncHealth.setSchedulerEnabled(false);
    console.log(
      "Background sync scheduler disabled via ENABLE_BACKGROUND_SYNC_SCHEDULER=false."
    );
    return {
      enabled: false,
      ownerId: "",
      stop: async () => {},
    };
  }

  const ownerId =
    opts?.ownerId || `render_bg_${crypto.randomBytes(4).toString("hex")}`;
  const intervalMs = opts?.intervalMs ?? expectedSyncIntervalMs();
  const initialDelayMs = opts?.initialDelayMs ?? 5_000;
  const lockRetryDelayMs = opts?.lockRetryDelayMs ?? 20_000;
  const maxLockRetries = opts?.maxLockRetries ?? 3;

  syncHealth.setSchedulerEnabled(true);
  syncHealth.setLeaseOwnerId(ownerId);

  let stopped = false;
  let lockRetries = 0;
  let startupTimer: ReturnType<typeof setTimeout> | null = null;
  let retryTimer: ReturnType<typeof setTimeout> | null = null;
  let intervalTimer: ReturnType<typeof setInterval> | null = null;

  const runScheduledCycle = async () => {
    if (stopped) return;
    try {
      await syncEngine.runScheduledSyncAll({ ownerId });
      const snap = syncHealth.snapshot(Date.now(), intervalMs);
      if (snap.lastSkipReason === "LOCK_HELD" && lockRetries < maxLockRetries && !stopped) {
        lockRetries += 1;
        if (retryTimer) clearTimeout(retryTimer);
        retryTimer = setTimeout(() => {
          void runScheduledCycle();
        }, lockRetryDelayMs);
        retryTimer.unref?.();
      } else {
        lockRetries = 0;
      }
    } catch (err) {
      console.error("Scheduled cloud sync cycle error:", err);
    }
  };

  startupTimer = setTimeout(() => {
    void runScheduledCycle();
  }, initialDelayMs);
  startupTimer.unref?.();
  intervalTimer = setInterval(() => {
    void runScheduledCycle();
  }, intervalMs);
  intervalTimer.unref?.();

  return {
    enabled: true,
    ownerId,
    stop: async () => {
      stopped = true;
      if (startupTimer) clearTimeout(startupTimer);
      if (retryTimer) clearTimeout(retryTimer);
      if (intervalTimer) clearInterval(intervalTimer);
      await syncEngine.releaseSchedulerLease(ownerId);
    },
  };
}

if (require.main === module) {
  startServer();
}
