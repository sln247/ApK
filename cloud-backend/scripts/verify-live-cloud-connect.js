#!/usr/bin/env node
/**
 * Live Cloud Connect & APK-to-Backend Integration Verification Probe (Zero-PII / Zero-Secret Output).
 *
 * Verifies the live Cloud Connect production pipeline without opening the Android app:
 *   1. /health scheduler & vault readiness (cyclesRun, schedulerEnabled, vaultConfigured, lastSuccessAtMs)
 *   2. /v1/cloud/status authenticated lifecycle & vault cookie reuse state:
 *        - cloudConnectState, dataHealth, sessionState, hasEncryptedSession, lastSessionValidatedAtMs
 *   3. Optional initial panel connection (/v1/cloud/panels/connect) when CONNECT_PANEL=true and
 *      ISP_PANEL_URL + ISP_PANEL_USERNAME + ISP_PANEL_PASSWORD are provided via env
 *   4. Manual sync trigger (/v1/cloud/sync/trigger) + /v1/cloud/sync-logs check to prove
 *      session reuse and absence of login/sync loops
 *   5. Optional background scheduler window check (WAIT_FOR_NEXT_CYCLE_MS > 0) confirming
 *      scheduler cycles continue automatically when Android APK is completely closed
 *
 * Required env var:
 *   FIREBASE_ID_TOKEN         (Admin Firebase Auth ID token; never logged or stored)
 *
 * Optional env vars:
 *   CLOUD_CONNECT_BASE_URL    (default: https://rocket-isp-cloud-backend.onrender.com)
 *   CONNECT_PANEL             ("true" to invoke POST /v1/cloud/panels/connect before trigger checks)
 *   ISP_PANEL_URL             (required only when CONNECT_PANEL=true)
 *   ISP_PANEL_USERNAME        (required only when CONNECT_PANEL=true)
 *   ISP_PANEL_PASSWORD        (required only when CONNECT_PANEL=true)
 *   WAIT_FOR_NEXT_CYCLE_MS    (optional ms, e.g. 200000, to observe automatic background cycle)
 *   OUT_JSON                  (optional file path for sanitized JSON report)
 *
 * Exit codes:
 *   0 = Cloud Connect live status is CONNECTED + HEALTHY with vault session active
 *   1 = Probe executed but backend/panel reported DEGRADED, AUTH_REQUIRED, SESSION_EXPIRED, or error
 *   2 = Required FIREBASE_ID_TOKEN not set (zero authenticated requests made)
 */
"use strict";

const fs = require("node:fs");
const path = require("node:path");

const DEFAULT_BACKEND_URL = "https://rocket-isp-cloud-backend.onrender.com";

function validateBackendUrl(rawUrl) {
  const parsed = new URL(String(rawUrl || "").trim() || DEFAULT_BACKEND_URL);
  const hostLower = parsed.hostname.toLowerCase();
  const isLoopback = hostLower === "127.0.0.1" || hostLower === "localhost";
  if (parsed.protocol !== "https:" && !(parsed.protocol === "http:" && isLoopback)) {
    throw new Error(`Unsafe Cloud Connect backend URL protocol: ${parsed.protocol}`);
  }
  return `${parsed.protocol}//${parsed.host}`;
}

async function fetchJson(url, options = {}) {
  const res = await fetch(url, {
    ...options,
    headers: {
      Accept: "application/json",
      ...(options.headers || {}),
    },
  });
  const text = await res.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    json = null;
  }
  return { status: res.status, json, rawLength: text.length };
}

function summarizeHealth(healthJson) {
  const sync = (healthJson && healthJson.sync) || {};
  return {
    ok: Boolean(healthJson && healthJson.ok),
    status: String((healthJson && healthJson.status) || "unknown"),
    vaultConfigured: Boolean(healthJson && healthJson.vaultConfigured),
    region: String((healthJson && healthJson.region) || ""),
    databaseId: String((healthJson && healthJson.databaseId) || ""),
    sync: {
      status: String(sync.status || "NOT_STARTED"),
      schedulerEnabled: Boolean(sync.schedulerEnabled),
      inProgress: Boolean(sync.inProgress),
      cyclesRun: Number(sync.cyclesRun || 0),
      lastCycleStartedAtMs: Number(sync.lastCycleStartedAtMs || 0),
      lastCycleFinishedAtMs: Number(sync.lastCycleFinishedAtMs || 0),
      lastSuccessAtMs: Number(sync.lastSuccessAtMs || 0),
      lastAccountsAttempted: Number(sync.lastAccountsAttempted || 0),
      lastAccountsSucceeded: Number(sync.lastAccountsSucceeded || 0),
      consecutiveFailedCycles: Number(sync.consecutiveFailedCycles || 0),
      consecutiveLockErrors: Number(sync.consecutiveLockErrors || 0),
      lastSkipReason: String(sync.lastSkipReason || ""),
      lastError: String(sync.lastError || ""),
    },
  };
}

function summarizeCloudStatus(statusJson) {
  if (!statusJson || typeof statusJson !== "object") return null;
  const activePanel = statusJson.activePanel || null;
  return {
    ok: Boolean(statusJson.ok),
    role: String(statusJson.role || ""),
    adminAuthorized: Boolean(statusJson.adminAuthorized),
    activePanelId: String(statusJson.activePanelId || ""),
    cloudConnectState: String(statusJson.cloudConnectState || "NOT_CONNECTED"),
    cloudConnectStateLabel: String(statusJson.cloudConnectStateLabel || ""),
    dataHealth: String(statusJson.dataHealth || "UNAUTHENTICATED"),
    sessionState: String(statusJson.sessionState || "NONE"),
    sessionExpired: Boolean(statusJson.sessionExpired),
    hasEncryptedSession: Boolean(statusJson.hasEncryptedSession),
    lastSessionValidatedAtMs: Number(statusJson.lastSessionValidatedAtMs || 0),
    connectionStatus: String(statusJson.connectionStatus || ""),
    syncStatus: String(statusJson.syncStatus || ""),
    lastSyncStatus: String(statusJson.lastSyncStatus || ""),
    lastSyncAtMs: Number(statusJson.lastSyncAtMs || 0),
    monitoringComplete: Boolean(statusJson.monitoringComplete),
    isStale: Boolean(statusJson.isStale),
    monitoringFreshness: String(statusJson.monitoringFreshness || ""),
    syncErrorMessage: String(statusJson.syncErrorMessage || ""),
    activePanelCounts: activePanel
      ? {
          subscriberCount: Number(activePanel.subscriberCount || 0),
          onlineCount: Number(activePanel.onlineCount || 0),
          offlineCount: Number(activePanel.offlineCount || 0),
          unknownCount: Number(activePanel.unknownCount || 0),
          totalMonitored: Number(activePanel.totalMonitored || 0),
          unmonitoredCount: Number(activePanel.unmonitoredCount || 0),
          monitoringPagesFetched: Number(
            (activePanel.snapshotDiagnostics && activePanel.snapshotDiagnostics.monitoringPagesFetched) || 0
          ),
          clientPagesFetched: Number(
            (activePanel.snapshotDiagnostics && activePanel.snapshotDiagnostics.pagesFetched) || 0
          ),
        }
      : null,
  };
}

async function runLiveCloudConnectProbe(env = process.env) {
  const idToken = String(env.FIREBASE_ID_TOKEN || "").trim();
  if (!idToken) {
    return {
      exitCode: 2,
      report: {
        ok: false,
        status: "MISSING_ADMIN_ID_TOKEN",
        checkedAtIso: new Date().toISOString(),
        requiredEnvVars: ["FIREBASE_ID_TOKEN"],
        optionalEnvVars: [
          "CLOUD_CONNECT_BASE_URL",
          "CONNECT_PANEL",
          "ISP_PANEL_URL",
          "ISP_PANEL_USERNAME",
          "ISP_PANEL_PASSWORD",
          "WAIT_FOR_NEXT_CYCLE_MS",
          "OUT_JSON",
        ],
        message: "Admin FIREBASE_ID_TOKEN not provided; zero authenticated requests were made.",
      },
    };
  }

  let baseUrl;
  try {
    baseUrl = validateBackendUrl(env.CLOUD_CONNECT_BASE_URL);
  } catch (err) {
    return {
      exitCode: 1,
      report: {
        ok: false,
        status: "INVALID_BACKEND_URL",
        checkedAtIso: new Date().toISOString(),
        error: err instanceof Error ? err.message : "Invalid backend URL.",
      },
    };
  }

  const authHeaders = {
    Authorization: `Bearer ${idToken}`,
    "Content-Type": "application/json",
  };

  try {
    const initialHealth = await fetchJson(`${baseUrl}/health`);
    const healthSummaryBefore = summarizeHealth(initialHealth.json);

    let connectResult = null;
    if (String(env.CONNECT_PANEL || "").trim().toLowerCase() === "true") {
      const panelUrl = String(env.ISP_PANEL_URL || "").trim();
      const panelUsername = String(env.ISP_PANEL_USERNAME || "").trim();
      const panelPassword = String(env.ISP_PANEL_PASSWORD || "");
      if (!panelUrl || !panelUsername || !panelPassword) {
        return {
          exitCode: 2,
          report: {
            ok: false,
            status: "MISSING_PANEL_CREDENTIALS_FOR_CONNECT",
            checkedAtIso: new Date().toISOString(),
            backendUrl: baseUrl,
            requiredEnvVars: ["ISP_PANEL_URL", "ISP_PANEL_USERNAME", "ISP_PANEL_PASSWORD"],
            message: "CONNECT_PANEL=true requested without ISP_PANEL_URL/USERNAME/PASSWORD.",
          },
        };
      }
      const cRes = await fetchJson(`${baseUrl}/v1/cloud/panels/connect`, {
        method: "POST",
        headers: authHeaders,
        body: JSON.stringify({
          panelName: "Live ISP Panel",
          panelUrl,
          panelUsername,
          panelPassword,
        }),
      });
      connectResult = {
        httpStatus: cRes.status,
        ok: Boolean(cRes.json && cRes.json.ok),
        cloudConnectState: String((cRes.json && cRes.json.cloudConnectState) || ""),
        dataHealth: String((cRes.json && cRes.json.dataHealth) || ""),
        syncedCount: Number((cRes.json && cRes.json.syncedCount) || 0),
        onlineCount: Number((cRes.json && cRes.json.onlineCount) || 0),
        offlineCount: Number((cRes.json && cRes.json.offlineCount) || 0),
        unknownCount: Number((cRes.json && cRes.json.unknownCount) || 0),
        error: String((cRes.json && cRes.json.error) || ""),
      };
    }

    const statusRes = await fetchJson(`${baseUrl}/v1/cloud/status`, {
      headers: { Authorization: `Bearer ${idToken}` },
    });
    if (statusRes.status !== 200 || !statusRes.json) {
      return {
        exitCode: 1,
        report: {
          ok: false,
          status: "STATUS_REQUEST_FAILED",
          checkedAtIso: new Date().toISOString(),
          backendUrl: baseUrl,
          httpStatus: statusRes.status,
          healthBefore: healthSummaryBefore,
          connectResult,
          error: String((statusRes.json && statusRes.json.error) || `HTTP ${statusRes.status}`),
        },
      };
    }

    const statusBeforeTrigger = summarizeCloudStatus(statusRes.json);
    let triggerResult = null;
    if (
      statusBeforeTrigger &&
      statusBeforeTrigger.activePanelId &&
      statusBeforeTrigger.cloudConnectState !== "AUTH_REQUIRED" &&
      statusBeforeTrigger.cloudConnectState !== "SESSION_EXPIRED" &&
      statusBeforeTrigger.cloudConnectState !== "NOT_CONNECTED"
    ) {
      const trigRes = await fetchJson(`${baseUrl}/v1/cloud/sync/trigger`, {
        method: "POST",
        headers: authHeaders,
        body: JSON.stringify({ panelId: statusBeforeTrigger.activePanelId }),
      });
      triggerResult = {
        httpStatus: trigRes.status,
        ok: Boolean(trigRes.json && trigRes.json.ok),
        cloudConnectState: String((trigRes.json && trigRes.json.cloudConnectState) || ""),
        dataHealth: String((trigRes.json && trigRes.json.dataHealth) || ""),
        monitoringComplete: Boolean(trigRes.json && trigRes.json.monitoringComplete),
        syncedCount: Number((trigRes.json && trigRes.json.syncedCount) || 0),
        onlineCount: Number((trigRes.json && trigRes.json.onlineCount) || 0),
        offlineCount: Number((trigRes.json && trigRes.json.offlineCount) || 0),
        unknownCount: Number((trigRes.json && trigRes.json.unknownCount) || 0),
        error: String((trigRes.json && trigRes.json.error) || ""),
      };
    }

    const waitMsRaw = Number.parseInt(String(env.WAIT_FOR_NEXT_CYCLE_MS || "0"), 10);
    const waitMs = Number.isFinite(waitMsRaw) && waitMsRaw > 0 ? Math.min(waitMsRaw, 300_000) : 0;
    if (waitMs > 0) {
      await new Promise((resolve) => setTimeout(resolve, waitMs));
    }

    const statusAfterRes = await fetchJson(`${baseUrl}/v1/cloud/status`, {
      headers: { Authorization: `Bearer ${idToken}` },
    });
    const statusAfter = summarizeCloudStatus(statusAfterRes.json);
    const healthAfter = summarizeHealth((await fetchJson(`${baseUrl}/health`)).json);

    const logsRes = await fetchJson(`${baseUrl}/v1/cloud/sync-logs?limit=5`, {
      headers: { Authorization: `Bearer ${idToken}` },
    });
    const recentLogs =
      logsRes.status === 200 && logsRes.json && Array.isArray(logsRes.json.logs)
        ? logsRes.json.logs.map((l) => ({
            eventType: String(l.eventType || ""),
            status: String(l.status || ""),
            syncedCount: Number(l.syncedCount || 0),
            monitoringComplete: Boolean(l.monitoringComplete),
            source: String(l.source || ""),
            timestampMs: Number(l.timestampMs || 0),
          }))
        : [];

    const healthy = Boolean(
      statusAfter &&
        statusAfter.cloudConnectState === "CONNECTED" &&
        statusAfter.dataHealth === "HEALTHY" &&
        statusAfter.sessionState === "ACTIVE" &&
        statusAfter.hasEncryptedSession === true &&
        statusAfter.monitoringComplete === true
    );

    return {
      exitCode: healthy ? 0 : 1,
      report: {
        ok: healthy,
        status: healthy ? "LIVE_CLOUD_CONNECT_HEALTHY" : "LIVE_CLOUD_CONNECT_NOT_HEALTHY",
        checkedAtIso: new Date().toISOString(),
        backendUrl: baseUrl,
        healthBefore: healthSummaryBefore,
        connectResult,
        statusBeforeTrigger,
        triggerResult,
        statusAfter,
        healthAfter,
        schedulerCyclesObservedDelta: healthAfter.sync.cyclesRun - healthSummaryBefore.sync.cyclesRun,
        recentLogs,
      },
    };
  } catch (err) {
    return {
      exitCode: 1,
      report: {
        ok: false,
        status: "LIVE_CLOUD_CONNECT_PROBE_ERROR",
        checkedAtIso: new Date().toISOString(),
        backendUrl: baseUrl,
        error: err instanceof Error ? err.message : "Probe request failed.",
      },
    };
  }
}

async function main() {
  const { exitCode, report } = await runLiveCloudConnectProbe(process.env);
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

module.exports = { runLiveCloudConnectProbe, validateBackendUrl, summarizeHealth, summarizeCloudStatus };
