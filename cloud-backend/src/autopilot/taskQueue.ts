import { createHmac, randomBytes, timingSafeEqual } from "node:crypto";
import { FieldValue, Firestore } from "firebase-admin/firestore";

export type AutopilotTaskState = "QUEUED" | "LEASED" | "COMPLETED" | "FAILED";

export interface AutopilotTaskInput {
  accountId: string;
  panelId: string;
  authorizedOrigin: string;
  pageIntervalMs: number;
  pageIds?: string[];
}

export interface AutopilotTaskLease {
  protocolVersion: 1;
  taskId: string;
  accountId: string;
  panelId: string;
  authorizedOrigin: string;
  issuedAtMs: number;
  expiresAtMs: number;
  nonce: string;
  signature: string;
}

const LEASE_MS = 5 * 60 * 1000;
const MAX_ATTEMPTS = 5;
const TASK_COLLECTION = "autopilot_tasks";

function taskCollection(db: Firestore, accountId: string, panelId: string) {
  return db.collection("cloud_accounts").doc(accountId)
    .collection("panels").doc(panelId).collection(TASK_COLLECTION);
}

export function normalizeAutopilotOrigin(rawOrigin: string): string {
  const parsed = new URL(rawOrigin);
  if (parsed.protocol !== "https:" || parsed.origin !== rawOrigin ||
      parsed.username || parsed.password || parsed.pathname !== "/" ||
      parsed.search || parsed.hash) {
    throw new Error("Autopilot tasks require a canonical HTTPS origin.");
  }
  return parsed.origin;
}

function signClaims(claims: Omit<AutopilotTaskLease, "signature">, secret: string): string {
  if (Buffer.byteLength(secret, "utf8") < 32) {
    throw new Error("CLOUD_AUTOPILOT_WORKER_SECRET must be at least 32 bytes.");
  }
  const payload = [
    claims.protocolVersion, claims.taskId, claims.panelId, claims.accountId,
    claims.authorizedOrigin, claims.issuedAtMs, claims.expiresAtMs, claims.nonce
  ].join("\n");
  return createHmac("sha256", secret).update(payload).digest("hex");
}

export function verifyWorkerServiceSecret(provided: string, expected: string): boolean {
  if (Buffer.byteLength(expected, "utf8") < 32 || !provided) return false;
  const a = Buffer.from(provided, "utf8");
  const b = Buffer.from(expected, "utf8");
  return a.length === b.length && timingSafeEqual(a, b);
}

export class AutopilotTaskQueue {
  constructor(private readonly db: Firestore, private readonly signingSecret: string) {
    if (Buffer.byteLength(signingSecret, "utf8") < 32) {
      throw new Error("CLOUD_AUTOPILOT_WORKER_SECRET must be configured with at least 32 bytes.");
    }
  }

  async enqueue(input: AutopilotTaskInput): Promise<string> {
    const origin = normalizeAutopilotOrigin(input.authorizedOrigin);
    if (!input.accountId || !input.panelId || !Number.isInteger(input.pageIntervalMs) ||
        input.pageIntervalMs < 15_000 || input.pageIntervalMs > 3_600_000) {
      throw new Error("Invalid Autopilot task parameters.");
    }
    const collection = taskCollection(this.db, input.accountId, input.panelId);
    const taskRef = collection.doc();
    await taskRef.create({
      taskId: taskRef.id,
      accountId: input.accountId,
      panelId: input.panelId,
      authorizedOrigin: origin,
      pageIntervalMs: input.pageIntervalMs,
      pageIds: (input.pageIds || [])
        .filter((id) => /^[a-z0-9][a-z0-9-]{0,79}$/i.test(id))
        .slice(0, 40),
      state: "QUEUED" satisfies AutopilotTaskState,
      attempts: 0,
      createdAtMs: Date.now(),
      createdAt: FieldValue.serverTimestamp()
    });
    return taskRef.id;
  }

  async claimNext(nowMs = Date.now()): Promise<AutopilotTaskLease | null> {
    const queued = await this.db.collectionGroup(TASK_COLLECTION)
      .where("state", "==", "QUEUED").limit(20).get();
    const expired = await this.db.collectionGroup(TASK_COLLECTION)
      .where("state", "==", "LEASED").limit(20).get();
    const candidates = [...queued.docs, ...expired.docs]
      .filter((doc) => doc.get("state") === "QUEUED" ||
        Number(doc.get("leaseExpiresAtMs") || 0) <= nowMs)
      .sort((a, b) => Number(a.get("createdAtMs") || 0) - Number(b.get("createdAtMs") || 0));

    for (const candidate of candidates) {
      const lease = await this.db.runTransaction(async (tx) => {
        const fresh = await tx.get(candidate.ref);
        if (!fresh.exists) return null;
        const data = fresh.data()!;
        const state = String(data.state || "");
        const isExpiredLease = state === "LEASED" &&
          Number(data.leaseExpiresAtMs || 0) <= nowMs;
        if (state !== "QUEUED" && !isExpiredLease) return null;

        const panelRef = this.db.collection("cloud_accounts").doc(String(data.accountId))
          .collection("panels").doc(String(data.panelId));
        const panelSnap = await tx.get(panelRef);
        if (!panelSnap.exists || String(panelSnap.get("status") || "") !== "ACTIVE") {
          tx.update(candidate.ref, {
            state: "FAILED", errorCode: "PANEL_NOT_ACTIVE",
            updatedAt: FieldValue.serverTimestamp()
          });
          return null;
        }

        const attempts = Number(data.attempts || 0);
        if (attempts >= MAX_ATTEMPTS) {
          tx.update(candidate.ref, {
            state: "FAILED", errorCode: "LEASE_RETRY_LIMIT",
            updatedAt: FieldValue.serverTimestamp()
          });
          return null;
        }

        const claims = {
          protocolVersion: 1 as const,
          taskId: candidate.id,
          accountId: String(data.accountId),
          panelId: String(data.panelId),
          authorizedOrigin: String(data.authorizedOrigin),
          issuedAtMs: nowMs,
          expiresAtMs: nowMs + LEASE_MS,
          nonce: randomBytes(24).toString("hex")
        };
        tx.update(candidate.ref, {
          state: "LEASED",
          leaseNonce: claims.nonce,
          leaseIssuedAtMs: claims.issuedAtMs,
          leaseExpiresAtMs: claims.expiresAtMs,
          attempts: attempts + 1,
          updatedAt: FieldValue.serverTimestamp()
        });
        return { ...claims, signature: signClaims(claims, this.signingSecret) };
      });
      if (lease) return lease;
    }
    return null;
  }

  async submitResult(params: {
    accountId: string;
    panelId: string;
    taskId: string;
    nonce: string;
    signature: string;
    result: unknown;
  }): Promise<boolean> {
    const ref = taskCollection(this.db, params.accountId, params.panelId).doc(params.taskId);
    const serialized = JSON.stringify(params.result);
    if (!serialized || Buffer.byteLength(serialized, "utf8") > 1_000_000) {
      throw new Error("Autopilot result exceeds the 1 MB payload limit.");
    }
    const payload = params.result as {
      protocolVersion?: unknown;
      taskId?: unknown;
      panelId?: unknown;
      pages?: unknown;
    };
    if (!payload || payload.protocolVersion !== 1 || payload.taskId !== params.taskId ||
        payload.panelId !== params.panelId || !Array.isArray(payload.pages) ||
        payload.pages.length < 1 || payload.pages.length > 40) {
      throw new Error("Invalid Autopilot result contract.");
    }
    const taskSnapshot = await ref.get();
    const taskOrigin = String(taskSnapshot.get("authorizedOrigin") || "");
    for (const page of payload.pages as Array<Record<string, unknown>>) {
      const diagnostics = page && typeof page.diagnostics === "object"
        ? page.diagnostics as Record<string, unknown> : null;
      if (!page || typeof page !== "object" || !diagnostics || diagnostics.complete !== false ||
          typeof page.pageId !== "string" || !/^[a-z0-9][a-z0-9-]{0,79}$/i.test(page.pageId) ||
          typeof page.canonicalUrl !== "string" || !/^[a-f0-9]{64}$/i.test(String(page.canonicalHash || "")) ||
          !Array.isArray(page.records) || page.records.length > 5000) {
        throw new Error("Only bounded, explicitly incomplete diagnostic results are accepted.");
      }
      const pageUrl = new URL(page.canonicalUrl);
      if (pageUrl.origin !== taskOrigin || pageUrl.protocol !== "https:") {
        throw new Error("Result page URL is outside the authorized panel origin.");
      }
      for (const record of page.records as Array<Record<string, unknown>>) {
        if (!record || typeof record.recordKey !== "string" || record.recordKey.length > 200 ||
            !record.fields || typeof record.fields !== "object" || Array.isArray(record.fields) ||
            Object.keys(record.fields as object).length > 100) {
          throw new Error("Malformed structured record in Autopilot result.");
        }
      }
    }
    return this.db.runTransaction(async (tx) => {
      const snap = await tx.get(ref);
      if (!snap.exists || snap.get("state") !== "LEASED" ||
          snap.get("leaseNonce") !== params.nonce ||
          Number(snap.get("leaseExpiresAtMs") || 0) <= Date.now()) return false;
      const claims = {
        protocolVersion: 1 as const,
        taskId: params.taskId,
        accountId: params.accountId,
        panelId: params.panelId,
        authorizedOrigin: String(snap.get("authorizedOrigin")),
        issuedAtMs: Number(snap.get("leaseIssuedAtMs")),
        expiresAtMs: Number(snap.get("leaseExpiresAtMs")),
        nonce: params.nonce
      };
      const expected = Buffer.from(signClaims(claims, this.signingSecret), "hex");
      const provided = Buffer.from(params.signature, "hex");
      if (expected.length !== provided.length || !timingSafeEqual(expected, provided)) return false;
      const resultRef = ref.collection("results").doc("latest");
      tx.set(resultRef, {
        taskId: params.taskId,
        accountId: params.accountId,
        panelId: params.panelId,
        receivedAtMs: Date.now(),
        result: params.result,
        authoritative: false,
        completeness: "INCOMPLETE_DIAGNOSTICS_ONLY"
      });
      tx.update(ref, {
        state: "COMPLETED",
        resultStatus: "INCOMPLETE_DIAGNOSTICS_ONLY",
        completedAtMs: Date.now(),
        updatedAt: FieldValue.serverTimestamp()
      });
      return true;
    });
  }

  async acknowledge(params: {
    accountId: string;
    panelId: string;
    taskId: string;
    nonce: string;
    signature: string;
    state: "COMPLETED" | "FAILED";
    errorCode?: string;
  }): Promise<boolean> {
    const ref = taskCollection(this.db, params.accountId, params.panelId).doc(params.taskId);
    return this.db.runTransaction(async (tx) => {
      const snap = await tx.get(ref);
      if (!snap.exists || snap.get("state") !== "LEASED" ||
          snap.get("leaseNonce") !== params.nonce ||
          Number(snap.get("leaseExpiresAtMs") || 0) <= Date.now()) return false;
      const claims = {
        protocolVersion: 1 as const,
        taskId: params.taskId,
        accountId: params.accountId,
        panelId: params.panelId,
        authorizedOrigin: String(snap.get("authorizedOrigin")),
        issuedAtMs: Number(snap.get("leaseIssuedAtMs")),
        expiresAtMs: Number(snap.get("leaseExpiresAtMs")),
        nonce: params.nonce
      };
      const expected = Buffer.from(signClaims(claims, this.signingSecret), "hex");
      const provided = Buffer.from(params.signature, "hex");
      if (expected.length !== provided.length || !timingSafeEqual(expected, provided)) return false;
      tx.update(ref, {
        state: params.state,
        completedAtMs: Date.now(),
        errorCode: params.state === "FAILED"
          ? String(params.errorCode || "WORKER_FAILED").replace(/[^A-Z0-9_]/gi, "").slice(0, 80)
          : "",
        updatedAt: FieldValue.serverTimestamp()
      });
      return true;
    });
  }
}
