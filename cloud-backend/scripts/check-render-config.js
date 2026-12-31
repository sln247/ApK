#!/usr/bin/env node
/**
 * Validates Render & Firebase deployment configuration against cloud-backend source code.
 * Read-only — never modifies services or reads secret values.
 */
"use strict";

const fs = require("node:fs");
const path = require("node:path");

const BACKEND_DIR = path.resolve(__dirname, "..");
const REPO_ROOT = path.resolve(BACKEND_DIR, "..");

const EXPECTED_PROJECT_ID = "gen-lang-client-0311178457";
const EXPECTED_DATABASE_ID = "ai-studio-android-rocketis-72e6d9ff-5bf5-48e3-964a-c148e6508971";

function collectSourceFiles(dir) {
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) results.push(...collectSourceFiles(full));
    else if (entry.name.endsWith(".ts")) results.push(full);
  }
  return results;
}

function collectEnvKeysFromSource() {
  const keys = new Set();
  const srcFiles = collectSourceFiles(path.join(BACKEND_DIR, "src"));
  const directRe = /process\.env\.([A-Z][A-Z0-9_]*)/g;
  const pickParamRe = /pickParam\([^,]+,\s*"([A-Z][A-Z0-9_]*)"/g;
  for (const file of srcFiles) {
    const text = fs.readFileSync(file, "utf8");
    for (const m of text.matchAll(directRe)) {
      keys.add(m[1]);
    }
    for (const m of text.matchAll(pickParamRe)) {
      keys.add(m[1]);
    }
  }
  return keys;
}

function main() {
  const errors = [];
  const warnings = [];

  const renderPath = path.join(REPO_ROOT, "render.yaml");
  const envExamplePath = path.join(BACKEND_DIR, ".env.example");
  const pkgPath = path.join(BACKEND_DIR, "package.json");
  const firebaseJsonPath = path.join(REPO_ROOT, "firebase.json");
  const firebasercPath = path.join(REPO_ROOT, ".firebaserc");
  const serverEntryPath = path.join(BACKEND_DIR, "dist", "serverEntry.js");

  for (const required of [renderPath, envExamplePath, pkgPath, firebaseJsonPath, firebasercPath, serverEntryPath]) {
    if (!fs.existsSync(required)) {
      errors.push(`Missing required file: ${path.relative(REPO_ROOT, required)}`);
    }
  }
  if (errors.length > 0) {
    console.log(JSON.stringify({ ok: false, errors, warnings }, null, 2));
    process.exit(1);
  }

  const pkg = JSON.parse(fs.readFileSync(pkgPath, "utf8"));
  const fb = JSON.parse(fs.readFileSync(firebaseJsonPath, "utf8"));
  const rc = JSON.parse(fs.readFileSync(firebasercPath, "utf8"));
  const renderYaml = fs.readFileSync(renderPath, "utf8");
  const envExample = fs.readFileSync(envExamplePath, "utf8");

  if (!pkg.engines?.node || !pkg.engines.node.includes("20")) {
    errors.push(`package.json engines.node should target >=20 (got: ${pkg.engines?.node})`);
  }
  if (pkg.scripts?.start !== "node dist/serverEntry.js") {
    errors.push(`Unexpected start script: ${pkg.scripts?.start}`);
  }
  if (rc.projects?.default !== EXPECTED_PROJECT_ID) {
    errors.push(`.firebaserc project mismatch: ${rc.projects?.default}`);
  }
  if (!fb.firestore?.length || fb.firestore[0].database !== EXPECTED_DATABASE_ID) {
    errors.push("firebase.json firestore database ID mismatch.");
  }

  for (const expectedLine of [
    "rootDir: cloud-backend",
    "healthCheckPath: /health",
    "autoDeploy: false",
    "buildCommand: npm ci && npm run build",
    "startCommand: npm start",
  ]) {
    if (!renderYaml.includes(expectedLine)) {
      errors.push(`render.yaml missing expected setting: ${expectedLine}`);
    }
  }

  const sourceEnvKeys = collectEnvKeysFromSource();
  // Runtime-injected Firebase/GCP/Render variables do not require manual .env entries
  const ignoredRuntimeKeys = new Set(["GCLOUD_PROJECT", "GOOGLE_CLOUD_PROJECT", "RENDER", "RENDER_GIT_COMMIT"]);
  const missingInEnvExample = [];
  const missingInRenderYaml = [];

  for (const key of Array.from(sourceEnvKeys).sort()) {
    if (ignoredRuntimeKeys.has(key)) continue;
    const envRe = new RegExp(`^#?\\s*${key}=`, "m");
    if (!envRe.test(envExample)) missingInEnvExample.push(key);
    const renderRe = new RegExp(`- key: ${key}\\b`);
    if (!renderRe.test(renderYaml)) missingInRenderYaml.push(key);
  }

  if (missingInEnvExample.length > 0) {
    errors.push(`Env vars used in src/ missing from cloud-backend/.env.example: ${missingInEnvExample.join(", ")}`);
  }
  if (missingInRenderYaml.length > 0) {
    errors.push(`Env vars used in src/ missing from render.yaml: ${missingInRenderYaml.join(", ")}`);
  }

  if (!renderYaml.includes("key: FIREBASE_SERVICE_ACCOUNT")) {
    errors.push("render.yaml must declare FIREBASE_SERVICE_ACCOUNT (Render lacks GCP ADC).");
  }

  // Ensure no accidental secret values committed in render.yaml or .env.example
  for (const [label, content] of [
    ["cloud-backend/.env.example", envExample],
    ["render.yaml", renderYaml],
  ]) {
    if (/BEGIN PRIVATE KEY|AIza[0-9A-Za-z_-]{20,}/.test(content)) {
      errors.push(`Potential secret material detected in ${label}.`);
    }
  }

  const result = {
    ok: errors.length === 0,
    firebaseProjectId: rc.projects?.default,
    firestoreDatabaseId: fb.firestore?.[0]?.database,
    nodeEngine: pkg.engines?.node,
    documentedEnvKeys: Array.from(sourceEnvKeys).filter((k) => !ignoredRuntimeKeys.has(k)).sort(),
    errors,
    warnings,
  };
  console.log(JSON.stringify(result, null, 2));
  process.exit(result.ok ? 0 : 1);
}

main();
