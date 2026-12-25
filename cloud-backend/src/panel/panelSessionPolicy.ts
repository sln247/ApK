/**
 * Deterministic, in-memory policy for evaluating a panel-session lease.
 *
 * This module deliberately does NOT create, store, serialize, refresh, or reuse
 * cookies. It is an isolated policy primitive until panel-specific expiry and
 * request-budget limits are measured and approved.
 */
export type PanelSessionInvalidationReason =
  | "MAX_AGE"
  | "IDLE_TIMEOUT"
  | "REQUEST_LIMIT"
  | "CLOCK_ROLLBACK"
  | "ALREADY_INVALID";

export interface PanelSessionPolicyConfig {
  maxAgeMs: number;
  idleTimeoutMs: number;
  maxRequests: number;
}

export interface PanelSessionLease {
  readonly createdAtMs: number;
  lastUsedAtMs: number;
  requestCount: number;
  invalidatedReason: PanelSessionInvalidationReason | null;
}

export type PanelSessionDecision =
  | { allowed: true; remainingRequests: number }
  | { allowed: false; reason: PanelSessionInvalidationReason };

function assertPositiveFiniteInteger(name: string, value: number): void {
  if (!Number.isSafeInteger(value) || value <= 0) {
    throw new RangeError(`${name} must be a positive safe integer`);
  }
}

export class PanelSessionBudget {
  constructor(private readonly config: PanelSessionPolicyConfig) {
    assertPositiveFiniteInteger("maxAgeMs", config.maxAgeMs);
    assertPositiveFiniteInteger("idleTimeoutMs", config.idleTimeoutMs);
    assertPositiveFiniteInteger("maxRequests", config.maxRequests);
  }

  createLease(nowMs: number): PanelSessionLease {
    this.assertClock(nowMs);
    return {
      createdAtMs: nowMs,
      lastUsedAtMs: nowMs,
      requestCount: 0,
      invalidatedReason: null,
    };
  }

  evaluate(lease: PanelSessionLease, nowMs: number): PanelSessionDecision {
    this.assertClock(nowMs);
    const invalidate = (reason: PanelSessionInvalidationReason): PanelSessionDecision => {
      lease.invalidatedReason = reason;
      return { allowed: false, reason };
    };

    if (lease.invalidatedReason) {
      return { allowed: false, reason: "ALREADY_INVALID" };
    }
    if (nowMs < lease.createdAtMs || nowMs < lease.lastUsedAtMs) {
      return invalidate("CLOCK_ROLLBACK");
    }
    if (nowMs - lease.createdAtMs >= this.config.maxAgeMs) {
      return invalidate("MAX_AGE");
    }
    if (nowMs - lease.lastUsedAtMs >= this.config.idleTimeoutMs) {
      return invalidate("IDLE_TIMEOUT");
    }
    if (lease.requestCount >= this.config.maxRequests) {
      return invalidate("REQUEST_LIMIT");
    }
    return {
      allowed: true,
      remainingRequests: this.config.maxRequests - lease.requestCount,
    };
  }

  recordRequest(lease: PanelSessionLease, nowMs: number): PanelSessionDecision {
    const decision = this.evaluate(lease, nowMs);
    if (!decision.allowed) return decision;
    lease.requestCount += 1;
    lease.lastUsedAtMs = nowMs;
    return {
      allowed: true,
      remainingRequests: this.config.maxRequests - lease.requestCount,
    };
  }

  private assertClock(nowMs: number): void {
    if (!Number.isSafeInteger(nowMs) || nowMs < 0) {
      throw new RangeError("nowMs must be a non-negative safe integer");
    }
  }
}
