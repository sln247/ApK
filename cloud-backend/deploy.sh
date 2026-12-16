#!/usr/bin/env bash
set -euo pipefail

PROJECT_ID="${FIREBASE_PROJECT_ID:-gen-lang-client-0311178457}"
REGION="${CLOUD_FUNCTIONS_REGION:-asia-southeast1}"
FUNCTION_NAME="cloudConnectApi"
EXPECTED_BASE_URL="https://${REGION}-${PROJECT_ID}.cloudfunctions.net/${FUNCTION_NAME}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

DEPLOY_ONLY="${DEPLOY_ONLY:-firestore:rules}"

echo "==> Rocket Cloud Connect Deployment (${PROJECT_ID} / ${REGION} / target=${DEPLOY_ONLY})"

if ! command -v firebase >/dev/null 2>&1; then
  echo "ERROR: firebase-tools CLI is not installed. Run: npm install -g firebase-tools" >&2
  exit 1
fi

if [ ! -f "${REPO_ROOT}/firebase.json" ] || [ ! -f "${REPO_ROOT}/firestore.rules" ] || [ ! -f "${REPO_ROOT}/.firebaserc" ]; then
  echo "ERROR: Missing firebase.json, .firebaserc, or firestore.rules at ${REPO_ROOT}." >&2
  exit 1
fi

EXPECTED_PROJECT="$(node -e 'const fs=require("node:fs"); const p=JSON.parse(fs.readFileSync(process.argv[1],"utf8")); console.log(p.projects.default)' "${REPO_ROOT}/.firebaserc")"
if [ "${PROJECT_ID}" != "${EXPECTED_PROJECT}" ]; then
  echo "ERROR: FIREBASE_PROJECT_ID (${PROJECT_ID}) mismatches .firebaserc (${EXPECTED_PROJECT})." >&2
  exit 1
fi

if [ -z "${GOOGLE_APPLICATION_CREDENTIALS:-}" ]; then
  if firebase login:list 2>&1 | grep -qi "No authorized accounts"; then
    echo "ERROR: No Firebase account logged in." >&2
    echo "Run 'firebase login' interactively or set GOOGLE_APPLICATION_CREDENTIALS=/path/to/service-account.json" >&2
    exit 1
  fi
fi

echo "==> Installing dependencies, typechecking, building TypeScript, and running cloud-backend tests..."
npm --prefix "${SCRIPT_DIR}" ci
npm --prefix "${SCRIPT_DIR}" run typecheck
npm --prefix "${SCRIPT_DIR}" run build
npm --prefix "${SCRIPT_DIR}" test

if [[ "${DEPLOY_ONLY}" == *"functions"* ]]; then
  echo "==> Verifying CLOUD_CONNECT_MASTER_KEY in Firebase Secret Manager..."
  set +e
  DESCRIBE_OUT="$(firebase functions:secrets:describe CLOUD_CONNECT_MASTER_KEY --project "${PROJECT_ID}" 2>&1)"
  DESCRIBE_CODE=$?
  set -e
  if [ "${DESCRIBE_CODE}" -ne 0 ]; then
    if printf '%s' "${DESCRIBE_OUT}" | grep -qiE "not found|404|does not exist"; then
      GENERATED_KEY="$(node -e "console.log(require('node:crypto').randomBytes(32).toString('hex'))")"
      printf '%s' "${GENERATED_KEY}" | firebase functions:secrets:set CLOUD_CONNECT_MASTER_KEY --project "${PROJECT_ID}" --data-file=- >/dev/null
      unset GENERATED_KEY
      echo "Configured new 256-bit CLOUD_CONNECT_MASTER_KEY secret in Google Secret Manager."
    else
      echo "ERROR: Failed to verify CLOUD_CONNECT_MASTER_KEY in Secret Manager: ${DESCRIBE_OUT}" >&2
      exit 1
    fi
  else
    echo "CLOUD_CONNECT_MASTER_KEY secret is already present."
  fi
fi

echo "==> Deploying (${DEPLOY_ONLY})..."
firebase --project "${PROJECT_ID}" --config "${REPO_ROOT}/firebase.json" \
  deploy --only "${DEPLOY_ONLY}" --non-interactive --force

CHECK_BASE_URL="${CLOUD_CONNECT_BASE_URL:-https://rocket-isp-cloud-backend.onrender.com}"
if [ -n "${CHECK_BASE_URL}" ]; then
  CHECK_BASE_URL="${CHECK_BASE_URL%/}"
elif [[ "${DEPLOY_ONLY}" == *"functions"* ]]; then
  CHECK_BASE_URL="${EXPECTED_BASE_URL}"
fi

if [ -n "${CHECK_BASE_URL}" ]; then
  echo "==> Verifying live health endpoint: ${CHECK_BASE_URL}/health"
  HEALTH_JSON="$(curl -fsS --retry 4 --retry-delay 5 --retry-all-errors --max-time 30 "${CHECK_BASE_URL}/health")"
  echo "Health response: ${HEALTH_JSON}"

  if ! printf '%s' "${HEALTH_JSON}" | grep -q '"ok":true'; then
    echo "ERROR: Deployed endpoint did not return ok=true." >&2
    exit 1
  fi
fi

echo ""
echo "=================================================================="
echo "DEPLOYMENT VERIFIED SUCCESSFULLY!"
echo "CLOUD_CONNECT_BASE_URL=${EXPECTED_BASE_URL}"
echo ""
echo "Next steps:"
echo "1. Add CLOUD_CONNECT_BASE_URL=${EXPECTED_BASE_URL} to AI Studio Secrets / .env / GitHub Variables,"
echo "   OR paste this URL directly inside Rocket ISP Manager -> Admin Cloud -> Cloud Connect -> Backend URL."
echo "=================================================================="
