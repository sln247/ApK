import test from "node:test";
import assert from "node:assert/strict";
import { CloudBackendClient } from "./cloudBackendClient.js";

const token = "test-worker-service-token-with-more-than-thirty-two-bytes";
test("Cloud Backend client rejects non-HTTPS endpoints and weak service tokens", () => {
  assert.throws(() => new CloudBackendClient(token, "http://api.example"));
  assert.throws(() => new CloudBackendClient("weak", "https://api.example"));
});

test("claim request sends worker service authentication and returns the lease", async () => {
  let observedUrl = "";
  let observedToken = "";
  const client = new CloudBackendClient(token, "https://api.example", async (input, init) => {
    observedUrl = String(input);
    observedToken = new Headers(init?.headers).get("x-worker-service-token") || "";
    return new Response(JSON.stringify({ ok: true, lease: null }), { status: 200,
      headers: { "content-type": "application/json" } });
  });
  assert.equal(await client.claimNext(), null);
  assert.equal(observedUrl, "https://api.example/internal/v1/autopilot/tasks/claim");
  assert.equal(observedToken, token);
});
