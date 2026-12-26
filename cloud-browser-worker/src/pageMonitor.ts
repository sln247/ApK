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
        cells.forEach((value, index) => {
          const header = headers[index] || `column_${index + 1}`;
          if (!/(password|passwd|secret|token|credential|api.?key)/i.test(header)) fields[header] = value;
        });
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

function safeClientPaginationTarget(rawUrl: string, currentUrl: string, authorizedOrigin: string): string | null {
  const raw = rawUrl.trim();
  if (!raw || raw.startsWith("#") || /^javascript:/i.test(raw)) return null;
  try {
    const target = assertAllowedNavigation(raw, authorizedOrigin);
    const current = new URL(currentUrl);
    if (target.pathname !== current.pathname) return null;
    if (!["page", "Page", "p", "start", "offset", "pageIndex", "pageindex"].some((key) => target.searchParams.has(key))) {
      return null;
    }
    target.hash = "";
    return target.toString();
  } catch {
    return null;
  }
}

async function readRocketClientListAcrossPages(
  firstPage: Page,
  authorizedOrigin: string,
  leaseExpiresAtMs: number,
  maxPages = 40
) {
  const first = await readRocketClientList(firstPage);
  if (!first?.recognized) return first;
  const records = new Map(first.records.map((record) => [record.recordKey, record]));
  const visited = new Set<string>([firstPage.url()]);
  const queue: string[] = [];
  const firstDomLinks = await firstPage.evaluate(() =>
    Array.from(document.querySelectorAll(".dataTables_paginate a,[aria-label*='page' i]"))
      .map((node) => ({
        raw: (node as HTMLAnchorElement).getAttribute("href") || "",
        absolute: (node as HTMLAnchorElement).href
      }))
      .filter((link) => link.raw && link.raw !== "#" && !/^javascript:/i.test(link.raw))
      .map((link) => link.absolute)
  );
  queue.push(...firstDomLinks);
  let expectedTotal = first.expectedTotal;
  let pagesFetched = 1;
  let attempts = 0;
  let hasPagination = first.hasPagination;
  let totalMismatch = false;
  let fetchFailed = false;
  let truncated = false;
  while (queue.length > 0) {
    if (Date.now() >= leaseExpiresAtMs) break;
    const rawUrl = queue.shift()!;
    const target = safeClientPaginationTarget(rawUrl, firstPage.url(), authorizedOrigin);
    if (!target) {
      fetchFailed = true;
      continue;
    }
    if (visited.has(target)) continue;
    visited.add(target);
    if (attempts >= Math.min(40, maxPages)) {
      truncated = true;
      break;
    }
    attempts += 1;
    const child = await firstPage.context().newPage();
    try {
      await child.goto(target, { waitUntil: "domcontentloaded", timeout: 20_000 });
      await waitUntilUseful(child);
      if (Date.now() >= leaseExpiresAtMs) break;
      const parsed = await readRocketClientList(child);
      if (!parsed?.recognized) {
        fetchFailed = true;
        continue;
      }
      pagesFetched += 1;
      hasPagination = hasPagination || parsed.hasPagination;
      if (expectedTotal === null) expectedTotal = parsed.expectedTotal;
      else if (parsed.expectedTotal !== null && parsed.expectedTotal !== expectedTotal) totalMismatch = true;
      for (const record of parsed.records) {
        const previous = records.get(record.recordKey);
        if (!previous) records.set(record.recordKey, record);
        else if (JSON.stringify(previous.fields) !== JSON.stringify(record.fields)) totalMismatch = true;
      }
      const links = await child.evaluate(() =>
        Array.from(document.querySelectorAll(".dataTables_paginate a,[aria-label*='page' i]"))
          .map((node) => ({
            raw: (node as HTMLAnchorElement).getAttribute("href") || "",
            absolute: (node as HTMLAnchorElement).href
          }))
          .filter((link) => link.raw && link.raw !== "#" && !/^javascript:/i.test(link.raw))
          .map((link) => link.absolute)
      );
      queue.push(...links);
    } catch {
      fetchFailed = true;
    } finally {
      await child.close().catch(() => undefined);
    }
  }
  // DataTables AJAX pagination often uses href="#" and redraws the same table in place.
  // Drive only its visible Next control; never synthesize endpoint URLs or replay unknown requests.
  let ajaxPagesFetched = 0;
  while (pagesFetched < Math.min(40, maxPages) && Date.now() < leaseExpiresAtMs) {
    const nextState = await firstPage.evaluate(() => {
      const selectors = [
        ".dataTables_paginate .paginate_button.next",
        ".dataTables_paginate a.next",
        ".dataTables_paginate button.next",
        ".dataTables_paginate [aria-label='Next']"
      ];
      const next = selectors.map((selector) => document.querySelector<HTMLElement>(selector)).find(Boolean);
      if (!next) return { available: false, info: "", body: "" };
      const disabled = next.hasAttribute("disabled") ||
        next.getAttribute("aria-disabled") === "true" ||
        next.classList.contains("disabled") ||
        next.classList.contains("paginate_button_disabled");
      return {
        available: !disabled,
        info: document.querySelector(".dataTables_info,[id$='_info']")?.textContent?.trim() || "",
        body: document.querySelector("#tblMACResellerClients tbody")?.textContent?.trim() || ""
      };
    });
    if (!nextState.available) break;
    try {
      const next = firstPage.locator(
        ".dataTables_paginate .paginate_button.next:not(.disabled), .dataTables_paginate a.next:not(.disabled), .dataTables_paginate button.next:not(.disabled), .dataTables_paginate [aria-label='Next']:not([aria-disabled='true'])"
      ).first();
      await next.click({ timeout: 5_000 });
      await firstPage.waitForFunction((previous: { info: string; body: string }) => {
        const info = document.querySelector(".dataTables_info,[id$='_info']")?.textContent?.trim() || "";
        const body = document.querySelector("#tblMACResellerClients tbody")?.textContent?.trim() || "";
        return info !== previous.info || body !== previous.body;
      }, { info: nextState.info, body: nextState.body }, { timeout: 15_000 });
      if (Date.now() >= leaseExpiresAtMs) {
        truncated = true;
        break;
      }
      const parsed = await readRocketClientList(firstPage);
      if (!parsed?.recognized) {
        fetchFailed = true;
        break;
      }
      ajaxPagesFetched += 1;
      pagesFetched += 1;
      hasPagination = true;
      if (expectedTotal === null) expectedTotal = parsed.expectedTotal;
      else if (parsed.expectedTotal !== null && parsed.expectedTotal !== expectedTotal) totalMismatch = true;
      for (const record of parsed.records) {
        const previous = records.get(record.recordKey);
        if (!previous) records.set(record.recordKey, record);
        else if (JSON.stringify(previous.fields) !== JSON.stringify(record.fields)) totalMismatch = true;
      }
    } catch {
      fetchFailed = true;
      break;
    }
  }
  if (pagesFetched >= Math.min(40, maxPages)) {
    const hasNext = await firstPage.evaluate(() => {
      const next = document.querySelector<HTMLElement>(
        ".dataTables_paginate .paginate_button.next,.dataTables_paginate a.next,.dataTables_paginate button.next,.dataTables_paginate [aria-label='Next']"
      );
      return Boolean(next && !next.hasAttribute("disabled") &&
        next.getAttribute("aria-disabled") !== "true" &&
        !next.classList.contains("disabled") &&
        !next.classList.contains("paginate_button_disabled"));
    });
    if (hasNext) truncated = true;
  }
  if (Date.now() >= leaseExpiresAtMs && queue.length > 0) truncated = true;
  const uniqueRecords = [...records.values()];
  const reason = [
    `Collected ${uniqueRecords.length} unique rows across ${pagesFetched} rendered page(s)`,
    expectedTotal === null ? "panel expected total unavailable" : `panel expected total ${expectedTotal}`,
    truncated ? "pagination stopped at the page/lease bound" : "",
    fetchFailed ? "one or more pagination pages could not be verified" : "",
    totalMismatch ? "page totals or duplicate-row contents conflicted" : "",
    ajaxPagesFetched > 0 ? `traversed ${ajaxPagesFetched} DataTables AJAX page(s) through the visible Next control` : "DataTables AJAX pagination was not confirmed/traversed",
    "authoritative completeness remains unproven"
  ].filter(Boolean).join("; ") + ".";
  return {
    ...first,
    records: uniqueRecords,
    expectedTotal,
    observedPageCount: pagesFetched,
    hasPagination,
    complete: false as const,
    reason
  };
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
    const clientList = authRequired ? null : await readRocketClientListAcrossPages(
      page, this.options.authorizedOrigin, this.options.leaseExpiresAtMs, this.options.maxPages ?? 40
    );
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
