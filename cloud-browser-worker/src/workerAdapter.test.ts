import test from "node:test";
import assert from "node:assert/strict";
import { signWorkerLease } from "./workerLease.js";
import { toBrowserTask, toWorkerResultEnvelope, type CloudWorkerLease } from "./workerAdapter.js";

const secret = "worker-adapter-test-secret-with-at-least-32-bytes";
const claims = {
  protocolVersion: 1 as const, taskId: "task-1", panelId: "panel-1", accountId: "account-1",
  authorizedOrigin: "https://panel.example", issuedAtMs: 1000000, expiresAtMs: 1240000,
  nonce: "nonce-value-1234567890", pageIntervalMs: 60000,
  pages: [{ pageId: "clients", title: "Clients", url: "https://panel.example/Clients/Index",
    refreshIntervalMs: 60000, enabled: true }]
};
const lease: CloudWorkerLease = { ...claims, signature: signWorkerLease(claims, secret) };

test("verified lease projects to the BrowserTask contract", () => {
  const task = toBrowserTask(lease, secret, 1100000);
  assert.equal(task.taskId, "task-1");
  assert.equal(task.pages[0].url, claims.pages[0].url);
});

test("result envelope accepts only registered incomplete pages", () => {
  const task = toBrowserTask(lease, secret, 1100000);
  const page = {
    pageId: "clients", canonicalUrl: claims.pages[0].url, pageTitle: "Clients",
    collectedAtMs: 1100000, schemaVersion: 1 as const, canonicalHash: "a".repeat(64),
    diagnostics: { pageId: "clients", state: "INCOMPLETE" as const, url: claims.pages[0].url,
      title: "Clients", collectedAtMs: 1100000, complete: false, expectedCount: 0,
      extractedCount: 0, reason: "Fixture only." }, records: []
  };
  const result = toWorkerResultEnvelope(task, [page]);
  assert.equal(result.pages.length, 1);
  assert.throws(() => toWorkerResultEnvelope(task, [{ ...page, pageId: "unknown" }]));
  assert.throws(() => toWorkerResultEnvelope(task, [{ ...page, diagnostics: { ...page.diagnostics, complete: true } }]));
});
