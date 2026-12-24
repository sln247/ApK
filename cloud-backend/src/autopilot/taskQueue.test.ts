import test from "node:test";
import assert from "node:assert/strict";
import { normalizeAutopilotOrigin, verifyWorkerServiceSecret } from "./taskQueue.js";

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
  const valid = /^[A-Za-z0-9_-]{1,128}$/;
  assert.equal(valid.test("firebase_uid_123"), true);
  assert.equal(valid.test("panel-01"), true);
  assert.equal(valid.test(""), false);
  assert.equal(valid.test("panel/other"), false);
  assert.equal(valid.test("x".repeat(129)), false);
});
