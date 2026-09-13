#!/usr/bin/env bash
# The end-to-end runner (spec 9.5), invoked by `mise run app:e2e`.
#   app/e2e/run.sh [--flows 04,07] [--skip-build]
# Task 1: step 1 (emulator), step 2 (install + instrumented tests), step 6 (collect).
# Task 3 adds steps 3-5 and 7 (seeding, Maestro passes, teardown); task 14 completes the report.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

# There is one emulator on this host and more than one lane that wants it. Serialise the whole
# run on the device, not on a git ref: two branches' `installDebug` have collided on the shared
# AVD, and the failure surfaces as an unrelated flow timing out, so each lane blames its own
# change. Re-exec under the lock rather than wrapping a step, because the Gradle install, the
# Maestro passes and the teardown all touch the same device.
E2E_LOCK="${TALDRO_E2E_LOCK:-/tmp/taldro-e2e.lock}"
if [ -z "${TALDRO_E2E_LOCKED:-}" ] && command -v flock >/dev/null 2>&1; then
  export TALDRO_E2E_LOCKED=1
  if ! flock --nonblock "$E2E_LOCK" true 2>/dev/null; then
    echo "e2e: waiting for the emulator lock ($E2E_LOCK)" >&2
  fi
  exec flock "$E2E_LOCK" "$0" "$@"
fi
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
: "${TALDRO_E2E_BASE_URL:?set TALDRO_E2E_BASE_URL (an origin) in .env.e2e}"
: "${TALDRO_E2E_SEED_TOKEN:?set TALDRO_E2E_SEED_TOKEN in .env.e2e (Bitwarden: taldro staging seed owner)}"
export TALDRO_E2E_BASE_URL TALDRO_E2E_SEED_TOKEN OUT_DIR
log "run $RUN_ID (flows: ${FLOWS:-all}, skip-build: $SKIP_BUILD) -> $OUT_DIR"

# select_flows <csv|""> -> the pass 1 flow files, in file-name order
select_flows() {
  local csv="$1" number matches
  if [ -z "$csv" ]; then
    printf '%s\n' "$E2E_DIR"/flows/[0-9]*.yaml
    return 0
  fi
  local IFS=,
  for number in $csv; do
    number="$(printf '%s' "$number" | tr -d '[:space:]')"
    matches=("$E2E_DIR"/flows/"$number"-*.yaml)
    [ -e "${matches[0]}" ] || die "no flow file matches '$number' in $E2E_DIR/flows"
    printf '%s\n' "${matches[@]}"
  done
}

# run_maestro <label> <env file> <flow files...>: Maestro reads no shell environment, so every variable
# of the env file becomes a -e flag; MAESTRO_EXTRA_ENV adds the pass 2 override.
run_maestro() {
  local label="$1" env_file="$2" line
  shift 2
  [ $# -gt 0 ] || { log "$label: no flows selected"; return 0; }
  local flags=()
  while IFS= read -r line; do
    case "$line" in '' | \#*) continue ;; esac
    flags+=(-e "$line")
  done <"$env_file"
  [ -z "${MAESTRO_EXTRA_ENV:-}" ] || flags+=(-e "$MAESTRO_EXTRA_ENV")
  log "$label: maestro test on $ANDROID_SERIAL ($# flow file(s))"
  maestro --device "$ANDROID_SERIAL" test "${flags[@]}" \
    --format junit --output "$OUT_DIR/maestro-$label.xml" \
    --debug-output "$OUT_DIR/maestro-$label" "$@"
}

# The selection is resolved here, before anything is built, booted or seeded: an unknown flow number must fail in a
# second rather than after the emulator and the instrumented tests. A command substitution is a subshell like the
# process substitution this used to read from, but its exit status reaches this shell, so select_flows' die stops
# the run; with `mapfile < <(select_flows …)` it did not, and `--flows 02,99` quietly ran 02 alone.
SELECTED_FLOWS="$(select_flows "$FLOWS")" || die "could not resolve --flows '${FLOWS:-all}'"
mapfile -t PASS1_FLOWS <<<"$SELECTED_FLOWS"
if [ "${#PASS1_FLOWS[@]}" -eq 0 ] || [ ! -e "${PASS1_FLOWS[0]}" ]; then
  die "no flow file matches --flows '${FLOWS:-all}'"
fi
log "selected ${#PASS1_FLOWS[@]} flow file(s): $(basename -a "${PASS1_FLOWS[@]}" | paste -sd, -)"

STATUS=0

# 1. Emulator
ensure_sdk
ensure_avd
ensure_emulator

# 2. Build, install, instrumented tests (SmokeTest; TestTagAuditTest from task 14)
if [ "$SKIP_BUILD" -eq 0 ]; then
  log "step 2: installDebug + connectedDebugAndroidTest on $ANDROID_SERIAL"
  # connectedDebugAndroidTest uninstalls the app it tested when it finishes, installDebug's copy included, and the
  # Maestro passes below launch that app: the injected property keeps both APKs installed after the run.
  (cd "$ROOT/app" && ./gradlew --no-daemon -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
    :androidApp:installDebug :androidApp:connectedDebugAndroidTest) || STATUS=$?
else
  log "step 2 skipped (--skip-build)"
fi

# 3. Seed pass 1 (spec 9.5)
if [ "$STATUS" -eq 0 ]; then
  log "step 3: seed.sh pass1"
  "$E2E_DIR/seed.sh" pass1 || STATUS=$?
fi

# 4. Maestro pass 1
if [ "$STATUS" -eq 0 ]; then
  log "step 4: pass 1 (${#PASS1_FLOWS[@]} flow file(s))"
  run_maestro pass1 "$OUT_DIR/env.pass1" "${PASS1_FLOWS[@]}" || STATUS=$?
fi

# 5. Seed pass 2 and run the index-sensitive flows again with FORCE_NO_INDEX=true
if [ "$STATUS" -eq 0 ] && printf '%s\n' "${PASS1_FLOWS[@]}" | grep -qE '/(07|08)-'; then
  log "step 5: seed.sh pass2 and the force_no_index pass"
  if "$E2E_DIR/seed.sh" pass2; then
    mapfile -t PASS2_FLOWS < <(printf '%s\n' "${PASS1_FLOWS[@]}" | grep -E '/(07|08)-')
    MAESTRO_EXTRA_ENV="FORCE_NO_INDEX=true" \
      run_maestro pass2 "$OUT_DIR/env.pass2" "${PASS2_FLOWS[@]}" || STATUS=$?
  else
    STATUS=1
  fi
else
  log "step 5 skipped (no index-sensitive flow in this selection)"
fi

# 6. Collect
log "step 6: collecting logcat and the instrumented test report"
"$ADB" -s "$ANDROID_SERIAL" logcat -d >"$OUT_DIR/logcat.txt" || true
if [ -d "$ROOT/app/androidApp/build/reports/androidTests/connected" ]; then
  mkdir -p "$OUT_DIR/instrumented"
  cp -r "$ROOT/app/androidApp/build/reports/androidTests/connected/." "$OUT_DIR/instrumented/"
fi

# 7. Teardown, unless a flow failed (spec 9.5: on failure everything stays for inspection)
if [ "$STATUS" -eq 0 ]; then
  log "step 7: seed.sh teardown"
  "$E2E_DIR/seed.sh" teardown || log "teardown reported a problem; check $OUT_DIR and the API by hand"
else
  log "step 7 skipped: the run failed, so every inventory and user is left in place (see $OUT_DIR)"
fi

if [ "$STATUS" -eq 0 ]; then
  log "run $RUN_ID: OK"
else
  log "run $RUN_ID: FAILED (exit $STATUS); everything left in place, see $OUT_DIR"
fi
exit "$STATUS"
