#!/usr/bin/env bash
# The end-to-end runner (spec 9.5), invoked by `mise run app:e2e`.
#   app/e2e/run.sh [--flows 04,07] [--skip-build]
# Task 1: step 1 (emulator), step 2 (install + instrumented tests), step 6 (collect).
# Task 3 adds steps 3-5 and 7 (seeding, Maestro passes, teardown); task 14 completes the report.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
E2E_DIR="$ROOT/app/e2e"
# shellcheck source=lib.sh
. "$E2E_DIR/lib.sh"

FLOWS=""
SKIP_BUILD=0

usage() {
  cat <<'EOF'
usage: app/e2e/run.sh [--flows LIST] [--skip-build]
  --flows LIST   comma-separated flow numbers for pass 1 (e.g. 04,07); default: every flow
  --skip-build   reuse the installed debug APK: skip Gradle (install and instrumented tests)
Environment: TALDRO_E2E_BASE_URL, TALDRO_E2E_SEED_TOKEN (from .env.e2e; required from task 3),
             RUN_ID (default: UTC timestamp). Output: app/e2e/out/<RUN_ID>/
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --flows) FLOWS="$2"; shift 2 ;;
    --flows=*) FLOWS="${1#--flows=}"; shift ;;
    --skip-build) SKIP_BUILD=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) usage; die "unknown argument: $1" ;;
  esac
done

if [ -f "$ROOT/.env.e2e" ]; then
  set -a
  # shellcheck disable=SC1091
  . "$ROOT/.env.e2e"
  set +a
fi

RUN_ID="${RUN_ID:-$(date -u +%Y%m%dT%H%M%SZ)}"
export RUN_ID
OUT_DIR="$E2E_DIR/out/$RUN_ID"
mkdir -p "$OUT_DIR"
log "run $RUN_ID (flows: ${FLOWS:-all}, skip-build: $SKIP_BUILD) -> $OUT_DIR"

STATUS=0

# 1. Emulator
ensure_sdk
ensure_avd
ensure_emulator

# 2. Build, install, instrumented tests (SmokeTest; TestTagAuditTest from task 14)
if [ "$SKIP_BUILD" -eq 0 ]; then
  log "step 2: installDebug + connectedDebugAndroidTest on $ANDROID_SERIAL"
  (cd "$ROOT/app" && ./gradlew --no-daemon :androidApp:installDebug :androidApp:connectedDebugAndroidTest) || STATUS=$?
else
  log "step 2 skipped (--skip-build)"
fi

# 6. Collect
log "step 6: collecting logcat and the instrumented test report"
"$ADB" -s "$ANDROID_SERIAL" logcat -d >"$OUT_DIR/logcat.txt" || true
if [ -d "$ROOT/app/androidApp/build/reports/androidTests/connected" ]; then
  mkdir -p "$OUT_DIR/instrumented"
  cp -r "$ROOT/app/androidApp/build/reports/androidTests/connected/." "$OUT_DIR/instrumented/"
fi

if [ "$STATUS" -eq 0 ]; then
  log "run $RUN_ID: OK (instrumented tests green; Maestro passes arrive with task 3)"
else
  log "run $RUN_ID: FAILED (exit $STATUS); everything left in place, see $OUT_DIR"
fi
exit "$STATUS"
