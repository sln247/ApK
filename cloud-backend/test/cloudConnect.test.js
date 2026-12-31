const test = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");

const {
  encryptVaultSecret,
  decryptVaultSecret,
  assertSafePanelUrl,
  resolveMasterKey,
  sha256Hex,
} = require("../dist/crypto/vault");

const {
  classifyMonitoringStatus,
  extractClientDataTableAjaxRequests,
  extractClientDataTableAjaxUrls,
  extractClientListPaginationUrls,
  extractExpectedTotalEntries,
  extractMonitoringPaginationUrls,
  extractSubscribersFromHtml,
  extractSubscribersFromHtmlWithDiagnostics,
  extractSubscribersFromJsonWithDiagnostics,
  extractMonitoringFromHtml,
  extractMonitoringFromJson,
  extractMonitoringDataTableAjaxRequests,
  extractMonitoringDataTableAjaxUrls,
  extractMonitoringFilterParams,
  isSafeReadOnlyMonitoringPath,
  extractTableHeaderLabels,
  normalizeSubscriberKey,
} = require("../dist/panel/ispPanelClient");

const {
  CloudSyncEngine,
  resolveSubscriberClaimToken,
  shouldAcceptMonitoringUpdate,
} = require("../dist/sync/syncEngine");

const { SlidingWindowRateLimiter } = require("../dist/api/server");

const { PanelSessionBudget } = require("../dist/panel/panelSessionPolicy");

test("PanelSessionBudget enforces explicit max-age, idle, request-count, and clock bounds without storing cookies", () => {
  const policy = new PanelSessionBudget({
    maxAgeMs: 10_000,
    idleTimeoutMs: 3_000,
    maxRequests: 2,
  });
  const lease = policy.createLease(1_000);

  assert.deepEqual(policy.evaluate(lease, 1_000), { allowed: true, remainingRequests: 2 });
  assert.deepEqual(policy.recordRequest(lease, 1_500), { allowed: true, remainingRequests: 1 });
  assert.deepEqual(policy.recordRequest(lease, 2_000), { allowed: true, remainingRequests: 0 });
  assert.deepEqual(policy.evaluate(lease, 2_100), { allowed: false, reason: "REQUEST_LIMIT" });
  assert.deepEqual(policy.evaluate(lease, 2_200), { allowed: false, reason: "ALREADY_INVALID" });
  assert.equal(Object.keys(lease).some((key) => /cookie|token|credential/i.test(key)), false);
});

test("PanelSessionBudget invalidates idle, max-age, and backwards-clock leases", () => {
  const config = { maxAgeMs: 5_000, idleTimeoutMs: 2_000, maxRequests: 10 };

  const idlePolicy = new PanelSessionBudget(config);
  const idleLease = idlePolicy.createLease(1_000);
  assert.deepEqual(idlePolicy.evaluate(idleLease, 3_000), { allowed: false, reason: "IDLE_TIMEOUT" });

  const agePolicy = new PanelSessionBudget(config);
  const ageLease = agePolicy.createLease(1_000);
  assert.deepEqual(agePolicy.evaluate(ageLease, 6_000), { allowed: false, reason: "MAX_AGE" });

  const clockPolicy = new PanelSessionBudget(config);
  const clockLease = clockPolicy.createLease(1_000);
  assert.deepEqual(clockPolicy.evaluate(clockLease, 999), { allowed: false, reason: "CLOCK_ROLLBACK" });
});

test("PanelSessionBudget rejects unsafe or non-positive policy limits", () => {
  assert.throws(() => new PanelSessionBudget({ maxAgeMs: 0, idleTimeoutMs: 1, maxRequests: 1 }), RangeError);
  assert.throws(() => new PanelSessionBudget({ maxAgeMs: 1, idleTimeoutMs: -1, maxRequests: 1 }), RangeError);
  assert.throws(() => new PanelSessionBudget({ maxAgeMs: 1, idleTimeoutMs: 1, maxRequests: 1.5 }), RangeError);
});


const TEST_MASTER_KEY = crypto.randomBytes(32).toString("hex");

function createMemoryFirestore(initialDocs = {}) {
  const store = new Map(Object.entries(initialDocs));

  const docRef = (path) => ({
    id: path.split("/").pop(),
    path,
    collection: (sub) => colRef(`${path}/${sub}`),
    async get() {
      const data = store.get(path);
      return {
        id: path.split("/").pop(),
        exists: data !== undefined,
        data: () => (data ? { ...data } : undefined),
        get: (field) => (data ? data[field] : undefined),
      };
    },
    async set(data, opts) {
      if (opts && opts.merge && store.has(path)) {
        store.set(path, { ...store.get(path), ...data });
      } else {
        store.set(path, { ...data });
      }
    },
    async update(data) {
      if (!store.has(path)) {
        throw new Error(`Missing document at ${path}`);
      }
      store.set(path, { ...store.get(path), ...data });
    },
    async delete() {
      store.delete(path);
    },
  });

  const colRef = (path) => {
    const queryDocs = (filters = []) => {
      const prefix = `${path}/`;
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
      return {
        docs: out,
        size: out.length,
        empty: out.length === 0,
      };
    };

    return {
      doc: (id) => docRef(`${path}/${id}`),
      where: (field, op, val) => ({
        async get() {
          return queryDocs([[field, op, val]]);
        },
      }),
      orderBy: (field, direction = "asc") => ({
        limit: (max) => ({
          async get() {
            const result = queryDocs([]);
            result.docs.sort((a, b) => {
              const av = Number(a.get(field) || 0);
              const bv = Number(b.get(field) || 0);
              return direction === "desc" ? bv - av : av - bv;
            });
            result.docs = result.docs.slice(0, max);
            result.size = result.docs.length;
            result.empty = result.size === 0;
            return result;
          },
        }),
      }),
      async get() {
        return queryDocs([]);
      },
    };
  };

  return {
    store,
    collection: (name) => colRef(name),
    collectionGroup: () => ({
      async get() {
        return { docs: [] };
      },
    }),
    batch: () => {
      const ops = [];
      return {
        set: (ref, data, opts) => ops.push(() => ref.set(data, opts)),
        update: (ref, data) => ops.push(() => ref.update(data)),
        delete: (ref) => ops.push(() => ref.delete()),
        async commit() {
          for (const op of ops) {
            await op();
          }
        },
      };
    },
  };
}

test("Vault encryption/decryption uses AES-256-GCM and fails closed on tampering or missing key", () => {
  const prev = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const secret = JSON.stringify({
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "admin_user",
      password: "super-secret-password",
    });
    const encrypted = encryptVaultSecret(secret);
    assert.ok(encrypted.startsWith("v1:"));
    assert.equal(encrypted.includes("super-secret-password"), false);

    const decrypted = decryptVaultSecret(encrypted);
    assert.equal(decrypted, secret);

    // Tamper with ciphertext
    const parts = encrypted.split(":");
    parts[3] = parts[3].slice(0, -2) + (parts[3].endsWith("00") ? "ff" : "00");
    assert.throws(() => decryptVaultSecret(parts.join(":")));

    // Missing master key must throw
    assert.throws(() => resolveMasterKey(""));
  } finally {
    if (prev === undefined) {
      delete process.env.CLOUD_CONNECT_MASTER_KEY;
    } else {
      process.env.CLOUD_CONNECT_MASTER_KEY = prev;
    }
  }
});

test("SSRF guard rejects http, loopback, private LAN, and metadata endpoints", () => {
  assert.throws(() => assertSafePanelUrl("http://rocketinternet.ispdigital.cloud"));
  assert.throws(() => assertSafePanelUrl("https://localhost:8443"));
  assert.throws(() => assertSafePanelUrl("https://127.0.0.1/Account/Login"));
  assert.throws(() => assertSafePanelUrl("https://169.254.169.254/latest/meta-data"));
  assert.throws(() => assertSafePanelUrl("https://10.0.0.5/panel"));
  assert.throws(() => assertSafePanelUrl("https://192.168.1.1/panel"));
  assert.throws(() => assertSafePanelUrl("https://admin:pass@rocketinternet.ispdigital.cloud"));

  const ok = assertSafePanelUrl("https://rocketinternet.ispdigital.cloud/Account/Login");
  assert.equal(ok.host, "rocketinternet.ispdigital.cloud");
});

test("HTML parsers extract real subscriber and monitoring rows cleanly", () => {
  const clientHtml = `
    <table>
      <tr><th>SL</th><th>ID/IP</th><th>Customer Name</th><th>Phone</th><th>Package</th><th>Monthly Bill</th><th>Due</th><th>Status</th></tr>
      <tr><td>1</td><td>Rocket.Raihan</td><td>Md Raihan</td><td>01711000111</td><td>30 Mbps Home</td><td>800</td><td>0</td><td>Active</td></tr>
      <tr><td>2</td><td>Rocket.Karim</td><td>Karim Uddin</td><td>01822000222</td><td>20 Mbps Basic</td><td>600</td><td>600</td><td>Active</td></tr>
    </table>
  `;
  const subs = extractSubscribersFromHtml(clientHtml);
  assert.equal(subs.length, 2);
  assert.equal(subs[0].subscriberKey, normalizeSubscriberKey("Rocket.Raihan"));
  assert.equal(subs[0].connectionStatus, "ACTIVE");
  assert.equal(subs[1].connectionStatus, "DUE");
  assert.equal(subs[1].dueAmountBdt, 600);

  const monHtml = `
    <table>
      <tr><th>SL</th><th>PPPoE ID</th><th>IP Address</th><th>Caller ID</th><th>Uptime</th><th>RX Rate</th><th>TX Rate</th><th>Ping</th></tr>
      <tr><td>1</td><td>Rocket.Raihan</td><td>103.112.4.18</td><td>AA:BB:CC:11:22:33</td><td>2d 04:15:10</td><td>18.4 Mbps</td><td>4.2 Mbps</td><td>11 ms • 0% loss</td></tr>
    </table>
  `;
  const mon = extractMonitoringFromHtml(monHtml, 1_700_000_000_000);
  const raihanMon = mon["rocket_raihan"];
  assert.ok(raihanMon);
  assert.equal(raihanMon.rxRate, "18.4 Mbps");
  assert.equal(raihanMon.txRate, "4.2 Mbps");
  assert.equal(raihanMon.pingDetails, "11 ms • 0% loss");
});

test("ISP panel parsers fail closed on unknown layouts and map compact headers semantically", () => {
  const unknownClientHtml = `
    <table>
      <tr><th>SL</th><th>Column A</th><th>Column B</th><th>Column C</th><th>Column D</th></tr>
      <tr><td>1</td><td>wrong-id</td><td>wrong-name</td><td>wrong-package</td><td>wrong-status</td></tr>
    </table>
  `;
  assert.deepEqual(extractSubscribersFromHtml(unknownClientHtml), []);

  const compactClientHtml = `
    <table>
      <tr><th>SL</th><th>C_Code</th><th>UserIDIP</th><th>ClientName</th><th>Mobile</th><th>Package</th><th>MBill</th><th>BStatus</th></tr>
      <tr><td>1</td><td>CC-01</td><td>rocket.user01</td><td>Test Customer</td><td>01700000000</td><td>20 Mbps</td><td>650</td><td>Active</td></tr>
    </table>
  `;
  const clients = extractSubscribersFromHtml(compactClientHtml);
  assert.equal(clients.length, 1);
  assert.equal(clients[0].subscriberId, "rocket.user01");
  assert.equal(clients[0].customerName, "Test Customer");
  assert.equal(clients[0].phoneNumber, "01700000000");
  assert.equal(clients[0].packageName, "20 Mbps");
  assert.equal(clients[0].monthlyFeeBdt, 650);

  // Exact live ISP panel Client List header shape (including its leading checkbox column).
  const liveClientLayoutHtml = `
    <table id="tblMACResellerClients">
      <thead><tr><th></th><th>C.Code</th><th>ID/IP</th><th>Password</th><th>Client Name</th><th>Mobile</th><th>Connection Date</th><th>Address</th><th>Zone</th><th>Conn.Type</th><th>ClientType</th><th>Package/Speed</th><th>R.Days</th><th>M.Bill</th><th>MACAddress</th><th>Server</th><th>B.Status</th><th>M.Status</th><th>Action</th></tr></thead>
      <tbody><tr><td></td><td>CC-TEST</td><td>test_user01</td><td></td><td>Test Subscriber</td><td>01700000000</td><td>2022-03-14</td><td>House 12, Road 4</td><td>North Zone</td><td>Optical Fiber</td><td>Home</td><td>10MB-INT/5MB</td><td>2</td><td>500</td><td>AA:BB:CC:DD:EE:FF</td><td>ROCKET-ACESS</td><td>Active</td><td></td><td><a href="/MACResellerClient/Details/2970">Details</a></td></tr></tbody>
    </table>
  `;
  const liveClient = extractSubscribersFromHtml(liveClientLayoutHtml);
  assert.equal(liveClient.length, 1);
  assert.equal(liveClient[0].subscriberId, "test_user01");
  assert.equal(liveClient[0].customerName, "Test Subscriber");
  assert.equal(liveClient[0].phoneNumber, "01700000000");
  assert.equal(liveClient[0].clientCode, "CC-TEST");
  assert.equal(liveClient[0].panelCustomerId, "2970");
  assert.equal(liveClient[0].packageName, "10MB-INT/5MB");
  assert.equal(liveClient[0].connectionDate, "2022-03-14");
  assert.equal(liveClient[0].address, "House 12, Road 4");
  assert.equal(liveClient[0].monthlyFeeBdt, 500);
  assert.equal(liveClient[0].connectionType, "Optical Fiber");
  assert.equal(liveClient[0].zoneArea, "North Zone");
  assert.equal(liveClient[0].macAddress, "AA:BB:CC:DD:EE:FF");

  const missingStatusHtml = `
    <table>
      <tr><th>UserIDIP</th><th>ClientName</th><th>MBill</th></tr>
      <tr><td>rocket.unknown01</td><td>Status Missing</td><td>500</td></tr>
    </table>
  `;
  const missingStatus = extractSubscribersFromHtml(missingStatusHtml);
  assert.equal(missingStatus.length, 1);
  assert.equal(missingStatus[0].connectionStatus, "UNKNOWN");

  const unknownMonitoringHtml = `
    <table>
      <tr><th>Column A</th><th>Column B</th><th>Column C</th></tr>
      <tr><td>not-an-id</td><td>Online</td><td>10 Mbps</td></tr>
    </table>
  `;
  assert.deepEqual(extractMonitoringFromHtml(unknownMonitoringHtml, 123), {});

  const compactMonitoringHtml = `
    <table>
      <tr><th>clientCode</th><th>clientName</th><th>userID</th><th>ipAddress</th><th>status</th><th>duration</th></tr>
      <tr><td>CC-01</td><td>Test Customer</td><td>rocket.user01</td><td>10.0.0.1</td><td>Connected</td><td>01:02:03</td></tr>
    </table>
  `;
  const monitoring = extractMonitoringFromHtml(compactMonitoringHtml, 123);
  assert.equal(monitoring["rocket_user01"].monitoringStatus, "Connected");
  assert.equal(monitoring["rocket_user01"].activeOnline, true);
  assert.equal(monitoring["rocket_user01"].liveIp, "10.0.0.1");

  // Exact live ISP panel Monitoring header shape.
  const liveMonitoringLayoutHtml = `
    <table id="adminOnlineClientMonitoringList">
      <thead><tr><th>Client Code</th><th>Name</th><th>Mobile</th><th>ID/IP</th><th>Zone</th><th>Sub Zone</th><th>Box</th><th>Connection Type</th><th>Server Name</th><th>Profile</th><th>Service</th><th>IP Address</th><th>Status</th><th>Duration</th><th>Logout Time</th><th>Action</th></tr></thead>
      <tbody><tr><td>CC-TEST</td><td>Test Subscriber</td><td>01700000000</td><td>test_user01</td><td>North Zone</td><td>Sub Area</td><td>BOX-1</td><td>UTP</td><td>ROCKET-ACESS</td><td>5MB</td><td>pppoe</td><td>10.0.0.10</td><td>Connected</td><td>0d:6h:15m:59s</td><td>21/12/2026 03:17:17 AM</td><td></td></tr></tbody>
    </table>
  `;
  const liveMonitoring = extractMonitoringFromHtml(liveMonitoringLayoutHtml, 123);
  assert.equal(liveMonitoring["test_user01"].monitoringStatus, "Connected");
  assert.equal(liveMonitoring["test_user01"].activeOnline, true);
  assert.equal(liveMonitoring["test_user01"].liveIp, "10.0.0.10");
  assert.equal(liveMonitoring["test_user01"].uptime, "0d:6h:15m:59s");
  assert.equal(liveMonitoring["test_user01"].nasInterface, "ROCKET-ACESS");
});

test("Conflict resolution rejects stale monitoring timestamps and accepts newer ones", () => {
  assert.equal(
    shouldAcceptMonitoringUpdate({
      existingMonitoringUpdatedAtMs: 5000,
      incomingMonitoringUpdatedAtMs: 4000,
    }),
    false
  );
  assert.equal(
    shouldAcceptMonitoringUpdate({
      existingMonitoringUpdatedAtMs: 5000,
      incomingMonitoringUpdatedAtMs: 5500,
    }),
    true
  );
});

test("Rate limiter enforces max requests per window", () => {
  const limiter = new SlidingWindowRateLimiter(3, 60_000);
  assert.equal(limiter.allow("u1", 1000), true);
  assert.equal(limiter.allow("u1", 2000), true);
  assert.equal(limiter.allow("u1", 3000), true);
  assert.equal(limiter.allow("u1", 4000), false);
  assert.equal(limiter.allow("u1", 65_000), true);
});

test("Failed panel authentication preserves existing active panel without overwriting vault", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const db = createMemoryFirestore({
      "cloud_accounts/admin_1": {
        userId: "admin_1",
        email: "admin@rocket.net",
        role: "ADMIN",
        activePanelId: "panel_existing",
        syncStatus: "CONNECTED",
      },
      "cloud_accounts/admin_1/panels/panel_existing": {
        panelId: "panel_existing",
        userId: "admin_1",
        panelName: "Primary Panel",
        panelUrl: "https://old.example.com",
        status: "ACTIVE",
      },
    });

    const failingPanelClient = {
      async verifyAndProbe() {
        throw new Error("ISP Panel rejected credentials");
      },
    };
    const engine = new CloudSyncEngine(db, null, failingPanelClient);

    await assert.rejects(
      () =>
        engine.connectOrReplacePanel({
          userId: "admin_1",
          email: "admin@rocket.net",
          displayName: "Admin",
          panelName: "New Panel",
          panelUrl: "https://new.example.com",
          username: "bad",
          password: "wrong",
        }),
      /rejected credentials/
    );

    const acc = await db.collection("cloud_accounts").doc("admin_1").get();
    const existingPanel = await db
      .collection("cloud_accounts")
      .doc("admin_1")
      .collection("panels")
      .doc("panel_existing")
      .get();
    assert.equal(acc.get("activePanelId"), "panel_existing");
    assert.equal(existingPanel.get("status"), "ACTIVE");
    assert.equal(sha256Hex("abc").length, 64);
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

const { UpdateManager } = require("../dist/updates/updateManager");

test("UpdateManager supports independent publish, public metadata check, rollback, and disable controls", async () => {
  const db = createMemoryFirestore();
  const manager = new UpdateManager(db);

  // Publish Manager v4
  const m1 = await manager.publishRelease({
    appId: "rocket_isp_manager",
    versionCode: 4,
    versionName: "1.3.0",
    releaseTag: "manager-v1.3.0",
    apkDownloadUrl: "https://github.com/rocket/repo/releases/download/manager-v1.3.0/RocketISPManager.apk",
    apkSha256: sha256Hex("manager-v4"),
    signingCertSha256: sha256Hex("cert-manager"),
    apkSizeBytes: 24_000_000,
    releaseNotes: "Manager v1.3.0 stability release",
    mandatory: false,
    minSupportedVersionCode: 2,
    actorUid: "github_actions_ci",
  });
  assert.equal(m1.versionCode, 4);

  // Publish Care v5 independently (must not overwrite Manager)
  await manager.publishRelease({
    appId: "rocket_care",
    versionCode: 5,
    versionName: "1.4.0",
    releaseTag: "care-v1.4.0",
    apkDownloadUrl: "https://github.com/rocket/repo/releases/download/care-v1.4.0/RocketCare.apk",
    apkSha256: sha256Hex("care-v5"),
    signingCertSha256: sha256Hex("cert-care"),
    mandatory: true,
    actorUid: "github_actions_ci",
  });

  // Publish Care v6 on top of v5, then roll back via forward rollback build v7
  await manager.publishRelease({
    appId: "rocket_care",
    versionCode: 6,
    versionName: "1.5.0",
    releaseTag: "care-v1.5.0",
    apkDownloadUrl: "https://github.com/rocket/repo/releases/download/care-v1.5.0/RocketCare.apk",
    apkSha256: sha256Hex("care-v6"),
    signingCertSha256: sha256Hex("cert-care"),
    actorUid: "github_actions_ci",
  });

  const pubMgr = await manager.getPublicCurrentUpdate("rocket_isp_manager");
  assert.equal(pubMgr.available, true);
  assert.equal(pubMgr.release.versionCode, 4);
  assert.equal(pubMgr.release.publishedByUid, undefined);

  // Pointer rollback to v_000005 marks v_000006 ROLLED_BACK and flags requiresHigherVersionBuild
  const ptrRollback = await manager.rollbackRelease({
    appId: "rocket_care",
    targetVersionId: "v_000005",
    reason: "Regression in v6",
    actorUid: "admin_uid",
  });
  assert.equal(ptrRollback.mode, "POINTER_ROLLBACK");
  assert.equal(ptrRollback.requiresHigherVersionBuild, true);

  // Forward rollback build (v7 > v6)
  const fwdRollback = await manager.rollbackRelease({
    appId: "rocket_care",
    targetVersionId: "v_000005",
    newVersionCode: 7,
    newVersionName: "1.4.1-rollback",
    reason: "Safe higher-version rollback build from v1.4.0",
    actorUid: "admin_uid",
  });
  assert.equal(fwdRollback.mode, "FORWARD_ROLLBACK_BUILD");
  assert.equal(fwdRollback.activeRelease.versionCode, 7);

  // Disable Manager release hides it from public update check
  await manager.updateReleaseStatus({
    appId: "rocket_isp_manager",
    releaseStatus: "DISABLED",
    actorUid: "admin_uid",
  });
  const disabledPub = await manager.getPublicCurrentUpdate("rocket_isp_manager");
  assert.equal(disabledPub.available, false);
  assert.equal(disabledPub.releaseStatus, "DISABLED");

  const history = await manager.getReleaseHistory("rocket_care");
  assert.equal(history.versions.length, 3);
});

const { createCloudConnectApp } = require("../dist/api/server");

test("Express Update API enforces public read safety, CI publish token, and Admin RBAC for history/rollback", async () => {
  const prevCiToken = process.env.CLOUD_CONNECT_CI_TOKEN;
  process.env.CLOUD_CONNECT_CI_TOKEN = "ci-super-secret-token-for-unit-test-only";
  const db = createMemoryFirestore({
    "admins/admin_uid": { uid: "admin_uid", email: "sidratulmuntahahumaysha@gmail.com" },
    "cloud_accounts/admin_uid/sync_logs/log_old": {
      logId: "log_old", panelId: "panel_a", eventType: "PANEL_SYNC", status: "PARTIAL",
      syncedCount: 10, onlineCount: 7, offlineCount: 2, unknownCount: 1,
      totalMonitored: 10, unmonitoredCount: 0, monitoringComplete: false,
      message: "Older partial sync", source: "CLOUD_SCHEDULER", timestampMs: 100,
      secretPanelPassword: "must-not-be-returned",
    },
    "cloud_accounts/admin_uid/sync_logs/log_new": {
      logId: "log_new", panelId: "panel_a", eventType: "PANEL_SYNC", status: "SUCCESS",
      syncedCount: 12, onlineCount: 9, offlineCount: 3, unknownCount: 0,
      totalMonitored: 12, unmonitoredCount: 0, monitoringComplete: true,
      message: "Latest successful sync", source: "CLOUD_SCHEDULER", timestampMs: 200,
    },
  });
  const fakeAuth = {
    async verifyIdToken(token) {
      if (token === "admin-token") {
        return { uid: "admin_uid", email: "sidratulmuntahahumaysha@gmail.com", email_verified: true, name: "Admin" };
      }
      if (token === "customer-token") {
        return { uid: "customer_uid", email: "customer@gmail.com", email_verified: true, name: "Customer" };
      }
      throw new Error("Invalid token");
    },
  };

  const app = createCloudConnectApp({ db, auth: fakeAuth });
  const server = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => resolve(s));
  });
  try {
    const port = server.address().port;
    const base = `http://127.0.0.1:${port}`;

    // Unauthorized CI publish must fail 401
    const unauthPub = await fetch(`${base}/v1/updates/rocket_care/publish`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ versionCode: 8, versionName: "1.6.0", apkDownloadUrl: "https://github.com/a/b/releases/download/care-v1.6.0/RocketCare.apk" }),
    });
    assert.equal(unauthPub.status, 401);

    // Valid CI token publish succeeds 200
    const ciPub = await fetch(`${base}/v1/updates/rocket_care/publish`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-CI-Publish-Token": process.env.CLOUD_CONNECT_CI_TOKEN,
      },
      body: JSON.stringify({
        versionCode: 8,
        versionName: "1.6.0",
        releaseTag: "care-v1.6.0",
        apkDownloadUrl: "https://github.com/a/b/releases/download/care-v1.6.0/RocketCare.apk",
        apkSha256: sha256Hex("care-v8"),
        signingCertSha256: sha256Hex("cert-care"),
        mandatory: false,
      }),
    });
    assert.equal(ciPub.status, 200);

    // Public GET succeeds with 200 and exposes no credentials
    const pubRes = await fetch(`${base}/v1/updates/rocket_care`);
    assert.equal(pubRes.status, 200);
    const pubJson = await pubRes.json();
    assert.equal(pubJson.available, true);
    assert.equal(pubJson.release.versionCode, 8);
    assert.equal(pubJson.release.publishedByUid, undefined);

    // Customer cannot access history or rollback (403)
    const custHistory = await fetch(`${base}/v1/updates/rocket_care/history`, {
      headers: { Authorization: "Bearer customer-token" },
    });
    assert.equal(custHistory.status, 403);

    const custRollback = await fetch(`${base}/v1/updates/rocket_care/rollback`, {
      method: "POST",
      headers: { Authorization: "Bearer customer-token", "Content-Type": "application/json" },
      body: JSON.stringify({ targetVersionId: "v_000008" }),
    });
    assert.equal(custRollback.status, 403);

    // Admin can access history (200)
    const adminHistory = await fetch(`${base}/v1/updates/rocket_care/history`, {
      headers: { Authorization: "Bearer admin-token" },
    });
    assert.equal(adminHistory.status, 200);
    const histJson = await adminHistory.json();
    assert.equal(histJson.versions.length, 1);

    // /health returns live service diagnostics without leaking master key
    const healthRes = await fetch(`${base}/health`);
    assert.equal(healthRes.status, 200);
    const healthJson = await healthRes.json();
    assert.equal(healthJson.ok, true);
    assert.equal(healthJson.service, "rocket-cloud-connect");
    assert.equal(healthJson.region, "asia-southeast1");
    assert.equal(typeof healthJson.vaultConfigured, "boolean");

    // /v1/cloud/status rejects unauthenticated and verifies admin role when signed in
    const unauthStatus = await fetch(`${base}/v1/cloud/status`);
    assert.equal(unauthStatus.status, 401);

    const adminStatus = await fetch(`${base}/v1/cloud/status`, {
      headers: { Authorization: "Bearer admin-token" },
    });
    assert.equal(adminStatus.status, 200);
    const adminStatusJson = await adminStatus.json();
    assert.equal(adminStatusJson.ok, true);
    assert.equal(adminStatusJson.adminAuthorized, true);
    assert.equal(adminStatusJson.role, "ADMIN");

    const unauthLogs = await fetch(`${base}/v1/cloud/sync-logs`);
    assert.equal(unauthLogs.status, 401);

    const customerLogs = await fetch(`${base}/v1/cloud/sync-logs`, {
      headers: { Authorization: "Bearer customer-token" },
    });
    assert.equal(customerLogs.status, 403);

    const adminLogs = await fetch(`${base}/v1/cloud/sync-logs?limit=2`, {
      headers: { Authorization: "Bearer admin-token" },
    });
    assert.equal(adminLogs.status, 200);
    const adminLogsJson = await adminLogs.json();
    assert.equal(adminLogsJson.ok, true);
    assert.equal(adminLogsJson.count, 2);
    assert.equal(adminLogsJson.logs[0].logId, "log_new");
    assert.equal(adminLogsJson.logs[0].status, "SUCCESS");
    assert.equal(adminLogsJson.logs[0].source, "CLOUD_SCHEDULER");
    assert.equal(adminLogsJson.logs[1].logId, "log_old");
    assert.equal(adminLogsJson.logs[1].status, "PARTIAL");
    assert.equal(JSON.stringify(adminLogsJson).includes("must-not-be-returned"), false);

    const invalidLimit = await fetch(`${base}/v1/cloud/sync-logs?limit=101`, {
      headers: { Authorization: "Bearer admin-token" },
    });
    assert.equal(invalidLimit.status, 400);
  } finally {
    server.close();
    if (prevCiToken === undefined) delete process.env.CLOUD_CONNECT_CI_TOKEN;
    else process.env.CLOUD_CONNECT_CI_TOKEN = prevCiToken;
  }
});

test("CloudSyncEngine encrypts vault credentials, preserves custom claimToken, mirrors subscriber_claims, and restores canonical preferences", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const customClaim = sha256Hex("rocket_raihan:customPass99");
    const db = createMemoryFirestore({
      "cloud_accounts/admin_1": {
        userId: "admin_1",
        email: "sidratulmuntahahumaysha@gmail.com",
        role: "ADMIN",
        activePanelId: "",
        syncStatus: "DISCONNECTED",
      },
      "subscribers/rocket_raihan": {
        subscriberKey: "rocket_raihan",
        subscriberId: "Rocket.Raihan",
        claimToken: customClaim,
        linkedUserId: "alice_uid",
      },
    });

    const mockPanelClient = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          normalizedBaseUrl: creds.panelUrl,
          clientCount: 2,
          onlineCount: 1,
          message: "Connected cleanly",
        };
      },
      async fetchFullSnapshot(creds) {
        return {
          normalizedBaseUrl: creds.panelUrl,
          fetchedAtMs: 1_700_000_100_000,
          subscribers: [
            {
              subscriberKey: "rocket_raihan",
              subscriberId: "Rocket.Raihan",
              customerName: "Md Raihan",
              phoneNumber: "01711000111",
              packageName: "30 Mbps Home",
              monthlyFeeBdt: 800,
              dueAmountBdt: 0,
              billingCycle: "Monthly • Due 10th",
              connectionStatus: "ACTIVE",
              rawPanelStatus: "Active",
              zoneArea: "Mirpur",
              subZoneBox: "",
              connectionType: "PPPoE",
              ipAddress: "",
              macAddress: "",
            },
            {
              subscriberKey: "rocket_karim",
              subscriberId: "Rocket.Karim",
              customerName: "Karim Uddin",
              phoneNumber: "01822000222",
              packageName: "20 Mbps Basic",
              monthlyFeeBdt: 600,
              dueAmountBdt: 600,
              billingCycle: "Monthly • Due 10th",
              connectionStatus: "DUE",
              rawPanelStatus: "Active",
              zoneArea: "Uttara",
              subZoneBox: "",
              connectionType: "PPPoE",
              ipAddress: "",
              macAddress: "",
            },
          ],
          monitoringByKey: {
            rocket_raihan: {
              subscriberKey: "rocket_raihan",
              subscriberId: "Rocket.Raihan",
              activeOnline: true,
              monitoringStatus: "Connected",
              liveIp: "103.112.4.18",
              uptime: "1d 02:00:00",
              callerIdMac: "AA:BB:CC:11:22:33",
              rxRate: "22 Mbps",
              txRate: "5 Mbps",
              rxTotal: "12 GB",
              txTotal: "3 GB",
              nasInterface: "ether1",
              pingDetails: "9 ms • 0% loss",
              observedAtMs: 1_700_000_100_000,
            },
          },
        };
      },
    };

    const engine = new CloudSyncEngine(db, null, mockPanelClient);
    const connected = await engine.connectOrReplacePanel({
      userId: "admin_1",
      email: "sidratulmuntahahumaysha@gmail.com",
      displayName: "Rocket Admin",
      panelName: "Primary Fiber Panel",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "reseller_admin",
      password: "panel-secret-password",
    });

    // Vault holds encrypted payload; panel metadata holds zero plaintext passwords
    const vaultDoc = await db
      .collection("server_vault")
      .doc("admin_1")
      .collection("panels")
      .doc(connected.panelId)
      .get();
    assert.ok(vaultDoc.exists);
    const enc = vaultDoc.get("encryptedCredentials");
    assert.equal(enc.includes("panel-secret-password"), false);
    assert.equal(JSON.parse(decryptVaultSecret(enc)).password, "panel-secret-password");

    const panelDoc = await db
      .collection("cloud_accounts")
      .doc("admin_1")
      .collection("panels")
      .doc(connected.panelId)
      .get();
    assert.equal(panelDoc.get("panelPassword"), undefined);
    assert.equal(panelDoc.get("subscriberCount"), 2);
    assert.equal(panelDoc.get("onlineCount"), 1);
    assert.equal(panelDoc.get("offlineCount"), 0);

    // Custom claimToken and linkedUserId preserved; subscriber_claims mirrored
    const raihanGlobal = await db.collection("subscribers").doc("rocket_raihan").get();
    assert.equal(raihanGlobal.get("claimToken"), customClaim);
    assert.equal(raihanGlobal.get("linkedUserId"), "alice_uid");

    const raihanClaimDoc = await db.collection("subscriber_claims").doc(customClaim).get();
    assert.ok(raihanClaimDoc.exists);
    assert.equal(raihanClaimDoc.get("subscriberKey"), "rocket_raihan");
    assert.equal(raihanClaimDoc.get("linkedUserId"), "alice_uid");

    // Brand-new subscriber must NOT receive predictable default PIN token or claim index doc
    const karimGlobal = await db.collection("subscribers").doc("rocket_karim").get();
    const karimToken = karimGlobal.get("claimToken");
    assert.match(karimToken, /^[a-f0-9]{64}$/);
    assert.notEqual(karimToken, sha256Hex("rocket_karim:1133"));
    const karimClaimDoc = await db.collection("subscriber_claims").doc(karimToken).get();
    assert.equal(karimClaimDoc.exists, false);

    // Set preference, take backup, modify, and verify restore writes canonical schema only
    await db.collection("cloud_accounts").doc("admin_1").collection("preferences").doc("default").set({
      userId: "admin_1",
      language: "BN",
      autoBackupEnabled: true,
      monitoringNotificationsEnabled: false,
      noticeAlertsEnabled: true,
    });
    const backupId = await engine.createBackupSnapshot({
      userId: "admin_1",
      panelId: connected.panelId,
      backupType: "MANUAL",
      reason: "Test backup",
    });
    await db.collection("cloud_accounts").doc("admin_1").collection("preferences").doc("default").set({
      userId: "admin_1",
      language: "EN",
      autoBackupEnabled: false,
      monitoringNotificationsEnabled: true,
      noticeAlertsEnabled: false,
    });

    await engine.restoreBackupSnapshot({
      userId: "admin_1",
      panelId: connected.panelId,
      backupId,
    });
    const restoredPref = await db
      .collection("cloud_accounts")
      .doc("admin_1")
      .collection("preferences")
      .doc("default")
      .get();
    assert.equal(restoredPref.get("language"), "BN");
    assert.equal(restoredPref.get("updatedAtMs"), undefined);
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("Cloud Connect Express routes block spoofed/unverified admins, customers, unknown panels, and missing delete phrase", async () => {
  const db = createMemoryFirestore({
    "cloud_accounts/cust_uid": {
      userId: "cust_uid",
      email: "customer@gmail.com",
      role: "CUSTOMER",
      activePanelId: "",
      syncStatus: "DISCONNECTED",
    },
  });
  const fakeAuth = {
    async verifyIdToken(token) {
      if (token === "spoofed-admin-token") {
        return {
          uid: "spoof_uid",
          email: "sidratulmuntahahumaysha@gmail.com",
          email_verified: false,
          name: "Spoof",
        };
      }
      if (token === "customer-token") {
        return {
          uid: "cust_uid",
          email: "customer@gmail.com",
          email_verified: true,
          name: "Customer",
        };
      }
      if (token === "admin-token") {
        return {
          uid: "admin_uid",
          email: "sidratulmuntahahumaysha@gmail.com",
          email_verified: true,
          name: "Admin",
        };
      }
      throw new Error("Invalid token");
    },
  };

  const app = createCloudConnectApp({ db, auth: fakeAuth });
  const server = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => resolve(s));
  });
  try {
    const port = server.address().port;
    const base = `http://127.0.0.1:${port}`;

    // Unverified admin email cannot elevate
    const spoofStatus = await fetch(`${base}/v1/cloud/status`, {
      headers: { Authorization: "Bearer spoofed-admin-token" },
    });
    assert.equal(spoofStatus.status, 200);
    const spoofJson = await spoofStatus.json();
    assert.equal(spoofJson.adminAuthorized, false);
    assert.equal(spoofJson.role, "CUSTOMER");

    const spoofConnect = await fetch(`${base}/v1/cloud/panels/connect`, {
      method: "POST",
      headers: { Authorization: "Bearer spoofed-admin-token", "Content-Type": "application/json" },
      body: JSON.stringify({
        panelUrl: "https://rocketinternet.ispdigital.cloud",
        panelUsername: "a",
        panelPassword: "b",
      }),
    });
    assert.equal(spoofConnect.status, 403);

    // Customer cannot access admin cloud sync/backup endpoints
    for (const endpoint of [
      "/v1/cloud/panels/connect",
      "/v1/cloud/panels/test",
      "/v1/cloud/panels/disconnect",
      "/v1/cloud/sync/trigger",
      "/v1/cloud/backup/create",
      "/v1/cloud/backup/restore",
    ]) {
      const res = await fetch(`${base}${endpoint}`, {
        method: "POST",
        headers: { Authorization: "Bearer customer-token", "Content-Type": "application/json" },
        body: JSON.stringify({ panelId: "p1", backupId: "b1" }),
      });
      assert.equal(res.status, 403, `Expected 403 for customer on ${endpoint}`);
    }

    // Disconnecting non-existent panel returns 404 cleanly
    const missingPanel = await fetch(`${base}/v1/cloud/panels/disconnect`, {
      method: "POST",
      headers: { Authorization: "Bearer admin-token", "Content-Type": "application/json" },
      body: JSON.stringify({ panelId: "does_not_exist" }),
    });
    assert.equal(missingPanel.status, 404);

    // Account delete requires explicit phrase
    const badDelete = await fetch(`${base}/v1/cloud/account/delete`, {
      method: "POST",
      headers: { Authorization: "Bearer customer-token", "Content-Type": "application/json" },
      body: JSON.stringify({ confirmPhrase: "WRONG" }),
    });
    assert.equal(badDelete.status, 400);
  } finally {
    server.close();
  }
});

const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { initializeApp, deleteApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore } = require("firebase-admin/firestore");
const {
  DEFAULT_FIREBASE_PROJECT_ID,
  DEFAULT_FIRESTORE_DATABASE_ID,
  resolveFirebaseAdminConfig,
  resolveFirebaseProjectId,
} = require("../dist/serverEntry");

test("Firebase Admin initialization resolves explicit projectId and loads FIREBASE_SERVICE_ACCOUNT (JSON/Base64) and GOOGLE_APPLICATION_CREDENTIALS", async () => {
  // 1. Default fallback always sets projectId="gen-lang-client-0311178457"
  assert.equal(resolveFirebaseProjectId({}), DEFAULT_FIREBASE_PROJECT_ID);
  assert.equal(DEFAULT_FIREBASE_PROJECT_ID, "gen-lang-client-0311178457");
  const defaultConfig = resolveFirebaseAdminConfig({});
  assert.equal(defaultConfig.projectId, "gen-lang-client-0311178457");
  assert.equal(defaultConfig.options.projectId, "gen-lang-client-0311178457");
  assert.equal(defaultConfig.databaseId, DEFAULT_FIRESTORE_DATABASE_ID);
  assert.equal(defaultConfig.credentialSource, "ADC_DEFAULT");

  // Generate an ephemeral in-memory RSA private key solely for testing cert() parsing
  const { privateKey } = crypto.generateKeyPairSync("rsa", {
    modulusLength: 2048,
    privateKeyEncoding: { type: "pkcs8", format: "pem" },
    publicKeyEncoding: { type: "spki", format: "pem" },
  });
  const sampleServiceAccount = {
    type: "service_account",
    project_id: "gen-lang-client-0311178457",
    client_email: "firebase-adminsdk-test@gen-lang-client-0311178457.iam.gserviceaccount.com",
    private_key: privateKey.replace(/\n/g, "\\n"),
  };
  const jsonPayload = JSON.stringify(sampleServiceAccount);
  const b64Payload = Buffer.from(jsonPayload, "utf8").toString("base64");

  // 2. FIREBASE_SERVICE_ACCOUNT as raw JSON + FIREBASE_PROJECT_ID
  const jsonConfig = resolveFirebaseAdminConfig({
    FIREBASE_PROJECT_ID: "gen-lang-client-0311178457",
    FIREBASE_SERVICE_ACCOUNT: jsonPayload,
  });
  assert.equal(jsonConfig.credentialSource, "FIREBASE_SERVICE_ACCOUNT");
  assert.equal(jsonConfig.projectId, "gen-lang-client-0311178457");
  assert.ok(jsonConfig.options.credential);

  // 3. FIREBASE_SERVICE_ACCOUNT as Base64
  const b64Config = resolveFirebaseAdminConfig({
    FIREBASE_SERVICE_ACCOUNT: b64Payload,
  });
  assert.equal(b64Config.credentialSource, "FIREBASE_SERVICE_ACCOUNT");
  assert.equal(b64Config.projectId, "gen-lang-client-0311178457");
  assert.ok(b64Config.options.credential);

  // Verify real firebase-admin initializeApp + getAuth + getFirestore accept resolved options
  const testApp = initializeApp(b64Config.options, `test-admin-${Date.now()}`);
  try {
    assert.equal(testApp.options.projectId, "gen-lang-client-0311178457");
    assert.ok(getAuth(testApp));
    assert.ok(getFirestore(testApp, b64Config.databaseId));
  } finally {
    await deleteApp(testApp);
  }

  // 4. GOOGLE_APPLICATION_CREDENTIALS pointing to JSON file on disk
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "rocket-sa-test-"));
  const credsFile = path.join(tmpDir, "sa.json");
  try {
    fs.writeFileSync(credsFile, jsonPayload, { mode: 0o600 });
    const fileConfig = resolveFirebaseAdminConfig({
      GOOGLE_APPLICATION_CREDENTIALS: credsFile,
    });
    assert.equal(fileConfig.credentialSource, "GOOGLE_APPLICATION_CREDENTIALS");
    assert.equal(fileConfig.projectId, "gen-lang-client-0311178457");
    assert.ok(fileConfig.options.credential);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test("Decoupled panel connect preserves ACTIVE connection and vault on transient initial sync failure, and flags AUTH_REQUIRED on credential failure", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const db = createMemoryFirestore({
      "admins/admin_uid": { uid: "admin_uid", email: "sidratulmuntahahumaysha@gmail.com" },
    });
    const fakeAuth = {
      async verifyIdToken(token) {
        if (token === "admin-token") {
          return {
            uid: "admin_uid",
            email: "sidratulmuntahahumaysha@gmail.com",
            email_verified: true,
            name: "Rocket Admin",
          };
        }
        throw new Error("Invalid token");
      },
    };

    let syncBehavior = "TRANSIENT_FAIL";
    const mockPanelClient = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          normalizedBaseUrl: creds.panelUrl,
          clientCount: 42,
          onlineCount: 30,
          message: "ISP Panel authenticated cleanly.",
        };
      },
      async fetchFullSnapshot() {
        if (syncBehavior === "TRANSIENT_FAIL") {
          throw new Error("Timeout while reading client table");
        }
        if (syncBehavior === "AUTH_FAIL") {
          throw new Error("ISP Panel authentication required");
        }
        return {
          normalizedBaseUrl: "https://rocketinternet.ispdigital.cloud",
          fetchedAtMs: Date.now(),
          subscribers: [],
          monitoringByKey: {},
        };
      },
    };

    const app = createCloudConnectApp({ db, auth: fakeAuth, panelClient: mockPanelClient });
    const server = await new Promise((resolve) => {
      const s = app.listen(0, "127.0.0.1", () => resolve(s));
    });

    try {
      const port = server.address().port;
      const base = `http://127.0.0.1:${port}`;

      // 1. Connect when verifyAndProbe succeeds but initial sync fails transiently -> HTTP 200, CONNECTED + FAILED sync
      const connectRes = await fetch(`${base}/v1/cloud/panels/connect`, {
        method: "POST",
        headers: {
          Authorization: "Bearer admin-token",
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          panelName: "Rocket Main Panel",
          panelUrl: "https://rocketinternet.ispdigital.cloud",
          panelUsername: "reseller_admin",
          panelPassword: "panel-password-123",
        }),
      });
      assert.equal(connectRes.status, 200);
      const connectJson = await connectRes.json();
      assert.equal(connectJson.ok, true);
      assert.equal(connectJson.connectionStatus, "CONNECTED");
      assert.equal(connectJson.initialSyncStatus, "FAILED");
      assert.match(connectJson.initialSyncError, /Timeout while reading client table/);

      // Vault must still be stored and panel must remain ACTIVE
      const vaultDoc = await db
        .collection("server_vault")
        .doc("admin_uid")
        .collection("panels")
        .doc(connectJson.panelId)
        .get();
      assert.ok(vaultDoc.exists);
      assert.equal(JSON.parse(decryptVaultSecret(vaultDoc.get("encryptedCredentials"))).password, "panel-password-123");

      // /v1/cloud/status must report CONNECTED + lastSyncStatus FAILED + activePanel + panels list
      const statusRes1 = await fetch(`${base}/v1/cloud/status`, {
        headers: { Authorization: "Bearer admin-token" },
      });
      assert.equal(statusRes1.status, 200);
      const statusJson1 = await statusRes1.json();
      assert.equal(statusJson1.activePanelId, connectJson.panelId);
      assert.equal(statusJson1.connectionStatus, "CONNECTED");
      assert.equal(statusJson1.syncStatus, "CONNECTED");
      assert.equal(statusJson1.lastSyncStatus, "FAILED");
      assert.match(statusJson1.syncErrorMessage, /Timeout while reading client table/);
      assert.ok(statusJson1.activePanel);
      assert.equal(statusJson1.activePanel.status, "ACTIVE");
      assert.equal(statusJson1.panels.length, 1);

      // 2. Manual sync trigger fails with panel auth expiry -> status becomes AUTH_REQUIRED
      syncBehavior = "AUTH_FAIL";
      const triggerRes = await fetch(`${base}/v1/cloud/sync/trigger`, {
        method: "POST",
        headers: {
          Authorization: "Bearer admin-token",
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ panelId: connectJson.panelId }),
      });
      assert.equal(triggerRes.status, 502);

      const statusRes2 = await fetch(`${base}/v1/cloud/status`, {
        headers: { Authorization: "Bearer admin-token" },
      });
      assert.equal(statusRes2.status, 200);
      const statusJson2 = await statusRes2.json();
      assert.equal(statusJson2.connectionStatus, "AUTH_REQUIRED");
      assert.equal(statusJson2.syncStatus, "PANEL_AUTH_REQUIRED");
      assert.equal(statusJson2.lastSyncStatus, "AUTH_REQUIRED");
      assert.equal(statusJson2.activePanel.status, "AUTH_REQUIRED");
      assert.equal(statusJson2.activePanel.credentialStatus, "AUTH_FAILED");
    } finally {
      server.close();
    }
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

const {
  IspPanelClient,
  PanelDiagnosticError,
  SimpleCookieJar,
  parseLoginForm,
} = require("../dist/panel/ispPanelClient");

test("SimpleCookieJar splits combined Set-Cookie headers with Expires commas and evicts expired cookies", () => {
  const jar = new SimpleCookieJar();
  const fakeRes1 = {
    headers: {
      get: (name) =>
        name.toLowerCase() === "set-cookie"
          ? "__RequestVerificationToken=csrf123; Path=/; HttpOnly, ASP.NET_SessionId=sess456; Expires=Wed, 15 Dec 2027 12:00:00 GMT, OldSession=gone; Expires=Tue, 15 Dec 2020 12:00:00 GMT, Secondary=ok; Path=/"
          : null,
    },
  };
  jar.absorbFromResponse(fakeRes1);
  assert.deepEqual(jar.getCookieNames(), [
    "__RequestVerificationToken",
    "ASP.NET_SessionId",
    "Secondary",
  ]);
  assert.equal(jar.hasNonCsrfSessionCookie(), true);

  const fakeRes2 = {
    headers: {
      getSetCookie: () => [
        "Secondary=; Path=/",
        "ASP.NET_SessionId=deleted; Max-Age=0; Path=/",
      ],
    },
  };
  jar.absorbFromResponse(fakeRes2);
  assert.deepEqual(jar.getCookieNames(), ["__RequestVerificationToken"]);
  assert.equal(jar.hasNonCsrfSessionCookie(), false);
});

test("parseLoginForm extracts SoftifyBD desktop form fields without duplicating username and falls back to mobile CSRF token", () => {
  const softifyHtml = `
    <form action="/Account/LoginChecker" id="frmUserLogin" method="post">
      <input name="VmAuthTracer.IPAddress" type="hidden" value="" />
      <input type="text" id="Username" name="Username" />
      <input type="password" id="Password" name="Password" />
      <input id="RememberMe" name="RememberMe" type="checkbox" value="true" />
    </form>
    <form action="/Account/LoginChecker" id="frmUserLoginMobile" method="post">
      <input name="__RequestVerificationToken" type="hidden" value="anti-forgery-token-xyz" />
      <input type="text" id="UsernameMobile" name="Username" />
      <input type="password" id="PasswordMobile" name="Password" />
    </form>
  `;
  const parsed = parseLoginForm(softifyHtml);
  assert.ok(parsed);
  assert.equal(parsed.action, "/Account/LoginChecker");
  assert.equal(parsed.usernameField, "Username");
  assert.equal(parsed.passwordField, "Password");
  assert.equal(parsed.csrfField, "__RequestVerificationToken");
  assert.equal(parsed.csrfToken, "anti-forgery-token-xyz");
  assert.equal(parsed.hasRememberMe, true);
  assert.deepEqual(parsed.hiddenFields, [["VmAuthTracer.IPAddress", ""]]);

  assert.equal(parseLoginForm("<div>No login form here</div>"), null);
});

test("IspPanelClient handles SoftifyBD cookie flow, /account/logoff loop, CSRF failures, and /Client/Index fallback", async () => {
  const originalFetch = globalThis.fetch;
  const makeResponse = ({ status = 200, body = "", headers = {} }) => {
    const map = new Map(
      Object.entries(headers).map(([k, v]) => [k.toLowerCase(), v])
    );
    const setCookies = Array.isArray(headers["Set-Cookie"])
      ? headers["Set-Cookie"]
      : headers["Set-Cookie"]
      ? [headers["Set-Cookie"]]
      : [];
    return {
      status,
      headers: {
        get: (k) => {
          const val = map.get(k.toLowerCase());
          return Array.isArray(val) ? val.join(", ") : val ?? null;
        },
        getSetCookie: () => setCookies,
      },
      text: async () => body,
    };
  };

  const loginHtml = `
    <form action="/Account/LoginChecker" id="frmUserLogin" method="post">
      <input name="VmAuthTracer.IPAddress" type="hidden" value="" />
      <input type="text" name="Username" />
      <input type="password" name="Password" />
      <input type="checkbox" name="RememberMe" value="true" />
    </form>
    <form action="/Account/LoginChecker" id="frmUserLoginMobile" method="post">
      <input name="__RequestVerificationToken" type="hidden" value="form-csrf-1" />
      <input type="text" name="Username" />
      <input type="password" name="Password" />
    </form>
    <script>$.post("/Account/UserCredentialsCheck", {});</script>
  `;

  try {
    // 1. Full success with /MACResellerClient/Index 404 -> /Client/Index fallback
    let scenario = "SUCCESS_FALLBACK";
    globalThis.fetch = async (url, init = {}) => {
      const path = new URL(url).pathname;
      if (scenario === "TIMEOUT") {
        const err = new Error("The operation was aborted");
        err.name = "AbortError";
        throw err;
      }
      if (path === "/Account/Login") {
        if (scenario === "FORM_MISMATCH") {
          return makeResponse({ status: 200, body: "<html><body>Maintenance</body></html>" });
        }
        if (scenario === "CSRF_MISSING") {
          return makeResponse({
            status: 200,
            headers: { "Set-Cookie": "__RequestVerificationToken=cookie-csrf; Path=/" },
            body: `<form action="/Account/LoginChecker" method="post"><input type="text" name="Username"/><input type="password" name="Password"/></form>`,
          });
        }
        return makeResponse({
          status: 200,
          headers: {
            "Set-Cookie": [
              "__RequestVerificationToken=cookie-csrf; Path=/; HttpOnly",
              "UserIdUserRoleAndUserName=; Path=/",
            ],
          },
          body: loginHtml,
        });
      }
      if (path === "/Account/UserCredentialsCheck") {
        if (scenario === "BAD_CREDS") {
          return makeResponse({
            status: 200,
            body: JSON.stringify({ CHKStatus: false, MSG: "Your username or password is invalid" }),
          });
        }
        return makeResponse({ status: 200, body: JSON.stringify({ CHKStatus: true }) });
      }
      if (path === "/Account/LoginChecker") {
        const bodyText = String(init.body || "");
        assert.ok(bodyText.includes("Username=reseller1"), "Must send exact Username field");
        assert.equal(bodyText.includes("UserName="), false, "Must not duplicate UserName field");
        assert.ok(bodyText.includes("__RequestVerificationToken=form-csrf-1"));
        if (scenario === "BACKEND_502") {
          return makeResponse({ status: 502, body: "Bad Gateway" });
        }
        return makeResponse({
          status: 302,
          headers: {
            Location: "/",
            "Set-Cookie": ".AspNet.ApplicationCookie=session-token-abc; Path=/; HttpOnly",
          },
        });
      }
      if (path === "/") {
        return makeResponse({ status: 200, body: "<html><body>Dashboard</body></html>" });
      }
      if (path === "/MACResellerClient/Index") {
        if (scenario === "LOGOFF_LOOP") {
          return makeResponse({ status: 302, headers: { Location: "/account/logoff" } });
        }
        if (scenario === "DASHBOARD_500") {
          return makeResponse({ status: 500, body: "Server Exception" });
        }
        if (scenario === "SUCCESS_FALLBACK") {
          return makeResponse({ status: 404, body: "Not Found" });
        }
      }
      if (path === "/account/logoff") {
        return makeResponse({ status: 302, headers: { Location: "/Account/Login" } });
      }
      if (path === "/Client/Index") {
        assert.ok(String(init.headers?.Cookie || "").includes(".AspNet.ApplicationCookie=session-token-abc"));
        return makeResponse({
          status: 200,
          body: `<table><tr><th>SL</th><th>ID/IP</th><th>Customer Name</th><th>Phone</th><th>Package</th><th>Monthly Bill</th><th>Due</th><th>Status</th></tr><tr><td>1</td><td>Rocket.Test</td><td>Test User</td><td>01700000000</td><td>20M</td><td>600</td><td>0</td><td>Active</td></tr></table>`,
        });
      }
      if (path === "/MACResellerMonitoring/Index") {
        return makeResponse({
          status: 200,
          body: `<table><tr><th>SL</th><th>PPPoE ID</th><th>IP Address</th><th>Caller ID</th><th>Uptime</th><th>RX Rate</th><th>TX Rate</th><th>Status</th></tr><tr><td>1</td><td>Rocket.Test</td><td>10.10.10.2</td><td>AA:BB:CC:DD:EE:FF</td><td>1d</td><td>10M</td><td>5M</td><td>Connected</td></tr></table>`,
        });
      }
      return makeResponse({ status: 404, body: "Not Found" });
    };

    const client = new IspPanelClient();
    const creds = {
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "reseller1",
      password: "secret",
    };

    const ok = await client.verifyAndProbe(creds);
    assert.equal(ok.authenticated, true);
    assert.equal(ok.code, "AUTH_SUCCESS");
    assert.equal(ok.statusLabel, "Authentication Successful");
    assert.equal(ok.clientCount, 1);
    assert.equal(ok.onlineCount, 1);

    scenario = "BAD_CREDS";
    await assert.rejects(() => client.verifyAndProbe(creds), (e) => e instanceof PanelDiagnosticError && e.code === "INVALID_CREDENTIALS");

    scenario = "FORM_MISMATCH";
    await assert.rejects(() => client.verifyAndProbe(creds), (e) => e instanceof PanelDiagnosticError && e.code === "LOGIN_FORM_MISMATCH");

    scenario = "CSRF_MISSING";
    await assert.rejects(() => client.verifyAndProbe(creds), (e) => e instanceof PanelDiagnosticError && e.code === "CSRF_VALIDATION_FAILED");

    scenario = "LOGOFF_LOOP";
    await assert.rejects(() => client.verifyAndProbe(creds), (e) => e instanceof PanelDiagnosticError && e.code === "SESSION_COOKIE_FAILED");

    scenario = "DASHBOARD_500";
    await assert.rejects(() => client.verifyAndProbe(creds), (e) => e instanceof PanelDiagnosticError && e.code === "DASHBOARD_ACCESS_FAILED");

    scenario = "BACKEND_502";
    await assert.rejects(() => client.verifyAndProbe(creds), (e) => e instanceof PanelDiagnosticError && e.code === "BACKEND_API_ERROR");

    scenario = "TIMEOUT";
    await assert.rejects(() => client.verifyAndProbe(creds), (e) => e instanceof PanelDiagnosticError && e.code === "CONNECTION_TIMEOUT");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("POST /v1/cloud/panels/test returns structured diagnostic payloads for success and all failure categories", async () => {
  const db = createMemoryFirestore({
    "admins/admin_uid": { uid: "admin_uid", email: "sidratulmuntahahumaysha@gmail.com" },
  });
  const fakeAuth = {
    async verifyIdToken(token) {
      if (token === "admin-token") {
        return { uid: "admin_uid", email: "sidratulmuntahahumaysha@gmail.com", email_verified: true, name: "Admin" };
      }
      throw new Error("Invalid token");
    },
  };

  let mode = "SUCCESS";
  const mockPanelClient = {
    async verifyAndProbe() {
      switch (mode) {
        case "SUCCESS":
          return {
            authenticated: true,
            code: "AUTH_SUCCESS",
            statusLabel: "Authentication Successful",
            normalizedBaseUrl: "https://rocketinternet.ispdigital.cloud",
            clientCount: 15,
            onlineCount: 12,
            message: "Authentication Successful",
          };
        case "INVALID_CREDENTIALS":
          throw new PanelDiagnosticError("INVALID_CREDENTIALS", "Invalid Credentials", "CREDENTIALS_CHECK", "Invalid password");
        case "CSRF_VALIDATION_FAILED":
          throw new PanelDiagnosticError("CSRF_VALIDATION_FAILED", "CSRF Validation Failed", "LOGIN_POST", "Missing token");
        case "SESSION_COOKIE_FAILED":
          throw new PanelDiagnosticError("SESSION_COOKIE_FAILED", "Session/Cookie Failed", "DASHBOARD_PROBE", "Cookie rejected");
        case "DASHBOARD_ACCESS_FAILED":
          throw new PanelDiagnosticError("DASHBOARD_ACCESS_FAILED", "Dashboard Access Failed", "DASHBOARD_PROBE", "HTTP 500");
        case "CONNECTION_TIMEOUT":
          throw new PanelDiagnosticError("CONNECTION_TIMEOUT", "Connection Timeout", "LOGIN_PAGE_FETCH", "Timed out");
        default:
          throw new PanelDiagnosticError("LOGIN_FORM_MISMATCH", "Login Form Mismatch", "LOGIN_FORM_PARSE", "Form missing");
      }
    },
  };

  const app = createCloudConnectApp({ db, auth: fakeAuth, panelClient: mockPanelClient });
  const server = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => resolve(s));
  });
  try {
    const base = `http://127.0.0.1:${server.address().port}`;
    const callTest = (nextMode) => {
      mode = nextMode;
      return fetch(`${base}/v1/cloud/panels/test`, {
        method: "POST",
        headers: { Authorization: "Bearer admin-token", "Content-Type": "application/json" },
        body: JSON.stringify({
          panelUrl: "https://rocketinternet.ispdigital.cloud",
          panelUsername: "admin",
          panelPassword: "secret",
        }),
      });
    };

    const okRes = await callTest("SUCCESS");
    assert.equal(okRes.status, 200);
    const okJson = await okRes.json();
    assert.equal(okJson.ok, true);
    assert.equal(okJson.code, "AUTH_SUCCESS");
    assert.equal(okJson.statusLabel, "Authentication Successful");
    assert.equal(okJson.clientCount, 15);
    assert.equal(okJson.onlineCount, 12);

    const cases = [
      ["INVALID_CREDENTIALS", 401, "Invalid Credentials"],
      ["CSRF_VALIDATION_FAILED", 401, "CSRF Validation Failed"],
      ["SESSION_COOKIE_FAILED", 401, "Session/Cookie Failed"],
      ["DASHBOARD_ACCESS_FAILED", 502, "Dashboard Access Failed"],
      ["CONNECTION_TIMEOUT", 504, "Connection Timeout"],
      ["LOGIN_FORM_MISMATCH", 400, "Login Form Mismatch"],
    ];
    for (const [m, expectedStatus, expectedLabel] of cases) {
      const r = await callTest(m);
      assert.equal(r.status, expectedStatus);
      const j = await r.json();
      assert.equal(j.ok, false);
      assert.equal(j.authenticated, false);
      assert.equal(j.code, m);
      assert.equal(j.statusLabel, expectedLabel);
    }
  } finally {
    server.close();
  }
});

test("UpdateManager blocks non-rollback versionCode and versionName regressions", async () => {
  const db = createMemoryFirestore();
  const manager = new UpdateManager(db);

  await manager.publishRelease({
    appId: "rocket_isp_manager",
    versionCode: 35,
    versionName: "1.3.0",
    releaseTag: "manager-v1.3.0",
    apkDownloadUrl: "https://github.com/sln247/ApK/releases/download/manager-v1.3.0/RocketISPManager.apk",
    apkSha256: sha256Hex("mgr-v35"),
    signingCertSha256: sha256Hex("cert-mgr"),
    actorUid: "github_actions_ci",
  });

  // Lower versionCode must fail
  await assert.rejects(
    () =>
      manager.publishRelease({
        appId: "rocket_isp_manager",
        versionCode: 21,
        versionName: "1.3.1",
        releaseTag: "manager-v1.3.1",
        apkDownloadUrl: "https://github.com/sln247/ApK/releases/download/manager-v1.3.1/RocketISPManager.apk",
        actorUid: "github_actions_ci",
      }),
    /Version regression blocked/
  );

  // Higher versionCode with older versionName (e.g. 1.2.6 over 1.3.0) without rollback must fail
  await assert.rejects(
    () =>
      manager.publishRelease({
        appId: "rocket_isp_manager",
        versionCode: 36,
        versionName: "1.2.6",
        releaseTag: "manager-v1.2.6",
        apkDownloadUrl: "https://github.com/sln247/ApK/releases/download/manager-v1.2.6/RocketISPManager.apk",
        actorUid: "github_actions_ci",
      }),
    /Version name regression blocked/
  );

  // Sequential next build succeeds
  const next = await manager.publishRelease({
    appId: "rocket_isp_manager",
    versionCode: 36,
    versionName: "1.3.1",
    releaseTag: "manager-v1.3.1",
    apkDownloadUrl: "https://github.com/sln247/ApK/releases/download/manager-v1.3.1/RocketISPManager.apk",
    apkSha256: sha256Hex("mgr-v36"),
    signingCertSha256: sha256Hex("cert-mgr"),
    actorUid: "github_actions_ci",
  });
  assert.equal(next.versionCode, 36);
  assert.equal(next.versionName, "1.3.1");
});

test("Monitoring Active/Offline: Offline is never Total minus Online and comes strictly from monitoring status", async () => {
  const monHtmlWithMixedStatus = `
    <table>
      <tr><th>SL</th><th>PPPoE ID</th><th>IP Address</th><th>Caller ID</th><th>Uptime</th><th>RX Rate</th><th>TX Rate</th><th>Status</th></tr>
      <tr><td>1</td><td>user.connected</td><td>103.112.4.11</td><td>AA:11</td><td>1d</td><td>10 Mbps</td><td>5 Mbps</td><td>Connected</td></tr>
      <tr><td>2</td><td>user.disconnected</td><td>103.112.4.12</td><td>AA:22</td><td>0s</td><td>0 bps</td><td>0 bps</td><td>Disconnected</td></tr>
      <tr><td>3</td><td>user.down</td><td>103.112.4.13</td><td>AA:33</td><td>0s</td><td>0 bps</td><td>0 bps</td><td>Offline</td></tr>
    </table>
  `;

  const monRecords = extractMonitoringFromHtml(monHtmlWithMixedStatus, 1_700_000_200_000);
  assert.equal(Object.keys(monRecords).length, 3);
  assert.equal(monRecords["user_connected"].activeOnline, true);
  assert.equal(monRecords["user_connected"].monitoringStatus, "Connected");
  assert.equal(monRecords["user_disconnected"].activeOnline, false);
  assert.equal(monRecords["user_disconnected"].monitoringStatus, "Disconnected");
  assert.equal(monRecords["user_down"].activeOnline, false);
  assert.equal(monRecords["user_down"].monitoringStatus, "Offline");

  // In sync engine, test with 5 subscribers in client list, but only 1 online and 1 offline in monitoring.
  // 3 unmonitored subscribers MUST NOT be counted as offline!
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const db = createMemoryFirestore({
      "cloud_accounts/admin_test": {
        userId: "admin_test",
        email: "admin@rocket.net",
        role: "ADMIN",
        activePanelId: "",
        syncStatus: "DISCONNECTED",
      },
    });

    const mockPanel = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          normalizedBaseUrl: creds.panelUrl,
          clientCount: 5,
          onlineCount: 1,
          offlineCount: 1,
          message: "Probe ok",
        };
      },
      async fetchFullSnapshot(creds) {
        return {
          normalizedBaseUrl: creds.panelUrl,
          fetchedAtMs: 1_700_000_300_000,
          subscribers: [
            { subscriberKey: "u1", subscriberId: "u1", customerName: "User 1", phoneNumber: "017", packageName: "P", monthlyFeeBdt: 500, dueAmountBdt: 0, billingCycle: "M", connectionStatus: "ACTIVE", rawPanelStatus: "Active", zoneArea: "", subZoneBox: "", connectionType: "PPPoE", ipAddress: "", macAddress: "" },
            { subscriberKey: "u2", subscriberId: "u2", customerName: "User 2", phoneNumber: "018", packageName: "P", monthlyFeeBdt: 500, dueAmountBdt: 500, billingCycle: "M", connectionStatus: "DUE", rawPanelStatus: "Active", zoneArea: "", subZoneBox: "", connectionType: "PPPoE", ipAddress: "", macAddress: "" },
            { subscriberKey: "u3", subscriberId: "u3", customerName: "User 3", phoneNumber: "019", packageName: "P", monthlyFeeBdt: 500, dueAmountBdt: 0, billingCycle: "M", connectionStatus: "SUSPENDED", rawPanelStatus: "Suspended", zoneArea: "", subZoneBox: "", connectionType: "PPPoE", ipAddress: "", macAddress: "" },
            { subscriberKey: "u4", subscriberId: "u4", customerName: "User 4", phoneNumber: "016", packageName: "P", monthlyFeeBdt: 500, dueAmountBdt: 0, billingCycle: "M", connectionStatus: "ACTIVE", rawPanelStatus: "Active", zoneArea: "", subZoneBox: "", connectionType: "PPPoE", ipAddress: "", macAddress: "" },
            { subscriberKey: "u5", subscriberId: "u5", customerName: "User 5", phoneNumber: "015", packageName: "P", monthlyFeeBdt: 500, dueAmountBdt: 0, billingCycle: "M", connectionStatus: "ACTIVE", rawPanelStatus: "Active", zoneArea: "", subZoneBox: "", connectionType: "PPPoE", ipAddress: "", macAddress: "" },
          ],
          monitoringByKey: {
            u1: { subscriberKey: "u1", subscriberId: "u1", activeOnline: true, monitoringStatus: "Online", liveIp: "10.0.0.1", uptime: "1h", callerIdMac: "", rxRate: "", txRate: "", rxTotal: "", txTotal: "", nasInterface: "", pingDetails: "", observedAtMs: 1_700_000_300_000 },
            u2: { subscriberKey: "u2", subscriberId: "u2", activeOnline: false, monitoringStatus: "Disconnected", liveIp: "", uptime: "0s", callerIdMac: "", rxRate: "", txRate: "", rxTotal: "", txTotal: "", nasInterface: "", pingDetails: "", observedAtMs: 1_700_000_300_000 },
          },
        };
      },
    };

    const engine = new CloudSyncEngine(db, null, mockPanel);
    const conn = await engine.connectOrReplacePanel({
      userId: "admin_test",
      email: "admin@rocket.net",
      displayName: "Admin",
      panelName: "P1",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "u",
      password: "p",
    });

    assert.equal(conn.syncedCount, 5);
    assert.equal(conn.onlineCount, 1); // Only u1 is online
    assert.equal(conn.offlineCount, 1); // Only u2 is explicitly disconnected in monitoring. NOT 5 - 1 = 4!

    const panel = await db.collection("cloud_accounts").doc("admin_test").collection("panels").doc(conn.panelId).get();
    assert.equal(panel.get("subscriberCount"), 5);
    assert.equal(panel.get("onlineCount"), 1);
    assert.equal(panel.get("offlineCount"), 1); // Strict: exactly 1, NOT 4!

    const u1Snap = await db.collection("subscribers").doc("u1").get();
    assert.equal(u1Snap.get("activeOnline"), true);
    assert.equal(u1Snap.get("hasMonitoringSnapshot"), true);

    const u2Snap = await db.collection("subscribers").doc("u2").get();
    assert.equal(u2Snap.get("activeOnline"), false);
    assert.equal(u2Snap.get("hasMonitoringSnapshot"), true);
    assert.equal(u2Snap.get("monitoringStatus"), "Disconnected");

    const u3Snap = await db.collection("subscribers").doc("u3").get();
    assert.equal(u3Snap.get("activeOnline"), false);
    assert.equal(u3Snap.get("hasMonitoringSnapshot"), false); // Not in monitoring! Must NOT be classified as offline
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("Strict Monitoring Classification: exact Online/Connected and Offline/Disconnected only, excluding non-standard statuses", async () => {
  assert.equal(classifyMonitoringStatus("Online"), "ONLINE");
  assert.equal(classifyMonitoringStatus("Connected"), "ONLINE");
  assert.equal(classifyMonitoringStatus("  connected  "), "ONLINE");
  assert.equal(classifyMonitoringStatus("Offline"), "OFFLINE");
  assert.equal(classifyMonitoringStatus("Disconnected"), "OFFLINE");
  assert.equal(classifyMonitoringStatus("  DISCONNECTED "), "OFFLINE");

  for (const excluded of [
    "Suspended",
    "Inactive",
    "Down",
    "Up",
    "Running",
    "Active",
    "true",
    "false",
    "yes",
    "no",
    "Not Connected",
    "Online Soon",
    "Offline Pending",
    "",
    "UnknownStatus",
  ]) {
    assert.equal(
      classifyMonitoringStatus(excluded),
      "UNKNOWN",
      `Expected '${excluded}' to be UNKNOWN`
    );
  }

  const html = `
    <table>
      <tr><th>SL</th><th>ID/IP</th><th>Status</th></tr>
      <tr><td>1</td><td>user.connected</td><td>Connected</td></tr>
      <tr><td>2</td><td>user.online</td><td>Online</td></tr>
      <tr><td>3</td><td>user.disconnected</td><td>Disconnected</td></tr>
      <tr><td>4</td><td>user.offline</td><td>Offline</td></tr>
      <tr><td>5</td><td>user.active</td><td>Active</td></tr>
      <tr><td>6</td><td>user.empty</td><td></td></tr>
      <tr><td>7</td><td>user.unknown</td><td>UnknownStatus</td></tr>
      <tr><td>8</td><td>user.suspended</td><td>Suspended</td></tr>
      <tr><td>9</td><td>user.inactive</td><td>Inactive</td></tr>
      <tr><td>10</td><td>user.down</td><td>Down</td></tr>
      <tr><td>11</td><td>user.up</td><td>Up</td></tr>
      <tr><td>12</td><td>user.running</td><td>Running</td></tr>
      <tr><td>13</td><td>user.true</td><td>true</td></tr>
      <tr><td>14</td><td>user.false</td><td>false</td></tr>
      <tr><td>15</td><td>user.yes</td><td>yes</td></tr>
      <tr><td>16</td><td>user.no</td><td>no</td></tr>
      <tr><td>17</td><td>user.notconn</td><td>Not Connected</td></tr>
    </table>
  `;
  const mon = extractMonitoringFromHtml(html, 1_700_000_000_000);
  assert.equal(mon["user_connected"].activeOnline, true);
  assert.equal(mon["user_online"].activeOnline, true);
  assert.equal(mon["user_disconnected"].activeOnline, false);
  assert.equal(mon["user_offline"].activeOnline, false);
  assert.equal(mon["user_active"].activeOnline, false);
  assert.equal(mon["user_empty"].activeOnline, false);
  assert.equal(mon["user_empty"].monitoringStatus, "");
  assert.equal(mon["user_unknown"].activeOnline, false);
  assert.equal(mon["user_suspended"].activeOnline, false);
  assert.equal(mon["user_inactive"].activeOnline, false);
  assert.equal(mon["user_down"].activeOnline, false);
  assert.equal(mon["user_up"].activeOnline, false);
  assert.equal(mon["user_running"].activeOnline, false);
  assert.equal(mon["user_true"].activeOnline, false);
  assert.equal(mon["user_false"].activeOnline, false);
  assert.equal(mon["user_yes"].activeOnline, false);
  assert.equal(mon["user_no"].activeOnline, false);
  assert.equal(mon["user_notconn"].activeOnline, false);

  // SyncEngine integration test: mixed ONLINE, OFFLINE, and excluded statuses together
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const db = createMemoryFirestore({
      "cloud_accounts/admin_13": {
        userId: "admin_13",
        email: "admin@rocket.net",
        role: "ADMIN",
        activePanelId: "",
        syncStatus: "DISCONNECTED",
      },
    });

    const excludedStatuses = [
      ["user_active", "Active"],
      ["user_suspended", "Suspended"],
      ["user_inactive", "Inactive"],
      ["user_down", "Down"],
      ["user_up", "Up"],
      ["user_running", "Running"],
      ["user_true", "true"],
      ["user_false", "false"],
      ["user_yes", "yes"],
      ["user_no", "no"],
      ["user_notconn", "Not Connected"],
      ["user_empty", ""],
    ];

    const subscribers = [
      { subscriberKey: "user_connected", subscriberId: "user.connected", customerName: "C1", phoneNumber: "017", packageName: "P", monthlyFeeBdt: 500, dueAmountBdt: 0, billingCycle: "M", connectionStatus: "ACTIVE", rawPanelStatus: "Active", zoneArea: "", subZoneBox: "", connectionType: "PPPoE", ipAddress: "", macAddress: "" },
      { subscriberKey: "user_disconnected", subscriberId: "user.disconnected", customerName: "C2", phoneNumber: "017", packageName: "P", monthlyFeeBdt: 500, dueAmountBdt: 0, billingCycle: "M", connectionStatus: "ACTIVE", rawPanelStatus: "Active", zoneArea: "", subZoneBox: "", connectionType: "PPPoE", ipAddress: "", macAddress: "" },
      { subscriberKey: "user_online", subscriberId: "user.online", customerName: "C3", phoneNumber: "017", packageName: "P", monthlyFeeBdt: 500, dueAmountBdt: 0, billingCycle: "M", connectionStatus: "ACTIVE", rawPanelStatus: "Active", zoneArea: "", subZoneBox: "", connectionType: "PPPoE", ipAddress: "", macAddress: "" },
      { subscriberKey: "user_offline", subscriberId: "user.offline", customerName: "C4", phoneNumber: "017", packageName: "P", monthlyFeeBdt: 500, dueAmountBdt: 0, billingCycle: "M", connectionStatus: "ACTIVE", rawPanelStatus: "Active", zoneArea: "", subZoneBox: "", connectionType: "PPPoE", ipAddress: "", macAddress: "" },
      ...excludedStatuses.map(([k], i) => ({
        subscriberKey: k,
        subscriberId: `u.${k}`,
        customerName: `Ex${i}`,
        phoneNumber: "017",
        packageName: "P",
        monthlyFeeBdt: 500,
        dueAmountBdt: 0,
        billingCycle: "M",
        connectionStatus: "ACTIVE",
        rawPanelStatus: "Active",
        zoneArea: "",
        subZoneBox: "",
        connectionType: "PPPoE",
        ipAddress: "",
        macAddress: "",
      })),
    ];

    const monitoringByKey = {
      user_connected: { subscriberKey: "user_connected", subscriberId: "user.connected", activeOnline: true, monitoringStatus: "Connected", liveIp: "10.0.0.1", uptime: "1h", callerIdMac: "", rxRate: "", txRate: "", rxTotal: "", txTotal: "", nasInterface: "", pingDetails: "", observedAtMs: 1_700_000_500_000 },
      user_online: { subscriberKey: "user_online", subscriberId: "user.online", activeOnline: true, monitoringStatus: "Online", liveIp: "10.0.0.2", uptime: "1h", callerIdMac: "", rxRate: "", txRate: "", rxTotal: "", txTotal: "", nasInterface: "", pingDetails: "", observedAtMs: 1_700_000_500_000 },
      user_disconnected: { subscriberKey: "user_disconnected", subscriberId: "user.disconnected", activeOnline: false, monitoringStatus: "Disconnected", liveIp: "", uptime: "0s", callerIdMac: "", rxRate: "", txRate: "", rxTotal: "", txTotal: "", nasInterface: "", pingDetails: "", observedAtMs: 1_700_000_500_000 },
      user_offline: { subscriberKey: "user_offline", subscriberId: "user.offline", activeOnline: false, monitoringStatus: "Offline", liveIp: "", uptime: "0s", callerIdMac: "", rxRate: "", txRate: "", rxTotal: "", txTotal: "", nasInterface: "", pingDetails: "", observedAtMs: 1_700_000_500_000 },
      user_absent: { subscriberKey: "user_absent", subscriberId: "user.absent", activeOnline: true, monitoringStatus: "Connected", liveIp: "10.0.0.4", uptime: "2h", callerIdMac: "", rxRate: "", txRate: "", rxTotal: "", txTotal: "", nasInterface: "", pingDetails: "", observedAtMs: 1_700_000_500_000 },
    };
    for (const [k, st] of excludedStatuses) {
      monitoringByKey[k] = {
        subscriberKey: k,
        subscriberId: `u.${k}`,
        activeOnline: st === "Up" || st === "Running" || st === "Active" || st === "true" || st === "yes", // even if upstream boolean was wrong, syncEngine must trust strict monitoringStatus!
        monitoringStatus: st,
        liveIp: "",
        uptime: "",
        callerIdMac: "",
        rxRate: "",
        txRate: "",
        rxTotal: "",
        txTotal: "",
        nasInterface: "",
        pingDetails: "",
        observedAtMs: 1_700_000_500_000,
      };
    }

    const mockPanel = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          normalizedBaseUrl: creds.panelUrl,
          clientCount: subscribers.length,
          onlineCount: 2,
          offlineCount: 2,
          message: "Probe ok",
        };
      },
      async fetchFullSnapshot(creds) {
        return {
          normalizedBaseUrl: creds.panelUrl,
          fetchedAtMs: 1_700_000_500_000,
          subscribers,
          monitoringByKey,
        };
      },
    };

    const engine = new CloudSyncEngine(db, null, mockPanel);
    const syncRes = await engine.connectOrReplacePanel({
      userId: "admin_13",
      email: "admin@rocket.net",
      displayName: "Admin",
      panelName: "P1",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "u",
      password: "p",
    });

    const panelDoc = await db.collection("cloud_accounts").doc("admin_13").collection("panels").doc(syncRes.panelId).get();
    assert.equal(panelDoc.get("onlineCount"), 3); // user_connected + user_online + user_absent
    assert.equal(panelDoc.get("offlineCount"), 2); // user_disconnected + user_offline

    // Empty monitoringStatus must never fabricate "Offline"
    const emptySubSnap = await db.collection("subscribers").doc("user_empty").get();
    assert.equal(emptySubSnap.get("activeOnline"), false);
    assert.equal(emptySubSnap.get("monitoringStatus"), "");

    // Excluded statuses like Up, Running, Active, true, yes must have activeOnline=false
    for (const [k] of excludedStatuses) {
      const snap = await db.collection("subscribers").doc(k).get();
      assert.equal(snap.get("activeOnline"), false, `Expected ${k} activeOnline=false`);
    }
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("extractMonitoringFromHtml never scans unrelated cells, parses status-only headers, and pagination rejects off-origin URLs", () => {
  // No status column -> even if customer/note cell contains "Online" or "Offline", must remain UNKNOWN
  const noStatusColHtml = `
    <table>
      <tr><th>SL</th><th>PPPoE ID</th><th>Customer Name</th><th>IP Address</th><th>Uptime</th><th>RX Rate</th><th>TX Rate</th></tr>
      <tr><td>1</td><td>user_fake_on</td><td>Online Store</td><td>10.0.0.10</td><td>1h</td><td>5M</td><td>2M</td></tr>
      <tr><td>2</td><td>user_fake_off</td><td>Offline Cafe</td><td>10.0.0.11</td><td>0s</td><td>0</td><td>0</td></tr>
    </table>
  `;
  const noStatusParsed = extractMonitoringFromHtml(noStatusColHtml, 1_700_000_000_000);
  assert.equal(noStatusParsed.user_fake_on.monitoringStatus, "");
  assert.equal(noStatusParsed.user_fake_on.activeOnline, false);
  assert.equal(classifyMonitoringStatus(noStatusParsed.user_fake_on.monitoringStatus), "UNKNOWN");
  assert.equal(noStatusParsed.user_fake_off.monitoringStatus, "");
  assert.equal(classifyMonitoringStatus(noStatusParsed.user_fake_off.monitoringStatus), "UNKNOWN");

  // Header with only User + Status (no uptime/ip/rx) is still detected as header row
  const minimalHeaderHtml = `
    <table>
      <tr><th>User</th><th>Status</th><th>Note</th></tr>
      <tr><td>user_ws</td><td>  Online  </td><td>ok</td></tr>
      <tr><td>user_dis</td><td>Disconnected</td><td>ok</td></tr>
      <tr><td>user_act</td><td>Active</td><td>ok</td></tr>
    </table>
  `;
  const minimalParsed = extractMonitoringFromHtml(minimalHeaderHtml, 1_700_000_000_000);
  assert.equal(minimalParsed.user, undefined);
  assert.equal(classifyMonitoringStatus(minimalParsed.user_ws.monitoringStatus), "ONLINE");
  assert.equal(classifyMonitoringStatus(minimalParsed.user_dis.monitoringStatus), "OFFLINE");
  assert.equal(classifyMonitoringStatus(minimalParsed.user_act.monitoringStatus), "UNKNOWN");

  // Pagination extractor allows same-origin /MACResellerMonitoring links only
  const pageHtml = `
    <div>
      <a href="/MACResellerMonitoring/Index?page=2">2</a>
      <a href="https://rocketinternet.ispdigital.cloud/MACResellerMonitoring/Index?page=3&amp;size=50">3</a>
      <a href="https://evil.example.com/MACResellerMonitoring/Index?page=4">bad-origin</a>
      <a href="/Client/Index?page=2">wrong-path</a>
      <a href="/MACResellerMonitoring/Details">no-page-param</a>
    </div>
  `;
  const urls = extractMonitoringPaginationUrls(
    pageHtml,
    "https://rocketinternet.ispdigital.cloud",
    "/MACResellerMonitoring/Index"
  );
  assert.deepEqual(urls, [
    "https://rocketinternet.ispdigital.cloud/MACResellerMonitoring/Index?page=2",
    "https://rocketinternet.ispdigital.cloud/MACResellerMonitoring/Index?page=3&size=50",
  ]);
});

test("IspPanelClient fetchFullSnapshot crawls monitoring pagination and marks HTTP 500 monitoring endpoint incomplete", async () => {
  const originalFetch = globalThis.fetch;
  const makeResponse = ({ status = 200, body = "", headers = {} }) => {
    const map = new Map(Object.entries(headers).map(([k, v]) => [k.toLowerCase(), v]));
    const setCookies = Array.isArray(headers["Set-Cookie"])
      ? headers["Set-Cookie"]
      : headers["Set-Cookie"]
      ? [headers["Set-Cookie"]]
      : [];
    return {
      status,
      headers: {
        get: (k) => {
          const val = map.get(k.toLowerCase());
          return Array.isArray(val) ? val.join(", ") : val ?? null;
        },
        getSetCookie: () => setCookies,
      },
      text: async () => body,
    };
  };

  let monMode = "PAGINATED";
  globalThis.fetch = async (url) => {
    const u = new URL(url);
    if (u.pathname === "/Account/Login") {
      return makeResponse({
        headers: { "Set-Cookie": "__RequestVerificationToken=csrf; Path=/" },
        body: `<form action="/Account/LoginChecker" method="post"><input type="hidden" name="__RequestVerificationToken" value="csrf"/><input type="text" name="Username"/><input type="password" name="Password"/></form>`,
      });
    }
    if (u.pathname === "/Account/LoginChecker") {
      return makeResponse({
        status: 302,
        headers: { Location: "/", "Set-Cookie": ".AspNet.ApplicationCookie=ok; Path=/" },
      });
    }
    if (u.pathname === "/") return makeResponse({ body: "<html>Dashboard</html>" });
    if (u.pathname === "/MACResellerClient/Index") {
      return makeResponse({
        body: `<table><tr><th>SL</th><th>ID/IP</th><th>Customer Name</th><th>Phone</th><th>Package</th><th>Monthly Bill</th><th>Due</th><th>Status</th></tr><tr><td>1</td><td>u1</td><td>One</td><td>017</td><td>20M</td><td>500</td><td>0</td><td>Active</td></tr></table>`,
      });
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      if (monMode === "HTTP_500") {
        return makeResponse({ status: 500, body: "Internal Server Error" });
      }
      if (u.searchParams.get("page") === "2") {
        return makeResponse({
          body: `<table><tr><th>SL</th><th>PPPoE ID</th><th>Status</th></tr><tr><td>2</td><td>u2</td><td>Offline</td></tr></table>`,
        });
      }
      return makeResponse({
        body: `<table><tr><th>SL</th><th>PPPoE ID</th><th>Status</th></tr><tr><td>1</td><td>u1</td><td>Online</td></tr></table><a href="/MACResellerMonitoring/Index?page=2">Next</a>`,
      });
    }
    return makeResponse({ status: 404, body: "Not Found" });
  };

  try {
    const client = new IspPanelClient();
    const creds = { panelUrl: "https://rocketinternet.ispdigital.cloud", username: "a", password: "b" };

    const paged = await client.fetchFullSnapshot(creds);
    assert.equal(paged.monitoringComplete, true);
    assert.equal(paged.monitoringPagesFetched, 2);
    assert.equal(classifyMonitoringStatus(paged.monitoringByKey.u1.monitoringStatus), "ONLINE");
    assert.equal(classifyMonitoringStatus(paged.monitoringByKey.u2.monitoringStatus), "OFFLINE");

    monMode = "HTTP_500";
    const incomplete = await client.fetchFullSnapshot(creds);
    assert.equal(incomplete.monitoringComplete, false);
    assert.match(incomplete.monitoringError || "", /HTTP 500/);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("CloudSyncEngine tracks unknown/totalMonitored/unmonitored, guards stale updates atomically, and /v1/cloud/status exposes freshness", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const freshTs = Date.now() - 1_000;
    const olderTs = freshTs - 60_000;
    const db = createMemoryFirestore({
      "admins/admin_fresh": { uid: "admin_fresh", email: "sidratulmuntahahumaysha@gmail.com" },
      "subscribers/u_newer": {
        subscriberKey: "u_newer",
        subscriberId: "u_newer",
        activeOnline: true,
        hasMonitoringSnapshot: true,
        monitoringStatus: "Online",
        monitoringUpdatedAtMs: freshTs,
      },
      "subscribers/u_absent_keep": {
        subscriberKey: "u_absent_keep",
        subscriberId: "u_absent_keep",
        activeOnline: true,
        hasMonitoringSnapshot: true,
        monitoringStatus: "Online",
        monitoringUpdatedAtMs: olderTs,
      },
      // Existing customer visible only in Active Monitoring must not enter the authoritative Client List batch.
      "subscribers/u_mon_only": {
        subscriberKey: "u_mon_only",
        subscriberId: "u_mon_only",
        customerName: "Previously Synced",
        syncedByAdminUid: "admin_fresh",
        linkedUserId: "",
        claimToken: "",
      },
      "subscribers/u_stale": {
        subscriberKey: "u_stale",
        subscriberId: "u_stale",
        customerName: "Stale Previous Row",
        syncedByAdminUid: "admin_fresh",
        syncBatchId: "sync_old",
        previousSyncBatchId: "",
      },
    });

    let failSync = false;
    const mockClient = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          code: "AUTH_SUCCESS",
          statusLabel: "Authentication Successful",
          normalizedBaseUrl: creds.panelUrl,
          clientCount: 3,
          onlineCount: 1,
          offlineCount: 0,
          unknownCount: 1,
          totalMonitored: 2,
          monitoringComplete: true,
          message: "ok",
        };
      },
      async fetchFullSnapshot(creds) {
        if (failSync) throw new Error("Panel timeout");
        return {
          normalizedBaseUrl: creds.panelUrl,
          fetchedAtMs: freshTs,
          monitoringComplete: true,
          monitoringPagesFetched: 1,
          subscribers: [
            {
              subscriberKey: "u_newer",
              subscriberId: "u_newer",
              customerName: "Newer",
              phoneNumber: "",
              packageName: "20M",
              monthlyFeeBdt: 500,
              dueAmountBdt: 0,
              billingCycle: "Monthly",
              connectionStatus: "ACTIVE",
              rawPanelStatus: "Active",
              zoneArea: "",
              subZoneBox: "",
              connectionType: "PPPoE",
              ipAddress: "",
              macAddress: "",
            },
            {
              subscriberKey: "u_absent_keep",
              subscriberId: "u_absent_keep",
              customerName: "Absent",
              phoneNumber: "",
              packageName: "20M",
              monthlyFeeBdt: 500,
              dueAmountBdt: 0,
              billingCycle: "Monthly",
              connectionStatus: "ACTIVE",
              rawPanelStatus: "Active",
              zoneArea: "",
              subZoneBox: "",
              connectionType: "PPPoE",
              ipAddress: "",
              macAddress: "",
            },
            {
              subscriberKey: "u_unmon",
              subscriberId: "u_unmon",
              customerName: "Never Monitored",
              phoneNumber: "",
              packageName: "20M",
              monthlyFeeBdt: 500,
              dueAmountBdt: 0,
              billingCycle: "Monthly",
              connectionStatus: "ACTIVE",
              rawPanelStatus: "Active",
              zoneArea: "",
              subZoneBox: "",
              connectionType: "PPPoE",
              ipAddress: "",
              macAddress: "",
            },
          ],
          monitoringByKey: {
            // Older incoming timestamp must NOT overwrite u_newer's newer Online snapshot
            u_newer: {
              subscriberKey: "u_newer",
              subscriberId: "u_newer",
              activeOnline: false,
              monitoringStatus: "Offline",
              liveIp: "",
              uptime: "",
              callerIdMac: "",
              rxRate: "",
              txRate: "",
              rxTotal: "",
              txTotal: "",
              nasInterface: "",
              pingDetails: "",
              observedAtMs: olderTs,
            },
            // Monitoring-only row absent from Client List must not fabricate connectionStatus ACTIVE or rawPanelStatus
            u_mon_only: {
              subscriberKey: "u_mon_only",
              subscriberId: "u_mon_only",
              activeOnline: false,
              monitoringStatus: "Active",
              liveIp: "10.9.9.9",
              uptime: "",
              callerIdMac: "",
              rxRate: "",
              txRate: "",
              rxTotal: "",
              txTotal: "",
              nasInterface: "",
              pingDetails: "",
              observedAtMs: freshTs,
            },
          },
        };
      },
    };

    const engine = new CloudSyncEngine(db, null, mockClient);
    const connected = await engine.connectOrReplacePanel({
      userId: "admin_fresh",
      email: "sidratulmuntahahumaysha@gmail.com",
      displayName: "Admin",
      panelName: "P",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "u",
      password: "p",
    });

    assert.equal(connected.onlineCount, 0);
    assert.equal(connected.offlineCount, 1); // count of incoming snapshot rows classified
    assert.equal(connected.unknownCount, 1); // u_mon_only ("Active")
    assert.equal(connected.totalMonitored, 2);
    assert.equal(connected.unmonitoredCount, 2); // u_absent_keep + u_unmon

    const activePanelRef = db.collection("cloud_accounts").doc("admin_fresh")
      .collection("panels").doc(connected.panelId);
    const activePanelDoc = await activePanelRef.get();
    const activeBatchId = activePanelDoc.get("lastSyncBatchId");
    assert.equal(activeBatchId, `sync_${freshTs}`);
    for (const key of ["u_newer", "u_absent_keep", "u_unmon"]) {
      const batchDoc = await db.collection("subscribers").doc(key).get();
      assert.equal(batchDoc.get("syncBatchId"), activeBatchId);
      assert.equal(batchDoc.get("previousSyncBatchId"), "");
    }
    const staleOldDoc = await db.collection("subscribers").doc("u_stale").get();
    assert.equal(staleOldDoc.exists, true);
    assert.equal(staleOldDoc.get("syncBatchId"), "sync_old"); // preserved, but not part of the active batch
    const currentBatchDocs = await db.collection("subscribers").where("syncBatchId", "==", activeBatchId).get();
    const previousBatchDocs = await db.collection("subscribers").where("previousSyncBatchId", "==", activeBatchId).get();
    const visibleKeys = [...new Set([...currentBatchDocs.docs, ...previousBatchDocs.docs].map((doc) => doc.id))].sort();
    assert.deepEqual(visibleKeys, ["u_absent_keep", "u_newer", "u_unmon"]);

    // Stale incoming row did NOT overwrite u_newer
    const newerDoc = await db.collection("subscribers").doc("u_newer").get();
    assert.equal(newerDoc.get("activeOnline"), true);
    assert.equal(newerDoc.get("monitoringStatus"), "Online");
    assert.equal(newerDoc.get("monitoringUpdatedAtMs"), freshTs);

    // Absent subscriber did NOT get a fabricated monitoringUpdatedAtMs or overwritten status
    const absentDoc = await db.collection("subscribers").doc("u_absent_keep").get();
    assert.equal(absentDoc.get("monitoringUpdatedAtMs"), olderTs);
    assert.equal(absentDoc.get("monitoringStatus"), "Online");

    // Never-monitored subscriber has explicit unmonitored defaults and NO fabricated monitoring timestamp
    const unmonDoc = await db.collection("subscribers").doc("u_unmon").get();
    assert.equal(unmonDoc.get("hasMonitoringSnapshot"), false);
    assert.equal(unmonDoc.get("activeOnline"), false);
    assert.equal(unmonDoc.get("monitoringStatus"), "");
    assert.equal(unmonDoc.get("monitoringUpdatedAtMs"), undefined);

    // Monitoring-only telemetry for an existing customer is retained but excluded from the authoritative client batch.
    const monOnlyDoc = await db.collection("subscribers").doc("u_mon_only").get();
    assert.equal(monOnlyDoc.exists, true);
    assert.equal(monOnlyDoc.get("syncBatchId"), "");
    const monOnlyPanelDoc = await db
      .collection("cloud_accounts")
      .doc("admin_fresh")
      .collection("panels")
      .doc(connected.panelId)
      .collection("subscribers")
      .doc("u_mon_only")
      .get();
    assert.equal(monOnlyPanelDoc.exists, true);
    assert.equal(monOnlyPanelDoc.get("syncBatchId"), "");

    // Simulate sync failure -> preserves last valid counts & flags stale on /v1/cloud/status
    failSync = true;
    await assert.rejects(() => engine.syncPanelWithRetry("admin_fresh", connected.panelId, "TEST", 1));
    const panelAfterFailure = await activePanelRef.get();
    assert.equal(panelAfterFailure.get("lastSyncBatchId"), activeBatchId);

    const fakeAuth = {
      async verifyIdToken() {
        return { uid: "admin_fresh", email: "sidratulmuntahahumaysha@gmail.com", email_verified: true, name: "Admin" };
      },
    };
    const app = createCloudConnectApp({ db, auth: fakeAuth, panelClient: mockClient });
    const server = await new Promise((resolve) => {
      const s = app.listen(0, "127.0.0.1", () => resolve(s));
    });
    try {
      const res = await fetch(`http://127.0.0.1:${server.address().port}/v1/cloud/status`, {
        headers: { Authorization: "Bearer ok" },
      });
      const json = await res.json();
      assert.equal(res.status, 200);
      assert.equal(json.unknownCount, 1);
      assert.equal(json.totalMonitored, 2);
      assert.equal(json.unmonitoredCount, 2);
      assert.equal(json.isStale, true);
      assert.equal(json.monitoringFreshness, "STALE");
    } finally {
      server.close();
    }
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("phase 3: header precedence, concurrent sync coalescing, monitoring-only preservation, and incomplete/empty snapshot guards", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    // 1. Session ID column must not hijack statusIdx when an explicit Status column exists
    const htmlWithSessionId = `
      <table>
        <thead>
          <tr><th>Username</th><th>Session ID</th><th>Status</th><th>Uptime</th></tr>
        </thead>
        <tbody>
          <tr><td>alice</td><td>sess-online-fake</td><td>Offline</td><td>0s</td></tr>
          <tr><td>bob</td><td>sess-9988</td><td>Online</td><td>1h 20m</td></tr>
        </tbody>
      </table>
    `;
    const parsedMon = extractMonitoringFromHtml(htmlWithSessionId, 1700000000000);
    assert.equal(parsedMon.alice.monitoringStatus, "Offline");
    assert.equal(parsedMon.alice.activeOnline, false);
    assert.equal(parsedMon.bob.monitoringStatus, "Online");
    assert.equal(parsedMon.bob.activeOnline, true);

    // 2. Concurrent syncPanelWithRetry coalesces to a single fetchSnapshot call per panel
    const { createCloudConnectApp } = require("../dist/api/server");
    const db = createMemoryFirestore();
    const t1 = 1700000100000;
    const t2 = 1700000200000;
    let fetchCalls = 0;
    let mode = "initial";
    let releaseSlowSync = null;

    const mockClient = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          code: "AUTH_SUCCESS",
          statusLabel: "Authentication Successful",
          normalizedBaseUrl: creds.panelUrl,
          clientCount: 1,
          onlineCount: 1,
          offlineCount: 0,
          unknownCount: 0,
          totalMonitored: 1,
          monitoringComplete: true,
          message: "ok",
        };
      },
      async fetchFullSnapshot(creds) {
        fetchCalls += 1;
        if (mode === "initial") {
          return {
            normalizedBaseUrl: creds.panelUrl,
            fetchedAtMs: t1,
            monitoringComplete: true,
            monitoringPagesFetched: 1,
            subscribers: [
              {
                subscriberKey: "u_existing",
                subscriberId: "u_existing",
                customerName: "Existing Customer",
                phoneNumber: "01700000001",
                packageName: "20Mbps",
                monthlyFeeBdt: 1000,
                dueAmountBdt: 250,
                billingCycle: "Monthly",
                connectionStatus: "ACTIVE",
                rawPanelStatus: "Active",
                zoneArea: "Dhaka",
                subZoneBox: "",
                connectionType: "PPPoE",
                ipAddress: "10.0.0.10",
                macAddress: "AA:BB:CC:DD:EE:01",
              },
            ],
            monitoringByKey: {
              u_existing: {
                subscriberKey: "u_existing",
                subscriberId: "u_existing",
                activeOnline: true,
                monitoringStatus: "Online",
                uptime: "2h",
                liveIp: "10.0.0.10",
                callerIdMac: "AA:BB:CC:DD:EE:01",
                rxRate: "",
                txRate: "",
                rxTotal: "",
                txTotal: "",
                nasInterface: "",
                pingDetails: "",
                observedAtMs: t1,
              },
            },
          };
        }
        if (mode === "slow") {
          await new Promise((resolve) => {
            releaseSlowSync = resolve;
          });
          return {
            normalizedBaseUrl: creds.panelUrl,
            fetchedAtMs: t2,
            monitoringComplete: true,
            monitoringPagesFetched: 1,
            subscribers: [],
            monitoringByKey: {
              u_existing: {
                subscriberKey: "u_existing",
                subscriberId: "u_existing",
                activeOnline: false,
                monitoringStatus: "Offline",
                uptime: "",
                liveIp: "10.0.0.10",
                callerIdMac: "AA:BB:CC:DD:EE:01",
                rxRate: "",
                txRate: "",
                rxTotal: "",
                txTotal: "",
                nasInterface: "",
                pingDetails: "",
                observedAtMs: t2,
              },
            },
          };
        }
        if (mode === "partial_empty") {
          return {
            normalizedBaseUrl: creds.panelUrl,
            fetchedAtMs: t2 + 1000,
            monitoringComplete: false,
            monitoringPagesFetched: 0,
            subscribers: [],
            monitoringByKey: {},
          };
        }
        return {
          normalizedBaseUrl: creds.panelUrl,
          fetchedAtMs: t2 + 2000,
          monitoringComplete: true,
          monitoringPagesFetched: 1,
          subscribers: [],
          monitoringByKey: {},
        };
      },
    };

    const engine = new CloudSyncEngine(db, null, mockClient);
    const connected = await engine.connectOrReplacePanel({
      userId: "admin_p3",
      email: "sidratulmuntahahumaysha@gmail.com",
      displayName: "Admin",
      panelName: "Rocket",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "u",
      password: "p",
    });

    // Trigger two concurrent syncs -> should coalesce into 1 fetchFullSnapshot call
    fetchCalls = 0;
    mode = "slow";
    const p1 = engine.syncPanelWithRetry("admin_p3", connected.panelId, "TEST_1", 1);
    const p2 = engine.syncPanelWithRetry("admin_p3", connected.panelId, "TEST_2", 1);
    await new Promise((resolve) => setTimeout(resolve, 20));
    assert.equal(fetchCalls, 1);
    if (releaseSlowSync) releaseSlowSync();
    await Promise.all([p1, p2]);
    assert.equal(fetchCalls, 1);

    // 3. Monitoring-only row preserved existing customer metadata & updated monitoring status
    const subDoc = await db.collection("subscribers").doc("u_existing").get();
    assert.equal(subDoc.get("customerName"), "Existing Customer");
    assert.equal(subDoc.get("phoneNumber"), "01700000001");
    assert.equal(subDoc.get("monthlyFeeBdt"), 1000);
    assert.equal(subDoc.get("dueAmountBdt"), 250);
    assert.equal(subDoc.get("connectionStatus"), "ACTIVE");
    assert.equal(subDoc.get("rawPanelStatus"), "Active");
    assert.equal(subDoc.get("monitoringStatus"), "Offline");
    assert.equal(subDoc.get("activeOnline"), false);
    assert.equal(subDoc.get("monitoringUpdatedAtMs"), t2);

    // 4. Incomplete / empty snapshot preserves last valid panel counts & flags STALE
    mode = "partial_empty";
    const partialOutcome = await engine.syncPanelWithRetry("admin_p3", connected.panelId, "PARTIAL", 1);
    assert.equal(partialOutcome.monitoringComplete, false);

    const panelDoc = await db
      .collection("cloud_accounts")
      .doc("admin_p3")
      .collection("panels")
      .doc(connected.panelId)
      .get();
    assert.equal(panelDoc.get("offlineCount"), 1);
    assert.equal(panelDoc.get("subscriberCount"), 1); // empty Client List preserves last authoritative total
    assert.equal(panelDoc.get("lastSyncBatchId"), `sync_${t1}`); // empty Client List must not replace the active customer snapshot
    assert.equal(panelDoc.get("monitoringComplete"), false);
    assert.equal(panelDoc.get("isStale"), true);
    assert.equal(panelDoc.get("monitoringFreshness"), "STALE");

    // 5. /v1/cloud/sync/trigger reports PARTIAL when monitoringComplete is false
    const fakeAuth = {
      async verifyIdToken() {
        return { uid: "admin_p3", email: "sidratulmuntahahumaysha@gmail.com", email_verified: true, name: "Admin" };
      },
    };
    const app = createCloudConnectApp({ db, auth: fakeAuth, panelClient: mockClient });
    const server = await new Promise((resolve) => {
      const s = app.listen(0, "127.0.0.1", () => resolve(s));
    });
    try {
      const triggerRes = await fetch(`http://127.0.0.1:${server.address().port}/v1/cloud/sync/trigger`, {
        method: "POST",
        headers: { Authorization: "Bearer ok", "Content-Type": "application/json" },
        body: JSON.stringify({ panelId: connected.panelId }),
      });
      const triggerJson = await triggerRes.json();
      assert.equal(triggerRes.status, 200);
      assert.equal(triggerJson.syncStatus, "PARTIAL");
      assert.equal(triggerJson.monitoringComplete, false);
      assert.equal(typeof triggerJson.completenessReason, "string");
      assert.equal(typeof triggerJson.snapshotDiagnostics, "object");
      assert.equal(typeof triggerJson.snapshotDiagnostics.pagesFetched, "number");
      assert.equal(typeof triggerJson.snapshotDiagnostics.uniqueSubscribers, "number");
      assert.equal(typeof triggerJson.snapshotDiagnostics.lastSuccessfulSnapshotAtMs, "number");
      assert.equal(JSON.stringify(triggerJson).includes("synthetic_panel_password"), false);
    } finally {
      server.close();
    }
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});






test("ISP parsers select the exact source table and ignore unrelated page tables", () => {
  const pageHtml = `
    <table id="navigation">
      <tr><th>Menu</th><th>Link</th><th>Label</th></tr>
      <tr><td>Clients</td><td>/clients</td><td>Navigation</td></tr>
    </table>
    <table id="tblMACResellerClients">
      <thead><tr><th></th><th>C.Code</th><th>ID/IP</th><th>Client Name</th><th>Package/Speed</th><th>M.Bill</th><th>Conn.Type</th></tr></thead>
      <tbody><tr><td></td><td>CC-77</td><td>right_user</td><td>Right Customer</td><td>25 Mbps</td><td>700</td><td>Fiber</td></tr></tbody>
    </table>
  `;
  const subscribers = extractSubscribersFromHtml(pageHtml);
  assert.equal(subscribers.length, 1);
  assert.equal(subscribers[0].subscriberId, "right_user");
  assert.equal(subscribers[0].customerName, "Right Customer");
  assert.equal(subscribers[0].packageName, "25 Mbps");

  const monitoringPageHtml = `
    <table id="navigation">
      <tr><th>Menu</th><th>Link</th><th>Label</th></tr>
      <tr><td>Clients</td><td>/clients</td><td>Navigation</td></tr>
    </table>
    <table id="example">
      <thead><tr><th>Client Code</th><th>Name</th><th>ID/IP</th><th>IP Address</th><th>Status</th><th>Duration</th></tr></thead>
      <tbody><tr><td>CC-77</td><td>Right Customer</td><td>right_user</td><td>10.0.0.77</td><td>Online</td><td>01:20:00</td></tr></tbody>
    </table>
  `;
  const monitoring = extractMonitoringFromHtml(monitoringPageHtml, 123);
  assert.equal(Object.keys(monitoring).length, 1);
  assert.equal(monitoring.right_user.monitoringStatus, "Online");
  assert.equal(monitoring.right_user.liveIp, "10.0.0.77");

  // When an identified full page does not contain the expected source table,
  // parsing must fail closed rather than falling back to an unrelated table.
  assert.deepEqual(extractSubscribersFromHtml(
    '<table id="navigation"><tr><th>ID/IP</th><th>Client Name</th></tr><tr><td>wrong</td><td>Wrong</td></tr></table>'
  ), []);
  assert.deepEqual(extractMonitoringFromHtml(
    '<table id="navigation"><tr><th>ID/IP</th><th>Status</th></tr><tr><td>wrong</td><td>Online</td></tr></table>',
    123
  ), {});
});

test("syncPanelOnce handles duplicates, empty client list with monitoring rows, phantom monitoring-only rows, and preserves missing fields", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const db = createMemoryFirestore();
    const t1 = 1_700_100_000_000;
    const t2 = 1_700_100_060_000;
    const t3 = 1_700_100_120_000;
    let mode = "complete_with_dupes";

    const mockClient = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          code: "AUTH_SUCCESS",
          statusLabel: "Authentication Successful",
          normalizedBaseUrl: creds.panelUrl,
          clientCount: 2,
          onlineCount: 1,
          offlineCount: 0,
          unknownCount: 0,
          totalMonitored: 1,
          monitoringComplete: true,
          message: "ok",
        };
      },
      async fetchFullSnapshot(creds) {
        if (mode === "complete_with_dupes") {
          return {
            normalizedBaseUrl: creds.panelUrl,
            fetchedAtMs: t1,
            monitoringComplete: true,
            monitoringPagesFetched: 1,
            subscribers: [
              {
                subscriberKey: "syn_1",
                subscriberId: "syn_1",
                customerName: "Synthetic One",
                phoneNumber: "01700000011",
                address: "Road 1, Block A",
                connectionDate: "2025-01-10",
                packageName: "20Mbps",
                monthlyFeeBdt: 800,
                dueAmountBdt: 0,
                billingCycle: "Monthly",
                connectionStatus: "ACTIVE",
                rawPanelStatus: "Active",
                zoneArea: "Z1",
                subZoneBox: "",
                connectionType: "PPPoE",
                ipAddress: "10.1.0.1",
                macAddress: "",
              },
              // Duplicate subscriberKey must be deduplicated before counting or writing
              {
                subscriberKey: "syn_1",
                subscriberId: "syn_1",
                customerName: "Duplicate Should Ignore",
                phoneNumber: "",
                packageName: "20Mbps",
                monthlyFeeBdt: 800,
                dueAmountBdt: 0,
                billingCycle: "Monthly",
                connectionStatus: "ACTIVE",
                rawPanelStatus: "Active",
                zoneArea: "",
                subZoneBox: "",
                connectionType: "PPPoE",
                ipAddress: "",
                macAddress: "",
              },
              {
                subscriberKey: "syn_2",
                subscriberId: "syn_2",
                customerName: "Synthetic Two",
                phoneNumber: "",
                address: "",
                packageName: "10Mbps",
                monthlyFeeBdt: 500,
                dueAmountBdt: 500,
                billingCycle: "Monthly",
                connectionStatus: "DUE",
                rawPanelStatus: "Active",
                zoneArea: "",
                subZoneBox: "",
                connectionType: "PPPoE",
                ipAddress: "",
                macAddress: "",
              },
            ],
            monitoringByKey: {
              syn_1: {
                subscriberKey: "syn_1",
                subscriberId: "syn_1",
                activeOnline: true,
                monitoringStatus: "Online",
                liveIp: "10.1.0.1",
                uptime: "2h",
                callerIdMac: "",
                rxRate: "",
                txRate: "",
                rxTotal: "",
                txTotal: "",
                nasInterface: "",
                pingDetails: "",
                observedAtMs: t1,
              },
              // Unknown monitoring-only key with no subscriber profile must NOT inflate counts or create docs
              phantom_only: {
                subscriberKey: "phantom_only",
                subscriberId: "phantom_only",
                activeOnline: true,
                monitoringStatus: "Online",
                liveIp: "10.1.0.99",
                uptime: "1h",
                callerIdMac: "",
                rxRate: "",
                txRate: "",
                rxTotal: "",
                txTotal: "",
                nasInterface: "",
                pingDetails: "",
                observedAtMs: t1,
              },
            },
          };
        }
        if (mode === "empty_clients_with_monitoring") {
          return {
            normalizedBaseUrl: creds.panelUrl,
            fetchedAtMs: t2,
            monitoringComplete: true,
            monitoringPagesFetched: 1,
            subscribers: [],
            monitoringByKey: {
              syn_1: {
                subscriberKey: "syn_1",
                subscriberId: "syn_1",
                activeOnline: false,
                monitoringStatus: "Offline",
                liveIp: "10.1.0.1",
                uptime: "0s",
                callerIdMac: "",
                rxRate: "",
                txRate: "",
                rxTotal: "",
                txTotal: "",
                nasInterface: "",
                pingDetails: "",
                observedAtMs: t2,
              },
            },
          };
        }
        return {
          normalizedBaseUrl: creds.panelUrl,
          fetchedAtMs: t3,
          monitoringComplete: true,
          monitoringPagesFetched: 1,
          subscribers: [
            {
              subscriberKey: "syn_1",
              subscriberId: "syn_1",
              customerName: "Synthetic One",
              phoneNumber: "01700000011",
              address: "",
              connectionDate: "",
              packageName: "20Mbps",
              monthlyFeeBdt: 800,
              dueAmountBdt: 0,
              billingCycle: "Monthly",
              connectionStatus: "ACTIVE",
              rawPanelStatus: "Active",
              zoneArea: "Z1",
              subZoneBox: "",
              connectionType: "PPPoE",
              ipAddress: "10.1.0.1",
              macAddress: "",
            },
            {
              subscriberKey: "syn_2",
              subscriberId: "syn_2",
              customerName: "Synthetic Two",
              phoneNumber: "",
              address: "",
              packageName: "10Mbps",
              monthlyFeeBdt: 500,
              dueAmountBdt: 500,
              billingCycle: "Monthly",
              connectionStatus: "DUE",
              rawPanelStatus: "Active",
              zoneArea: "",
              subZoneBox: "",
              connectionType: "PPPoE",
              ipAddress: "",
              macAddress: "",
            },
          ],
          monitoringByKey: {},
        };
      },
    };

    const engine = new CloudSyncEngine(db, null, mockClient);
    const conn = await engine.connectOrReplacePanel({
      userId: "admin_integrity",
      email: "sidratulmuntahahumaysha@gmail.com",
      displayName: "Admin",
      panelName: "Integrity Panel",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "u",
      password: "p",
    });

    assert.equal(conn.syncedCount, 2); // Deduplicated syn_1; phantom_only never counted as a subscriber
    assert.equal(conn.onlineCount, 2); // Existing monitoring contract counts all monitoringByKey rows
    assert.equal(conn.offlineCount, 0);
    assert.equal(conn.unmonitoredCount, 1); // syn_2

    const phantomDoc = await db.collection("subscribers").doc("phantom_only").get();
    assert.equal(phantomDoc.exists, false);

    const syn1Doc = await db.collection("subscribers").doc("syn_1").get();
    assert.equal(syn1Doc.get("customerName"), "Synthetic One");
    assert.equal(syn1Doc.get("panelId"), conn.panelId);
    assert.equal(syn1Doc.get("isMonitoringOnly"), false);

    const syn2Doc = await db.collection("subscribers").doc("syn_2").get();
    assert.equal(syn2Doc.get("phoneNumber"), "");
    assert.equal(syn2Doc.get("address"), undefined);
    assert.equal(syn2Doc.get("hasMonitoringSnapshot"), false);
    assert.equal(syn2Doc.get("monitoringUpdatedAtMs"), undefined);

    // Empty client list with monitoring rows MUST mark PARTIAL/STALE and preserve lastSyncBatchId & subscriberCount
    mode = "empty_clients_with_monitoring";
    const emptyClientsRes = await engine.syncPanelWithRetry("admin_integrity", conn.panelId, "EMPTY_CLIENTS", 1);
    assert.equal(emptyClientsRes.monitoringComplete, false);
    assert.equal(emptyClientsRes.syncedCount, 0);

    const panelAfterEmpty = await db
      .collection("cloud_accounts").doc("admin_integrity")
      .collection("panels").doc(conn.panelId).get();
    assert.equal(panelAfterEmpty.get("lastSyncBatchId"), `sync_${t1}`);
    assert.equal(panelAfterEmpty.get("subscriberCount"), 2);
    assert.equal(panelAfterEmpty.get("lastSyncAtMs"), t1);
    assert.equal(panelAfterEmpty.get("lastSyncStatus"), "PARTIAL");
    assert.equal(panelAfterEmpty.get("isStale"), true);
    assert.equal(panelAfterEmpty.get("monitoringComplete"), false);

    // Existing subscriber's fresh monitoring update was still accepted without leaking previousSyncBatchId
    const syn1AfterEmpty = await db.collection("subscribers").doc("syn_1").get();
    assert.equal(syn1AfterEmpty.get("monitoringStatus"), "Offline");
    assert.equal(syn1AfterEmpty.get("monitoringUpdatedAtMs"), t2);
    assert.equal(syn1AfterEmpty.get("previousSyncBatchId"), "");

    // Next complete sync with blank address/connectionDate preserves previously saved values
    mode = "complete_missing_optional";
    const res3 = await engine.syncPanelWithRetry("admin_integrity", conn.panelId, "RECOVERY", 1);
    assert.equal(res3.monitoringComplete, true);
    assert.equal(res3.syncedCount, 2);
    const syn1Recovered = await db.collection("subscribers").doc("syn_1").get();
    assert.equal(syn1Recovered.get("address"), "Road 1, Block A");
    assert.equal(syn1Recovered.get("connectionDate"), "2025-01-10");
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("extractSubscribersFromHtmlWithDiagnostics fixes row HTML alignment, scans header rows, maps aliases, and counts rejects", () => {
  const html = `
    <div>Showing 1 to 3 of 3 entries</div>
    <table id="tblMACResellerClients">
      <tr><td colspan="5">Reseller Client Directory</td></tr>
      <tr><th>PPPoE Username</th><th>Full Name</th><th>Mobile No.</th><th>Package</th><th>Action</th></tr>
      <tr><td>spacer</td></tr>
      <tr><td>alpha_01</td><td>Alpha One</td><td>01700-111222</td><td>20Mbps</td><td><a href="/MACResellerClient/Details/101">View</a></td></tr>
      <tr><td></td><td>Blank ID Row</td><td>01700000000</td><td>10Mbps</td><td><a href="/MACResellerClient/Details/999">View</a></td></tr>
      <tr><td>x</td><td>Short ID Row</td><td>01700000001</td><td>10Mbps</td><td><a href="/MACResellerClient/Details/998">View</a></td></tr>
      <tr><td>beta_02</td><td>beta_02</td><td></td><td>15Mbps</td><td><a href="/MACResellerClient/Details/202">View</a></td></tr>
      <tr><td>beta_02</td><td>Beta Two</td><td>01800-333444</td><td>15Mbps</td><td><a href="/MACResellerClient/Details/202">View</a></td></tr>
    </table>
  `;
  const parsed = extractSubscribersFromHtmlWithDiagnostics(html);
  assert.equal(parsed.diagnostics.headerFound, true);
  assert.equal(parsed.diagnostics.expectedTotalEntries, 3);
  assert.equal(parsed.diagnostics.rowsParsed, 5);
  assert.equal(parsed.diagnostics.rejectedRows, 2);
  assert.equal(parsed.diagnostics.rejectedBlankId, 1);
  assert.equal(parsed.diagnostics.rejectedShortId, 1);
  assert.equal(parsed.diagnostics.duplicateRows, 1);
  assert.equal(parsed.diagnostics.uniqueSubscribers, 2);
  assert.equal(parsed.diagnostics.matchedIdHeader, "pppoeusername");
  assert.equal(parsed.diagnostics.matchedNameHeader, "fullname");
  assert.equal(parsed.diagnostics.matchedPhoneHeader, "mobileno");

  const alpha = parsed.subscribers.find((s) => s.subscriberKey === "alpha_01");
  const beta = parsed.subscribers.find((s) => s.subscriberKey === "beta_02");
  assert.equal(alpha.panelCustomerId, "101"); // Not shifted by banner/spacer rows!
  assert.equal(alpha.phoneNumber, "01700111222");
  assert.equal(beta.panelCustomerId, "202");
  assert.equal(beta.customerName, "Beta Two"); // Richer duplicate name kept
  assert.equal(beta.phoneNumber, "01800333444"); // Richer duplicate phone kept

  // Unknown schema fails closed with explicit headerFound=false
  const unknown = extractSubscribersFromHtmlWithDiagnostics(
    `<table id="tblMACResellerClients"><tr><th>ColA</th><th>ColB</th><th>ColC</th></tr><tr><td>1</td><td>2</td><td>3</td></tr></table>`
  );
  assert.equal(unknown.subscribers.length, 0);
  assert.equal(unknown.diagnostics.headerFound, false);

  // Pagination & AJAX URL extractors strictly enforce same-origin HTTPS and read-only paths
  const navHtml = `
    <a class="page-link" href="/MACResellerClient/Index?page=2">2</a>
    <a class="page-link" href="https://evil.example/MACResellerClient/Index?page=3">Evil</a>
    <a href="/MACResellerClient/Details/55?page=2">Details</a>
    <a href="/Account/Logoff?page=2">Logout</a>
  `;
  const pageUrls = extractClientListPaginationUrls(navHtml, "https://panel.example", "/MACResellerClient/Index");
  assert.deepEqual(pageUrls, ["https://panel.example/MACResellerClient/Index?page=2"]);

  const ajaxHtml = `<script>$('#tbl').DataTable({ ajax: { url: '/MACResellerClient/GetClientList' } });</script>`;
  assert.deepEqual(
    extractClientDataTableAjaxUrls(ajaxHtml, "https://panel.example/MACResellerClient/Index"),
    ["https://panel.example/MACResellerClient/GetClientList"]
  );
  assert.equal(extractExpectedTotalEntries("<div>Showing 1 to 25 of 52 entries</div>"), 52);

  const jsonParsed = extractSubscribersFromJsonWithDiagnostics(
    JSON.stringify({
      recordsTotal: 2,
      data: [
        { userName: "json_1", fullName: "Json One", mobileNo: "01900111222", status: "Active" },
        { userName: "json_2", fullName: "Json Two", status: "Active" },
      ],
    })
  );
  assert.equal(jsonParsed.subscribers.length, 2);
  assert.equal(jsonParsed.diagnostics.expectedTotalEntries, 2);
  assert.equal(jsonParsed.subscribers[0].phoneNumber, "01900111222");
  assert.equal(jsonParsed.subscribers[1].phoneNumber, "");
});

test("IspPanelClient fetchFullSnapshot crawls multi-page client list and reports incomplete states safely", async () => {
  const originalFetch = global.fetch;
  const makeResponse = (body, status = 200, headers = {}) => {
    const hdrs = new Headers(headers);
    return {
      status,
      url: "https://panel.example",
      headers: hdrs,
      text: async () => body,
    };
  };
  const loginFormHtml = `<form action="/Account/Login" method="post"><input name="Username"/><input type="password" name="Password"/></form>`;
  const makeClientTable = (rows, extraHtml = "") => `
    <table id="tblMACResellerClients">
      <tr><th>User ID/IP</th><th>Customer Name</th><th>Mobile</th><th>Status</th></tr>
      ${rows.map(([id, name, phone]) => `<tr><td>${id}</td><td>${name}</td><td>${phone}</td><td>Active</td></tr>`).join("")}
    </table>${extraHtml}
  `;
  const monHtml = `<table id="adminOnlineClientMonitoringList"><tr><th>User ID</th><th>Status</th></tr><tr><td>u1</td><td>Online</td></tr></table>`;

  let scenario = "multipage_ok";
  global.fetch = async (url, init = {}) => {
    const u = String(url);
    const method = String(init.method || "GET").toUpperCase();
    if (u.endsWith("/Account/Login") && method === "POST") {
      return makeResponse("", 302, {
        location: "/MacResellerDashboard/Index",
        "set-cookie": "ASP.NET_SessionId=abc; Path=/",
      });
    }
    if (u.endsWith("/Account/Login")) {
      return makeResponse(loginFormHtml, 200, { "set-cookie": "ASP.NET_SessionId=abc; Path=/" });
    }
    if (u.includes("/MacResellerDashboard/Index")) {
      return makeResponse("<html><body>Dashboard</body></html>", 200);
    }
    if (u.includes("/MACResellerMonitoring/Index")) {
      return makeResponse(monHtml, 200);
    }
    if (scenario === "multipage_ok") {
      if (u.endsWith("/MACResellerClient/Index")) {
        return makeResponse(
          makeClientTable(
            [["u1", "User 1", "01700000001"], ["u2", "u2", ""]],
            `<div>Showing 1 to 2 of 4 entries</div><a class="page-link" href="/MACResellerClient/Index?page=2">2</a><a class="page-link" href="/MACResellerClient/Index?page=3">3</a>`
          )
        );
      }
      if (u.includes("page=2")) {
        return makeResponse(makeClientTable([["u2", "User 2 Full", "01700000002"], ["u3", "User 3", "01700000003"]]));
      }
      if (u.includes("page=3")) {
        return makeResponse(makeClientTable([["u4", "User 4", "01700000004"]]));
      }
    }
    if (scenario === "page2_login_redirect") {
      if (u.endsWith("/MACResellerClient/Index")) {
        return makeResponse(
          makeClientTable(
            [["u1", "User 1", "01700000001"]],
            `<a class="page-link" href="/MACResellerClient/Index?page=2">2</a>`
          )
        );
      }
      if (u.includes("page=2")) {
        return makeResponse("", 302, { location: "/Account/Login" });
      }
    }
    if (scenario === "page2_http_500") {
      if (u.endsWith("/MACResellerClient/Index")) {
        return makeResponse(
          makeClientTable(
            [["u1", "User 1", "01700000001"]],
            `<a class="page-link" href="/MACResellerClient/Index?page=2">2</a>`
          )
        );
      }
      if (u.includes("page=2")) {
        return makeResponse("Server error", 500);
      }
    }
    if (scenario === "entry_count_mismatch") {
      return makeResponse(
        makeClientTable([["u1", "User 1", "01700000001"]], `<div>Showing 1 to 1 of 5 entries</div>`)
      );
    }
    if (scenario === "ajax_fallback") {
      if (u.endsWith("/MACResellerClient/Index")) {
        return makeResponse(`<table id="tblMACResellerClients"></table><script>const cfg = { ajax: { url: '/MACResellerClient/LoadClients' } };</script>`);
      }
      if (u.includes("LoadClients")) {
        return makeResponse(JSON.stringify({ recordsTotal: 2, data: [{ username: "aj1", fullName: "Ajax One", status: "Active" }, { username: "aj2", fullName: "Ajax Two", status: "Active" }] }));
      }
    }
    if (scenario === "truncated_limit") {
      if (u.endsWith("/MACResellerClient/Index")) {
        const links = Array.from({ length: 28 }, (_, i) => `<a class="page-link" href="/MACResellerClient/Index?page=${i + 2}">${i + 2}</a>`).join("");
        return makeResponse(makeClientTable([["u1", "User 1", "01700000001"]], links));
      }
      return makeResponse(makeClientTable([["ux", "Extra User", ""]]));
    }
    return makeResponse("not found", 404);
  };

  try {
    const client = new IspPanelClient();
    const creds = { panelUrl: "https://panel.example", username: "admin", password: "secret" };

    const multi = await client.fetchFullSnapshot(creds);
    assert.equal(multi.clientListComplete, true);
    assert.equal(multi.subscribers.length, 4);
    assert.equal(multi.clientDiagnostics.expectedPages, 3);
    assert.equal(multi.clientDiagnostics.pagesFetched, 3);
    assert.equal(multi.clientDiagnostics.duplicateRows, 1);
    assert.equal(multi.clientDiagnostics.completenessReason, "COMPLETE");
    const u2 = multi.subscribers.find((s) => s.subscriberKey === "u2");
    assert.equal(u2.customerName, "User 2 Full");
    assert.equal(u2.phoneNumber, "01700000002");

    scenario = "page2_login_redirect";
    const expired = await client.fetchFullSnapshot(creds);
    assert.equal(expired.clientListComplete, false);
    assert.equal(expired.clientDiagnostics.sessionExpiredOnPage, true);
    assert.equal(expired.clientDiagnostics.completenessReason, "SESSION_EXPIRED_MID_PAGINATION");

    scenario = "page2_http_500";
    const pageErr = await client.fetchFullSnapshot(creds);
    assert.equal(pageErr.clientListComplete, false);
    assert.equal(pageErr.clientDiagnostics.completenessReason, "CLIENT_PAGE_FETCH_ERROR");

    scenario = "entry_count_mismatch";
    const mismatch = await client.fetchFullSnapshot(creds);
    assert.equal(mismatch.clientListComplete, false);
    assert.equal(mismatch.clientDiagnostics.completenessReason, "ENTRY_COUNT_BELOW_EXPECTED");

    scenario = "ajax_fallback";
    const ajaxRes = await client.fetchFullSnapshot(creds);
    assert.equal(ajaxRes.clientListComplete, true);
    assert.equal(ajaxRes.subscribers.length, 2);
    assert.equal(ajaxRes.clientDiagnostics.usedAjaxFallback, true);

    scenario = "truncated_limit";
    const trunc = await client.fetchFullSnapshot(creds);
    assert.equal(trunc.clientListComplete, false);
    assert.equal(trunc.clientDiagnostics.truncatedAtPageLimit, true);
    assert.equal(trunc.clientDiagnostics.completenessReason, "CLIENT_PAGINATION_TRUNCATED");
  } finally {
    global.fetch = originalFetch;
  }
});

test("CloudSyncEngine guards partial multi-page client lists and verifies panel vs global mirror batch counts", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const db = createMemoryFirestore();
    const t1 = 1_700_200_000_000;
    const t2 = 1_700_200_060_000;
    const t3 = 1_700_200_120_000;
    let mode = "complete";

    const makeSub = (id, name, phone = "") => ({
      subscriberKey: id,
      subscriberId: id,
      customerName: name,
      phoneNumber: phone,
      packageName: "20Mbps",
      monthlyFeeBdt: 800,
      dueAmountBdt: 0,
      billingCycle: "",
      connectionStatus: "ACTIVE",
      rawPanelStatus: "Active",
      zoneArea: "",
      subZoneBox: "",
      connectionType: "PPPoE",
      ipAddress: "",
      macAddress: "",
      connectionDate: "",
      address: "",
    });
    const mockClient = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          code: "AUTH_SUCCESS",
          statusLabel: "Authentication Successful",
          normalizedBaseUrl: creds.panelUrl,
          clientCount: 2,
          onlineCount: 1,
          offlineCount: 0,
          unknownCount: 0,
          totalMonitored: 1,
          monitoringComplete: true,
          message: "ok",
        };
      },
      async fetchFullSnapshot(creds) {
        if (mode === "complete") {
          return {
            normalizedBaseUrl: creds.panelUrl,
            fetchedAtMs: t1,
            monitoringComplete: true,
            monitoringPagesFetched: 1,
            clientListComplete: true,
            subscribers: [makeSub("m1", "Mirror One", "01711111111"), makeSub("m2", "Mirror Two")],
            monitoringByKey: {
              m1: {
                subscriberKey: "m1", subscriberId: "m1", activeOnline: true, monitoringStatus: "Online",
                liveIp: "10.0.0.1", uptime: "1h", callerIdMac: "", rxRate: "", txRate: "", rxTotal: "", txTotal: "",
                nasInterface: "", pingDetails: "", observedAtMs: t1,
              },
            },
            clientDiagnostics: {
              expectedPages: 2, pagesFetched: 2, expectedTotalEntries: 2, rowsParsed: 2, uniqueSubscribers: 2,
              rejectedRows: 0, duplicateRows: 0, rejectedBlankId: 0, rejectedShortId: 0, headerFound: true,
              clientListComplete: true, completenessReason: "COMPLETE", usedAjaxFallback: false,
              sessionExpiredOnPage: false, truncatedAtPageLimit: false, lastPageError: "",
            },
          };
        }
        if (mode === "empty_snapshot") {
          return {
            normalizedBaseUrl: creds.panelUrl,
            fetchedAtMs: t2,
            monitoringComplete: true,
            monitoringPagesFetched: 1,
            clientListComplete: true,
            subscribers: [],
            monitoringByKey: {},
            clientDiagnostics: {
              expectedPages: 4, pagesFetched: 4, expectedTotalEntries: 0, rowsParsed: 0, uniqueSubscribers: 0,
              rejectedRows: 0, duplicateRows: 0, rejectedBlankId: 0, rejectedShortId: 0, headerFound: false,
              clientListComplete: false, completenessReason: "EMPTY_SNAPSHOT", usedAjaxFallback: true,
              sessionExpiredOnPage: false, truncatedAtPageLimit: false, lastPageError: "Empty snapshot",
            },
          };
        }
        if (mode === "partial_multipage") {
          return {
            normalizedBaseUrl: creds.panelUrl,
            fetchedAtMs: t2,
            monitoringComplete: true,
            monitoringPagesFetched: 1,
            clientListComplete: false,
            clientListError: "Page 2 returned HTTP 500",
            subscribers: [makeSub("m1", "Partial Overwrite Attempt", "")],
            monitoringByKey: {},
            clientDiagnostics: {
              expectedPages: 2, pagesFetched: 2, expectedTotalEntries: 2, rowsParsed: 1, uniqueSubscribers: 1,
              rejectedRows: 0, duplicateRows: 0, rejectedBlankId: 0, rejectedShortId: 0, headerFound: true,
              clientListComplete: false, completenessReason: "CLIENT_PAGE_FETCH_ERROR", usedAjaxFallback: false,
              sessionExpiredOnPage: false, truncatedAtPageLimit: false, lastPageError: "Page 2 returned HTTP 500",
            },
          };
        }
        return {
          normalizedBaseUrl: creds.panelUrl,
          fetchedAtMs: t3,
          monitoringComplete: true,
          monitoringPagesFetched: 1,
          clientListComplete: true,
          subscribers: [makeSub("m1", "Mirror One"), makeSub("m2", "Mirror Two")],
          monitoringByKey: {},
        };
      },
    };

    const engine = new CloudSyncEngine(db, null, mockClient);
    const conn = await engine.connectOrReplacePanel({
      userId: "admin_mirror",
      email: "sidratulmuntahahumaysha@gmail.com",
      displayName: "Admin",
      panelName: "Mirror Panel",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "u",
      password: "p",
    });

    const panel1 = await db.collection("cloud_accounts").doc("admin_mirror").collection("panels").doc(conn.panelId).get();
    assert.equal(panel1.get("lastSyncBatchId"), `sync_${t1}`);
    assert.equal(panel1.get("lastSuccessfulSnapshotAtMs"), t1);
    assert.equal(panel1.get("panelBatchCount"), 2);
    assert.equal(panel1.get("globalBatchCount"), 2);
    assert.equal(panel1.get("completenessReason"), "COMPLETE");
    assert.equal(panel1.get("clientExpectedPages"), 2);
    assert.equal(panel1.get("clientPagesFetched"), 2);

    // Empty snapshot MUST NOT overwrite valid snapshot or advance lastSyncBatchId
    mode = "empty_snapshot";
    const emptyRes = await engine.syncPanelWithRetry("admin_mirror", conn.panelId, "EMPTY_TEST", 1);
    assert.equal(emptyRes.monitoringComplete, false);
    const panelAfterEmpty = await db.collection("cloud_accounts").doc("admin_mirror").collection("panels").doc(conn.panelId).get();
    assert.equal(panelAfterEmpty.get("lastSyncBatchId"), `sync_${t1}`);
    assert.equal(panelAfterEmpty.get("lastSuccessfulSnapshotAtMs"), t1);
    assert.equal(panelAfterEmpty.get("subscriberCount"), 2);

    // Partial multi-page sync MUST NOT overwrite m1 or advance lastSyncBatchId or lastSuccessfulSnapshotAtMs
    mode = "partial_multipage";
    const partialRes = await engine.syncPanelWithRetry("admin_mirror", conn.panelId, "PARTIAL_TEST", 1);
    assert.equal(partialRes.monitoringComplete, false);
    const m1AfterPartial = await db.collection("subscribers").doc("m1").get();
    assert.equal(m1AfterPartial.get("customerName"), "Mirror One");
    assert.equal(m1AfterPartial.get("phoneNumber"), "01711111111");
    const panelAfterPartial = await db.collection("cloud_accounts").doc("admin_mirror").collection("panels").doc(conn.panelId).get();
    assert.equal(panelAfterPartial.get("lastSyncBatchId"), `sync_${t1}`);
    assert.equal(panelAfterPartial.get("lastSuccessfulSnapshotAtMs"), t1);
    assert.equal(panelAfterPartial.get("subscriberCount"), 2);
    assert.equal(panelAfterPartial.get("completenessReason"), "CLIENT_PAGE_FETCH_ERROR");

    // Simulate global mirror dropping 1 document for candidate batch sync_t3 -> MUST block advancing lastSyncBatchId
    const origCollection = db.collection.bind(db);
    db.collection = (name) => {
      const col = origCollection(name);
      if (name !== "subscribers") return col;
      return {
        ...col,
        where: (field, op, val) => {
          const q = col.where(field, op, val);
          return {
            async get() {
              const snap = await q.get();
              if (field === "syncBatchId" && val === `sync_${t3}`) {
                const sliced = snap.docs.slice(0, 1);
                return { docs: sliced, size: sliced.length, empty: sliced.length === 0 };
              }
              return snap;
            },
          };
        },
      };
    };

    mode = "mirror_mismatch";
    const mismatchRes = await engine.syncPanelWithRetry("admin_mirror", conn.panelId, "MISMATCH_TEST", 1);
    assert.equal(mismatchRes.monitoringComplete, false);
    const panelAfterMismatch = await origCollection("cloud_accounts").doc("admin_mirror").collection("panels").doc(conn.panelId).get();
    assert.equal(panelAfterMismatch.get("lastSyncBatchId"), `sync_${t1}`);
    assert.equal(panelAfterMismatch.get("lastSuccessfulSnapshotAtMs"), t1);
    assert.equal(panelAfterMismatch.get("completenessReason"), "MIRROR_COUNT_MISMATCH");
    assert.equal(panelAfterMismatch.get("panelBatchCount"), 2);
    assert.equal(panelAfterMismatch.get("globalBatchCount"), 1);
    db.collection = origCollection;
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("legacy DataTables aaData, iTotalRecords, array-of-arrays, expanded safe table IDs, and 5-row monitoring header scan", () => {
  // 1. Legacy DataTables aaData with object rows + iTotalRecords / iTotalDisplayRecords
  const legacyObjJson = JSON.stringify({
    sEcho: 1,
    iTotalRecords: 2,
    iTotalDisplayRecords: 2,
    aaData: [
      {
        username_ip: "pppoe_leg1",
        full_name: "Legacy User One",
        contact_no: "01710000001",
        package_name: "20Mbps",
        monthly_bill: 800,
        due: 0,
        status: "Active",
      },
      {
        client_id: "pppoe_leg2",
        client: "Legacy User Two",
        mobile: "01710000002",
        plan: "30Mbps",
        fee: 1000,
        balance: 200,
        status: "Due",
      },
    ],
  });
  const legacyObjRes = extractSubscribersFromJsonWithDiagnostics(legacyObjJson);
  assert.equal(legacyObjRes.diagnostics.headerFound, true);
  assert.equal(legacyObjRes.diagnostics.expectedTotalEntries, 2);
  assert.equal(legacyObjRes.diagnostics.rowsParsed, 2);
  assert.equal(legacyObjRes.subscribers.length, 2);
  assert.equal(legacyObjRes.subscribers[0].subscriberKey, "pppoe_leg1");
  assert.equal(legacyObjRes.subscribers[0].customerName, "Legacy User One");
  assert.equal(legacyObjRes.subscribers[1].subscriberKey, "pppoe_leg2");

  // 2. Legacy DataTables array-of-arrays using aoColumns metadata (with HTML stripped)
  const aoColumnsJson = JSON.stringify({
    iTotalRecords: 1,
    aoColumns: [
      { sTitle: "SL" },
      { sTitle: "User Name / IP" },
      { sTitle: "Client Name" },
      { sTitle: "Contact No" },
      { sTitle: "Package" },
      { sTitle: "Monthly Bill" },
      { sTitle: "Status" },
    ],
    aaData: [
      ["1", "<a href='/detail/1'>pppoe_arr1</a>", "<b>Array One</b>", "01710000003", "25Mbps", "900", "Active"],
    ],
  });
  const aoColumnsRes = extractSubscribersFromJsonWithDiagnostics(aoColumnsJson);
  assert.equal(aoColumnsRes.diagnostics.headerFound, true);
  assert.equal(aoColumnsRes.diagnostics.expectedTotalEntries, 1);
  assert.equal(aoColumnsRes.subscribers.length, 1);
  assert.equal(aoColumnsRes.subscribers[0].subscriberKey, "pppoe_arr1");
  assert.equal(aoColumnsRes.subscribers[0].customerName, "Array One");
  assert.equal(aoColumnsRes.subscribers[0].phoneNumber, "01710000003");
  assert.equal(aoColumnsRes.subscribers[0].monthlyFeeBdt, 900);

  // 3. Legacy DataTables array-of-arrays using paired HTML fallbackHeaders
  const clientHeaderHtml = `
    <table id="tblClients">
      <thead>
        <tr><th>#</th><th>PPPoE User</th><th>Customer</th><th>Phone</th><th>Package</th></tr>
      </thead>
      <tbody></tbody>
    </table>
    <table id="navigation"><tr><td>Home</td><td>Billing</td></tr></table>
  `;
  const headers = extractTableHeaderLabels(clientHeaderHtml, "tblClients");
  assert.deepEqual(headers, ["", "pppoeuser", "customer", "phone", "package"]);
  const pairedArrJson = JSON.stringify({
    iTotalDisplayRecords: 1,
    aaData: [["1", "pppoe_pair1", "Paired User", "01710000004", "15Mbps"]],
  });
  const pairedRes = extractSubscribersFromJsonWithDiagnostics(pairedArrJson, headers);
  assert.equal(pairedRes.diagnostics.headerFound, true);
  assert.equal(pairedRes.subscribers.length, 1);
  assert.equal(pairedRes.subscribers[0].subscriberKey, "pppoe_pair1");

  // 4. Unknown array-of-arrays schema WITHOUT metadata or HTML headers MUST fail closed
  const unknownArrJson = JSON.stringify({
    iTotalRecords: 2,
    aaData: [
      ["1", "mystery_a", "mystery_b"],
      ["2", "mystery_c", "mystery_d"],
    ],
  });
  const unknownRes = extractSubscribersFromJsonWithDiagnostics(unknownArrJson, []);
  assert.equal(unknownRes.diagnostics.headerFound, false);
  assert.equal(unknownRes.subscribers.length, 0);

  // 5. Expanded safe table IDs work while unrelated navigation tables remain ignored
  const expandedHtml = `
    <table id="navigation">
      <tr><th>ID</th><th>Name</th></tr>
      <tr><td>nav_fake</td><td>Not A Client</td></tr>
    </table>
    <table id="tblClients">
      <thead><tr><th>User Name / IP</th><th>Client</th><th>Contact No</th></tr></thead>
      <tbody><tr><td>pppoe_tbl1</td><td>Expanded Client</td><td>01710000005</td></tr></tbody>
    </table>
  `;
  const expandedRes = extractSubscribersFromHtmlWithDiagnostics(expandedHtml);
  assert.equal(expandedRes.diagnostics.headerFound, true);
  assert.deepEqual(expandedRes.subscribers.map((s) => s.subscriberKey), ["pppoe_tbl1"]);

  // 6. Monitoring table header located on row 4 (within first 5 rows) + expanded safe table ID
  const monHtml = `
    <table id="onlineClientMonitoringList">
      <tbody>
        <tr><td colspan="4">Live ISP Summary Banner</td></tr>
        <tr><td colspan="4">Updated 1m ago</td></tr>
        <tr><td colspan="4">Zone: Central</td></tr>
        <tr><th>User ID &amp; IP</th><th>Conn Status</th><th>Live IP</th><th>NAS</th></tr>
        <tr><td>pppoe_mon1</td><td>Online</td><td>10.10.10.1</td><td>nas-1</td></tr>
        <tr><td>pppoe_mon2</td><td>Disconnected</td><td></td><td>nas-1</td></tr>
        <tr><td>pppoe_mon3</td><td>Active</td><td>10.10.10.3</td><td>nas-1</td></tr>
      </tbody>
    </table>
  `;
  const monRows = extractMonitoringFromHtml(monHtml, 1_700_000_000_000);
  assert.equal(Object.keys(monRows).length, 3);
  assert.equal(monRows.pppoe_mon1.activeOnline, true);
  assert.equal(monRows.pppoe_mon2.activeOnline, false);
  assert.equal(monRows.pppoe_mon2.monitoringStatus, "Disconnected");
  // Non-standard "Active" must remain activeOnline=false (UNKNOWN under strict classifier)
  assert.equal(monRows.pppoe_mon3.activeOnline, false);
  assert.equal(monRows.pppoe_mon3.monitoringStatus, "Active");

  // 7. Monitoring JSON aaData array-of-arrays + strict status classification
  const monJson = JSON.stringify({
    aoColumns: [
      { sTitle: "PPPoE Username" },
      { sTitle: "Online Status" },
      { sTitle: "Live IP" },
    ],
    aaData: [
      ["pppoe_j1", "Connected", "10.0.1.1"],
      ["pppoe_j2", "Offline", ""],
      ["pppoe_j3", "Active", "10.0.1.3"],
    ],
  });
  const monJsonRows = extractMonitoringFromJson(monJson, 1_700_000_000_000);
  assert.equal(monJsonRows.pppoe_j1.activeOnline, true);
  assert.equal(monJsonRows.pppoe_j2.activeOnline, false);
  assert.equal(monJsonRows.pppoe_j3.activeOnline, false);
  assert.equal(monJsonRows.pppoe_j3.monitoringStatus, "Active");

  // 7b. Production-shaped ISP XAPI object rows: boolean status, HTML badge fallback,
  // CalledId mapping, and boolean precedence. All fixture identities/data are synthetic.
  const ispXapiJson = JSON.stringify({
    sEcho: 0,
    iTotalRecords: 3,
    iTotalDisplayRecords: 3,
    data: [
      {
        UserName: "synthetic_online_01",
        ClientCode: "SYN-001",
        ConnectivityStatus: true,
        IsActive: '<span class="label label-success">Connected</span>',
        CalledId: "AA:BB:CC:DD:EE:01",
        IpAddress: "192.0.2.10",
        ServerName: "Synthetic Server",
        UpTime: "2h 10m",
      },
      {
        UserName: "synthetic_offline_02",
        ClientCode: "SYN-002",
        ConnectivityStatus: false,
        IsActive: '<span class="label label-danger">Connected</span>',
        CalledId: "AA:BB:CC:DD:EE:02",
        IpAddress: "",
      },
      {
        UserName: "synthetic_badge_fallback_03",
        ClientCode: "SYN-003",
        ConnectivityStatus: null,
        IsActive: '<span class="label label-success">Connected</span>',
        CalledId: "AA:BB:CC:DD:EE:03",
      },
    ],
  });
  const ispXapiRows = extractMonitoringFromJson(ispXapiJson, 1_700_000_000_000);
  assert.equal(Object.keys(ispXapiRows).length, 3);
  assert.equal(ispXapiRows.synthetic_online_01.activeOnline, true);
  assert.equal(ispXapiRows.synthetic_online_01.monitoringStatus, "Connected");
  assert.equal(ispXapiRows.synthetic_online_01.callerIdMac, "AA:BB:CC:DD:EE:01");
  assert.equal(ispXapiRows.synthetic_online_01.liveIp, "192.0.2.10");
  assert.equal(ispXapiRows.synthetic_offline_02.activeOnline, false);
  assert.equal(ispXapiRows.synthetic_offline_02.monitoringStatus, "Disconnected");
  assert.equal(ispXapiRows.synthetic_offline_02.callerIdMac, "AA:BB:CC:DD:EE:02");
  assert.equal(ispXapiRows.synthetic_badge_fallback_03.activeOnline, true);
  assert.equal(ispXapiRows.synthetic_badge_fallback_03.monitoringStatus, "Connected");

  // XAPI supplementary fields and ASP.NET /Date(milliseconds)/ parsing.
  const supplemental = extractMonitoringFromJson(JSON.stringify({
    data: [{
      UserName: "synthetic_metadata_04",
      ConnectivityStatus: true,
      LastLinkUpOrDownTime: "2026-12-24 10:30:00",
      LastLinkUpOrDownTimeDate: "/Date(1798112003000)/",
      LastLogOutTime: "/Date(1798100000000)/",
      ServerId: 3,
      Service: "Home Broadband",
      Profile: "20 Mbps",
    }],
  }), 1_700_000_000_000);
  assert.equal(supplemental.synthetic_metadata_04.lastLinkUpOrDownTime, "2026-12-24 10:30:00");
  assert.equal(supplemental.synthetic_metadata_04.lastLinkUpOrDownTimeMs, 1798112003000);
  assert.equal(supplemental.synthetic_metadata_04.lastLogOutTimeMs, 1798100000000);
  assert.equal(supplemental.synthetic_metadata_04.serverId, "3");
  assert.equal(supplemental.synthetic_metadata_04.service, "Home Broadband");
  assert.equal(supplemental.synthetic_metadata_04.profile, "20 Mbps");

  // 8. Monitoring AJAX URL extractor allows same-origin HTTPS only and rejects off-origin
  const monAjaxHtml = `
    <script>
      $("#onlineClientMonitoringList").dataTable({
        "sAjaxSource": "/MACResellerMonitoring/GetOnlineClientsJson"
      });
      $("#capturedPanelEndpoint").dataTable({
        "sAjaxSource": "/MACResellerMonitoring/MacResellerMonitorAjax/?macResellerId=27&server=3&service=30"
      });
      $("#evil").dataTable({
        "sAjaxSource": "https://evil.example/steal"
      });
    </script>
  `;
  const monAjaxUrls = extractMonitoringDataTableAjaxUrls(
    monAjaxHtml,
    "https://rocketinternet.ispdigital.cloud/MACResellerMonitoring/Index"
  );
  assert.deepEqual(monAjaxUrls, [
    "https://rocketinternet.ispdigital.cloud/MACResellerMonitoring/GetOnlineClientsJson",
    "https://rocketinternet.ispdigital.cloud/MACResellerMonitoring/MacResellerMonitorAjax/?macResellerId=27&server=3&service=30",
  ]);
  assert.equal(
    isSafeReadOnlyMonitoringPath("/MACResellerMonitoring/MACResellerMonitorAjax/"),
    true
  );
  assert.equal(
    isSafeReadOnlyMonitoringPath("/MACResellerMonitoring/MACResellersClientMonitoringSyncByUser"),
    false
  );
  // Compound AJAX action names must not bypass the read-only path guard.
  assert.equal(
    isSafeReadOnlyMonitoringPath("/MACResellerMonitoring/AjaxEnableInSoftwareDisableInMikrotikList"),
    false
  );
  // Report tabs such as the profile-mismatch list are not an online-monitoring source.
  assert.equal(isSafeReadOnlyMonitoringPath("/MACResellerMonitoring/AjaxProfileMismatchList"), false);
  assert.equal(isSafeReadOnlyMonitoringPath("/MACResellerMonitoring/AjaxOnlineList"), true);
  // Exact spelling returned by the live panel page (typo included) must be blocked too.
  assert.equal(
    isSafeReadOnlyMonitoringPath("/MACResellerMonitoring/AjaxEnableInSoftwareDisableInMikrtotikList"),
    false
  );
});

test("IspPanelClient sends X-Requested-With and same-origin Referer on client & monitoring AJAX fallbacks", async () => {
  const originalFetch = global.fetch;
  const recordedAjaxHeaders = [];
  const base = "https://rocketinternet.ispdigital.cloud";
  const resp = (body, status = 200, headers = {}) =>
    new Response(body, { status, headers: { "content-type": "text/html", ...headers } });

  global.fetch = async (url, init = {}) => {
    const u = String(url);
    const hdrs = init.headers || {};
    const headerGet = (name) => {
      if (hdrs instanceof Headers) return hdrs.get(name) || "";
      const key = Object.keys(hdrs).find((k) => k.toLowerCase() === name.toLowerCase());
      return key ? String(hdrs[key]) : "";
    };

    if (u.includes("/Account/Login") && (init.method || "GET") === "GET") {
      return resp(
        `<form action="/Account/Login" method="post">
          <input name="__RequestVerificationToken" value="tok_ajax" />
          <input name="UserName" type="text" />
          <input name="Password" type="password" />
        </form>`,
        200,
        { "set-cookie": "ASP.NET_SessionId=sess_ajax; Path=/; HttpOnly" }
      );
    }
    if (u.includes("/Account/Login") && init.method === "POST") {
      return resp("", 302, { Location: "/MacResellerDashboard/Index" });
    }
    if (u.includes("/MacResellerDashboard/Index")) {
      return resp("<html><body>Dashboard</body></html>");
    }
    if (u.includes("/MACResellerClient/Index")) {
      return resp(`
        <html><body>
          <table id="tblClients">
            <thead><tr><th>User Name / IP</th><th>Client Name</th><th>Contact No</th><th>Status</th></tr></thead>
            <tbody></tbody>
          </table>
          <script>
            $('#tblClients').dataTable({
              sAjaxSource: '/MACResellerClient/GetLegacyClients'
            });
          </script>
        </body></html>
      `);
    }
    if (u.includes("/MACResellerClient/GetLegacyClients")) {
      recordedAjaxHeaders.push({
        url: u,
        xRequestedWith: headerGet("X-Requested-With"),
        referer: headerGet("Referer"),
      });
      return new Response(
        JSON.stringify({
          iTotalRecords: 2,
          iTotalDisplayRecords: 2,
          aaData: [
            ["pppoe_a1", "Ajax User One", "01720000001", "Active"],
            ["pppoe_a2", "Ajax User Two", "01720000002", "Active"],
          ],
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    if (u.includes("/MACResellerMonitoring/Index")) {
      return resp(`
        <html><body>
          <select id="macResellerId"><option value="27" selected>Reseller</option></select>
          <select id="server"><option value="3" selected>Server</option></select>
          <select id="service"><option value="30" selected>Service</option></select>
          <table id="onlineClientMonitoringList">
            <thead><tr><th>PPPoE Username</th><th>Online Status</th><th>Live IP</th></tr></thead>
            <tbody></tbody>
          </table>
          <script>
            $('#onlineClientMonitoringList').dataTable({
              // This action-like helper must be rejected; client should use the safe known GET fallback.
            sAjaxSource: '/MACResellerMonitoring/AjaxEnableInSoftwareDisableInMikrotikList'
            });
          </script>
        </body></html>
      `);
    }
    if (u.includes("/MACResellerMonitoring/MacResellerMonitorAjax/")) {
      const parsed = new URL(u);
      assert.equal(parsed.searchParams.get("macResellerId"), "27");
      assert.equal(parsed.searchParams.get("server"), "3");
      assert.equal(parsed.searchParams.get("service"), "30");
      assert.equal(parsed.searchParams.get("status"), "0");
      recordedAjaxHeaders.push({
        url: u,
        xRequestedWith: headerGet("X-Requested-With"),
        referer: headerGet("Referer"),
      });
      return new Response(
        JSON.stringify({
          aaData: [
            ["pppoe_a1", "Online", "10.20.0.1"],
            ["pppoe_a2", "Offline", ""],
          ],
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    return resp("", 404);
  };

  try {
    const client = new IspPanelClient();
    const snap = await client.fetchFullSnapshot({
      panelUrl: base,
      username: "synthetic_user",
      password: "synthetic_password",
    });

    assert.equal(snap.clientListComplete, true);
    assert.equal(snap.clientDiagnostics.usedAjaxFallback, true);
    assert.equal(snap.clientDiagnostics.headerFound, true);
    assert.equal(snap.subscribers.length, 2);
    assert.equal(snap.monitoringComplete, true);
    assert.equal(snap.monitoringPagesFetched >= 2, true);
    assert.equal(snap.monitoringByKey.pppoe_a1.activeOnline, true);
    assert.equal(snap.monitoringByKey.pppoe_a2.activeOnline, false);

    assert.equal(recordedAjaxHeaders.length, 2);
    for (const req of recordedAjaxHeaders) {
      assert.equal(req.xRequestedWith, "XMLHttpRequest");
      assert.equal(req.referer.startsWith(base), true);
    }
  } finally {
    global.fetch = originalFetch;
  }
});

test("CloudSyncEngine preserves SCHEMA_HEADER_MISMATCH over EMPTY_SNAPSHOT and /v1/cloud/status exposes parser diagnostics without PII", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const db = createMemoryFirestore({
      "admins/admin_diag": { role: "admin" },
    });
    const t1 = 1_700_300_000_000;
    const t2 = 1_700_300_120_000;
    let mode = "valid";

    const mockClient = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          code: "AUTH_SUCCESS",
          statusLabel: "Authentication Successful",
          normalizedBaseUrl: creds.panelUrl,
          clientCount: 1,
          onlineCount: 1,
          offlineCount: 0,
          unknownCount: 0,
          totalMonitored: 1,
          monitoringComplete: true,
          message: "ok",
        };
      },
      async fetchFullSnapshot(creds) {
        if (mode === "valid") {
          return {
            normalizedBaseUrl: creds.panelUrl,
            fetchedAtMs: t1,
            monitoringComplete: true,
            monitoringPagesFetched: 1,
            clientListComplete: true,
            subscribers: [
              {
                subscriberKey: "diag_u1",
                subscriberId: "diag_u1",
                customerName: "Synthetic Private Name",
                phoneNumber: "01799998888",
                packageName: "20Mbps",
                monthlyFeeBdt: 800,
                dueAmountBdt: 0,
                billingCycle: "",
                connectionStatus: "ACTIVE",
                rawPanelStatus: "Active",
                zoneArea: "",
                subZoneBox: "",
                connectionType: "PPPoE",
                ipAddress: "",
                macAddress: "",
                connectionDate: "",
                address: "",
              },
            ],
            monitoringByKey: {
              diag_u1: {
                subscriberKey: "diag_u1",
                subscriberId: "diag_u1",
                activeOnline: true,
                monitoringStatus: "Online",
                liveIp: "10.9.9.1",
                uptime: "2h",
                callerIdMac: "",
                rxRate: "",
                txRate: "",
                rxTotal: "",
                txTotal: "",
                nasInterface: "",
                pingDetails: "",
                observedAtMs: t1,
              },
            },
            clientDiagnostics: {
              expectedPages: 1,
              pagesFetched: 1,
              expectedTotalEntries: 1,
              rowsParsed: 1,
              uniqueSubscribers: 1,
              rejectedRows: 0,
              duplicateRows: 0,
              rejectedBlankId: 0,
              rejectedShortId: 0,
              headerFound: true,
              clientListComplete: true,
              completenessReason: "COMPLETE",
              usedAjaxFallback: false,
              sessionExpiredOnPage: false,
              truncatedAtPageLimit: false,
              lastPageError: "",
            },
          };
        }
        return {
          normalizedBaseUrl: creds.panelUrl,
          fetchedAtMs: t2,
          monitoringComplete: true,
          monitoringPagesFetched: 2,
          clientListComplete: false,
          subscribers: [],
          monitoringByKey: {},
          clientDiagnostics: {
            expectedPages: 4,
            pagesFetched: 4,
            expectedTotalEntries: 0,
            rowsParsed: 0,
            uniqueSubscribers: 0,
            rejectedRows: 0,
            duplicateRows: 0,
            rejectedBlankId: 0,
            rejectedShortId: 0,
            headerFound: false,
            clientListComplete: false,
            completenessReason: "SCHEMA_HEADER_MISMATCH",
            usedAjaxFallback: true,
            sessionExpiredOnPage: false,
            truncatedAtPageLimit: false,
            lastPageError: "",
          },
        };
      },
    };

    const engine = new CloudSyncEngine(db, null, mockClient);
    const conn = await engine.connectOrReplacePanel({
      userId: "admin_diag",
      email: "admin@example.test",
      displayName: "Admin Diag",
      panelName: "Diag Panel",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "synthetic_panel_user",
      password: "synthetic_panel_password",
    });

    mode = "schema_mismatch_empty";
    const res = await engine.syncPanelWithRetry("admin_diag", conn.panelId, "DIAG_TEST", 1);
    assert.equal(res.monitoringComplete, false);

    const panelDoc = await db
      .collection("cloud_accounts")
      .doc("admin_diag")
      .collection("panels")
      .doc(conn.panelId)
      .get();

    // Must preserve SCHEMA_HEADER_MISMATCH instead of overwriting with EMPTY_SNAPSHOT
    assert.equal(panelDoc.get("completenessReason"), "SCHEMA_HEADER_MISMATCH");
    assert.equal(panelDoc.get("headerFound"), false);
    assert.equal(panelDoc.get("usedAjaxFallback"), true);
    assert.equal(panelDoc.get("clientPagesFetched"), 4);
    assert.equal(panelDoc.get("clientExpectedPages"), 4);
    assert.equal(panelDoc.get("clientRowsParsed"), 0);
    assert.equal(panelDoc.get("monitoringPagesFetched"), 2);
    // Prior valid snapshot MUST remain untouched
    assert.equal(panelDoc.get("lastSyncBatchId"), `sync_${t1}`);
    assert.equal(panelDoc.get("subscriberCount"), 1);
    assert.equal(panelDoc.get("lastSyncAtMs"), t1);
    assert.equal(panelDoc.get("lastSuccessfulSnapshotAtMs"), t1);
    assert.equal(String(panelDoc.get("lastSyncError") || "").includes("SCHEMA_HEADER_MISMATCH"), true);

    const fakeAuth = {
      async verifyIdToken() {
        return { uid: "admin_diag", email: "admin@example.test", email_verified: true, name: "Admin Diag" };
      },
    };
    const app = createCloudConnectApp({ db, auth: fakeAuth, panelClient: mockClient });
    const server = await new Promise((resolve) => {
      const s = app.listen(0, "127.0.0.1", () => resolve(s));
    });
    try {
      const httpRes = await fetch(`http://127.0.0.1:${server.address().port}/v1/cloud/status`, {
        headers: { Authorization: "Bearer ok" },
      });
      const json = await httpRes.json();
      assert.equal(httpRes.status, 200);
      const activeDiag = json.panels[0].snapshotDiagnostics;
      assert.equal(activeDiag.headerFound, false);
      assert.equal(activeDiag.usedAjaxFallback, true);
      assert.equal(activeDiag.completenessReason, "SCHEMA_HEADER_MISMATCH");
      assert.equal(activeDiag.pagesFetched, 4);
      assert.equal(activeDiag.expectedPages, 4);
      assert.equal(activeDiag.rowsParsed, 0);
      assert.equal(activeDiag.monitoringPagesFetched, 2);
      assert.equal(activeDiag.panelBatchCount, 1);
      assert.equal(activeDiag.globalBatchCount, 1);

      const rawText = JSON.stringify(json);
      assert.equal(rawText.includes("synthetic_panel_password"), false);
      assert.equal(rawText.includes("Synthetic Private Name"), false);
      assert.equal(rawText.includes("01799998888"), false);
    } finally {
      server.close();
    }
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("Regression: blocks mutating/action panel endpoints while fetching safe multi-page 52-subscriber dataset accurately", async () => {
  const blockedFragments = [
    "/MACResellerClient/IndividualMacAddressCheck/42?page=2",
    "/MACResellerClient/MonthlyBillGenerationAsync?page=2",
    "/MACResellerClient/Details/123?page=2",
    "/MACResellerClient/Edit/123?page=2",
    "/MACResellerClient/Delete/123?page=2",
    "/MACResellerClient/Fixer?page=2",
    "/MACResellerClient/Reset/10?page=2",
    "/MACResellerClient/Disable/10?page=2",
    "/MACResellerClient/Enable/10?page=2",
    "/MACResellerClient/ChangePackage/10?page=2",
    "/MACResellerClient/SendSms?page=2",
    "/Account/Login?page=2",
    "/Account/Logoff?page=2",
  ];
  const adversarialNavHtml = `
    ${blockedFragments.map((u) => `<a class="page-link" href="${u}">X</a>`).join("\n")}
    <a class="page-link" href="/MACResellerClient/Index?page=2">2</a>
    <script>
      $("#t").dataTable({
        ajax: "/MACResellerClient/IndividualMacAddressCheck/99",
        url: "/MACResellerClient/MonthlyBillGenerationAsync",
        sAjaxSource: "/MACResellerClient/GetLegacyClients"
      });
    </script>
  `;
  const filteredPages = extractClientListPaginationUrls(
    adversarialNavHtml,
    "https://panel.example/MACResellerClient/Index",
    "/MACResellerClient/Index"
  );
  assert.deepEqual(filteredPages, ["https://panel.example/MACResellerClient/Index?page=2"]);

  const filteredAjax = extractClientDataTableAjaxUrls(
    adversarialNavHtml,
    "https://panel.example/MACResellerClient/Index"
  );
  assert.deepEqual(filteredAjax, ["https://panel.example/MACResellerClient/GetLegacyClients"]);

  // Simulate 52 distinct subscribers across 3 HTML/AJAX pages + overlap duplicates
  const originalFetch = global.fetch;
  const fetchedUrls = [];
  const makeRow = (n) => [
    `sub_${String(n).padStart(2, "0")}`,
    `Subscriber ${n}`,
    `0170000${String(n).padStart(4, "0")}`,
    "20 Mbps",
    "800",
    n % 10 === 0 ? "100" : "0",
    "Active",
  ];
  const page1Rows = Array.from({ length: 20 }, (_, i) => makeRow(i + 1));
  const page2Rows = Array.from({ length: 20 }, (_, i) => makeRow(i + 19)); // overlaps 19, 20
  const page3Rows = Array.from({ length: 15 }, (_, i) => makeRow(i + 38)); // 38..52 (overlaps 38)

  const tableHtml = (rows, nav) => `
    <table id="tblMACResellerClients">
      <thead><tr><th>ID/IP</th><th>Client Name</th><th>Mobile</th><th>Package</th><th>M.Bill</th><th>Due</th><th>Status</th></tr></thead>
      <tbody>${rows.map((r) => `<tr>${r.map((c) => `<td>${c}</td>`).join("")}</tr>`).join("")}</tbody>
    </table>
    ${nav}
  `;

  global.fetch = async (url, init = {}) => {
    const u = String(url);
    fetchedUrls.push(u);
    if (u.includes("IndividualMacAddressCheck") || u.includes("MonthlyBill")) {
      return new Response("Forbidden mutating action", { status: 500 });
    }
    if (u.endsWith("/Account/Login") && (init.method || "GET") === "GET") {
      return new Response(`<form action="/Account/Login" method="post"><input name="Username"/><input type="password" name="Password"/></form>`, {
        status: 200,
        headers: { "set-cookie": "ASP.NET_SessionId=s52; Path=/" },
      });
    }
    if (u.endsWith("/Account/Login")) {
      return new Response("", { status: 302, headers: { location: "/MacResellerDashboard/Index" } });
    }
    if (u.includes("/MacResellerDashboard/Index")) {
      return new Response("<html><body>OK</body></html>", { status: 200 });
    }
    if (u.endsWith("/MACResellerClient/Index")) {
      return new Response(
        tableHtml(
          page1Rows,
          `<div>Showing 1 to 20 of 52 entries</div>
           <a class="page-link" href="/MACResellerClient/IndividualMacAddressCheck/99?page=9">Bad</a>
           <a class="page-link" href="/MACResellerClient/Index?page=2">2</a>
           <a class="page-link" href="/MACResellerClient/Index?page=3">3</a>`
        ),
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.includes("page=2")) {
      return new Response(tableHtml(page2Rows, ""), { status: 200, headers: { "content-type": "text/html" } });
    }
    if (u.includes("page=3")) {
      return new Response(
        `<table id="tblClients"><thead><tr><th>ID/IP</th><th>Client Name</th><th>Mobile</th><th>Package</th><th>M.Bill</th><th>Due</th><th>Status</th></tr></thead><tbody></tbody></table>
         <script>$('#tblClients').dataTable({ ajax: '/MACResellerClient/IndividualMacAddressCheck/1', sAjaxSource: '/MACResellerClient/GetLegacyClients?p=3' });</script>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.includes("/MACResellerClient/GetLegacyClients?p=3")) {
      return new Response(
        JSON.stringify({
          iTotalRecords: 52,
          iTotalDisplayRecords: 52,
          aoColumns: [
            { sTitle: "ID/IP" }, { sTitle: "Client Name" }, { sTitle: "Mobile" },
            { sTitle: "Package" }, { sTitle: "M.Bill" }, { sTitle: "Due" }, { sTitle: "Status" },
          ],
          aaData: page3Rows,
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    if (u.includes("/MACResellerMonitoring/Index")) {
      return new Response(
        `<table id="adminOnlineClientMonitoringList">
           <tr><th>PPPoE ID</th><th>Conn Status</th><th>IP</th></tr>
           <tr><td>sub_01</td><td>Connected</td><td>10.0.0.1</td></tr>
           <tr><td>sub_02</td><td>Offline</td><td></td></tr>
           <tr><td>sub_03</td><td>Active</td><td>10.0.0.3</td></tr>
         </table>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    return new Response("not found", { status: 404 });
  };

  try {
    const client = new IspPanelClient();
    const snap = await client.fetchFullSnapshot({
      panelUrl: "https://panel.example",
      username: "admin",
      password: "secret",
    });
    assert.equal(snap.clientListComplete, true);
    assert.equal(snap.clientDiagnostics.completenessReason, "COMPLETE");
    assert.equal(snap.subscribers.length, 52);
    assert.equal(fetchedUrls.some((u) => u.includes("IndividualMacAddressCheck")), false);
    assert.equal(snap.monitoringByKey.sub_01.activeOnline, true);
    assert.equal(snap.monitoringByKey.sub_02.activeOnline, false);
    assert.equal(snap.monitoringByKey.sub_03.activeOnline, false);
    assert.equal(classifyMonitoringStatus("Active"), "UNKNOWN");
    assert.equal(classifyMonitoringStatus("Connected"), "ONLINE");
    assert.equal(classifyMonitoringStatus("Disconnected"), "OFFLINE");
  } finally {
    global.fetch = originalFetch;
  }
});

test("CloudSyncEngine clamps all synced subscriber string and numeric fields to firestore.rules bounds", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const db = createMemoryFirestore();
    const now = 1_700_400_000_000;
    const mockClient = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          code: "AUTH_SUCCESS",
          statusLabel: "OK",
          normalizedBaseUrl: creds.panelUrl,
          clientCount: 1,
          onlineCount: 1,
          offlineCount: 0,
          unknownCount: 0,
          totalMonitored: 1,
          monitoringComplete: true,
          message: "ok",
        };
      },
      async fetchFullSnapshot(creds) {
        return {
          normalizedBaseUrl: creds.panelUrl,
          fetchedAtMs: now,
          monitoringComplete: true,
          monitoringPagesFetched: 1,
          clientListComplete: true,
          subscribers: [
            {
              subscriberKey: "clamp_u1",
              subscriberId: "clamp_u1",
              panelCustomerId: "not-digits-123",
              customerName: "A".repeat(120),
              phoneNumber: "0".repeat(40),
              packageName: "P".repeat(100),
              monthlyFeeBdt: 99_999_999,
              dueAmountBdt: -50,
              billingCycle: "B".repeat(60),
              connectionStatus: "ACTIVE",
              rawPanelStatus: "S".repeat(80),
              zoneArea: "Z".repeat(90),
              subZoneBox: "X".repeat(110),
              connectionType: "C".repeat(60),
              ipAddress: "1".repeat(90),
              macAddress: "M".repeat(60),
              connectionDate: "D".repeat(70),
              address: "L".repeat(250),
            },
          ],
          monitoringByKey: {
            clamp_u1: {
              subscriberKey: "clamp_u1",
              subscriberId: "clamp_u1",
              activeOnline: true,
              monitoringStatus: "Connected",
              liveIp: "2".repeat(90),
              uptime: "U".repeat(70),
              callerIdMac: "K".repeat(70),
              rxRate: "R".repeat(60),
              txRate: "T".repeat(60),
              rxTotal: "X".repeat(60),
              txTotal: "Y".repeat(60),
              nasInterface: "N".repeat(90),
              pingDetails: "G".repeat(180),
              observedAtMs: now,
            },
          },
        };
      },
    };

    const engine = new CloudSyncEngine(db, null, mockClient);
    const conn = await engine.connectOrReplacePanel({
      userId: "admin_clamp",
      email: "admin@example.test",
      displayName: "Admin",
      panelName: "Clamp Panel",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "u",
      password: "p",
    });
    assert.equal(conn.syncedCount, 1);

    const doc = await db.collection("subscribers").doc("clamp_u1").get();
    assert.equal(doc.get("customerName").length, 80);
    assert.equal(doc.get("phoneNumber").length, 20);
    assert.equal(doc.get("packageName").length, 60);
    assert.equal(doc.get("monthlyFeeBdt"), 1_000_000);
    assert.equal(doc.get("dueAmountBdt"), 0);
    assert.equal(doc.get("subZoneBox").length, 60);
    assert.equal(doc.get("connectionType").length, 30);
    assert.equal(doc.get("macAddress").length, 32);
    assert.equal(doc.get("callerIdMac").length, 40);
    assert.equal(doc.get("nasInterface").length, 60);
    assert.equal(doc.get("connectionDate").length, 48);
    assert.equal(doc.get("address").length, 180);
    assert.equal(doc.get("pingDetails").length, 120);
    assert.equal(doc.get("panelCustomerId"), undefined);
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("IspPanelClient extracts AjaxCustomerList POST config, recovers from bare GET HTTP 500, and paginates DataTables offsets", async () => {
  const base = "https://rocketinternet.ispdigital.cloud";
  const multiKeyClientHtml = `
    <html><body>
      <input name="__RequestVerificationToken" value="anti_forgery_client_1" />
      <table id="tblClients">
        <thead><tr><th>SL</th><th>User Name / IP</th><th>Client Name</th><th>Contact No</th><th>Package</th><th>Bill</th><th>Due</th><th>Status</th></tr></thead>
        <tbody></tbody>
      </table>
      <script>
        $('#tblClients').DataTable({
          processing: true,
          serverSide: true,
          ajax: {
            type: "POST",
            url: "/MACResellerClient/AjaxCustomerList"
          }
        });
        $('#mac').on('click', function() {
          $.post('/MACResellerClient/IndividualMacAddressCheck', { id: 1 });
          $.post('/MACResellerClient/MonthlyBillGenerationAsync', { id: 1 });
        });
      </script>
    </body></html>
  `;
  const extractedSpecs = extractClientDataTableAjaxRequests(
    multiKeyClientHtml,
    `${base}/MACResellerClient/Index`
  );
  assert.deepEqual(extractedSpecs, [
    { url: `${base}/MACResellerClient/AjaxCustomerList`, method: "POST" },
  ]);

  const monMultiKeyHtml = `
    <html><body>
      <script>
        $('#mon').DataTable({
          processing: true,
          type: 'POST',
          ajax: {
            type: 'POST',
            url: '/MACResellerMonitoring/AjaxMonitoringList'
          }
        });
      </script>
    </body></html>
  `;
  assert.deepEqual(
    extractMonitoringDataTableAjaxRequests(monMultiKeyHtml, `${base}/MACResellerMonitoring/Index`),
    [{ url: `${base}/MACResellerMonitoring/AjaxMonitoringList`, method: "POST" }]
  );

  // End-to-end simulation: AjaxCustomerList returns HTTP 500 on GET and requires DataTables POST + CSRF + start/length offsets
  const originalFetch = global.fetch;
  const clientCalls = [];
  const monCalls = [];
  const allRows = Array.from({ length: 52 }, (_, idx) => {
    const n = idx + 1;
    return [
      String(n),
      `pppoe_u${n}`,
      `Subscriber ${n}`,
      `0171000${String(n).padStart(4, "0")}`,
      "20Mbps",
      "800",
      n % 5 === 0 ? "200" : "0",
      "Active",
    ];
  });

  const resp = (body, status = 200, headers = {}) =>
    new Response(body, { status, headers: { "content-type": "text/html", ...headers } });

  global.fetch = async (url, init = {}) => {
    const u = String(url);
    const method = (init.method || "GET").toUpperCase();
    const hdrs = init.headers || {};
    const headerGet = (name) => {
      if (hdrs instanceof Headers) return hdrs.get(name) || "";
      const key = Object.keys(hdrs).find((k) => k.toLowerCase() === name.toLowerCase());
      return key ? String(hdrs[key]) : "";
    };

    if (u.includes("/Account/Login") && method === "GET") {
      return resp(
        `<form action="/Account/Login" method="post">
          <input name="__RequestVerificationToken" value="tok_dt" />
          <input name="UserName" type="text" />
          <input name="Password" type="password" />
        </form>`,
        200,
        { "set-cookie": "ASP.NET_SessionId=sess_dt; Path=/; HttpOnly" }
      );
    }
    if (u.includes("/Account/Login") && method === "POST") {
      return resp("", 302, { Location: "/MacResellerDashboard/Index" });
    }
    if (u.includes("/MacResellerDashboard/Index")) {
      return resp("<html><body>Dashboard</body></html>");
    }
    if (u.includes("/MACResellerClient/Index")) {
      return resp(multiKeyClientHtml);
    }
    if (u.includes("/MACResellerClient/AjaxCustomerList")) {
      const bodyParams = new URLSearchParams(String(init.body || ""));
      const queryParams = new URL(u).searchParams;
      clientCalls.push({
        method,
        xRequestedWith: headerGet("X-Requested-With"),
        referer: headerGet("Referer"),
        origin: headerGet("Origin"),
        csrfHeader: headerGet("RequestVerificationToken"),
        csrfForm: bodyParams.get("__RequestVerificationToken") || "",
        start: method === "POST" ? bodyParams.get("start") : queryParams.get("start"),
        length: method === "POST" ? bodyParams.get("length") : queryParams.get("length"),
      });
      if (method !== "POST" || !bodyParams.has("start") || bodyParams.get("__RequestVerificationToken") !== "anti_forgery_client_1") {
        return resp("ASP.NET MVC 500 Internal Server Error", 500);
      }
      const start = Number(bodyParams.get("start") || 0);
      const pageSize = 25;
      const slice = allRows.slice(start, start + pageSize);
      return new Response(
        JSON.stringify({
          draw: Number(bodyParams.get("draw") || 1),
          recordsTotal: allRows.length,
          recordsFiltered: allRows.length,
          data: slice,
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    if (u.includes("/MACResellerMonitoring/Index")) {
      return resp(`
        <html><body>
          <input name="__RequestVerificationToken" value="mon_tok_1" />
          <table id="onlineClientMonitoringList">
            <thead><tr><th>PPPoE Username</th><th>Online Status</th><th>Live IP</th></tr></thead>
            <tbody></tbody>
          </table>
          <script>
            $('#onlineClientMonitoringList').DataTable({
              ajax: { url: '/MACResellerMonitoring/AjaxOnlineList', type: 'GET' }
            });
          </script>
        </body></html>
      `);
    }
    if (u.includes("/MACResellerMonitoring/AjaxOnlineList")) {
      const uObj = new URL(u);
      monCalls.push({
        method,
        start: uObj.searchParams.get("start"),
        length: uObj.searchParams.get("length"),
        xRequestedWith: headerGet("X-Requested-With"),
      });
      if (!uObj.searchParams.has("start")) {
        return resp("Missing DataTables parameters", 500);
      }
      const start = Number(uObj.searchParams.get("start") || 0);
      const monSlice = start === 0
        ? [["pppoe_u1", "Online", "10.0.0.1"], ["pppoe_u2", "Offline", ""]]
        : [["pppoe_u3", "Online", "10.0.0.3"]];
      return new Response(
        JSON.stringify({
          iTotalRecords: 3,
          iTotalDisplayRecords: 3,
          aaData: monSlice,
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    return resp("", 404);
  };

  try {
    const client = new IspPanelClient();
    const snap = await client.fetchFullSnapshot({
      panelUrl: base,
      username: "synthetic_user",
      password: "synthetic_password",
    });

    assert.equal(snap.clientListComplete, true);
    assert.equal(snap.clientDiagnostics.completenessReason, "COMPLETE");
    assert.equal(snap.clientDiagnostics.usedAjaxFallback, true);
    assert.equal(snap.subscribers.length, 52);
    assert.equal(snap.clientDiagnostics.expectedTotalEntries, 52);

    assert.equal(clientCalls.length, 3);
    assert.deepEqual(
      clientCalls.map((c) => ({ method: c.method, start: c.start })),
      [
        { method: "POST", start: "0" },
        { method: "POST", start: "25" },
        { method: "POST", start: "50" },
      ]
    );
    for (const c of clientCalls) {
      assert.equal(c.xRequestedWith, "XMLHttpRequest");
      assert.equal(c.origin, base);
      assert.equal(c.referer, `${base}/MACResellerClient/Index`);
      assert.equal(c.csrfHeader, "anti_forgery_client_1");
      assert.equal(c.csrfForm, "anti_forgery_client_1");
    }

    assert.equal(snap.monitoringComplete, true);
    assert.equal(monCalls.length, 2);
    assert.equal(snap.monitoringByKey.pppoe_u1.activeOnline, true);
    assert.equal(snap.monitoringByKey.pppoe_u2.activeOnline, false);
    assert.equal(snap.monitoringByKey.pppoe_u3.activeOnline, true);
  } finally {
    global.fetch = originalFetch;
  }
});

test("complete Client List profiles merge during incomplete Monitoring without advancing the active snapshot batch", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  try {
    const db = createMemoryFirestore();
    const t1 = 1_700_400_000_000;
    const t2 = t1 + 60_000;
    let mode = "complete";

    const subscriber = (key, name, fee) => ({
      subscriberKey: key,
      subscriberId: key,
      customerName: name,
      phoneNumber: "",
      packageName: "20Mbps",
      monthlyFeeBdt: fee,
      dueAmountBdt: 0,
      billingCycle: "Monthly",
      connectionStatus: "ACTIVE",
      rawPanelStatus: "Active",
      zoneArea: "Test Zone",
      subZoneBox: "",
      connectionType: "PPPoE",
      ipAddress: "",
      macAddress: "",
      connectionDate: "",
      address: "",
    });
    const monitoring = (key, observedAtMs) => ({
      subscriberKey: key,
      subscriberId: key,
      activeOnline: true,
      monitoringStatus: "Online",
      liveIp: "",
      uptime: "",
      callerIdMac: "",
      rxRate: "",
      txRate: "",
      rxTotal: "",
      txTotal: "",
      nasInterface: "",
      pingDetails: "",
      observedAtMs,
    });

    const mockClient = {
      async verifyAndProbe(creds) {
        return {
          authenticated: true,
          code: "AUTH_SUCCESS",
          statusLabel: "Authentication Successful",
          normalizedBaseUrl: creds.panelUrl,
          clientCount: 2,
          onlineCount: 2,
          offlineCount: 0,
          unknownCount: 0,
          totalMonitored: 2,
          monitoringComplete: true,
          message: "ok",
        };
      },
      async fetchFullSnapshot(creds) {
        if (mode === "complete") {
          return {
            normalizedBaseUrl: creds.panelUrl,
            fetchedAtMs: t1,
            clientListComplete: true,
            monitoringComplete: true,
            monitoringPagesFetched: 1,
            subscribers: [subscriber("batch_u1", "Original One", 800), subscriber("batch_u2", "Original Two", 600)],
            monitoringByKey: { batch_u1: monitoring("batch_u1", t1), batch_u2: monitoring("batch_u2", t1) },
          };
        }
        return {
          normalizedBaseUrl: creds.panelUrl,
          fetchedAtMs: t2,
          clientListComplete: true,
          monitoringComplete: false,
          monitoringPagesFetched: 0,
          monitoringError: "Synthetic monitoring page failure",
          subscribers: [
            subscriber("batch_u1", "Updated One", 900),
            subscriber("batch_u2", "Updated Two", 700),
            subscriber("batch_u3", "New Three", 500),
          ],
          monitoringByKey: {},
          clientDiagnostics: {
            expectedPages: 1,
            pagesFetched: 1,
            expectedTotalEntries: 3,
            rowsParsed: 3,
            uniqueSubscribers: 3,
            rejectedRows: 0,
            duplicateRows: 0,
            headerFound: true,
            clientListComplete: true,
            completenessReason: "COMPLETE",
          },
        };
      },
    };

    const engine = new CloudSyncEngine(db, null, mockClient);
    const connected = await engine.connectOrReplacePanel({
      userId: "admin_profile_merge",
      email: "admin@example.test",
      displayName: "Synthetic Admin",
      panelName: "Synthetic Panel",
      panelUrl: "https://panel.example.test",
      username: "synthetic-user",
      password: "synthetic-password",
    });

    const panelRef = db.collection("cloud_accounts").doc("admin_profile_merge")
      .collection("panels").doc(connected.panelId);
    const panelSubs = panelRef.collection("subscribers");
    const initialPanel = await panelRef.get();
    const initialBatchId = initialPanel.get("lastSyncBatchId");
    assert.equal(initialBatchId, `sync_${t1}`);
    assert.equal(initialPanel.get("subscriberCount"), 2);

    mode = "incomplete_monitoring";
    const outcome = await engine.syncPanelWithRetry("admin_profile_merge", connected.panelId, "SYNTHETIC_PARTIAL", 1);
    assert.equal(outcome.monitoringComplete, false);

    const [panelAfter, oldOne, oldTwo, newThree] = await Promise.all([
      panelRef.get(),
      panelSubs.doc("batch_u1").get(),
      panelSubs.doc("batch_u2").get(),
      panelSubs.doc("batch_u3").get(),
    ]);
    assert.equal(oldOne.get("customerName"), "Updated One");
    assert.equal(oldOne.get("monthlyFeeBdt"), 900);
    assert.equal(oldTwo.get("customerName"), "Updated Two");
    assert.equal(oldTwo.get("monthlyFeeBdt"), 700);
    assert.equal(newThree.get("customerName"), "New Three");
    assert.equal(newThree.get("monthlyFeeBdt"), 500);

    // Partial profile merges do not advance the authoritative active batch.
    assert.equal(panelAfter.get("lastSyncBatchId"), initialBatchId);
    assert.equal(panelAfter.get("subscriberCount"), 3);
    assert.equal(panelAfter.get("lastSuccessfulSubscriberSnapshotAtMs"), t2);
    assert.equal(panelAfter.get("lastSyncStatus"), "PARTIAL");
    assert.equal(panelAfter.get("isStale"), true);

    // Existing docs retain their prior batch membership; newly observed profile is not in that batch.
    assert.equal(oldOne.get("syncBatchId"), initialBatchId);
    assert.equal(oldTwo.get("syncBatchId"), initialBatchId);
    assert.equal(newThree.get("syncBatchId"), undefined);
    assert.equal(newThree.get("subscriberSnapshotBatchId"), `subs_${t2}`);

    const activeBatch = await panelSubs.where("syncBatchId", "==", initialBatchId).get();
    assert.equal(activeBatch.docs.length, 2);
    assert.equal(activeBatch.docs.some((d) => d.id === "batch_u3"), false);
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("recordsTotal=0 does not mask iTotalRecords=52 and LastLinkUpOrDownTime string fallback parses", () => {
  const parsed = extractSubscribersFromJsonWithDiagnostics(
    JSON.stringify({
      recordsTotal: 0,
      iTotalRecords: 52,
      aaData: [{ userName: "u_zero_total", fullName: "Zero Total User", status: "Active" }],
    })
  );
  assert.equal(parsed.diagnostics.expectedTotalEntries, 52);
  assert.equal(parsed.subscribers.length, 1);

  const mon = extractMonitoringFromJson(
    JSON.stringify({
      data: [{
        UserName: "u_link_fallback",
        ConnectivityStatus: true,
        LastLinkUpOrDownTime: "/Date(1798112003000)/",
      }],
    }),
    1_700_000_000_000
  );
  assert.equal(mon.u_link_fallback.lastLinkUpOrDownTimeMs, 1798112003000);
});

test("IspPanelClient strips cookies/CSRF on cross-origin redirect and rejects CSRF-only login cookies", async () => {
  const originalFetch = global.fetch;
  const { IspPanelClient } = require("../dist/panel/ispPanelClient");
  const seenRequests = [];

  global.fetch = async (url, init = {}) => {
    const u = String(url);
    const hdrs = new Headers(init.headers || {});
    seenRequests.push({
      url: u,
      cookie: hdrs.get("cookie") || "",
      csrf: hdrs.get("requestverificationtoken") || "",
      origin: hdrs.get("origin") || "",
      referer: hdrs.get("referer") || "",
    });
    const method = (init.method || "GET").toUpperCase();
    if (u === "https://panel.example.test/Account/Login" && method === "GET") {
      return new Response(
        `<form action="/Account/Login" method="post"><input name="__RequestVerificationToken" value="tok_1"/><input name="Username"/><input type="password" name="Password"/></form>`,
        {
          status: 200,
          headers: {
            "content-type": "text/html",
            "set-cookie": "__RequestVerificationToken=tok_1; Path=/; HttpOnly",
          },
        }
      );
    }
    if (u === "https://panel.example.test/Account/Login" && method === "POST") {
      return new Response("", {
        status: 302,
        headers: { location: "https://other-public.example/landing" },
      });
    }
    if (u === "https://other-public.example/landing") {
      return new Response("<html>Dashboard</html>", {
        status: 200,
        headers: {
          "content-type": "text/html",
          "set-cookie": "cross_origin_cookie=1; Path=/; HttpOnly",
        },
      });
    }
    return new Response("<html>Dashboard</html>", { status: 200, headers: { "content-type": "text/html" } });
  };

  try {
    const client = new IspPanelClient();
    let caughtErr = null;
    try {
      await client.verifyAndProbe({
        panelUrl: "https://panel.example.test",
        username: "synthetic_user",
        password: "synthetic_password",
      });
    } catch (err) {
      caughtErr = err;
    }
    assert.ok(caughtErr, "expected verifyAndProbe to reject CSRF-only login session");
    assert.equal(caughtErr.code, "SESSION_COOKIE_FAILED");

    const crossOriginReq = seenRequests.find((r) => r.url === "https://other-public.example/landing");
    assert.ok(crossOriginReq, "expected redirect hop to cross-origin URL");
    assert.equal(crossOriginReq.cookie, "");
    assert.equal(crossOriginReq.csrf, "");
    assert.equal(crossOriginReq.origin, "");
    assert.equal(crossOriginReq.referer, "");
    assert.equal(
      Array.isArray(caughtErr.diagnostics?.cookieNamesReceived) &&
        caughtErr.diagnostics.cookieNamesReceived.includes("cross_origin_cookie"),
      false
    );
  } finally {
    global.fetch = originalFetch;
  }
});


test("IspPanelClient fetchFullSnapshot reuses one panel login and logs in again once after session expiry", async () => {
  const originalFetch = globalThis.fetch;
  const makeResponse = ({ status = 200, body = "", headers = {} }) => {
    const map = new Map(Object.entries(headers).map(([k, v]) => [k.toLowerCase(), v]));
    const setCookies = headers["Set-Cookie"] ? [headers["Set-Cookie"]] : [];
    return {
      status,
      headers: { get: (k) => map.get(k.toLowerCase()) ?? null, getSetCookie: () => setCookies },
      text: async () => body,
    };
  };
  let logins = 0;
  let validSession = "";
  globalThis.fetch = async (url, init = {}) => {
    const u = new URL(url);
    if (u.pathname === "/Account/Login") {
      return makeResponse({
        headers: { "Set-Cookie": "__RequestVerificationToken=csrf; Path=/" },
        body: `<form action="/Account/LoginChecker" method="post"><input type="hidden" name="__RequestVerificationToken" value="csrf"/><input type="text" name="Username"/><input type="password" name="Password"/></form>`,
      });
    }
    if (u.pathname === "/Account/LoginChecker") {
      logins += 1;
      validSession = `s${logins}`;
      return makeResponse({
        status: 302,
        headers: { Location: "/", "Set-Cookie": `.AspNet.ApplicationCookie=${validSession}; Path=/` },
      });
    }
    const cookie = (init.headers && init.headers.Cookie) || "";
    if (!cookie.includes(`.AspNet.ApplicationCookie=${validSession}`)) {
      return makeResponse({ status: 302, headers: { Location: "/Account/Login?ReturnUrl=%2F" } });
    }
    if (u.pathname === "/") return makeResponse({ body: "<html>Dashboard</html>" });
    if (u.pathname === "/MACResellerClient/Index") {
      return makeResponse({
        body: `<table><tr><th>SL</th><th>ID/IP</th><th>Customer Name</th><th>Phone</th><th>Package</th><th>Monthly Bill</th><th>Due</th><th>Status</th></tr><tr><td>1</td><td>u1</td><td>One</td><td>017</td><td>20M</td><td>500</td><td>0</td><td>Active</td></tr></table>`,
      });
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return makeResponse({
        body: `<table><tr><th>SL</th><th>PPPoE ID</th><th>Status</th></tr><tr><td>1</td><td>u1</td><td>Online</td></tr></table>`,
      });
    }
    return makeResponse({ status: 404, body: "Not Found" });
  };

  try {
    const client = new IspPanelClient();
    const creds = { panelUrl: "https://rocketinternet.ispdigital.cloud", username: "a", password: "b" };

    const first = await client.fetchFullSnapshot(creds);
    assert.equal(first.monitoringComplete, true);
    await client.fetchFullSnapshot(creds);
    assert.equal(logins, 1, "a healthy session must be reused");

    validSession = "expired-by-panel";
    const third = await client.fetchFullSnapshot(creds);
    assert.equal(logins, 2, "an expired session triggers exactly one new login");
    assert.equal(third.monitoringComplete, true);

    await client.fetchFullSnapshot({ ...creds, password: "changed" });
    assert.equal(logins, 3, "different credentials never reuse another session");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("syncHealth reports NOT_STARTED, OK, DEGRADED and STALE honestly", () => {
  const { syncHealth } = require("../dist/sync/syncHealth");
  const interval = 180_000;
  syncHealth.resetForTests();
  assert.equal(syncHealth.snapshot(1_000_000, interval).status, "NOT_STARTED");

  syncHealth.startCycle(1_000_000);
  syncHealth.finishCycle(1_001_000, 2, 2);
  assert.equal(syncHealth.snapshot(1_002_000, interval).status, "OK");

  syncHealth.finishCycle(1_200_000, 2, 1, "panel timeout");
  const degraded = syncHealth.snapshot(1_201_000, interval);
  assert.equal(degraded.status, "DEGRADED");
  assert.equal(degraded.consecutiveFailedCycles, 1);
  assert.equal(degraded.lastSuccessAtMs, 1_001_000, "a failed cycle must not move lastSuccessAtMs");

  syncHealth.finishCycle(1_400_000, 2, 2);
  assert.equal(syncHealth.snapshot(1_401_000, interval).status, "OK");
  assert.equal(syncHealth.snapshot(1_400_000 + interval * 3 + 61_000, interval).status, "STALE");
  syncHealth.resetForTests();
});

test("Phase 1: resolveSubscriberClaimToken never falls back to shared default password and CloudSyncEngine does not expose unprovisioned claims across repeated syncs", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  const prevDefault = process.env.DEFAULT_PPPOE_PORTAL_PASSWORD;
  process.env.CLOUD_CONNECT_MASTER_KEY = TEST_MASTER_KEY;
  process.env.DEFAULT_PPPOE_PORTAL_PASSWORD = "SharedEnvPasswordShouldBeIgnored";
  try {
    const existingHex = sha256Hex("existing_unclaimed:UniquePass99");
    const preserved = resolveSubscriberClaimToken(existingHex);
    assert.equal(preserved.claimToken, existingHex);
    assert.equal(preserved.hasExistingValidToken, true);

    const randA = resolveSubscriberClaimToken("");
    const randB = resolveSubscriberClaimToken("not-a-valid-hex");
    assert.equal(randA.hasExistingValidToken, false);
    assert.equal(randB.hasExistingValidToken, false);
    assert.match(randA.claimToken, /^[a-f0-9]{64}$/);
    assert.match(randB.claimToken, /^[a-f0-9]{64}$/);
    assert.notEqual(randA.claimToken, randB.claimToken);
    assert.notEqual(randA.claimToken, sha256Hex("new_sub:1133"));
    assert.notEqual(randA.claimToken, sha256Hex("new_sub:SharedEnvPasswordShouldBeIgnored"));

    const linkedHex = sha256Hex("existing_linked:LinkedPass88");
    const db = createMemoryFirestore({
      "cloud_accounts/admin_1": {
        userId: "admin_1",
        email: "sidratulmuntahahumaysha@gmail.com",
        role: "ADMIN",
        activePanelId: "pnl_p1",
        syncStatus: "CONNECTED",
      },
      "cloud_accounts/admin_1/panels/pnl_p1": {
        panelId: "pnl_p1",
        userId: "admin_1",
        panelUrl: "https://rocketinternet.ispdigital.cloud",
        panelUsername: "reseller_admin",
        status: "ACTIVE",
        subscriberCount: 2,
      },
      "server_vault/admin_1/panels/pnl_p1": {
        encryptedCredentials: encryptVaultSecret(
          JSON.stringify({
            panelUrl: "https://rocketinternet.ispdigital.cloud",
            username: "reseller_admin",
            password: "panel-secret-password",
          })
        ),
      },
      "subscribers/existing_linked": {
        subscriberKey: "existing_linked",
        subscriberId: "existing_linked",
        claimToken: linkedHex,
        linkedUserId: "uid_linked",
      },
      "subscribers/existing_unclaimed": {
        subscriberKey: "existing_unclaimed",
        subscriberId: "existing_unclaimed",
        claimToken: existingHex,
        linkedUserId: "",
      },
      [`subscriber_claims/${existingHex}`]: {
        subscriberKey: "existing_unclaimed",
        subscriberId: "existing_unclaimed",
        linkedUserId: "",
        syncedByAdminUid: "admin_1",
      },
    });

    const makeSnap = (ts) => ({
      normalizedBaseUrl: "https://rocketinternet.ispdigital.cloud",
      fetchedAtMs: ts,
      subscribers: [
        {
          subscriberKey: "existing_linked",
          subscriberId: "existing_linked",
          customerName: "Linked User",
          phoneNumber: "",
          packageName: "30 Mbps",
          monthlyFeeBdt: 800,
          dueAmountBdt: 0,
          billingCycle: "Monthly • Due 10th",
          connectionStatus: "ACTIVE",
          rawPanelStatus: "Active",
          zoneArea: "",
          subZoneBox: "",
          connectionType: "PPPoE",
          ipAddress: "",
          macAddress: "",
        },
        {
          subscriberKey: "existing_unclaimed",
          subscriberId: "existing_unclaimed",
          customerName: "Unclaimed Existing",
          phoneNumber: "",
          packageName: "20 Mbps",
          monthlyFeeBdt: 600,
          dueAmountBdt: 0,
          billingCycle: "Monthly • Due 10th",
          connectionStatus: "ACTIVE",
          rawPanelStatus: "Active",
          zoneArea: "",
          subZoneBox: "",
          connectionType: "PPPoE",
          ipAddress: "",
          macAddress: "",
        },
        {
          subscriberKey: "brand_new_sub",
          subscriberId: "brand_new_sub",
          customerName: "Brand New",
          phoneNumber: "",
          packageName: "20 Mbps",
          monthlyFeeBdt: 600,
          dueAmountBdt: 600,
          billingCycle: "Monthly • Due 10th",
          connectionStatus: "DUE",
          rawPanelStatus: "Active",
          zoneArea: "",
          subZoneBox: "",
          connectionType: "PPPoE",
          ipAddress: "",
          macAddress: "",
        },
      ],
      monitoringByKey: {},
      clientListComplete: true,
      monitoringComplete: true,
    });

    let callNum = 0;
    const engine = new CloudSyncEngine(db, null, {
      async verifyAndProbe(creds) {
        return { authenticated: true, normalizedBaseUrl: creds.panelUrl, clientCount: 3, onlineCount: 0, message: "ok" };
      },
      async fetchFullSnapshot() {
        callNum += 1;
        return makeSnap(1_700_000_200_000 + callNum * 1000);
      },
    });

    const first = await engine.syncPanelOnce("admin_1", "pnl_p1", "MANUAL");
    assert.deepEqual(first.claimProvisioning, { preservedExisting: 2, pendingAdminProvision: 1 });

    const newSubAfterFirst = await db.collection("subscribers").doc("brand_new_sub").get();
    const newToken = newSubAfterFirst.get("claimToken");
    assert.match(newToken, /^[a-f0-9]{64}$/);
    assert.notEqual(newToken, sha256Hex("brand_new_sub:1133"));
    assert.notEqual(newToken, sha256Hex("brand_new_sub:SharedEnvPasswordShouldBeIgnored"));
    assert.equal((await db.collection("subscriber_claims").doc(newToken).get()).exists, false);

    // Existing valid claims remain untouched and preserved
    assert.equal((await db.collection("subscribers").doc("existing_linked").get()).get("claimToken"), linkedHex);
    assert.equal((await db.collection("subscriber_claims").doc(linkedHex).get()).exists, true);
    assert.equal((await db.collection("subscribers").doc("existing_unclaimed").get()).get("claimToken"), existingHex);
    assert.equal((await db.collection("subscriber_claims").doc(existingHex).get()).exists, true);

    // Second sync must preserve the random token AND still refuse to create a claim index entry for it
    await engine.syncPanelOnce("admin_1", "pnl_p1", "MANUAL");
    const newSubAfterSecond = await db.collection("subscribers").doc("brand_new_sub").get();
    assert.equal(newSubAfterSecond.get("claimToken"), newToken);
    assert.equal((await db.collection("subscriber_claims").doc(newToken).get()).exists, false);
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
    if (prevDefault === undefined) delete process.env.DEFAULT_PPPOE_PORTAL_PASSWORD;
    else process.env.DEFAULT_PPPOE_PORTAL_PASSWORD = prevDefault;
  }
});

test("extractMonitoringFilterParams extracts IDs from select, input, JS, and query strings without inventing defaults", () => {
  const html = `
    <input value="42" name="macResellerId" type="hidden" />
    <select id="server" name="server">
      <option value="3">Default</option>
      <option value="9" selected="selected">Branch B</option>
    </select>
    <script>const cfg = { service: "77" };</script>
  `;
  assert.deepEqual(extractMonitoringFilterParams(html), {
    macResellerId: "42",
    server: "9",
    service: "77",
  });

  const queryHtml = `<a href="/MACResellerMonitoring/MacResellerMonitorAjax/?macResellerId=15&server=4">Mon</a>`;
  assert.deepEqual(extractMonitoringFilterParams(queryHtml), {
    macResellerId: "15",
    server: "4",
  });

  assert.deepEqual(extractMonitoringFilterParams("<html><body>Empty</body></html>"), {});
});

test("/health reports degraded when CLOUD_CONNECT_MASTER_KEY is missing even if syncHealth is OK", async () => {
  const { createCloudConnectApp } = require("../dist/api/server");
  const { syncHealth } = require("../dist/sync/syncHealth");
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  delete process.env.CLOUD_CONNECT_MASTER_KEY;
  syncHealth.resetForTests();
  const now = Date.now();
  syncHealth.startCycle(now - 500);
  syncHealth.finishCycle(now, 1, 1);

  const app = createCloudConnectApp({
    db: { collection: () => ({ doc: () => ({ get: async () => ({ exists: false }) }) }) },
    auth: { verifyIdToken: async () => ({ uid: "x" }), revokeRefreshTokens: async () => {} },
    messaging: null,
    panelClient: {},
  });
  const server = app.listen(0);
  try {
    const port = server.address().port;
    const res = await fetch(`http://127.0.0.1:${port}/health`);
    assert.equal(res.status, 200);
    const body = await res.json();
    assert.equal(body.vaultConfigured, false);
    assert.equal(body.sync.status, "OK");
    assert.equal(body.status, "degraded");
  } finally {
    server.close();
    syncHealth.resetForTests();
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("P0: monitoring-only update during partial client list sync preserves authoritative subscriber isMonitoringOnly=false and syncBatchId", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = crypto.randomBytes(32).toString("base64");
  const db = createMemoryFirestore();
  try {
    const encryptedCredentials = encryptVaultSecret(
      JSON.stringify({ panelUrl: "https://rocketinternet.ispdigital.cloud", username: "admin", password: "pw" })
    );
    await db.collection("server_vault").doc("admin_1").collection("panels").doc("pnl_p0").set({
      encryptedCredentials,
    });
    await db.collection("cloud_accounts").doc("admin_1").set({
      role: "ADMIN",
      activePanelId: "pnl_p0",
      syncStatus: "CONNECTED",
      connectionStatus: "CONNECTED",
    });
    await db.collection("cloud_accounts").doc("admin_1").collection("panels").doc("pnl_p0").set({
      panelId: "pnl_p0",
      status: "ACTIVE",
      subscriberCount: 1,
      lastSyncBatchId: "sync_100",
      lastSuccessfulSnapshotAtMs: 1_700_000_100_000,
    });
    const validSub = {
      subscriberKey: "alice_01",
      subscriberId: "alice_01",
      customerName: "Alice",
      isMonitoringOnly: false,
      syncBatchId: "sync_100",
      monitoringUpdatedAtMs: 1_700_000_100_000,
      monitoringStatus: "Offline",
      activeOnline: false,
    };
    await db
      .collection("cloud_accounts")
      .doc("admin_1")
      .collection("panels")
      .doc("pnl_p0")
      .collection("subscribers")
      .doc("alice_01")
      .set(validSub);
    await db.collection("subscribers").doc("alice_01").set({ ...validSub, panelId: "pnl_p0", syncedByAdminUid: "admin_1" });

    const engine = new CloudSyncEngine(db, null, {
      async verifyAndProbe(creds) {
        return { authenticated: true, normalizedBaseUrl: creds.panelUrl, clientCount: 1, onlineCount: 1, message: "ok" };
      },
      async fetchFullSnapshot() {
        return {
          normalizedBaseUrl: "https://rocketinternet.ispdigital.cloud",
          fetchedAtMs: 1_700_000_200_000,
          subscribers: [],
          monitoringByKey: {
            alice_01: {
              subscriberKey: "alice_01",
              subscriberId: "alice_01",
              monitoringStatus: "Online",
              liveIp: "10.0.0.5",
              uptime: "1h",
              callerIdMac: "",
              rxRate: "5 Mbps",
              txRate: "2 Mbps",
              rxTotal: "",
              txTotal: "",
              nasInterface: "",
              pingDetails: "",
              observedAtMs: 1_700_000_200_000,
            },
          },
          clientListComplete: false,
          monitoringComplete: true,
        };
      },
    });

    const outcome = await engine.syncPanelWithRetry("admin_1", "pnl_p0", "MANUAL", 1);
    assert.equal(outcome.monitoringComplete, false);
    const panelDoc = await db
      .collection("cloud_accounts")
      .doc("admin_1")
      .collection("panels")
      .doc("pnl_p0")
      .collection("subscribers")
      .doc("alice_01")
      .get();
    const globalDoc = await db.collection("subscribers").doc("alice_01").get();
    assert.equal(panelDoc.get("isMonitoringOnly"), false);
    assert.equal(globalDoc.get("isMonitoringOnly"), false);
    assert.equal(panelDoc.get("syncBatchId"), "sync_100");
    assert.equal(globalDoc.get("syncBatchId"), "sync_100");
    assert.equal(globalDoc.get("monitoringStatus"), "Online");
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("P0: connectOrReplacePanel reports initialSyncStatus=PARTIAL when initial sync monitoring is incomplete", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = crypto.randomBytes(32).toString("base64");
  const db = createMemoryFirestore();
  try {
    const engine = new CloudSyncEngine(db, null, {
      async verifyAndProbe(creds) {
        return { authenticated: true, normalizedBaseUrl: creds.panelUrl, clientCount: 1, onlineCount: 0, message: "ok" };
      },
      async fetchFullSnapshot() {
        return {
          normalizedBaseUrl: "https://rocketinternet.ispdigital.cloud",
          fetchedAtMs: 1_700_000_300_000,
          subscribers: [
            {
              subscriberKey: "bob_01",
              subscriberId: "bob_01",
              customerName: "Bob",
              phoneNumber: "",
              packageName: "20 Mbps",
              monthlyFeeBdt: 700,
              dueAmountBdt: 0,
              billingCycle: "Monthly",
              connectionStatus: "ACTIVE",
              rawPanelStatus: "Active",
              zoneArea: "",
              subZoneBox: "",
              connectionType: "PPPoE",
              ipAddress: "",
              macAddress: "",
            },
          ],
          monitoringByKey: {},
          clientListComplete: true,
          monitoringComplete: false,
          monitoringError: "Monitoring endpoint returned HTTP 500.",
        };
      },
    });
    const res = await engine.connectOrReplacePanel({
      userId: "admin_1",
      email: "admin@rocket.net",
      displayName: "Admin",
      panelName: "Rocket",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "admin",
      password: "secret",
    });
    assert.equal(res.initialSyncStatus, "PARTIAL");
    assert.match(res.initialSyncError, /Monitoring endpoint returned HTTP 500/i);
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("P1: POST /v1/cloud/devices/revoke records a PII-free DEVICE_REVOKE audit entry in sync_logs", async () => {
  const { createCloudConnectApp } = require("../dist/api/server");
  const db = createMemoryFirestore();
  const app = createCloudConnectApp({
    db,
    auth: {
      verifyIdToken: async () => ({
        uid: "admin_1",
        email: "sidratulmuntahahumaysha@gmail.com",
        email_verified: true,
        name: "Admin",
      }),
      revokeRefreshTokens: async () => {},
    },
    messaging: null,
    panelClient: {},
  });
  const server = app.listen(0);
  try {
    const port = server.address().port;
    const res = await fetch(`http://127.0.0.1:${port}/v1/cloud/devices/revoke`, {
      method: "POST",
      headers: {
        Authorization: "Bearer test-token",
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ deviceId: "dev_abc123", revokeAllTokens: true }),
    });
    assert.equal(res.status, 200);
    const logsSnap = await db.collection("cloud_accounts").doc("admin_1").collection("sync_logs").get();
    const auditDoc = logsSnap.docs.find((d) => d.get("eventType") === "DEVICE_REVOKE");
    assert.ok(auditDoc, "Expected DEVICE_REVOKE audit document in sync_logs");
    assert.equal(auditDoc.get("source"), "API_ADMIN");
    assert.match(auditDoc.get("message"), /dev_abc123/);
  } finally {
    server.close();
  }
});

test("P0: failed sync after valid 52-subscriber snapshot preserves counts, batchId, and authoritative docs while marking STALE", async () => {
  const prevKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = crypto.randomBytes(32).toString("base64");
  const db = createMemoryFirestore();
  try {
    const encryptedCredentials = encryptVaultSecret(
      JSON.stringify({ panelUrl: "https://rocketinternet.ispdigital.cloud", username: "admin", password: "pw" })
    );
    await db.collection("server_vault").doc("admin_1").collection("panels").doc("pnl_fail").set({
      encryptedCredentials,
    });
    await db.collection("cloud_accounts").doc("admin_1").set({
      role: "ADMIN",
      activePanelId: "pnl_fail",
      syncStatus: "CONNECTED",
      connectionStatus: "CONNECTED",
      lastSyncStatus: "SYNCED",
      lastSyncAtMs: 1_700_000_100_000,
    });
    await db.collection("cloud_accounts").doc("admin_1").collection("panels").doc("pnl_fail").set({
      panelId: "pnl_fail",
      status: "ACTIVE",
      subscriberCount: 52,
      onlineCount: 40,
      offlineCount: 12,
      lastSyncBatchId: "sync_100",
      lastSuccessfulSnapshotAtMs: 1_700_000_100_000,
      isStale: false,
      monitoringFreshness: "FRESH",
    });
    await db
      .collection("cloud_accounts")
      .doc("admin_1")
      .collection("panels")
      .doc("pnl_fail")
      .collection("subscribers")
      .doc("sub_01")
      .set({ subscriberKey: "sub_01", subscriberId: "sub_01", customerName: "Keep Me", syncBatchId: "sync_100", isMonitoringOnly: false });

    const engine = new CloudSyncEngine(db, null, {
      async verifyAndProbe(creds) {
        return { authenticated: true, normalizedBaseUrl: creds.panelUrl, clientCount: 52, onlineCount: 40, message: "ok" };
      },
      async fetchFullSnapshot() {
        throw new Error("Simulated panel timeout");
      },
    });

    await assert.rejects(() => engine.syncPanelWithRetry("admin_1", "pnl_fail", "MANUAL", 1), /Simulated panel timeout/);
    const panelAfter = await db.collection("cloud_accounts").doc("admin_1").collection("panels").doc("pnl_fail").get();
    const accAfter = await db.collection("cloud_accounts").doc("admin_1").get();
    const subAfter = await db
      .collection("cloud_accounts")
      .doc("admin_1")
      .collection("panels")
      .doc("pnl_fail")
      .collection("subscribers")
      .doc("sub_01")
      .get();
    assert.equal(panelAfter.get("subscriberCount"), 52);
    assert.equal(panelAfter.get("lastSyncBatchId"), "sync_100");
    assert.equal(panelAfter.get("lastSuccessfulSnapshotAtMs"), 1_700_000_100_000);
    assert.equal(panelAfter.get("isStale"), true);
    assert.equal(panelAfter.get("monitoringFreshness"), "STALE");
    assert.equal(accAfter.get("lastSyncStatus"), "FAILED");
    assert.equal(subAfter.get("customerName"), "Keep Me");
    assert.equal(subAfter.get("isMonitoringOnly"), false);
  } finally {
    if (prevKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevKey;
  }
});

test("P1: all 5 sensitive admin actions write PII-free audit logs and survive audit-write failures safely", async () => {
  const { createCloudConnectApp } = require("../dist/api/server");
  const db = createMemoryFirestore({
    "cloud_accounts/admin_1": {
      userId: "admin_1",
      email: "sidratulmuntahahumaysha@gmail.com",
      role: "ADMIN",
      activePanelId: "pnl_a",
      syncStatus: "CONNECTED",
      connectionStatus: "CONNECTED",
    },
    "cloud_accounts/admin_1/panels/pnl_a": {
      panelId: "pnl_a",
      userId: "admin_1",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      panelUsername: "panel_user_secret",
      status: "ACTIVE",
      credentialStatus: "VAULT_ENCRYPTED",
      subscriberCount: 1,
    },
    "cloud_accounts/admin_1/panels/pnl_b": {
      panelId: "pnl_b",
      userId: "admin_1",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      panelUsername: "panel_user_b",
      status: "ARCHIVED",
      credentialStatus: "VAULT_ENCRYPTED",
      subscriberCount: 0,
    },
    "server_vault/admin_1/panels/pnl_a": { encryptedCredentials: "enc_a" },
    "server_vault/admin_1/panels/pnl_b": { encryptedCredentials: "enc_b" },
    "cloud_accounts/admin_1/panels/pnl_b/subscribers/cust_01": {
      subscriberKey: "cust_01",
      subscriberId: "cust_01",
      customerName: "Sensitive Customer Name",
      phoneNumber: "01799998888",
      claimToken: "a".repeat(64),
    },
  });

  const makeApp = (targetDb, authOverrides = {}) =>
    createCloudConnectApp({
      db: targetDb,
      auth: {
        verifyIdToken: async () => ({
          uid: "admin_1",
          email: "sidratulmuntahahumaysha@gmail.com",
          email_verified: true,
          name: "Admin",
        }),
        revokeRefreshTokens: async () => {},
        ...authOverrides,
      },
      messaging: null,
      panelClient: {},
    });

  const server = makeApp(db).listen(0);
  const headers = { Authorization: "Bearer secret-bearer-token-value", "Content-Type": "application/json" };
  try {
    const port = server.address().port;
    const base = `http://127.0.0.1:${port}`;

    const switchRes = await fetch(`${base}/v1/cloud/panels/switch`, {
      method: "POST", headers, body: JSON.stringify({ panelId: "pnl_b" }),
    });
    assert.equal(switchRes.status, 200);

    const backupRes = await fetch(`${base}/v1/cloud/backup/create`, {
      method: "POST", headers, body: JSON.stringify({ panelId: "pnl_b" }),
    });
    assert.equal(backupRes.status, 200);
    const { backupId } = await backupRes.json();
    assert.ok(backupId);

    const restoreRes = await fetch(`${base}/v1/cloud/backup/restore`, {
      method: "POST", headers, body: JSON.stringify({ panelId: "pnl_b", backupId }),
    });
    assert.equal(restoreRes.status, 200);

    const disconnectRes = await fetch(`${base}/v1/cloud/panels/disconnect`, {
      method: "POST", headers, body: JSON.stringify({ panelId: "pnl_b" }),
    });
    assert.equal(disconnectRes.status, 200);

    const revokeRes = await fetch(`${base}/v1/cloud/devices/revoke`, {
      method: "POST", headers, body: JSON.stringify({ deviceId: "dev_999", revokeAllTokens: false }),
    });
    assert.equal(revokeRes.status, 200);

    const logsSnap = await db.collection("cloud_accounts").doc("admin_1").collection("sync_logs").get();
    const events = new Set(logsSnap.docs.map((d) => d.get("eventType")));
    for (const expected of ["PANEL_SWITCH", "BACKUP_CREATE", "BACKUP_RESTORE", "PANEL_DISCONNECT", "DEVICE_REVOKE"]) {
      assert.ok(events.has(expected), `Missing audit event ${expected}`);
    }
    for (const doc of logsSnap.docs) {
      const serialized = JSON.stringify(doc.data());
      assert.equal(serialized.includes("secret-bearer-token-value"), false);
      assert.equal(serialized.includes("Sensitive Customer Name"), false);
      assert.equal(serialized.includes("01799998888"), false);
      assert.equal(serialized.includes("panel_user_secret"), false);
      assert.equal(serialized.includes("enc_b"), false);
      assert.equal(serialized.includes("a".repeat(64)), false);
    }
  } finally {
    server.close();
  }

  // Resilience: if audit write throws, device revoke MUST still commit revocation and token revoke.
  let tokensRevoked = false;
  const origCollection = db.collection.bind(db);
  const failingAuditDb = {
    collection: (name) => {
      const col = origCollection(name);
      if (name !== "cloud_accounts") return col;
      return {
        ...col,
        doc: (uid) => {
          const accDoc = col.doc(uid);
          return {
            ...accDoc,
            collection: (sub) => {
              const subCol = accDoc.collection(sub);
              if (sub !== "sync_logs") return subCol;
              return {
                ...subCol,
                doc: () => ({
                  set: async () => {
                    throw new Error("Simulated audit sink outage");
                  },
                }),
              };
            },
          };
        },
      };
    },
  };
  const resilientServer = makeApp(failingAuditDb, {
    revokeRefreshTokens: async () => { tokensRevoked = true; },
  }).listen(0);
  try {
    const port = resilientServer.address().port;
    const res = await fetch(`http://127.0.0.1:${port}/v1/cloud/devices/revoke`, {
      method: "POST", headers, body: JSON.stringify({ deviceId: "dev_outage", revokeAllTokens: true }),
    });
    assert.equal(res.status, 200);
    assert.equal(tokensRevoked, true);
    const devDoc = await db.collection("cloud_accounts").doc("admin_1").collection("devices").doc("dev_outage").get();
    assert.equal(devDoc.get("authorized"), false);
    assert.equal(devDoc.get("revoked"), true);
  } finally {
    resilientServer.close();
  }
});

test("P0: secondary monitoring AJAX HTTP 500 does not poison monitoringComplete after primary MacResellerMonitorAjax succeeds", async () => {
  const realFetch = globalThis.fetch;
  const requestedPaths = [];
  globalThis.fetch = async (urlInput, init) => {
    const u = new URL(typeof urlInput === "string" ? urlInput : urlInput.toString());
    const method = String((init && init.method) || "GET").toUpperCase();
    requestedPaths.push(u.pathname);
    if (u.pathname === "/Account/Login" && method === "GET") {
      return new Response(
        `<form action="/Account/Login" method="post"><input type="hidden" name="__RequestVerificationToken" value="tok1"/><input type="text" name="UserName"/><input type="password" name="Password"/></form>`,
        {
          status: 200,
          headers: {
            "content-type": "text/html",
            "set-cookie": "__RequestVerificationToken=tok1; Path=/",
          },
        }
      );
    }
    if (u.pathname === "/Account/Login" && method === "POST") {
      return new Response("", {
        status: 302,
        headers: {
          location: "/Home/Index",
          "set-cookie": ".AspNet.ApplicationCookie=sess_ok; Path=/",
        },
      });
    }
    if (u.pathname === "/Home/Index") {
      return new Response("<html><body>Dashboard</body></html>", { status: 200, headers: { "content-type": "text/html" } });
    }
    if (u.pathname === "/MACResellerClient/Index") {
      return new Response(
        `<table><thead><tr><th>User Name</th><th>Full Name</th><th>Status</th></tr></thead><tbody><tr><td>pppoe_01</td><td>User One</td><td>Active</td></tr><tr><td>pppoe_02</td><td>User Two</td><td>Active</td></tr></tbody></table>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return new Response(
        `<html><body>
          <input type="hidden" name="macResellerId" value="41" />
          <script>
            $('#SecondaryStats').DataTable({ ajax: { url: "/MACResellerMonitoring/AjaxSummaryStats" } });
            $('#MainMonitor').DataTable({ ajax: { url: "/MACResellerMonitoring/MacResellerMonitorAjax" } });
          </script>
          <table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table>
        </body></html>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      assert.equal(u.searchParams.get("macResellerId"), "41");
      return new Response(
        JSON.stringify({
          draw: 1,
          recordsTotal: 2,
          recordsFiltered: 2,
          data: [
            { UserName: "pppoe_01", Status: "Online" },
            { UserName: "pppoe_02", Status: "Offline" },
          ],
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/AjaxSummaryStats")) {
      return new Response("Internal Server Error", { status: 500, headers: { "content-type": "text/plain" } });
    }
    return new Response("Not Found", { status: 404 });
  };
  try {
    const client = new IspPanelClient();
    const snap = await client.fetchFullSnapshot({
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "reseller_iso",
      password: "secret_password_123",
    });
    assert.equal(snap.monitoringComplete, true, "Primary online monitoring succeeded; secondary report tab must not poison status");
    assert.equal(Object.keys(snap.monitoringByKey).length, 2);
    assert.equal(
      requestedPaths.some((p) => p.includes("AjaxSummaryStats")),
      false,
      "Secondary endpoint should be skipped after primary MacResellerMonitorAjax succeeds"
    );
  } finally {
    globalThis.fetch = realFetch;
  }
});

test("P0: primary MacResellerMonitorAjax HTTP 500 keeps monitoringComplete=false with safe diagnostic trace", async () => {
  const realFetch = globalThis.fetch;
  globalThis.fetch = async (urlInput, init) => {
    const u = new URL(typeof urlInput === "string" ? urlInput : urlInput.toString());
    const method = String((init && init.method) || "GET").toUpperCase();
    if (u.pathname === "/Account/Login" && method === "GET") {
      return new Response(
        `<form action="/Account/Login" method="post"><input type="hidden" name="__RequestVerificationToken" value="tok1"/><input type="text" name="UserName"/><input type="password" name="Password"/></form>`,
        { status: 200, headers: { "content-type": "text/html", "set-cookie": "__RequestVerificationToken=tok1; Path=/" } }
      );
    }
    if (u.pathname === "/Account/Login" && method === "POST") {
      return new Response("", {
        status: 302,
        headers: { location: "/Home/Index", "set-cookie": ".AspNet.ApplicationCookie=sess_ok; Path=/" },
      });
    }
    if (u.pathname === "/Home/Index") {
      return new Response("<html><body>Dashboard</body></html>", { status: 200, headers: { "content-type": "text/html" } });
    }
    if (u.pathname === "/MACResellerClient/Index") {
      return new Response(
        `<table><thead><tr><th>User Name</th><th>Full Name</th><th>Status</th></tr></thead><tbody><tr><td>pppoe_01</td><td>User One</td><td>Active</td></tr></tbody></table>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return new Response(
        `<html><body>
          <input type="hidden" name="macResellerId" value="41" />
          <script>$('#MainMonitor').DataTable({ ajax: { url: "/MACResellerMonitoring/MacResellerMonitorAjax" } });</script>
          <table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table>
        </body></html>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      assert.equal(u.searchParams.get("macResellerId"), "41");
      return new Response("Upstream Monitor 500", { status: 500, headers: { "content-type": "text/plain" } });
    }
    return new Response("Not Found", { status: 404 });
  };
  try {
    const client = new IspPanelClient();
    const snap = await client.fetchFullSnapshot({
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "reseller_fail",
      password: "secret_password_123",
    });
    assert.equal(snap.monitoringComplete, false);
    assert.ok(String(snap.monitoringError || "").includes("HTTP 500"));
    assert.ok(String(snap.monitoringError || "").includes("MacResellerMonitorAjax"));
    assert.equal(String(snap.monitoringError || "").includes("secret_password_123"), false);
  } finally {
    globalThis.fetch = realFetch;
  }
});

test("Scheduler Safety: runScheduledSyncAll respects active distributed lease and releases lease on completion", async () => {
  const nowMs = 1_700_000_000_000;
  const dbWithActiveLease = createMemoryFirestore({
    "system_locks/cloud_sync_scheduler": {
      ownerId: "firebase_scheduled_cloud_sync",
      acquiredAtMs: nowMs - 10_000,
      expiresAtMs: nowMs + 120_000,
    },
  });
  const blockedEngine = new CloudSyncEngine(dbWithActiveLease, null, new IspPanelClient());
  const skipped = await blockedEngine.runScheduledSyncAll({ ownerId: "render_background_scheduler", nowMs });
  assert.equal(skipped, 0, "Must skip when another scheduler instance holds an unexpired lease");
  const unchangedLock = await dbWithActiveLease.collection("system_locks").doc("cloud_sync_scheduler").get();
  assert.equal(unchangedLock.get("ownerId"), "firebase_scheduled_cloud_sync");

  const dbExpired = createMemoryFirestore({
    "system_locks/cloud_sync_scheduler": {
      ownerId: "stale_owner",
      acquiredAtMs: nowMs - 500_000,
      expiresAtMs: nowMs - 1_000,
    },
  });
  const activeEngine = new CloudSyncEngine(dbExpired, null, new IspPanelClient());
  const ran = await activeEngine.runScheduledSyncAll({ ownerId: "render_background_scheduler", nowMs });
  assert.equal(ran, 0);
  const releasedLock = await dbExpired.collection("system_locks").doc("cloud_sync_scheduler").get();
  assert.equal(releasedLock.get("ownerId"), "render_background_scheduler");
  assert.equal(releasedLock.get("expiresAtMs"), 0, "Lease must be released after cycle completes");
});

test("Scheduler Safety: transactional distributed lease prevents concurrent runs, recovers after errors, and never clobbers a newer owner", async () => {
  const { sanitizeMonitoringHealthNote } = require("../dist/sync/syncEngine");
  assert.equal(typeof sanitizeMonitoringHealthNote, "function");

  const nowMs = 1_700_000_000_000;
  const baseDb = createMemoryFirestore({
    "cloud_accounts/admin_tx": {
      userId: "admin_tx",
      role: "ADMIN",
      activePanelId: "pnl_tx",
    },
  });

  // Serialized mutex to emulate Firestore optimistic/serializable transactions.
  let txChain = Promise.resolve();
  let txCount = 0;
  baseDb.runTransaction = (fn) => {
    const next = txChain.then(async () => {
      txCount += 1;
      const tx = {
        get: (ref) => ref.get(),
        set: (ref, data, opts) => {
          baseDb.store.set(ref.path, opts && opts.merge ? { ...(baseDb.store.get(ref.path) || {}), ...data } : { ...data });
        },
      };
      return await fn(tx);
    });
    txChain = next.catch(() => {});
    return next;
  };

  let syncCalls = 0;
  let shouldThrow = false;
  let releaseGate;
  const gatePromise = new Promise((r) => { releaseGate = r; });

  const makeEngine = () => {
    const engine = new CloudSyncEngine(baseDb, null, new IspPanelClient());
    engine.syncPanelWithRetry = async () => {
      syncCalls += 1;
      await gatePromise;
      if (shouldThrow) throw new Error("Simulated transient crash");
      return { syncedCount: 52, monitoringComplete: true, completenessReason: "COMPLETE" };
    };
    return engine;
  };

  // 1. Concurrent acquisition: only ONE scheduler wins the lease.
  const e1 = makeEngine();
  const e2 = makeEngine();
  const p1 = e1.runScheduledSyncAll({ ownerId: "render_scheduler", nowMs });
  const p2 = e2.runScheduledSyncAll({ ownerId: "firebase_scheduler", nowMs });
  await new Promise((r) => setTimeout(r, 15));
  releaseGate();
  const [r1, r2] = await Promise.all([p1, p2]);
  assert.equal(r1 + r2, 1, "Exactly one concurrent scheduler should execute");
  assert.equal(syncCalls, 1, "Underlying ISP panel sync must run exactly once");
  assert.equal(txCount >= 3, true, "Both acquire and release should use runTransaction");

  // 2. Lease release on unexpected cycle error & immediate recovery.
  shouldThrow = true;
  const eThrow = new CloudSyncEngine(baseDb, null, new IspPanelClient());
  eThrow.syncPanelWithRetry = async () => {
    throw new Error("Simulated mid-cycle failure");
  };
  await eThrow.runScheduledSyncAll({ ownerId: "render_scheduler", nowMs: nowMs + 5000 });
  const lockAfterError = await baseDb.collection("system_locks").doc("cloud_sync_scheduler").get();
  assert.equal(lockAfterError.get("expiresAtMs"), 0, "Lease must be released even if sync throws");

  // 3. Stale owner must never clobber a newer owner's active lease during finally release.
  const eStale = new CloudSyncEngine(baseDb, null, new IspPanelClient());
  eStale.syncPanelWithRetry = async () => {
    // Simulate lease expiry + takeover by firebase_scheduler mid-cycle.
    baseDb.store.set("system_locks/cloud_sync_scheduler", {
      ownerId: "firebase_scheduler",
      acquiredAtMs: nowMs + 260_000,
      expiresAtMs: nowMs + 500_000,
    });
    return { syncedCount: 52, monitoringComplete: true, completenessReason: "COMPLETE" };
  };
  await eStale.runScheduledSyncAll({ ownerId: "render_scheduler", nowMs: nowMs + 10_000 });
  const preservedNewer = await baseDb.collection("system_locks").doc("cloud_sync_scheduler").get();
  assert.equal(preservedNewer.get("ownerId"), "firebase_scheduler");
  assert.equal(preservedNewer.get("expiresAtMs"), nowMs + 500_000, "Stale owner must not clear newer owner lease");
});

test("sanitizeMonitoringHealthNote exposes only structured HTTP/params/path tokens and strips secrets/PII/HTML", () => {
  const { sanitizeMonitoringHealthNote } = require("../dist/sync/syncEngine");
  const raw =
    'Monitoring AJAX /MACResellerMonitoring/MacResellerMonitorAjax/?macResellerId=27&cookie=abc123 returned HTTP 500. ' +
    'params=fallback_default/page/page Tried: /MACResellerMonitoring/MacResellerMonitorAjax/?... 500 html 120b ' +
    '"<b>Password=SuperSecret</b> user=rocket_001 phone=01700000000" PageRefs: /MACResellerMonitoring/AjaxSummary';
  const safe = sanitizeMonitoringHealthNote(raw);
  assert.equal(safe, "HTTP 500 params=fallback_default/page/page path=/MACResellerMonitoring/MacResellerMonitorAjax/");
  assert.equal(safe.includes("SuperSecret"), false);
  assert.equal(safe.includes("rocket_001"), false);
  assert.equal(safe.includes("01700000000"), false);
  assert.equal(safe.includes("abc123"), false);
  assert.equal(safe.includes("<b>"), false);
  assert.equal(safe.includes("?"), false);
});

test("P0-A: dynamic subscriber counts (>52, <52, additions, and removals) sync cleanly with zero hardcoded 52 target", async () => {
  const realFetch = globalThis.fetch;
  const makeRowsHtml = (ids) =>
    `<table><thead><tr><th>User Name</th><th>Full Name</th><th>Status</th></tr></thead><tbody>${ids
      .map((id) => `<tr><td>${id}</td><td>Subscriber ${id}</td><td>Active</td></tr>`)
      .join("")}</tbody></table>`;

  let activeIds = Array.from({ length: 65 }, (_, i) => `dyn_${String(i + 1).padStart(3, "0")}`);
  globalThis.fetch = async (urlInput, init) => {
    const u = new URL(typeof urlInput === "string" ? urlInput : urlInput.toString());
    const method = String((init && init.method) || "GET").toUpperCase();
    if (u.pathname === "/Account/Login" && method === "GET") {
      return new Response(
        `<form action="/Account/Login" method="post"><input type="hidden" name="__RequestVerificationToken" value="tok_dyn"/><input type="text" name="UserName"/><input type="password" name="Password"/></form>`,
        { status: 200, headers: { "content-type": "text/html", "set-cookie": "__RequestVerificationToken=tok_dyn; Path=/" } }
      );
    }
    if (u.pathname === "/Account/Login" && method === "POST") {
      return new Response("", {
        status: 302,
        headers: { location: "/Home/Index", "set-cookie": ".AspNet.ApplicationCookie=sess_dyn; Path=/" },
      });
    }
    if (u.pathname === "/Home/Index") {
      return new Response("<html><body>Dashboard</body></html>", { status: 200, headers: { "content-type": "text/html" } });
    }
    if (u.pathname === "/MACResellerClient/Index") {
      return new Response(makeRowsHtml(activeIds), { status: 200, headers: { "content-type": "text/html" } });
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return new Response(
        `<html><body><input type="hidden" name="macResellerId" value="88" />
        <script>$('#m').DataTable({ ajax: { url: "/MACResellerMonitoring/MacResellerMonitorAjax" } });</script>
        <table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table></body></html>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      assert.equal(u.searchParams.get("macResellerId"), "88");
      return new Response(
        JSON.stringify({
          draw: 1,
          recordsTotal: activeIds.length,
          recordsFiltered: activeIds.length,
          data: activeIds.map((id) => ({ UserName: id, Status: "Online" })),
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    return new Response("Not Found", { status: 404 });
  };

  const prevMasterKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = require("node:crypto").randomBytes(32).toString("base64");
  try {
    const db = createMemoryFirestore({
      "cloud_accounts/admin_dyn": { userId: "admin_dyn", role: "ADMIN" },
    });
    const engine = new CloudSyncEngine(db, null, new IspPanelClient());

    // 1. Connect with 65 subscribers (> 52 historical baseline)
    const connected = await engine.connectOrReplacePanel({
      userId: "admin_dyn",
      email: "admin-dyn@example.test",
      displayName: "Admin Dyn",
      panelName: "Dynamic Panel",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "dyn_reseller",
      password: "dyn_secret_password",
    });
    const panelRef = db.collection("cloud_accounts").doc("admin_dyn").collection("panels").doc(connected.panelId);
    const panel65 = await panelRef.get();
    assert.equal(panel65.get("subscriberCount"), 65, "Must accept > 52 valid subscribers dynamically");
    assert.equal(panel65.get("monitoringComplete"), true);
    assert.equal(panel65.get("lastSyncStatus"), "SYNCED");

    // 2. Addition to 66 subscribers
    activeIds = [...activeIds, "dyn_added_066"];
    const run66 = await engine.syncPanelWithRetry("admin_dyn", connected.panelId, "DYNAMIC_ADD", 1);
    assert.equal(run66.syncedCount, 66, "Must reflect newly added subscriber");
    const panel66 = await panelRef.get();
    assert.equal(panel66.get("subscriberCount"), 66);
    const batch66 = panel66.get("lastSyncBatchId");
    const addedDoc = await db.collection("subscribers").doc("dyn_added_066").get();
    assert.equal(addedDoc.exists, true);
    assert.equal(addedDoc.get("syncBatchId"), batch66);

    // 3. Shrink/removal to 38 subscribers (< 52 historical baseline)
    activeIds = activeIds.slice(0, 38);
    const run38 = await engine.syncPanelWithRetry("admin_dyn", connected.panelId, "DYNAMIC_SHRINK", 1);
    assert.equal(run38.syncedCount, 38, "Must accept < 52 valid complete snapshot dynamically");
    const panel38 = await panelRef.get();
    assert.equal(panel38.get("subscriberCount"), 38);
    assert.equal(panel38.get("lastSyncStatus"), "SYNCED");
    const batch38 = panel38.get("lastSyncBatchId");
    assert.notEqual(batch38, batch66);
    const removedDoc = await db.collection("subscribers").doc("dyn_added_066").get();
    assert.equal(removedDoc.get("syncBatchId"), batch66, "Removed subscriber must not receive newer snapshot batchId");
  } finally {
    if (prevMasterKey === undefined) {
      delete process.env.CLOUD_CONNECT_MASTER_KEY;
    } else {
      process.env.CLOUD_CONNECT_MASTER_KEY = prevMasterKey;
    }
    globalThis.fetch = realFetch;
  }
});

test("P0-B: macResellerId extracts from Client Index HTML, forwards in POST body, and never uses hardcoded defaults", async () => {
  const { validatePositiveIntParam, extractMonitoringFilterParamsFromSources } = require("../dist/panel/ispPanelClient");
  assert.equal(validatePositiveIntParam("88"), "88");
  assert.equal(validatePositiveIntParam("0"), null);
  assert.equal(validatePositiveIntParam("-5"), null);
  assert.equal(validatePositiveIntParam("abc"), null);
  assert.equal(validatePositiveIntParam(""), null);
  assert.equal(validatePositiveIntParam("2147483648"), null);

  const merged = extractMonitoringFilterParamsFromSources([
    `<html><body>No IDs here</body></html>`,
    `<html><body><div data-mac-reseller-id="88"></div><input type="hidden" name="server" value="7" /><input type="hidden" name="service" value="19" /></body></html>`,
  ]);
  assert.deepEqual(merged, { macResellerId: "88", server: "7", service: "19" });

  const realFetch = globalThis.fetch;
  let capturedPostBody = "";
  let capturedUrl = "";
  globalThis.fetch = async (urlInput, init) => {
    const u = new URL(typeof urlInput === "string" ? urlInput : urlInput.toString());
    const method = String((init && init.method) || "GET").toUpperCase();
    if (u.pathname === "/Account/Login" && method === "GET") {
      return new Response(
        `<form action="/Account/Login" method="post"><input type="hidden" name="__RequestVerificationToken" value="tok_m"/><input type="text" name="UserName"/><input type="password" name="Password"/></form>`,
        { status: 200, headers: { "content-type": "text/html", "set-cookie": "__RequestVerificationToken=tok_m; Path=/" } }
      );
    }
    if (u.pathname === "/Account/Login" && method === "POST") {
      return new Response("", {
        status: 302,
        headers: { location: "/Home/Index", "set-cookie": ".AspNet.ApplicationCookie=sess_m; Path=/" },
      });
    }
    if (u.pathname === "/Home/Index") {
      return new Response("<html><body>Dashboard</body></html>", { status: 200, headers: { "content-type": "text/html" } });
    }
    if (u.pathname === "/MACResellerClient/Index") {
      return new Response(
        `<html><body><input type="hidden" name="macResellerId" value="88" /><input type="hidden" name="server" value="7" /><input type="hidden" name="service" value="19" />
        <table><thead><tr><th>User Name</th><th>Full Name</th><th>Status</th></tr></thead><tbody><tr><td>pppoe_m1</td><td>User M1</td><td>Active</td></tr></tbody></table></body></html>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return new Response(
        `<html><body><script>$('#m').DataTable({ ajax: { url: "/MACResellerMonitoring/MacResellerMonitorAjax/", type: "POST" } });</script>
        <table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table></body></html>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      capturedUrl = u.toString();
      if (method === "POST") {
        capturedPostBody = String((init && init.body) || "");
      }
      return new Response(
        JSON.stringify({ draw: 1, recordsTotal: 1, recordsFiltered: 1, data: [{ UserName: "pppoe_m1", Status: "Online" }] }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    return new Response("Not Found", { status: 404 });
  };

  try {
    const client = new IspPanelClient();
    const snap = await client.fetchFullSnapshot({
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "reseller_post",
      password: "secret_password_xyz",
    });
    assert.equal(snap.monitoringComplete, true);
    const parsedUrl = new URL(capturedUrl);
    assert.equal(parsedUrl.searchParams.get("macResellerId"), "88");
    assert.equal(parsedUrl.searchParams.get("server"), "7");
    assert.equal(parsedUrl.searchParams.get("service"), "19");
    const postParams = new URLSearchParams(capturedPostBody);
    assert.equal(postParams.get("macResellerId"), "88", "POST body must forward macResellerId for ASP.NET System.Int32 binding");
    assert.equal(postParams.get("server"), "7", "POST body must forward server param");
    assert.equal(postParams.get("service"), "19", "POST body must forward service param");
  } finally {
    globalThis.fetch = realFetch;
  }
});

test("P0-B: missing or invalid macResellerId fails closed without sending MacResellerMonitorAjax request", async () => {
  const { sanitizeMonitoringHealthNote } = require("../dist/sync/syncEngine");
  const realFetch = globalThis.fetch;

  const runScenario = async (label, monitorHtml, envOverride) => {
    const prevEnv = process.env.ROCKET_MONITORING_MAC_RESELLER_ID;
    if (envOverride === undefined) {
      delete process.env.ROCKET_MONITORING_MAC_RESELLER_ID;
    } else {
      process.env.ROCKET_MONITORING_MAC_RESELLER_ID = envOverride;
    }
    let monitorAjaxCalled = false;
    globalThis.fetch = async (urlInput, init) => {
      const u = new URL(typeof urlInput === "string" ? urlInput : urlInput.toString());
      const method = String((init && init.method) || "GET").toUpperCase();
      if (u.pathname === "/Account/Login" && method === "GET") {
        return new Response(
          `<form action="/Account/Login" method="post"><input type="hidden" name="__RequestVerificationToken" value="tok_f"/><input type="text" name="UserName"/><input type="password" name="Password"/></form>`,
          { status: 200, headers: { "content-type": "text/html", "set-cookie": "__RequestVerificationToken=tok_f; Path=/" } }
        );
      }
      if (u.pathname === "/Account/Login" && method === "POST") {
        return new Response("", {
          status: 302,
          headers: { location: "/Home/Index", "set-cookie": ".AspNet.ApplicationCookie=sess_f; Path=/" },
        });
      }
      if (u.pathname === "/Home/Index") {
        return new Response("<html><body>Dashboard</body></html>", { status: 200, headers: { "content-type": "text/html" } });
      }
      if (u.pathname === "/MACResellerClient/Index") {
        return new Response(
          `<table><thead><tr><th>User Name</th><th>Full Name</th><th>Status</th></tr></thead><tbody><tr><td>pppoe_f1</td><td>User F1</td><td>Active</td></tr></tbody></table>`,
          { status: 200, headers: { "content-type": "text/html" } }
        );
      }
      if (u.pathname === "/MACResellerMonitoring/Index") {
        return new Response(monitorHtml, { status: 200, headers: { "content-type": "text/html" } });
      }
      if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
        monitorAjaxCalled = true;
        return new Response("Should never be called", { status: 500 });
      }
      if (u.pathname.startsWith("/MACResellerMonitoring/AjaxSummaryStats")) {
        return new Response("Secondary failure", { status: 500 });
      }
      return new Response("Not Found", { status: 404 });
    };
    try {
      const client = new IspPanelClient();
      const snap = await client.fetchFullSnapshot({
        panelUrl: "https://rocketinternet.ispdigital.cloud",
        username: "reseller_fail_closed",
        password: "secret_password_fc",
      });
      assert.equal(monitorAjaxCalled, false, `${label}: must NOT call MacResellerMonitorAjax without valid macResellerId`);
      assert.equal(snap.monitoringComplete, false, `${label}: monitoringComplete must be false`);
      return String(snap.monitoringError || "");
    } finally {
      if (prevEnv === undefined) {
        delete process.env.ROCKET_MONITORING_MAC_RESELLER_ID;
      } else {
        process.env.ROCKET_MONITORING_MAC_RESELLER_ID = prevEnv;
      }
      globalThis.fetch = realFetch;
    }
  };

  // 1. Completely missing macResellerId (even with failing secondary AJAX endpoint)
  const missingErr = await runScenario(
    "missing",
    `<html><body><script>
      $('#sec').DataTable({ ajax: { url: "/MACResellerMonitoring/AjaxSummaryStats" } });
      $('#m').DataTable({ ajax: { url: "/MACResellerMonitoring/MacResellerMonitorAjax/" } });
    </script><table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table></body></html>`,
    undefined
  );
  assert.ok(missingErr.includes("macResellerId=missing"), `Expected macResellerId=missing, got: ${missingErr}`);
  const sanitizedMissing = sanitizeMonitoringHealthNote(missingErr);
  assert.ok(sanitizedMissing.includes("macResellerId=missing"), `Sanitized note must expose macResellerId=missing, got: ${sanitizedMissing}`);
  assert.equal(sanitizedMissing.includes("secret_password_fc"), false);

  // 2. Invalid macResellerId in AJAX URL ("abc", "0", "-5") and invalid env var
  for (const badVal of ["0", "-5", "abc"]) {
    const invUrlErr = await runScenario(
      `invalid-url-${badVal}`,
      `<html><body><script>$('#m').DataTable({ ajax: { url: "/MACResellerMonitoring/MacResellerMonitorAjax/?macResellerId=${badVal}" } });</script>
      <table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table></body></html>`,
      undefined
    );
    assert.ok(invUrlErr.includes("macResellerId=invalid"), `Expected macResellerId=invalid for ${badVal}, got: ${invUrlErr}`);
    assert.ok(sanitizeMonitoringHealthNote(invUrlErr).includes("macResellerId=invalid"));
  }

  const invEnvErr = await runScenario(
    "invalid-env",
    `<html><body><script>$('#m').DataTable({ ajax: { url: "/MACResellerMonitoring/MacResellerMonitorAjax/" } });</script>
    <table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table></body></html>`,
    "0"
  );
  assert.ok(invEnvErr.includes("macResellerId=invalid"), `Expected macResellerId=invalid for env=0, got: ${invEnvErr}`);
});

test("Scheduler Observability: disabled flag, lock acquisition error -> DEGRADED, and /health status mapping", async () => {
  const { syncHealth } = require("../dist/sync/syncHealth");
  const { createCloudConnectApp } = require("../dist/api/server");
  const { startBackgroundSchedulerLoop } = require("../dist/serverEntry");

  const prevMasterKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = require("node:crypto").randomBytes(32).toString("base64");
  syncHealth.resetForTests();

  const authStub = {
    async verifyIdToken() {
      throw new Error("unused");
    },
  };
  const db = createMemoryFirestore();
  const app = createCloudConnectApp({ db, auth: authStub, messaging: null, panelClient: new IspPanelClient() });
  const srv = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => resolve({ s, baseUrl: `http://127.0.0.1:${s.address().port}` }));
  });

  try {
    // 1. Disabled scheduler sets status = "disabled" & sync.status = "DISABLED" instead of misleading "starting"
    const disabledCtrl = startBackgroundSchedulerLoop(
      new CloudSyncEngine(db, null, new IspPanelClient()),
      { ENABLE_BACKGROUND_SYNC_SCHEDULER: "false" }
    );
    assert.equal(disabledCtrl.enabled, false);
    const disabledRes = await fetch(`${srv.baseUrl}/health`);
    const disabledJson = await disabledRes.json();
    assert.equal(disabledJson.status, "disabled");
    assert.equal(disabledJson.sync.status, "DISABLED");
    assert.equal(disabledJson.sync.schedulerEnabled, false);
    await disabledCtrl.stop();

    // 2. Lock transaction failure transitions NOT_STARTED -> DEGRADED (never stays NOT_STARTED with empty error)
    syncHealth.resetForTests();
    const brokenDb = createMemoryFirestore();
    brokenDb.runTransaction = async () => {
      throw new Error("Could not load default credentials for token=secret123");
    };
    const brokenEngine = new CloudSyncEngine(brokenDb, null, new IspPanelClient());
    await assert.rejects(() => brokenEngine.runScheduledSyncAll({ ownerId: "render_bg_test" }));
    const errRes = await fetch(`${srv.baseUrl}/health`);
    const errJson = await errRes.json();
    assert.equal(errJson.status, "degraded");
    assert.equal(errJson.sync.status, "DEGRADED");
    assert.equal(errJson.sync.consecutiveLockErrors, 1);
    assert.equal(errJson.sync.lastSuccessAtMs, 0);
    assert.ok(errJson.sync.lastError.includes("LOCK_ERROR:"));
  } finally {
    syncHealth.resetForTests();
    await new Promise((resolve) => srv.s.close(resolve));
    if (prevMasterKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevMasterKey;
  }
});

test("Scheduler Lifecycle: startBackgroundSchedulerLoop generates unique ownerId, retries LOCK_HELD fast, and releases lease on stop()", async () => {
  const { syncHealth } = require("../dist/sync/syncHealth");
  const { startBackgroundSchedulerLoop } = require("../dist/serverEntry");
  syncHealth.resetForTests();

  const db = createMemoryFirestore({
    "system_locks/cloud_sync_scheduler": {
      ownerId: "previous_deploy_container",
      acquiredAtMs: Date.now() - 5_000,
      expiresAtMs: Date.now() + 20_000,
    },
  });
  const engine = new CloudSyncEngine(db, null, new IspPanelClient());
  let calls = 0;
  const originalRun = engine.runScheduledSyncAll.bind(engine);
  engine.runScheduledSyncAll = async (opts) => {
    calls += 1;
    if (calls === 2) {
      // Simulate previous container releasing lease before retry tick
      db.store.set("system_locks/cloud_sync_scheduler", {
        ownerId: "previous_deploy_container",
        acquiredAtMs: 0,
        expiresAtMs: 0,
      });
    }
    return originalRun(opts);
  };

  const ctrl = startBackgroundSchedulerLoop(
    engine,
    { ENABLE_BACKGROUND_SYNC_SCHEDULER: "true" },
    { initialDelayMs: 10, intervalMs: 60_000, lockRetryDelayMs: 25, maxLockRetries: 2 }
  );
  try {
    assert.equal(ctrl.enabled, true);
    assert.ok(ctrl.ownerId.startsWith("render_bg_") && ctrl.ownerId !== "render_background_scheduler");
    await new Promise((r) => setTimeout(r, 120));
    assert.ok(calls >= 2, `Expected fast retry after LOCK_HELD, got ${calls} call(s)`);
    const snap = syncHealth.snapshot(Date.now(), 180_000);
    assert.equal(snap.status, "OK");
    assert.equal(snap.cyclesRun >= 1, true);
    assert.equal(snap.lastSkipReason, "");
  } finally {
    await ctrl.stop();
    syncHealth.resetForTests();
  }
});

test("Auth & Session Vault: connect stores encryptedSession, cold-restart sync reuses cookie with 0 logins, and failed login never marks Healthy", async () => {
  const { createCloudConnectApp } = require("../dist/api/server");
  const prevMasterKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = crypto.randomBytes(32).toString("base64");

  const db = createMemoryFirestore({
    "admins/admin_sess": { uid: "admin_sess", role: "ADMIN" },
  });
  const authStub = {
    async verifyIdToken(token) {
      if (token !== "admin-token") throw new Error("Unauthorized");
      return {
        uid: "admin_sess",
        email: "sidratulmuntahahumaysha@gmail.com",
        email_verified: true,
        name: "Rocket Admin",
      };
    },
  };

  let loginPostCount = 0;
  let capturedResellerId = "";
  const validCookie = "ASP.NET_SessionId=vault_sess_cookie_98765";
  const realFetch = globalThis.fetch;

  const app = createCloudConnectApp({ db, auth: authStub, messaging: null });
  const srv = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () =>
      resolve({ s, baseUrl: `http://127.0.0.1:${s.address().port}` })
    );
  });

  globalThis.fetch = async (url, init = {}) => {
    const u = new URL(String(url));
    if (u.origin === srv.baseUrl) {
      return realFetch(url, init);
    }
    const headers = init.headers || {};
    const cookieHeader = String(headers.Cookie || headers.cookie || "");
    const hasSession = cookieHeader.includes("vault_sess_cookie_98765");

    if (u.pathname === "/Account/Login" && (init.method || "GET") === "GET") {
      return new Response(
        `<form action="/Account/Login" method="post">
           <input type="hidden" name="__RequestVerificationToken" value="csrf_tok_123" />
           <input name="UserName" /><input name="Password" type="password" />
         </form>`,
        { status: 200, headers: { "content-type": "text/html", "set-cookie": "CSRF_PRE=pre1; Path=/; HttpOnly" } }
      );
    }
    if (u.pathname === "/Account/Login" && init.method === "POST") {
      loginPostCount += 1;
      const bodyStr = String(init.body || "");
      if (!bodyStr.includes("Password=correct_pass")) {
        return new Response(
          `<div class="validation-summary-errors">Invalid login attempt</div>
           <form action="/Account/Login" method="post">
             <input type="hidden" name="__RequestVerificationToken" value="csrf_tok_123" />
             <input name="UserName" /><input name="Password" type="password" />
           </form>`,
          { status: 200, headers: { "content-type": "text/html" } }
        );
      }
      return new Response("", {
        status: 302,
        headers: {
          location: "/Home/Index",
          "set-cookie": `${validCookie}; Path=/; HttpOnly`,
        },
      });
    }
    if (!hasSession) {
      return new Response("", { status: 302, headers: { location: "/Account/Login" } });
    }
    if (u.pathname === "/Home/Index") {
      return new Response("<html><body><h1>Reseller Dashboard</h1></body></html>", {
        status: 200,
        headers: { "content-type": "text/html" },
      });
    }
    if (u.pathname === "/Client/Index") {
      return new Response(
        `<html><body>
          <div>Showing 1 to 2 of 2 entries</div>
          <table><thead><tr>
            <th>User Name</th><th>Full Name</th><th>Mobile</th><th>Package</th><th>Bill</th><th>Due</th><th>Status</th><th>macResellerId</th>
          </tr></thead><tbody>
            <tr><td>sub_01</td><td>Alice Rahman</td><td>01711000001</td><td>20Mbps</td><td>1000</td><td>0</td><td>Active</td><td>77</td></tr>
            <tr><td>sub_02</td><td>Bob Karim</td><td>01711000002</td><td>15Mbps</td><td>800</td><td>800</td><td>Active</td><td>77</td></tr>
          </tbody></table>
        </body></html>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return new Response(
        `<html><body><script>
          $('#mon').DataTable({ ajax: { url: "/MACResellerMonitoring/MacResellerMonitorAjax/?macResellerId=77" } });
        </script>
        <table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table>
        </body></html>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      capturedResellerId = new URLSearchParams(String(init.body || "")).get("macResellerId") ||
        u.searchParams.get("macResellerId") || "";
      return new Response(
        JSON.stringify({
          recordsTotal: 2,
          recordsFiltered: 2,
          data: [
            { UserName: "sub_01", OnlineStatus: "Online", RxRate: "12 Mbps", TxRate: "8 Mbps" },
            { UserName: "sub_02", OnlineStatus: "Offline", RxRate: "0 Mbps", TxRate: "0 Mbps" },
          ],
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    return new Response("Not found", { status: 404 });
  };

  try {
    // 1. Failed login MUST NOT mark AUTHENTICATED/CONNECTED or store vault/subscribers
    const badRes = await realFetch(`${srv.baseUrl}/v1/cloud/panels/connect`, {
      method: "POST",
      headers: { Authorization: "Bearer admin-token", "Content-Type": "application/json" },
      body: JSON.stringify({
        panelName: "Rocket Main",
        panelUrl: "https://rocketinternet.ispdigital.cloud",
        panelUsername: "reseller_admin",
        panelPassword: "wrong_password",
      }),
    });
    assert.equal(badRes.status, 400);
    const badJson = await badRes.json();
    assert.equal(badJson.ok, false);
    assert.equal(badJson.authRequired, true);
    assert.equal(badJson.dataHealth, "UNAUTHENTICATED");
    assert.equal(badJson.cloudConnectState, "AUTH_REQUIRED");
    assert.equal(db.store.get("cloud_accounts/admin_sess"), undefined);
    assert.equal(loginPostCount, 1);

    // 2. Valid login connects & syncs once using the SAME opened session (total loginPostCount == 2, only 1 for valid connect!)
    const okRes = await realFetch(`${srv.baseUrl}/v1/cloud/panels/connect`, {
      method: "POST",
      headers: { Authorization: "Bearer admin-token", "Content-Type": "application/json" },
      body: JSON.stringify({
        panelName: "Rocket Main",
        panelUrl: "https://rocketinternet.ispdigital.cloud",
        panelUsername: "reseller_admin",
        panelPassword: "correct_pass",
      }),
    });
    assert.equal(okRes.status, 200);
    const okJson = await okRes.json();
    assert.equal(okJson.ok, true);
    assert.equal(okJson.cloudConnectState, "CONNECTED");
    assert.equal(okJson.dataHealth, "HEALTHY");
    assert.equal(okJson.syncedCount, 2);
    assert.equal(okJson.onlineCount, 1);
    assert.equal(capturedResellerId, "77");
    assert.equal(loginPostCount, 2, "connect + initial sync must share 1 login without duplicate POST /Account/Login");

    // Verify encrypted session lives ONLY in server_vault and NOT leaked in cloud_accounts/panels
    const vaultDoc = db.store.get(`server_vault/admin_sess/panels/${okJson.panelId}`);
    const panelDoc = db.store.get(`cloud_accounts/admin_sess/panels/${okJson.panelId}`);
    assert.ok(vaultDoc?.encryptedSession, "encryptedSession must be stored in server_vault");
    assert.equal(vaultDoc?.sessionState, "ACTIVE");
    assert.equal(JSON.stringify(panelDoc).includes("vault_sess_cookie_98765"), false);
    assert.equal(JSON.stringify(panelDoc).includes("correct_pass"), false);
    assert.equal(panelDoc?.hasEncryptedSession, true);

    // Verify billing & monitoring columns mapped accurately
    const subDoc1 = db.store.get(`cloud_accounts/admin_sess/panels/${okJson.panelId}/subscribers/sub_01`);
    const subDoc2 = db.store.get(`cloud_accounts/admin_sess/panels/${okJson.panelId}/subscribers/sub_02`);
    assert.equal(subDoc1?.monthlyFeeBdt, 1000);
    assert.equal(subDoc2?.dueAmountBdt, 800);
    assert.equal(subDoc1?.connectionStatus, "ACTIVE");
    assert.equal(subDoc2?.connectionStatus, "DUE");
    assert.equal(subDoc1?.activeOnline, true);
    assert.equal(subDoc2?.activeOnline, false);
    assert.equal(subDoc1?.monitoringStatus, "Online");
    assert.equal(subDoc2?.monitoringStatus, "Offline");

    // 3. Simulate cold restart: brand-new IspPanelClient + CloudSyncEngine hydrates vault cookie with 0 logins
    const loginsBeforeRestart = loginPostCount;
    const coldEngine = new CloudSyncEngine(db, null, new IspPanelClient());
    const coldSync = await coldEngine.syncPanelWithRetry("admin_sess", okJson.panelId, "COLD_RESTART_SYNC");
    assert.equal(coldSync.syncedCount, 2);
    assert.equal(coldSync.monitoringComplete, true);
    assert.equal(loginPostCount, loginsBeforeRestart, "Cold restart must reuse persisted encryptedSession with 0 logins");

    const statusRes = await realFetch(`${srv.baseUrl}/v1/cloud/status`, {
      headers: { Authorization: "Bearer admin-token" },
    });
    const statusJson = await statusRes.json();
    assert.equal(statusJson.cloudConnectState, "CONNECTED");
    assert.equal(statusJson.cloudConnectStateLabel, "Connected");
    assert.equal(statusJson.dataHealth, "HEALTHY");
    assert.equal(statusJson.sessionState, "ACTIVE");
    assert.equal(statusJson.hasEncryptedSession, true);
  } finally {
    globalThis.fetch = realFetch;
    await new Promise((resolve) => srv.s.close(resolve));
    if (prevMasterKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevMasterKey;
  }
});

test("Session Expiry Anti-Loop: auto-logout transitions to SESSION_EXPIRED, pauses scheduler/trigger without login hammering, and recovers on re-auth", async () => {
  const { createCloudConnectApp } = require("../dist/api/server");
  const prevMasterKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = crypto.randomBytes(32).toString("base64");

  const db = createMemoryFirestore({
    "admins/admin_exp": { uid: "admin_exp", role: "ADMIN" },
  });
  const authStub = {
    async verifyIdToken(token) {
      if (token !== "admin-token") throw new Error("Unauthorized");
      return { uid: "admin_exp", email: "sidratulmuntahahumaysha@gmail.com", email_verified: true, name: "Admin" };
    },
  };

  let sessionExpiredOnPanel = false;
  let loginPosts = 0;
  let clientFetchesAfterExpiry = 0;
  const realFetch = globalThis.fetch;

  const app = createCloudConnectApp({ db, auth: authStub, messaging: null });
  const srv = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () =>
      resolve({ s, baseUrl: `http://127.0.0.1:${s.address().port}` })
    );
  });

  globalThis.fetch = async (url, init = {}) => {
    const u = new URL(String(url));
    if (u.origin === srv.baseUrl) return realFetch(url, init);
    if (u.pathname === "/Account/Login" && (init.method || "GET") === "GET") {
      return new Response(
        `<form action="/Account/Login" method="post"><input type="hidden" name="__RequestVerificationToken" value="tok1" /><input name="UserName" /><input name="Password" type="password" /></form>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname === "/Account/Login" && init.method === "POST") {
      loginPosts += 1;
      return new Response("", {
        status: 302,
        headers: { location: "/Home/Index", "set-cookie": "ASP.NET_SessionId=sess_active_1; Path=/; HttpOnly" },
      });
    }
    if (sessionExpiredOnPanel) {
      clientFetchesAfterExpiry += 1;
      return new Response("", { status: 302, headers: { location: "/Account/Login" } });
    }
    if (u.pathname === "/Home/Index") {
      return new Response("<html><body>Dashboard</body></html>", { status: 200 });
    }
    if (u.pathname === "/Client/Index") {
      return new Response(
        `<html><body><div>Showing 1 to 1 of 1 entries</div><table><thead><tr><th>User Name</th><th>Full Name</th><th>Status</th></tr></thead><tbody><tr><td>sub_99</td><td>Test Sub</td><td>Active</td></tr></tbody></table></body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return new Response(
        `<html><body><script>$('#m').DataTable({ ajax: { url: "/MACResellerMonitoring/MacResellerMonitorAjax/?macResellerId=44" } });</script><table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table></body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      return new Response(
        JSON.stringify({ recordsTotal: 1, recordsFiltered: 1, data: [{ UserName: "sub_99", OnlineStatus: "Online" }] }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    return new Response("Not Found", { status: 404 });
  };

  try {
    const connectRes = await realFetch(`${srv.baseUrl}/v1/cloud/panels/connect`, {
      method: "POST",
      headers: { Authorization: "Bearer admin-token", "Content-Type": "application/json" },
      body: JSON.stringify({
        panelName: "Main Panel",
        panelUrl: "https://rocketinternet.ispdigital.cloud",
        panelUsername: "admin",
        panelPassword: "pw1",
      }),
    });
    const connectJson = await connectRes.json();
    assert.equal(connectRes.status, 200);
    assert.equal(connectJson.cloudConnectState, "CONNECTED");
    const loginsAfterInitial = loginPosts;

    // Force ISP panel auto-logout / session expiry
    sessionExpiredOnPanel = true;
    const syncRes = await realFetch(`${srv.baseUrl}/v1/cloud/sync/trigger`, {
      method: "POST",
      headers: { Authorization: "Bearer admin-token", "Content-Type": "application/json" },
      body: JSON.stringify({ panelId: connectJson.panelId }),
    });
    assert.equal(syncRes.status, 502);
    const syncErrJson = await syncRes.json();
    assert.equal(syncErrJson.authRequired, true);
    assert.equal(syncErrJson.sessionExpired, true);
    assert.equal(syncErrJson.cloudConnectState, "SESSION_EXPIRED");
    assert.equal(syncErrJson.dataHealth, "UNAUTHENTICATED");
    assert.equal(loginPosts, loginsAfterInitial, "Session expiry during sync must NOT trigger silent login loop");

    // Verify status endpoint exposes SESSION_EXPIRED & UNAUTHENTICATED and vault cleared encryptedSession
    const statusJson = await (await realFetch(`${srv.baseUrl}/v1/cloud/status`, {
      headers: { Authorization: "Bearer admin-token" },
    })).json();
    assert.equal(statusJson.cloudConnectState, "SESSION_EXPIRED");
    assert.equal(statusJson.cloudConnectStateLabel, "Session Expired");
    assert.equal(statusJson.dataHealth, "UNAUTHENTICATED");
    assert.equal(statusJson.sessionState, "EXPIRED");
    assert.equal(statusJson.sessionExpired, true);
    const vaultDoc = db.store.get(`server_vault/admin_exp/panels/${connectJson.panelId}`);
    assert.equal(vaultDoc?.encryptedSession, "");
    assert.equal(vaultDoc?.sessionState, "EXPIRED");

    // Verify scheduler AND manual trigger make 0 requests to ISP panel while SESSION_EXPIRED
    clientFetchesAfterExpiry = 0;
    const schedEngine = new CloudSyncEngine(db, null, new IspPanelClient());
    const syncedCount = await schedEngine.runScheduledSyncAll({ ownerId: "anti_loop_test" });
    assert.equal(syncedCount, 0);
    const blockedTrigger = await realFetch(`${srv.baseUrl}/v1/cloud/sync/trigger`, {
      method: "POST",
      headers: { Authorization: "Bearer admin-token", "Content-Type": "application/json" },
      body: JSON.stringify({ panelId: connectJson.panelId }),
    });
    assert.equal(blockedTrigger.status, 401);
    const blockedJson = await blockedTrigger.json();
    assert.equal(blockedJson.sessionExpired, true);
    assert.equal(blockedJson.cloudConnectState, "SESSION_EXPIRED");
    assert.equal(clientFetchesAfterExpiry, 0, "Neither scheduler nor trigger may hit panel while SESSION_EXPIRED");
    assert.equal(loginPosts, loginsAfterInitial);

    // Re-authenticate cleanly -> restores CONNECTED + HEALTHY
    sessionExpiredOnPanel = false;
    const reconnectRes = await realFetch(`${srv.baseUrl}/v1/cloud/panels/connect`, {
      method: "POST",
      headers: { Authorization: "Bearer admin-token", "Content-Type": "application/json" },
      body: JSON.stringify({
        panelName: "Main Panel",
        panelUrl: "https://rocketinternet.ispdigital.cloud",
        panelUsername: "admin",
        panelPassword: "pw1",
      }),
    });
    assert.equal(reconnectRes.status, 200);
    const reconnectJson = await reconnectRes.json();
    assert.equal(reconnectJson.cloudConnectState, "CONNECTED");
    assert.equal(reconnectJson.dataHealth, "HEALTHY");
  } finally {
    globalThis.fetch = realFetch;
    await new Promise((resolve) => srv.s.close(resolve));
    if (prevMasterKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevMasterKey;
  }
});

test("Status Lifecycle & DataHealth Gating: /v1/cloud/status accurately classifies all 7 states and prevents unhealthy data from appearing HEALTHY", async () => {
  const { createCloudConnectApp } = require("../dist/api/server");
  const prevMasterKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = crypto.randomBytes(32).toString("base64");

  const db = createMemoryFirestore();
  const authStub = {
    async verifyIdToken() {
      return { uid: "admin_states", email: "sidratulmuntahahumaysha@gmail.com", email_verified: true, name: "Admin" };
    },
  };
  const app = createCloudConnectApp({ db, auth: authStub, messaging: null });
  const srv = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () =>
      resolve({ s, baseUrl: `http://127.0.0.1:${s.address().port}` })
    );
  });

  const getStatus = async () => {
    const res = await fetch(`${srv.baseUrl}/v1/cloud/status`, {
      headers: { Authorization: "Bearer tok" },
    });
    assert.equal(res.status, 200);
    return res.json();
  };

  try {
    // 1. NOT_CONNECTED
    const s1 = await getStatus();
    assert.equal(s1.cloudConnectState, "NOT_CONNECTED");
    assert.equal(s1.dataHealth, "UNAUTHENTICATED");

    // 2. AUTHENTICATED (session established, first sync not completed yet)
    await db.collection("cloud_accounts").doc("admin_states").set({
      userId: "admin_states",
      activePanelId: "p_state",
      syncStatus: "CONNECTED",
      connectionStatus: "CONNECTED",
      cloudConnectState: "AUTHENTICATED",
      sessionState: "ACTIVE",
      lastSyncStatus: "IDLE",
      lastSyncAtMs: 0,
    });
    await db.collection("cloud_accounts").doc("admin_states").collection("panels").doc("p_state").set({
      panelId: "p_state",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      status: "ACTIVE",
      cloudConnectState: "AUTHENTICATED",
      sessionState: "ACTIVE",
      hasEncryptedSession: true,
      lastSyncAtMs: 0,
      monitoringComplete: false,
    });
    const s2 = await getStatus();
    assert.equal(s2.cloudConnectState, "AUTHENTICATED");
    assert.equal(s2.dataHealth, "UNAUTHENTICATED");

    // 3. SYNCING
    await db.collection("cloud_accounts").doc("admin_states").collection("panels").doc("p_state").set({
      panelId: "p_state",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      status: "ACTIVE",
      lastSyncStatus: "SYNCING",
      lastSyncAtMs: 0,
      monitoringComplete: false,
    });
    const s3 = await getStatus();
    assert.equal(s3.cloudConnectState, "SYNCING");
    assert.equal(s3.dataHealth, "UNAUTHENTICATED");

    // 4. CONNECTED + HEALTHY
    const freshTs = Date.now();
    await db.collection("cloud_accounts").doc("admin_states").set({
      userId: "admin_states",
      activePanelId: "p_state",
      syncStatus: "CONNECTED",
      connectionStatus: "CONNECTED",
      cloudConnectState: "CONNECTED",
      sessionState: "ACTIVE",
      lastSyncStatus: "SYNCED",
      lastSyncAtMs: freshTs,
      isStale: false,
    });
    await db.collection("cloud_accounts").doc("admin_states").collection("panels").doc("p_state").set({
      panelId: "p_state",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      status: "ACTIVE",
      cloudConnectState: "CONNECTED",
      sessionState: "ACTIVE",
      hasEncryptedSession: true,
      lastSyncStatus: "SYNCED",
      lastSyncAtMs: freshTs,
      monitoringComplete: true,
      isStale: false,
    });
    const s4 = await getStatus();
    assert.equal(s4.cloudConnectState, "CONNECTED");
    assert.equal(s4.dataHealth, "HEALTHY");

    // 5. DEGRADED (monitoring incomplete)
    await db.collection("cloud_accounts").doc("admin_states").collection("panels").doc("p_state").set({
      panelId: "p_state",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      status: "ACTIVE",
      cloudConnectState: "DEGRADED",
      sessionState: "ACTIVE",
      hasEncryptedSession: true,
      lastSyncStatus: "PARTIAL",
      lastSyncAtMs: freshTs,
      monitoringComplete: false,
      isStale: true,
    });
    const s5 = await getStatus();
    assert.equal(s5.cloudConnectState, "DEGRADED");
    assert.equal(s5.dataHealth, "DEGRADED");

    // 6. AUTH_REQUIRED
    await db.collection("cloud_accounts").doc("admin_states").collection("panels").doc("p_state").set({
      panelId: "p_state",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      status: "AUTH_REQUIRED",
      credentialStatus: "AUTH_FAILED",
      cloudConnectState: "AUTH_REQUIRED",
      sessionState: "INVALID",
      lastSyncAtMs: freshTs,
      monitoringComplete: false,
      isStale: true,
    });
    const s6 = await getStatus();
    assert.equal(s6.cloudConnectState, "AUTH_REQUIRED");
    assert.equal(s6.dataHealth, "UNAUTHENTICATED");

    // 7. SESSION_EXPIRED
    await db.collection("cloud_accounts").doc("admin_states").collection("panels").doc("p_state").set({
      panelId: "p_state",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      status: "AUTH_REQUIRED",
      credentialStatus: "AUTH_FAILED",
      cloudConnectState: "SESSION_EXPIRED",
      sessionState: "EXPIRED",
      lastSyncAtMs: freshTs,
      monitoringComplete: false,
      isStale: true,
    });
    const s7 = await getStatus();
    assert.equal(s7.cloudConnectState, "SESSION_EXPIRED");
    assert.equal(s7.dataHealth, "UNAUTHENTICATED");
  } finally {
    await new Promise((resolve) => srv.s.close(resolve));
    if (prevMasterKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevMasterKey;
  }
});

test("extractMonitoringFilterParams handles quoted JSON keys, single-option selects without selected, and skips zero placeholders while failing closed on ambiguous multi-option selects", () => {
  const {
    extractMonitoringFilterParams,
    isSafeReadOnlyLandingPath,
  } = require("../dist/panel/ispPanelClient");

  assert.equal(isSafeReadOnlyLandingPath("/"), true);
  assert.equal(isSafeReadOnlyLandingPath("/Home/Index"), true);
  assert.equal(isSafeReadOnlyLandingPath("/Account/Login"), false);
  assert.equal(isSafeReadOnlyLandingPath("/Account/LogOff"), false);
  assert.equal(isSafeReadOnlyLandingPath("/Client/Delete"), false);

  // 1. Quoted JSON key + skipping leading zero template
  const quotedJsonParams = extractMonitoringFilterParams(
    `<script>var tpl = "macResellerId=0"; $.ajax({ data: { "macResellerId": 77, 'server': '4', "service": "2" } });</script>`
  );
  assert.equal(quotedJsonParams.macResellerId, "77");
  assert.equal(quotedJsonParams.server, "4");
  assert.equal(quotedJsonParams.service, "2");

  // 2. Single unique positive option in <select> without selected attribute (deterministic for single reseller)
  const singleOptionSelect = extractMonitoringFilterParams(`
    <select id="macResellerId" name="macResellerId">
      <option value="">-- Select --</option>
      <option value="0">All</option>
      <option value="88">Rocket Reseller</option>
    </select>
  `);
  assert.equal(singleOptionSelect.macResellerId, "88");

  // 3. Ambiguous multi-option <select> without selected must fail closed (never guess)
  const multiOptionSelect = extractMonitoringFilterParams(`
    <select id="macResellerId" name="macResellerId">
      <option value="">-- Select --</option>
      <option value="88">Reseller A</option>
      <option value="99">Reseller B</option>
    </select>
  `);
  assert.equal(multiOptionSelect.macResellerId, undefined);
});

test("IspPanelClient reused persistedSession extracts macResellerId from postLandingPath without re-login", async () => {
  const realFetch = globalThis.fetch;
  let loginPosts = 0;
  let homeFetches = 0;

  globalThis.fetch = async (url, init) => {
    const u = new URL(String(url));
    if (u.pathname === "/Account/Login") {
      return new Response(
        `<html><form action="/Account/LoginChecker"><input name="Username"/><input type="password" name="Password"/></form></html>`,
        { status: 200 }
      );
    }
    if (u.pathname === "/Account/LoginChecker") {
      loginPosts += 1;
      return new Response("<html><body><input type='hidden' id='macResellerId' value='64'/></body></html>", {
        status: 200,
        headers: { "set-cookie": ".AspNet.ApplicationCookie=sess_landing_1; Path=/; HttpOnly" },
      });
    }
    if (u.pathname === "/Home/Index") {
      homeFetches += 1;
      return new Response(
        `<html><body><script>window.panelCtx = { "macResellerId": 64 };</script></body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname === "/MACResellerClient/Index") {
      return new Response(
        `<html><body><div>Showing 1 to 1 of 1 entries</div><table><thead><tr><th>User Name</th><th>Full Name</th><th>Status</th></tr></thead><tbody><tr><td>sub_l1</td><td>Landing Sub</td><td>Active</td></tr></tbody></table></body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      // Monitoring page omits macResellerId here on purpose to verify landing fallback on reused session
      return new Response(
        `<html><body><table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table></body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      assert.equal(u.searchParams.get("macResellerId"), "64");
      return new Response(
        JSON.stringify({
          recordsTotal: 1,
          recordsFiltered: 1,
          data: [{ UserName: "sub_l1", OnlineStatus: "Online" }],
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    return new Response("Not Found", { status: 404 });
  };

  try {
    const client = new IspPanelClient();
    const persistedSession = {
      baseUrl: "https://rocketinternet.ispdigital.cloud",
      cookies: { ".AspNet.ApplicationCookie": "sess_landing_1" },
      cookieNames: [".AspNet.ApplicationCookie"],
      establishedAtMs: Date.now() - 10_000,
      lastValidatedAtMs: Date.now() - 10_000,
      expiresAtMs: Date.now() + 600_000,
      sessionState: "ACTIVE",
      postLandingPath: "/Home/Index",
    };

    const snap = await client.fetchFullSnapshot(
      {
        panelUrl: "https://rocketinternet.ispdigital.cloud",
        username: "admin",
        password: "pw",
      },
      { persistedSession, allowAutoReLogin: false }
    );
    assert.equal(loginPosts, 0, "Reused session must perform 0 login POSTs");
    assert.equal(homeFetches, 1, "Reused session should fetch /Home/Index once when macResellerId is absent elsewhere");
    assert.equal(snap.clientListComplete, true);
    assert.equal(snap.monitoringComplete, true);
    assert.equal(snap.monitoringByKey.sub_l1?.monitoringStatus, "Online");
  } finally {
    globalThis.fetch = realFetch;
  }
});

test("verify-live-cloud-connect probe fails closed without FIREBASE_ID_TOKEN and verifies loopback APK->Backend->Scheduler flow cleanly", async () => {
  const {
    runLiveCloudConnectProbe,
    validateBackendUrl,
  } = require("../scripts/verify-live-cloud-connect");
  const { createCloudConnectApp } = require("../dist/api/server");

  const missing = await runLiveCloudConnectProbe({});
  assert.equal(missing.exitCode, 2);
  assert.equal(missing.report.status, "MISSING_ADMIN_ID_TOKEN");

  assert.throws(() => validateBackendUrl("http://remote.example.com"), /Unsafe Cloud Connect backend URL/);

  const prevMasterKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = crypto.randomBytes(32).toString("base64");
  const realFetch = globalThis.fetch;

  const db = createMemoryFirestore();
  const authStub = {
    async verifyIdToken() {
      return {
        uid: "admin_probe",
        email: "sidratulmuntahahumaysha@gmail.com",
        email_verified: true,
        name: "Admin",
      };
    },
  };
  const app = createCloudConnectApp({ db, auth: authStub, messaging: null });
  const srv = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () =>
      resolve({ s, baseUrl: `http://127.0.0.1:${s.address().port}` })
    );
  });

  // Only intercept external ISP panel requests; forward loopback Express requests to realFetch
  globalThis.fetch = async (url, init) => {
    const u = new URL(String(url));
    if (u.hostname === "127.0.0.1") {
      return realFetch(url, init);
    }
    if (u.pathname === "/Account/Login" && (init?.method || "GET") === "GET") {
      return new Response(
        `<html><form action="/Account/LoginChecker" method="post"><input type="hidden" name="__RequestVerificationToken" value="tok_probe" /><input type="text" name="UserName"/><input type="password" name="Password"/></form></html>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname === "/Account/LoginChecker" && init?.method === "POST") {
      return new Response("", {
        status: 302,
        headers: {
          location: "/Home/Index",
          "set-cookie": ".AspNet.ApplicationCookie=sess_probe_1; Path=/; HttpOnly",
        },
      });
    }
    if (u.pathname === "/Home/Index") {
      return new Response("<html><body>Dashboard</body></html>", { status: 200 });
    }
    if (u.pathname === "/MACResellerClient/Index") {
      return new Response(
        `<html><body><div>Showing 1 to 1 of 1 entries</div><table><thead><tr><th>User Name</th><th>Full Name</th><th>Status</th></tr></thead><tbody><tr><td>sub_p1</td><td>Probe Sub</td><td>Active</td></tr></tbody></table></body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return new Response(
        `<html><body><select id="macResellerId"><option value="51">Probe</option></select><table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table></body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      return new Response(
        JSON.stringify({
          recordsTotal: 1,
          recordsFiltered: 1,
          data: [{ UserName: "sub_p1", OnlineStatus: "Online" }],
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    return new Response("Not Found", { status: 404 });
  };

  try {
    const probeRes = await runLiveCloudConnectProbe({
      CLOUD_CONNECT_BASE_URL: srv.baseUrl,
      FIREBASE_ID_TOKEN: "admin-probe-token",
      CONNECT_PANEL: "true",
      ISP_PANEL_URL: "https://rocketinternet.ispdigital.cloud",
      ISP_PANEL_USERNAME: "admin",
      ISP_PANEL_PASSWORD: "secret",
    });
    assert.equal(probeRes.exitCode, 0, JSON.stringify(probeRes.report));
    assert.equal(probeRes.report.status, "LIVE_CLOUD_CONNECT_HEALTHY");
    assert.equal(probeRes.report.connectResult?.cloudConnectState, "CONNECTED");
    assert.equal(probeRes.report.triggerResult?.cloudConnectState, "CONNECTED");
    assert.equal(probeRes.report.statusAfter?.hasEncryptedSession, true);
    assert.equal(probeRes.report.statusAfter?.sessionState, "ACTIVE");
    assert.equal(probeRes.report.statusAfter?.dataHealth, "HEALTHY");
    assert.equal(probeRes.report.statusAfter?.activePanelCounts?.subscriberCount, 1);
  } finally {
    globalThis.fetch = realFetch;
    await new Promise((resolve) => srv.s.close(resolve));
    if (prevMasterKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevMasterKey;
  }
});

test("Monitoring Coverage Gap (52 vs 43): reconciles exact & unambiguous aliases, rejects ambiguous collisions, breaks down 9 unmonitored rows, and exposes diagnostics on /v1/cloud/status", async () => {
  const { createCloudConnectApp } = require("../dist/api/server");
  const { reconcileSubscribersAndMonitoring } = require("../dist/panel/ispPanelClient");
  const prevMasterKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = crypto.randomBytes(32).toString("base64");

  // 52 subscribers: 42 matched exactly, 1 matched by unambiguous alias (stripped IP/paren),
  // 9 unmonitored: 5 SUSPENDED, 3 DUE, 1 ACTIVE. Two colliding aliases must NOT cross-match.
  const subs52 = Array.from({ length: 52 }, (_, idx) => {
    const n = idx + 1;
    const status = n <= 43 ? "ACTIVE" : n <= 48 ? "SUSPENDED" : n <= 51 ? "DUE" : "ACTIVE";
    return {
      subscriberKey: `sub_${String(n).padStart(2, "0")}`,
      subscriberId: n === 43 ? "sub_43 (10.10.1.43)" : `sub_${String(n).padStart(2, "0")}`,
      clientCode: n === 43 ? "CC-043" : "",
      customerName: `Customer ${n}`,
      phoneNumber: `01700000${String(n).padStart(3, "0")}`,
      packageName: "20 Mbps",
      monthlyFeeBdt: 800,
      dueAmountBdt: status === "DUE" ? 800 : 0,
      billingCycle: "Monthly",
      connectionStatus: status,
      rawPanelStatus: status === "SUSPENDED" ? "Inactive" : "Active",
      zoneArea: "Zone A",
      subZoneBox: "",
      connectionType: "PPPoE",
      ipAddress: "",
      macAddress: "",
      connectionDate: "",
      address: "",
    };
  });

  // Unit check for collision safety on reconcileSubscribersAndMonitoring
  const collisionCheck = reconcileSubscribersAndMonitoring(
    [
      { ...subs52[0], subscriberKey: "dup_a", subscriberId: "shared_name (10.0.0.1)" },
      { ...subs52[1], subscriberKey: "dup_b", subscriberId: "shared_name (10.0.0.2)" },
    ],
    {
      shared_name: {
        subscriberKey: "shared_name",
        subscriberId: "shared_name",
        activeOnline: true,
        monitoringStatus: "Online",
        liveIp: "10.0.0.1",
        uptime: "",
        callerIdMac: "",
        rxRate: "",
        txRate: "",
        rxTotal: "",
        txTotal: "",
        nasInterface: "",
        pingDetails: "",
        observedAtMs: 1_700_000_000_000,
      },
    }
  );
  assert.equal(collisionCheck.diagnostics.matchedSubscribersCount, 0, "Ambiguous shared alias must NOT guess a subscriber match");
  assert.equal(collisionCheck.diagnostics.unmatchedMonitoringCount, 1);

  const db = createMemoryFirestore({
    "admins/admin_gap": { uid: "admin_gap", role: "ADMIN" },
  });
  const authStub = {
    async verifyIdToken() {
      return {
        uid: "admin_gap",
        email: "sidratulmuntahahumaysha@gmail.com",
        email_verified: true,
        name: "Admin",
      };
    },
  };
  const realFetch = globalThis.fetch;
  const app = createCloudConnectApp({ db, auth: authStub, messaging: null });
  const srv = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () =>
      resolve({ s, baseUrl: `http://127.0.0.1:${s.address().port}` })
    );
  });

  globalThis.fetch = async (url, init = {}) => {
    const u = new URL(String(url));
    if (u.origin === srv.baseUrl) return realFetch(url, init);
    if (u.pathname === "/Account/Login" && (init.method || "GET") === "GET") {
      return new Response(
        `<form action="/Account/LoginChecker" method="post"><input type="hidden" name="__RequestVerificationToken" value="t_gap"/><input name="UserName"/><input name="Password" type="password"/></form>`,
        { status: 200, headers: { "content-type": "text/html" } }
      );
    }
    if (u.pathname === "/Account/LoginChecker") {
      return new Response("", {
        status: 302,
        headers: { location: "/Home/Index", "set-cookie": ".AspNet.ApplicationCookie=sess_gap; Path=/; HttpOnly" },
      });
    }
    if (u.pathname === "/Home/Index") {
      return new Response("<html><body>Dashboard</body></html>", { status: 200 });
    }
    if (u.pathname === "/MACResellerClient/Index") {
      return new Response(
        `<html><body>
          <a href="/BillPayment/Index">Bill Payment</a>
          <script>$('#tbl').DataTable({ ajax: { type: "POST", url: "/MACResellerClient/AjaxCustomerList" } });</script>
        </body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname === "/MACResellerClient/AjaxCustomerList") {
      const p = new URLSearchParams(String(init.body || ""));
      const start = Number(p.get("start") || 0);
      const slice = subs52.slice(start, start + 30).map((s) => ({
        UserName: s.subscriberId,
        FullName: s.customerName,
        MobileNo: s.phoneNumber,
        PackageName: s.packageName,
        MonthlyFee: s.monthlyFeeBdt,
        DueAmount: s.dueAmountBdt,
        ClientCode: s.clientCode,
        Status: s.connectionStatus === "SUSPENDED" ? "Inactive" : "Active",
      }));
      return new Response(
        JSON.stringify({ recordsTotal: 52, recordsFiltered: 52, data: slice }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return new Response(
        `<html><body>
          <script src="/Scripts/jquery.signalR-2.4.3.min.js"></script>
          <select id="macResellerId"><option value="27" selected>Rocket</option></select>
          <select id="server"><option value="0" selected>All</option><option value="3">S3</option></select>
          <table id="adminOnlineClientMonitoringList"><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table>
        </body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      const params = new URLSearchParams(String(init.body || ""));
      assert.equal(params.get("macResellerId") || u.searchParams.get("macResellerId"), "27");
      assert.notEqual(params.get("server") || u.searchParams.get("server"), "3", "Explicit server=0 ('All') must NOT be narrowed to option 3");
      const monRows = Array.from({ length: 43 }, (_, idx) => {
        const n = idx + 1;
        return {
          UserName: `sub_${String(n).padStart(2, "0")}`,
          OnlineStatus: n <= 37 ? "Online" : "Offline",
          LiveIP: `10.10.1.${n}`,
          RxSpeed: n <= 37 ? "15 Mbps" : "0 bps",
          TxSpeed: n <= 37 ? "5 Mbps" : "0 bps",
          TotalRx: "2.4 GB",
          TotalTx: "510 MB",
        };
      });
      return new Response(
        JSON.stringify({ total: 43, data: monRows }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    return new Response("Not Found", { status: 404 });
  };

  try {
    const connectRes = await realFetch(`${srv.baseUrl}/v1/cloud/panels/connect`, {
      method: "POST",
      headers: { Authorization: "Bearer admin-token", "Content-Type": "application/json" },
      body: JSON.stringify({
        panelName: "Rocket Gap Test",
        panelUrl: "https://rocketinternet.ispdigital.cloud",
        panelUsername: "reseller_admin",
        panelPassword: "secret_password_52",
      }),
    });
    assert.equal(connectRes.status, 200);
    const connectJson = await connectRes.json();
    assert.equal(connectJson.syncedCount, 52);
    assert.equal(connectJson.onlineCount, 37);
    assert.equal(connectJson.offlineCount, 6);
    assert.equal(connectJson.unknownCount, 0);
    assert.equal(connectJson.totalMonitored, 43);
    assert.equal(connectJson.unmonitoredCount, 9);

    const statusJson = await (await realFetch(`${srv.baseUrl}/v1/cloud/status`, {
      headers: { Authorization: "Bearer admin-token" },
    })).json();
    const diag = statusJson.monitoringDiagnostics;
    assert.ok(diag);
    assert.equal(diag.recordsTotal, 43);
    assert.equal(diag.duplicateRows, 0);
    assert.equal(diag.monitoringComplete, true);
    assert.equal(diag.unmonitoredSubscribersCount, 9);
    assert.equal(diag.matchedSubscribersCount, 43, "42 exact + 1 stripped-IP alias match = 43 matched");
    assert.equal(diag.matchedByAliasCount, 1);
    assert.equal(diag.unmatchedMonitoringCount, 0);
    assert.deepEqual(diag.unmonitoredByConnectionStatus, {
      ACTIVE: 1,
      DUE: 3,
      SUSPENDED: 5,
      EXPIRED: 0,
      UNKNOWN: 0,
    });
    assert.equal(diag.rxRatePopulatedCount, 43);
    assert.equal(diag.rxTotalPopulatedCount, 43);
    assert.equal(statusJson.endpointDiscovery?.signalRDetected, true);
    assert.ok(statusJson.endpointDiscovery?.billingPathsDetected.includes("/BillPayment/Index"));

    // Verify no fake Offline status written onto an unmonitored subscriber (sub_44 = SUSPENDED)
    const sub44 = db.store.get(`subscribers/sub_44`);
    assert.equal(sub44?.hasMonitoringSnapshot, false);
    assert.equal(sub44?.monitoringStatus, "");

    const logsJson = await (await realFetch(`${srv.baseUrl}/v1/cloud/sync-logs?limit=2`, {
      headers: { Authorization: "Bearer admin-token" },
    })).json();
    assert.equal(logsJson.logs[0].unmonitoredSuspendedCount, 5);
    assert.equal(logsJson.logs[0].monitoringMatchedByAliasCount, 1);
    assert.equal(logsJson.logs[0].monitoringDuplicateRows, 0);
  } finally {
    globalThis.fetch = realFetch;
    await new Promise((resolve) => srv.s.close(resolve));
    if (prevMasterKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevMasterKey;
  }
});

test("Monitoring completeness & telemetry parsers: detect recordsTotal > rowsParsed, preserve select All='0', separate Rate vs Total, and passively discover panel endpoints", async () => {
  const {
    extractMonitoringFilterParams,
    extractMonitoringFromJsonWithDiagnostics,
    discoverReadOnlyPanelEndpoints,
    IspPanelClient,
  } = require("../dist/panel/ispPanelClient");

  // 1. Optional filters with explicit selected="0" ('All') preserve All, while single positive macResellerId is retained
  const filterAll = extractMonitoringFilterParams(`
    <select id="macResellerId"><option value="27">Rocket</option></select>
    <select id="server"><option value="0" selected>All</option><option value="3">S3</option></select>
    <select id="service"><option value="" selected>All</option><option value="30">PPPoE</option></select>
    <select id="status"><option value="0" selected>All</option><option value="1">Online</option></select>
  `);
  assert.equal(filterAll.macResellerId, "27");
  assert.equal(filterAll.server, undefined);
  assert.equal(filterAll.service, undefined);
  assert.equal(filterAll.status, "0");

  // 2. Telemetry Rate vs Total separation + Ping metrics without synthetic calls
  const jsonRes = extractMonitoringFromJsonWithDiagnostics(
    JSON.stringify({
      total: 1,
      rows: [
        {
          UserName: "sub_rate",
          Status: "Online",
          DownloadSpeed: "24 Mbps",
          UploadSpeed: "10 Mbps",
          RxBytes: "18.5 GB",
          TxBytes: "4.1 GB",
          AvgRtt: "12 ms",
          PacketLoss: "0%",
        },
      ],
    }),
    1_700_000_000_000
  );
  assert.equal(jsonRes.diagnostics.recordsTotal, 1);
  assert.equal(jsonRes.entries["sub_rate"].rxRate, "24 Mbps");
  assert.equal(jsonRes.entries["sub_rate"].txRate, "10 Mbps");
  assert.equal(jsonRes.entries["sub_rate"].rxTotal, "18.5 GB");
  assert.equal(jsonRes.entries["sub_rate"].txTotal, "4.1 GB");
  assert.equal(jsonRes.entries["sub_rate"].pingDetails, "12 ms • 0%");

  // 3. Passive HTML endpoint discovery extracts routes without extra requests
  const discovery = discoverReadOnlyPanelEndpoints([
    `<a href="/BillPayment/Index">Billing</a><a href="/MACResellerMonitoring/PingClient?id=1">Ping</a><script src="/signalr/hubs"></script><script>var conn = $.connection.hub; conn.withUrl("/monitorHub"); fetch("https://livetraffic.ispdigital.cloud/api");</script>`,
  ]);
  assert.deepEqual(discovery.billingPathsDetected, ["/BillPayment/Index"]);
  assert.equal(discovery.signalRDetected, true);
  assert.deepEqual(discovery.signalRHubPaths, ["/monitorHub"]);
  assert.deepEqual(discovery.pingActionTemplates, ["/MACResellerMonitoring/PingClient"]);
  assert.equal(discovery.liveTrafficHostReferenced, true);

  // 4. Truncated monitoring AJAX response (recordsTotal: 52 but returns only 10 rows with no page 2) must fail closed monitoringComplete=false
  const realFetch = globalThis.fetch;
  globalThis.fetch = async (url, init = {}) => {
    const u = new URL(String(url));
    if (u.pathname === "/Account/Login" && (init.method || "GET") === "GET") {
      return new Response(`<form action="/Account/Login" method="post"><input name="UserName"/><input name="Password" type="password"/></form>`, { status: 200 });
    }
    if (u.pathname === "/Account/Login") {
      return new Response("", { status: 302, headers: { location: "/Home/Index", "set-cookie": ".AspNet.ApplicationCookie=sess_trunc; Path=/" } });
    }
    if (u.pathname === "/Home/Index") return new Response("<html>Dashboard</html>", { status: 200 });
    if (u.pathname === "/MACResellerClient/Index") {
      return new Response(
        `<html><div>Showing 1 to 1 of 1 entries</div><table><thead><tr><th>User Name</th><th>Full Name</th><th>Status</th></tr></thead><tbody><tr><td>sub_01</td><td>User 1</td><td>Active</td></tr></tbody></table></html>`,
        { status: 200 }
      );
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return new Response(
        `<html><select id="macResellerId"><option value="27" selected>Rocket</option></select><table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table></html>`,
        { status: 200 }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      const start = Number(
        u.searchParams.get("start") ||
          new URLSearchParams(String(init.body || "")).get("start") ||
          0
      );
      if (start === 0) {
        return new Response(
          JSON.stringify({
            recordsTotal: 52,
            data: Array.from({ length: 10 }, (_, i) => ({ UserName: `sub_${i + 1}`, OnlineStatus: "Online" })),
          }),
          { status: 200, headers: { "content-type": "application/json" } }
        );
      }
      return new Response(JSON.stringify({ recordsTotal: 52, data: [] }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    }
    return new Response("Not Found", { status: 404 });
  };
  try {
    const snap = await new IspPanelClient().fetchFullSnapshot({
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      username: "admin",
      password: "pw",
    });
    assert.equal(snap.monitoringComplete, false, "Partial monitoring response (10/52) must set monitoringComplete=false");
    assert.match(String(snap.monitoringError || ""), /declared 52 records/);
  } finally {
    globalThis.fetch = realFetch;
  }
});

test("verify-live-isp.js supports zero-relogin session reuse, dynamic subscriber counts, and Cloud Connect vault mode", async () => {
  const { runLiveProbe } = require("../scripts/verify-live-isp");
  const { createCloudConnectApp } = require("../dist/api/server");
  const prevMasterKey = process.env.CLOUD_CONNECT_MASTER_KEY;
  process.env.CLOUD_CONNECT_MASTER_KEY = crypto.randomBytes(32).toString("base64");

  let loginPosts = 0;
  const realFetch = globalThis.fetch;

  const subs58 = Array.from({ length: 58 }, (_, i) => ({
    UserName: `dyn_user_${String(i + 1).padStart(2, "0")}`,
    FullName: `Dyn ${i + 1}`,
    MobileNo: `01711111${String(i + 1).padStart(3, "0")}`,
    PackageName: "25 Mbps",
    MonthlyFee: 900,
    DueAmount: i >= 50 ? 900 : 0,
    Status: "Active",
  }));

  globalThis.fetch = async (url, init = {}) => {
    const u = new URL(String(url));
    if (u.hostname === "127.0.0.1") return realFetch(url, init);
    const cookieHeader = String((init.headers && (init.headers.Cookie || init.headers.cookie)) || "");
    if (u.pathname === "/Account/Login" && (init.method || "GET") === "GET") {
      return new Response(`<form action="/Account/Login" method="post"><input name="UserName"/><input name="Password" type="password"/></form>`, { status: 200 });
    }
    if (u.pathname === "/Account/Login" && init.method === "POST") {
      loginPosts += 1;
      return new Response("", {
        status: 302,
        headers: { location: "/Home/Index", "set-cookie": ".AspNet.ApplicationCookie=sess_reuse_58; Path=/; HttpOnly" },
      });
    }
    if (!cookieHeader.includes("sess_reuse_58")) {
      return new Response("", { status: 302, headers: { location: "/Account/Login" } });
    }
    if (u.pathname === "/Home/Index") return new Response("<html><body>Dashboard</body></html>", { status: 200 });
    if (u.pathname === "/MACResellerClient/Index") {
      return new Response(
        `<html><body><script>$('#t').DataTable({ ajax: { type: "POST", url: "/MACResellerClient/AjaxCustomerList" } });</script></body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname === "/MACResellerClient/AjaxCustomerList") {
      return new Response(
        JSON.stringify({ recordsTotal: 58, recordsFiltered: 58, data: subs58 }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    if (u.pathname === "/MACResellerMonitoring/Index") {
      return new Response(
        `<html><body><select id="macResellerId"><option value="27" selected>Rocket</option></select><table><thead><tr><th>User Name</th><th>Status</th></tr></thead><tbody></tbody></table></body></html>`,
        { status: 200 }
      );
    }
    if (u.pathname.startsWith("/MACResellerMonitoring/MacResellerMonitorAjax")) {
      return new Response(
        JSON.stringify({
          recordsTotal: 50,
          recordsFiltered: 50,
          data: subs58.slice(0, 50).map((s, idx) => ({
            UserName: s.UserName,
            OnlineStatus: idx < 40 ? "Online" : "Offline",
          })),
        }),
        { status: 200, headers: { "content-type": "application/json" } }
      );
    }
    return new Response("Not Found", { status: 404 });
  };

  try {
    // 1. Direct mode with dynamic 58 subscribers (no BASELINE_SUBSCRIBER_COUNT gate) + session reuse check
    const directRes = await runLiveProbe({
      ISP_PANEL_URL: "https://rocketinternet.ispdigital.cloud",
      ISP_PANEL_USERNAME: "admin",
      ISP_PANEL_PASSWORD: "secret",
    });
    assert.equal(directRes.exitCode, 0, JSON.stringify(directRes.report));
    assert.equal(directRes.report.clientIndex.subscriberCount, 58);
    assert.equal(directRes.report.clientIndex.deltaFromBaseline, 6);
    assert.equal(directRes.report.sessionReuse.verified, true);
    assert.equal(directRes.report.sessionReuse.reLoginAvoided, true);
    assert.equal(loginPosts, 1, "Second cold fetchFullSnapshot must reuse session with 0 extra logins");
    assert.equal(directRes.report.monitoringCoverageGap.unmonitoredByConnectionStatus.DUE, 8);

    // 2. Cloud Connect Vault mode via Express server (0 plaintext panel creds in env)
    const db = createMemoryFirestore({ "admins/admin_v": { uid: "admin_v", role: "ADMIN" } });
    const app = createCloudConnectApp({
      db,
      auth: {
        async verifyIdToken() {
          return { uid: "admin_v", email: "sidratulmuntahahumaysha@gmail.com", email_verified: true, name: "Admin" };
        },
      },
    });
    const srv = await new Promise((resolve) => {
      const s = app.listen(0, "127.0.0.1", () =>
        resolve({ s, baseUrl: `http://127.0.0.1:${s.address().port}` })
      );
    });
    try {
      await realFetch(`${srv.baseUrl}/v1/cloud/panels/connect`, {
        method: "POST",
        headers: { Authorization: "Bearer tok", "Content-Type": "application/json" },
        body: JSON.stringify({
          panelName: "Vault Panel",
          panelUrl: "https://rocketinternet.ispdigital.cloud",
          panelUsername: "admin",
          panelPassword: "secret",
        }),
      });
      const prevCommitEnv = process.env.RENDER_GIT_COMMIT;
      process.env.RENDER_GIT_COMMIT = "784e0543ac4b9b655cfee34f7735f1586c5ce95c";
      try {
        const vaultRes = await runLiveProbe({
          CLOUD_CONNECT_BASE_URL: srv.baseUrl,
          FIREBASE_ID_TOKEN: "tok",
          TRIGGER_SYNC: "true",
        });
        assert.equal(vaultRes.exitCode, 0, JSON.stringify(vaultRes.report));
        assert.equal(vaultRes.report.mode, "CLOUD_CONNECT_VAULT");
        assert.equal(vaultRes.report.healthCommitSha, "784e0543ac4b9b655cfee34f7735f1586c5ce95c");
        assert.equal(vaultRes.report.clientIndex.subscriberCount, 58);
        assert.equal(vaultRes.report.monitoringCoverageGap.subscriberCount, 58);
        assert.equal(vaultRes.report.monitoringCoverageGap.unmonitoredSubscribersCount, 8);
        assert.equal(vaultRes.report.monitoringCoverageGap.duplicateRows, 0);
        assert.equal(vaultRes.report.monitoringCoverageGap.monitoringComplete, true);
        assert.equal(vaultRes.report.telemetryCoverage.pingPopulatedCount, 0);
        assert.equal(vaultRes.report.pendingIntegrations.liveTrafficHost.status, "BLOCKED_PENDING_LIVE_EVIDENCE");
      } finally {
        if (prevCommitEnv === undefined) delete process.env.RENDER_GIT_COMMIT;
        else process.env.RENDER_GIT_COMMIT = prevCommitEnv;
      }
    } finally {
      await new Promise((resolve) => srv.s.close(resolve));
    }
  } finally {
    globalThis.fetch = realFetch;
    if (prevMasterKey === undefined) delete process.env.CLOUD_CONNECT_MASTER_KEY;
    else process.env.CLOUD_CONNECT_MASTER_KEY = prevMasterKey;
  }
});


