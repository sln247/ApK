import test from "node:test";
import assert from "node:assert/strict";
import { generateKeyPairSync, sign } from "node:crypto";
import { resetGitHubOidcKeyCacheForTests, verifyGitHubActionsOidcToken } from "./githubOidc.js";

const { privateKey, publicKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
const jwk = publicKey.export({ format: "jwk" });
const policy = {
  audience: "rocket-cloud-autopilot",
  repository: "sln247/ApK",
  ref: "refs/heads/feature/cloud-autopilot-browser",
  workflowRef: "sln247/ApK/.github/workflows/cloud-autopilot-runtime.yml@refs/heads/feature/cloud-autopilot-browser"
};

function makeToken(overrides: Record<string, unknown> = {}): string {
  const now = Math.floor(Date.now() / 1000);
  const header = Buffer.from(JSON.stringify({ alg: "RS256", typ: "JWT", kid: "test-key" })).toString("base64url");
  const payload = Buffer.from(JSON.stringify({
    iss: "https://token.actions.githubusercontent.com",
    aud: policy.audience,
    sub: "repo:sln247/ApK:ref:refs/heads/feature/cloud-autopilot-browser",
    repository: policy.repository,
    repository_owner: "sln247",
    ref: policy.ref,
    workflow_ref: policy.workflowRef,
    iat: now,
    nbf: now - 1,
    exp: now + 300,
    ...overrides
  })).toString("base64url");
  const input = `${header}.${payload}`;
  const signature = sign("RSA-SHA256", Buffer.from(input), privateKey).toString("base64url");
  return `${input}.${signature}`;
}

const fetcher = async () => new Response(JSON.stringify({
  keys: [{ ...jwk, kid: "test-key", alg: "RS256", use: "sig" }]
}), { status: 200, headers: { "content-type": "application/json" } });

test("GitHub OIDC verifier accepts only the configured workflow identity", async () => {
  resetGitHubOidcKeyCacheForTests();
  const claims = await verifyGitHubActionsOidcToken(makeToken(), policy, { fetcher });
  assert.equal(claims.repository, policy.repository);
  assert.equal(claims.workflow_ref, policy.workflowRef);
});

test("GitHub OIDC verifier rejects wrong repository, ref, workflow, audience and issuer", async () => {
  for (const overrides of [
    { repository: "attacker/repo" },
    { sub: "repo:attacker/repo:ref:refs/heads/main" },
    { ref: "refs/heads/main" },
    { workflow_ref: "sln247/ApK/.github/workflows/other.yml@refs/heads/feature/cloud-autopilot-browser" },
    { aud: "wrong-audience" },
    { iss: "https://attacker.example" }
  ]) {
    resetGitHubOidcKeyCacheForTests();
    await assert.rejects(() => verifyGitHubActionsOidcToken(makeToken(overrides), policy, { fetcher }));
  }
});

test("GitHub OIDC verifier rejects expired, stale and invalidly signed tokens", async () => {
  resetGitHubOidcKeyCacheForTests();
  const now = Math.floor(Date.now() / 1000);
  await assert.rejects(() => verifyGitHubActionsOidcToken(makeToken({ exp: now - 100 }), policy, { fetcher }));
  await assert.rejects(() => verifyGitHubActionsOidcToken(makeToken({ iat: now - 900 }), policy, { fetcher }));
  const token = makeToken();
  const invalid = `${token.slice(0, token.lastIndexOf(".") + 1)}${Buffer.from("bad-signature").toString("base64url")}`;
  resetGitHubOidcKeyCacheForTests();
  await assert.rejects(() => verifyGitHubActionsOidcToken(invalid, policy, { fetcher }));
});
