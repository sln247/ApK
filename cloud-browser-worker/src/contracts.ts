export type PageState = "REGISTERED" | "OPEN" | "LOADING" | "READY" | "AUTH_REQUIRED" | "INCOMPLETE" | "FAILED";

export interface RegisteredPanelPage {
  pageId: string;
  title: string;
  url: string;
  refreshIntervalMs: number;
  enabled: boolean;
  lastRefreshAtMs?: number;
  nextRefreshAtMs?: number;
  lastSuccessfulHash?: string;
}

export interface PageDiagnostics {
  pageId: string;
  state: PageState;
  url: string;
  title: string;
  collectedAtMs: number;
  complete: boolean;
  expectedCount: number;
  extractedCount: number;
  reason: string;
}

export interface StructuredRecord {
  recordKey: string;
  fields: Record<string, string | number | boolean | null>;
}

export interface PageChangeSummary {
  addedKeys: string[];
  modifiedKeys: string[];
  unchangedKeys: string[];
  missingKeys: string[];
}

export interface PageExtraction {
  pageId: string;
  canonicalUrl: string;
  pageTitle: string;
  collectedAtMs: number;
  schemaVersion: 1;
  canonicalHash: string;
  diagnostics: PageDiagnostics;
  records: StructuredRecord[];
  changes?: PageChangeSummary;
}

export interface BrowserTask {
  protocolVersion: 1;
  taskId: string;
  panelId: string;
  authorizedOrigin: string;
  issuedAtMs: number;
  expiresAtMs: number;
  pageIntervalMs: number;
  pages: RegisteredPanelPage[];
}
