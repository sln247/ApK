import type { BrowserContext, Page } from "playwright";
import { assertAllowedNavigation, hashRecords } from "./browserEngine.js";
import { parseRocketClientListPage } from "./clientListAdapter.js";
import type { PageExtraction, RegisteredPanelPage, StructuredRecord } from "./contracts.js";

export interface PageMonitorCallbacks {
  onSnapshot(result: PageExtraction): Promise<void>;
  onPageError(pageId: string, errorCode: string): Promise<void>;
}

export interface PageMonitorOptions {
  authorizedOrigin: string;
  defaultIntervalMs: number;
  callbacks: PageMonitorCallbacks;
  /** Absolute task-lease expiry. Monitoring must stop when this timestamp is reached. */
  leaseExpiresAtMs: number;
  maxPages?: number;
}

const MIN_INTERVAL_MS = 15_000;
const MAX_INTERVAL_MS = 60 * 60 * 1000;

export function leaseBoundedRefreshDelay(intervalMs: number, leaseExpiresAtMs: number, nowMs = Date.now()): number {
  if (!Number.isFinite(intervalMs) || !Number.isSafeInteger(leaseExpiresAtMs) || !Number.isFinite(nowMs)) {
    throw new Error("Invalid page-monitor lease timing.");
  }
  return Math.max(0, Math.min(intervalMs, leaseExpiresAtMs - nowMs));
}

async function waitUntilUseful(page: Page): Promise<void> {
  await page.waitForLoadState("domcontentloaded", { timeout: 20_000 });
  await page.locator("body").waitFor({ state: "visible", timeout: 10_000 });
  await page.waitForFunction(() => {
    const body = document.body;
    return Boolean(body && (body.innerText.trim().length > 0 ||
      document.querySelector("table,[role='grid'],form")));
  }, undefined, { timeout: 15_000 }).catch(() => undefined);
}

async function readTableRecords(page: Page): Promise<StructuredRecord[]> {
  return page.evaluate(() => {
    const result: StructuredRecord[] = [];
    for (const table of Array.from(document.querySelectorAll("table"))) {
      const headers = Array.from(table.querySelectorAll("thead th"))
        .map((node) => (node.textContent || "").trim());
      for (const tr of Array.from(table.querySelectorAll("tbody tr"))) {
        const cells = Array.from(tr.querySelectorAll("th,td"))
          .map((node) => (node.textContent || "").trim());
        if (!cells.some(Boolean)) continue;
        const fields: Record<string, string | number | boolean | null> = {};
        cells.forEach((value, index) => {\n          const header = headers[index] || `column_${index + 1}`;\n          if (!/(password|passwd|secret|token|credential|api.?key)/i.test(header)) fields[header] = value;\n        });
        const child = tr.querySelector("[data-id],[data-key]");
        const stable = tr.getAttribute("data-id") || tr.getAttribute("data-key") ||
          child?.getAttribute("data-id") || child?.getAttribute("data-key");
        const idIndex = headers.findIndex((header) =>
          /^(id|client\s*(id|code)|subscriber\s*(id|code)|customer\s*id|account\s*id)$/i.test(header));
        const key = String(stable || (idIndex >= 0 ? cells[idIndex] : "") || "");
        if (key) result.push({ recordKey: key, fields });
      }
    }
    return result;
  });
}

async function readRocketClientList(page: Page) {
  const dom = await page.evaluate(() => {
    const table = document.querySelector<HTMLTableElement>("#tblMACResellerClients");
    if (!table) return null;
    const headers = Array.from(table.querySelectorAll("thead th")).map((node) => (node.textContent || "").trim());
    const rows = Array.from(table.querySelectorAll("tbody tr")).map((tr) =>
      Array.from(tr.querySelectorAll("th,td")).map((node) => (node.textContent || "").trim()));
    const info = document.querySelector(".dataTables_info,[id$='_info']");
    const paginationLinks = Array.from(document.querySelectorAll(".dataTables_paginate a,[aria-label*='page' i]"))
      .map((node) => (node as HTMLAnchorElement).href).filter(Boolean);
    return { tableId: table.id, headers, rows, infoText: info?.textContent || "", paginationLinks };
  });
  return dom ? parseRocketClientListPage(dom) : null;
}

export function classifyRecords(previous: StructuredRecord[], next: StructuredRecord[]) {
  const before = new Map(previous.map((record) => [record.recordKey, record]));
  const after = new Map(next.map((record) => [record.recordKey, record]));
  const added: StructuredRecord[] = [];
  const modified: StructuredRecord[] = [];
  const unchanged: StructuredRecord[] = [];
  for (const record of next) {
    const old = before.get(record.recordKey);
    if (!old) added.push(record);
    else if (JSON.stringify(old.fields) !== JSON.stringify(record.fields)) modified.push(record);
    else unchanged.push(record);
  }
  const missing = [...before.keys()].filter((key) => !after.has(key));
  return { added, modified, unchanged, missing };
}

export class PageMonitor {
  private readonly pages = new Map<string, Page>();
  private readonly timers = new Map<string, ReturnType<typeof setTimeout>>();
  private readonly previous = new Map<string, StructuredRecord[]>();
  private stopped = false;

  constructor(private readonly context: BrowserContext, private readonly options: PageMonitorOptions) {}

  async start(registry: RegisteredPanelPage[]): Promise<void> {
    if (!Number.isSafeInteger(this.options.leaseExpiresAtMs) || this.options.leaseExpiresAtMs <= Date.now()) {
      throw new Error("Page monitor lease is missing or expired.");
    }
    const maxPages = this.options.maxPages ?? 40;
    const enabled = registry.filter((entry) => entry.enabled);
    if (enabled.length > maxPages) throw new Error("Registered page limit exceeded.");
    for (const item of enabled) {
      if (this.stopped || Date.now() >= this.options.leaseExpiresAtMs) {
        await this.stop();
        break;
      }
      const target = assertAllowedNavigation(item.url, this.options.authorizedOrigin);
      const interval = item.refreshIntervalMs || this.options.defaultIntervalMs;
      if (!Number.isFinite(interval) || interval < MIN_INTERVAL_MS || interval > MAX_INTERVAL_MS) {
        throw new Error("Page refresh interval is outside allowed bounds.");
      }
      const page = await this.context.newPage();
      this.pages.set(item.pageId, page);
      await page.goto(target.toString(), { waitUntil: "domcontentloaded", timeout: 30_000 });
      await this.collect(item, page);
      this.schedule(item, interval);
    }
  }

  getOpenPageIds(): string[] { return [...this.pages.keys()]; }

  private schedule(item: RegisteredPanelPage, interval: number): void {
    if (this.stopped) return;
    const delayMs = leaseBoundedRefreshDelay(interval, this.options.leaseExpiresAtMs);
    if (delayMs <= 0) {
      void this.stop();
      return;
    }
    const timer = setTimeout(async () => {
      if (Date.now() >= this.options.leaseExpiresAtMs) {
        await this.stop();
        return;
      }
      const page = this.pages.get(item.pageId);
      if (!page || this.stopped) return;
      try {
        await page.reload({ waitUntil: "domcontentloaded", timeout: 30_000 });
        await this.collect(item, page);
      } catch (error) {
        await this.options.callbacks.onPageError(item.pageId,
          error instanceof Error ? error.name : "PAGE_REFRESH_FAILED");
      } finally {
        this.schedule(item, interval);
      }
    }, delayMs);
    this.timers.set(item.pageId, timer);
  }

  private async collect(item: RegisteredPanelPage, page: Page): Promise<void> {
    if (Date.now() >= this.options.leaseExpiresAtMs) {
      await this.stop();
      return;
    }
    await waitUntilUseful(page);
    if (Date.now() >= this.options.leaseExpiresAtMs) {
      await this.stop();
      return;
    }
    const url = assertAllowedNavigation(page.url(), this.options.authorizedOrigin).toString();
    const title = await page.title();
    const authRequired = await page.locator('input[type="password"]').count() > 0;
    const clientList = authRequired ? null : await readRocketClientList(page);
    const records = authRequired ? [] : clientList?.recognized ? clientList.records : await readTableRecords(page);
    const unique = new Set(records.map((record) => record.recordKey));
    const structurallyValid = records.length > 0 && unique.size === records.length;
    const complete = false; // A page-specific adapter must prove pagination/completeness.
    const collectedAtMs = Date.now();
    const previousRecords = this.previous.get(item.pageId) || [];
    const changes = classifyRecords(previousRecords, records);
    const result: PageExtraction = {
      pageId: item.pageId, canonicalUrl: url, pageTitle: title, collectedAtMs,
      schemaVersion: 1, canonicalHash: hashRecords(records), records,
      changes: {
        addedKeys: changes.added.map((record) => record.recordKey),
        modifiedKeys: changes.modified.map((record) => record.recordKey),
        unchangedKeys: changes.unchanged.map((record) => record.recordKey),
        missingKeys: changes.missing
      },
      diagnostics: {
        pageId: item.pageId,
        state: authRequired ? "AUTH_REQUIRED" : "INCOMPLETE",
        url, title, collectedAtMs, complete,
        expectedCount: clientList?.expectedTotal ?? records.length, extractedCount: records.length,
        reason: authRequired ? "Session expired; authentication required." :
          clientList?.recognized ? clientList.reason :
          structurallyValid ? "Generic DOM extraction cannot establish full page completeness." :
          "No stable-ID table records or duplicate record keys; page-specific adapter required."
      }
    };
    if (!authRequired && structurallyValid) this.previous.set(item.pageId, records);
    await this.options.callbacks.onSnapshot(result);
  }

  async stop(): Promise<void> {
    this.stopped = true;
    for (const timer of this.timers.values()) clearTimeout(timer);
    this.timers.clear();
    for (const page of this.pages.values()) await page.close().catch(() => undefined);
    this.pages.clear();
  }
}
