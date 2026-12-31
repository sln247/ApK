import test from "node:test";
import assert from "node:assert/strict";
import { signWorkerLease, verifyWorkerLease, type SignedWorkerLease } from "./workerLease.js";

const secret = "test-only-secret-that-is-at-least-thirty-two-bytes";
const lease: SignedWorkerLease = {
  protocolVersion: 1, taskId: "task-1", panelId: "panel-1", accountId: "account-1",
  authorizedOrigin: "https://panel.example", issuedAtMs: 1_000_000,
  expiresAtMs: 1_240_000, nonce: "nonce-value-1234567890",
  pageIntervalMs: 60_000,
  pages: [{ pageId: "clients", title: "Clients", url: "https://panel.example/Clients/Index",
    refreshIntervalMs: 60_000, enabled: true }]
};

test("accepts a correctly signed short-lived lease", () => {
  verifyWorkerLease(lease, signWorkerLease(lease, secret), secret, 1_100_000);
});
test("rejects signature tampering", () => {
  assert.throws(() => verifyWorkerLease({ ...lease, panelId: "other-panel" },
    signWorkerLease(lease, secret), secret, 1_100_000));
});
test("rejects expired and overlong leases", () => {
  assert.throws(() => verifyWorkerLease(lease, signWorkerLease(lease, secret), secret, 1_300_000));
  const longLease = { ...lease, expiresAtMs: lease.issuedAtMs + 600_000 };
  assert.throws(() => verifyWorkerLease(longLease, signWorkerLease(longLease, secret), secret, 1_100_000));
});
test("rejects weak signing secrets", () => {
  assert.throws(() => signWorkerLease(lease, "weak"));
});
