import test from "node:test";
import assert from "node:assert/strict";
import { CloudBackendClient, requestGitHubActionsOidcToken } from "./cloudBackendClient.js";

test("Cloud Backend client rejects non-HTTPS endpoints", () => {
  assert.throws(() => new CloudBackendClient("rocket-cloud-autopilot", "http://api.example"));
});

test("OIDC token request uses the GitHub-provided endpoint and requested audience", async () => {
  const previousUrl = process.env.ACTIONS_ID_TOKEN_REQUEST_URL;
  const previousToken = process.env.ACTIONS_ID_TOKEN_REQUEST_TOKEN;
  try {
    process.env.ACTIONS_ID_TOKEN_REQUEST_URL = "https://pipelines.actions.githubusercontent.com/example/_apis/oauth2/v2.0/token";
    process.env.ACTIONS_ID_TOKEN_REQUEST_TOKEN = "ephemeral-request-token";
    let requested = "";
    const token = await requestGitHubActionsOidcToken("rocket-cloud-autopilot", async (input, init) => {
      requested = String(input);
      assert.equal(new Headers(init?.headers).get("authorization"), "Bearer ephemeral-request-token");
      return new Response(JSON.stringify({ value: "x".repeat(150) }), { status: 200 });
    });
    assert.equal(token.length, 150);
    assert.equal(new URL(requested).searchParams.get("audience"), "rocket-cloud-autopilot");
  } finally {
    if (previousUrl === undefined) delete process.env.ACTIONS_ID_TOKEN_REQUEST_URL;
    else process.env.ACTIONS_ID_TOKEN_REQUEST_URL = previousUrl;
    if (previousToken === undefined) delete process.env.ACTIONS_ID_TOKEN_REQUEST_TOKEN;
    else process.env.ACTIONS_ID_TOKEN_REQUEST_TOKEN = previousToken;
  }
});

test("OIDC token request rejects untrusted endpoints", async () => {
  const previousUrl = process.env.ACTIONS_ID_TOKEN_REQUEST_URL;
  const previousToken = process.env.ACTIONS_ID_TOKEN_REQUEST_TOKEN;
  try {
    process.env.ACTIONS_ID_TOKEN_REQUEST_URL = "https://attacker.example/token";
    process.env.ACTIONS_ID_TOKEN_REQUEST_TOKEN = "ephemeral-request-token";
    await assert.rejects(() => requestGitHubActionsOidcToken("rocket-cloud-autopilot"));
  } finally {
    if (previousUrl === undefined) delete process.env.ACTIONS_ID_TOKEN_REQUEST_URL;
    else process.env.ACTIONS_ID_TOKEN_REQUEST_URL = previousUrl;
    if (previousToken === undefined) delete process.env.ACTIONS_ID_TOKEN_REQUEST_TOKEN;
    else process.env.ACTIONS_ID_TOKEN_REQUEST_TOKEN = previousToken;
  }
});

test("Cloud Backend client requests a short-lived OIDC token for each API call", async () => {
  const audiences: string[] = [];
  const requests: Array<{ url: string; authorization: string | null }> = [];
  const client = new CloudBackendClient(
    "rocket-cloud-autopilot",
    "https://backend.example",
    async (input, init) => {
      requests.push({ url: String(input), authorization: new Headers(init?.headers).get("authorization") });
      return new Response(JSON.stringify({ ok: true, lease: null }), { status: 200 });
    },
    async (audience) => {
      audiences.push(audience);
      return `jwt-${audiences.length}`;
    }
  );
  await client.claimNext();
  await client.claimNext();
  assert.deepEqual(audiences, ["rocket-cloud-autopilot", "rocket-cloud-autopilot"]);
  assert.deepEqual(requests.map((request) => request.authorization), ["Bearer jwt-1", "Bearer jwt-2"]);
});
