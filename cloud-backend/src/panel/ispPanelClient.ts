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
  customerName: string;
  phoneNumber: string;
  packageName: string;
  monthlyFeeBdt: number;
  dueAmountBdt: number;
  billingCycle: string;
  connectionStatus: "ACTIVE" | "DUE" | "SUSPENDED";
  rawPanelStatus: string;
  zoneArea: string;
  subZoneBox: string;
  connectionType: string;
  ipAddress: string;
  macAddress: string;
}

export interface PanelMonitoringRow {
  subscriberKey: string;
  subscriberId: string;
  activeOnline: boolean;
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

export interface PanelVerificationResult {
  authenticated: boolean;
  normalizedBaseUrl: string;
  clientCount: number;
  onlineCount: number;
  message: string;
}

export interface PanelSyncSnapshot {
  normalizedBaseUrl: string;
  fetchedAtMs: number;
  subscribers: PanelSubscriberRow[];
  monitoringByKey: Record<string, PanelMonitoringRow>;
}

const REQUEST_TIMEOUT_MS = 20_000;
const MAX_REDIRECTS = 6;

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

function isLoginPageLocation(urlStr: string): boolean {
  const lower = urlStr.toLowerCase();
  return (
    lower.includes("/account/login") ||
    lower.includes("/account/logon") ||
    lower.includes("/auth/login") ||
    lower.includes("returnurl=")
  );
}

function looksLikeLoginHtml(html: string): boolean {
  const lower = html.toLowerCase();
  return (
    (lower.includes('name="username"') || lower.includes('id="username"')) &&
    lower.includes('type="password"') &&
    lower.includes("/account/login")
  );
}

function extractRequestVerificationToken(html: string): string {
  const match =
    html.match(/name=["']__RequestVerificationToken["'][^>]*value=["']([^"']+)["']/i) ||
    html.match(/value=["']([^"']+)["'][^>]*name=["']__RequestVerificationToken["']/i);
  return match?.[1] || "";
}

function extractFormAction(html: string): string | null {
  const match = html.match(/<form[^>]*action=["']([^"']+)["']/i);
  return match?.[1] || null;
}

class SimpleCookieJar {
  private readonly cookies = new Map<string, string>();

  absorbFromResponse(res: Response): void {
    const headersAny = res.headers as unknown as {
      getSetCookie?: () => string[];
      raw?: () => Record<string, string[]>;
    };
    const setCookies: string[] =
      typeof headersAny.getSetCookie === "function"
        ? headersAny.getSetCookie()
        : res.headers.get("set-cookie")
        ? [res.headers.get("set-cookie") as string]
        : [];

    for (const raw of setCookies) {
      const firstPair = raw.split(";")[0]?.trim();
      if (!firstPair) continue;
      const eqIdx = firstPair.indexOf("=");
      if (eqIdx <= 0) continue;
      const name = firstPair.slice(0, eqIdx).trim();
      const val = firstPair.slice(eqIdx + 1).trim();
      if (name) {
        this.cookies.set(name, val);
      }
    }
  }

  toHeader(): string {
    return Array.from(this.cookies.entries())
      .map(([k, v]) => `${k}=${v}`)
      .join("; ");
  }
}

async function fetchWithCookies(
  url: string,
  jar: SimpleCookieJar,
  init: RequestInit = {}
): Promise<{ finalUrl: string; status: number; body: string }> {
  let currentUrl = url;
  let currentMethod = (init.method || "GET").toUpperCase();
  let currentBody = init.body;
  let currentHeaders: Record<string, string> = {
    "User-Agent": "RocketCloudConnect/1.0",
    Accept: "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8",
    ...((init.headers as Record<string, string>) || {}),
  };

  for (let hop = 0; hop <= MAX_REDIRECTS; hop += 1) {
    assertSafePanelUrl(currentUrl);
    const cookieHeader = jar.toHeader();
    if (cookieHeader) {
      currentHeaders.Cookie = cookieHeader;
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
    let res: Response;
    try {
      res = await fetch(currentUrl, {
        method: currentMethod,
        headers: currentHeaders,
        body: currentMethod === "POST" ? currentBody : undefined,
        redirect: "manual",
        signal: controller.signal,
      });
    } finally {
      clearTimeout(timer);
    }

    jar.absorbFromResponse(res);

    if (res.status >= 300 && res.status < 400) {
      const location = res.headers.get("location");
      if (!location) break;
      const nextUrl = new URL(location, currentUrl).toString();
      currentUrl = nextUrl;
      currentMethod = "GET";
      currentBody = undefined;
      delete currentHeaders["Content-Type"];
      continue;
    }

    const body = await res.text();
    return { finalUrl: currentUrl, status: res.status, body };
  }

  throw new Error(`Exceeded redirect limit while contacting ${url}`);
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

export function extractSubscribersFromHtml(html: string): PanelSubscriberRow[] {
  const tableRows = parseTableRows(html);
  if (tableRows.length === 0) return [];

  const header = tableRows[0].map((h) => h.toLowerCase());
  const hasHeader =
    header.some((h) => h.includes("id") || h.includes("pppoe") || h.includes("client")) &&
    header.some((h) => h.includes("name") || h.includes("package") || h.includes("status"));

  const dataRows = hasHeader ? tableRows.slice(1) : tableRows;
  const idx = (pred: (h: string) => boolean, fallback: number): number => {
    if (!hasHeader) return fallback;
    const found = header.findIndex(pred);
    return found >= 0 ? found : fallback;
  };

  const idIdx = idx((h) => h.includes("id/ip") || h.includes("pppoe") || h.includes("username"), 1);
  const nameIdx = idx((h) => h.includes("customer") || h.includes("client name") || h === "name", 2);
  const phoneIdx = idx((h) => h.includes("phone") || h.includes("mobile") || h.includes("contact"), 3);
  const pkgIdx = idx((h) => h.includes("package") || h.includes("plan"), 4);
  const billIdx = idx((h) => h.includes("monthly") || h.includes("bill") || h.includes("fee"), 5);
  const dueIdx = idx((h) => h.includes("due") || h.includes("balance"), 6);
  const statusIdx = idx((h) => h.includes("status") || h.includes("state"), 7);
  const zoneIdx = idx((h) => h === "zone" || h.includes("area"), -1);

  const seen = new Set<string>();
  const out: PanelSubscriberRow[] = [];

  for (const row of dataRows) {
    const rawId = (row[idIdx] || row[0] || "").trim();
    const key = normalizeSubscriberKey(rawId);
    if (!key || key.length < 2 || seen.has(key)) continue;
    seen.add(key);

    const rawStatus = (row[statusIdx] || "Active").trim();
    const statusLower = rawStatus.toLowerCase();
    const dueBdt = parseMoneyBdt(row[dueIdx] || "0");
    const connStatus: "ACTIVE" | "DUE" | "SUSPENDED" =
      statusLower.includes("suspend") ||
      statusLower.includes("inactive") ||
      statusLower.includes("disable") ||
      statusLower.includes("expire")
        ? "SUSPENDED"
        : dueBdt > 0
        ? "DUE"
        : "ACTIVE";

    out.push({
      subscriberKey: key,
      subscriberId: rawId.slice(0, 40),
      customerName: (row[nameIdx] || rawId).slice(0, 80) || rawId,
      phoneNumber: (row[phoneIdx] || "").replace(/[^0-9+]/g, "").slice(0, 20),
      packageName: (row[pkgIdx] || "Rocket Fiber Broadband").slice(0, 60) || "Rocket Fiber Broadband",
      monthlyFeeBdt: parseMoneyBdt(row[billIdx] || "0"),
      dueAmountBdt: dueBdt,
      billingCycle: "Monthly • Due 10th",
      connectionStatus: connStatus,
      rawPanelStatus: rawStatus.slice(0, 40),
      zoneArea: zoneIdx >= 0 ? (row[zoneIdx] || "").slice(0, 60) : "",
      subZoneBox: "",
      connectionType: "PPPoE",
      ipAddress: "",
      macAddress: "",
    });
  }

  return out;
}

export function extractMonitoringFromHtml(
  html: string,
  observedAtMs: number = Date.now()
): Record<string, PanelMonitoringRow> {
  const tableRows = parseTableRows(html);
  if (tableRows.length === 0) return {};

  const header = tableRows[0].map((h) => h.toLowerCase());
  const hasHeader =
    header.some((h) => h.includes("user") || h.includes("pppoe") || h.includes("client") || h.includes("id")) &&
    header.some((h) => h.includes("uptime") || h.includes("rx") || h.includes("traffic") || h.includes("ip"));

  const dataRows = hasHeader ? tableRows.slice(1) : tableRows;
  const idx = (pred: (h: string) => boolean, fallback: number): number => {
    if (!hasHeader) return fallback;
    const found = header.findIndex(pred);
    return found >= 0 ? found : fallback;
  };

  const idIdx = idx((h) => h.includes("id/ip") || h.includes("pppoe") || h.includes("username") || h.includes("name"), 1);
  const ipIdx = idx((h) => h.includes("ip address") || h === "ip" || h.includes("address"), 2);
  const macIdx = idx((h) => h.includes("caller") || h.includes("mac"), 3);
  const uptimeIdx = idx((h) => h.includes("uptime") || h.includes("duration"), 4);
  const rxIdx = idx((h) => h.includes("rx rate") || h.includes("download"), 5);
  const txIdx = idx((h) => h.includes("tx rate") || h.includes("upload"), 6);
  const rxTotalIdx = idx((h) => h.includes("rx total") || h.includes("down total"), -1);
  const txTotalIdx = idx((h) => h.includes("tx total") || h.includes("up total"), -1);
  const pingIdx = idx((h) => h.includes("ping") || h.includes("latency"), -1);

  const out: Record<string, PanelMonitoringRow> = {};
  for (const row of dataRows) {
    const rawId = (row[idIdx] || "").trim();
    const key = normalizeSubscriberKey(rawId);
    if (!key || key.length < 2) continue;

    out[key] = {
      subscriberKey: key,
      subscriberId: rawId.slice(0, 40),
      activeOnline: true,
      liveIp: (row[ipIdx] || "").slice(0, 64),
      uptime: (row[uptimeIdx] || "").slice(0, 40),
      callerIdMac: (row[macIdx] || "").slice(0, 40),
      rxRate: (row[rxIdx] || "").slice(0, 32),
      txRate: (row[txIdx] || "").slice(0, 32),
      rxTotal: rxTotalIdx >= 0 ? (row[rxTotalIdx] || "").slice(0, 32) : "",
      txTotal: txTotalIdx >= 0 ? (row[txTotalIdx] || "").slice(0, 32) : "",
      nasInterface: "",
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
  }> {
    const parsed = assertSafePanelUrl(creds.panelUrl);
    const baseUrl = `${parsed.protocol}//${parsed.host}`;
    const jar = new SimpleCookieJar();
    const loginUrl = `${baseUrl}/Account/Login`;

    const loginPage = await fetchWithCookies(loginUrl, jar);
    const verificationToken = extractRequestVerificationToken(loginPage.body);
    const formAction = extractFormAction(loginPage.body);
    const postUrl = formAction
      ? new URL(formAction, loginPage.finalUrl).toString()
      : loginUrl;

    const form = new URLSearchParams();
    if (verificationToken) {
      form.set("__RequestVerificationToken", verificationToken);
    }
    form.set("Username", creds.username.trim());
    form.set("UserName", creds.username.trim());
    form.set("Password", creds.password);
    form.set("RememberMe", "true");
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

    const postRes = await fetchWithCookies(postUrl, jar, {
      method: "POST",
      headers,
      body: form.toString(),
    });

    if (
      postRes.status >= 400 ||
      isLoginPageLocation(postRes.finalUrl) ||
      looksLikeLoginHtml(postRes.body)
    ) {
      throw new Error(
        "ISP Panel rejected credentials (authentication did not reach dashboard)."
      );
    }

    return { baseUrl, jar };
  }

  async verifyAndProbe(creds: PanelCredentials): Promise<PanelVerificationResult> {
    const { baseUrl, jar } = await this.authenticateJar(creds);
    const clientsPage = await fetchWithCookies(
      `${baseUrl}/MACResellerClient/Index`,
      jar
    );
    if (
      isLoginPageLocation(clientsPage.finalUrl) ||
      looksLikeLoginHtml(clientsPage.body)
    ) {
      throw new Error("ISP Panel session expired before reading client directory.");
    }
    const monitoringPage = await fetchWithCookies(
      `${baseUrl}/MACResellerMonitoring/Index`,
      jar
    );
    const subscribers = extractSubscribersFromHtml(clientsPage.body);
    const monitoring = extractMonitoringFromHtml(monitoringPage.body);

    return {
      authenticated: true,
      normalizedBaseUrl: baseUrl,
      clientCount: subscribers.length,
      onlineCount: Object.keys(monitoring).length,
      message: `Authenticated to ${baseUrl} (${subscribers.length} subscribers, ${Object.keys(monitoring).length} online).`,
    };
  }

  async fetchFullSnapshot(creds: PanelCredentials): Promise<PanelSyncSnapshot> {
    const { baseUrl, jar } = await this.authenticateJar(creds);
    const clientsPage = await fetchWithCookies(
      `${baseUrl}/MACResellerClient/Index`,
      jar
    );
    if (
      isLoginPageLocation(clientsPage.finalUrl) ||
      looksLikeLoginHtml(clientsPage.body)
    ) {
      throw new Error("ISP Panel authentication required.");
    }
    const monitoringPage = await fetchWithCookies(
      `${baseUrl}/MACResellerMonitoring/Index`,
      jar
    );
    const now = Date.now();
    return {
      normalizedBaseUrl: baseUrl,
      fetchedAtMs: now,
      subscribers: extractSubscribersFromHtml(clientsPage.body),
      monitoringByKey: extractMonitoringFromHtml(monitoringPage.body, now),
    };
  }
}
