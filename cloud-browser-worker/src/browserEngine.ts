import { createHash } from "node:crypto";
import { assertPublicHostResolution } from "./networkGuard.js";
import { chromium, type Browser, type BrowserContext, type Page } from "playwright";
import type { BrowserTask, PageExtraction, RegisteredPanelPage, StructuredRecord } from "./contracts.js";

const MAX_PAGES = 40;
const MAX_INTERVAL_MS = 60 * 60 * 1000;
const MIN_INTERVAL_MS = 15_000;

export function normalizeOrigin(raw: string): string {
  const parsed = new URL(raw);
  if (parsed.protocol !== "https:") throw new Error("Only HTTPS panel origins are allowed.");
  if (parsed.username || parsed.password) throw new Error("Credentials are forbidden in panel URLs.");
  return parsed.origin;
}

export function assertAllowedNavigation(raw: string, origin: string): URL {
  const target = new URL(raw, origin);
  if (target.origin !== origin) throw new Error("Navigation outside the authorized panel origin was blocked.");
  if (target.protocol !== "https:") throw new Error("Non-HTTPS navigation was blocked.");
  if (target.username || target.password) throw new Error("Credential-bearing navigation was blocked.");
  return target;
}

export function canonicalJson(value: unknown): string {
  if (Array.isArray(value)) return `[${value.map(canonicalJson).join(",")}]`;
  if (value && typeof value === "object") {
    const obj = value as Record<string, unknown>;
    return `{${Object.keys(obj).sort().map((key) => `${JSON.stringify(key)}:${canonicalJson(obj[key])}`).join(",")}}`;
  }
  return JSON.stringify(value) ?? "null";
}

export function hashRecords(records: StructuredRecord[]): string {
  return createHash("sha256").update(canonicalJson(records)).digest("hex");
}

function validateTask(task: BrowserTask): string {
  if (task.protocolVersion !== 1 || !task.taskId || !task.panelId) throw new Error("Invalid browser task contract.");
  if (Date.now() > task.expiresAtMs || task.expiresAtMs <= task.issuedAtMs) throw new Error("Browser task lease expired.");
  const origin = normalizeOrigin(task.authorizedOrigin);
  if (!Array.isArray(task.pages) || task.pages.length > MAX_PAGES) throw new Error("Invalid page registry size.");
  for (const page of task.pages) {
    if (!page.pageId || !page.enabled) continue;
    assertAllowedNavigation(page.url, origin);
    const interval = page.refreshIntervalMs || task.pageIntervalMs;
    if (!Number.isFinite(interval) || interval < MIN_INTERVAL_MS || interval > MAX_INTERVAL_MS) {
      throw new Error("Page refresh interval is outside allowed bounds.");
    }
  }
  return origin;
}

export async function launchPanelBrowser(authorizedOrigin: string): Promise<{ browser: Browser; context: BrowserContext }> {
  const browser = await chromium.launch({ headless: true, args: ["--no-sandbox"] });
  const origin = normalizeOrigin(authorizedOrigin);
  const context = await browser.newContext({ ignoreHTTPSErrors: false });
  await context.route("**/*", async (route) => {
    const requestUrl = route.request().url();
    try {
      const parsed = new URL(requestUrl);
      if (parsed.protocol === "data:" || parsed.protocol === "blob:") return route.continue();
      if (parsed.protocol !== "https:" || parsed.origin !== origin) return route.abort("blockedbyclient");
      await assertPublicHostResolution(parsed.hostname);
      return route.continue();
    } catch {
      return route.abort("blockedbyclient");
    }
  });
  return { browser, context };
}

async function waitForRenderedContent(page: Page): Promise<void> {
  await page.waitForLoadState("domcontentloaded", { timeout: 20_000 });
  await page.locator("body").waitFor({ state: "visible", timeout: 10_000 });
  await page.waitForFunction(() => {
    const body = document.body;
    return Boolean(body && (body.innerText.trim().length > 0 || document.querySelector("table,[role='grid'],form")));
  }, undefined, { timeout: 15_000 }).catch(() => undefined);
}

async function extractDomRecords(page: Page): Promise<StructuredRecord[]> {
  return page.evaluate(() => {
    const tables = Array.from(document.querySelectorAll("table"));
    const rows: StructuredRecord[] = [];
    for (const table of tables) {
      const headers = Array.from(table.querySelectorAll("thead th")).map((th) => (th.textContent || "").trim());
      const bodyRows = Array.from(table.querySelectorAll("tbody tr"));
      for (const [index, tr] of bodyRows.entries()) {
        const cells = Array.from(tr.querySelectorAll("th,td")).map((cell) => (cell.textContent || "").trim());
        if (!cells.some(Boolean)) continue;
        const fields: Record<string, string | number | boolean | null> = {};
        cells.forEach((value, i) => {
          const header = (headers[i] || "").trim();
          // Never collect credential-like columns, including in generic fallback tables.
          if (!header || /(password|passwd|secret|token|credential|api.?key)/i.test(header)) return;
          fields[header] = value;
        });
        const stable = tr.getAttribute("data-id") || tr.getAttribute("data-key") ||
          tr.querySelector("[data-id],[data-key]")?.getAttribute("data-id") ||
          tr.querySelector("[data-id],[data-key]")?.getAttribute("data-key");
        const idHeaderIndex = headers.findIndex((header) =>
          /^(id|client\s*(id|code)|subscriber\s*(id|code)|customer\s*id|account\s*id)$/i.test(header)
        );
        const explicitId = idHeaderIndex >= 0 ? cells[idHeaderIndex] : "";
        const recordKey = String(stable || explicitId || "");
        if (recordKey) rows.push({ recordKey, fields });
      }
    }
    return rows;
  });
}

export async function collectRegisteredPages(task: BrowserTask): Promise<PageExtraction[]> {
  const origin = validateTask(task);
  const { browser, context } = await launchPanelBrowser(origin);
  const opened = new Map<string, Page>();
  const output: PageExtraction[] = [];
  try {
    for (const item of task.pages.filter((p) => p.enabled)) {
      const target = assertAllowedNavigation(item.url, origin);
      const page = await context.newPage();
      opened.set(item.pageId, page);
      await page.goto(target.toString(), { waitUntil: "domcontentloaded", timeout: 30_000 });
      await waitForRenderedContent(page);
      const finalUrl = assertAllowedNavigation(page.url(), origin).toString();
      const title = await page.title();
      const loginForm = await page.locator('input[type="password"]').count();
      if (loginForm > 0) {
        output.push({
          pageId: item.pageId, canonicalUrl: finalUrl, pageTitle: title, collectedAtMs: Date.now(),
          schemaVersion: 1, canonicalHash: hashRecords([]), records: [],
          diagnostics: { pageId: item.pageId, state: "AUTH_REQUIRED", url: finalUrl, title,
            collectedAtMs: Date.now(), complete: false, expectedCount: 0, extractedCount: 0,
            reason: "Authentication page detected; extraction rejected." }
        });
        continue;
      }
      const records = await extractDomRecords(page);
      const unique = new Set(records.map((r) => r.recordKey));
      const structurallyValid = records.length > 0 && unique.size === records.length;
      // Generic DOM table extraction cannot prove pagination or page-specific completeness.
      // It must never authorize an authoritative snapshot by itself.
      const complete = false;
      const collectedAtMs = Date.now();
      output.push({
        pageId: item.pageId, canonicalUrl: finalUrl, pageTitle: title, collectedAtMs,
        schemaVersion: 1, canonicalHash: hashRecords(records), records,
        diagnostics: { pageId: item.pageId, state: complete ? "READY" : "INCOMPLETE",
          url: finalUrl, title, collectedAtMs, complete, expectedCount: records.length,
          extractedCount: records.length, reason: structurallyValid
            ? "Page-specific pagination/completeness validation is required before this result can be authoritative."
            : "No stable-ID table records or duplicate record keys; page-specific parser required." }
      });
    }
    return output;
  } finally {
    for (const page of opened.values()) await page.close().catch(() => undefined);
    await context.close().catch(() => undefined);
    await browser.close().catch(() => undefined);
  }
}
