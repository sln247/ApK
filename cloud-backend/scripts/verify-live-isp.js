#!/usr/bin/env node
/**
 * Read-only Live ISP Panel & Cloud Connect Verification Probe (Zero-PII / Zero-Secret Output).
 *
 * Supports two modes:
 *   1. Direct ISP Panel Mode (`ISP_PANEL_URL`, `ISP_PANEL_USERNAME`, `ISP_PANEL_PASSWORD`):
 *      - Fetches Client Index + Monitoring snapshot via compiled `IspPanelClient`.
 *      - Tests cold-instance session cookie reuse (`allowAutoReLogin: false`) to prove
 *        no duplicate login is required while session cookies stay valid.
 *      - Reports dynamic subscriber count (plus optional baseline delta), unmonitored gap
 *        breakdown by ACTIVE/DUE/SUSPENDED/UNKNOWN, telemetry coverage (Ping/RX/TX),
 *        billing column coverage, and passive HTML endpoint discovery.
 *   2. Cloud Connect Vault Mode (`FIREBASE_ID_TOKEN`, optional `CLOUD_CONNECT_BASE_URL`):
 *      - Inspects `/health`, `/v1/cloud/status`, and `/v1/cloud/sync-logs` (and optionally
 *        `POST /v1/cloud/sync/trigger` when `TRIGGER_SYNC=true`) using the existing server
 *        vault session—without requiring plaintext ISP credentials in env.
 *
 * Deliberately does NOT contact or invent contracts for:
 *   - Billing / Billing List API (PENDING_LIVE_EVIDENCE unless live captures verify it)
 *   - SignalR event names / payloads (PENDING_LIVE_EVIDENCE)
 *   - livetraffic.ispdigital.cloud traffic data (BLOCKED_PENDING_LIVE_EVIDENCE)
 *   - Standalone Ping / RX / TX action APIs (PENDING_LIVE_EVIDENCE)
 *
 * Exit codes:
 *   0 = probe completed cleanly with complete client & monitoring snapshots
 *   1 = probe executed but returned incomplete/mismatch/error diagnostics
 *   2 = neither live ISP credentials nor FIREBASE_ID_TOKEN were provided (zero requests made)
 */
"use strict";

const fs = require("node:fs");
const path = require("node:path");

const { assertSafePanelUrl } = require("../dist/crypto/vault");
const {
  IspPanelClient,
  classifyMonitoringStatus,
  reconcileSubscribersAndMonitoring,
} = require("../dist/panel/ispPanelClient");

const DEFAULT_BACKEND_URL = "https://rocket-isp-cloud-backend.onrender.com";

const TRACKED_SUBSCRIBER_FIELDS = [
  "subscriberKey",
  "subscriberId",
  "clientCode",
  "panelCustomerId",
  "customerName",
  "phoneNumber",
  "packageName",
  "monthlyFeeBdt",
  "dueAmountBdt",
  "billingCycle",
  "connectionStatus",
  "rawPanelStatus",
  "zoneArea",
  "subZoneBox",
  "connectionType",
  "ipAddress",
  "macAddress",
  "connectionDate",
  "address",
];

const TRACKED_MONITORING_FIELDS = [
  "subscriberKey",
  "subscriberId",
  "activeOnline",
  "monitoringStatus",
  "liveIp",
  "uptime",
  "callerIdMac",
  "rxRate",
  "txRate",
  "rxTotal",
  "txTotal",
  "nasInterface",
  "pingDetails",
  "lastLinkUpOrDownTime",
  "lastLogOutTime",
  "serverId",
  "service",
  "profile",
  "observedAtMs",
];

const SAFE_STATUS_TOKENS = new Set([
  "online",
  "connected",
  "offline",
  "disconnected",
  "inactive",
  "disabled",
  "expired",
  "left",
  "suspended",
  "pending",
  "unknown",
  "",
]);

function isNonEmptyField(val) {
  if (val === undefined || val === null) return false;
  if (typeof val === "string") return val.trim().length > 0;
  if (typeof val === "number") return Number.isFinite(val);
  return true;
}

function summarizeFieldCoverage(records, trackedKeys) {
  const counts = {};
  for (const key of trackedKeys) {
    counts[key] = 0;
  }
  const observedKeys = new Set();
  for (const rec of records) {
    if (!rec || typeof rec !== "object") continue;
    for (const k of Object.keys(rec)) {
      observedKeys.add(k);
    }
    for (const key of trackedKeys) {
      if (isNonEmptyField(rec[key])) {
        counts[key] += 1;
      }
    }
  }
  return {
    totalRecords: records.length,
    observedSchemaKeys: Array.from(observedKeys).sort(),
    populatedFieldCounts: counts,
  };
}

function buildPendingIntegrations(endpointDiscovery = null) {
  return {
    billingApi: {
      status: "PENDING_LIVE_EVIDENCE",
      probed: false,
      discoveredPaths: endpointDiscovery?.billingPathsDetected || [],
      note: "Endpoint contracts and schemas are not yet verified from authorized live captures.",
    },
    signalR: {
      status: "PENDING_LIVE_EVIDENCE",
      probed: false,
      signalRScriptDetected: Boolean(endpointDiscovery?.signalRDetected),
      discoveredHubPaths: endpointDiscovery?.signalRHubPaths || [],
      note: "Hub negotiation URL, event names, and payload schemas are awaiting live capture.",
    },
    liveTrafficHost: {
      host: "livetraffic.ispdigital.cloud",
      status: "BLOCKED_PENDING_LIVE_EVIDENCE",
      probed: false,
      referencedInPanelHtml: Boolean(endpointDiscovery?.liveTrafficHostReferenced),
      note: "Explicitly not contacted; awaiting authorized capture and contract verification.",
    },
    pingRxTxSource: {
      status: "PENDING_LIVE_EVIDENCE",
      probed: false,
      pingActionTemplates: endpointDiscovery?.pingActionTemplates || [],
      trafficActionTemplates: endpointDiscovery?.trafficActionTemplates || [],
      note: "No Ping/RX/TX action endpoint invented. Only table/AJAX fields observed from MacResellerMonitorAjax are reported.",
    },
  };
}

function validateCloudConnectBackendUrl(rawUrl) {
  const parsed = new URL(String(rawUrl || "").trim() || DEFAULT_BACKEND_URL);
  const hostLower = parsed.hostname.toLowerCase();
  const isLoopback = hostLower === "127.0.0.1" || hostLower === "localhost";
  if (parsed.protocol !== "https:" && !(parsed.protocol === "http:" && isLoopback)) {
    throw new Error(`Unsafe Cloud Connect backend URL protocol: ${parsed.protocol}`);
  }
  return `${parsed.protocol}//${parsed.host}`;
}

async function runCloudConnectVaultProbe(env) {
  const token = String(env.FIREBASE_ID_TOKEN || "").trim();
  const startedAtMs = Date.now();
  let baseUrl = "";
  try {
    baseUrl = validateCloudConnectBackendUrl(env.CLOUD_CONNECT_BASE_URL || DEFAULT_BACKEND_URL);
  } catch (err) {
    return {
      exitCode: 1,
      report: {
        ok: false,
        mode: "CLOUD_CONNECT_VAULT",
        status: "INVALID_BACKEND_URL",
        checkedAtIso: new Date().toISOString(),
        error: err instanceof Error ? err.message : "Invalid Cloud Connect backend URL.",
        pendingIntegrations: buildPendingIntegrations(),
      },
    };
  }

  const headers = {
    Accept: "application/json",
    Authorization: `Bearer ${token}`,
  };
  const fetchJson = async (pathSuffix, method = "GET") => {
    const res = await fetch(`${baseUrl}${pathSuffix}`, { method, headers });
    const text = await res.text();
    let json = null;
    try {
      json = JSON.parse(text);
    } catch {
      json = null;
    }
    return { status: res.status, ok: res.ok, json };
  };

  try {
    const healthRes = await fetchJson("/health");
    const statusRes = await fetchJson("/v1/cloud/status");
    const logsRes = await fetchJson("/v1/cloud/sync-logs?limit=5");
    let triggerRes = null;
    if (String(env.TRIGGER_SYNC || "").trim().toLowerCase() === "true") {
      triggerRes = await fetchJson("/v1/cloud/sync/trigger", "POST");
    }

    const statusJson = statusRes.json || {};
    const activePanel = statusJson.activePanel || null;
    const endpointDiscovery =
      triggerRes?.json?.snapshotDiagnostics?.endpointDiscovery ||
      statusJson.endpointDiscovery ||
      activePanel?.snapshotDiagnostics?.endpointDiscovery ||
      null;
    const monitoringDiag =
      triggerRes?.json?.snapshotDiagnostics?.monitoringDiagnostics ||
      statusJson.monitoringDiagnostics ||
      activePanel?.snapshotDiagnostics?.monitoringDiagnostics ||
      null;
    const healthy =
      Boolean(healthRes.ok && statusRes.ok) &&
      statusJson.cloudConnectState === "CONNECTED" &&
      statusJson.dataHealth === "HEALTHY";

    const subscriberCount = Number(activePanel?.subscriberCount || 0);
    return {
      exitCode: healthy ? 0 : 1,
      report: {
        ok: healthy,
        mode: "CLOUD_CONNECT_VAULT",
        status: healthy ? "CLOUD_CONNECT_VAULT_VERIFIED" : "CLOUD_CONNECT_DEGRADED_OR_AUTH_REQUIRED",
        checkedAtIso: new Date().toISOString(),
        durationMs: Date.now() - startedAtMs,
        backendHost: new URL(baseUrl).host,
        healthCommitSha: String(healthRes.json?.commitSha || ""),
        health: healthRes.json?.sync || null,
        lifecycle: {
          cloudConnectState: statusJson.cloudConnectState || "",
          dataHealth: statusJson.dataHealth || "",
          sessionState: statusJson.sessionState || "",
          hasEncryptedSession: Boolean(statusJson.hasEncryptedSession),
          lastSessionValidatedAtMs: Number(statusJson.lastSessionValidatedAtMs || 0),
          lastSyncAtMs: Number(statusJson.lastSyncAtMs || 0),
          monitoringComplete: Boolean(statusJson.monitoringComplete),
        },
        clientIndex: activePanel
          ? {
              subscriberCount,
              onlineCount: Number(activePanel.onlineCount || 0),
              offlineCount: Number(activePanel.offlineCount || 0),
              unknownCount: Number(activePanel.unknownCount || 0),
              totalMonitored: Number(activePanel.totalMonitored || 0),
              unmonitoredCount: Number(activePanel.unmonitoredCount || 0),
              diagnostics: activePanel.snapshotDiagnostics || null,
            }
          : null,
        monitoringCoverageGap: monitoringDiag
          ? {
              subscriberCount,
              monitoringComplete:
                monitoringDiag.monitoringComplete !== undefined
                  ? Boolean(monitoringDiag.monitoringComplete)
                  : Boolean(statusJson.monitoringComplete),
              ...monitoringDiag,
              unmonitoredSubscribersCount: Number(
                monitoringDiag.unmonitoredSubscribersCount ?? activePanel?.unmonitoredCount ?? 0
              ),
            }
          : null,
        telemetryCoverage: monitoringDiag
          ? {
              pingPopulatedCount: Number(monitoringDiag.pingPopulatedCount || 0),
              rxRatePopulatedCount: Number(monitoringDiag.rxRatePopulatedCount || 0),
              txRatePopulatedCount: Number(monitoringDiag.txRatePopulatedCount || 0),
              rxTotalPopulatedCount: Number(monitoringDiag.rxTotalPopulatedCount || 0),
              txTotalPopulatedCount: Number(monitoringDiag.txTotalPopulatedCount || 0),
            }
          : null,
        endpointDiscovery,
        recentLogsCount: Array.isArray(logsRes.json?.logs) ? logsRes.json.logs.length : 0,
        syncTriggered: Boolean(triggerRes),
        triggerOk: triggerRes ? triggerRes.ok : null,
        pendingIntegrations: buildPendingIntegrations(endpointDiscovery),
      },
    };
  } catch (err) {
    return {
      exitCode: 1,
      report: {
        ok: false,
        mode: "CLOUD_CONNECT_VAULT",
        status: "CLOUD_CONNECT_PROBE_FAILED",
        checkedAtIso: new Date().toISOString(),
        durationMs: Date.now() - startedAtMs,
        error: err instanceof Error ? err.message : "Cloud Connect probe failed.",
        pendingIntegrations: buildPendingIntegrations(),
      },
    };
  }
}

async function runLiveProbe(env = process.env) {
  const panelUrl = String(env.ISP_PANEL_URL || "").trim();
  const username = String(env.ISP_PANEL_USERNAME || "").trim();
  const password = String(env.ISP_PANEL_PASSWORD || "");
  const apiKey = String(env.ISP_PANEL_API_KEY || "").trim();
  const firebaseIdToken = String(env.FIREBASE_ID_TOKEN || "").trim();
  const preferVaultMode =
    String(env.PROBE_MODE || "").trim().toUpperCase() === "CLOUD_CONNECT" ||
    (!panelUrl && !username && !password && Boolean(firebaseIdToken));

  if (preferVaultMode && firebaseIdToken) {
    return runCloudConnectVaultProbe(env);
  }

  const hasExplicitBaseline = String(env.BASELINE_SUBSCRIBER_COUNT ?? "").trim().length > 0;
  const parsedBaseline = Number.parseInt(String(env.BASELINE_SUBSCRIBER_COUNT || "52"), 10);
  const baselineCount = Number.isFinite(parsedBaseline) && parsedBaseline >= 0 ? parsedBaseline : 52;
  const strictBaselineMatch =
    hasExplicitBaseline ||
    String(env.STRICT_BASELINE_MATCH || "").trim().toLowerCase() === "true";

  if (!panelUrl || !username || !password) {
    return {
      exitCode: 2,
      report: {
        ok: false,
        status: "MISSING_LIVE_CREDENTIALS",
        checkedAtIso: new Date().toISOString(),
        requiredEnvVars: [
          "Either (ISP_PANEL_URL, ISP_PANEL_USERNAME, ISP_PANEL_PASSWORD) OR FIREBASE_ID_TOKEN",
        ],
        optionalEnvVars: [
          "ISP_PANEL_API_KEY",
          "BASELINE_SUBSCRIBER_COUNT",
          "VERIFY_SESSION_REUSE",
          "CLOUD_CONNECT_BASE_URL",
          "TRIGGER_SYNC",
          "OUT_JSON",
        ],
        message: "Live ISP credentials not provided; zero network requests were made.",
        pendingIntegrations: buildPendingIntegrations(),
      },
    };
  }

  let normalizedHost = "";
  try {
    const parsedUrl = assertSafePanelUrl(panelUrl);
    normalizedHost = parsedUrl.host;
  } catch (err) {
    return {
      exitCode: 1,
      report: {
        ok: false,
        status: "INVALID_PANEL_URL",
        checkedAtIso: new Date().toISOString(),
        error: err instanceof Error ? err.message : "Panel URL rejected by safety policy.",
        pendingIntegrations: buildPendingIntegrations(),
      },
    };
  }

  const client = new IspPanelClient();
  const startedAtMs = Date.now();
  try {
    const creds = {
      panelUrl,
      username,
      password,
      ...(apiKey ? { apiKey } : {}),
    };
    const snapshot = await client.fetchFullSnapshot(creds);

    // Optional cold-instance cookie reuse verification (enabled by default unless VERIFY_SESSION_REUSE=false)
    let sessionReuse = {
      checked: false,
      verified: false,
      cookieNamesCount: snapshot.sessionSnapshot?.cookieNames?.length || 0,
      reLoginAvoided: false,
      reusedSubscriberCount: 0,
      reusedMonitoringComplete: false,
      error: "",
    };
    if (
      String(env.VERIFY_SESSION_REUSE || "true").trim().toLowerCase() !== "false" &&
      snapshot.sessionSnapshot
    ) {
      sessionReuse.checked = true;
      try {
        const coldClient = new IspPanelClient();
        const reusedSnap = await coldClient.fetchFullSnapshot(creds, {
          persistedSession: snapshot.sessionSnapshot,
          allowAutoReLogin: false,
        });
        sessionReuse.reLoginAvoided = true;
        sessionReuse.reusedSubscriberCount = Array.isArray(reusedSnap.subscribers)
          ? reusedSnap.subscribers.length
          : 0;
        sessionReuse.reusedMonitoringComplete = reusedSnap.monitoringComplete !== false;
        sessionReuse.verified =
          reusedSnap.clientListComplete !== false &&
          sessionReuse.reusedMonitoringComplete &&
          sessionReuse.reusedSubscriberCount > 0;
      } catch (reuseErr) {
        sessionReuse.error =
          reuseErr instanceof Error ? reuseErr.message : "Session reuse check failed.";
      }
    }

    const reconciled = reconcileSubscribersAndMonitoring(
      snapshot.subscribers || [],
      snapshot.monitoringByKey || {},
      snapshot.monitoringDiagnostics
    );
    const monitoringRows = Object.values(snapshot.monitoringByKey || {});
    let onlineCount = 0;
    let offlineCount = 0;
    let unknownCount = 0;
    const statusDistribution = {};
    for (const row of monitoringRows) {
      const rawNorm = String(row.monitoringStatus || "")
        .trim()
        .toLowerCase()
        .replace(/\s+/g, " ");
      const bucket = SAFE_STATUS_TOKENS.has(rawNorm) ? rawNorm || "(empty)" : "OTHER";
      statusDistribution[bucket] = (statusDistribution[bucket] || 0) + 1;
      const cls = classifyMonitoringStatus(row.monitoringStatus || "");
      if (cls === "ONLINE") onlineCount += 1;
      else if (cls === "OFFLINE") offlineCount += 1;
      else unknownCount += 1;
    }

    const subscriberList = Array.isArray(snapshot.subscribers) ? snapshot.subscribers : [];
    const subscriberCount = subscriberList.length;
    const clientStatusDistribution = { ACTIVE: 0, DUE: 0, SUSPENDED: 0, UNKNOWN: 0 };
    let monthlyFeePopulatedCount = 0;
    let dueAmountPopulatedCount = 0;
    let billingCyclePopulatedCount = 0;
    for (const sub of subscriberList) {
      const st = sub.connectionStatus || "UNKNOWN";
      clientStatusDistribution[st] = (clientStatusDistribution[st] || 0) + 1;
      if (Number(sub.monthlyFeeBdt || 0) > 0) monthlyFeePopulatedCount += 1;
      if (Number(sub.dueAmountBdt || 0) > 0) dueAmountPopulatedCount += 1;
      if (String(sub.billingCycle || "").trim().length > 0) billingCyclePopulatedCount += 1;
    }

    const totalMonitored = onlineCount + offlineCount + unknownCount;
    const unmonitoredCount = reconciled.diagnostics.unmonitoredSubscribersCount;
    const matchesBaseline = subscriberCount === baselineCount;
    const clientComplete = snapshot.clientListComplete !== false && subscriberCount > 0;
    const monitoringComplete = snapshot.monitoringComplete !== false;
    const sessionReuseOk = !sessionReuse.checked || sessionReuse.verified;
    const ok =
      clientComplete &&
      monitoringComplete &&
      sessionReuseOk &&
      (!strictBaselineMatch || matchesBaseline);

    const monDiag = reconciled.diagnostics;
    const coveragePct =
      subscriberCount > 0
        ? Math.round((monDiag.matchedSubscribersCount / subscriberCount) * 1000) / 10
        : 0;

    return {
      exitCode: ok ? 0 : 1,
      report: {
        ok,
        mode: "DIRECT_PANEL",
        status: ok ? "LIVE_SNAPSHOT_VERIFIED" : "LIVE_SNAPSHOT_INCOMPLETE_OR_MISMATCH",
        checkedAtIso: new Date().toISOString(),
        durationMs: Date.now() - startedAtMs,
        panelHost: normalizedHost,
        sessionReuse,
        clientIndex: {
          subscriberCount,
          baselineCount,
          deltaFromBaseline: subscriberCount - baselineCount,
          matchesBaseline,
          strictBaselineMatch,
          clientListComplete: clientComplete,
          clientListError: snapshot.clientListError || "",
          diagnostics: snapshot.clientDiagnostics || null,
        },
        clientDetailsMapping: summarizeFieldCoverage(subscriberList, TRACKED_SUBSCRIBER_FIELDS),
        clientMonitor: {
          monitoringComplete,
          monitoringPagesFetched: snapshot.monitoringPagesFetched || 0,
          monitoringError: snapshot.monitoringError || "",
          onlineCount,
          offlineCount,
          unknownCount,
          totalMonitored,
          unmonitoredCount,
          statusDistribution,
          fieldCoverage: summarizeFieldCoverage(monitoringRows, TRACKED_MONITORING_FIELDS),
        },
        monitoringCoverageGap: {
          subscriberCount,
          recordsTotal: monDiag.recordsTotal,
          rowsParsed: monDiag.rowsParsed,
          uniqueMonitored: monDiag.uniqueMonitored,
          rejectedRows: monDiag.rejectedRows,
          matchedSubscribersCount: monDiag.matchedSubscribersCount,
          matchedByAliasCount: monDiag.matchedByAliasCount,
          unmatchedMonitoringCount: monDiag.unmatchedMonitoringCount,
          unmonitoredSubscribersCount: monDiag.unmonitoredSubscribersCount,
          unmonitoredByConnectionStatus: monDiag.unmonitoredByConnectionStatus,
          monitoringCoveragePercent: coveragePct,
        },
        telemetryCoverage: {
          pingPopulatedCount: monDiag.pingPopulatedCount,
          rxRatePopulatedCount: monDiag.rxRatePopulatedCount,
          txRatePopulatedCount: monDiag.txRatePopulatedCount,
          rxTotalPopulatedCount: monDiag.rxTotalPopulatedCount,
          txTotalPopulatedCount: monDiag.txTotalPopulatedCount,
          liveIpPopulatedCount: monDiag.liveIpPopulatedCount,
          uptimePopulatedCount: monDiag.uptimePopulatedCount,
          callerIdMacPopulatedCount: monDiag.callerIdMacPopulatedCount,
        },
        billingCoverage: {
          monthlyFeePopulatedCount,
          dueAmountPopulatedCount,
          billingCyclePopulatedCount,
          clientStatusDistribution,
        },
        endpointDiscovery: snapshot.endpointDiscovery || null,
        onlineOfflineSource: {
          source: "MacResellerMonitorAjax (exact status classification only; Offline != Total - Online)",
          pingRxTxStatus: "PENDING_LIVE_EVIDENCE",
        },
        pendingIntegrations: buildPendingIntegrations(snapshot.endpointDiscovery || null),
      },
    };
  } catch (err) {
    return {
      exitCode: 1,
      report: {
        ok: false,
        mode: "DIRECT_PANEL",
        status: "LIVE_PROBE_FAILED",
        checkedAtIso: new Date().toISOString(),
        durationMs: Date.now() - startedAtMs,
        panelHost: normalizedHost,
        errorCode: err && typeof err === "object" && "code" in err ? String(err.code) : "UNKNOWN",
        failedStep:
          err && typeof err === "object" && "failedStep" in err ? String(err.failedStep) : "",
        error: err instanceof Error ? err.message : "Live probe failed.",
        pendingIntegrations: buildPendingIntegrations(),
      },
    };
  }
}

async function main() {
  const { exitCode, report } = await runLiveProbe(process.env);
  const json = JSON.stringify(report, null, 2);
  const outPath = String(process.env.OUT_JSON || "").trim();
  if (outPath) {
    fs.mkdirSync(path.dirname(path.resolve(outPath)), { recursive: true });
    fs.writeFileSync(path.resolve(outPath), json + "\n", "utf8");
  }
  console.log(json);
  process.exit(exitCode);
}

if (require.main === module) {
  main();
}

module.exports = {
  runLiveProbe,
  summarizeFieldCoverage,
  buildPendingIntegrations,
  validateCloudConnectBackendUrl,
};
