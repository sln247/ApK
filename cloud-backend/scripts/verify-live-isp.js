#!/usr/bin/env node
/**
 * Read-only Live ISP Panel Integration Probe (Zero-PII Output).
 *
 * Uses the compiled IspPanelClient (`dist/panel/ispPanelClient.js`) strictly in read-only mode
 * to gather evidence for:
 *   1. Client Index subscriber count & pagination completeness
 *   2. Comparison against expected baseline (default: 52)
 *   3. Client Details field-presence coverage (keys & counts only — never values/PII)
 *   4. Client Monitor response shape, status distribution & completeness
 *
 * Deliberately does NOT contact or invent contracts for:
 *   - Billing / Billing List API (PENDING_LIVE_EVIDENCE)
 *   - SignalR event names / payloads (PENDING_LIVE_EVIDENCE)
 *   - livetraffic.ispdigital.cloud traffic data (BLOCKED_PENDING_LIVE_EVIDENCE)
 *   - Ping / RX / TX telemetry APIs (PENDING_LIVE_EVIDENCE)
 *
 * Required env vars:
 *   ISP_PANEL_URL       (https://...)
 *   ISP_PANEL_USERNAME
 *   ISP_PANEL_PASSWORD
 * Optional env vars:
 *   ISP_PANEL_API_KEY
 *   BASELINE_SUBSCRIBER_COUNT (default: 52)
 *   OUT_JSON                  (optional path to write sanitized JSON report)
 *
 * Exit codes:
 *   0 = probe completed and baseline matched with complete client & monitoring snapshots
 *   1 = probe executed but returned incomplete/mismatch/error diagnostics
 *   2 = required live credentials are not configured (no network call made)
 */
"use strict";

const fs = require("node:fs");
const path = require("node:path");

const { assertSafePanelUrl } = require("../dist/crypto/vault");
const { IspPanelClient, classifyMonitoringStatus } = require("../dist/panel/ispPanelClient");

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

function buildPendingIntegrations() {
  return {
    billingApi: {
      status: "PENDING_LIVE_EVIDENCE",
      probed: false,
      note: "Endpoint contracts and schemas are not yet verified from authorized live captures.",
    },
    signalR: {
      status: "PENDING_LIVE_EVIDENCE",
      probed: false,
      note: "Hub negotiation URL, event names, and payload schemas are awaiting live capture.",
    },
    liveTrafficHost: {
      host: "livetraffic.ispdigital.cloud",
      status: "BLOCKED_PENDING_LIVE_EVIDENCE",
      probed: false,
      note: "Explicitly not contacted; awaiting authorized capture and contract verification.",
    },
    pingRxTxSource: {
      status: "PENDING_LIVE_EVIDENCE",
      probed: false,
      note: "No Ping/RX/TX endpoint invented. Only monitoring status fields observed from MacResellerMonitorAjax are reported.",
    },
  };
}

async function runLiveProbe(env = process.env) {
  const panelUrl = String(env.ISP_PANEL_URL || "").trim();
  const username = String(env.ISP_PANEL_USERNAME || "").trim();
  const password = String(env.ISP_PANEL_PASSWORD || "");
  const apiKey = String(env.ISP_PANEL_API_KEY || "").trim();
  const parsedBaseline = Number.parseInt(String(env.BASELINE_SUBSCRIBER_COUNT || "52"), 10);
  const baselineCount = Number.isFinite(parsedBaseline) && parsedBaseline >= 0 ? parsedBaseline : 52;

  if (!panelUrl || !username || !password) {
    return {
      exitCode: 2,
      report: {
        ok: false,
        status: "MISSING_LIVE_CREDENTIALS",
        checkedAtIso: new Date().toISOString(),
        requiredEnvVars: ["ISP_PANEL_URL", "ISP_PANEL_USERNAME", "ISP_PANEL_PASSWORD"],
        optionalEnvVars: ["ISP_PANEL_API_KEY", "BASELINE_SUBSCRIBER_COUNT", "OUT_JSON"],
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
    const snapshot = await client.fetchFullSnapshot({
      panelUrl,
      username,
      password,
      ...(apiKey ? { apiKey } : {}),
    });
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

    const subscriberCount = Array.isArray(snapshot.subscribers) ? snapshot.subscribers.length : 0;
    const totalMonitored = onlineCount + offlineCount + unknownCount;
    const unmonitoredCount = Math.max(0, subscriberCount - totalMonitored);
    const matchesBaseline = subscriberCount === baselineCount;
    const clientComplete = snapshot.clientListComplete !== false;
    const monitoringComplete = snapshot.monitoringComplete !== false;
    const ok = matchesBaseline && clientComplete && monitoringComplete;

    return {
      exitCode: ok ? 0 : 1,
      report: {
        ok,
        status: ok ? "LIVE_SNAPSHOT_VERIFIED" : "LIVE_SNAPSHOT_INCOMPLETE_OR_MISMATCH",
        checkedAtIso: new Date().toISOString(),
        durationMs: Date.now() - startedAtMs,
        panelHost: normalizedHost,
        clientIndex: {
          subscriberCount,
          baselineCount,
          deltaFromBaseline: subscriberCount - baselineCount,
          matchesBaseline,
          clientListComplete: clientComplete,
          clientListError: snapshot.clientListError || "",
          diagnostics: snapshot.clientDiagnostics || null,
        },
        clientDetailsMapping: summarizeFieldCoverage(
          snapshot.subscribers || [],
          TRACKED_SUBSCRIBER_FIELDS
        ),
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
        onlineOfflineSource: {
          source: "MacResellerMonitorAjax (exact status classification only; Offline != Total - Online)",
          pingRxTxStatus: "PENDING_LIVE_EVIDENCE",
        },
        pendingIntegrations: buildPendingIntegrations(),
      },
    };
  } catch (err) {
    return {
      exitCode: 1,
      report: {
        ok: false,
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

module.exports = { runLiveProbe, summarizeFieldCoverage, buildPendingIntegrations };
