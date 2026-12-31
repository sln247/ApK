"use strict";

/**
 * Local End-to-End HTTP Integration Tests (Cloud Backend -> Mock ISP Panel -> Android Contracts).
 *
 * Uses an ephemeral 127.0.0.1 HTTP Express server + ephemeral 127.0.0.1 mock ASP.NET MVC ISP Panel
 * (52 paginated subscribers via POST /MACResellerClient/AjaxCustomerList + MacResellerMonitorAjax).
 * Production SSRF guards (`assertSafePanelUrl`) remain 100% untouched; only this test harness
 * redirects `globalThis.fetch` requests targeting `https://rocketinternet.ispdigital.cloud`
 * to the local ephemeral mock HTTP server.
 */

const test = require("node:test");
const assert = require("node:assert/strict");
const http = require("node:http");
const crypto = require("node:crypto");
const { execFileSync } = require("node:child_process");
const path = require("node:path");

const { createCloudConnectApp } = require("../dist/api/server");
const { IspPanelClient } = require("../dist/panel/ispPanelClient");
const { syncHealth } = require("../dist/sync/syncHealth");
const { runLiveProbe } = require("../scripts/verify-live-isp");

const MOCK_PANEL_ORIGIN = "https://rocketinternet.ispdigital.cloud";
const TEST_MASTER_KEY = crypto.randomBytes(32).toString("hex");
const TEST_ADMIN_UID = "admin_e2e_1";
const TEST_ADMIN_EMAIL = "admin@rocketisp.test";
const TEST_TOKEN = "e2e-valid-admin-token";
const SECRET_PANEL_PASSWORD = "SuperSecretPanelPass#9876";

function createMemoryFirestore(initialDocs = {}) {
  const store = new Map(Object.entries(initialDocs));

  const docRef = (docPath) => ({
    id: docPath.split("/").pop(),
    path: docPath,
    collection: (sub) => colRef(`${docPath}/${sub}`),
    async get() {
      const data = store.get(docPath);
      return {
        id: docPath.split("/").pop(),
        exists: data !== undefined,
        data: () => (data ? { ...data } : undefined),
        get: (field) => (data ? data[field] : undefined),
      };
    },
    async set(data, opts) {
      if (opts && opts.merge && store.has(docPath)) {
        store.set(docPath, { ...store.get(docPath), ...data });
      } else {
        store.set(docPath, { ...data });
      }
    },
    async update(data) {
      if (!store.has(docPath)) {
        throw new Error(`Missing document at ${docPath}`);
      }
      store.set(docPath, { ...store.get(docPath), ...data });
    },
    async delete() {
      store.delete(docPath);
    },
  });

  const colRef = (colPath) => {
    const queryDocs = (filters = []) => {
      const prefix = `${colPath}/`;
      const out = [];
      for (const [k, v] of store.entries()) {
        if (!k.startsWith(prefix)) continue;
        const remainder = k.slice(prefix.length);
        if (remainder.includes("/")) continue;
        const matches = filters.every(([field, op, val]) => op === "==" && v[field] === val);
        if (matches) {
          out.push({
            id: remainder,
            ref: docRef(k),
            data: () => ({ ...v }),
            get: (field) => v[field],
          });
        }
      }
      return { docs: out, size: out.length, empty: out.length === 0 };
    };
    return {
      doc: (id) => docRef(`${colPath}/${id}`),
      where: (field, op, val) => ({ async get() { return queryDocs([[field, op, val]]); } }),
      orderBy: (field, dir = "asc") => ({
        limit: (max) => ({
          async get() {
            const res = queryDocs([]);
            res.docs.sort((a, b) =>
              dir === "desc"
                ? Number(b.get(field) || 0) - Number(a.get(field) || 0)
                : Number(a.get(field) || 0) - Number(b.get(field) || 0)
            );
            res.docs = res.docs.slice(0, max);
            res.size = res.docs.length;
            res.empty = res.size === 0;
            return res;
          },
        }),
      }),
      async get() { return queryDocs([]); },
    };
  };

  return {
    store,
    collection: (name) => colRef(name),
    collectionGroup: () => ({ async get() { return { docs: [] }; } }),
    batch: () => {
      const ops = [];
      return {
        set: (ref, data, opts) => ops.push(() => ref.set(data, opts)),
        update: (ref, data) => ops.push(() => ref.update(data)),
        delete: (ref) => ops.push(() => ref.delete()),
        async commit() {
          for (const op of ops) await op();
        },
      };
    },
  };
}

function build52Subscribers() {
  return Array.from({ length: 52 }, (_, idx) => {
    const num = idx + 1;
    const padded = String(num).padStart(3, "0");
    return {
      ClientID: 1000 + num,
      UserName: `rocket_user_${padded}`,
      FullName: `Subscriber ${padded}`,
      MobileNo: `01700000${padded}`,
      PackageName: num % 2 === 0 ? "Rocket 20 Mbps" : "Rocket 10 Mbps",
      ZoneName: "Mirpur",
      SubZoneName: "Section 10",
      ConnectionType: "PPPoE",
      MonthlyFee: num % 2 === 0 ? 1000 : 700,
      DueAmount: num % 5 === 0 ? 500 : 0,
      MacAddress: `AA:BB:CC:DD:EE:${(num % 250).toString(16).padStart(2, "0").toUpperCase()}`,
      ConnectionDate: "2025-01-15",
      ExpiryDate: "2027-01-15",
      Address: `House ${num}, Road 4`,
      Status: "Active",
    };
  });
}

function startMockIspPanelServer() {
  const subscribers = build52Subscribers();
  const state = {
    failMonitoringHttp500: false,
    loginPosts: 0,
    clientAjaxCalls: 0,
    monitoringAjaxCalls: 0,
  };

  const server = http.createServer((req, res) => {
    const parsed = new URL(req.url || "/", "http://127.0.0.1");
    const method = req.method || "GET";
    const cookies = String(req.headers.cookie || "");
    const isAuthed = cookies.includes(".AspNet.ApplicationCookie=valid_e2e_session");

    const chunks = [];
    req.on("data", (c) => chunks.push(c));
    req.on("end", () => {
      const body = Buffer.concat(chunks).toString("utf8");

      if (parsed.pathname === "/Account/Login" && method === "GET") {
        res.writeHead(200, {
          "Content-Type": "text/html",
          "Set-Cookie": "__RequestVerificationToken=csrf_e2e_tok; Path=/; HttpOnly",
        });
        res.end(`
          <form action="/Account/Login" method="post">
            <input type="hidden" name="__RequestVerificationToken" value="csrf_e2e_tok" />
            <input type="text" name="UserName" />
            <input type="password" name="Password" />
          </form>
        `);
        return;
      }

      if (parsed.pathname === "/Account/Login" && method === "POST") {
        state.loginPosts += 1;
        res.writeHead(302, {
          Location: "/Home/Index",
          "Set-Cookie": ".AspNet.ApplicationCookie=valid_e2e_session; Path=/; HttpOnly",
        });
        res.end();
        return;
      }

      if (!isAuthed) {
        res.writeHead(302, { Location: "/Account/Login" });
        res.end();
        return;
      }

      if (parsed.pathname === "/Home/Index") {
        res.writeHead(200, { "Content-Type": "text/html" });
        res.end("<html><body><h1>Dashboard</h1><a href='/MACResellerClient/Index'>Clients</a></body></html>");
        return;
      }

      if (parsed.pathname === "/MACResellerClient/Index") {
        res.writeHead(200, { "Content-Type": "text/html" });
        res.end(`
          <html><body>
            <input type="hidden" name="__RequestVerificationToken" value="csrf_client_tok" />
            <table id="ClientListTable"><thead><tr><th>ID</th><th>User Name</th></tr></thead><tbody></tbody></table>
            <script>
              $('#ClientListTable').DataTable({
                processing: true,
                serverSide: true,
                ajax: { type: "POST", url: "/MACResellerClient/AjaxCustomerList" }
              });
            </script>
          </body></html>
        `);
        return;
      }

      if (parsed.pathname === "/MACResellerClient/AjaxCustomerList" && method === "POST") {
        state.clientAjaxCalls += 1;
        const params = new URLSearchParams(body);
        const draw = Number.parseInt(params.get("draw") || "1", 10);
        const start = Number.parseInt(params.get("start") || params.get("iDisplayStart") || "0", 10);
        const length = 20;
        const slice = subscribers.slice(start, start + length);
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(
          JSON.stringify({
            draw,
            recordsTotal: subscribers.length,
            recordsFiltered: subscribers.length,
            iTotalRecords: subscribers.length,
            data: slice,
          })
        );
        return;
      }

      if (parsed.pathname === "/MACResellerMonitoring/Index") {
        res.writeHead(200, { "Content-Type": "text/html" });
        res.end(`
          <html><body>
            <select id="macResellerId"><option value="27" selected>Rocket</option></select>
            <select id="server"><option value="3" selected>S3</option></select>
            <select id="service"><option value="30" selected>PPPoE</option></select>
            <table id="MonitorTable"><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table>
          </body></html>
        `);
        return;
      }

      if (parsed.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
        state.monitoringAjaxCalls += 1;
        if (state.failMonitoringHttp500) {
          res.writeHead(500, { "Content-Type": "text/plain" });
          res.end("Simulated Monitoring 500");
          return;
        }
        // 30 Online + 15 Offline + 5 Unknown ("Pending") = 50 monitored, leaving 2 unmonitored.
        const rows = subscribers.slice(0, 50).map((s, idx) => ({
          UserName: s.UserName,
          Status: idx < 30 ? "Online" : idx < 45 ? "Offline" : "Pending",
          LastLinkUpOrDownTime: "2026-12-30 12:00:00",
        }));
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(
          JSON.stringify({
            draw: 1,
            recordsTotal: rows.length,
            recordsFiltered: rows.length,
            data: rows,
          })
        );
        return;
      }

      res.writeHead(404, { "Content-Type": "text/plain" });
      res.end("Not Found");
    });
  });

  return new Promise((resolve) => {
    server.listen(0, "127.0.0.1", () => {
      const addr = server.address();
      resolve({
        port: addr.port,
        baseUrl: `http://127.0.0.1:${addr.port}`,
        state,
        close: () => new Promise((r) => server.close(r)),
      });
    });
  });
}

function installFetchRewrite(mockBaseUrl) {
  const realFetch = globalThis.fetch;
  globalThis.fetch = (input, init) => {
    const rawUrl = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (rawUrl.startsWith(MOCK_PANEL_ORIGIN)) {
      const rewritten = mockBaseUrl + rawUrl.slice(MOCK_PANEL_ORIGIN.length);
      return realFetch(rewritten, init);
    }
    return realFetch(input, init);
  };
  return () => {
    globalThis.fetch = realFetch;
  };
}

test("E2E HTTP: Cloud Connect Express API -> Mock 52-Subscriber ISP Panel -> Android Manager & Care Contracts", async () => {
  const prevMasterKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  const prevAdmins = process.env.ADMIN_EMAILS;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  process.env.ADMIN_EMAILS = TEST_ADMIN_EMAIL;

  const mockPanel = await startMockIspPanelServer();
  const restoreFetch = installFetchRewrite(mockPanel.baseUrl);
  const db = createMemoryFirestore({
    [`cloud_accounts/${TEST_ADMIN_UID}/devices/dev_1`]: {
      deviceId: "dev_1",
      userId: TEST_ADMIN_UID,
      deviceName: "Pixel E2E",
      revoked: false,
    },
  });

  const authStub = {
    async verifyIdToken(token) {
      if (token !== TEST_TOKEN) throw new Error("Invalid ID token");
      return {
        uid: TEST_ADMIN_UID,
        email: TEST_ADMIN_EMAIL,
        email_verified: true,
        name: "E2E Admin",
      };
    },
    async revokeRefreshTokens() {},
  };

  syncHealth.resetForTests?.();
  const app = createCloudConnectApp({
    db,
    auth: authStub,
    messaging: null,
    panelClient: new IspPanelClient(),
  });

  const apiServer = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => {
      resolve({ server: s, baseUrl: `http://127.0.0.1:${s.address().port}` });
    });
  });

  try {
    // 1. /health reports live process & vault status
    const healthRes = await fetch(`${apiServer.baseUrl}/health`);
    assert.equal(healthRes.status, 200);
    const health = await healthRes.json();
    assert.equal(health.ok, true);
    assert.equal(health.vaultConfigured, true);
    assert.equal(health.service, "rocket-cloud-connect");
    assert.ok(health.sync && typeof health.sync.status === "string");

    // 2. Unauthenticated /v1/cloud/status fails closed (401)
    const unauthRes = await fetch(`${apiServer.baseUrl}/v1/cloud/status`);
    assert.equal(unauthRes.status, 401);

    // 3. Connect panel over real HTTP -> exercises login, CSRF, 3-page DataTables POST (52 rows) & monitoring
    const connectRes = await fetch(`${apiServer.baseUrl}/v1/cloud/panels/connect`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${TEST_TOKEN}`,
      },
      body: JSON.stringify({
        panelName: "Rocket E2E Main",
        panelUrl: MOCK_PANEL_ORIGIN,
        panelUsername: "reseller_e2e",
        panelPassword: SECRET_PANEL_PASSWORD,
      }),
    });
    assert.equal(connectRes.status, 200);
    const connectJson = await connectRes.json();
    assert.equal(connectJson.ok, true);
    assert.equal(connectJson.initialSyncStatus, "SYNCED");
    assert.equal(mockPanel.state.clientAjaxCalls >= 3, true, "Should fetch all 3 pages for 52 subscribers");

    // Ensure plaintext password is never persisted anywhere in Firestore
    for (const [docPath, docData] of db.store.entries()) {
      assert.equal(
        JSON.stringify(docData).includes(SECRET_PANEL_PASSWORD),
        false,
        `Plaintext password leaked into ${docPath}`
      );
    }

    // 4. GET /v1/cloud/status matches Android Manager CloudConnectRepository contract
    const statusRes = await fetch(`${apiServer.baseUrl}/v1/cloud/status`, {
      headers: { Authorization: `Bearer ${TEST_TOKEN}` },
    });
    assert.equal(statusRes.status, 200);
    const statusJson = await statusRes.json();
    assert.equal(statusJson.panels.length, 1);
    const panel = statusJson.panels[0];
    assert.equal(panel.subscriberCount, 52);
    assert.equal(panel.onlineCount, 30);
    assert.equal(panel.offlineCount, 15);
    assert.equal(panel.unknownCount, 5);
    assert.equal(panel.totalMonitored, 50);
    assert.equal(panel.unmonitoredCount, 2);
    assert.equal(panel.monitoringComplete, true);
    assert.equal(panel.isStale, false);
    assert.equal(panel.monitoringFreshness, "FRESH");
    assert.ok(panel.lastSyncBatchId.length > 0);
    const savedBatchId = panel.lastSyncBatchId;

    // 5. Global subscribers/* docs match Rocket Care CustomerPortalRepository contract
    const subDocs = Array.from(db.store.entries()).filter(
      ([k]) => k.startsWith("subscribers/") && !k.slice("subscribers/".length).includes("/")
    );
    assert.equal(subDocs.length, 52);
    const dueDoc = subDocs.find(([, d]) => d.subscriberId === "rocket_user_005");
    assert.ok(dueDoc, "rocket_user_005 should exist in global subscribers mirror");
    assert.equal(typeof dueDoc[1].dueAmountBdt, "number");
    assert.equal(dueDoc[1].dueAmountBdt, 500);
    assert.equal(typeof dueDoc[1].connectionStatus, "string");
    assert.equal(dueDoc[1].isMonitoringOnly, false);
    assert.equal(dueDoc[1].syncBatchId, savedBatchId);

    // 6. Simulate monitoring HTTP 500 on manual trigger -> preserves 52 authoritative docs & marks STALE
    mockPanel.state.failMonitoringHttp500 = true;
    const triggerRes = await fetch(`${apiServer.baseUrl}/v1/cloud/sync/trigger`, {
      method: "POST",
      headers: { Authorization: `Bearer ${TEST_TOKEN}` },
    });
    assert.equal(triggerRes.status, 200);

    const statusAfterRes = await fetch(`${apiServer.baseUrl}/v1/cloud/status`, {
      headers: { Authorization: `Bearer ${TEST_TOKEN}` },
    });
    const statusAfter = await statusAfterRes.json();
    const panelAfter = statusAfter.panels[0];
    assert.equal(panelAfter.subscriberCount, 52);
    assert.equal(panelAfter.monitoringComplete, false);
    assert.equal(panelAfter.isStale, true);
    assert.equal(panelAfter.monitoringFreshness, "STALE");
    assert.equal(panelAfter.lastSyncBatchId, savedBatchId);

    // 7. Device revoke writes PII-free audit entry in sync_logs
    const revokeRes = await fetch(`${apiServer.baseUrl}/v1/cloud/devices/revoke`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${TEST_TOKEN}`,
      },
      body: JSON.stringify({ deviceId: "dev_1" }),
    });
    assert.equal(revokeRes.status, 200);
    const auditLogs = Array.from(db.store.entries()).filter(
      ([k, v]) => k.startsWith(`cloud_accounts/${TEST_ADMIN_UID}/sync_logs/`) && v.eventType === "DEVICE_REVOKE"
    );
    assert.equal(auditLogs.length, 1);
    assert.equal(JSON.stringify(auditLogs[0][1]).includes(SECRET_PANEL_PASSWORD), false);
    assert.equal(JSON.stringify(auditLogs[0][1]).includes(TEST_TOKEN), false);
  } finally {
    restoreFetch();
    await new Promise((r) => apiServer.server.close(r));
    await mockPanel.close();
    if (prevMasterKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevMasterKey;
    if (prevAdmins === undefined) delete process.env.ADMIN_EMAILS;
    else process.env.ADMIN_EMAILS = prevAdmins;
  }
});

test("E2E Probe CLI: verify-live-isp.js fails closed without creds (exit 2) and validates 52-subscriber mock without PII", async () => {
  // Unconfigured mode -> exit 2, zero network requests
  const unconfigured = await runLiveProbe({});
  assert.equal(unconfigured.exitCode, 2);
  assert.equal(unconfigured.report.status, "MISSING_LIVE_CREDENTIALS");
  assert.equal(unconfigured.report.pendingIntegrations.liveTrafficHost.probed, false);
  assert.equal(unconfigured.report.pendingIntegrations.billingApi.status, "PENDING_LIVE_EVIDENCE");
  assert.equal(unconfigured.report.pendingIntegrations.signalR.status, "PENDING_LIVE_EVIDENCE");

  // Configured mode against mock HTTP server -> exit 0, zero PII leaked
  const mockPanel = await startMockIspPanelServer();
  const restoreFetch = installFetchRewrite(mockPanel.baseUrl);
  try {
    const result = await runLiveProbe({
      ISP_PANEL_URL: MOCK_PANEL_ORIGIN,
      ISP_PANEL_USERNAME: "reseller_probe",
      ISP_PANEL_PASSWORD: SECRET_PANEL_PASSWORD,
      BASELINE_SUBSCRIBER_COUNT: "52",
    });
    assert.equal(result.exitCode, 0);
    assert.equal(result.report.status, "LIVE_SNAPSHOT_VERIFIED");
    assert.equal(result.report.clientIndex.subscriberCount, 52);
    assert.equal(result.report.clientIndex.matchesBaseline, true);
    assert.equal(result.report.clientIndex.deltaFromBaseline, 0);
    assert.equal(result.report.clientMonitor.onlineCount, 30);
    assert.equal(result.report.clientMonitor.offlineCount, 15);
    assert.equal(result.report.clientMonitor.unknownCount, 5);
    assert.equal(result.report.clientMonitor.unmonitoredCount, 2);

    const serialized = JSON.stringify(result.report);
    assert.equal(serialized.includes(SECRET_PANEL_PASSWORD), false);
    assert.equal(serialized.includes("rocket_user_001"), false, "Must never emit subscriber usernames/PII");
    assert.equal(serialized.includes("Subscriber 001"), false, "Must never emit subscriber names/PII");
    assert.equal(serialized.includes("01700000001"), false, "Must never emit phone numbers/PII");
  } finally {
    restoreFetch();
    await mockPanel.close();
  }

  // Also ensure script executable invocation exits cleanly with code 2 when env vars are unset
  let cliExit = 0;
  try {
    execFileSync(process.execPath, [path.resolve(__dirname, "../scripts/verify-live-isp.js")], {
      env: { PATH: process.env.PATH },
      stdio: "pipe",
    });
  } catch (err) {
    cliExit = err.status;
  }
  assert.equal(cliExit, 2);
});
