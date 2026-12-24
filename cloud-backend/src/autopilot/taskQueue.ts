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
const TASK_COLLECTION = "cloud_autopilot_tasks";

function signClaims(claims: Omit<AutopilotTaskLease, "signature">, secret: string): string {
  if (Buffer.byteLength(secret, "utf8") < 32) throw new Error("CLOUD_AUTOPILOT_WORKER_SECRET must be at least 32 bytes.");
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
    const origin = new URL(input.authorizedOrigin);
    if (origin.protocol !== "https:" || origin.origin !== input.authorizedOrigin) {
      throw new Error("Autopilot tasks require a canonical HTTPS origin.");
    }
    if (!input.accountId || !input.panelId || !Number.isInteger(input.pageIntervalMs) ||
        input.pageIntervalMs < 15_000 || input.pageIntervalMs > 3_600_000) {
      throw new Error("Invalid Autopilot task parameters.");
    }
    const taskRef = this.db.collection(TASK_COLLECTION).doc();
    await taskRef.create({
      taskId: taskRef.id, accountId: input.accountId, panelId: input.panelId,
      authorizedOrigin: origin.origin, pageIntervalMs: input.pageIntervalMs,
      pageIds: (input.pageIds || []).filter((id) => /^[a-z0-9][a-z0-9-]{0,79}$/i.test(id)).slice(0, 40),
      state: "QUEUED" satisfies AutopilotTaskState, attempts: 0,
      createdAtMs: Date.now(), createdAt: FieldValue.serverTimestamp()
    });
    return taskRef.id;
  }

  async claimNext(nowMs = Date.now()): Promise<AutopilotTaskLease | null> {
    const candidates = await this.db.collection(TASK_COLLECTION)
      .where("state", "==", "QUEUED").orderBy("createdAtMs", "asc").limit(5).get();
    for (const candidate of candidates.docs) {
      const lease = await this.db.runTransaction(async (tx) => {
        const fresh = await tx.get(candidate.ref);
        if (!fresh.exists || fresh.get("state") !== "QUEUED") return null;
        const data = fresh.data()!;
        const issuedAtMs = nowMs;
        const expiresAtMs = nowMs + LEASE_MS;
        const claims = {
          protocolVersion: 1 as const, taskId: candidate.id,
          accountId: String(data.accountId), panelId: String(data.panelId),
          authorizedOrigin: String(data.authorizedOrigin),
          issuedAtMs, expiresAtMs, nonce: randomBytes(24).toString("hex")
        };
        tx.update(candidate.ref, {
          state: "LEASED", leaseNonce: claims.nonce, leaseExpiresAtMs: expiresAtMs,
          attempts: Number(data.attempts || 0) + 1, leasedAtMs: nowMs,
          updatedAt: FieldValue.serverTimestamp()
        });
        return { ...claims, signature: signClaims(claims, this.signingSecret) };
      });
      if (lease) return lease;
    }
    return null;
  }

  async acknowledge(params: {
    taskId: string; nonce: string; signature: string;
    state: "COMPLETED" | "FAILED"; errorCode?: string;
  }): Promise<boolean> {
    const ref = this.db.collection(TASK_COLLECTION).doc(params.taskId);
    return this.db.runTransaction(async (tx) => {
      const snap = await tx.get(ref);
      if (!snap.exists || snap.get("state") !== "LEASED" ||
          snap.get("leaseNonce") !== params.nonce ||
          Number(snap.get("leaseExpiresAtMs") || 0) < Date.now()) return false;
      const data = snap.data()!;
      const claims = {
        protocolVersion: 1 as const, taskId: params.taskId,
        accountId: String(data.accountId), panelId: String(data.panelId),
        authorizedOrigin: String(data.authorizedOrigin),
        issuedAtMs: Number(data.leasedAtMs), expiresAtMs: Number(data.leaseExpiresAtMs),
        nonce: params.nonce
      };
      const expected = signClaims(claims, this.signingSecret);
      const a = Buffer.from(expected, "hex");
      const b = Buffer.from(params.signature, "hex");
      if (a.length !== b.length || !timingSafeEqual(a, b)) return false;
      tx.update(ref, {
        state: params.state, completedAtMs: Date.now(),
        errorCode: params.state === "FAILED" ? String(params.errorCode || "WORKER_FAILED").slice(0, 80) : "",
        updatedAt: FieldValue.serverTimestamp()
      });
      return true;
    });
  }
}
