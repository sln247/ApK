/**
 * In-memory health of the background Cloud Connect sync loop.
 * Reported by /health so a dead or failing scheduler is visible instead of a
 * constant "ok". Holds no credentials or subscriber data.
 */
export type SyncHealthStatus = "NOT_STARTED" | "OK" | "DEGRADED" | "STALE";

export interface SyncHealthSnapshot {
  status: SyncHealthStatus;
  lastCycleStartedAtMs: number;
  lastCycleFinishedAtMs: number;
  lastSuccessAtMs: number;
  lastError: string;
  consecutiveFailedCycles: number;
  cyclesRun: number;
  lastAccountsAttempted: number;
  lastAccountsSucceeded: number;
}

class SyncHealthTracker {
  private lastCycleStartedAtMs = 0;
  private lastCycleFinishedAtMs = 0;
  private lastSuccessAtMs = 0;
  private lastError = "";
  private consecutiveFailedCycles = 0;
  private cyclesRun = 0;
  private lastAccountsAttempted = 0;
  private lastAccountsSucceeded = 0;

  startCycle(nowMs: number): void {
    this.lastCycleStartedAtMs = nowMs;
  }

  /** A cycle with no accounts to sync counts as healthy; attempted>0 requires all attempted accounts to succeed. */
  finishCycle(nowMs: number, attempted: number, succeeded: number, error = ""): void {
    this.lastCycleFinishedAtMs = nowMs;
    this.cyclesRun += 1;
    this.lastAccountsAttempted = attempted;
    this.lastAccountsSucceeded = succeeded;
    const healthy = attempted === 0 || succeeded === attempted;
    if (healthy) {
      this.lastSuccessAtMs = nowMs;
      this.lastError = "";
      this.consecutiveFailedCycles = 0;
    } else {
      this.consecutiveFailedCycles += 1;
      this.lastError = (error || "Some accounts failed to sync").slice(0, 200);
    }
  }

  snapshot(nowMs: number, expectedIntervalMs: number): SyncHealthSnapshot {
    let status: SyncHealthStatus;
    if (this.cyclesRun === 0) status = "NOT_STARTED";
    else if (nowMs - this.lastCycleFinishedAtMs > expectedIntervalMs * 3 + 60_000) status = "STALE";
    else if (this.consecutiveFailedCycles > 0) status = "DEGRADED";
    else status = "OK";
    return {
      status,
      lastCycleStartedAtMs: this.lastCycleStartedAtMs,
      lastCycleFinishedAtMs: this.lastCycleFinishedAtMs,
      lastSuccessAtMs: this.lastSuccessAtMs,
      lastError: this.lastError,
      consecutiveFailedCycles: this.consecutiveFailedCycles,
      cyclesRun: this.cyclesRun,
      lastAccountsAttempted: this.lastAccountsAttempted,
      lastAccountsSucceeded: this.lastAccountsSucceeded,
    };
  }

  resetForTests(): void {
    Object.assign(this, new SyncHealthTracker());
  }
}

export const syncHealth = new SyncHealthTracker();

export function expectedSyncIntervalMs(): number {
  const v = Number.parseInt(process.env.CLOUD_SYNC_INTERVAL_MS || "180000", 10);
  return Number.isFinite(v) && v > 0 ? v : 180000;
}
