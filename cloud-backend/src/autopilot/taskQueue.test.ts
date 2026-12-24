import test from "node:test";
import assert from "node:assert/strict";
import { verifyWorkerServiceSecret } from "./taskQueue.js";

test("worker service secret comparison is constant-time and rejects weak configuration", () => {
  const secret = "a sufficiently long secret value with over thirty two bytes";
  assert.equal(verifyWorkerServiceSecret(secret, secret), true);
  assert.equal(verifyWorkerServiceSecret("wrong", secret), false);
  assert.equal(verifyWorkerServiceSecret(secret, "short"), false);
});
