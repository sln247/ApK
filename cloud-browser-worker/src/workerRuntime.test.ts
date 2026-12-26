import test from "node:test";
import assert from "node:assert/strict";
import { signWorkerLease } from "./workerLease.js";
import { processNextTask, runWorkerLoop, type WorkerBackend } from "./workerRuntime.js";
import type { CloudWorkerLease } from "./workerAdapter.js";

const secret = "worker-runtime-test-secret-with-at-least-32-bytes";
const claims = {
  protocolVersion: 1 as const, taskId: "task-runtime", panelId: "panel-runtime", accountId: "account-runtime",
  authorizedOrigin: "https://panel.example", issuedAtMs: 1_000_000, expiresAtMs: 1_240_000,
  nonce: "runtime-nonce-123456789012", pageIntervalMs: 60_000,
  pages: [{ pageId: "clients", title: "Clients", url: "https://panel.example/Clients/Index",
    refreshIntervalMs: 60_000, enabled: true }]
};
const lease: CloudWorkerLease = { ...claims, signature: signWorkerLease(claims, secret) };
const extraction = {
  pageId: "clients", canonicalUrl: claims.pages[0].url, pageTitle: "Clients", collectedAtMs: 1_100_000,
  schemaVersion: 1 as const, canonicalHash: "a".repeat(64), records: [],
  diagnostics: { pageId: "clients", state: "INCOMPLETE" as const, url: claims.pages[0].url,
    title: "Clients", collectedAtMs: 1_100_000, complete: false, expectedCount: 0,
    extractedCount: 0, reason: "Synthetic test only." }
};

function fakeBackend(overrides: Partial<WorkerBackend> = {}) {
  const calls = { claims: 0, submitted: 0, failed: 0, lastError: "" };
  const backend: WorkerBackend = {
    async claimNext() { calls.claims++; return lease; },
    async submitResult(_lease, result) {
      calls.submitted++;
      assert.equal(result.taskId, lease.taskId);
      return true;
    },
    async acknowledgeFailure(_lease, errorCode) {
      calls.failed++;
      calls.lastError = errorCode;
      return true;
    },
    ...overrides
  };
  return { backend, calls };
}

test("processNextTask claims, executes, and submits one incomplete diagnostic result", async () => {
  const { backend, calls } = fakeBackend();
  const outcome = await processNextTask({ backend, leaseSecret: secret, nowMs: 1_100_000,
    executeTask: async (task) => {
      assert.equal(task.taskId, lease.taskId);
      return [extraction];
    } });
  assert.deepEqual(outcome, { status: "COMPLETED", taskId: lease.taskId, pageCount: 1 });
  assert.equal(calls.claims, 1);
  assert.equal(calls.submitted, 1);
  assert.equal(calls.failed, 0);
});

test("execution failure is acknowledged with a sanitized code", async () => {
  const { backend, calls } = fakeBackend();
  const outcome = await processNextTask({ backend, leaseSecret: secret, nowMs: 1_100_000,
    executeTask: async () => { throw new Error("password=never-include-this"); } });
  assert.equal(outcome.status, "FAILED");
  if (outcome.status === "FAILED") assert.equal(outcome.errorCode, "WORKER_EXECUTION_FAILED");
  assert.equal(calls.failed, 1);
  assert.equal(calls.lastError, "WORKER_EXECUTION_FAILED");
});

test("rejected backend result is acknowledged as failure", async () => {
  const { backend, calls } = fakeBackend({ async submitResult() { return false; } });
  const outcome = await processNextTask({ backend, leaseSecret: secret, nowMs: 1_100_000,
    executeTask: async () => [extraction] });
  assert.deepEqual(outcome, { status: "FAILED", taskId: lease.taskId, errorCode: "WORKER_EXECUTION_FAILED", acknowledged: true });
  assert.equal(calls.failed, 1);
});

test("worker loop polls until aborted and does not run after abort", async () => {
  let claims = 0;
  const controller = new AbortController();
  const backend: WorkerBackend = {
    async claimNext() { claims++; controller.abort(); return null; },
    async submitResult() { return false; },
    async acknowledgeFailure() { return false; }
  };
  await runWorkerLoop({ backend, leaseSecret: secret, executeTask: async () => [],
    signal: controller.signal, idlePollIntervalMs: 1_000 });
  assert.equal(claims, 1);
});

test("worker loop rejects unsafe polling intervals", async () => {
  const { backend } = fakeBackend();
  await assert.rejects(runWorkerLoop({ backend, leaseSecret: secret, executeTask: async () => [],
    signal: new AbortController().signal, idlePollIntervalMs: 100 }), /between 1 and 60 seconds/);
});
