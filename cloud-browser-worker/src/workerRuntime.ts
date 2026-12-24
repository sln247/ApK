import type { PageExtraction } from "./contracts.js";
import type { CloudBackendClient } from "./cloudBackendClient.js";
import { toBrowserTask, toWorkerResultEnvelope, type CloudWorkerLease } from "./workerAdapter.js";

export interface WorkerBackend {
  claimNext(): Promise<CloudWorkerLease | null>;
  submitResult(lease: CloudWorkerLease, result: ReturnType<typeof toWorkerResultEnvelope>): Promise<boolean>;
  acknowledgeFailure(lease: CloudWorkerLease, errorCode: string): Promise<boolean>;
}

export type BrowserTaskExecutor = (task: ReturnType<typeof toBrowserTask>) => Promise<PageExtraction[]>;

export type TaskRunOutcome =
  | { status: "IDLE" }
  | { status: "COMPLETED"; taskId: string; pageCount: number }
  | { status: "FAILED"; taskId: string; errorCode: string; acknowledged: boolean };

function safeErrorCode(error: unknown): string {
  const raw = error instanceof Error ? error.name : "WORKER_EXECUTION_FAILED";
  return /^[A-Z][A-Z0-9_]{0,63}$/.test(raw) ? raw : "WORKER_EXECUTION_FAILED";
}

/** Claims and processes at most one task. Browser execution is injected so no session
 * credentials, cookies, or login behavior can be silently introduced by the runtime.
 */
export async function processNextTask(options: {
  backend: WorkerBackend;
  leaseSecret: string;
  executeTask: BrowserTaskExecutor;
  nowMs?: number;
}): Promise<TaskRunOutcome> {
  const lease = await options.backend.claimNext();
  if (!lease) return { status: "IDLE" };

  try {
    const task = toBrowserTask(lease, options.leaseSecret, options.nowMs);
    const pages = await options.executeTask(task);
    const envelope = toWorkerResultEnvelope(task, pages);
    const accepted = await options.backend.submitResult(lease, envelope);
    if (!accepted) throw new Error("RESULT_REJECTED");
    return { status: "COMPLETED", taskId: lease.taskId, pageCount: pages.length };
  } catch (error) {
    const errorCode = safeErrorCode(error);
    let acknowledged = false;
    try {
      acknowledged = await options.backend.acknowledgeFailure(lease, errorCode);
    } catch {
      acknowledged = false;
    }
    return { status: "FAILED", taskId: lease.taskId, errorCode, acknowledged };
  }
}

function wait(ms: number, signal: AbortSignal): Promise<void> {
  if (signal.aborted) return Promise.resolve();
  return new Promise((resolve) => {
    const timer = setTimeout(done, ms);
    function done() {
      clearTimeout(timer);
      signal.removeEventListener("abort", done);
      resolve();
    }
    signal.addEventListener("abort", done, { once: true });
  });
}

/** Explicitly invoked bounded polling loop. It never starts on module import.
 * The caller owns process lifecycle and must provide an authorized executor.
 */
export async function runWorkerLoop(options: {
  backend: WorkerBackend;
  leaseSecret: string;
  executeTask: BrowserTaskExecutor;
  signal: AbortSignal;
  idlePollIntervalMs?: number;
  onOutcome?: (outcome: TaskRunOutcome) => void | Promise<void>;
}): Promise<void> {
  const idlePollIntervalMs = options.idlePollIntervalMs ?? 5_000;
  if (!Number.isInteger(idlePollIntervalMs) || idlePollIntervalMs < 1_000 || idlePollIntervalMs > 60_000) {
    throw new Error("Worker idle poll interval must be between 1 and 60 seconds.");
  }
  while (!options.signal.aborted) {
    let outcome: TaskRunOutcome;
    try {
      outcome = await processNextTask(options);
    } catch {
      outcome = { status: "FAILED", taskId: "", errorCode: "CLAIM_FAILED", acknowledged: false };
    }
    await options.onOutcome?.(outcome);
    if (outcome.status === "IDLE" || outcome.status === "FAILED") {
      await wait(idlePollIntervalMs, options.signal);
    }
  }
}


/** Production-facing adapter: connects the explicit runtime loop to the HTTPS Cloud Connect client.
 * Callers must still provide a reviewed browser executor and an abort signal.
 */
export async function runCloudWorker(options: {
  client: CloudBackendClient;
  leaseSecret: string;
  executeTask: BrowserTaskExecutor;
  signal: AbortSignal;
  idlePollIntervalMs?: number;
  onOutcome?: (outcome: TaskRunOutcome) => void | Promise<void>;
}): Promise<void> {
  return runWorkerLoop({
    backend: options.client,
    leaseSecret: options.leaseSecret,
    executeTask: options.executeTask,
    signal: options.signal,
    idlePollIntervalMs: options.idlePollIntervalMs,
    onOutcome: options.onOutcome
  });
}
