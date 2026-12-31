"use strict";

/**
 * Automated Regression Tests for:
 *  - GitHub Actions release & deploy approval controls (no auto-release or auto-deploy on push to main)
 *  - Scheduler overlap prevention (Firebase scheduledCloudSync fail-safe disabled unless explicitly opted in)
 */

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const {
  isBackgroundSchedulerEnabled,
  isFirebaseSchedulerEnabled,
} = require("../dist/sync/syncEngine");

const REPO_ROOT = path.resolve(__dirname, "../..");

test("Policy: release-apps.yml never auto-releases on push to main/master and requires confirm_release=true", () => {
  const wf = fs.readFileSync(path.join(REPO_ROOT, ".github/workflows/release-apps.yml"), "utf8");
  assert.equal(/^\s*push:/m.test(wf), false, "release-apps.yml must not trigger on push");
  assert.equal(/^\s*workflow_dispatch:/m.test(wf), true);
  assert.equal(/confirm_release:/.test(wf), true);
  assert.equal(/default:\s*false/.test(wf), true);
  const guards = wf.match(/inputs\.confirm_release\s*==\s*true/g) || [];
  assert.equal(guards.length >= 3, true, "All 3 coordinated release jobs must require confirm_release == true");
});

test("Policy: individual release workflows do not trigger on push to main/master branches", () => {
  for (const name of ["release-manager.yml", "release-care.yml"]) {
    const wf = fs.readFileSync(path.join(REPO_ROOT, ".github/workflows", name), "utf8");
    assert.equal(/branches:\s*\n\s*-\s*(?:main|master)/m.test(wf), false, `${name} must not trigger on push to main/master`);
  }
});

test("Policy: cloud-backend.yml does not auto-deploy on push and defaults workflow_dispatch deploy to false", () => {
  const wf = fs.readFileSync(path.join(REPO_ROOT, ".github/workflows/cloud-backend.yml"), "utf8");
  const deploySection = wf.slice(wf.indexOf("Deploy Firestore Rules & Verify Live Backend"));
  assert.equal(/github\.event_name\s*==\s*'push'/.test(deploySection), false, "Deploy step must not trigger on push");
  assert.equal(/github\.event_name\s*==\s*'workflow_dispatch'/.test(deploySection), true);
  assert.equal(/github\.event\.inputs\.deploy\s*==\s*'true'/.test(deploySection), true);
  const inputsSection = wf.slice(wf.indexOf("workflow_dispatch:"), wf.indexOf("concurrency:"));
  assert.equal(/deploy:[\s\S]*?default:\s*false/.test(inputsSection), true, "deploy input must default to false");
});

test("Policy: scheduler flags prevent accidental overlap between Render and Firebase scheduledCloudSync", () => {
  // Default safe posture: Render background scheduler ON, Firebase scheduledCloudSync OFF
  assert.equal(isBackgroundSchedulerEnabled({}), true);
  assert.equal(isBackgroundSchedulerEnabled({ ENABLE_BACKGROUND_SYNC_SCHEDULER: "false" }), false);
  assert.equal(isBackgroundSchedulerEnabled({ ENABLE_BACKGROUND_SYNC_SCHEDULER: "0" }), false);

  assert.equal(isFirebaseSchedulerEnabled({}), false);
  assert.equal(isFirebaseSchedulerEnabled({ ENABLE_FIREBASE_SCHEDULED_SYNC: "false" }), false);
  assert.equal(isFirebaseSchedulerEnabled({ ENABLE_FIREBASE_SCHEDULED_SYNC: "true" }), true);

  const fnSource = fs.readFileSync(path.join(REPO_ROOT, "cloud-backend/src/functions.ts"), "utf8");
  assert.equal(fnSource.includes("isFirebaseSchedulerEnabled"), true);
  const serverEntrySource = fs.readFileSync(path.join(REPO_ROOT, "cloud-backend/src/serverEntry.ts"), "utf8");
  assert.equal(serverEntrySource.includes("isBackgroundSchedulerEnabled"), true);
});

test("Policy: release publish metadata step never silently succeeds when CLOUD_CONNECT_CI_TOKEN is missing", () => {
  for (const name of ["release-manager.yml", "release-care.yml"]) {
    const wf = fs.readFileSync(path.join(REPO_ROOT, ".github/workflows", name), "utf8");
    const start = wf.indexOf("Publish Release Metadata to Central Update Server");
    assert.ok(start >= 0, `${name} must contain Publish Release Metadata step`);
    const section = wf.slice(start, wf.indexOf("Clean up temporary keystore", start));
    assert.equal(/Skipping central update server publish/.test(section), false, `${name} must not silently skip publish`);
    assert.equal(/exit 0/.test(section), false, `${name} must not exit 0 on missing token`);
    assert.equal(/::error::/.test(section) && /exit 1/.test(section), true, `${name} must fail with ::error:: and exit 1`);
    assert.equal(section.includes('"ok":true'), true, `${name} must verify ok:true in publish response`);
  }
});
