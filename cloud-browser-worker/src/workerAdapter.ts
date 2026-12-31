import type { BrowserTask, PageExtraction } from "./contracts.js";
import { verifyWorkerLease, type SignedWorkerLease } from "./workerLease.js";

export interface CloudWorkerLease extends SignedWorkerLease {
  signature: string;
}

export interface WorkerResultEnvelope {
  protocolVersion: 1;
  taskId: string;
  panelId: string;
  pages: PageExtraction[];
}

/** Verifies the full signed lease, then projects only the BrowserTask contract. */
export function toBrowserTask(lease: CloudWorkerLease, secret: string, nowMs = Date.now()): BrowserTask {
  const { signature, ...claims } = lease;
  verifyWorkerLease(claims, signature, secret, nowMs);
  return {
    protocolVersion: 1,
    taskId: lease.taskId,
    panelId: lease.panelId,
    authorizedOrigin: lease.authorizedOrigin,
    issuedAtMs: lease.issuedAtMs,
    expiresAtMs: lease.expiresAtMs,
    pageIntervalMs: lease.pageIntervalMs,
    pages: lease.pages
  };
}

/** Keeps the backend result envelope in one typed, testable place. */
export function toWorkerResultEnvelope(task: BrowserTask, pages: PageExtraction[]): WorkerResultEnvelope {
  if (!pages.length || pages.length > 40) throw new Error("Worker result must contain 1 to 40 pages.");
  const allowed = new Map(task.pages.filter((page) => page.enabled).map((page) => [page.pageId, page]));
  const seen = new Set<string>();
  for (const page of pages) {
    const registered = allowed.get(page.pageId);
    if (!registered || seen.has(page.pageId)) throw new Error("Result contains an unregistered or duplicate page.");
    seen.add(page.pageId);
    const url = new URL(page.canonicalUrl);
    const registeredUrl = new URL(registered.url);
    if (url.protocol !== "https:" || url.origin !== task.authorizedOrigin ||
        url.username || url.password || url.hash || url.pathname !== registeredUrl.pathname ||
        url.search !== registeredUrl.search || page.diagnostics.complete !== false) {
      throw new Error("Result page is outside the registered incomplete-diagnostics contract.");
    }
  }
  return { protocolVersion: 1, taskId: task.taskId, panelId: task.panelId, pages };
}
