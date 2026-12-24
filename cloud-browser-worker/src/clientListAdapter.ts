export interface ClientListDomPage {
  tableId: string;
  headers: string[];
  rows: string[][];
  infoText?: string;
  paginationLinks?: string[];
}

export interface ClientListPageResult {
  recognized: boolean;
  records: Array<{ recordKey: string; fields: Record<string, string | number | boolean | null> }>;
  expectedTotal: number | null;
  currentPage: number | null;
  observedPageCount: number;
  hasPagination: boolean;
  complete: false;
  reason: string;
}

function normalize(value: string): string {
  return value.toLowerCase().replace(/[^a-z0-9]/g, "");
}

function headerIndex(headers: string[], aliases: string[]): number {
  const normalized = headers.map(normalize);
  for (const alias of aliases) {
    const index = normalized.indexOf(normalize(alias));
    if (index >= 0) return index;
  }
  return -1;
}

function positiveInteger(value: string | undefined): number | null {
  if (!value) return null;
  const parsed = Number(value.replace(/,/g, ""));
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : null;
}

/**
 * Conservative adapter for the known SoftifyBD Client List table.
 * One rendered page is diagnostic evidence only. It never claims full pagination.
 */
export function parseRocketClientListPage(input: ClientListDomPage): ClientListPageResult {
  const expectedTotalMatch = (input.infoText || "").match(/(?:of|from)\s+([\d,]+)\s+(?:entries|records|clients)/i);
  const expectedTotal = positiveInteger(expectedTotalMatch?.[1]);
  const idIndex = headerIndex(input.headers, ["ID/IP", "UserIDIP", "User ID", "PPPoE ID"]);
  const nameIndex = headerIndex(input.headers, ["Client Name", "Name"]);
  const tableRecognized = input.tableId === "tblMACResellerClients";
  const recognized = tableRecognized && idIndex >= 0 && nameIndex >= 0;
  const records: ClientListPageResult["records"] = [];
  const seen = new Set<string>();
  if (recognized) {
    for (const row of input.rows) {
      const recordKey = (row[idIndex] || "").trim();
      if (!recordKey || seen.has(recordKey)) continue;
      seen.add(recordKey);
      const fields: Record<string, string> = {};
      for (let i = 0; i < input.headers.length; i += 1) {
        const header = input.headers[i]?.trim();
        if (header && !/(password|passwd|secret|token|credential|api.?key)/i.test(header)) fields[header] = (row[i] || "").trim();
      }
      records.push({ recordKey, fields });
    }
  }
  const links = input.paginationLinks || [];
  const pageNumbers = links.flatMap((href) => {
    try {
      const url = new URL(href, "https://panel.invalid");
      return ["page", "p", "iDisplayStart"].flatMap((key) => {
        const raw = url.searchParams.get(key);
        const parsed = raw === null ? null : Number(raw);
        return parsed !== null && Number.isSafeInteger(parsed) && parsed >= 0 ? [parsed] : [];
      });
    } catch { return []; }
  });
  const observedPageCount = new Set(pageNumbers).size;
  return {
    recognized,
    records,
    expectedTotal,
    currentPage: null,
    observedPageCount,
    hasPagination: links.length > 0,
    complete: false,
    reason: !recognized
      ? "Known Client List table/header signature not found."
      : expectedTotal === null
        ? "Client List page recognized, but authoritative expected total and all-page traversal are not proven."
        : `Rendered page contains ${records.length} unique rows of ${expectedTotal} expected; all-page traversal and server-side total reconciliation are not proven.`
  };
}
