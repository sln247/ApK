import { createHash } from "crypto";
import { PanelSessionBudget, PanelSessionLease, PanelSessionPolicyConfig } from "./panelSessionPolicy";
import { assertSafePanelUrl } from "../crypto/vault";
import {
  AccountStatus,
  MonitoringStatus,
  ParsedRemainingDays,
  classifySubscriberAccountStatus,
  normalizeStoredAccountStatus,
  parseRemainingDays,
} from "./subscriberClassification";

export {
  AccountStatus,
  MonitoringStatus,
  ParsedRemainingDays,
  classifySubscriberAccountStatus,
  normalizeStoredAccountStatus,
  parseRemainingDays,
};

export interface PanelCredentials {
  panelUrl: string;
  username: string;
  password: string;
  apiKey?: string;
}

export interface SerializedPanelSession {
  baseUrl: string;
  cookies: Record<string, string>;
  cookieNames: string[];
  establishedAtMs: number;
  lastValidatedAtMs: number;
  expiresAtMs: number;
  sessionState: "ACTIVE" | "EXPIRED";
  postLandingPath?: string;
}

export interface PanelSubscriberRow {
  subscriberKey: string;
  subscriberId: string;
  clientCode?: string;
  panelCustomerId?: string;
  customerName: string;
  phoneNumber: string;
  packageName: string;
  monthlyFeeBdt: number;
  dueAmountBdt: number;
  billingCycle: string;
  remainingDaysText?: string;
  remainingDaysCount?: number | null;
  connectionStatus: AccountStatus;
  rawPanelStatus: string;
  zoneArea: string;
  subZoneBox: string;
  connectionType: string;
  ipAddress: string;
  macAddress: string;
  connectionDate: string;
  address: string;
}

export interface PanelMonitoringRow {
  subscriberKey: string;
  subscriberId: string;
  activeOnline: boolean;
  monitoringStatus?: string;
  liveIp: string;
  uptime: string;
  callerIdMac: string;
  rxRate: string;
  txRate: string;
  rxTotal: string;
  txTotal: string;
  nasInterface: string;
  pingDetails: string;
  /** ISP Panel XAPI supplementary monitoring metadata. */
  lastLinkUpOrDownTime?: string;
  lastLinkUpOrDownTimeMs?: number;
  lastLogOutTime?: string;
  lastLogOutTimeMs?: number;
  serverId?: string;
  service?: string;
  profile?: string;
  observedAtMs: number;
}

export type PanelAuthFailureCode =
  | "AUTH_SUCCESS"
  | "INVALID_CREDENTIALS"
  | "LOGIN_FORM_MISMATCH"
  | "CSRF_VALIDATION_FAILED"
  | "SESSION_COOKIE_FAILED"
  | "SESSION_EXPIRED"
  | "DASHBOARD_ACCESS_FAILED"
  | "CONNECTION_TIMEOUT"
  | "BACKEND_API_ERROR";

export interface PanelVerificationDiagnostics {
  loginPagePath: string;
  loginPageStatus: number;
  formAction: string;
  csrfTokenPresent: boolean;
  credentialsPreCheck: "SKIPPED" | "PASSED" | "FAILED";
  loginPostStatus: number;
  postLandingPath: string;
  cookieNamesReceived: string[];
  dashboardProbePath: string;
  dashboardProbeStatus: number;
}

export interface PanelVerificationResult {
  authenticated: boolean;
  code: "AUTH_SUCCESS";
  statusLabel: "Authentication Successful";
  normalizedBaseUrl: string;
  clientCount: number;
  onlineCount: number;
  offlineCount: number;
  unknownCount: number;
  totalMonitored: number;
  monitoringComplete: boolean;
  message: string;
  diagnostics?: PanelVerificationDiagnostics;
}

export interface ClientListParseDiagnostics {
  headerFound: boolean;
  rowsParsed: number;
  uniqueSubscribers: number;
  rejectedRows: number;
  duplicateRows: number;
  rejectedBlankId: number;
  rejectedShortId: number;
  expectedTotalEntries: number;
  matchedIdHeader: string;
  matchedNameHeader: string;
  matchedPhoneHeader: string;
}

export interface ClientListSnapshotDiagnostics {
  expectedPages: number;
  pagesFetched: number;
  expectedTotalEntries: number;
  rowsParsed: number;
  uniqueSubscribers: number;
  rejectedRows: number;
  duplicateRows: number;
  rejectedBlankId: number;
  rejectedShortId: number;
  headerFound: boolean;
  clientListComplete: boolean;
  completenessReason: string;
  usedAjaxFallback: boolean;
  sessionExpiredOnPage: boolean;
  truncatedAtPageLimit: boolean;
  lastPageError: string;
}

export interface UnmonitoredStatusBreakdown {
  ACTIVE: number;
  DUE: number;
  SUSPENDED: number;
  EXPIRED: number;
  UNKNOWN: number;
}

export interface MonitoringParseDiagnostics {
  recordsTotal: number;
  rowsParsed: number;
  uniqueMonitored: number;
  rejectedRows: number;
  rejectedBlankId: number;
  rejectedShortId: number;
  duplicateRows: number;
}

export interface MonitoringSnapshotDiagnostics extends MonitoringParseDiagnostics {
  matchedSubscribersCount: number;
  matchedByAliasCount: number;
  unmatchedMonitoringCount: number;
  unmonitoredSubscribersCount: number;
  unmonitoredByConnectionStatus: UnmonitoredStatusBreakdown;
  onlineCount: number;
  offlineCount: number;
  unknownCount: number;
  pingPopulatedCount: number;
  rxRatePopulatedCount: number;
  txRatePopulatedCount: number;
  rxTotalPopulatedCount: number;
  txTotalPopulatedCount: number;
  liveIpPopulatedCount: number;
  uptimePopulatedCount: number;
  callerIdMacPopulatedCount: number;
}

export interface PanelEndpointDiscovery {
  billingPathsDetected: string[];
  signalRDetected: boolean;
  signalRHubPaths: string[];
  signalRScriptRefs: string[];
  pingActionTemplates: string[];
  trafficActionTemplates: string[];
  liveTrafficHostReferenced: boolean;
}

export interface PanelSyncSnapshot {
  normalizedBaseUrl: string;
  fetchedAtMs: number;
  subscribers: PanelSubscriberRow[];
  monitoringByKey: Record<string, PanelMonitoringRow>;
  monitoringComplete: boolean;
  monitoringError?: string;
  monitoringPagesFetched: number;
  monitoringDiagnostics?: MonitoringSnapshotDiagnostics;
  endpointDiscovery?: PanelEndpointDiscovery;
  clientListComplete?: boolean;
  clientListError?: string;
  clientDiagnostics?: ClientListSnapshotDiagnostics;
  sessionSnapshot?: SerializedPanelSession;
}

export type MonitoringClassification = "ONLINE" | "OFFLINE" | "UNKNOWN";

export function normalizeMonitoringStatus(
  rawStatus: string | undefined | null
): string {
  return String(rawStatus ?? "")
    .trim()
    .toLowerCase()
    .replace(/\s+/g, " ");
}

export function classifyMonitoringStatus(
  rawStatus: string | undefined | null
): MonitoringClassification {
  const normalized = normalizeMonitoringStatus(rawStatus);
  if (normalized === "online" || normalized === "connected") {
    return "ONLINE";
  }
  if (normalized === "offline" || normalized === "disconnected") {
    return "OFFLINE";
  }
  return "UNKNOWN";
}

export class PanelDiagnosticError extends Error {
  constructor(
    public readonly code: Exclude<PanelAuthFailureCode, "AUTH_SUCCESS">,
    public readonly statusLabel: string,
    public readonly failedStep: string,
    message: string,
    public readonly diagnostics?: Partial<PanelVerificationDiagnostics>
  ) {
    super(message);
    this.name = "PanelDiagnosticError";
  }
}

const REQUEST_TIMEOUT_MS = 20_000;
const MAX_REDIRECTS = 6;
const BROWSER_USER_AGENT =
  "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";

export function normalizeSubscriberKey(raw: string): string {
  return raw
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9_]+/g, "_")
    .replace(/^_+|_+$/g, "")
    .slice(0, 40);
}

/**
 * Generates candidate secondary matching aliases for cross-table reconciliation
 * (e.g. "user01 (10.10.1.5)" or "user01 / 10.10.1.5" -> "user01", or clientCode),
 * without altering the primary Firestore subscriberKey convention.
 */
export function extractSubscriberMatchAliases(sub: {
  subscriberKey?: string;
  subscriberId?: string;
  clientCode?: string;
}): string[] {
  const aliases = new Set<string>();
  const primary = String(sub.subscriberKey || "").trim();
  const candidates = [String(sub.subscriberId || "").trim(), String(sub.clientCode || "").trim()];
  for (const raw of candidates) {
    if (!raw) continue;
    const norm = normalizeSubscriberKey(raw);
    if (norm.length >= 2 && norm !== primary) aliases.add(norm);
    const beforeParen = raw.split("(")[0].trim();
    const beforeSlash = beforeParen.split(/\s+\/\s+|\s*\|\s*|\r?\n/)[0].trim();
    for (const part of [beforeParen, beforeSlash]) {
      const n = normalizeSubscriberKey(part);
      if (n.length >= 2 && n !== primary) aliases.add(n);
      if (part.includes("@")) {
        const beforeAt = normalizeSubscriberKey(part.split("@")[0].trim());
        if (beforeAt.length >= 2 && beforeAt !== primary) aliases.add(beforeAt);
      }
    }
  }
  return Array.from(aliases);
}

export function reconcileSubscribersAndMonitoring(
  subscribers: PanelSubscriberRow[],
  monitoringByKey: Record<string, PanelMonitoringRow>,
  parseDiag?: Partial<MonitoringParseDiagnostics>
): {
  matchedBySubscriberKey: Record<string, PanelMonitoringRow>;
  unmatchedMonitoringRows: PanelMonitoringRow[];
  diagnostics: MonitoringSnapshotDiagnostics;
} {
  const matchedBySubscriberKey: Record<string, PanelMonitoringRow> = {};
  const usedMonitoringKeys = new Set<string>();
  let matchedByAliasCount = 0;

  // Build unambiguous 1-to-1 alias lookup for subscribers and monitoring rows.
  const subAliasCounts = new Map<string, number>();
  for (const sub of subscribers) {
    for (const alias of extractSubscriberMatchAliases(sub)) {
      subAliasCounts.set(alias, (subAliasCounts.get(alias) || 0) + 1);
    }
  }
  const monAliasToKey = new Map<string, string | null>();
  for (const [mKey, mRow] of Object.entries(monitoringByKey)) {
    const mAliases = [mKey, ...extractSubscriberMatchAliases(mRow)];
    for (const alias of mAliases) {
      if (!monAliasToKey.has(alias)) {
        monAliasToKey.set(alias, mKey);
      } else if (monAliasToKey.get(alias) !== mKey) {
        monAliasToKey.set(alias, null); // ambiguous collision -> disable alias match
      }
    }
  }

  // Pass 1: exact subscriberKey match
  for (const sub of subscribers) {
    const exact = monitoringByKey[sub.subscriberKey];
    if (exact) {
      matchedBySubscriberKey[sub.subscriberKey] = exact;
      usedMonitoringKeys.add(sub.subscriberKey);
    }
  }

  // Pass 2: unique unambiguous alias fallback
  for (const sub of subscribers) {
    if (matchedBySubscriberKey[sub.subscriberKey]) continue;
    for (const alias of extractSubscriberMatchAliases(sub)) {
      if ((subAliasCounts.get(alias) || 0) !== 1) continue;
      const monKey = monAliasToKey.get(alias);
      if (!monKey || usedMonitoringKeys.has(monKey)) continue;
      const monRow = monitoringByKey[monKey];
      if (!monRow) continue;
      matchedBySubscriberKey[sub.subscriberKey] = monRow;
      usedMonitoringKeys.add(monKey);
      matchedByAliasCount += 1;
      break;
    }
  }

  const unmatchedMonitoringRows: PanelMonitoringRow[] = [];
  for (const [mKey, mRow] of Object.entries(monitoringByKey)) {
    if (!usedMonitoringKeys.has(mKey)) {
      unmatchedMonitoringRows.push(mRow);
    }
  }

  const unmonitoredByConnectionStatus: UnmonitoredStatusBreakdown = {
    ACTIVE: 0,
    DUE: 0,
    SUSPENDED: 0,
    EXPIRED: 0,
    UNKNOWN: 0,
  };
  let unmonitoredSubscribersCount = 0;
  for (const sub of subscribers) {
    if (!matchedBySubscriberKey[sub.subscriberKey]) {
      unmonitoredSubscribersCount += 1;
      const bucket = normalizeStoredAccountStatus(sub.connectionStatus);
      unmonitoredByConnectionStatus[bucket] += 1;
    }
  }

  const monRows = Object.values(monitoringByKey);
  let onlineCount = 0;
  let offlineCount = 0;
  let unknownCount = 0;
  let pingPopulatedCount = 0;
  let rxRatePopulatedCount = 0;
  let txRatePopulatedCount = 0;
  let rxTotalPopulatedCount = 0;
  let txTotalPopulatedCount = 0;
  let liveIpPopulatedCount = 0;
  let uptimePopulatedCount = 0;
  let callerIdMacPopulatedCount = 0;
  for (const row of monRows) {
    const cls = classifyMonitoringStatus(row.monitoringStatus);
    if (cls === "ONLINE") onlineCount += 1;
    else if (cls === "OFFLINE") offlineCount += 1;
    else unknownCount += 1;
    if (row.pingDetails && row.pingDetails.trim()) pingPopulatedCount += 1;
    if (row.rxRate && row.rxRate.trim()) rxRatePopulatedCount += 1;
    if (row.txRate && row.txRate.trim()) txRatePopulatedCount += 1;
    if (row.rxTotal && row.rxTotal.trim()) rxTotalPopulatedCount += 1;
    if (row.txTotal && row.txTotal.trim()) txTotalPopulatedCount += 1;
    if (row.liveIp && row.liveIp.trim()) liveIpPopulatedCount += 1;
    if (row.uptime && row.uptime.trim()) uptimePopulatedCount += 1;
    if (row.callerIdMac && row.callerIdMac.trim()) callerIdMacPopulatedCount += 1;
  }

  return {
    matchedBySubscriberKey,
    unmatchedMonitoringRows,
    diagnostics: {
      recordsTotal: parseDiag?.recordsTotal ?? 0,
      rowsParsed: parseDiag?.rowsParsed ?? monRows.length,
      uniqueMonitored: monRows.length,
      rejectedRows: parseDiag?.rejectedRows ?? 0,
      rejectedBlankId: parseDiag?.rejectedBlankId ?? 0,
      rejectedShortId: parseDiag?.rejectedShortId ?? 0,
      duplicateRows: parseDiag?.duplicateRows ?? 0,
      matchedSubscribersCount: Object.keys(matchedBySubscriberKey).length,
      matchedByAliasCount,
      unmatchedMonitoringCount: unmatchedMonitoringRows.length,
      unmonitoredSubscribersCount,
      unmonitoredByConnectionStatus,
      onlineCount,
      offlineCount,
      unknownCount,
      pingPopulatedCount,
      rxRatePopulatedCount,
      txRatePopulatedCount,
      rxTotalPopulatedCount,
      txTotalPopulatedCount,
      liveIpPopulatedCount,
      uptimePopulatedCount,
      callerIdMacPopulatedCount,
    },
  };
}

function parsePanelDateMs(value: unknown): number | undefined {
  if (typeof value === "number" && Number.isFinite(value)) {
    // Panel epoch values are milliseconds; reject implausible dates.
    return value >= 0 && value <= 8.64e15 ? Math.trunc(value) : undefined;
  }
  if (typeof value !== "string" || !value.trim()) return undefined;
  const raw = value.trim();
  const aspNet = raw.match(/^\/Date\((-?\d+)(?:[+-]\d{4})?\)\/$/);
  const candidate = aspNet ? Number(aspNet[1]) : Date.parse(raw);
  return Number.isFinite(candidate) && candidate >= 0 && candidate <= 8.64e15
    ? Math.trunc(candidate)
    : undefined;
}

function stripTags(html: string): string {
  return html
    .replace(/<script[\s\S]*?<\/script>/gi, " ")
    .replace(/<style[\s\S]*?<\/style>/gi, " ")
    .replace(/<[^>]+>/g, " ")
    .replace(/&nbsp;/gi, " ")
    .replace(/&amp;/gi, "&")
    .replace(/&lt;/gi, "<")
    .replace(/&gt;/gi, ">")
    .replace(/\s+/g, " ")
    .trim();
}

function safePath(urlStr: string): string {
  try {
    const u = new URL(urlStr);
    return `${u.pathname}${u.search ? "?..." : ""}`;
  } catch {
    return "/";
  }
}

export function isLoginOrLogoffLocation(urlStr: string): boolean {
  const lower = urlStr.toLowerCase();
  return (
    lower.includes("/account/login") ||
    lower.includes("/account/logon") ||
    lower.includes("/account/logoff") ||
    lower.includes("/auth/login") ||
    lower.includes("/auth/signin") ||
    lower.includes("returnurl=")
  );
}

export function looksLikeLoginHtml(html: string): boolean {
  const lower = html.toLowerCase();
  const hasPasswordInput =
    /type\s*=\s*["']password["']/i.test(html) ||
    lower.includes('name="password"') ||
    lower.includes("name='password'");
  if (!hasPasswordInput) return false;
  return (
    lower.includes('name="username"') ||
    lower.includes('id="username"') ||
    lower.includes('name="usrname"') ||
    lower.includes("frmuserlogin") ||
    lower.includes("/account/loginchecker") ||
    lower.includes("/account/login") ||
    lower.includes("login to your account")
  );
}

function extractRequestVerificationToken(html: string): string {
  const inputs = html.match(/<input\b[^>]*>/gi) || [];
  for (const tag of inputs) {
    const nameMatch = tag.match(/\bname\s*=\s*["']([^"']+)["']/i);
    if (nameMatch?.[1]?.toLowerCase() === "__requestverificationtoken") {
      const valMatch = tag.match(/\bvalue\s*=\s*["']([^"']*)["']/i);
      if (valMatch?.[1]) return valMatch[1];
    }
  }
  return "";
}

function extractLoginErrorBanner(html: string): string {
  const patterns = [
    /<p[^>]*id=["']spnLoginErrorTxt["'][^>]*>([\s\S]*?)<\/p>/i,
    /<[^>]*id=["']spnCustomLoginMSG["'][^>]*>([\s\S]*?)<\/[^>]+>/i,
    /<[^>]*id=["']spnLoginErrorTxtMobile["'][^>]*>([\s\S]*?)<\/[^>]+>/i,
    /<div[^>]*class=["'][^"']*validation-summary-errors[^"']*["'][^>]*>([\s\S]*?)<\/div>/i,
    /<[^>]*class=["'][^"']*field-validation-error[^"']*["'][^>]*>([\s\S]*?)<\/[^>]+>/i,
  ];
  for (const re of patterns) {
    const m = html.match(re);
    if (m?.[1]) {
      const clean = stripTags(m[1]);
      if (clean && !/^please provide your/i.test(clean)) {
        return clean.slice(0, 240);
      }
    }
  }
  return "";
}

interface ParsedLoginForm {
  action: string;
  usernameField: string;
  passwordField: string;
  csrfField: string;
  csrfToken: string;
  hiddenFields: Array<[string, string]>;
  hasRememberMe: boolean;
}

export function parseLoginForm(html: string): ParsedLoginForm | null {
  const forms = html.match(/<form\b[\s\S]*?<\/form>/gi) || [];
  const candidateForms = forms.length > 0 ? forms : [html];

  // Prefer the form with explicit login action / frmUserLogin, then mobile form if needed
  let bestForm: string | null = null;
  let bestScore = -1;

  for (const formHtml of candidateForms) {
    const hasPassword = /<input\b[^>]*type\s*=\s*["']password["']/i.test(formHtml);
    if (!hasPassword) continue;
    let score = 1;
    const lower = formHtml.toLowerCase();
    if (lower.includes("loginchecker") || lower.includes("/account/login")) score += 4;
    if (lower.includes('id="frmuserlogin"')) score += 3;
    if (lower.includes('name="username"')) score += 2;
    if (lower.includes("__requestverificationtoken")) score += 1;
    if (score > bestScore) {
      bestScore = score;
      bestForm = formHtml;
    }
  }

  if (!bestForm) {
    return null;
  }

  const actionMatch = bestForm.match(/<form\b[^>]*\baction\s*=\s*["']([^"']+)["']/i);
  const action = actionMatch?.[1] || "";

  let usernameField = "";
  let passwordField = "";
  let csrfField = "";
  let csrfToken = "";
  let hasRememberMe = false;
  const hiddenFields: Array<[string, string]> = [];
  const seenHidden = new Set<string>();

  const inputs = bestForm.match(/<input\b[^>]*>/gi) || [];
  for (const tag of inputs) {
    const nameMatch = tag.match(/\bname\s*=\s*["']([^"']+)["']/i);
    if (!nameMatch) continue;
    const fieldName = nameMatch[1].trim();
    const typeMatch = tag.match(/\btype\s*=\s*["']([^"']+)["']/i);
    const fieldType = (typeMatch?.[1] || "text").toLowerCase();
    const valMatch = tag.match(/\bvalue\s*=\s*["']([^"']*)["']/i);
    const fieldVal = valMatch ? valMatch[1] : "";
    const lowerName = fieldName.toLowerCase();

    if (fieldType === "password") {
      if (!passwordField) passwordField = fieldName;
      continue;
    }
    if (lowerName === "__requestverificationtoken" || lowerName === "_token" || lowerName === "csrf_token") {
      csrfField = fieldName;
      if (fieldVal) csrfToken = fieldVal;
      continue;
    }
    if (lowerName === "rememberme") {
      hasRememberMe = true;
      continue;
    }
    if (
      !usernameField &&
      (fieldType === "text" || fieldType === "email") &&
      (lowerName.includes("user") || lowerName.includes("email") || lowerName === "login" || lowerName === "id")
    ) {
      usernameField = fieldName;
      continue;
    }
    if (fieldType === "hidden" && !seenHidden.has(fieldName)) {
      seenHidden.add(fieldName);
      hiddenFields.push([fieldName, fieldVal]);
    }
  }

  if (!usernameField || !passwordField) {
    return null;
  }

  // SoftifyBD panels render desktop #frmUserLogin without hidden token, and mobile #frmUserLoginMobile with it;
  // check full page for anti-forgery token if omitted from chosen form.
  if (!csrfToken) {
    const pageToken = extractRequestVerificationToken(html);
    if (pageToken) {
      csrfField = "__RequestVerificationToken";
      csrfToken = pageToken;
    }
  }

  return {
    action,
    usernameField,
    passwordField,
    csrfField,
    csrfToken,
    hiddenFields,
    hasRememberMe,
  };
}

function splitCombinedSetCookieHeader(rawHeader: string): string[] {
  // Split multiple cookies separated by comma, preserving commas inside Expires=Day, DD Mon YYYY ...
  const out: string[] = [];
  let start = 0;
  for (let i = 0; i < rawHeader.length; i += 1) {
    if (rawHeader[i] === ",") {
      const next = rawHeader.slice(i + 1).trimStart();
      if (/^[!#$%&'*+\-.^_`|~0-9A-Za-z]+=/.test(next)) {
        out.push(rawHeader.slice(start, i).trim());
        start = i + 1;
      }
    }
  }
  const tail = rawHeader.slice(start).trim();
  if (tail) out.push(tail);
  return out;
}

export class SimpleCookieJar {
  private readonly cookies = new Map<string, string>();

  absorbFromResponse(res: Response): void {
    const headersAny = res.headers as unknown as {
      getSetCookie?: () => string[];
    };
    const setCookies: string[] =
      typeof headersAny.getSetCookie === "function"
        ? headersAny.getSetCookie()
        : res.headers.get("set-cookie")
        ? splitCombinedSetCookieHeader(res.headers.get("set-cookie") as string)
        : [];

    for (const raw of setCookies) {
      const parts = raw.split(";").map((p) => p.trim());
      const firstPair = parts[0] || "";
      const eqIdx = firstPair.indexOf("=");
      if (eqIdx <= 0) continue;
      const name = firstPair.slice(0, eqIdx).trim();
      const val = firstPair.slice(eqIdx + 1).trim();
      if (!name) continue;

      const attrs = parts.slice(1).map((a) => a.toLowerCase());
      const expired =
        val === "" ||
        attrs.some(
          (a) =>
            a === "max-age=0" ||
            a.startsWith("max-age=-") ||
            (a.startsWith("expires=") && Date.parse(a.slice(8)) <= Date.now())
        );

      if (expired) {
        this.cookies.delete(name);
      } else {
        this.cookies.set(name, val);
      }
    }
  }

  toHeader(): string {
    return Array.from(this.cookies.entries())
      .map(([k, v]) => `${k}=${v}`)
      .join("; ");
  }

  getCookieNames(): string[] {
    return Array.from(this.cookies.keys());
  }

  hasNonCsrfSessionCookie(): boolean {
    return Array.from(this.cookies.keys()).some((k) => {
      const lower = k.toLowerCase();
      return (
        lower !== "__requestverificationtoken" &&
        lower !== "csrf" &&
        lower !== "xsrf-token"
      );
    });
  }

  exportCookies(): Record<string, string> {
    const out: Record<string, string> = {};
    for (const [k, v] of this.cookies.entries()) {
      if (k && v) out[k] = v;
    }
    return out;
  }

  importCookies(cookies: Record<string, string> | undefined | null): void {
    if (!cookies || typeof cookies !== "object") return;
    for (const [rawKey, rawVal] of Object.entries(cookies)) {
      const key = String(rawKey || "").trim();
      const val = String(rawVal || "").trim();
      if (key && val) {
        this.cookies.set(key, val);
      }
    }
  }

  static fromCookies(cookies: Record<string, string> | undefined | null): SimpleCookieJar {
    const jar = new SimpleCookieJar();
    jar.importCookies(cookies);
    return jar;
  }
}

function isTimeoutError(err: unknown): boolean {
  if (!(err instanceof Error)) return false;
  const msg = err.message.toLowerCase();
  return (
    err.name === "AbortError" ||
    err.name === "TimeoutError" ||
    msg.includes("aborted") ||
    msg.includes("timed out") ||
    msg.includes("timeout") ||
    msg.includes("etimedout")
  );
}

async function fetchWithCookies(
  url: string,
  jar: SimpleCookieJar,
  stepName: string,
  init: RequestInit = {}
): Promise<{ finalUrl: string; status: number; body: string; redirectHops: string[] }> {
  let currentUrl = url;
  const initialOrigin = new URL(url).origin;
  let crossedOrigin = false;
  let currentMethod = (init.method || "GET").toUpperCase();
  let currentBody = init.body;
  const baseHeaders: Record<string, string> = {
    "User-Agent": BROWSER_USER_AGENT,
    Accept: "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8",
    ...((init.headers as Record<string, string>) || {}),
  };
  const redirectHops: string[] = [];

  for (let hop = 0; hop <= MAX_REDIRECTS; hop += 1) {
    assertSafePanelUrl(currentUrl);
    const reqHeaders: Record<string, string> = { ...baseHeaders };
    if (!crossedOrigin) {
      const cookieHeader = jar.toHeader();
      if (cookieHeader) {
        reqHeaders.Cookie = cookieHeader;
      }
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
    let res: Response;
    try {
      res = await fetch(currentUrl, {
        method: currentMethod,
        headers: reqHeaders,
        body: currentMethod === "POST" || currentMethod === "PUT" ? currentBody : undefined,
        redirect: "manual",
        signal: controller.signal,
      });
    } catch (err) {
      clearTimeout(timer);
      if (err instanceof PanelDiagnosticError) throw err;
      if (isTimeoutError(err)) {
        throw new PanelDiagnosticError(
          "CONNECTION_TIMEOUT",
          "Connection Timeout",
          stepName,
          `ISP Panel timed out after ${REQUEST_TIMEOUT_MS / 1000}s while requesting ${safePath(currentUrl)}.`
        );
      }
      throw new PanelDiagnosticError(
        "BACKEND_API_ERROR",
        "Backend/API Error",
        stepName,
        `Network error reaching ISP Panel (${safePath(currentUrl)}): ${
          err instanceof Error ? err.message : "Unknown network error"
        }`
      );
    } finally {
      clearTimeout(timer);
    }

    if (!crossedOrigin) {
      jar.absorbFromResponse(res);
    }

    if (res.status >= 300 && res.status < 400) {
      const location = res.headers.get("location");
      if (!location) {
        const body = await res.text();
        return { finalUrl: currentUrl, status: res.status, body, redirectHops };
      }
      const nextUrlObj = new URL(location, currentUrl);
      const nextUrl = nextUrlObj.toString();
      if (nextUrlObj.origin !== initialOrigin) {
        crossedOrigin = true;
        for (const key of Object.keys(baseHeaders)) {
          const lower = key.toLowerCase();
          if (
            lower === "cookie" ||
            lower === "origin" ||
            lower === "referer" ||
            lower === "requestverificationtoken" ||
            lower === "authorization"
          ) {
            delete baseHeaders[key];
          }
        }
      }
      redirectHops.push(safePath(nextUrl));
      currentUrl = nextUrl;
      if (res.status !== 307 && res.status !== 308) {
        currentMethod = "GET";
        currentBody = undefined;
        delete baseHeaders["Content-Type"];
      }
      continue;
    }

    const body = await res.text();
    return { finalUrl: currentUrl, status: res.status, body, redirectHops };
  }

  throw new PanelDiagnosticError(
    "SESSION_COOKIE_FAILED",
    "Session/Cookie Failed",
    stepName,
    `ISP Panel exceeded ${MAX_REDIRECTS} redirects (redirect loop across: ${redirectHops.join(" -> ")}).`
  );
}

interface ParsedHtmlTableRow {
  cells: string[];
  cellHtmls: string[];
  rawHtml: string;
}

function parseTableRowsWithHtml(html: string): ParsedHtmlTableRow[] {
  const rows: ParsedHtmlTableRow[] = [];
  const trMatches = html.matchAll(/<tr\b[^>]*>([\s\S]*?)<\/tr>/gi);
  for (const tr of trMatches) {
    const rowHtml = tr[1];
    const cells: string[] = [];
    const cellHtmls: string[] = [];
    const tdMatches = rowHtml.matchAll(/<(?:td|th)\b[^>]*>([\s\S]*?)<\/(?:td|th)>/gi);
    for (const cell of tdMatches) {
      cellHtmls.push(cell[1]);
      cells.push(stripTags(cell[1]));
    }
    if (cells.length >= 3) {
      rows.push({ cells, cellHtmls, rawHtml: rowHtml });
    }
  }
  return rows;
}

function extractStatusFromHtmlCell(cellHtml: string, plainText: string): string {
  const lowerHtml = cellHtml.toLowerCase();
  if (lowerHtml.includes("switchery")) {
    if (/left\s*:\s*0(?:px)?\b/i.test(cellHtml)) return "Suspended";
    if (/left\s*:\s*(?:1[0-9]|2[0-9]|[3-9]\d)px/i.test(cellHtml) || lowerHtml.includes("rgb(100, 189, 99)")) {
      return "Active";
    }
  }
  if (lowerHtml.includes("toggle") && lowerHtml.includes("toggle-group")) {
    if (/\boff\b|btn-danger|btn-default/i.test(cellHtml)) return "Inactive";
    if (/\bbtn-success\b|\bchecked\b/i.test(cellHtml)) return "Active";
  }
  if (/\bcheckbox\b/i.test(lowerHtml) && /\bchecked\b/i.test(lowerHtml) && !plainText.trim()) {
    return "Active";
  }
  return plainText.trim();
}

export function parseTableRows(html: string): string[][] {
  return parseTableRowsWithHtml(html).map((row) => row.cells);
}

export function parseMoneyBdt(raw: string): number {
  const cleaned = raw.replace(/[^0-9.]/g, "");
  const num = Number.parseFloat(cleaned);
  return Number.isFinite(num) && num >= 0 ? Math.round(num) : 0;
}

function normalizeTableHeader(value: string): string {
  return value.toLowerCase().replace(/[^a-z0-9]/g, "");
}

function findHeaderIndex(headers: string[], aliases: string[]): number {
  for (const alias of aliases) {
    const index = headers.findIndex((header) => header === alias);
    if (index >= 0) return index;
  }
  return -1;
}

function selectPanelTableHtml(html: string, expectedTableId: string | string[]): string {
  const expectedIds = new Set(Array.isArray(expectedTableId) ? expectedTableId : [expectedTableId]);
  const tables = Array.from(html.matchAll(/<table\b([^>]*)>[\s\S]*?<\/table>/gi));
  if (tables.length === 0) return html;

  for (const table of tables) {
    const idMatch = table[1].match(/\bid\s*=\s*(["'])(.*?)\1/i);
    if (idMatch?.[2] && expectedIds.has(idMatch[2])) return table[0];
  }

  // Full panel pages contain multiple identified tables. If none of the expected
  // source tables exists, fail closed instead of parsing navigation/filter tables.
  const hasIdentifiedTable = tables.some((table) => /\bid\s*=\s*(["']).+?\1/i.test(table[1]));
  return hasIdentifiedTable ? "" : html;
}

const CLIENT_TABLE_IDS = [
  "tblMACResellerClients",
  "tblClients",
  "clientListTable",
  "macResellerClientList",
  "clientTable",
];

const MONITORING_TABLE_IDS = [
  "adminOnlineClientMonitoringList",
  "tblMACResellerMonitoring",
  "macResellerMonitoringList",
  "onlineClientMonitoringList",
  "monitoringTable",
  "example",
];

const CLIENT_ID_HEADER_ALIASES = [
  "useridip",
  "usernameip",
  "useridandip",
  "pppoeidip",
  "pppoeid",
  "pppoeusername",
  "pppoeuser",
  "username",
  "userid",
  "idip",
  "loginid",
  "clientid",
];
const CLIENT_NAME_HEADER_ALIASES = [
  "customername",
  "clientname",
  "fullname",
  "subscribername",
  "name",
  "customer",
  "client",
];
const CLIENT_PHONE_HEADER_ALIASES = [
  "phone",
  "mobile",
  "mobilenumber",
  "mobileno",
  "phonenumber",
  "contact",
  "contactnumber",
  "contactno",
  "cell",
  "cellno",
  "tel",
  "telephone",
];

const CLIENT_RDAYS_HEADER_ALIASES = [
  "rdays",
  "rday",
  "remainingdays",
  "remainingday",
  "remdays",
  "remday",
  "validitydays",
  "validity",
  "expirydate",
  "expiredate",
  "expiry",
  "validtill",
];

const MONITORING_ID_HEADER_ALIASES = [
  "userid",
  "useridip",
  "usernameip",
  "useridandip",
  "pppoeid",
  "pppoeusername",
  "username",
  "user",
  "idip",
  "clientcode",
  "clientname",
  "name",
];
const MONITORING_STATUS_HEADER_ALIASES = [
  "monitoringstatus",
  "connectionstatus",
  "onlinestatus",
  "connstatus",
  "livestatus",
  "status",
  "state",
];

export function extractTableHeaderLabels(
  html: string,
  expectedTableId: string | string[]
): string[] {
  const selected = selectPanelTableHtml(html, expectedTableId);
  if (!selected) return [];
  const theadMatch = selected.match(/<thead\b[^>]*>([\s\S]*?)<\/thead>/i);
  const headerSource = theadMatch?.[1] || "";
  if (headerSource) {
    const thRows = parseTableRowsWithHtml(headerSource);
    for (const row of thRows) {
      if (row.cells.length >= 2) {
        return row.cells.map(normalizeTableHeader);
      }
    }
    const labels = Array.from(headerSource.matchAll(/<(?:th|td)\b[^>]*>([\s\S]*?)<\/(?:th|td)>/gi))
      .map((m) => normalizeTableHeader(stripTags(m[1])));
    if (labels.length >= 2) return labels;
  }
  const rows = parseTableRowsWithHtml(selected);
  const maxScan = Math.min(5, rows.length);
  for (let i = 0; i < maxScan; i += 1) {
    const normalized = rows[i].cells.map(normalizeTableHeader);
    if (
      findHeaderIndex(normalized, CLIENT_ID_HEADER_ALIASES) >= 0 ||
      findHeaderIndex(normalized, MONITORING_ID_HEADER_ALIASES) >= 0
    ) {
      return normalized;
    }
  }
  return [];
}

function extractJsonColumnHeaders(obj: Record<string, unknown>, fallbackHeaders: string[]): string[] {
  const rawCols = Array.isArray(obj.aoColumns)
    ? obj.aoColumns
    : Array.isArray(obj.columns)
    ? obj.columns
    : null;
  if (rawCols && rawCols.length > 0) {
    const labels = rawCols.map((col) => {
      if (typeof col === "string") return normalizeTableHeader(col);
      if (col && typeof col === "object" && !Array.isArray(col)) {
        const c = col as Record<string, unknown>;
        const label = String(c.sTitle ?? c.title ?? c.header ?? c.label ?? c.mData ?? c.data ?? c.name ?? "");
        return normalizeTableHeader(label);
      }
      return "";
    });
    if (labels.some(Boolean)) return labels;
  }
  return fallbackHeaders.map(normalizeTableHeader);
}

function mergeSubscriberRow(
  existing: PanelSubscriberRow,
  incoming: PanelSubscriberRow
): PanelSubscriberRow {
  const pickNonEmpty = (a: string, b: string) => (a && a.trim() ? a : b);
  const pickBetterName = (a: string, b: string, id: string) => {
    const aIsFallback = !a.trim() || a.trim() === id;
    const bIsFallback = !b.trim() || b.trim() === id;
    if (aIsFallback && !bIsFallback) return b;
    return a || b;
  };
  const mergedRemainingText = pickNonEmpty(
    existing.remainingDaysText || "",
    incoming.remainingDaysText || ""
  );
  const mergedRemainingCount =
    typeof existing.remainingDaysCount === "number"
      ? existing.remainingDaysCount
      : incoming.remainingDaysCount ?? null;
  return {
    ...existing,
    clientCode: pickNonEmpty(existing.clientCode || "", incoming.clientCode || ""),
    ...(existing.panelCustomerId || incoming.panelCustomerId
      ? { panelCustomerId: existing.panelCustomerId || incoming.panelCustomerId }
      : {}),
    customerName: pickBetterName(existing.customerName, incoming.customerName, existing.subscriberId),
    phoneNumber: pickNonEmpty(existing.phoneNumber, incoming.phoneNumber),
    packageName: pickNonEmpty(existing.packageName, incoming.packageName),
    monthlyFeeBdt: existing.monthlyFeeBdt > 0 ? existing.monthlyFeeBdt : incoming.monthlyFeeBdt,
    dueAmountBdt: existing.dueAmountBdt > 0 ? existing.dueAmountBdt : incoming.dueAmountBdt,
    billingCycle: pickNonEmpty(existing.billingCycle, incoming.billingCycle),
    remainingDaysText: mergedRemainingText,
    remainingDaysCount: mergedRemainingCount,
    connectionStatus:
      existing.connectionStatus !== "UNKNOWN" ? existing.connectionStatus : incoming.connectionStatus,
    rawPanelStatus: pickNonEmpty(existing.rawPanelStatus, incoming.rawPanelStatus),
    zoneArea: pickNonEmpty(existing.zoneArea, incoming.zoneArea),
    subZoneBox: pickNonEmpty(existing.subZoneBox, incoming.subZoneBox),
    connectionType: pickNonEmpty(existing.connectionType, incoming.connectionType),
    ipAddress: pickNonEmpty(existing.ipAddress, incoming.ipAddress),
    macAddress: pickNonEmpty(existing.macAddress, incoming.macAddress),
    connectionDate: pickNonEmpty(existing.connectionDate, incoming.connectionDate),
    address: pickNonEmpty(existing.address, incoming.address),
  };
}

export function extractExpectedTotalEntries(html: string): number {
  const plain = stripTags(html).replace(/\s+/g, " ");
  const showingMatch = plain.match(
    /\bshowing\s+[\d,]+\s+(?:to|-)\s+[\d,]+\s+of\s+([\d,]+)\s+(?:entries|records|results|clients|rows)\b/i
  );
  if (showingMatch?.[1]) {
    const parsed = Number.parseInt(showingMatch[1].replace(/,/g, ""), 10);
    if (Number.isFinite(parsed) && parsed >= 0) return parsed;
  }
  const filteredMatch = plain.match(/\bfiltered\s+from\s+([\d,]+)\s+total\s+entries\b/i);
  if (filteredMatch?.[1]) {
    const parsed = Number.parseInt(filteredMatch[1].replace(/,/g, ""), 10);
    if (Number.isFinite(parsed) && parsed >= 0) return parsed;
  }
  return 0;
}

export function extractSubscribersFromHtmlWithDiagnostics(html: string): {
  subscribers: PanelSubscriberRow[];
  diagnostics: ClientListParseDiagnostics;
} {
  const expectedTotalEntries = extractExpectedTotalEntries(html);
  const emptyDiag: ClientListParseDiagnostics = {
    headerFound: false,
    rowsParsed: 0,
    uniqueSubscribers: 0,
    rejectedRows: 0,
    duplicateRows: 0,
    rejectedBlankId: 0,
    rejectedShortId: 0,
    expectedTotalEntries,
    matchedIdHeader: "",
    matchedNameHeader: "",
    matchedPhoneHeader: "",
  };

  const selectedTableHtml = selectPanelTableHtml(html, CLIENT_TABLE_IDS);
  if (!selectedTableHtml) {
    return { subscribers: [], diagnostics: emptyDiag };
  }
  const tableRows = parseTableRowsWithHtml(selectedTableHtml);
  if (tableRows.length < 2) {
    return { subscribers: [], diagnostics: emptyDiag };
  }

  // Scan up to the first 5 rows so a group/banner row before headers does not silently break parsing.
  // Still fail closed if no row exposes both a semantic ID column and a semantic Name column.
  let headerRowIndex = -1;
  let header: string[] = [];
  let idIdx = -1;
  let nameIdx = -1;
  const maxHeaderScan = Math.min(5, tableRows.length - 1);
  for (let i = 0; i < maxHeaderScan; i += 1) {
    const candidateHeader = tableRows[i].cells.map(normalizeTableHeader);
    const candidateIdIdx = findHeaderIndex(candidateHeader, CLIENT_ID_HEADER_ALIASES);
    const candidateNameIdx = findHeaderIndex(candidateHeader, CLIENT_NAME_HEADER_ALIASES);
    if (candidateIdIdx >= 0 && candidateNameIdx >= 0) {
      headerRowIndex = i;
      header = candidateHeader;
      idIdx = candidateIdIdx;
      nameIdx = candidateNameIdx;
      break;
    }
  }
  if (headerRowIndex < 0 || idIdx < 0 || nameIdx < 0) {
    return { subscribers: [], diagnostics: emptyDiag };
  }

  const clientCodeIdx = findHeaderIndex(header, ["ccode", "clientcode"]);
  const phoneIdx = findHeaderIndex(header, CLIENT_PHONE_HEADER_ALIASES);
  const pkgIdx = findHeaderIndex(header, ["package", "packagename", "packagespeed", "plan"]);
  const billIdx = findHeaderIndex(header, ["monthlybill", "mbill", "bill", "fee"]);
  const connectionTypeIdx = findHeaderIndex(header, ["connectiontype", "conntype"]);
  const subZoneIdx = findHeaderIndex(header, ["subzone", "subarea"]);
  const boxIdx = findHeaderIndex(header, ["box", "boxname"]);
  const macAddressIdx = findHeaderIndex(header, ["macaddress", "macadrs", "mac"]);
  const dueIdx = findHeaderIndex(header, ["due", "dueamount", "balance", "outstanding"]);
  const rDaysIdx = findHeaderIndex(header, CLIENT_RDAYS_HEADER_ALIASES);
  const bStatusIdx = findHeaderIndex(header, ["clientstatus", "bstatus", "billingstatus"]);
  const mStatusIdx = findHeaderIndex(header, ["mstatus", "mikrotikstatus"]);
  const statusIdx = findHeaderIndex(header, ["clientstatus", "bstatus", "mstatus", "status", "state"]);
  const zoneIdx = findHeaderIndex(header, ["zone", "area"]);
  const connectionDateIdx = findHeaderIndex(header, [
    "connectiondate",
    "joindate",
    "registrationdate",
    "installdate",
    "createddate",
  ]);
  const addressIdx = findHeaderIndex(header, [
    "streetaddress",
    "fulladdress",
    "customeraddress",
    "installationaddress",
    "address",
  ]);

  const byKey = new Map<string, PanelSubscriberRow>();
  let rowsParsed = 0;
  let rejectedRows = 0;
  let duplicateRows = 0;
  let rejectedBlankId = 0;
  let rejectedShortId = 0;

  for (let rowIndex = headerRowIndex + 1; rowIndex < tableRows.length; rowIndex += 1) {
    const parsedRow = tableRows[rowIndex];
    const row = parsedRow.cells;
    rowsParsed += 1;

    const rawId = (row[idIdx] || "").trim();
    if (!rawId) {
      rejectedRows += 1;
      rejectedBlankId += 1;
      continue;
    }
    const key = normalizeSubscriberKey(rawId);
    if (!key || key.length < 2) {
      rejectedRows += 1;
      rejectedShortId += 1;
      continue;
    }

    const readCellStatus = (idx: number): string =>
      idx >= 0 ? extractStatusFromHtmlCell(parsedRow.cellHtmls[idx] || "", row[idx] || "") : "";

    const rawBStatus = readCellStatus(bStatusIdx);
    const rawMStatus = readCellStatus(mStatusIdx);
    const rawFallbackStatus = readCellStatus(statusIdx);
    const rawStatus = rawBStatus || rawMStatus || rawFallbackStatus;
    const rawRDays = rDaysIdx >= 0 ? (row[rDaysIdx] || "").trim() : "";
    const dueBdt = dueIdx >= 0 ? parseMoneyBdt(row[dueIdx] || "0") : 0;
    const classified = classifySubscriberAccountStatus({
      billingStatus: rawBStatus,
      mikrotikStatus: rawMStatus,
      rawPanelStatus: rawStatus,
      dueAmountBdt: dueBdt,
      remainingDaysRaw: rawRDays,
    });
    const remDaysText = classified.parsedRemainingDays.remainingDaysText;
    const remDaysCount = classified.parsedRemainingDays.remainingDaysCount;

    // Use the exact raw HTML paired with this parsed row so skipped <3-cell <tr> rows never shift IDs.
    const detailsHref = parsedRow.rawHtml.match(
      /href\s*=\s*["']([^"']*\/MACResellerClient\/Details\/(\d+)[^"']*)["']/i
    );
    const record: PanelSubscriberRow = {
      subscriberKey: key,
      subscriberId: rawId.slice(0, 40),
      clientCode: clientCodeIdx >= 0 ? (row[clientCodeIdx] || "").trim().slice(0, 40) : "",
      ...(detailsHref?.[2] ? { panelCustomerId: detailsHref[2] } : {}),
      customerName: (row[nameIdx] || rawId).slice(0, 80) || rawId,
      phoneNumber: phoneIdx >= 0 ? (row[phoneIdx] || "").replace(/[^0-9+]/g, "").slice(0, 20) : "",
      packageName: pkgIdx >= 0 ? (row[pkgIdx] || "").slice(0, 60) : "",
      monthlyFeeBdt: billIdx >= 0 ? parseMoneyBdt(row[billIdx] || "0") : 0,
      dueAmountBdt: dueBdt,
      billingCycle: remDaysText,
      remainingDaysText: remDaysText,
      remainingDaysCount: remDaysCount,
      connectionStatus: classified.connectionStatus,
      rawPanelStatus: rawStatus.slice(0, 40),
      zoneArea: zoneIdx >= 0 ? (row[zoneIdx] || "").slice(0, 60) : "",
      subZoneBox: [
        subZoneIdx >= 0 ? (row[subZoneIdx] || "").trim() : "",
        boxIdx >= 0 ? (row[boxIdx] || "").trim() : "",
      ]
        .filter(Boolean)
        .join(" / ")
        .slice(0, 60),
      connectionType: connectionTypeIdx >= 0 ? (row[connectionTypeIdx] || "").slice(0, 30) : "",
      ipAddress: "",
      macAddress: macAddressIdx >= 0 ? (row[macAddressIdx] || "").slice(0, 32) : "",
      connectionDate: connectionDateIdx >= 0 ? (row[connectionDateIdx] || "").trim().slice(0, 48) : "",
      address: addressIdx >= 0 ? (row[addressIdx] || "").trim().slice(0, 180) : "",
    };

    const existing = byKey.get(key);
    if (existing) {
      duplicateRows += 1;
      byKey.set(key, mergeSubscriberRow(existing, record));
    } else {
      byKey.set(key, record);
    }
  }

  return {
    subscribers: Array.from(byKey.values()),
    diagnostics: {
      headerFound: true,
      rowsParsed,
      uniqueSubscribers: byKey.size,
      rejectedRows,
      duplicateRows,
      rejectedBlankId,
      rejectedShortId,
      expectedTotalEntries,
      matchedIdHeader: header[idIdx] || "",
      matchedNameHeader: header[nameIdx] || "",
      matchedPhoneHeader: phoneIdx >= 0 ? header[phoneIdx] || "" : "",
    },
  };
}

export function extractSubscribersFromHtml(html: string): PanelSubscriberRow[] {
  return extractSubscribersFromHtmlWithDiagnostics(html).subscribers;
}

export function extractSubscribersFromJsonWithDiagnostics(
  rawJson: string,
  fallbackHeaders: string[] = []
): {
  subscribers: PanelSubscriberRow[];
  diagnostics: ClientListParseDiagnostics;
} {
  const emptyDiag: ClientListParseDiagnostics = {
    headerFound: false,
    rowsParsed: 0,
    uniqueSubscribers: 0,
    rejectedRows: 0,
    duplicateRows: 0,
    rejectedBlankId: 0,
    rejectedShortId: 0,
    expectedTotalEntries: 0,
    matchedIdHeader: "",
    matchedNameHeader: "",
    matchedPhoneHeader: "",
  };
  let parsed: unknown;
  try {
    parsed = JSON.parse(rawJson);
  } catch {
    return { subscribers: [], diagnostics: emptyDiag };
  }
  let rows: unknown[] | null = null;
  let expectedTotalEntries = 0;
  let rootObj: Record<string, unknown> | null = null;
  if (Array.isArray(parsed)) {
    rows = parsed;
    expectedTotalEntries = parsed.length;
  } else if (parsed && typeof parsed === "object") {
    const obj = parsed as Record<string, unknown>;
    rootObj = obj;
    const candidate = obj.data ?? obj.aaData ?? obj.rows ?? obj.clients ?? obj.subscribers;
    if (Array.isArray(candidate)) {
      rows = candidate;
    }
    const totalCandidates = [
      obj.recordsTotal,
      obj.iTotalRecords,
      obj.iTotalDisplayRecords,
      obj.recordsFiltered,
      obj.total,
      obj.totalCount,
    ];
    let resolvedTotal = 0;
    for (const candidate of totalCandidates) {
      const num = Number(candidate);
      if (Number.isFinite(num) && num > 0) {
        resolvedTotal = Math.trunc(num);
        break;
      }
    }
    expectedTotalEntries = resolvedTotal;
  }
  if (!rows) {
    return { subscribers: [], diagnostics: { ...emptyDiag, expectedTotalEntries } };
  }

  const pickStr = (obj: Record<string, unknown>, keys: string[]): string => {
    for (const k of keys) {
      const val = obj[k];
      if (typeof val === "string" && val.trim()) return stripTags(val).trim();
      if (typeof val === "number" && Number.isFinite(val)) return String(val);
    }
    return "";
  };

  const hasArrayRows = rows.some((item) => Array.isArray(item));
  const hasObjectRows = rows.some((item) => item && typeof item === "object" && !Array.isArray(item));
  const colHeaders = hasArrayRows
    ? extractJsonColumnHeaders(rootObj || {}, fallbackHeaders)
    : [];
  const arrIdIdx = hasArrayRows ? findHeaderIndex(colHeaders, CLIENT_ID_HEADER_ALIASES) : -1;
  const arrNameIdx = hasArrayRows ? findHeaderIndex(colHeaders, CLIENT_NAME_HEADER_ALIASES) : -1;
  const arrPhoneIdx = hasArrayRows ? findHeaderIndex(colHeaders, CLIENT_PHONE_HEADER_ALIASES) : -1;
  const arrCodeIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["ccode", "clientcode"]) : -1;
  const arrPkgIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["package", "packagename", "packagespeed", "plan"]) : -1;
  const arrBillIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["monthlybill", "mbill", "bill", "fee"]) : -1;
  const arrDueIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["due", "dueamount", "balance", "outstanding"]) : -1;
  const arrRDaysIdx = hasArrayRows ? findHeaderIndex(colHeaders, CLIENT_RDAYS_HEADER_ALIASES) : -1;
  const arrBStatusIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["clientstatus", "bstatus", "billingstatus"]) : -1;
  const arrMStatusIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["mstatus", "mikrotikstatus"]) : -1;
  const arrStatusIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["clientstatus", "bstatus", "mstatus", "status", "state"]) : -1;
  const arrZoneIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["zone", "area"]) : -1;
  const arrSubZoneIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["subzone", "subarea"]) : -1;
  const arrBoxIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["box", "boxname"]) : -1;
  const arrConnTypeIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["connectiontype", "conntype"]) : -1;
  const arrMacIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["macaddress", "macadrs", "mac"]) : -1;
  const arrConnDateIdx = hasArrayRows
    ? findHeaderIndex(colHeaders, ["connectiondate", "joindate", "registrationdate", "installdate", "createddate"])
    : -1;
  const arrAddressIdx = hasArrayRows
    ? findHeaderIndex(colHeaders, ["streetaddress", "fulladdress", "customeraddress", "installationaddress", "address"])
    : -1;

  // Fail closed on array-of-arrays when semantic column positions cannot be verified.
  if (hasArrayRows && !hasObjectRows && (arrIdIdx < 0 || arrNameIdx < 0)) {
    return {
      subscribers: [],
      diagnostics: {
        ...emptyDiag,
        rowsParsed: rows.length,
        expectedTotalEntries,
      },
    };
  }

  const byKey = new Map<string, PanelSubscriberRow>();
  let rowsParsed = 0;
  let rejectedRows = 0;
  let duplicateRows = 0;
  let rejectedBlankId = 0;
  let rejectedShortId = 0;
  let matchedObjectSchema = false;

  const cellText = (arr: unknown[], idx: number): string =>
    idx >= 0 && idx < arr.length && arr[idx] !== null && arr[idx] !== undefined
      ? stripTags(String(arr[idx])).trim()
      : "";

  for (const item of rows) {
    if (Array.isArray(item)) {
      if (arrIdIdx < 0 || arrNameIdx < 0) continue;
      rowsParsed += 1;
      const rawId = cellText(item, arrIdIdx);
      if (!rawId) {
        rejectedRows += 1;
        rejectedBlankId += 1;
        continue;
      }
      const key = normalizeSubscriberKey(rawId);
      if (!key || key.length < 2) {
        rejectedRows += 1;
        rejectedShortId += 1;
        continue;
      }
      const readArrStatus = (idx: number): string =>
        idx >= 0 && idx < item.length && item[idx] !== null && item[idx] !== undefined
          ? extractStatusFromHtmlCell(String(item[idx]), cellText(item, idx))
          : "";
      const rawBStatus = readArrStatus(arrBStatusIdx);
      const rawMStatus = readArrStatus(arrMStatusIdx);
      const rawFallbackStatus = readArrStatus(arrStatusIdx);
      const rawStatus = rawBStatus || rawMStatus || rawFallbackStatus;
      const rawRDays = cellText(item, arrRDaysIdx);
      const dueBdt = arrDueIdx >= 0 ? parseMoneyBdt(cellText(item, arrDueIdx) || "0") : 0;
      const classified = classifySubscriberAccountStatus({
        billingStatus: rawBStatus,
        mikrotikStatus: rawMStatus,
        rawPanelStatus: rawStatus,
        dueAmountBdt: dueBdt,
        remainingDaysRaw: rawRDays,
      });
      const remDaysText = classified.parsedRemainingDays.remainingDaysText;
      const remDaysCount = classified.parsedRemainingDays.remainingDaysCount;
      const rawRowJoined = item.map((v) => String(v ?? "")).join(" ");
      const detailsHref = rawRowJoined.match(/\/MACResellerClient\/Details\/(\d+)/i);
      const record: PanelSubscriberRow = {
        subscriberKey: key,
        subscriberId: rawId.slice(0, 40),
        clientCode: cellText(item, arrCodeIdx).slice(0, 40),
        ...(detailsHref?.[1] ? { panelCustomerId: detailsHref[1] } : {}),
        customerName: cellText(item, arrNameIdx).slice(0, 80) || rawId,
        phoneNumber: cellText(item, arrPhoneIdx).replace(/[^0-9+]/g, "").slice(0, 20),
        packageName: cellText(item, arrPkgIdx).slice(0, 60),
        monthlyFeeBdt: arrBillIdx >= 0 ? parseMoneyBdt(cellText(item, arrBillIdx) || "0") : 0,
        dueAmountBdt: dueBdt,
        billingCycle: remDaysText,
        remainingDaysText: remDaysText,
        remainingDaysCount: remDaysCount,
        connectionStatus: classified.connectionStatus,
        rawPanelStatus: rawStatus.slice(0, 40),
        zoneArea: cellText(item, arrZoneIdx).slice(0, 60),
        subZoneBox: [cellText(item, arrSubZoneIdx), cellText(item, arrBoxIdx)]
          .filter(Boolean)
          .join(" / ")
          .slice(0, 60),
        connectionType: cellText(item, arrConnTypeIdx).slice(0, 30),
        ipAddress: "",
        macAddress: cellText(item, arrMacIdx).slice(0, 32),
        connectionDate: cellText(item, arrConnDateIdx).slice(0, 48),
        address: cellText(item, arrAddressIdx).slice(0, 180),
      };
      const existing = byKey.get(key);
      if (existing) {
        duplicateRows += 1;
        byKey.set(key, mergeSubscriberRow(existing, record));
      } else {
        byKey.set(key, record);
      }
      continue;
    }

    if (!item || typeof item !== "object") continue;
    const obj = item as Record<string, unknown>;
    rowsParsed += 1;

    const rawId = pickStr(obj, [
      "subscriberId",
      "subscriber_id",
      "pppoeUsername",
      "pppoe_username",
      "pppoe_user",
      "username_ip",
      "userid_ip",
      "username",
      "userName",
      "user_name",
      "UserName",
      "UserId",
      "userId",
      "user_id",
      "UserIdIp",
      "idIp",
      "ID_IP",
      "ClientID",
      "clientId",
      "client_id",
    ]);
    if (rawId) matchedObjectSchema = true;
    if (!rawId) {
      rejectedRows += 1;
      rejectedBlankId += 1;
      continue;
    }
    const key = normalizeSubscriberKey(rawId);
    if (!key || key.length < 2) {
      rejectedRows += 1;
      rejectedShortId += 1;
      continue;
    }

    const rawBStatus = pickStr(obj, ["bStatus", "BStatus", "B_Status", "billingStatus", "BillingStatus", "clientStatus", "ClientStatus"]);
    const rawMStatus = pickStr(obj, ["mStatus", "MStatus", "M_Status", "mikrotikStatus", "MikrotikStatus"]);
    const rawFallbackStatus = pickStr(obj, ["rawPanelStatus", "status", "Status", "connectionStatus", "ConnectionStatus", "state", "State"]);
    const rawStatus = rawBStatus || rawMStatus || rawFallbackStatus;
    const rawRDays = pickStr(obj, [
      "remainingDaysText",
      "remainingDays",
      "RemainingDays",
      "rDays",
      "RDays",
      "R_Days",
      "r_days",
      "remDays",
      "RemDays",
      "validity",
      "Validity",
      "expiryDate",
      "ExpireDate",
      "billingCycle",
    ]);
    const rawRDaysCountCandidate =
      obj.remainingDaysCount ?? obj.rDaysCount ?? obj.RemainingDaysCount;
    const rawRDaysCount =
      typeof rawRDaysCountCandidate === "number" && Number.isFinite(rawRDaysCountCandidate)
        ? Math.trunc(rawRDaysCountCandidate)
        : null;
    const dueBdt = parseMoneyBdt(
      pickStr(obj, ["dueAmountBdt", "dueAmount", "DueAmount", "due", "Due", "balanceDue", "BalanceDue", "balance", "Balance"]) || "0"
    );
    const classified = classifySubscriberAccountStatus({
      billingStatus: rawBStatus,
      mikrotikStatus: rawMStatus,
      rawPanelStatus: rawStatus,
      dueAmountBdt: dueBdt,
      remainingDaysRaw: rawRDays,
      remainingDaysCount: rawRDaysCount,
    });
    const remDaysText = classified.parsedRemainingDays.remainingDaysText;
    const remDaysCount = classified.parsedRemainingDays.remainingDaysCount;
    const billingCycleText =
      pickStr(obj, ["billingCycle", "expiryDate", "ExpireDate"]) || remDaysText;

    const record: PanelSubscriberRow = {
      subscriberKey: key,
      subscriberId: rawId.slice(0, 40),
      clientCode: pickStr(obj, ["clientCode", "ClientCode", "cCode", "CCode"]).slice(0, 40),
      customerName: pickStr(obj, ["customerName", "customer_name", "CustomerName", "clientName", "client_name", "ClientName", "fullName", "full_name", "FullName", "name", "Name", "client"]).slice(0, 80) || rawId,
      phoneNumber: pickStr(obj, ["phoneNumber", "phone_number", "PhoneNumber", "mobileNumber", "mobile_number", "MobileNumber", "mobileNo", "mobile_no", "MobileNo", "mobile", "Mobile", "phone", "Phone", "contact", "contact_no", "contactNo", "ContactNumber"]).replace(/[^0-9+]/g, "").slice(0, 20),
      packageName: pickStr(obj, ["packageName", "package_name", "PackageName", "package", "Package", "profile", "Profile", "plan"]).slice(0, 60),
      monthlyFeeBdt: parseMoneyBdt(
        pickStr(obj, ["monthlyFeeBdt", "monthlyFee", "monthly_fee", "monthly_bill", "MonthlyBill", "PayabaleBill", "PayableBill", "payableBill", "payable_bill", "bill", "Bill", "fee"]) || "0"
      ),
      dueAmountBdt: dueBdt,
      billingCycle: billingCycleText.slice(0, 40),
      remainingDaysText: remDaysText,
      remainingDaysCount: remDaysCount,
      connectionStatus: classified.connectionStatus,
      rawPanelStatus: rawStatus.slice(0, 40),
      zoneArea: pickStr(obj, ["zoneArea", "zone", "Zone", "ZoneName"]).slice(0, 60),
      subZoneBox: pickStr(obj, ["subZoneBox", "subZone", "SubZone", "box", "Box"]).slice(0, 60),
      connectionType: pickStr(obj, ["connectionType", "ConnectionType", "connType"]).slice(0, 30),
      ipAddress: pickStr(obj, ["ipAddress", "IpAddress", "ip"]).slice(0, 64),
      macAddress: pickStr(obj, ["macAddress", "MacAddress", "mac"]).slice(0, 32),
      connectionDate: pickStr(obj, ["connectionDate", "ConnectionDate", "joinDate", "createdDate"]).slice(0, 48),
      address: pickStr(obj, ["address", "Address", "customerAddress", "CustomerAddress"]).slice(0, 180),
    };

    const existing = byKey.get(key);
    if (existing) {
      duplicateRows += 1;
      byKey.set(key, mergeSubscriberRow(existing, record));
    } else {
      byKey.set(key, record);
    }
  }

  const headerFound =
    (hasArrayRows && arrIdIdx >= 0 && arrNameIdx >= 0) ||
    matchedObjectSchema ||
    rows.length === 0;

  return {
    subscribers: Array.from(byKey.values()),
    diagnostics: {
      headerFound,
      rowsParsed,
      uniqueSubscribers: byKey.size,
      rejectedRows,
      duplicateRows,
      rejectedBlankId,
      rejectedShortId,
      expectedTotalEntries,
      matchedIdHeader: hasArrayRows && arrIdIdx >= 0 ? colHeaders[arrIdIdx] || "array" : matchedObjectSchema ? "json" : "",
      matchedNameHeader: hasArrayRows && arrNameIdx >= 0 ? colHeaders[arrNameIdx] || "array" : matchedObjectSchema ? "json" : "",
      matchedPhoneHeader: hasArrayRows && arrPhoneIdx >= 0 ? colHeaders[arrPhoneIdx] || "array" : matchedObjectSchema ? "json" : "",
    },
  };
}

export function extractMonitoringFromHtmlWithDiagnostics(
  html: string,
  observedAtMs: number = Date.now()
): {
  entries: Record<string, PanelMonitoringRow>;
  diagnostics: MonitoringParseDiagnostics;
} {
  const expectedTotal = extractExpectedTotalEntries(html);
  const emptyDiag: MonitoringParseDiagnostics = {
    recordsTotal: expectedTotal,
    rowsParsed: 0,
    uniqueMonitored: 0,
    rejectedRows: 0,
    rejectedBlankId: 0,
    rejectedShortId: 0,
    duplicateRows: 0,
  };
  const tableRows = parseTableRows(selectPanelTableHtml(html, MONITORING_TABLE_IDS));
  if (tableRows.length < 2) return { entries: {}, diagnostics: emptyDiag };

  // Scan up to the first 5 rows so a group/banner row before headers does not break parsing.
  // Fail closed if no semantic ID column is found.
  let headerRowIndex = -1;
  let header: string[] = [];
  let idIdx = -1;
  const maxHeaderScan = Math.min(5, tableRows.length - 1);
  for (let i = 0; i < maxHeaderScan; i += 1) {
    const candidateHeader = tableRows[i].map(normalizeTableHeader);
    const candidateIdIdx = findHeaderIndex(candidateHeader, MONITORING_ID_HEADER_ALIASES);
    if (candidateIdIdx >= 0) {
      headerRowIndex = i;
      header = candidateHeader;
      idIdx = candidateIdIdx;
      break;
    }
  }
  if (headerRowIndex < 0 || idIdx < 0) return { entries: {}, diagnostics: emptyDiag };

  const ipIdx = findHeaderIndex(header, ["ipaddress", "ip", "address", "liveip"]);
  const macIdx = findHeaderIndex(header, ["callerid", "mac", "macaddress"]);
  const uptimeIdx = findHeaderIndex(header, ["uptime", "duration"]);
  const rxIdx = findHeaderIndex(header, ["rxrate", "rxspeed", "download", "downloadrate", "downloadspeed"]);
  const txIdx = findHeaderIndex(header, ["txrate", "txspeed", "upload", "uploadrate", "uploadspeed"]);
  const rxTotalIdx = findHeaderIndex(header, ["rxtotal", "totalrx", "rxbytes", "downtotal", "downloadtotal"]);
  const txTotalIdx = findHeaderIndex(header, ["txtotal", "totaltx", "txbytes", "uptotal", "uploadtotal"]);
  const pingIdx = findHeaderIndex(header, ["ping", "pingdetails", "latency", "rtt"]);
  const statusIdx = findHeaderIndex(header, MONITORING_STATUS_HEADER_ALIASES);
  const serverIdx = findHeaderIndex(header, ["servername", "server", "nas"]);

  const out: Record<string, PanelMonitoringRow> = {};
  let rowsParsed = 0;
  let rejectedRows = 0;
  let rejectedBlankId = 0;
  let rejectedShortId = 0;
  let duplicateRows = 0;

  for (const row of tableRows.slice(headerRowIndex + 1)) {
    rowsParsed += 1;
    const rawId = (row[idIdx] || "").trim();
    if (!rawId) {
      rejectedRows += 1;
      rejectedBlankId += 1;
      continue;
    }
    const key = normalizeSubscriberKey(rawId);
    if (!key || key.length < 2) {
      rejectedRows += 1;
      rejectedShortId += 1;
      continue;
    }

    const statusRaw = statusIdx >= 0 && row[statusIdx] ? row[statusIdx].trim() : "";
    const classification = classifyMonitoringStatus(statusRaw);
    if (out[key]) duplicateRows += 1;

    out[key] = {
      subscriberKey: key,
      subscriberId: rawId.slice(0, 40),
      activeOnline: classification === "ONLINE",
      monitoringStatus: statusRaw,
      liveIp: ipIdx >= 0 ? (row[ipIdx] || "").slice(0, 64) : "",
      uptime: uptimeIdx >= 0 ? (row[uptimeIdx] || "").slice(0, 40) : "",
      callerIdMac: macIdx >= 0 ? (row[macIdx] || "").slice(0, 40) : "",
      rxRate: rxIdx >= 0 ? (row[rxIdx] || "").slice(0, 32) : "",
      txRate: txIdx >= 0 ? (row[txIdx] || "").slice(0, 32) : "",
      rxTotal: rxTotalIdx >= 0 ? (row[rxTotalIdx] || "").slice(0, 32) : "",
      txTotal: txTotalIdx >= 0 ? (row[txTotalIdx] || "").slice(0, 32) : "",
      nasInterface: serverIdx >= 0 ? (row[serverIdx] || "").slice(0, 60) : "",
      pingDetails: pingIdx >= 0 ? (row[pingIdx] || "").slice(0, 120) : "",
      observedAtMs,
    };
  }
  return {
    entries: out,
    diagnostics: {
      recordsTotal: expectedTotal,
      rowsParsed,
      uniqueMonitored: Object.keys(out).length,
      rejectedRows,
      rejectedBlankId,
      rejectedShortId,
      duplicateRows,
    },
  };
}

export function extractMonitoringFromHtml(
  html: string,
  observedAtMs: number = Date.now()
): Record<string, PanelMonitoringRow> {
  return extractMonitoringFromHtmlWithDiagnostics(html, observedAtMs).entries;
}

export function extractMonitoringFromJsonWithDiagnostics(
  rawJson: string,
  observedAtMs: number = Date.now(),
  fallbackHeaders: string[] = []
): {
  entries: Record<string, PanelMonitoringRow>;
  diagnostics: MonitoringParseDiagnostics;
} {
  const emptyDiag: MonitoringParseDiagnostics = {
    recordsTotal: 0,
    rowsParsed: 0,
    uniqueMonitored: 0,
    rejectedRows: 0,
    rejectedBlankId: 0,
    rejectedShortId: 0,
    duplicateRows: 0,
  };
  let parsed: unknown;
  try {
    parsed = JSON.parse(rawJson);
  } catch {
    return { entries: {}, diagnostics: emptyDiag };
  }
  let rows: unknown[] | null = null;
  let rootObj: Record<string, unknown> | null = null;
  let recordsTotal = 0;
  if (Array.isArray(parsed)) {
    rows = parsed;
    recordsTotal = parsed.length;
  } else if (parsed && typeof parsed === "object") {
    rootObj = parsed as Record<string, unknown>;
    const candidate =
      rootObj.data ?? rootObj.aaData ?? rootObj.rows ?? rootObj.monitoring ?? rootObj.active;
    if (Array.isArray(candidate)) {
      rows = candidate;
    }
    const totalCandidates = [
      rootObj.recordsTotal,
      rootObj.iTotalRecords,
      rootObj.iTotalDisplayRecords,
      rootObj.recordsFiltered,
      rootObj.total,
      rootObj.totalCount,
    ];
    for (const cand of totalCandidates) {
      const n = Number(cand);
      if (Number.isFinite(n) && n > 0) {
        recordsTotal = Math.trunc(n);
        break;
      }
    }
  }
  if (!rows || rows.length === 0) {
    return { entries: {}, diagnostics: { ...emptyDiag, recordsTotal } };
  }

  const pickStr = (obj: Record<string, unknown>, keys: string[]): string => {
    for (const k of keys) {
      const val = obj[k];
      if (typeof val === "string" && val.trim()) return stripTags(val).trim();
      if (typeof val === "number" && Number.isFinite(val)) return String(val);
    }
    return "";
  };

  const hasArrayRows = rows.some((r) => Array.isArray(r));
  const colHeaders = hasArrayRows ? extractJsonColumnHeaders(rootObj || {}, fallbackHeaders) : [];
  const arrIdIdx = hasArrayRows ? findHeaderIndex(colHeaders, MONITORING_ID_HEADER_ALIASES) : -1;
  const arrStatusIdx = hasArrayRows ? findHeaderIndex(colHeaders, MONITORING_STATUS_HEADER_ALIASES) : -1;
  const arrIpIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["ipaddress", "ip", "address", "liveip"]) : -1;
  const arrMacIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["callerid", "mac", "macaddress"]) : -1;
  const arrUptimeIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["uptime", "duration"]) : -1;
  const arrRxIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["rxrate", "rxspeed", "download", "downloadrate", "downloadspeed"]) : -1;
  const arrTxIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["txrate", "txspeed", "upload", "uploadrate", "uploadspeed"]) : -1;
  const arrRxTotalIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["rxtotal", "totalrx", "rxbytes", "downtotal", "downloadtotal"]) : -1;
  const arrTxTotalIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["txtotal", "totaltx", "txbytes", "uptotal", "uploadtotal"]) : -1;
  const arrPingIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["ping", "pingdetails", "latency", "rtt"]) : -1;
  const arrServerIdx = hasArrayRows ? findHeaderIndex(colHeaders, ["servername", "server", "nas"]) : -1;

  const cellText = (arr: unknown[], idx: number): string =>
    idx >= 0 && idx < arr.length && arr[idx] !== null && arr[idx] !== undefined
      ? stripTags(String(arr[idx])).trim()
      : "";

  const out: Record<string, PanelMonitoringRow> = {};
  let rowsParsed = 0;
  let rejectedRows = 0;
  let rejectedBlankId = 0;
  let rejectedShortId = 0;
  let duplicateRows = 0;

  for (const item of rows) {
    if (Array.isArray(item)) {
      if (arrIdIdx < 0) continue;
      rowsParsed += 1;
      const rawId = cellText(item, arrIdIdx);
      if (!rawId) {
        rejectedRows += 1;
        rejectedBlankId += 1;
        continue;
      }
      const key = normalizeSubscriberKey(rawId);
      if (!key || key.length < 2) {
        rejectedRows += 1;
        rejectedShortId += 1;
        continue;
      }
      const statusRaw = cellText(item, arrStatusIdx);
      const classification = classifyMonitoringStatus(statusRaw);
      if (out[key]) duplicateRows += 1;
      out[key] = {
        subscriberKey: key,
        subscriberId: rawId.slice(0, 40),
        activeOnline: classification === "ONLINE",
        monitoringStatus: statusRaw,
        liveIp: cellText(item, arrIpIdx).slice(0, 64),
        uptime: cellText(item, arrUptimeIdx).slice(0, 40),
        callerIdMac: cellText(item, arrMacIdx).slice(0, 40),
        rxRate: cellText(item, arrRxIdx).slice(0, 32),
        txRate: cellText(item, arrTxIdx).slice(0, 32),
        rxTotal: cellText(item, arrRxTotalIdx).slice(0, 32),
        txTotal: cellText(item, arrTxTotalIdx).slice(0, 32),
        nasInterface: cellText(item, arrServerIdx).slice(0, 60),
        pingDetails: cellText(item, arrPingIdx).slice(0, 120),
        observedAtMs,
      };
      continue;
    }

    if (!item || typeof item !== "object") continue;
    rowsParsed += 1;
    const obj = item as Record<string, unknown>;
    const rawId = pickStr(obj, [
      "subscriberId",
      "subscriber_id",
      "userId",
      "user_id",
      "UserId",
      "userName",
      "user_name",
      "UserName",
      "username",
      "username_ip",
      "pppoeUsername",
      "pppoe_username",
      "idIp",
      "ID_IP",
      "clientCode",
      "ClientCode",
      "clientName",
      "ClientName",
      "name",
    ]);
    if (!rawId) {
      rejectedRows += 1;
      rejectedBlankId += 1;
      continue;
    }
    const key = normalizeSubscriberKey(rawId);
    if (!key || key.length < 2) {
      rejectedRows += 1;
      rejectedShortId += 1;
      continue;
    }
    // The live ISP Panel XAPI exposes ConnectivityStatus as a boolean and
    // IsActive as an HTML badge. Prefer the explicit boolean when present;
    // otherwise fall back to the textual/HTML status fields.
    const connectivityStatus =
      typeof obj.ConnectivityStatus === "boolean"
        ? (obj.ConnectivityStatus ? "Connected" : "Disconnected")
        : "";
    const statusRaw =
      connectivityStatus ||
      pickStr(obj, [
        "monitoringStatus",
        "monitoring_status",
        "MonitoringStatus",
        "connectionStatus",
        "connection_status",
        "ConnectionStatus",
        "onlineStatus",
        "online_status",
        "OnlineStatus",
        "connStatus",
        "conn_status",
        "liveStatus",
        "live_status",
        "IsActive",
        "isActive",
        "status",
        "Status",
        "state",
      ]);
    const classification = classifyMonitoringStatus(statusRaw);
    const avgPingVal = pickStr(obj, ["avgRtt", "AvgRtt", "avg_rtt"]);
    const lossVal = pickStr(obj, ["packetLoss", "PacketLoss", "loss"]);
    const rawPing = pickStr(obj, ["pingDetails", "PingDetails", "pingResult", "PingResult", "ping", "Ping", "latency", "Latency"]);
    const resolvedPing =
      rawPing ||
      (avgPingVal
        ? `${avgPingVal.includes("ms") ? avgPingVal : `${avgPingVal} ms`}${lossVal ? ` • ${lossVal}` : ""}`
        : "");
    if (out[key]) duplicateRows += 1;
    out[key] = {
      subscriberKey: key,
      subscriberId: rawId.slice(0, 40),
      activeOnline: classification === "ONLINE",
      monitoringStatus: statusRaw,
      liveIp: pickStr(obj, ["liveIp", "live_ip", "ipAddress", "ip_address", "IpAddress", "ip"]).slice(0, 64),
      uptime: pickStr(obj, ["uptime", "Uptime", "duration"]).slice(0, 40),
      callerIdMac: pickStr(obj, ["callerIdMac", "callerId", "CallerId", "CalledId", "calledId", "mac", "macAddress"]).slice(0, 40),
      rxRate: pickStr(obj, ["rxRate", "RxRate", "rxSpeed", "RxSpeed", "rx_rate", "download", "downloadRate", "downloadSpeed", "DownloadSpeed"]).slice(0, 32),
      txRate: pickStr(obj, ["txRate", "TxRate", "txSpeed", "TxSpeed", "tx_rate", "upload", "uploadRate", "uploadSpeed", "UploadSpeed"]).slice(0, 32),
      rxTotal: pickStr(obj, ["rxTotal", "RxTotal", "totalRx", "TotalRx", "rxBytes", "RxBytes", "rx_total", "downTotal", "downloadTotal"]).slice(0, 32),
      txTotal: pickStr(obj, ["txTotal", "TxTotal", "totalTx", "TotalTx", "txBytes", "TxBytes", "tx_total", "upTotal", "uploadTotal"]).slice(0, 32),
      nasInterface: pickStr(obj, ["nasInterface", "serverName", "ServerName", "server", "nas"]).slice(0, 60),
      pingDetails: resolvedPing.slice(0, 120),
      lastLinkUpOrDownTime: pickStr(obj, ["LastLinkUpOrDownTime", "lastLinkUpOrDownTime"]).slice(0, 80) || undefined,
      lastLinkUpOrDownTimeMs: parsePanelDateMs(
        obj.LastLinkUpOrDownTimeDate ??
          obj.lastLinkUpOrDownTimeDate ??
          obj.LastLinkUpOrDownTime ??
          obj.lastLinkUpOrDownTime
      ),
      lastLogOutTime: pickStr(obj, ["LastLogOutTime", "lastLogOutTime"]).slice(0, 80) || undefined,
      lastLogOutTimeMs: parsePanelDateMs(obj.LastLogOutTimeDate ?? obj.lastLogOutTimeDate ?? obj.LastLogOutTime ?? obj.lastLogOutTime),
      serverId: pickStr(obj, ["ServerId", "serverId"]).slice(0, 40) || undefined,
      service: pickStr(obj, ["Service", "service"]).slice(0, 60) || undefined,
      profile: pickStr(obj, ["Profile", "profile"]).slice(0, 60) || undefined,
      observedAtMs,
    };
  }
  return {
    entries: out,
    diagnostics: {
      recordsTotal,
      rowsParsed,
      uniqueMonitored: Object.keys(out).length,
      rejectedRows,
      rejectedBlankId,
      rejectedShortId,
      duplicateRows,
    },
  };
}

export function extractMonitoringFromJson(
  rawJson: string,
  observedAtMs: number = Date.now(),
  fallbackHeaders: string[] = []
): Record<string, PanelMonitoringRow> {
  return extractMonitoringFromJsonWithDiagnostics(rawJson, observedAtMs, fallbackHeaders).entries;
}

interface CachedPanelSession {
  baseUrl: string;
  jar: SimpleCookieJar;
  diagnostics: Partial<PanelVerificationDiagnostics>;
  postLandingHtml?: string;
  lease: PanelSessionLease;
}

// Conservative defaults: the panel's real expiry is not measured, so an expired
// session is also detected from the response and surfaced cleanly.
const DEFAULT_SESSION_POLICY: PanelSessionPolicyConfig = {
  maxAgeMs: 30 * 60_000,
  idleTimeoutMs: 10 * 60_000,
  maxRequests: 10, // snapshot reuses per login
};

export interface FetchSnapshotOptions {
  persistedSession?: SerializedPanelSession | null;
  allowAutoReLogin?: boolean;
}

export class IspPanelClient {
  private readonly sessions = new Map<string, CachedPanelSession>();
  private readonly sessionBudget: PanelSessionBudget;
  private readonly sessionMaxAgeMs: number;

  constructor(sessionPolicy: PanelSessionPolicyConfig = DEFAULT_SESSION_POLICY) {
    this.sessionBudget = new PanelSessionBudget(sessionPolicy);
    this.sessionMaxAgeMs = sessionPolicy.maxAgeMs;
  }

  private buildSessionKey(creds: PanelCredentials): string {
    return createHash("sha256")
      .update(JSON.stringify([creds.panelUrl, creds.username, creds.password, creds.apiKey || ""]))
      .digest("hex");
  }

  private buildSerializedSession(
    baseUrl: string,
    jar: SimpleCookieJar,
    diagnostics: Partial<PanelVerificationDiagnostics>,
    establishedAtMs: number,
    validatedAtMs: number
  ): SerializedPanelSession {
    return {
      baseUrl,
      cookies: jar.exportCookies(),
      cookieNames: jar.getCookieNames(),
      establishedAtMs,
      lastValidatedAtMs: validatedAtMs,
      expiresAtMs: establishedAtMs + this.sessionMaxAgeMs,
      sessionState: "ACTIVE",
      postLandingPath: diagnostics.postLandingPath || "/",
    };
  }

  private async authenticateJar(creds: PanelCredentials): Promise<{
    baseUrl: string;
    jar: SimpleCookieJar;
    diagnostics: Partial<PanelVerificationDiagnostics>;
    postLandingHtml: string;
  }> {
    const parsed = assertSafePanelUrl(creds.panelUrl);
    const baseUrl = `${parsed.protocol}//${parsed.host}`;
    const jar = new SimpleCookieJar();

    const preferredLoginPath =
      parsed.pathname && parsed.pathname !== "/" && parsed.pathname.toLowerCase().includes("login")
        ? parsed.pathname
        : "/Account/Login";
    let loginUrl = `${baseUrl}${preferredLoginPath}`;

    let loginPage = await fetchWithCookies(loginUrl, jar, "LOGIN_PAGE_FETCH");
    if (loginPage.status === 404 && preferredLoginPath !== "/") {
      loginUrl = `${baseUrl}/`;
      loginPage = await fetchWithCookies(loginUrl, jar, "LOGIN_PAGE_FETCH");
    }

    const diagnostics: Partial<PanelVerificationDiagnostics> = {
      loginPagePath: safePath(loginPage.finalUrl),
      loginPageStatus: loginPage.status,
      cookieNamesReceived: jar.getCookieNames(),
    };

    if (loginPage.status >= 400) {
      throw new PanelDiagnosticError(
        "BACKEND_API_ERROR",
        "Backend/API Error",
        "LOGIN_PAGE_FETCH",
        `ISP Panel login page (${safePath(loginPage.finalUrl)}) returned HTTP ${loginPage.status}.`,
        diagnostics
      );
    }

    const parsedForm = parseLoginForm(loginPage.body);
    if (!parsedForm) {
      throw new PanelDiagnosticError(
        "LOGIN_FORM_MISMATCH",
        "Login Form Mismatch",
        "LOGIN_FORM_PARSE",
        `Could not locate expected login form on ${safePath(loginPage.finalUrl)}.`,
        diagnostics
      );
    }

    diagnostics.formAction = parsedForm.action || safePath(loginPage.finalUrl);
    diagnostics.csrfTokenPresent = Boolean(parsedForm.csrfToken);

    // Detect CSRF requirement when cookie sets __RequestVerificationToken yet HTML lacks matching hidden input
    const hasCsrfCookie = jar
      .getCookieNames()
      .some((n) => n.toLowerCase() === "__requestverificationtoken");
    if (hasCsrfCookie && !parsedForm.csrfToken) {
      throw new PanelDiagnosticError(
        "CSRF_VALIDATION_FAILED",
        "CSRF Validation Failed",
        "CSRF_TOKEN_EXTRACTION",
        "ISP Panel issued anti-forgery cookie without matching __RequestVerificationToken form field.",
        diagnostics
      );
    }

    // SoftifyBD / ispdigital panels perform a live pre-check at /Account/UserCredentialsCheck before LoginChecker submit
    let preCheckStatus: "SKIPPED" | "PASSED" | "FAILED" = "SKIPPED";
    if (loginPage.body.includes("UserCredentialsCheck")) {
      const checkRes = await fetchWithCookies(
        `${baseUrl}/Account/UserCredentialsCheck`,
        jar,
        "CREDENTIALS_CHECK",
        {
          method: "POST",
          headers: {
            "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
            "X-Requested-With": "XMLHttpRequest",
            Referer: loginPage.finalUrl,
            Origin: baseUrl,
          },
          body: new URLSearchParams({
            usrName: creds.username.trim(),
            usrPassword: creds.password,
          }).toString(),
        }
      );

      if (checkRes.status >= 200 && checkRes.status < 300) {
        try {
          const chkJson = JSON.parse(checkRes.body) as { CHKStatus?: boolean; MSG?: string };
          if (typeof chkJson.CHKStatus === "boolean") {
            if (!chkJson.CHKStatus) {
              preCheckStatus = "FAILED";
              diagnostics.credentialsPreCheck = "FAILED";
              const cleanMsg = String(chkJson.MSG || "Invalid username or password.").trim();
              throw new PanelDiagnosticError(
                "INVALID_CREDENTIALS",
                "Invalid Credentials",
                "CREDENTIALS_CHECK",
                cleanMsg,
                diagnostics
              );
            }
            preCheckStatus = "PASSED";
          }
        } catch (err) {
          if (err instanceof PanelDiagnosticError) throw err;
          // Non-JSON response -> fall through cleanly to standard form submission
        }
      }
    }
    diagnostics.credentialsPreCheck = preCheckStatus;

    const postUrl = parsedForm.action
      ? new URL(parsedForm.action, loginPage.finalUrl).toString()
      : loginUrl;

    const form = new URLSearchParams();
    if (parsedForm.csrfToken && parsedForm.csrfField) {
      form.set(parsedForm.csrfField, parsedForm.csrfToken);
    }
    for (const [k, v] of parsedForm.hiddenFields) {
      form.set(k, v);
    }
    // Use the exact field names parsed from the form (never duplicate case variants of Username)
    form.set(parsedForm.usernameField, creds.username.trim());
    form.set(parsedForm.passwordField, creds.password);
    if (parsedForm.hasRememberMe) {
      form.set("RememberMe", "true");
    }
    if (creds.apiKey) {
      form.set("ApiKey", creds.apiKey.trim());
    }

    const headers: Record<string, string> = {
      "Content-Type": "application/x-www-form-urlencoded",
      Referer: loginPage.finalUrl,
      Origin: baseUrl,
    };
    if (creds.apiKey) {
      headers["Authorization"] = `Bearer ${creds.apiKey.trim()}`;
    }

    const postRes = await fetchWithCookies(postUrl, jar, "LOGIN_POST", {
      method: "POST",
      headers,
      body: form.toString(),
    });

    diagnostics.loginPostStatus = postRes.status;
    diagnostics.postLandingPath = safePath(postRes.finalUrl);
    diagnostics.cookieNamesReceived = jar.getCookieNames();

    const lowerBody = postRes.body.toLowerCase();
    const isAntiForgeryFailure =
      lowerBody.includes("anti-forgery") ||
      lowerBody.includes("antiforgery") ||
      lowerBody.includes("__requestverificationtoken") &&
        (postRes.status === 400 || postRes.status === 500 || lowerBody.includes("exception"));

    if (isAntiForgeryFailure) {
      throw new PanelDiagnosticError(
        "CSRF_VALIDATION_FAILED",
        "CSRF Validation Failed",
        "LOGIN_POST",
        "ISP Panel rejected the anti-forgery verification token on login submission.",
        diagnostics
      );
    }

    if (postRes.status >= 500) {
      throw new PanelDiagnosticError(
        "BACKEND_API_ERROR",
        "Backend/API Error",
        "LOGIN_POST",
        `ISP Panel login handler (${safePath(postUrl)}) returned HTTP ${postRes.status}.`,
        diagnostics
      );
    }

    const postStillOnLogin =
      postRes.status >= 400 ||
      isLoginOrLogoffLocation(postRes.finalUrl) ||
      looksLikeLoginHtml(postRes.body);

    if (postStillOnLogin) {
      const panelErr = extractLoginErrorBanner(postRes.body);
      if (preCheckStatus === "PASSED") {
        throw new PanelDiagnosticError(
          "SESSION_COOKIE_FAILED",
          "Session/Cookie Failed",
          "LOGIN_POST",
          panelErr ||
            "Credentials pre-check passed, but panel login submission returned to the login page without establishing an active session.",
          diagnostics
        );
      }
      throw new PanelDiagnosticError(
        "INVALID_CREDENTIALS",
        "Invalid Credentials",
        "LOGIN_POST",
        panelErr || "ISP Panel rejected credentials (authentication did not reach dashboard).",
        diagnostics
      );
    }

    if (!jar.hasNonCsrfSessionCookie()) {
      throw new PanelDiagnosticError(
        "SESSION_COOKIE_FAILED",
        "Session/Cookie Failed",
        "SESSION_COOKIE_CHECK",
        "ISP Panel login did not issue any session cookie.",
        diagnostics
      );
    }

    return { baseUrl, jar, diagnostics, postLandingHtml: postRes.body || "" };
  }

  private async fetchClientAndMonitoringPages(
    baseUrl: string,
    jar: SimpleCookieJar,
    diagnostics: Partial<PanelVerificationDiagnostics>,
    postLandingHtml = ""
  ): Promise<{
    clientsHtml: string;
    clientSubscribers: PanelSubscriberRow[];
    clientDiagnostics: ClientListSnapshotDiagnostics;
    monitoringHtml: string;
    monitoringHtmlPages: string[];
    monitoringJsonPages: string[];
    monitoringHeaderHints: string[];
    monitoringComplete: boolean;
    monitoringError: string;
    endpointDiscovery: PanelEndpointDiscovery;
    diagnostics: PanelVerificationDiagnostics;
  }> {
    // Primary client endpoint (MAC Reseller) with standard admin fallback if 404
    let clientPath = "/MACResellerClient/Index";
    let clientsPage = await fetchWithCookies(
      `${baseUrl}${clientPath}`,
      jar,
      "DASHBOARD_PROBE"
    );

    if (clientsPage.status === 404) {
      clientPath = "/Client/Index";
      clientsPage = await fetchWithCookies(`${baseUrl}${clientPath}`, jar, "DASHBOARD_PROBE");
    }

    diagnostics.dashboardProbePath = clientPath;
    diagnostics.dashboardProbeStatus = clientsPage.status;

    if (
      isLoginOrLogoffLocation(clientsPage.finalUrl) ||
      looksLikeLoginHtml(clientsPage.body)
    ) {
      throw new PanelDiagnosticError(
        "SESSION_COOKIE_FAILED",
        "Session/Cookie Failed",
        "DASHBOARD_PROBE",
        `ISP Panel session cookie was rejected when opening ${clientPath} (redirected to ${safePath(
          clientsPage.finalUrl
        )}).`,
        diagnostics
      );
    }

    if (clientsPage.status >= 400) {
      throw new PanelDiagnosticError(
        "DASHBOARD_ACCESS_FAILED",
        "Dashboard Access Failed",
        "DASHBOARD_PROBE",
        `Authentication succeeded, but accessing ${clientPath} returned HTTP ${clientsPage.status}.`,
        diagnostics
      );
    }

    const fetchDataTableAjaxPage = async (opts: {
      baseUrl: string;
      url: string;
      method: "GET" | "POST";
      refererUrl: string;
      csrfToken: string;
      draw: number;
      start: number;
      length: number;
      stepName: string;
      isMonitoring: boolean;
      sendParams: boolean;
    }): Promise<{
      res: { finalUrl: string; status: number; body: string; redirectHops: string[] };
      usedMethod: "GET" | "POST";
      sessionExpired: boolean;
    }> => {
      const targetUrlObj = new URL(opts.url);
      const baseOrigin = new URL(opts.baseUrl).origin;
      if (targetUrlObj.protocol !== "https:" || targetUrlObj.origin !== baseOrigin) {
        throw new Error(`Blocked cross-origin DataTables AJAX target: ${safePath(opts.url)}`);
      }
      const isSafePath = opts.isMonitoring
        ? isSafeReadOnlyMonitoringPath(targetUrlObj.pathname)
        : isSafeReadOnlyClientPath(targetUrlObj.pathname);
      if (!isSafePath) {
        throw new Error(`Blocked non-read-only DataTables AJAX path: ${safePath(opts.url)}`);
      }

      const buildParams = (includeCsrf: boolean): URLSearchParams => {
        const params = new URLSearchParams();
        params.set("draw", String(opts.draw));
        params.set("start", String(opts.start));
        params.set("length", String(opts.length));
        params.set("search[value]", "");
        params.set("search[regex]", "false");
        params.set("sEcho", String(opts.draw));
        params.set("iDisplayStart", String(opts.start));
        params.set("iDisplayLength", String(opts.length));
        params.set("sSearch", "");
        if (includeCsrf && opts.csrfToken) {
          params.set("__RequestVerificationToken", opts.csrfToken);
        }
        return params;
      };

      const buildCommonHeaders = (): Record<string, string> => ({
        "X-Requested-With": "XMLHttpRequest",
        Referer: opts.refererUrl,
        Origin: baseOrigin,
        Accept: "application/json, text/javascript, text/html;q=0.8, */*;q=0.1",
        ...(opts.csrfToken ? { RequestVerificationToken: opts.csrfToken } : {}),
      });

      const runGetWithParams = async () => {
        const u = new URL(opts.url);
        const dtParams = buildParams(false);
        dtParams.forEach((value, key) => {
          if (!u.searchParams.has(key)) {
            u.searchParams.set(key, value);
          }
        });
        const res = await fetchWithCookies(u.toString(), jar, opts.stepName, {
          headers: buildCommonHeaders(),
        });
        return { res, usedMethod: "GET" as const };
      };

      const runPostWithParams = async () => {
        const headers: Record<string, string> = {
          ...buildCommonHeaders(),
          "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
        };
        const postParams = buildParams(true);
        // Preserve endpoint query parameters (e.g. macResellerId, server, service, status)
        // in POST bodies so ASP.NET MVC action binding never receives null for System.Int32 args.
        const urlObj = new URL(opts.url);
        urlObj.searchParams.forEach((value, key) => {
          if (!postParams.has(key)) {
            postParams.set(key, value);
          }
        });
        const res = await fetchWithCookies(opts.url, jar, opts.stepName, {
          method: "POST",
          headers,
          body: postParams.toString(),
        });
        return { res, usedMethod: "POST" as const };
      };

      const runBareGet = async () => {
        const res = await fetchWithCookies(opts.url, jar, opts.stepName, {
          headers: buildCommonHeaders(),
        });
        return { res, usedMethod: "GET" as const };
      };

      const attemptRunners: Array<() => Promise<{
        res: { finalUrl: string; status: number; body: string; redirectHops: string[] };
        usedMethod: "GET" | "POST";
      }>> = !opts.sendParams
        ? [runBareGet]
        : opts.method === "POST"
        ? [runPostWithParams, runGetWithParams, ...(opts.start === 0 ? [runBareGet] : [])]
        : [runGetWithParams, runPostWithParams, ...(opts.start === 0 ? [runBareGet] : [])];

      let lastAttempt: {
        res: { finalUrl: string; status: number; body: string; redirectHops: string[] };
        usedMethod: "GET" | "POST";
      } | null = null;

      for (const runner of attemptRunners) {
        const attempt = await runner();
        lastAttempt = attempt;
        const { res } = attempt;
        if (isLoginOrLogoffLocation(res.finalUrl) || looksLikeLoginHtml(res.body)) {
          return { res, usedMethod: attempt.usedMethod, sessionExpired: true };
        }
        if (res.status >= 200 && res.status < 400 && res.body.trim()) {
          return { res, usedMethod: attempt.usedMethod, sessionExpired: false };
        }
      }

      return {
        res: lastAttempt!.res,
        usedMethod: lastAttempt!.usedMethod,
        sessionExpired: false,
      };
    };

    // Crawl all paginated Client List pages (BFS, same-origin HTTPS only) and optional DataTables AJAX fallback.
    const MAX_CLIENT_PAGES = 25;
    interface ClientQueueItem {
      url: string;
      isAjax: boolean;
      method: "GET" | "POST";
      refererUrl: string;
      csrfToken: string;
      draw: number;
      start: number;
      length: number;
      cumulativeRawRows: number;
      visitedKey: string;
    }

    const baseClientUrl = `${baseUrl}${clientPath}`;
    const visitedClientKeys = new Set<string>();
    const queuedClientKeys = new Set<string>([baseClientUrl]);
    const clientQueue: ClientQueueItem[] = [];
    const combinedByKey = new Map<string, PanelSubscriberRow>();

    let pagesFetched = 0;
    let expectedLogicalPages = 1;
    let totalRowsParsed = 0;
    let totalRejectedRows = 0;
    let totalDuplicateRows = 0;
    let totalRejectedBlankId = 0;
    let totalRejectedShortId = 0;
    let expectedTotalEntries = 0;
    let anyHeaderFound = false;
    let clientListComplete = true;
    let completenessReason = "";
    let usedAjaxFallback = false;
    let sessionExpiredOnPage = false;
    let truncatedAtPageLimit = false;
    let lastPageError = "";

    const ingestClientParseResult = (res: {
      subscribers: PanelSubscriberRow[];
      diagnostics: ClientListParseDiagnostics;
    }): number => {
      if (res.diagnostics.headerFound) anyHeaderFound = true;
      totalRowsParsed += res.diagnostics.rowsParsed;
      totalRejectedRows += res.diagnostics.rejectedRows;
      totalRejectedBlankId += res.diagnostics.rejectedBlankId;
      totalRejectedShortId += res.diagnostics.rejectedShortId;
      totalDuplicateRows += res.diagnostics.duplicateRows;
      if (res.diagnostics.expectedTotalEntries > expectedTotalEntries) {
        expectedTotalEntries = res.diagnostics.expectedTotalEntries;
      }
      let newUniqueAdded = 0;
      for (const sub of res.subscribers) {
        const existing = combinedByKey.get(sub.subscriberKey);
        if (existing) {
          totalDuplicateRows += 1;
          combinedByKey.set(sub.subscriberKey, mergeSubscriberRow(existing, sub));
        } else {
          combinedByKey.set(sub.subscriberKey, sub);
          newUniqueAdded += 1;
        }
      }
      return newUniqueAdded;
    };

    const enqueueHtmlUrls = (urls: string[]) => {
      for (const u of urls) {
        if (!queuedClientKeys.has(u) && !visitedClientKeys.has(u)) {
          queuedClientKeys.add(u);
          expectedLogicalPages += 1;
          clientQueue.push({
            url: u,
            isAjax: false,
            method: "GET",
            refererUrl: baseClientUrl,
            csrfToken: "",
            draw: 1,
            start: 0,
            length: 100,
            cumulativeRawRows: 0,
            visitedKey: u,
          });
        }
      }
    };

    const enqueueAjaxRequests = (
      requests: DataTableAjaxRequestSpec[],
      refererUrl: string,
      csrfToken: string
    ) => {
      for (const reqSpec of requests) {
        const key = `${reqSpec.url}#start=0`;
        if (!queuedClientKeys.has(key) && !visitedClientKeys.has(key)) {
          queuedClientKeys.add(key);
          expectedLogicalPages += 1;
          clientQueue.push({
            url: reqSpec.url,
            isAjax: true,
            method: reqSpec.method,
            refererUrl,
            csrfToken,
            draw: 1,
            start: 0,
            length: 100,
            cumulativeRawRows: 0,
            visitedKey: key,
          });
        }
      }
    };

    const page1ClientHeaders = extractTableHeaderLabels(clientsPage.body, CLIENT_TABLE_IDS);
    const page1CsrfToken = extractRequestVerificationToken(clientsPage.body);

    // Process page 1 (already fetched above)
    visitedClientKeys.add(baseClientUrl);
    pagesFetched += 1;
    const page1Trimmed = clientsPage.body.trimStart();
    if (page1Trimmed.startsWith("[") || page1Trimmed.startsWith("{")) {
      ingestClientParseResult(
        extractSubscribersFromJsonWithDiagnostics(clientsPage.body, page1ClientHeaders)
      );
    } else {
      const page1Parsed = extractSubscribersFromHtmlWithDiagnostics(clientsPage.body);
      ingestClientParseResult(page1Parsed);
      const htmlPageUrls = extractClientListPaginationUrls(clientsPage.body, baseUrl, clientPath);
      enqueueHtmlUrls(htmlPageUrls);
      if (
        page1Parsed.subscribers.length === 0 ||
        (page1Parsed.diagnostics.expectedTotalEntries > page1Parsed.subscribers.length &&
          htmlPageUrls.length === 0)
      ) {
        const ajaxReqs = extractClientDataTableAjaxRequests(clientsPage.body, baseClientUrl);
        if (ajaxReqs.length > 0) {
          usedAjaxFallback = true;
          enqueueAjaxRequests(ajaxReqs, baseClientUrl, page1CsrfToken);
        }
      }
    }

    while (clientQueue.length > 0) {
      if (visitedClientKeys.size >= MAX_CLIENT_PAGES) {
        clientListComplete = false;
        truncatedAtPageLimit = true;
        completenessReason = "CLIENT_PAGINATION_TRUNCATED";
        lastPageError = `Client list pagination truncated at ${MAX_CLIENT_PAGES} pages.`;
        break;
      }
      const item = clientQueue.shift()!;
      if (visitedClientKeys.has(item.visitedKey)) continue;
      visitedClientKeys.add(item.visitedKey);

      try {
        let extraPage: { finalUrl: string; status: number; body: string; redirectHops: string[] };
        let resolvedAjaxMethod: "GET" | "POST" = item.method;
        if (item.isAjax) {
          const ajaxOutcome = await fetchDataTableAjaxPage({
            baseUrl,
            url: item.url,
            method: item.method,
            refererUrl: item.refererUrl,
            csrfToken: item.csrfToken,
            draw: item.draw,
            start: item.start,
            length: item.length,
            stepName: "DASHBOARD_PROBE",
            isMonitoring: false,
            sendParams: true,
          });
          extraPage = ajaxOutcome.res;
          resolvedAjaxMethod = ajaxOutcome.usedMethod;
          pagesFetched += 1;
          if (ajaxOutcome.sessionExpired) {
            clientListComplete = false;
            sessionExpiredOnPage = true;
            completenessReason = "SESSION_EXPIRED_MID_PAGINATION";
            lastPageError = `ISP Panel session expired while reading client list page ${pagesFetched}.`;
            break;
          }
        } else {
          extraPage = await fetchWithCookies(item.url, jar, "DASHBOARD_PROBE");
          pagesFetched += 1;
          if (
            isLoginOrLogoffLocation(extraPage.finalUrl) ||
            looksLikeLoginHtml(extraPage.body)
          ) {
            clientListComplete = false;
            sessionExpiredOnPage = true;
            completenessReason = "SESSION_EXPIRED_MID_PAGINATION";
            lastPageError = `ISP Panel session expired while reading client list page ${pagesFetched}.`;
            break;
          }
        }

        if (extraPage.status < 200 || extraPage.status >= 400 || !extraPage.body.trim()) {
          clientListComplete = false;
          completenessReason = completenessReason || "CLIENT_PAGE_FETCH_ERROR";
          lastPageError = `Client list page ${safePath(item.url)} returned HTTP ${extraPage.status}.`;
          continue;
        }
        const extraTrimmed = extraPage.body.trimStart();
        if (extraTrimmed.startsWith("[") || extraTrimmed.startsWith("{")) {
          const jsonRes = extractSubscribersFromJsonWithDiagnostics(extraPage.body, page1ClientHeaders);
          const newUniqueAdded = ingestClientParseResult(jsonRes);
          if (item.isAjax) {
            const pageRowCount = jsonRes.diagnostics.rowsParsed;
            const nextCumulativeRows = item.cumulativeRawRows + pageRowCount;
            const endpointExpected = Math.max(
              jsonRes.diagnostics.expectedTotalEntries,
              expectedTotalEntries
            );
            const shouldFetchNextOffset =
              pageRowCount > 0 &&
              endpointExpected > nextCumulativeRows &&
              (item.start === 0 || newUniqueAdded > 0);
            if (shouldFetchNextOffset) {
              const nextStart = item.start + pageRowCount;
              const nextKey = `${item.url}#start=${nextStart}`;
              if (!queuedClientKeys.has(nextKey) && !visitedClientKeys.has(nextKey)) {
                queuedClientKeys.add(nextKey);
                expectedLogicalPages += 1;
                clientQueue.push({
                  url: item.url,
                  isAjax: true,
                  method: resolvedAjaxMethod,
                  refererUrl: item.refererUrl,
                  csrfToken: item.csrfToken,
                  draw: item.draw + 1,
                  start: nextStart,
                  length: pageRowCount,
                  cumulativeRawRows: nextCumulativeRows,
                  visitedKey: nextKey,
                });
              }
            }
          }
        } else {
          const extraParsed = extractSubscribersFromHtmlWithDiagnostics(extraPage.body);
          ingestClientParseResult(extraParsed);
          enqueueHtmlUrls(extractClientListPaginationUrls(extraPage.body, baseUrl, clientPath));
          if (extraParsed.subscribers.length === 0) {
            const ajaxReqs = extractClientDataTableAjaxRequests(extraPage.body, item.url);
            if (ajaxReqs.length > 0) {
              usedAjaxFallback = true;
              enqueueAjaxRequests(
                ajaxReqs,
                item.url,
                extractRequestVerificationToken(extraPage.body) || page1CsrfToken
              );
            }
          }
        }
      } catch (err) {
        clientListComplete = false;
        completenessReason = completenessReason || "CLIENT_PAGE_FETCH_ERROR";
        lastPageError =
          err instanceof Error ? err.message : "Failed to fetch paginated client list page.";
      }
    }

    const uniqueSubscribers = combinedByKey.size;
    if (clientListComplete) {
      if (uniqueSubscribers === 0) {
        clientListComplete = false;
        completenessReason = anyHeaderFound ? "EMPTY_CLIENT_LIST" : "SCHEMA_HEADER_MISMATCH";
        lastPageError = anyHeaderFound
          ? "ISP Panel returned an empty client list snapshot."
          : "Could not locate expected subscriber table headers in ISP Panel HTML.";
      } else if (expectedTotalEntries > uniqueSubscribers) {
        clientListComplete = false;
        completenessReason = "ENTRY_COUNT_BELOW_EXPECTED";
        lastPageError = `Parsed ${uniqueSubscribers} unique subscribers, fewer than panel total ${expectedTotalEntries}.`;
      } else {
        completenessReason = "COMPLETE";
      }
    }

    const clientDiagnostics: ClientListSnapshotDiagnostics = {
      expectedPages: expectedLogicalPages,
      pagesFetched,
      expectedTotalEntries,
      rowsParsed: totalRowsParsed,
      uniqueSubscribers,
      rejectedRows: totalRejectedRows,
      duplicateRows: totalDuplicateRows,
      rejectedBlankId: totalRejectedBlankId,
      rejectedShortId: totalRejectedShortId,
      headerFound: anyHeaderFound,
      clientListComplete,
      completenessReason,
      usedAjaxFallback,
      sessionExpiredOnPage,
      truncatedAtPageLimit,
      lastPageError,
    };

    const monitoringHtmlPages: string[] = [];
    const monitoringJsonPages: string[] = [];
    let monitoringHeaderHints: string[] = [];
    let monitoringComplete = true;
    let monitoringError = "";
    const monitoringPath = "/MACResellerMonitoring/Index";
    const visitedMonitoringUrls = new Set<string>();
    const baseMonitoringUrl = `${baseUrl}${monitoringPath}`;
    visitedMonitoringUrls.add(baseMonitoringUrl);

    const monitoringPage = await fetchWithCookies(
      baseMonitoringUrl,
      jar,
      "MONITORING_PROBE"
    );
    if (
      isLoginOrLogoffLocation(monitoringPage.finalUrl) ||
      looksLikeLoginHtml(monitoringPage.body)
    ) {
      throw new PanelDiagnosticError(
        "SESSION_COOKIE_FAILED",
        "Session/Cookie Failed",
        "MONITORING_PROBE",
        "ISP Panel session expired before reading active monitoring directory.",
        diagnostics
      );
    }
    if (monitoringPage.status >= 200 && monitoringPage.status < 400) {
      monitoringHeaderHints = extractTableHeaderLabels(monitoringPage.body, MONITORING_TABLE_IDS);
      const monTrimmed = monitoringPage.body.trimStart();
      if (monTrimmed.startsWith("[") || monTrimmed.startsWith("{")) {
        monitoringJsonPages.push(monitoringPage.body);
      } else {
        monitoringHtmlPages.push(monitoringPage.body);
      }
      const nextPageUrls = extractMonitoringPaginationUrls(
        monitoringPage.body,
        baseUrl,
        monitoringPath
      );
      const MAX_MONITORING_PAGES = 20;
      for (const nextUrl of nextPageUrls) {
        if (visitedMonitoringUrls.size >= MAX_MONITORING_PAGES) {
          monitoringComplete = false;
          monitoringError = `Monitoring pagination truncated at ${MAX_MONITORING_PAGES} pages.`;
          break;
        }
        if (visitedMonitoringUrls.has(nextUrl)) continue;
        visitedMonitoringUrls.add(nextUrl);
        try {
          const extraPage = await fetchWithCookies(nextUrl, jar, "MONITORING_PROBE");
          if (
            isLoginOrLogoffLocation(extraPage.finalUrl) ||
            looksLikeLoginHtml(extraPage.body)
          ) {
            throw new PanelDiagnosticError(
              "SESSION_COOKIE_FAILED",
              "Session/Cookie Failed",
              "MONITORING_PROBE",
              "ISP Panel session expired while reading paginated monitoring data.",
              diagnostics
            );
          }
          if (extraPage.status >= 200 && extraPage.status < 400) {
            const extraTrimmed = extraPage.body.trimStart();
            if (extraTrimmed.startsWith("[") || extraTrimmed.startsWith("{")) {
              monitoringJsonPages.push(extraPage.body);
            } else {
              monitoringHtmlPages.push(extraPage.body);
            }
          } else {
            monitoringComplete = false;
            monitoringError = `Monitoring page ${safePath(nextUrl)} returned HTTP ${extraPage.status}.`;
          }
        } catch (err) {
          if (err instanceof PanelDiagnosticError && err.code === "SESSION_COOKIE_FAILED") {
            throw err;
          }
          monitoringComplete = false;
          monitoringError = err instanceof Error ? err.message : "Failed to fetch paginated monitoring page.";
        }
      }

      // Same-origin AJAX fallback when monitoring HTML pages contain zero parsed rows.
      const probeMonCount =
        monitoringHtmlPages.reduce(
          (acc, html) => acc + Object.keys(extractMonitoringFromHtml(html, 0)).length,
          0
        ) +
        monitoringJsonPages.reduce(
          (acc, raw) => acc + Object.keys(extractMonitoringFromJson(raw, 0, monitoringHeaderHints)).length,
          0
        );
      if (probeMonCount === 0) {
        const monAjaxReqs = extractMonitoringDataTableAjaxRequests(monitoringPage.body, baseMonitoringUrl);
        // The captured Rocket ISP page may expose an action-like helper URL that is
        // intentionally rejected by the read-only allowlist. If no safe DataTables
        // url remains, fall back only to the previously observed read-only monitor
        // endpoint on this exact panel host using validated session-extracted or env IDs.
        const isOnlineSource = (u: string): boolean => /online|macresellermonitorajax/i.test(safePath(u));
        const isMonitorAjaxEndpoint = (u: string): boolean => /\/macresellermonitoring\/macresellermonitorajax\/?$/i.test(safePath(u).split("?")[0]);
        monAjaxReqs.sort((a, b) => Number(isOnlineSource(b.url)) - Number(isOnlineSource(a.url)));
        // Collect filter params across authenticated session HTML pages (never hardcoded IDs).
        let extracted = extractMonitoringFilterParamsFromSources([
          monitoringPage.body,
          clientsPage.body || "",
          postLandingHtml,
        ]);
        if (!validatePositiveIntParam(extracted.macResellerId)) {
          const landingCandidates: string[] = [];
          const hintedLanding = String(diagnostics.postLandingPath || "").trim();
          if (hintedLanding && isSafeReadOnlyLandingPath(hintedLanding)) {
            landingCandidates.push(hintedLanding);
          }
          for (const fallbackPath of ["/Home/Index", "/"]) {
            if (!landingCandidates.includes(fallbackPath) && isSafeReadOnlyLandingPath(fallbackPath)) {
              landingCandidates.push(fallbackPath);
            }
          }
          for (const lp of landingCandidates) {
            if (postLandingHtml && hintedLanding === lp) continue;
            try {
              const lpRes = await fetchWithCookies(`${baseUrl}${lp}`, jar, "MONITORING_PROBE");
              if (isLoginOrLogoffLocation(lpRes.finalUrl) || looksLikeLoginHtml(lpRes.body)) {
                throw new PanelDiagnosticError(
                  "SESSION_COOKIE_FAILED",
                  "Session/Cookie Failed",
                  "MONITORING_PROBE",
                  "ISP Panel session expired while reading landing page monitoring context.",
                  diagnostics
                );
              }
              if (lpRes.status >= 200 && lpRes.status < 400 && lpRes.body) {
                const extraExtracted = extractMonitoringFilterParams(lpRes.body);
                extracted = {
                  macResellerId: extracted.macResellerId || extraExtracted.macResellerId,
                  server: extracted.server || extraExtracted.server,
                  service: extracted.service || extraExtracted.service,
                };
                if (validatePositiveIntParam(extracted.macResellerId)) {
                  break;
                }
              }
            } catch (err) {
              if (err instanceof PanelDiagnosticError && err.code === "SESSION_COOKIE_FAILED") {
                throw err;
              }
            }
          }
        }
        const resolveValidatedParam = (
          key: "macResellerId" | "server" | "service",
          envName: string
        ): { value: string | null; source: "page" | "env" | "missing" | "invalid" } => {
          if (extracted[key] !== undefined) {
            const valid = validatePositiveIntParam(extracted[key]);
            return valid ? { value: valid, source: "page" } : { value: null, source: "invalid" };
          }
          const envRaw = String(process.env[envName] || "").trim();
          if (envRaw) {
            const validEnv = validatePositiveIntParam(envRaw);
            return validEnv ? { value: validEnv, source: "env" } : { value: null, source: "invalid" };
          }
          return { value: null, source: "missing" };
        };
        const resellerParam = resolveValidatedParam("macResellerId", "ROCKET_MONITORING_MAC_RESELLER_ID");
        const serverParam = resolveValidatedParam("server", "ROCKET_MONITORING_SERVER_ID");
        const serviceParam = resolveValidatedParam("service", "ROCKET_MONITORING_SERVICE_ID");
        let monFallbackParamSource = `params=${resellerParam.source}/${serverParam.source}/${serviceParam.source}`;
        let blockedMissingResellerReason = "";

        // Ensure every MacResellerMonitorAjax URL (extracted or fallback) carries a valid macResellerId.
        const sanitizedMonAjaxReqs: DataTableAjaxRequestSpec[] = [];
        for (const req of monAjaxReqs) {
          if (isMonitorAjaxEndpoint(req.url)) {
            const u = new URL(req.url);
            const rawUrlReseller = u.searchParams.get("macResellerId");
            const urlResellerValid = rawUrlReseller !== null ? validatePositiveIntParam(rawUrlReseller) : null;
            if (urlResellerValid) {
              u.searchParams.set("macResellerId", urlResellerValid);
              monFallbackParamSource = `params=url/${serverParam.source}/${serviceParam.source}`;
            } else if (rawUrlReseller !== null && rawUrlReseller.trim() !== "") {
              blockedMissingResellerReason =
                `Monitoring endpoint /MACResellerMonitoring/MacResellerMonitorAjax/ blocked: macResellerId=invalid ${monFallbackParamSource}`;
              continue;
            } else if (resellerParam.value) {
              u.searchParams.set("macResellerId", resellerParam.value);
            } else {
              blockedMissingResellerReason =
                `Monitoring endpoint /MACResellerMonitoring/MacResellerMonitorAjax/ blocked: macResellerId=${resellerParam.source} ${monFallbackParamSource}`;
              continue;
            }
            if (!u.searchParams.get("server") && serverParam.value) {
              u.searchParams.set("server", serverParam.value);
            }
            if (!u.searchParams.get("service") && serviceParam.value) {
              u.searchParams.set("service", serviceParam.value);
            }
            sanitizedMonAjaxReqs.push({ url: u.toString(), method: req.method });
          } else {
            sanitizedMonAjaxReqs.push(req);
          }
        }
        monAjaxReqs.length = 0;
        monAjaxReqs.push(...sanitizedMonAjaxReqs);

        if (
          !monAjaxReqs.some((r) => isOnlineSource(r.url)) &&
          !blockedMissingResellerReason &&
          new URL(baseUrl).hostname.toLowerCase() === "rocketinternet.ispdigital.cloud"
        ) {
          if (resellerParam.value) {
            const fallbackUrl = new URL("/MACResellerMonitoring/MacResellerMonitorAjax/", baseUrl);
            fallbackUrl.searchParams.set("macResellerId", resellerParam.value);
            if (serverParam.value) fallbackUrl.searchParams.set("server", serverParam.value);
            if (serviceParam.value) fallbackUrl.searchParams.set("service", serviceParam.value);
            fallbackUrl.searchParams.set("zone", "");
            fallbackUrl.searchParams.set("subZone", "");
            fallbackUrl.searchParams.set("box", "");
            fallbackUrl.searchParams.set("connectionType", "");
            fallbackUrl.searchParams.set("status", extracted.status ?? "0");
            fallbackUrl.searchParams.set("orderBy", "");
            fallbackUrl.searchParams.set("_", String(Date.now()));
            if (isSafeReadOnlyMonitoringPath(fallbackUrl.pathname)) {
              monAjaxReqs.unshift({ url: fallbackUrl.toString(), method: "GET" });
            }
          } else {
            blockedMissingResellerReason =
              `Monitoring endpoint /MACResellerMonitoring/MacResellerMonitorAjax/ blocked: macResellerId=${resellerParam.source} ${monFallbackParamSource}`;
          }
        }
        if (blockedMissingResellerReason && !monAjaxReqs.some((r) => isOnlineSource(r.url))) {
          monitoringComplete = false;
          monitoringError = blockedMissingResellerReason;
        }
        const monCsrfToken = extractRequestVerificationToken(monitoringPage.body);
        const monQueue: Array<{
          url: string;
          method: "GET" | "POST";
          draw: number;
          start: number;
          length: number;
          cumulativeRows: number;
        }> = monAjaxReqs.map((r) => ({
          url: r.url,
          method: r.method,
          draw: 1,
          start: 0,
          length: 200,
          cumulativeRows: 0,
        }));
        const visitedMonAjaxKeys = new Set<string>();
        const ajaxTrace: string[] = [];
        let primarySourceUrl = "";
        let primarySourceSucceeded = false;
        let lastSecondaryFailure = "";
        let primaryFailed = false;
        let primaryFailureMessage = "";
        while (monQueue.length > 0) {
          if (visitedMonitoringUrls.size >= MAX_MONITORING_PAGES) {
            monitoringComplete = false;
            monitoringError = monitoringError || `Monitoring pagination truncated at ${MAX_MONITORING_PAGES} pages.`;
            break;
          }
          const reqItem = monQueue.shift()!;
          const isPrimaryCandidate = isOnlineSource(reqItem.url);
          if (primarySourceSucceeded && reqItem.url !== primarySourceUrl) {
            ajaxTrace.push(`${safePath(reqItem.url)} skipped (primary online source succeeded)`);
            continue;
          }
          const visitKey = `${reqItem.url}#start=${reqItem.start}`;
          if (visitedMonAjaxKeys.has(visitKey)) continue;
          visitedMonAjaxKeys.add(visitKey);
          visitedMonitoringUrls.add(visitKey);
          try {
            const ajaxOutcome = await fetchDataTableAjaxPage({
              baseUrl,
              url: reqItem.url,
              method: reqItem.method,
              refererUrl: baseMonitoringUrl,
              csrfToken: monCsrfToken,
              draw: reqItem.draw,
              start: reqItem.start,
              length: reqItem.length,
              stepName: "MONITORING_PROBE",
              isMonitoring: true,
              sendParams: true,
            });
            const ajaxRes = ajaxOutcome.res;
            const errorExcerpt =
              ajaxRes.status >= 400
                ? ` "${ajaxRes.body
                    .replace(/<style[\s\S]*?<\/style>/gi, " ")
                    .replace(/<[^>]+>/g, " ")
                    .replace(/\s+/g, " ")
                    .trim()
                    .slice(0, 160)}"`
                : "";
            ajaxTrace.push(
              `${safePath(reqItem.url)} ${ajaxRes.status} ${/^\s*[\[{]/.test(ajaxRes.body) ? "json" : "html"} ${ajaxRes.body.length}b${errorExcerpt}`
            );
            if (ajaxOutcome.sessionExpired) {
              throw new PanelDiagnosticError(
                "SESSION_COOKIE_FAILED",
                "Session/Cookie Failed",
                "MONITORING_PROBE",
                "ISP Panel session expired while reading monitoring AJAX data.",
                diagnostics
              );
            }
            if (ajaxRes.status >= 200 && ajaxRes.status < 400 && ajaxRes.body.trim()) {
              const ajaxTrimmed = ajaxRes.body.trimStart();
              if (ajaxTrimmed.startsWith("[") || ajaxTrimmed.startsWith("{")) {
                monitoringJsonPages.push(ajaxRes.body);
                const parsedPageObj = (() => {
                  try {
                    const obj = JSON.parse(ajaxRes.body) as Record<string, unknown>;
                    const arr = obj?.data ?? obj?.aaData ?? obj?.rows ?? obj?.monitoring ?? obj?.active;
                    const rowLen = Array.isArray(arr) ? arr.length : 0;
                    const totalCandidates = [
                      obj?.recordsTotal,
                      obj?.iTotalRecords,
                      obj?.iTotalDisplayRecords,
                      obj?.recordsFiltered,
                      obj?.total,
                      obj?.totalCount,
                    ];
                    let totalRec = 0;
                    for (const cand of totalCandidates) {
                      const n = Number(cand);
                      if (Number.isFinite(n) && n > 0) {
                        totalRec = Math.trunc(n);
                        break;
                      }
                    }
                    return { rowLen, totalRec };
                  } catch {
                    return { rowLen: 0, totalRec: 0 };
                  }
                })();
                const extractedCount = Object.keys(
                  extractMonitoringFromJson(ajaxRes.body, 0, monitoringHeaderHints)
                ).length;
                if (isPrimaryCandidate && (extractedCount > 0 || parsedPageObj.rowLen > 0)) {
                  primarySourceSucceeded = true;
                  primarySourceUrl = reqItem.url;
                }
                const nextCumul = reqItem.cumulativeRows + parsedPageObj.rowLen;
                if (parsedPageObj.rowLen > 0 && parsedPageObj.totalRec > nextCumul) {
                  monQueue.push({
                    url: reqItem.url,
                    method: ajaxOutcome.usedMethod,
                    draw: reqItem.draw + 1,
                    start: reqItem.start + parsedPageObj.rowLen,
                    length: parsedPageObj.rowLen,
                    cumulativeRows: nextCumul,
                  });
                }
              } else {
                monitoringHtmlPages.push(ajaxRes.body);
              }
            } else {
              const errMsg = `Monitoring AJAX ${safePath(reqItem.url)} returned HTTP ${ajaxRes.status}.`;
              if (isPrimaryCandidate && (!primarySourceSucceeded || reqItem.url === primarySourceUrl)) {
                primaryFailed = true;
                primaryFailureMessage = errMsg;
              } else {
                lastSecondaryFailure = errMsg;
              }
            }
          } catch (err) {
            if (err instanceof PanelDiagnosticError && err.code === "SESSION_COOKIE_FAILED") {
              throw err;
            }
            const errMsg = err instanceof Error ? err.message : "Failed to fetch monitoring AJAX page.";
            if (isPrimaryCandidate && (!primarySourceSucceeded || reqItem.url === primarySourceUrl)) {
              primaryFailed = true;
              primaryFailureMessage = errMsg;
            } else {
              lastSecondaryFailure = errMsg;
            }
          }
        }
        if (primaryFailed || (!primarySourceSucceeded && lastSecondaryFailure)) {
          monitoringComplete = false;
          monitoringError = blockedMissingResellerReason || primaryFailureMessage || lastSecondaryFailure;
        } else if (!primarySourceSucceeded && monitoringJsonPages.length === 0 && monitoringHtmlPages.length === 0) {
          monitoringComplete = false;
          monitoringError = blockedMissingResellerReason || monitoringError || "No monitoring data returned by candidate AJAX endpoints.";
        }
        if (!monitoringComplete && ajaxTrace.length > 0) {
          // Paths, status codes, sizes and a short server error excerpt; no cookies, tokens or subscriber data.
          const pageRefs = Array.from(
            new Set(
              Array.from(
                monitoringPage.body.matchAll(/["'](\/MACResellerMonitoring\/[A-Za-z0-9_\/]{2,80})["'?]/gi)
              ).map((m) => m[1])
            )
          ).slice(0, 20);
          const sourceNote = monFallbackParamSource ? ` ${monFallbackParamSource}` : "";
          monitoringError = `${monitoringError}${sourceNote} Tried: ${ajaxTrace.join("; ")} PageRefs: ${pageRefs.join(",")}`.slice(
            0,
            900
          );
        }
      }
    } else {
      monitoringComplete = false;
      monitoringError = `Monitoring endpoint ${monitoringPath} returned HTTP ${monitoringPage.status}.`;
    }

    const fullDiagnostics: PanelVerificationDiagnostics = {
      loginPagePath: diagnostics.loginPagePath || "/Account/Login",
      loginPageStatus: diagnostics.loginPageStatus || 200,
      formAction: diagnostics.formAction || "/Account/LoginChecker",
      csrfTokenPresent: Boolean(diagnostics.csrfTokenPresent),
      credentialsPreCheck: diagnostics.credentialsPreCheck || "SKIPPED",
      loginPostStatus: diagnostics.loginPostStatus || 200,
      postLandingPath: diagnostics.postLandingPath || "/",
      cookieNamesReceived: diagnostics.cookieNamesReceived || jar.getCookieNames(),
      dashboardProbePath: clientPath,
      dashboardProbeStatus: clientsPage.status,
    };

    const endpointDiscovery = discoverReadOnlyPanelEndpoints([
      postLandingHtml,
      clientsPage.body || "",
      monitoringPage.body || "",
    ]);

    return {
      clientsHtml: clientsPage.body,
      clientSubscribers: Array.from(combinedByKey.values()),
      clientDiagnostics,
      monitoringHtml: monitoringHtmlPages[0] || "",
      monitoringHtmlPages,
      monitoringJsonPages,
      monitoringHeaderHints,
      monitoringComplete,
      monitoringError,
      endpointDiscovery,
      diagnostics: fullDiagnostics,
    };
  }

  async verifyAndProbe(creds: PanelCredentials): Promise<PanelVerificationResult> {
    const { baseUrl, jar, diagnostics, postLandingHtml } = await this.authenticateJar(creds);
    const {
      clientSubscribers,
      monitoringHtmlPages,
      monitoringJsonPages,
      monitoringHeaderHints,
      monitoringComplete,
      diagnostics: fullDiag,
    } = await this.fetchClientAndMonitoringPages(baseUrl, jar, diagnostics, postLandingHtml);

    const subscribers = clientSubscribers;
    const now = Date.now();
    const monitoring: Record<string, PanelMonitoringRow> = {};
    for (const pageHtml of monitoringHtmlPages) {
      Object.assign(monitoring, extractMonitoringFromHtml(pageHtml, now));
    }
    for (const pageJson of monitoringJsonPages) {
      Object.assign(monitoring, extractMonitoringFromJson(pageJson, now, monitoringHeaderHints));
    }
    const monRows = Object.values(monitoring);
    const onlineCount = monRows.filter(
      (r) => classifyMonitoringStatus(r.monitoringStatus) === "ONLINE"
    ).length;
    const offlineCount = monRows.filter(
      (r) => classifyMonitoringStatus(r.monitoringStatus) === "OFFLINE"
    ).length;
    const unknownCount = monRows.filter(
      (r) => classifyMonitoringStatus(r.monitoringStatus) === "UNKNOWN"
    ).length;
    const totalMonitored = onlineCount + offlineCount + unknownCount;

    return {
      authenticated: true,
      code: "AUTH_SUCCESS",
      statusLabel: "Authentication Successful",
      normalizedBaseUrl: baseUrl,
      clientCount: subscribers.length,
      onlineCount,
      offlineCount,
      unknownCount,
      totalMonitored,
      monitoringComplete,
      message: `Authentication Successful for ${baseUrl} (${subscribers.length} subscribers detected, ${onlineCount} online, ${offlineCount} offline, ${unknownCount} unknown in monitoring).`,
      diagnostics: fullDiag,
    };
  }

  /**
   * Performs initial login, verifies dashboard/client access, and preserves the authenticated
   * session jar + serialized vault session so subsequent syncs reuse it without re-logging in.
   */
  async verifyAndOpenSession(creds: PanelCredentials): Promise<{
    verification: PanelVerificationResult;
    session: SerializedPanelSession;
  }> {
    const { baseUrl, jar, diagnostics, postLandingHtml } = await this.authenticateJar(creds);
    const {
      clientSubscribers,
      monitoringHtmlPages,
      monitoringJsonPages,
      monitoringHeaderHints,
      monitoringComplete,
      diagnostics: fullDiag,
    } = await this.fetchClientAndMonitoringPages(baseUrl, jar, diagnostics, postLandingHtml);

    const now = Date.now();
    const monitoring: Record<string, PanelMonitoringRow> = {};
    for (const pageHtml of monitoringHtmlPages) {
      Object.assign(monitoring, extractMonitoringFromHtml(pageHtml, now));
    }
    for (const pageJson of monitoringJsonPages) {
      Object.assign(monitoring, extractMonitoringFromJson(pageJson, now, monitoringHeaderHints));
    }
    const monRows = Object.values(monitoring);
    const onlineCount = monRows.filter(
      (r) => classifyMonitoringStatus(r.monitoringStatus) === "ONLINE"
    ).length;
    const offlineCount = monRows.filter(
      (r) => classifyMonitoringStatus(r.monitoringStatus) === "OFFLINE"
    ).length;
    const unknownCount = monRows.filter(
      (r) => classifyMonitoringStatus(r.monitoringStatus) === "UNKNOWN"
    ).length;
    const totalMonitored = onlineCount + offlineCount + unknownCount;

    const key = this.buildSessionKey(creds);
    const lease = this.sessionBudget.createLease(now);
    if (jar.hasNonCsrfSessionCookie()) {
      this.sessions.set(key, {
        baseUrl,
        jar,
        diagnostics: fullDiag,
        postLandingHtml,
        lease,
      });
    }

    const session = this.buildSerializedSession(baseUrl, jar, fullDiag, now, now);
    const verification: PanelVerificationResult = {
      authenticated: true,
      code: "AUTH_SUCCESS",
      statusLabel: "Authentication Successful",
      normalizedBaseUrl: baseUrl,
      clientCount: clientSubscribers.length,
      onlineCount,
      offlineCount,
      unknownCount,
      totalMonitored,
      monitoringComplete,
      message: `Authentication Successful for ${baseUrl} (${clientSubscribers.length} subscribers detected, ${onlineCount} online, ${offlineCount} offline, ${unknownCount} unknown in monitoring).`,
      diagnostics: fullDiag,
    };
    return { verification, session };
  }

  async fetchFullSnapshot(
    creds: PanelCredentials,
    options?: FetchSnapshotOptions
  ): Promise<PanelSyncSnapshot> {
    const key = this.buildSessionKey(creds);
    const now = Date.now();
    const persistedSession = options?.persistedSession ?? null;
    const allowAutoReLogin =
      options?.allowAutoReLogin ?? (persistedSession == null);

    const toSessionExpiredError = (
      reason: string,
      diag?: Partial<PanelVerificationDiagnostics>
    ): PanelDiagnosticError =>
      new PanelDiagnosticError(
        "SESSION_EXPIRED",
        "Session Expired",
        "SESSION_VALIDATION",
        reason || "ISP Panel session expired or was logged out. Re-authentication required.",
        diag
      );

    // 1. Try active in-memory session first.
    const cached = this.sessions.get(key);
    if (cached && this.sessionBudget.recordRequest(cached.lease, now).allowed) {
      try {
        const snapshot = await this.fetchSnapshotWithSession(cached);
        const expiredMidPagination =
          snapshot.clientDiagnostics?.completenessReason === "SESSION_EXPIRED_MID_PAGINATION";
        if (!expiredMidPagination) {
          if (!snapshot.clientListComplete || !snapshot.monitoringComplete) {
            this.sessions.delete(key);
          }
          snapshot.sessionSnapshot = this.buildSerializedSession(
            cached.baseUrl,
            cached.jar,
            cached.diagnostics,
            cached.lease.createdAtMs,
            snapshot.fetchedAtMs
          );
          return snapshot;
        }
        this.sessions.delete(key);
        if (!allowAutoReLogin) {
          throw toSessionExpiredError(
            snapshot.clientListError || "ISP Panel session expired during pagination.",
            cached.diagnostics
          );
        }
      } catch (err) {
        if (
          err instanceof PanelDiagnosticError &&
          (err.code === "SESSION_COOKIE_FAILED" || err.code === "SESSION_EXPIRED")
        ) {
          this.sessions.delete(key);
          if (!allowAutoReLogin) {
            throw toSessionExpiredError(err.message, err.diagnostics || cached.diagnostics);
          }
        } else {
          this.sessions.delete(key);
          throw err;
        }
      }
    }

    // 2. If in-memory session was absent (e.g. cold restart), try persisted encrypted vault session.
    if (persistedSession) {
      let expectedBaseOrigin = "";
      try {
        expectedBaseOrigin = new URL(assertSafePanelUrl(creds.panelUrl).toString()).origin;
      } catch {
        expectedBaseOrigin = "";
      }
      let persistedOrigin = "";
      try {
        persistedOrigin = new URL(assertSafePanelUrl(persistedSession.baseUrl).toString()).origin;
      } catch {
        persistedOrigin = "";
      }
      const hydratedJar = SimpleCookieJar.fromCookies(persistedSession.cookies);
      const isPersistedUsable =
        persistedSession.sessionState === "ACTIVE" &&
        expectedBaseOrigin.length > 0 &&
        persistedOrigin === expectedBaseOrigin &&
        persistedSession.expiresAtMs > now &&
        hydratedJar.hasNonCsrfSessionCookie();

      if (isPersistedUsable) {
        const hydratedSession: CachedPanelSession = {
          baseUrl: persistedOrigin,
          jar: hydratedJar,
          diagnostics: {
            postLandingPath: persistedSession.postLandingPath || "/",
            cookieNamesReceived: hydratedJar.getCookieNames(),
          },
          lease: this.sessionBudget.createLease(now),
        };
        try {
          const snapshot = await this.fetchSnapshotWithSession(hydratedSession);
          const expiredMidPagination =
            snapshot.clientDiagnostics?.completenessReason === "SESSION_EXPIRED_MID_PAGINATION";
          if (!expiredMidPagination) {
            if (snapshot.clientListComplete && snapshot.monitoringComplete) {
              this.sessions.set(key, hydratedSession);
            }
            snapshot.sessionSnapshot = this.buildSerializedSession(
              hydratedSession.baseUrl,
              hydratedSession.jar,
              hydratedSession.diagnostics,
              persistedSession.establishedAtMs || now,
              snapshot.fetchedAtMs
            );
            return snapshot;
          }
          if (!allowAutoReLogin) {
            throw toSessionExpiredError(
              snapshot.clientListError || "ISP Panel session expired during pagination.",
              hydratedSession.diagnostics
            );
          }
        } catch (err) {
          if (
            err instanceof PanelDiagnosticError &&
            (err.code === "SESSION_COOKIE_FAILED" || err.code === "SESSION_EXPIRED")
          ) {
            this.sessions.delete(key);
            if (!allowAutoReLogin) {
              throw toSessionExpiredError(err.message, err.diagnostics || hydratedSession.diagnostics);
            }
          } else {
            this.sessions.delete(key);
            throw err;
          }
        }
      } else if (!allowAutoReLogin) {
        throw toSessionExpiredError(
          "Stored ISP Panel session expired or is missing valid cookies. Re-authentication required."
        );
      }
    }

    // 3. No usable session: authenticate cleanly when permitted.
    this.sessions.delete(key);
    const auth = await this.authenticateJar(creds);
    const authAtMs = Date.now();
    const session: CachedPanelSession = {
      ...auth,
      lease: this.sessionBudget.createLease(authAtMs),
    };
    const snapshot = await this.fetchSnapshotWithSession(session);
    if (snapshot.clientListComplete && snapshot.monitoringComplete) {
      this.sessions.set(key, session);
    }
    snapshot.sessionSnapshot = this.buildSerializedSession(
      session.baseUrl,
      session.jar,
      session.diagnostics,
      authAtMs,
      snapshot.fetchedAtMs
    );
    return snapshot;
  }

  private async fetchSnapshotWithSession({
    baseUrl,
    jar,
    diagnostics,
    postLandingHtml = "",
  }: CachedPanelSession): Promise<PanelSyncSnapshot> {
    const {
      clientSubscribers,
      clientDiagnostics,
      monitoringHtmlPages,
      monitoringJsonPages,
      monitoringHeaderHints,
      monitoringComplete,
      monitoringError,
      endpointDiscovery,
    } = await this.fetchClientAndMonitoringPages(baseUrl, jar, diagnostics, postLandingHtml);

    const now = Date.now();
    const monitoringByKey: Record<string, PanelMonitoringRow> = {};
    let maxExpectedMonTotal = 0;
    let totalMonRowsParsed = 0;
    let totalMonRejected = 0;
    let totalMonRejectedBlank = 0;
    let totalMonRejectedShort = 0;
    let totalMonDuplicates = 0;

    for (const pageHtml of monitoringHtmlPages) {
      const res = extractMonitoringFromHtmlWithDiagnostics(pageHtml, now);
      maxExpectedMonTotal = Math.max(maxExpectedMonTotal, res.diagnostics.recordsTotal);
      totalMonRowsParsed += res.diagnostics.rowsParsed;
      totalMonRejected += res.diagnostics.rejectedRows;
      totalMonRejectedBlank += res.diagnostics.rejectedBlankId;
      totalMonRejectedShort += res.diagnostics.rejectedShortId;
      totalMonDuplicates += res.diagnostics.duplicateRows;
      for (const [k, row] of Object.entries(res.entries)) {
        if (monitoringByKey[k]) totalMonDuplicates += 1;
        monitoringByKey[k] = row;
      }
    }
    for (const pageJson of monitoringJsonPages) {
      const res = extractMonitoringFromJsonWithDiagnostics(pageJson, now, monitoringHeaderHints);
      maxExpectedMonTotal = Math.max(maxExpectedMonTotal, res.diagnostics.recordsTotal);
      totalMonRowsParsed += res.diagnostics.rowsParsed;
      totalMonRejected += res.diagnostics.rejectedRows;
      totalMonRejectedBlank += res.diagnostics.rejectedBlankId;
      totalMonRejectedShort += res.diagnostics.rejectedShortId;
      totalMonDuplicates += res.diagnostics.duplicateRows;
      for (const [k, row] of Object.entries(res.entries)) {
        if (monitoringByKey[k]) totalMonDuplicates += 1;
        monitoringByKey[k] = row;
      }
    }

    const reconciled = reconcileSubscribersAndMonitoring(clientSubscribers, monitoringByKey, {
      recordsTotal: maxExpectedMonTotal,
      rowsParsed: totalMonRowsParsed,
      rejectedRows: totalMonRejected,
      rejectedBlankId: totalMonRejectedBlank,
      rejectedShortId: totalMonRejectedShort,
      duplicateRows: totalMonDuplicates,
    });

    let effectiveMonitoringComplete = monitoringComplete;
    let effectiveMonitoringError = monitoringError;
    if (
      effectiveMonitoringComplete &&
      maxExpectedMonTotal > 0 &&
      totalMonRowsParsed < maxExpectedMonTotal
    ) {
      effectiveMonitoringComplete = false;
      effectiveMonitoringError =
        effectiveMonitoringError ||
        `Monitoring endpoint declared ${maxExpectedMonTotal} records, but pagination parsed only ${totalMonRowsParsed} rows.`;
    }

    return {
      normalizedBaseUrl: baseUrl,
      fetchedAtMs: now,
      subscribers: clientSubscribers,
      monitoringByKey,
      monitoringComplete: effectiveMonitoringComplete,
      monitoringError: effectiveMonitoringError || undefined,
      monitoringPagesFetched: monitoringHtmlPages.length + monitoringJsonPages.length,
      monitoringDiagnostics: reconciled.diagnostics,
      endpointDiscovery,
      clientListComplete: clientDiagnostics.clientListComplete,
      clientListError: clientDiagnostics.lastPageError || undefined,
      clientDiagnostics,
    };
  }
}

const BLOCKED_PANEL_ACTION_RE =
  /(?:^|\/)(?:individualmacaddresscheck|macaddresscheck|maccheck|details|edit|update|delete|remove|create|add|reset|disable|enable|suspend|activate|changepackage|packagechange|sendsms|scheduler|monthlybill(?:generation(?:async)?)?|fixer|export|print|invoice|checkduplicate|validation|verify|kick|disconnect|login|logout|logoff|logon)(?:\/|$)|ajax[^/]*(?:enable|disable)[^/]*(?:mikrotik|software)|(?:enable|disable)[^/]*(?:mikrotik|software)[^/]*ajax/i;

export function isSafeReadOnlyClientPath(pathname: string): boolean {
  const lower = pathname.trim().toLowerCase();
  if (!lower || BLOCKED_PANEL_ACTION_RE.test(lower)) return false;
  if (lower.includes("login") || lower.includes("logout") || lower.includes("logoff")) {
    return false;
  }
  return (
    lower === "/macresellerclient" ||
    lower === "/macresellerclient/" ||
    lower === "/client" ||
    lower === "/client/" ||
    /^\/(?:macresellerclient|client)\/(?:index|list|clientlist|clients|allclients|getclient[a-z0-9_-]*|loadclient[a-z0-9_-]*|getlegacyclients[a-z0-9_-]*|fetchclient[a-z0-9_-]*|ajax[a-z0-9_-]*|data[a-z0-9_-]*)\/?$/i.test(
      lower
    ) ||
    /(?:^|\/)(?:getclient[a-z0-9_-]*|loadclient[a-z0-9_-]*|clientlist|getlegacyclients[a-z0-9_-]*|ajaxcustomer[a-z0-9_-]*|ajaxclient[a-z0-9_-]*)\/?$/i.test(
      lower
    )
  );
}

export function isSafeReadOnlyMonitoringPath(pathname: string): boolean {
  const lower = pathname.trim().toLowerCase();
  if (!lower || BLOCKED_PANEL_ACTION_RE.test(lower)) return false;
  if (lower.includes("login") || lower.includes("logout") || lower.includes("logoff")) {
    return false;
  }
  // Profile-mismatch and similar report tabs are not the online-monitoring source.
  if (lower.includes("mismatch")) return false;
  return (
    lower === "/macresellermonitoring" ||
    lower === "/macresellermonitoring/" ||
    lower === "/macresellermonitoring/macresellermonitorajax" ||
    lower === "/macresellermonitoring/macresellermonitorajax/" ||
    /^\/macresellermonitoring\/(?:index|list|monitoring|active|online|getonline[a-z0-9_-]*|getactive[a-z0-9_-]*|loadmonitoring[a-z0-9_-]*|getmonitoring[a-z0-9_-]*|ajax[a-z0-9_-]*|data[a-z0-9_-]*)\/?$/i.test(
      lower
    ) ||
    /(?:^|\/)(?:getonline[a-z0-9_-]*|getactive[a-z0-9_-]*|loadmonitoring[a-z0-9_-]*|getmonitoring[a-z0-9_-]*|ajaxmonitoring[a-z0-9_-]*|ajaxonline[a-z0-9_-]*)\/?$/i.test(
      lower
    )
  );
}

export function isSafeReadOnlyLandingPath(pathname: string): boolean {
  const lower = pathname.trim().toLowerCase().split("?")[0];
  if (!lower || BLOCKED_PANEL_ACTION_RE.test(lower)) return false;
  if (lower.includes("login") || lower.includes("logout") || lower.includes("logoff")) {
    return false;
  }
  return /^\/(?:|home(?:\/index)?|dashboard(?:\/index)?|(?:mac)?reseller(?:\/(?:index|dashboard))?)\/?$/i.test(
    lower
  );
}

export interface DataTableAjaxRequestSpec {
  url: string;
  method: "GET" | "POST";
}

function detectDataTableMethodNearIndex(rawHtml: string, matchIndex: number, matchedText: string): "GET" | "POST" {
  const start = Math.max(0, matchIndex - 260);
  const end = Math.min(rawHtml.length, matchIndex + matchedText.length + 260);
  const window = rawHtml.slice(start, end);
  if (/["']?(?:type|method|sServerMethod)["']?\s*:\s*["']POST["']/i.test(window) || /\$\.post\s*\(/i.test(matchedText)) {
    return "POST";
  }
  return "GET";
}

export function extractClientListPaginationUrls(
  html: string,
  baseUrl: string,
  basePath: string
): string[] {
  const urls = new Set<string>();
  const baseOrigin = new URL(baseUrl).origin;
  const hrefMatches = html.matchAll(/<a\b([^>]*)\bhref\s*=\s*["']([^"']+)["']([^>]*)>/gi);
  for (const match of hrefMatches) {
    const attrs = `${match[1] || ""} ${match[3] || ""}`.toLowerCase();
    const rawHref = (match[2] || "").trim().replace(/&amp;/gi, "&");
    if (!rawHref || rawHref.startsWith("#") || rawHref.toLowerCase().startsWith("javascript:")) {
      continue;
    }
    try {
      const resolved = new URL(rawHref, `${baseUrl}${basePath}`);
      if (resolved.origin !== baseOrigin) continue;
      if (resolved.protocol !== "https:") continue;
      if (!isSafeReadOnlyClientPath(resolved.pathname)) {
        continue;
      }
      const hasPaginationParam =
        attrs.includes("page-link") ||
        resolved.searchParams.has("page") ||
        resolved.searchParams.has("Page") ||
        resolved.searchParams.has("p") ||
        resolved.searchParams.has("start") ||
        resolved.searchParams.has("offset") ||
        resolved.searchParams.has("pageIndex") ||
        resolved.searchParams.has("pageindex");
      if (!hasPaginationParam) continue;
      resolved.hash = "";
      urls.add(resolved.toString());
    } catch {
      // Ignore malformed hrefs
    }
  }
  return Array.from(urls);
}

export function extractClientDataTableAjaxRequests(
  rawHtml: string,
  baseUrl: string
): DataTableAjaxRequestSpec[] {
  const byUrl = new Map<string, DataTableAjaxRequestSpec>();
  let base: URL;
  try {
    base = new URL(baseUrl);
  } catch {
    return [];
  }
  const patterns = [
    /["']?(?:ajax|url|sAjaxSource)["']?\s*:\s*["']([^"']*(?:macresellerclient|getclient|loadclient|clientlist|getlegacyclients|ajax[a-z0-9_-]*|client\/index|client\/list)[^"']*)["']/gi,
    /["']sAjaxSource["']\s*:\s*["']([^"']+)["']/gi,
    /["']?ajax["']?\s*:\s*\{[^}]{0,400}?["']?url["']?\s*:\s*["']([^"']+)["']/gi,
    /\$\.post\(\s*["']([^"']+)["']/gi,
  ];
  for (const regex of patterns) {
    for (const match of rawHtml.matchAll(regex)) {
      const rawPath = (match[1] || "").trim().replace(/&amp;/gi, "&");
      if (!rawPath || rawPath.startsWith("#")) continue;
      try {
        const resolved = new URL(rawPath, base);
        if (resolved.protocol !== "https:") continue;
        if (resolved.origin !== base.origin) continue;
        if (!isSafeReadOnlyClientPath(resolved.pathname)) {
          continue;
        }
        const finalUrl = resolved.toString();
        const detectedMethod = detectDataTableMethodNearIndex(
          rawHtml,
          match.index ?? 0,
          match[0] || ""
        );
        const existing = byUrl.get(finalUrl);
        if (!existing || detectedMethod === "POST") {
          byUrl.set(finalUrl, { url: finalUrl, method: detectedMethod });
        }
      } catch {
        // Ignore malformed URLs
      }
    }
  }
  return Array.from(byUrl.values()).slice(0, 3);
}

export function extractClientDataTableAjaxUrls(
  rawHtml: string,
  baseUrl: string
): string[] {
  return extractClientDataTableAjaxRequests(rawHtml, baseUrl).map((spec) => spec.url);
}

export function extractMonitoringDataTableAjaxRequests(
  rawHtml: string,
  baseUrl: string
): DataTableAjaxRequestSpec[] {
  const byUrl = new Map<string, DataTableAjaxRequestSpec>();
  let base: URL;
  try {
    base = new URL(baseUrl);
  } catch {
    return [];
  }
  const patterns = [
    /["']?(?:ajax|url|sAjaxSource)["']?\s*:\s*["']([^"']*(?:macresellermonitoring|monitoring|getactive|getonline|onlineclient|loadmonitoring|ajax[a-z0-9_-]*)[^"']*)["']/gi,
    /["']sAjaxSource["']\s*:\s*["']([^"']+)["']/gi,
    /["']?ajax["']?\s*:\s*\{[^}]{0,400}?["']?url["']?\s*:\s*["']([^"']+)["']/gi,
    /\$\.post\(\s*["']([^"']+)["']/gi,
  ];
  for (const regex of patterns) {
    for (const match of rawHtml.matchAll(regex)) {
      const rawPath = (match[1] || "").trim().replace(/&amp;/gi, "&");
      if (!rawPath || rawPath.startsWith("#")) continue;
      try {
        const resolved = new URL(rawPath, base);
        if (resolved.protocol !== "https:") continue;
        if (resolved.origin !== base.origin) continue;
        if (!isSafeReadOnlyMonitoringPath(resolved.pathname)) {
          continue;
        }
        const finalUrl = resolved.toString();
        const detectedMethod = detectDataTableMethodNearIndex(
          rawHtml,
          match.index ?? 0,
          match[0] || ""
        );
        const existing = byUrl.get(finalUrl);
        if (!existing || detectedMethod === "POST") {
          byUrl.set(finalUrl, { url: finalUrl, method: detectedMethod });
        }
      } catch {
        // Ignore malformed URLs
      }
    }
  }
  return Array.from(byUrl.values()).slice(0, 3);
}

export function extractMonitoringDataTableAjaxUrls(
  rawHtml: string,
  baseUrl: string
): string[] {
  return extractMonitoringDataTableAjaxRequests(rawHtml, baseUrl).map((spec) => spec.url);
}

export interface MonitoringFilterParams {
  macResellerId?: string;
  server?: string;
  service?: string;
  status?: string;
}

/**
 * Validates that a numeric ASP.NET System.Int32 monitoring parameter is a strictly positive integer.
 * Rejects null, empty, zero, negatives, floats, and non-numeric strings.
 */
export function validatePositiveIntParam(raw: unknown): string | null {
  const s = String(raw ?? "").trim();
  if (!/^[1-9]\d{0,9}$/.test(s)) return null;
  const n = Number(s);
  if (!Number.isSafeInteger(n) || n <= 0 || n > 2_147_483_647) return null;
  return String(n);
}

/**
 * Extracts numeric monitoring filter IDs embedded in panel HTML/JS without inventing values.
 * Checks <select>, <input>, data-attributes, JS assignments, and query strings.
 */
export function extractMonitoringFilterParams(rawHtml: string): MonitoringFilterParams {
  const result: MonitoringFilterParams = {};
  const keys: Array<"macResellerId" | "server" | "service"> = ["macResellerId", "server", "service"];
  for (const key of keys) {
    const keyNamePattern =
      key === "macResellerId" ? "(?:macResellerId|mac_reseller_id)" : key;
    // 1. <select name|id="key">...<option selected value="123">...</select>
    const selectRe = new RegExp(
      `<select\\b[^>]*\\b(?:name|id)\\s*=\\s*["']${keyNamePattern}["'][^>]*>([\\s\\S]*?)<\\/select>`,
      "i"
    );
    const selectMatch = rawHtml.match(selectRe);
    if (selectMatch) {
      const selectBody = selectMatch[1] || "";
      const optSelectedFirst = selectBody.match(
        /<option\b[^>]*\bselected(?:\s*=\s*["']?selected["']?)?[^>]*\bvalue\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/i
      );
      const optValueFirst = selectBody.match(
        /<option\b[^>]*\bvalue\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))[^>]*\bselected(?:\s*=\s*["']?selected["']?)?/i
      );
      const hasExplicitSelected = Boolean(optSelectedFirst || optValueFirst);
      const rawSelectedVal =
        optSelectedFirst?.[1] ??
        optSelectedFirst?.[2] ??
        optSelectedFirst?.[3] ??
        optValueFirst?.[1] ??
        optValueFirst?.[2] ??
        optValueFirst?.[3];
      const selectedVal = validatePositiveIntParam(rawSelectedVal);
      if (selectedVal) {
        result[key] = selectedVal;
        continue;
      }
      // For optional filters (server/service), if the HTML explicitly selected "0" or "" ("All"),
      // do not override "All" with a narrow single option. Only macResellerId must be > 0.
      if (hasExplicitSelected && key !== "macResellerId") {
        continue;
      }
      // If ASP.NET MVC omitted the `selected` attribute for a single-reseller dropdown,
      // accept ONLY when strictly 1 unique positive integer <option> exists (never guess across >=2).
      const uniquePositiveOptions = new Set<string>();
      for (const optMatch of selectBody.matchAll(
        /<option\b[^>]*\bvalue\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/gi
      )) {
        const rawOptVal = optMatch[1] ?? optMatch[2] ?? optMatch[3] ?? "";
        const validOpt = validatePositiveIntParam(rawOptVal);
        if (validOpt) uniquePositiveOptions.add(validOpt);
      }
      if (uniquePositiveOptions.size === 1) {
        result[key] = Array.from(uniquePositiveOptions)[0];
        continue;
      }
    }
    // 2. <input name|id="key" value="123"> (either attribute order)
    const inputNameFirst = rawHtml.match(
      new RegExp(`<input\\b[^>]*\\b(?:name|id)\\s*=\\s*["']${keyNamePattern}["'][^>]*\\bvalue\\s*=\\s*["']?([^"'\s>]+)["']?`, "i")
    );
    const inputValFirst = rawHtml.match(
      new RegExp(`<input\\b[^>]*\\bvalue\\s*=\\s*["']?([^"'\s>]+)["']?[^>]*\\b(?:name|id)\\s*=\\s*["']${keyNamePattern}["']`, "i")
    );
    const inputRaw = inputNameFirst?.[1] || inputValFirst?.[1];
    if (inputRaw !== undefined) {
      const validInput = validatePositiveIntParam(inputRaw);
      if (validInput) {
        result[key] = validInput;
        continue;
      }
    }
    // 3. data-* attributes (e.g. data-mac-reseller-id="123", data-macresellerid="123")
    const kebab = key.replace(/([A-Z])/g, "-$1").toLowerCase();
    const dataAttrMatch = rawHtml.match(
      new RegExp(`data-(?:${kebab}|${key.toLowerCase()})\\s*=\\s*["']?([^"'\s>]+)["']?`, "i")
    );
    if (dataAttrMatch?.[1]) {
      const validAttr = validatePositiveIntParam(dataAttrMatch[1]);
      if (validAttr) {
        result[key] = validAttr;
        continue;
      }
    }
    // 4. Query string, JSON, or JS property/assignment (?macResellerId=27, "macResellerId": "27", macResellerId: 27)
    const jsOrQueryMatches = rawHtml.matchAll(
      new RegExp(`(?:[?&"'\\s(,;]|^)${keyNamePattern}["']?\\s*[:=]\\s*["']?(\\d+)\\b`, "gi")
    );
    for (const jsOrQueryMatch of jsOrQueryMatches) {
      const validJs = validatePositiveIntParam(jsOrQueryMatch[1]);
      if (validJs) {
        result[key] = validJs;
        break;
      }
    }
  }

  // Extract explicit status option from <select id|name="status"> when present (e.g. "0" or "" for All)
  const statusSelectMatch = rawHtml.match(
    /<select\b[^>]*\b(?:name|id)\s*=\s*["']status["'][^>]*>([\s\S]*?)<\/select>/i
  );
  if (statusSelectMatch) {
    const body = statusSelectMatch[1] || "";
    const optSelFirst = body.match(
      /<option\b[^>]*\bselected(?:\s*=\s*["']?selected["']?)?[^>]*\bvalue\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/i
    );
    const optValFirst = body.match(
      /<option\b[^>]*\bvalue\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))[^>]*\bselected(?:\s*=\s*["']?selected["']?)?/i
    );
    const selectedRaw =
      optSelFirst?.[1] ??
      optSelFirst?.[2] ??
      optSelFirst?.[3] ??
      optValFirst?.[1] ??
      optValFirst?.[2] ??
      optValFirst?.[3];
    if (selectedRaw !== undefined && /^[0-9]{0,4}$/.test(selectedRaw.trim())) {
      result.status = selectedRaw.trim();
    } else {
      const allOpt = body.match(
        /<option\b[^>]*\bvalue\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))[^>]*>\s*(?:all|--\s*all\s*--|--\s*select\s*--)\s*<\/option>/i
      );
      const allRaw = allOpt?.[1] ?? allOpt?.[2] ?? allOpt?.[3];
      if (allRaw !== undefined && /^[0-9]{0,4}$/.test(allRaw.trim())) {
        result.status = allRaw.trim();
      }
    }
  }
  return result;
}

/**
 * Merges monitoring filter params across multiple authenticated session HTML responses
 * in priority order (first valid value wins). Never invents fallback IDs.
 */
export function extractMonitoringFilterParamsFromSources(
  htmlPages: string[]
): MonitoringFilterParams {
  const merged: MonitoringFilterParams = {};
  for (const html of htmlPages) {
    if (!html) continue;
    const found = extractMonitoringFilterParams(html);
    if (!merged.macResellerId && found.macResellerId) merged.macResellerId = found.macResellerId;
    if (!merged.server && found.server) merged.server = found.server;
    if (!merged.service && found.service) merged.service = found.service;
    if (merged.status === undefined && found.status !== undefined) merged.status = found.status;
    if (merged.macResellerId && merged.server && merged.service && merged.status !== undefined) break;
  }
  return merged;
}

/**
 * Passively scans already-fetched authenticated panel HTML bodies for read-only
 * endpoint discovery (Billing paths, SignalR hubs, Ping/Traffic action templates,
 * and livetraffic references) without issuing unverified HTTP calls or emitting PII.
 */
export function discoverReadOnlyPanelEndpoints(htmlPages: string[]): PanelEndpointDiscovery {
  const billingPaths = new Set<string>();
  const signalRHubs = new Set<string>();
  const signalRScripts = new Set<string>();
  const pingTemplates = new Set<string>();
  const trafficTemplates = new Set<string>();
  let signalRDetected = false;
  let liveTrafficHostReferenced = false;

  const sanitizeRoute = (raw: string): string =>
    raw.split("?")[0].split("#")[0].replace(/\s+/g, "").slice(0, 100);

  for (const html of htmlPages) {
    if (!html) continue;
    if (/livetraffic\.ispdigital\.cloud/i.test(html)) {
      liveTrafficHostReferenced = true;
    }
    if (/signalr|hubconnection|\$\.connection\./i.test(html)) {
      signalRDetected = true;
    }
    for (const m of html.matchAll(/["'](\/(?:BillPayment|Billing|MACResellerBill|ClientBill|Invoice)[A-Za-z0-9_\/]{0,80})["'?]/gi)) {
      billingPaths.add(sanitizeRoute(m[1]));
    }
    for (const m of html.matchAll(/["']([^"']*signalr[^"']{0,80})["']/gi)) {
      const val = sanitizeRoute(m[1]);
      if (val.endsWith(".js") || val.includes("/signalr")) signalRScripts.add(val);
    }
    for (const m of html.matchAll(/(?:withUrl|\$\.connection\.url|hubUrl)\s*\(?\s*["']([^"']{2,100})["']/gi)) {
      signalRHubs.add(sanitizeRoute(m[1]));
    }
    for (const m of html.matchAll(/["'](\/MACResellerMonitoring\/[A-Za-z0-9_\/]*ping[A-Za-z0-9_\/]{0,60})["'?]/gi)) {
      pingTemplates.add(sanitizeRoute(m[1]));
    }
    for (const m of html.matchAll(/["'](\/MACResellerMonitoring\/[A-Za-z0-9_\/]*(?:traffic|bandwidth|graph|rate)[A-Za-z0-9_\/]{0,60})["'?]/gi)) {
      trafficTemplates.add(sanitizeRoute(m[1]));
    }
  }

  return {
    billingPathsDetected: Array.from(billingPaths).sort().slice(0, 15),
    signalRDetected,
    signalRHubPaths: Array.from(signalRHubs).sort().slice(0, 10),
    signalRScriptRefs: Array.from(signalRScripts).sort().slice(0, 10),
    pingActionTemplates: Array.from(pingTemplates).sort().slice(0, 10),
    trafficActionTemplates: Array.from(trafficTemplates).sort().slice(0, 10),
    liveTrafficHostReferenced,
  };
}

export function extractMonitoringPaginationUrls(
  html: string,
  baseUrl: string,
  basePath: string
): string[] {
  const urls = new Set<string>();
  const baseOrigin = new URL(baseUrl).origin;
  const hrefMatches = html.matchAll(/<a\b[^>]*\bhref\s*=\s*["']([^"']+)["'][^>]*>/gi);
  for (const match of hrefMatches) {
    const rawHref = (match[1] || "").trim().replace(/&amp;/gi, "&");
    if (!rawHref || rawHref.startsWith("#") || rawHref.toLowerCase().startsWith("javascript:")) {
      continue;
    }
    try {
      const resolved = new URL(rawHref, `${baseUrl}${basePath}`);
      if (resolved.origin !== baseOrigin) continue;
      if (resolved.protocol !== "https:") continue;
      if (!isSafeReadOnlyMonitoringPath(resolved.pathname)) continue;
      const hasPaginationParam =
        resolved.searchParams.has("page") ||
        resolved.searchParams.has("Page") ||
        resolved.searchParams.has("p") ||
        resolved.searchParams.has("start") ||
        resolved.searchParams.has("offset");
      if (!hasPaginationParam) continue;
      resolved.hash = "";
      urls.add(resolved.toString());
    } catch {
      // Ignore malformed hrefs
    }
  }
  return Array.from(urls);
}
