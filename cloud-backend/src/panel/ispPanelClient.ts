import { assertSafePanelUrl } from "../crypto/vault";

export interface PanelCredentials {
  panelUrl: string;
  username: string;
  password: string;
  apiKey?: string;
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
  connectionStatus: "ACTIVE" | "DUE" | "SUSPENDED" | "UNKNOWN";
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
  observedAtMs: number;
}

export type PanelAuthFailureCode =
  | "AUTH_SUCCESS"
  | "INVALID_CREDENTIALS"
  | "LOGIN_FORM_MISMATCH"
  | "CSRF_VALIDATION_FAILED"
  | "SESSION_COOKIE_FAILED"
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

export interface PanelSyncSnapshot {
  normalizedBaseUrl: string;
  fetchedAtMs: number;
  subscribers: PanelSubscriberRow[];
  monitoringByKey: Record<string, PanelMonitoringRow>;
  monitoringComplete: boolean;
  monitoringError?: string;
  monitoringPagesFetched: number;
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
    const cookieHeader = jar.toHeader();
    if (cookieHeader) {
      reqHeaders.Cookie = cookieHeader;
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

    jar.absorbFromResponse(res);

    if (res.status >= 300 && res.status < 400) {
      const location = res.headers.get("location");
      if (!location) {
        const body = await res.text();
        return { finalUrl: currentUrl, status: res.status, body, redirectHops };
      }
      const nextUrl = new URL(location, currentUrl).toString();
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

export function parseTableRows(html: string): string[][] {
  const rows: string[][] = [];
  const trMatches = html.matchAll(/<tr\b[^>]*>([\s\S]*?)<\/tr>/gi);
  for (const tr of trMatches) {
    const rowHtml = tr[1];
    const cells: string[] = [];
    const tdMatches = rowHtml.matchAll(/<(?:td|th)\b[^>]*>([\s\S]*?)<\/(?:td|th)>/gi);
    for (const cell of tdMatches) {
      cells.push(stripTags(cell[1]));
    }
    if (cells.length >= 3) {
      rows.push(cells);
    }
  }
  return rows;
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

export function extractSubscribersFromHtml(html: string): PanelSubscriberRow[] {
  const selectedTableHtml = selectPanelTableHtml(html, "tblMACResellerClients");
  const tableRows = parseTableRows(selectedTableHtml);
  if (tableRows.length < 2) return [];

  // Fail closed: never guess column positions when the panel's table schema is unknown.
  const header = tableRows[0].map(normalizeTableHeader);
  const idIdx = findHeaderIndex(header, [
    "useridip", "pppoeid", "username", "userid", "idip",
  ]);
  const clientCodeIdx = findHeaderIndex(header, ["ccode", "clientcode"]);
  const nameIdx = findHeaderIndex(header, ["customername", "clientname", "name"]);
  if (idIdx < 0 || nameIdx < 0) return [];

  const phoneIdx = findHeaderIndex(header, ["phone", "mobile", "mobilenumber", "contact"]);
  const pkgIdx = findHeaderIndex(header, ["package", "packagename", "packagespeed", "plan"]);
  const billIdx = findHeaderIndex(header, ["monthlybill", "mbill", "bill", "fee"]);
  const connectionTypeIdx = findHeaderIndex(header, ["connectiontype", "conntype"]);
  const subZoneIdx = findHeaderIndex(header, ["subzone", "subarea"]);
  const boxIdx = findHeaderIndex(header, ["box", "boxname"]);
  const macAddressIdx = findHeaderIndex(header, ["macaddress", "macadrs", "mac"]);
  const dueIdx = findHeaderIndex(header, ["due", "dueamount", "balance", "outstanding"]);
  const statusIdx = findHeaderIndex(header, ["clientstatus", "bstatus", "status", "state"]);
  const zoneIdx = findHeaderIndex(header, ["zone", "area"]);
  const connectionDateIdx = findHeaderIndex(header, ["connectiondate", "joindate", "registrationdate", "installdate", "createddate"]);
  const addressIdx = findHeaderIndex(header, ["streetaddress", "fulladdress", "customeraddress", "installationaddress", "address"]);

  const rawTableRows = Array.from(selectedTableHtml.matchAll(/<tr\b[^>]*>([\s\S]*?)<\/tr>/gi));
  const seen = new Set<string>();
  const out: PanelSubscriberRow[] = [];

  for (let rowIndex = 1; rowIndex < tableRows.length; rowIndex += 1) {
    const row = tableRows[rowIndex];
    const rawId = (row[idIdx] || "").trim();
    const key = normalizeSubscriberKey(rawId);
    if (!key || key.length < 2 || seen.has(key)) continue;
    seen.add(key);

    const rawStatus = statusIdx >= 0 ? (row[statusIdx] || "").trim() : "";
    const statusLower = rawStatus.toLowerCase();
    const dueBdt = dueIdx >= 0 ? parseMoneyBdt(row[dueIdx] || "0") : 0;
    const connStatus: "ACTIVE" | "DUE" | "SUSPENDED" | "UNKNOWN" =
      statusLower.includes("suspend") ||
      statusLower.includes("inactive") ||
      statusLower.includes("disable") ||
      statusLower.includes("expire")
        ? "SUSPENDED"
        : dueBdt > 0
        ? "DUE"
        : /^(active|enabled|connected)$/i.test(rawStatus)
        ? "ACTIVE"
        : "UNKNOWN";

    const rawRowHtml = rawTableRows[rowIndex]?.[1] || "";
    const detailsHref = rawRowHtml.match(/href\s*=\s*["\']([^"\']*\/MACResellerClient\/Details\/(\d+)[^"\']*)["\']/i);
    out.push({
      subscriberKey: key,
      subscriberId: rawId.slice(0, 40),
      clientCode: clientCodeIdx >= 0 ? (row[clientCodeIdx] || "").trim().slice(0, 40) : "",
      ...(detailsHref?.[2] ? { panelCustomerId: detailsHref[2] } : {}),
      customerName: (row[nameIdx] || rawId).slice(0, 80) || rawId,
      phoneNumber: phoneIdx >= 0 ? (row[phoneIdx] || "").replace(/[^0-9+]/g, "").slice(0, 20) : "",
      packageName: pkgIdx >= 0 ? (row[pkgIdx] || "").slice(0, 60) : "",
      monthlyFeeBdt: billIdx >= 0 ? parseMoneyBdt(row[billIdx] || "0") : 0,
      dueAmountBdt: dueBdt,
      billingCycle: "",
      connectionStatus: connStatus,
      rawPanelStatus: rawStatus.slice(0, 40),
      zoneArea: zoneIdx >= 0 ? (row[zoneIdx] || "").slice(0, 60) : "",
      subZoneBox: [
        subZoneIdx >= 0 ? (row[subZoneIdx] || "").trim() : "",
        boxIdx >= 0 ? (row[boxIdx] || "").trim() : "",
      ].filter(Boolean).join(" / ").slice(0, 120),
      connectionType: connectionTypeIdx >= 0 ? (row[connectionTypeIdx] || "").slice(0, 40) : "",
      ipAddress: "",
      macAddress: macAddressIdx >= 0 ? (row[macAddressIdx] || "").slice(0, 40) : "",
      connectionDate: connectionDateIdx >= 0 ? (row[connectionDateIdx] || "").trim().slice(0, 48) : "",
      address: addressIdx >= 0 ? (row[addressIdx] || "").trim().slice(0, 180) : "",
    });
  }

  return out;
}

export function extractMonitoringFromHtml(
  html: string,
  observedAtMs: number = Date.now()
): Record<string, PanelMonitoringRow> {
  const tableRows = parseTableRows(selectPanelTableHtml(html, ["adminOnlineClientMonitoringList", "example"]));
  if (tableRows.length < 2) return {};

  // Resolve semantic column names only. Unknown layouts must not become fabricated monitoring data.
  const header = tableRows[0].map(normalizeTableHeader);
  const idIdx = findHeaderIndex(header, [
    "userid", "useridip", "pppoeid", "username", "user", "idip", "clientcode", "clientname", "name",
  ]);
  if (idIdx < 0) return {};

  const ipIdx = findHeaderIndex(header, ["ipaddress", "ip", "address"]);
  const macIdx = findHeaderIndex(header, ["callerid", "mac", "macaddress"]);
  const uptimeIdx = findHeaderIndex(header, ["uptime", "duration"]);
  const rxIdx = findHeaderIndex(header, ["rxrate", "download", "downloadrate"]);
  const txIdx = findHeaderIndex(header, ["txrate", "upload", "uploadrate"]);
  const rxTotalIdx = findHeaderIndex(header, ["rxtotal", "downtotal"]);
  const txTotalIdx = findHeaderIndex(header, ["txtotal", "uptotal"]);
  const pingIdx = findHeaderIndex(header, ["ping", "latency"]);
  const statusIdx = findHeaderIndex(header, ["monitoringstatus", "connectionstatus", "status", "state"]);
  const serverIdx = findHeaderIndex(header, ["servername", "server"]);

  const out: Record<string, PanelMonitoringRow> = {};
  for (const row of tableRows.slice(1)) {
    const rawId = (row[idIdx] || "").trim();
    const key = normalizeSubscriberKey(rawId);
    if (!key || key.length < 2) continue;

    const statusRaw = statusIdx >= 0 && row[statusIdx] ? row[statusIdx].trim() : "";
    const classification = classifyMonitoringStatus(statusRaw);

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
      nasInterface: serverIdx >= 0 ? (row[serverIdx] || "").slice(0, 80) : "",
      pingDetails: pingIdx >= 0 ? (row[pingIdx] || "").slice(0, 120) : "",
      observedAtMs,
    };
  }
  return out;
}

export class IspPanelClient {
  private async authenticateJar(creds: PanelCredentials): Promise<{
    baseUrl: string;
    jar: SimpleCookieJar;
    diagnostics: Partial<PanelVerificationDiagnostics>;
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

    if (jar.getCookieNames().length === 0) {
      throw new PanelDiagnosticError(
        "SESSION_COOKIE_FAILED",
        "Session/Cookie Failed",
        "SESSION_COOKIE_CHECK",
        "ISP Panel login did not issue any session cookie.",
        diagnostics
      );
    }

    return { baseUrl, jar, diagnostics };
  }

  private async fetchClientAndMonitoringPages(
    baseUrl: string,
    jar: SimpleCookieJar,
    diagnostics: Partial<PanelVerificationDiagnostics>
  ): Promise<{
    clientsHtml: string;
    monitoringHtml: string;
    monitoringHtmlPages: string[];
    monitoringComplete: boolean;
    monitoringError: string;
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

    const monitoringHtmlPages: string[] = [];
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
      monitoringHtmlPages.push(monitoringPage.body);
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
            monitoringHtmlPages.push(extraPage.body);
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

    return {
      clientsHtml: clientsPage.body,
      monitoringHtml: monitoringHtmlPages[0] || "",
      monitoringHtmlPages,
      monitoringComplete,
      monitoringError,
      diagnostics: fullDiagnostics,
    };
  }

  async verifyAndProbe(creds: PanelCredentials): Promise<PanelVerificationResult> {
    const { baseUrl, jar, diagnostics } = await this.authenticateJar(creds);
    const {
      clientsHtml,
      monitoringHtmlPages,
      monitoringComplete,
      diagnostics: fullDiag,
    } = await this.fetchClientAndMonitoringPages(baseUrl, jar, diagnostics);

    const subscribers = extractSubscribersFromHtml(clientsHtml);
    const now = Date.now();
    const monitoring: Record<string, PanelMonitoringRow> = {};
    for (const pageHtml of monitoringHtmlPages) {
      Object.assign(monitoring, extractMonitoringFromHtml(pageHtml, now));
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

  async fetchFullSnapshot(creds: PanelCredentials): Promise<PanelSyncSnapshot> {
    const { baseUrl, jar, diagnostics } = await this.authenticateJar(creds);
    const {
      clientsHtml,
      monitoringHtmlPages,
      monitoringComplete,
      monitoringError,
    } = await this.fetchClientAndMonitoringPages(baseUrl, jar, diagnostics);

    const now = Date.now();
    const monitoringByKey: Record<string, PanelMonitoringRow> = {};
    for (const pageHtml of monitoringHtmlPages) {
      Object.assign(monitoringByKey, extractMonitoringFromHtml(pageHtml, now));
    }
    return {
      normalizedBaseUrl: baseUrl,
      fetchedAtMs: now,
      subscribers: extractSubscribersFromHtml(clientsHtml),
      monitoringByKey,
      monitoringComplete,
      monitoringError: monitoringError || undefined,
      monitoringPagesFetched: monitoringHtmlPages.length,
    };
  }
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
      if (!resolved.pathname.toLowerCase().startsWith("/macresellermonitoring")) continue;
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
