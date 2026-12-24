import test from "node:test";
import assert from "node:assert/strict";
import { classifyRecords, leaseBoundedRefreshDelay } from "./pageMonitor.js";
import { assertAllowedNavigation, canonicalJson, hashRecords, normalizeOrigin } from "./browserEngine.js";

test("canonical JSON sorts object keys and hash is stable", () => {
  assert.equal(canonicalJson({ b: 2, a: 1 }), canonicalJson({ a: 1, b: 2 }));
  const rows = [{ recordKey: "C-1", fields: { name: "A", fee: 500 } }];
  assert.equal(hashRecords(rows), hashRecords(rows));
});

test("record comparison identifies added, modified, unchanged and missing", () => {
  const previous = [
    { recordKey: "1", fields: { name: "Old" } },
    { recordKey: "2", fields: { name: "Same" } },
    { recordKey: "3", fields: { name: "Removed" } }
  ];
  const next = [
    { recordKey: "1", fields: { name: "Changed" } },
    { recordKey: "2", fields: { name: "Same" } },
    { recordKey: "4", fields: { name: "New" } }
  ];
  const result = classifyRecords(previous, next);
  assert.deepEqual(result.added.map(x => x.recordKey), ["4"]);
  assert.deepEqual(result.modified.map(x => x.recordKey), ["1"]);
  assert.deepEqual(result.unchanged.map(x => x.recordKey), ["2"]);
  assert.deepEqual(result.missing, ["3"]);
});

test("navigation is limited to the exact HTTPS panel origin", () => {
  const origin = normalizeOrigin("https://panel.example.com/login");
  assert.equal(assertAllowedNavigation("/Clients", origin).href, "https://panel.example.com/Clients");
  assert.throws(() => assertAllowedNavigation("https://evil.example/path", origin));
  assert.throws(() => normalizeOrigin("http://panel.example.com"));
});

test("page refresh is bounded by the short-lived task lease", () => {
  assert.equal(leaseBoundedRefreshDelay(60_000, 1_030_000, 1_000_000), 30_000);
  assert.equal(leaseBoundedRefreshDelay(15_000, 1_060_000, 1_000_000), 15_000);
  assert.equal(leaseBoundedRefreshDelay(15_000, 999_000, 1_000_000), 0);
  assert.throws(() => leaseBoundedRefreshDelay(Number.NaN, 1_030_000, 1_000_000));
});
