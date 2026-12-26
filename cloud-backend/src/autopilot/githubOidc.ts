import { createPublicKey, verify as verifySignature, type JsonWebKey } from "node:crypto";

const ISSUER = "https://token.actions.githubusercontent.com";
const JWKS_URL = `${ISSUER}/.well-known/jwks`;
const MAX_CLOCK_SKEW_SECONDS = 60;
const MAX_TOKEN_AGE_SECONDS = 10 * 60;

interface GitHubOidcClaims {
  iss?: unknown;
  aud?: unknown;
  sub?: unknown;
  exp?: unknown;
  iat?: unknown;
  nbf?: unknown;
  repository?: unknown;
  repository_owner?: unknown;
  ref?: unknown;
  workflow_ref?: unknown;
  job_workflow_ref?: unknown;
}

interface JwkSet {
  keys?: Array<JsonWebKey & { kid?: string; alg?: string; use?: string }>;
}

export interface GitHubOidcPolicy {
  audience: string;
  repository: string;
  ref: string;
  workflowRef: string;
}

export type OidcFetch = (url: string, init?: RequestInit) => Promise<Response>;

let cachedKeys: { expiresAtMs: number; keys: JwkSet["keys"] } | null = null;

function decodePart(value: string): Record<string, unknown> {
  const decoded = Buffer.from(value, "base64url").toString("utf8");
  const parsed: unknown = JSON.parse(decoded);
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("Malformed OIDC token.");
  }
  return parsed as Record<string, unknown>;
}

async function getSigningKey(kid: string, fetcher: OidcFetch, nowMs: number): Promise<JsonWebKey> {
  if (!cachedKeys || cachedKeys.expiresAtMs <= nowMs) {
    const response = await fetcher(JWKS_URL, { headers: { accept: "application/json" }, signal: AbortSignal.timeout(5000) });
    if (!response.ok) throw new Error("GitHub OIDC signing keys are unavailable.");
    const body = await response.json() as JwkSet;
    if (!Array.isArray(body.keys) || body.keys.length < 1 || body.keys.length > 20) {
      throw new Error("GitHub OIDC signing key set is invalid.");
    }
    cachedKeys = { keys: body.keys, expiresAtMs: nowMs + 5 * 60_000 };
  }
  const match = cachedKeys.keys?.find((key) => key.kid === kid && key.kty === "RSA" &&
    key.alg === "RS256" && key.use === "sig");
  if (!match) {
    cachedKeys = null;
    throw new Error("GitHub OIDC signing key was not found.");
  }
  return match;
}

/** Verifies GitHub Actions OIDC JWTs without accepting unsigned or weakly-specified tokens.
 * The repository, branch/ref and workflow must all match explicit server-side policy.
 */
export async function verifyGitHubActionsOidcToken(
  token: string,
  policy: GitHubOidcPolicy,
  options: { fetcher?: OidcFetch; nowMs?: number } = {}
): Promise<GitHubOidcClaims> {
  if (!token || token.length > 16_384) throw new Error("Missing or oversized GitHub OIDC token.");
  if (!policy.audience || !policy.repository || !policy.ref || !policy.workflowRef) {
    throw new Error("GitHub OIDC worker policy is not fully configured.");
  }
  const parts = token.split(".");
  if (parts.length !== 3) throw new Error("Malformed GitHub OIDC token.");
  const header = decodePart(parts[0]);
  const claims = decodePart(parts[1]) as GitHubOidcClaims;
  if (header.alg !== "RS256" || typeof header.kid !== "string" || !header.kid) {
    throw new Error("Unsupported GitHub OIDC signing algorithm.");
  }

  const nowMs = options.nowMs ?? Date.now();
  const nowSeconds = Math.floor(nowMs / 1000);
  const issuedAt = Number(claims.iat);
  const expiresAt = Number(claims.exp);
  const notBefore = claims.nbf === undefined ? 0 : Number(claims.nbf);
  const audiences = Array.isArray(claims.aud) ? claims.aud : [claims.aud];
  if (claims.iss !== ISSUER || !audiences.includes(policy.audience) ||
      !Number.isFinite(issuedAt) || !Number.isFinite(expiresAt) || !Number.isFinite(notBefore) ||
      issuedAt > nowSeconds + MAX_CLOCK_SKEW_SECONDS ||
      nowSeconds - issuedAt > MAX_TOKEN_AGE_SECONDS ||
      expiresAt <= nowSeconds - MAX_CLOCK_SKEW_SECONDS ||
      (notBefore > 0 && notBefore > nowSeconds + MAX_CLOCK_SKEW_SECONDS)) {
    throw new Error("GitHub OIDC token claims are expired or invalid.");
  }
  if (claims.sub !== `repo:${policy.repository}:ref:${policy.ref}` ||
      claims.repository !== policy.repository || claims.ref !== policy.ref ||
      claims.workflow_ref !== policy.workflowRef) {
    throw new Error("GitHub OIDC token is not from the authorized repository workflow.");
  }

  const fetcher = options.fetcher ?? fetch;
  const jwk = await getSigningKey(header.kid, fetcher, nowMs);
  const publicKey = createPublicKey({ key: jwk, format: "jwk" });
  const signingInput = Buffer.from(`${parts[0]}.${parts[1]}`, "utf8");
  const signature = Buffer.from(parts[2], "base64url");
  if (!verifySignature("RSA-SHA256", signingInput, publicKey, signature)) {
    throw new Error("GitHub OIDC token signature verification failed.");
  }
  return claims;
}

export function resetGitHubOidcKeyCacheForTests(): void {
  cachedKeys = null;
}
