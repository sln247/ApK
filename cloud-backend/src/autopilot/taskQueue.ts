import { createHmac, randomBytes, timingSafeEqual } from "node:crypto";
import { FieldValue, Firestore } from "firebase-admin/firestore";

export type AutopilotTaskState = "QUEUED" | "LEASED" | "COMPLETED" | "FAILED";

export interface AutopilotRegisteredPage {
  pageId: string;
  title: string;
  url: string;
  refreshIntervalMs: number;
  enabled: boolean;
}

export interface AutopilotTaskInput {
  accountId: string;
  panelId: string;
  authorizedOrigin: string;
  pageIntervalMs: number;
  pages: AutopilotRegisteredPage[];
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
  pageIntervalMs: number;
  pages: AutopilotRegisteredPage[];
}

const LEASE_MS = 5 * 60 * 1000;
const MAX_ATTEMPTS = 5;
const TASK_COLLECTION = "autopilot_tasks";

const SENSITIVE_RESULT_KEY = /(?:^|_)(?:password|passwd|secret|token|credential|api_?key|authorization|cookie|session)(?:$|_)/i;

/** Reject sensitive values at the API boundary, even if a worker adapter regresses. */
export function containsSensitiveAutopilotResultKey(value: unknown, depth = 0): boolean {
  if (depth > 12 || value === null || typeof value !== "object") return false;
  if (Array.isArray(value)) return value.some((item) => containsSensitiveAutopilotResultKey(item, depth + 1));
  return Object.entries(value as Record<string, unknown>).some(([key, child]) =>
    SENSITIVE_RESULT_KEY.test(key.replace(/[^a-z0-9]+/gi, "_")) ||
    containsSensitiveAutopilotResultKey(child, depth + 1));
}

export function isValidAutopilotWorkerScope(accountId: string, panelId: string): boolean {
  return /^[A-Za-z0-9_-]{1,128}$/.test(accountId) &&
    /^[A-Za-z0-9_-]{1,128}$/.test(panelId);
}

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
  const registry = claims.pages.map((page) => [
    page.pageId, page.title, page.url, page.refreshIntervalMs, page.enabled ? "1" : "0"
  ].join("|")).join("\n");
  const payload = [
    claims.protocolVersion, claims.taskId, claims.panelId, claims.accountId,
    claims.authorizedOrigin, claims.issuedAtMs, claims.expiresAtMs, claims.nonce,
    claims.pageIntervalMs, registry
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
    if (!Array.isArray(input.pages) || input.pages.length < 1 || input.pages.length > 40) {
      throw new Error("Autopilot task requires 1 to 40 registered pages.");
    }
    const pageIds = new Set<string>();
    const pages = input.pages.map((page) => {
      if (!page || !/^[a-z0-9][a-z0-9-]{0,79}$/i.test(page.pageId) ||
          pageIds.has(page.pageId) || typeof page.title !== "string" ||
          !page.title.trim() || page.title.length > 120 || page.enabled !== true) {
        throw new Error("Invalid or duplicate registered page.");
      }
      pageIds.add(page.pageId);
      const target = new URL(page.url);
      if (target.protocol !== "https:" || target.origin !== origin ||
          target.username || target.password) {
        throw new Error("Registered page must use the exact authorized HTTPS origin.");
      }
      const interval = page.refreshIntervalMs || input.pageIntervalMs;
      if (!Number.isInteger(interval) || interval < 15_000 || interval > 3_600_000) {
        throw new Error("Registered page refresh interval is outside allowed bounds.");
      }
      return { pageId: page.pageId, title: page.title.trim(), url: target.toString(),
        refreshIntervalMs: interval, enabled: true };
    });
    const collection = taskCollection(this.db, input.accountId, input.panelId);
    const taskRef = collection.doc();
    await taskRef.create({
      taskId: taskRef.id,
      accountId: input.accountId,
      panelId: input.panelId,
      authorizedOrigin: origin,
      pageIntervalMs: input.pageIntervalMs,
      pages,
      pageIds: pages.map((page) => page.pageId),
      state: "QUEUED" satisfies AutopilotTaskState,
      attempts: 0,
      createdAtMs: Date.now(),
      createdAt: FieldValue.serverTimestamp()
    });
    return taskRef.id;
  }

  async claimNext(accountId: string, panelId: string, nowMs = Date.now()): Promise<AutopilotTaskLease | null> {
    if (!isValidAutopilotWorkerScope(accountId, panelId)) {
      throw new Error("A valid worker account and panel scope is required.");
    }
    // Never use a collection-group query here: a worker is pinned to one panel.
    const scopedTasks = taskCollection(this.db, accountId, panelId);
    const queued = await scopedTasks.where("state", "==", "QUEUED").limit(20).get();
    const expired = await scopedTasks.where("state", "==", "LEASED").limit(20).get();
    const candidates = [...queued.docs, ...expired.docs]
      .filter((doc) => doc.get("state") === "QUEUED" ||
        Number(doc.get("leaseExpiresAtMs") || 0) <= nowMs)
      .sort((a, b) => Number(a.get("createdAtMs") || 0) - Number(b.get("createdAtMs") || 0));

    for (const candidate of candidates) {
      const lease = await this.db.runTransaction(async (tx) => {
        const fresh = await tx.get(candidate.ref);
        if (!fresh.exists) return null;
        const data = fresh.data()!;
        // Fail closed if stored task metadata does not match its scoped document path.
        if (data.accountId !== accountId || data.panelId !== panelId || data.taskId !== candidate.id) {
          return null;
        }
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
          nonce: randomBytes(24).toString("hex"),
          pageIntervalMs: Number(data.pageIntervalMs),
          pages: Array.isArray(data.pages) ? data.pages as AutopilotRegisteredPage[] : []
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
    if (containsSensitiveAutopilotResultKey(params.result)) {
      throw new Error("Autopilot diagnostic results must not contain credential or session fields.");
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
    for (const page of payload.pages as Array<Record<string, unknown>>) {
      const diagnostics = page && typeof page.diagnostics === "object"
        ? page.diagnostics as Record<string, unknown> : null;
      if (!page || typeof page !== "object" || !diagnostics || diagnostics.complete !== false ||
          typeof page.pageId !== "string" || !/^[a-z0-9][a-z0-9-]{0,79}$/i.test(page.pageId) ||
          typeof page.canonicalUrl !== "string" || !/^https:\/\//i.test(page.canonicalUrl) ||
          !/^[a-f0-9]{64}$/i.test(String(page.canonicalHash || "")) ||
          !Array.isArray(page.records) || page.records.length > 5000) {
        throw new Error("Only bounded, explicitly incomplete diagnostic results are accepted.");
      }
      for (const record of page.records as Array<Record<string, unknown>>) {
        if (!record || typeof record.recordKey !== "string" || !record.recordKey ||
            record.recordKey.length > 200 ||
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
      const registeredPages = Array.isArray(snap.get("pages"))
        ? snap.get("pages") as AutopilotRegisteredPage[] : [];
      const allowedPages = new Map(registeredPages.map((page) => [page.pageId, page]));
      const submittedPageIds = new Set<string>();
      for (const resultPage of payload.pages as Array<Record<string, unknown>>) {
        const pageId = String(resultPage.pageId);
        const registered = allowedPages.get(pageId);
        if (!registered || registered.enabled !== true || submittedPageIds.has(pageId)) return false;
        submittedPageIds.add(pageId);
        const submittedUrl = new URL(String(resultPage.canonicalUrl));
        const registeredUrl = new URL(registered.url);
        const authorizedOrigin = String(snap.get("authorizedOrigin"));
        if (submittedUrl.protocol !== "https:" || submittedUrl.origin !== authorizedOrigin ||
            submittedUrl.username || submittedUrl.password || submittedUrl.hash ||
            submittedUrl.origin !== registeredUrl.origin ||
            submittedUrl.pathname !== registeredUrl.pathname ||
            submittedUrl.search !== registeredUrl.search) return false;
      }
      const claims = {
        protocolVersion: 1 as const,
        taskId: params.taskId,
        accountId: params.accountId,
        panelId: params.panelId,
        authorizedOrigin: String(snap.get("authorizedOrigin")),
        issuedAtMs: Number(snap.get("leaseIssuedAtMs")),
        expiresAtMs: Number(snap.get("leaseExpiresAtMs")),
        nonce: params.nonce,
        pageIntervalMs: Number(snap.get("pageIntervalMs")),
        pages: registeredPages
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
        nonce: params.nonce,
        pageIntervalMs: Number(snap.get("pageIntervalMs")),
        pages: Array.isArray(snap.get("pages")) ? snap.get("pages") as AutopilotRegisteredPage[] : []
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
