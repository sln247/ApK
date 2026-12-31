/**
 * In-memory health of the background Cloud Connect sync loop.
 * Reported by /health so a dead or failing scheduler is visible instead of a
 * constant "ok". Holds no credentials or subscriber data.
 */
export type SyncHealthStatus = "NOT_STARTED" | "DISABLED" | "OK" | "DEGRADED" | "STALE";

export interface SyncHealthSnapshot {
  status: SyncHealthStatus;
  schedulerEnabled: boolean;
  inProgress: boolean;
  lastCycleStartedAtMs: number;
  lastCycleFinishedAtMs: number;
  lastSuccessAtMs: number;
  lastError: string;
  consecutiveFailedCycles: number;
  consecutiveLockErrors: number;
  cyclesRun: number;
  lastAccountsAttempted: number;
  lastAccountsSucceeded: number;
  lastSkipReason: string;
  lastSkippedAtMs: number;
  leaseOwnerId: string;
}

class SyncHealthTracker {
  private schedulerEnabled = true;
  private inProgress = false;
  private lastCycleStartedAtMs = 0;
  private lastCycleFinishedAtMs = 0;
  private lastSuccessAtMs = 0;
  private lastError = "";
  private consecutiveFailedCycles = 0;
  private consecutiveLockErrors = 0;
  private cyclesRun = 0;
  private lastAccountsAttempted = 0;
  private lastAccountsSucceeded = 0;
  private lastSkipReason = "";
  private lastSkippedAtMs = 0;
  private leaseOwnerId = "";

  setSchedulerEnabled(enabled: boolean): void {
    this.schedulerEnabled = enabled;
  }

  setLeaseOwnerId(ownerId: string): void {
    this.leaseOwnerId = ownerId.slice(0, 64);
  }

  startCycle(nowMs: number): void {
    this.lastCycleStartedAtMs = nowMs;
    this.inProgress = true;
  }

  recordSkippedCycle(nowMs: number, reason: string): void {
    this.lastSkippedAtMs = nowMs;
    this.lastSkipReason = (reason || "SKIPPED").slice(0, 80);
  }

  /** Records Firestore lock/pre-cycle failures without refreshing lastSuccessAtMs. */
  recordPreCycleError(nowMs: number, error = ""): void {
    this.inProgress = false;
    this.lastCycleFinishedAtMs = nowMs;
    this.consecutiveFailedCycles += 1;
    this.consecutiveLockErrors += 1;
    this.lastError = (error || "Scheduler lock acquisition failed").slice(0, 200);
  }

  /** A cycle with no accounts to sync counts as healthy; attempted>0 requires all attempted accounts to succeed. */
  finishCycle(nowMs: number, attempted: number, succeeded: number, error = ""): void {
    this.inProgress = false;
    this.lastCycleFinishedAtMs = nowMs;
    this.cyclesRun += 1;
    this.lastAccountsAttempted = attempted;
    this.lastAccountsSucceeded = succeeded;
    this.consecutiveLockErrors = 0;
    const healthy = attempted === 0 || succeeded === attempted;
    if (healthy) {
      this.lastSuccessAtMs = nowMs;
      this.lastError = "";
      this.lastSkipReason = "";
      this.consecutiveFailedCycles = 0;
    } else {
      this.consecutiveFailedCycles += 1;
      this.lastError = (error || "Some accounts failed to sync").slice(0, 200);
    }
  }

  snapshot(nowMs: number, expectedIntervalMs: number): SyncHealthSnapshot {
    let status: SyncHealthStatus;
    if (!this.schedulerEnabled && this.cyclesRun === 0 && this.consecutiveFailedCycles === 0) {
      status = "DISABLED";
    } else if (this.consecutiveFailedCycles > 0 && this.cyclesRun === 0) {
      status = "DEGRADED";
    } else if (this.cyclesRun === 0) {
      status = "NOT_STARTED";
    } else if (!this.inProgress && nowMs - this.lastCycleFinishedAtMs > expectedIntervalMs * 3 + 60_000) {
      status = "STALE";
    } else if (this.consecutiveFailedCycles > 0) {
      status = "DEGRADED";
    } else {
      status = "OK";
    }
    return {
      status,
      schedulerEnabled: this.schedulerEnabled,
      inProgress: this.inProgress,
      lastCycleStartedAtMs: this.lastCycleStartedAtMs,
      lastCycleFinishedAtMs: this.lastCycleFinishedAtMs,
      lastSuccessAtMs: this.lastSuccessAtMs,
      lastError: this.lastError,
      consecutiveFailedCycles: this.consecutiveFailedCycles,
      consecutiveLockErrors: this.consecutiveLockErrors,
      cyclesRun: this.cyclesRun,
      lastAccountsAttempted: this.lastAccountsAttempted,
      lastAccountsSucceeded: this.lastAccountsSucceeded,
      lastSkipReason: this.lastSkipReason,
      lastSkippedAtMs: this.lastSkippedAtMs,
      leaseOwnerId: this.leaseOwnerId,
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
