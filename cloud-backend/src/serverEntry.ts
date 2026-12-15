import fs from "node:fs";
import { AppOptions, cert, initializeApp, ServiceAccount } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import { createCloudConnectApp } from "./api/server";
import { CloudSyncEngine } from "./sync/syncEngine";

const projectId =
  process.env.FIREBASE_PROJECT_ID ||
  process.env.GCLOUD_PROJECT ||
  process.env.GOOGLE_CLOUD_PROJECT ||
  "gen-lang-client-0311178457";

type RawServiceAccountJson = ServiceAccount & {
  project_id?: string;
  client_email?: string;
  private_key?: string;
};

function toServiceAccount(parsed: RawServiceAccountJson): {
  account: ServiceAccount;
  resolvedProjectId?: string;
} | null {
  const clientEmail = parsed.clientEmail || parsed.client_email;
  const privateKey = parsed.privateKey || parsed.private_key;
  const resolvedProjectId = parsed.projectId || parsed.project_id;
  if (!clientEmail || !privateKey) return null;
  return {
    account: {
      projectId: resolvedProjectId,
      clientEmail,
      privateKey,
    },
    resolvedProjectId,
  };
}

function resolveFirebaseAppOptions(): AppOptions {
  const options: AppOptions = { projectId };
  const rawSa = (process.env.FIREBASE_SERVICE_ACCOUNT || "").trim();
  if (rawSa) {
    try {
      const jsonText = rawSa.startsWith("{")
        ? rawSa
        : Buffer.from(rawSa, "base64").toString("utf8");
      const sa = toServiceAccount(JSON.parse(jsonText) as RawServiceAccountJson);
      if (sa) {
        options.credential = cert(sa.account);
        if (sa.resolvedProjectId) {
          options.projectId = sa.resolvedProjectId;
        }
        return options;
      }
    } catch (err) {
      console.error("Failed to parse FIREBASE_SERVICE_ACCOUNT env var:", err);
    }
  }
  const credsPath = (process.env.GOOGLE_APPLICATION_CREDENTIALS || "").trim();
  if (credsPath && fs.existsSync(credsPath)) {
    try {
      const sa = toServiceAccount(
        JSON.parse(fs.readFileSync(credsPath, "utf8")) as RawServiceAccountJson
      );
      if (sa) {
        options.credential = cert(sa.account);
        if (sa.resolvedProjectId) {
          options.projectId = sa.resolvedProjectId;
        }
      }
    } catch {
      // Fall back to default ADC loader if file format differs
    }
  }
  return options;
}

const firebaseApp = initializeApp(resolveFirebaseAppOptions());
const databaseId =
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971";

const db = getFirestore(firebaseApp, databaseId);
const auth = getAuth(firebaseApp);
const messaging = getMessaging(firebaseApp);

const app = createCloudConnectApp({ db, auth, messaging });
const syncEngine = new CloudSyncEngine(db, messaging);

const port = Number.parseInt(process.env.PORT || "8080", 10);
app.listen(port, () => {
  console.log(`Rocket Cloud Connect server listening on port ${port}`);
});

// Background worker loop when hosted on Cloud Run / VPS
const intervalMs = Number.parseInt(process.env.CLOUD_SYNC_INTERVAL_MS || "180000", 10);
setInterval(() => {
  syncEngine.runScheduledSyncAll().catch((err) => {
    console.error("Scheduled cloud sync cycle error:", err);
  });
}, intervalMs);
