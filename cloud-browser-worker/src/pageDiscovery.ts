import type { Page } from "playwright";
import { assertAllowedNavigation } from "./browserEngine.js";
import type { RegisteredPanelPage } from "./contracts.js";

const BLOCKED_PATH = /(?:logout|logoff|delete|remove|destroy|create|addnew|edit|update|save|submit|payment|billing\/pay|password|changepassword|reset)/i;

export async function discoverReadOnlyPages(
  menuPage: Page,
  authorizedOrigin: string,
  defaultRefreshIntervalMs: number
): Promise<RegisteredPanelPage[]> {
  const links = await menuPage.evaluate(() => Array.from(document.querySelectorAll("a[href]"))
    .map((anchor) => ({
      href: (anchor as HTMLAnchorElement).href,
      title: (anchor.textContent || anchor.getAttribute("title") || "").trim()
    }))
    .filter((link) => link.href && link.title));
  const pages = new Map<string, RegisteredPanelPage>();
  for (const link of links) {
    try {
      const target = assertAllowedNavigation(link.href, authorizedOrigin);
      if (BLOCKED_PATH.test(target.pathname) || BLOCKED_PATH.test(target.search)) continue;
      if (target.pathname === "/" || target.pathname.length < 2) continue;
      const normalizedUrl = target.toString();
      const pageId = target.pathname.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "").slice(0, 80);
      if (!pageId || pages.has(pageId)) continue;
      pages.set(pageId, {
        pageId, title: link.title.slice(0, 120), url: normalizedUrl,
        refreshIntervalMs: defaultRefreshIntervalMs, enabled: true
      });
    } catch {
      // External, malformed and non-HTTPS links are not registered.
    }
  }
  return [...pages.values()];
}
