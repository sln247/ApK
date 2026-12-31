import { initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import { onDocumentWritten } from "firebase-functions/v2/firestore";
import { onRequest } from "firebase-functions/v2/https";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { createCloudConnectApp } from "./api/server";
import { CloudSyncEngine, isFirebaseSchedulerEnabled } from "./sync/syncEngine";

const firebaseApp = initializeApp();
const databaseId =
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971";

const db = getFirestore(firebaseApp, databaseId);
const auth = getAuth(firebaseApp);
const messaging = getMessaging(firebaseApp);

const expressApp = createCloudConnectApp({ db, auth, messaging });
const syncEngine = new CloudSyncEngine(db, messaging);

export const cloudConnectApi = onRequest(
  {
    region: "asia-southeast1",
    secrets: ["CLOUD_CONNECT_MASTER_KEY"],
  },
  expressApp
);

export const scheduledCloudSync = onSchedule(
  {
    schedule: "every 5 minutes",
    region: "asia-southeast1",
    secrets: ["CLOUD_CONNECT_MASTER_KEY"],
  },
  async () => {
    if (!isFirebaseSchedulerEnabled(process.env)) {
      console.log(
        "[cloud-scheduler] Firebase scheduledCloudSync skipped (set ENABLE_FIREBASE_SCHEDULED_SYNC=true only when Render scheduler is disabled)."
      );
      return;
    }
    await syncEngine.runScheduledSyncAll({ ownerId: "firebase_scheduled_cloud_sync" });
  }
);

export const onNoticePushTrigger = onDocumentWritten(
  {
    document: "notices/{noticeId}",
    database: databaseId,
    region: "asia-southeast1",
  },
  async (event) => {
    const after = event.data?.after;
    if (!after || !after.exists) return;
    const data = after.data();
    if (!data || data.active !== true) return;

    const prevSeq = Number(event.data?.before?.get("pushSequence") || 0);
    const nextSeq = Number(data.pushSequence || 0);
    if (event.data?.before?.exists && nextSeq <= prevSeq) return;

    await syncEngine.sendNoticeFcmPush(
      event.params.noticeId,
      String(data.title || "Rocket Care Notice"),
      String(data.description || ""),
      nextSeq
    );
  }
);
