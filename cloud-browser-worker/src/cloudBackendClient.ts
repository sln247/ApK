import type { WorkerResultEnvelope } from "./workerAdapter.js";
import type { CloudWorkerLease } from "./workerAdapter.js";

export type WorkerFetch = (input: string | URL, init?: RequestInit) => Promise<Response>;

export async function requestGitHubActionsOidcToken(
  audience: string,
  fetcher: WorkerFetch = fetch
): Promise<string> {
  const endpoint = process.env.ACTIONS_ID_TOKEN_REQUEST_URL || "";
  const requestToken = process.env.ACTIONS_ID_TOKEN_REQUEST_TOKEN || "";
  if (!audience || !endpoint || !requestToken) {
    throw new Error("GitHub Actions OIDC token endpoint is unavailable in this runtime.");
  }
  const url = new URL(endpoint);
  if (url.protocol !== "https:" || url.hostname !== "pipelines.actions.githubusercontent.com" ||
      url.username || url.password || url.hash) {
    throw new Error("GitHub Actions OIDC endpoint is not trusted.");
  }
  url.searchParams.set("audience", audience);
  const response = await fetcher(url, {
    method: "GET",
    headers: { authorization: `Bearer ${requestToken}`, accept: "application/json" },
    signal: AbortSignal.timeout(15000)
  });
  if (!response.ok) throw new Error("GitHub Actions OIDC token request failed.");
  const body = await response.json() as { value?: unknown };
  if (typeof body.value !== "string" || body.value.length < 100 || body.value.length > 16_384) {
    throw new Error("GitHub Actions returned an invalid OIDC token.");
  }
  return body.value;
}

export class CloudBackendClient {
  private readonly baseUrl: URL;
  constructor(
    private readonly oidcAudience: string,
    baseUrl: string,
    private readonly fetcher: WorkerFetch = fetch,
    private readonly tokenProvider: (audience: string) => Promise<string> = requestGitHubActionsOidcToken
  ) {
    this.baseUrl = new URL(baseUrl);
    if (this.baseUrl.protocol !== "https:" || this.baseUrl.username || this.baseUrl.password || this.baseUrl.search || this.baseUrl.hash) {
      throw new Error("Cloud Connect worker API must use a canonical HTTPS base URL.");
    }
    if (!oidcAudience) throw new Error("Worker OIDC audience is required.");
  }

  private async request<T>(path: string, init: RequestInit = {}): Promise<T> {
    const url = new URL(path, this.baseUrl);
    const headers = new Headers(init.headers);
    const token = await this.tokenProvider(this.oidcAudience);
    headers.set("authorization", `Bearer ${token}`);
    headers.set("content-type", "application/json");
    headers.set("cache-control", "no-store");
    const response = await this.fetcher(url, {
      ...init, headers,
      signal: init.signal || AbortSignal.timeout(20000)
    });
    const body = await response.json().catch(() => ({})) as Record<string, unknown>;
    if (!response.ok) throw new Error(`Cloud Connect worker API returned HTTP ${response.status}.`);
    return body as T;
  }

  async claimNext(): Promise<CloudWorkerLease | null> {
    const response = await this.request<{ ok: boolean; lease: CloudWorkerLease | null }>("/internal/v1/autopilot/tasks/claim", { method: "GET" });
    if (!response.ok) throw new Error("Cloud Connect rejected the worker claim request.");
    return response.lease || null;
  }

  async submitResult(lease: CloudWorkerLease, result: WorkerResultEnvelope): Promise<boolean> {
    const response = await this.request<{ accepted: boolean }>(`/internal/v1/autopilot/tasks/${encodeURIComponent(lease.taskId)}/result`, {
      method: "POST", body: JSON.stringify({ accountId: lease.accountId, panelId: lease.panelId,
        nonce: lease.nonce, signature: lease.signature, result })
    });
    return response.accepted === true;
  }

  async acknowledgeFailure(lease: CloudWorkerLease, errorCode: string): Promise<boolean> {
    const response = await this.request<{ accepted: boolean }>(`/internal/v1/autopilot/tasks/${encodeURIComponent(lease.taskId)}/ack`, {
      method: "POST", body: JSON.stringify({ accountId: lease.accountId, panelId: lease.panelId,
        nonce: lease.nonce, signature: lease.signature, state: "FAILED", errorCode })
    });
    return response.accepted === true;
  }
}
