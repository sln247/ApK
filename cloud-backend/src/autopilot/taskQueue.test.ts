import test from "node:test";
import assert from "node:assert/strict";
import { containsSensitiveAutopilotResultKey, isValidAutopilotWorkerScope, normalizeAutopilotOrigin, verifyWorkerServiceSecret } from "./taskQueue.js";

test("worker service secret comparison rejects weak configuration and mismatches", () => {
  const secret = "a sufficiently long secret value with over thirty two bytes";
  assert.equal(verifyWorkerServiceSecret(secret, secret), true);
  assert.equal(verifyWorkerServiceSecret("wrong", secret), false);
  assert.equal(verifyWorkerServiceSecret(secret, "short"), false);
});

test("Autopilot origin accepts canonical HTTPS origins only", () => {
  assert.equal(normalizeAutopilotOrigin("https://isp.example.com"), "https://isp.example.com");
  assert.throws(() => normalizeAutopilotOrigin("http://isp.example.com"));
  assert.throws(() => normalizeAutopilotOrigin("https://isp.example.com/path"));
  assert.throws(() => normalizeAutopilotOrigin("https://user:pass@isp.example.com"));
});

test("worker scope identifiers reject blank, malformed, and oversized values", () => {
  assert.equal(isValidAutopilotWorkerScope("firebase_uid_123", "panel-01"), true);
  assert.equal(isValidAutopilotWorkerScope("", "panel-01"), false);
  assert.equal(isValidAutopilotWorkerScope("uid", "panel/other"), false);
  assert.equal(isValidAutopilotWorkerScope("x".repeat(129), "panel-01"), false);
  assert.equal(isValidAutopilotWorkerScope("uid", "p".repeat(129)), false);
});


test("Autopilot result boundary rejects credential and session keys recursively", () => {
  assert.equal(containsSensitiveAutopilotResultKey({ clientName: "Example", ipAddress: "192.0.2.1" }), false);
  assert.equal(containsSensitiveAutopilotResultKey({ password: "must-not-persist" }), true);
  assert.equal(containsSensitiveAutopilotResultKey({ nested: { apiKey: "must-not-persist" } }), true);
  assert.equal(containsSensitiveAutopilotResultKey([{ headers: { authorization: "Bearer ..." } }]), true);
  assert.equal(containsSensitiveAutopilotResultKey({ sessionStatus: "active" }), true);
});
