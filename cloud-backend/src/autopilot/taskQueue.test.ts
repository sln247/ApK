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
