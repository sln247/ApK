export type AccountStatus = "ACTIVE" | "DUE" | "SUSPENDED" | "EXPIRED" | "UNKNOWN";

export type MonitoringStatus = "ONLINE" | "OFFLINE" | "UNKNOWN" | "UNMONITORED";

export interface ParsedRemainingDays {
  remainingDaysText: string;
  remainingDaysCount: number | null;
  isExpired: boolean;
  isToday: boolean;
  formattedCycle: string;
}

const EXPLICIT_EXPIRED_RE = /\bexpire[sd]?\b|\bexp\.?\b/i;
const NEGATIVE_DAYS_RE = /(?:^|\s)(-\d+)\s*(?:days?|d)?\b/i;
const BARE_DAYS_RE = /^(-?\d+)\s*(?:days?|d)?$/i;
const EXPIRED_DAYS_RE = /\bexpired\s*\(?\s*(\d+)\s*(?:days?|d)?\s*\)?/i;
const ISO_DATE_RE = /\b(\d{4})[-/](\d{1,2})[-/](\d{1,2})\b/;
const DMY_DATE_RE = /\b(\d{1,2})[-/](\d{1,2})[-/](\d{4})\b/;

function startOfUtcDay(ms: number): number {
  const d = new Date(ms);
  return Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate());
}

function clampRemainingDays(days: number): number {
  return Math.max(-36500, Math.min(36500, Math.trunc(days)));
}

export function normalizeStoredAccountStatus(raw: string | null | undefined): AccountStatus {
  const clean = (raw ?? "").trim().toUpperCase();
  if (clean === "ACTIVE") return "ACTIVE";
  if (clean === "DUE") return "DUE";
  if (clean === "SUSPENDED") return "SUSPENDED";
  if (clean === "EXPIRED") return "EXPIRED";
  if (clean === "UNKNOWN") return "UNKNOWN";
  if (clean.includes("EXPIRE")) return "EXPIRED";
  if (
    clean.includes("SUSPEND") ||
    clean.includes("INACTIVE") ||
    clean.includes("DISABLE") ||
    clean.includes("DEACTIV") ||
    clean.includes("BLOCK") ||
    clean.includes("LOCK") ||
    clean.includes("DISCONNECT")
  ) {
    return "SUSPENDED";
  }
  if (clean.includes("DUE") || clean.includes("UNPAID") || clean.includes("OVERDUE")) return "DUE";
  if (clean.includes("ACTIVE") || clean.includes("PAID") || clean === "ON" || clean === "OK") {
    return "ACTIVE";
  }
  return "UNKNOWN";
}

export function parseRemainingDays(
  raw: string | null | undefined,
  nowMs: number = Date.now(),
  explicitCount?: number | null
): ParsedRemainingDays {
  const text = (raw ?? "").trim();
  const hasExplicitCount = typeof explicitCount === "number" && Number.isFinite(explicitCount);
  const clampedExplicit = hasExplicitCount ? clampRemainingDays(explicitCount as number) : null;

  if (!text || text === "-" || text === "—" || text.toLowerCase() === "n/a") {
    if (clampedExplicit !== null) {
      return {
        remainingDaysText: clampedExplicit < 0 ? `Expired (${Math.abs(clampedExplicit)}d)` : String(clampedExplicit),
        remainingDaysCount: clampedExplicit,
        isExpired: clampedExplicit < 0,
        isToday: clampedExplicit === 0,
        formattedCycle:
          clampedExplicit < 0
            ? `Expired (${Math.abs(clampedExplicit)}d)`
            : clampedExplicit === 0
              ? "Today (0 Days)"
              : `${clampedExplicit} Days`,
      };
    }
    return {
      remainingDaysText: "",
      remainingDaysCount: null,
      isExpired: false,
      isToday: false,
      formattedCycle: "",
    };
  }

  // Check explicit "Expired (2d)" form
  const expDaysMatch = text.match(EXPIRED_DAYS_RE);
  if (expDaysMatch) {
    const absDays = Number.parseInt(expDaysMatch[1], 10);
    const derived = Number.isFinite(absDays) ? -Math.abs(absDays) : clampedExplicit;
    const finalCount = derived !== null && Number.isFinite(derived) ? clampRemainingDays(derived) : null;
    return {
      remainingDaysText: text.slice(0, 40),
      remainingDaysCount: finalCount,
      isExpired: true,
      isToday: false,
      formattedCycle: finalCount !== null && finalCount < 0 ? `Expired (${Math.abs(finalCount)}d)` : "Expired",
    };
  }

  // Check explicit "Expired" token
  if (EXPLICIT_EXPIRED_RE.test(text)) {
    const negMatch = text.match(NEGATIVE_DAYS_RE);
    const parsedNeg = negMatch ? Number.parseInt(negMatch[1], 10) : null;
    const finalCount =
      parsedNeg !== null && Number.isFinite(parsedNeg)
        ? clampRemainingDays(parsedNeg)
        : clampedExplicit !== null && clampedExplicit <= 0
          ? clampedExplicit
          : null;
    return {
      remainingDaysText: text.slice(0, 40),
      remainingDaysCount: finalCount,
      isExpired: true,
      isToday: false,
      formattedCycle:
        finalCount !== null && finalCount < 0 ? `Expired (${Math.abs(finalCount)}d)` : "Expired",
    };
  }

  // Check bare integer days: "15", "0", "-2", "15 Days", "-2d"
  const bareMatch = text.match(BARE_DAYS_RE);
  if (bareMatch) {
    const days = Number.parseInt(bareMatch[1], 10);
    if (Number.isFinite(days)) {
      const clamped = clampRemainingDays(days);
      const targetDate = new Date(startOfUtcDay(nowMs) + clamped * 86_400_000)
        .toISOString()
        .slice(0, 10);
      if (clamped < 0) {
        return {
          remainingDaysText: text.slice(0, 40),
          remainingDaysCount: clamped,
          isExpired: true,
          isToday: false,
          formattedCycle: `Expired (${Math.abs(clamped)}d) • ${targetDate}`,
        };
      }
      if (clamped === 0) {
        return {
          remainingDaysText: text.slice(0, 40),
          remainingDaysCount: 0,
          isExpired: false,
          isToday: true,
          formattedCycle: `Today (0 Days) • ${targetDate}`,
        };
      }
      return {
        remainingDaysText: text.slice(0, 40),
        remainingDaysCount: clamped,
        isExpired: false,
        isToday: false,
        formattedCycle: `${clamped} Days • ${targetDate}`,
      };
    }
  }

  // Check negative days embedded in text
  const negMatch = text.match(NEGATIVE_DAYS_RE);
  if (negMatch) {
    const days = Number.parseInt(negMatch[1], 10);
    if (Number.isFinite(days) && days < 0) {
      const clamped = clampRemainingDays(days);
      return {
        remainingDaysText: text.slice(0, 40),
        remainingDaysCount: clamped,
        isExpired: true,
        isToday: false,
        formattedCycle: `Expired (${Math.abs(clamped)}d)`,
      };
    }
  }

  // Check date strings (ISO yyyy-mm-dd or dd/mm/yyyy)
  const isoMatch = text.match(ISO_DATE_RE);
  if (isoMatch) {
    const y = Number.parseInt(isoMatch[1], 10);
    const m = Number.parseInt(isoMatch[2], 10);
    const d = Number.parseInt(isoMatch[3], 10);
    const dt = Date.UTC(y, m - 1, d);
    if (Number.isFinite(dt) && m >= 1 && m <= 12 && d >= 1 && d <= 31) {
      const diffDays = clampRemainingDays(Math.round((dt - startOfUtcDay(nowMs)) / 86_400_000));
      return {
        remainingDaysText: text.slice(0, 40),
        remainingDaysCount: diffDays,
        isExpired: diffDays < 0,
        isToday: diffDays === 0,
        formattedCycle: text.slice(0, 40),
      };
    }
  }

  const dmyMatch = text.match(DMY_DATE_RE);
  if (dmyMatch) {
    const d = Number.parseInt(dmyMatch[1], 10);
    const m = Number.parseInt(dmyMatch[2], 10);
    const y = Number.parseInt(dmyMatch[3], 10);
    const dt = Date.UTC(y, m - 1, d);
    if (Number.isFinite(dt) && m >= 1 && m <= 12 && d >= 1 && d <= 31) {
      const diffDays = clampRemainingDays(Math.round((dt - startOfUtcDay(nowMs)) / 86_400_000));
      return {
        remainingDaysText: text.slice(0, 40),
        remainingDaysCount: diffDays,
        isExpired: diffDays < 0,
        isToday: diffDays === 0,
        formattedCycle: text.slice(0, 40),
      };
    }
  }

  return {
    remainingDaysText: text.slice(0, 40),
    remainingDaysCount: clampedExplicit,
    isExpired: clampedExplicit !== null && clampedExplicit < 0,
    isToday: clampedExplicit === 0,
    formattedCycle: text.slice(0, 40),
  };
}

export interface SubscriberClassificationInput {
  billingStatus?: string | null;
  mikrotikStatus?: string | null;
  rawPanelStatus?: string | null;
  remainingDaysRaw?: string | null;
  remainingDaysCount?: number | null;
  billingCycle?: string | null;
  dueAmountBdt?: number | null;
  nowMs?: number;
}

export interface SubscriberClassificationResult {
  connectionStatus: AccountStatus;
  parsedRemainingDays: ParsedRemainingDays;
  reason: string;
}

/**
 * Classifies a subscriber's authoritative Account Status strictly separately from Monitoring Status.
 *
 * Priority rules:
 * 1. Explicit expired token or negative remaining days (or past expiry date) => EXPIRED
 *    (even if M.Status or B.Status says Active; never map expire -> SUSPENDED)
 * 2. Explicit suspended/inactive/disabled/locked/blocked/disconnected account status => SUSPENDED
 * 3. Explicit unpaid/due billing status or positive due amount => DUE
 * 4. Explicit active/enabled/on/running/paid/ok => ACTIVE
 * 5. Missing/blank/unrecognized => UNKNOWN
 */
export function classifySubscriberAccountStatus(
  input: SubscriberClassificationInput
): SubscriberClassificationResult {
  const nowMs = input.nowMs ?? Date.now();
  const rawRDays = (input.remainingDaysRaw ?? "").trim() || (input.billingCycle ?? "").trim();
  const parsedRemainingDays = parseRemainingDays(rawRDays, nowMs, input.remainingDaysCount);

  const rawStatus = (input.rawPanelStatus ?? "").trim().toLowerCase();
  const mStatus = (input.mikrotikStatus ?? "").trim().toLowerCase();
  const bStatus = (input.billingStatus ?? "").trim().toLowerCase();
  const due = Number.isFinite(input.dueAmountBdt ?? NaN) ? Number(input.dueAmountBdt) : 0;

  // 1. Expired takes precedence over Active/Due/Suspended badges
  if (
    parsedRemainingDays.isExpired ||
    EXPLICIT_EXPIRED_RE.test(mStatus) ||
    EXPLICIT_EXPIRED_RE.test(bStatus) ||
    EXPLICIT_EXPIRED_RE.test(rawStatus)
  ) {
    return {
      connectionStatus: "EXPIRED",
      parsedRemainingDays,
      reason: parsedRemainingDays.isExpired ? "R_DAYS_EXPIRED" : "STATUS_TOKEN_EXPIRED",
    };
  }

  // 2. Suspended / Inactive / Disabled / Locked / Blocked
  const suspendedRe = /(?:suspend|inactive|deactiv|disable|\boff\b|lock|block|disconnect|terminat|closed)/i;
  if (suspendedRe.test(mStatus) || suspendedRe.test(bStatus) || suspendedRe.test(rawStatus)) {
    return {
      connectionStatus: "SUSPENDED",
      parsedRemainingDays,
      reason: "STATUS_TOKEN_SUSPENDED",
    };
  }

  // 3. Due / Unpaid
  const dueRe = /\b(?:due|unpaid|overdue|pending|partial)\b/i;
  if (due > 0 || dueRe.test(mStatus) || dueRe.test(bStatus) || dueRe.test(rawStatus)) {
    return {
      connectionStatus: "DUE",
      parsedRemainingDays,
      reason: due > 0 ? "POSITIVE_DUE_AMOUNT" : "STATUS_TOKEN_DUE",
    };
  }

  // 4. Active / Enabled / On / Running / Paid
  const activeMRe = /\b(?:active|enable[d]?|running|\bon\b|paid|ok|valid|open|live)\b/i;
  const activeBRe = /\b(?:active|paid|ok|clear|cleared)\b/i;
  if (activeMRe.test(mStatus) || activeBRe.test(bStatus) || activeMRe.test(rawStatus)) {
    return {
      connectionStatus: "ACTIVE",
      parsedRemainingDays,
      reason: "STATUS_TOKEN_ACTIVE",
    };
  }

  // 5. Missing or unrecognized status must never silently coerce to ACTIVE or SUSPENDED
  return {
    connectionStatus: "UNKNOWN",
    parsedRemainingDays,
    reason: "STATUS_UNRECOGNIZED",
  };
}
