import type { WorkerResultEnvelope } from "./workerAdapter.js";
import type { CloudWorkerLease } from "./workerAdapter.js";

export type WorkerFetch = (input: string | URL, init?: RequestInit) => Promise<Response>;

export class CloudBackendClient {
  private readonly baseUrl: URL;
  constructor(private readonly serviceToken: string, baseUrl: string, private readonly fetcher: WorkerFetch = fetch) {
    this.baseUrl = new URL(baseUrl);
    if (this.baseUrl.protocol !== "https:" || this.baseUrl.username || this.baseUrl.password || this.baseUrl.search || this.baseUrl.hash) {
      throw new Error("Cloud Connect worker API must use a canonical HTTPS base URL.");
    }
    if (Buffer.byteLength(serviceToken, "utf8") < 32) throw new Error("Worker service token is not configured securely.");
  }

  private async request<T>(path: string, init: RequestInit = {}): Promise<T> {
    const url = new URL(path, this.baseUrl);
    const headers = new Headers(init.headers);
    headers.set("x-worker-service-token", this.serviceToken);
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
