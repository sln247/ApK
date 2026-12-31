import { createHmac, timingSafeEqual } from "node:crypto";
import type { RegisteredPanelPage } from "./contracts.js";

export interface SignedWorkerLease {
  protocolVersion: 1;
  taskId: string;
  panelId: string;
  accountId: string;
  authorizedOrigin: string;
  issuedAtMs: number;
  expiresAtMs: number;
  nonce: string;
  pageIntervalMs: number;
  pages: RegisteredPanelPage[];
}

const MAX_LEASE_LIFETIME_MS = 5 * 60 * 1000;
const CLOCK_SKEW_MS = 30 * 1000;

function canonicalPayload(lease: SignedWorkerLease): string {
  return [
    lease.protocolVersion, lease.taskId, lease.panelId, lease.accountId,
    lease.authorizedOrigin, lease.issuedAtMs, lease.expiresAtMs, lease.nonce,
    lease.pageIntervalMs,
    lease.pages.map((page) => [
      page.pageId, page.title, page.url, page.refreshIntervalMs, page.enabled ? "1" : "0"
    ].join("|")).join("\n")
  ].join("\n");
}

export function signWorkerLease(lease: SignedWorkerLease, secret: string): string {
  if (Buffer.byteLength(secret, "utf8") < 32) throw new Error("Worker signing secret must be at least 32 bytes.");
  return createHmac("sha256", secret).update(canonicalPayload(lease)).digest("hex");
}

/** Verify a short-lived Cloud Connect-signed lease. Replay prevention must additionally be enforced
 * by Cloud Connect's durable single-use task/nonce state before task execution. */
export function verifyWorkerLease(
  lease: SignedWorkerLease,
  signature: string,
  secret: string,
  nowMs = Date.now()
): void {
  if (Buffer.byteLength(secret, "utf8") < 32) throw new Error("Worker signing secret is not configured securely.");
  if (lease.protocolVersion !== 1 || !lease.taskId || !lease.panelId || !lease.accountId ||
      !lease.nonce || lease.nonce.length < 16 || !Number.isInteger(lease.pageIntervalMs) ||
      !Array.isArray(lease.pages) || lease.pages.length < 1 || lease.pages.length > 40) throw new Error("Invalid worker lease claims.");
  if (!Number.isSafeInteger(lease.issuedAtMs) || !Number.isSafeInteger(lease.expiresAtMs) ||
      lease.expiresAtMs <= lease.issuedAtMs ||
      lease.expiresAtMs - lease.issuedAtMs > MAX_LEASE_LIFETIME_MS ||
      lease.issuedAtMs > nowMs + CLOCK_SKEW_MS || lease.expiresAtMs < nowMs) {
    throw new Error("Worker lease is expired or outside permitted lifetime.");
  }
  const expected = Buffer.from(signWorkerLease(lease, secret), "hex");
  const supplied = Buffer.from(signature, "hex");
  if (supplied.length !== expected.length || !timingSafeEqual(supplied, expected)) {
    throw new Error("Worker lease signature is invalid.");
  }
}
