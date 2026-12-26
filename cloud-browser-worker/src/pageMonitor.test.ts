import test from "node:test";
import assert from "node:assert/strict";
import { classifyRecords, leaseBoundedRefreshDelay } from "./pageMonitor.js";
import { assertAllowedNavigation, canonicalJson, hashRecords, normalizeOrigin } from "./browserEngine.js";
import { parseRocketClientListPage } from "./clientListAdapter.js";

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

test("Rocket Client List adapter recognizes the known table and maps stable subscriber IDs", () => {
  const result = parseRocketClientListPage({
    tableId: "tblMACResellerClients",
    headers: ["", "C.Code", "ID/IP", "Password", "Client Name", "Mobile", "Package/Speed", "M.Bill", "B.Status"],
    rows: [
      ["", "CC-01", "rocket.user01", "", "Synthetic Customer", "01700000000", "20 Mbps", "650", "Active"],
      ["", "CC-02", "rocket.user02", "", "Second Customer", "01700000001", "10 Mbps", "500", "Active"]
    ],
    infoText: "Showing 1 to 2 of 52 entries",
    paginationLinks: ["https://panel.example.com/MACResellerClient/Index?page=2"]
  });
  assert.equal(result.recognized, true);
  assert.equal(result.records.length, 2);
  assert.equal(result.records[0].recordKey, "rocket.user01");
  assert.equal(result.records[0].fields["Client Name"], "Synthetic Customer");
  assert.equal(result.expectedTotal, 52);
  assert.equal(result.hasPagination, true);
  assert.equal(result.complete, false);
  assert.match(result.reason, /all-page traversal/);
});

test("Rocket Client List adapter fails closed on wrong table or missing identity headers", () => {
  const wrongTable = parseRocketClientListPage({
    tableId: "otherTable", headers: ["ID/IP", "Client Name"], rows: [["u1", "Name"]]
  });
  assert.equal(wrongTable.recognized, false);
  assert.equal(wrongTable.records.length, 0);
  const missingId = parseRocketClientListPage({
    tableId: "tblMACResellerClients", headers: ["Client Name", "Mobile"], rows: [["Name", "01700000000"]]
  });
  assert.equal(missingId.recognized, false);
  assert.equal(missingId.complete, false);
});

test("DataTables start offsets are not counted as distinct page numbers", () => {
  const result = parseRocketClientListPage({
    tableId: "tblMACResellerClients",
    headers: ["ID/IP", "Client Name"],
    rows: [["u1", "Synthetic"]],
    infoText: "Showing 1 to 1 of 52 entries",
    paginationLinks: [
      "https://panel.example.com/MACResellerClient/Index?iDisplayStart=25",
      "https://panel.example.com/MACResellerClient/Index?iDisplayStart=50"
    ]
  });
  assert.equal(result.observedPageCount, 0);
  assert.equal(result.hasPagination, true);
  assert.equal(result.complete, false);
});
