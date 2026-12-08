import { initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import { createCloudConnectApp } from "./api/server";
import { CloudSyncEngine } from "./sync/syncEngine";

const firebaseApp = initializeApp();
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
