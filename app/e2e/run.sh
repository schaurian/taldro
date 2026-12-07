#!/usr/bin/env bash
# The end-to-end runner (spec 9.5), invoked by `mise run app:e2e`.
#   app/e2e/run.sh [--flows 04,07] [--skip-build]
# Task 1: step 1 (emulator), step 2 (install + instrumented tests), step 6 (collect).
# Task 3 adds steps 3-5 and 7 (seeding, Maestro passes, teardown); task 14 completes the report.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

# The platform is read here, ahead of everything, because the emulator lock below is Android's alone:
# a simulator is a process tree this run creates for itself, not the one shared AVD, and taking the
# AVD lock for an iOS run would block an Android lane for nothing. The argument loop further down is
# still what parses everything else, and it parses --platform again.
PLATFORM="android"
_prev=""
for _arg in "$@"; do
  case "$_prev" in --platform) PLATFORM="$_arg" ;; esac
  case "$_arg" in --platform=*) PLATFORM="${_arg#--platform=}" ;; esac
  _prev="$_arg"
done
unset _prev _arg
case "$PLATFORM" in
  android | ios) ;;
  *) echo "e2e: error: unknown platform: $PLATFORM (android|ios)" >&2; exit 1 ;;
esac
if [ "$PLATFORM" = "ios" ] && [ "$(uname -s)" != "Darwin" ]; then
  echo "e2e: error: --platform ios needs macOS; this is $(uname -s)" >&2
  exit 1
fi

# There is one emulator on this host and more than one lane that wants it. Serialise the whole
# run on the device, not on a git ref: two branches' `installDebug` have collided on the shared
# AVD, and the failure surfaces as an unrelated flow timing out, so each lane blames its own
# change. The lock covers the whole run, because the Gradle install, the Maestro passes and the
# teardown all touch the same device.
#
# It is NOT taken as `flock <file> <command>`, and that is the whole point of this block. flock
# holds the lock on an open file *description*, and releases it only when the last file descriptor
# on that description closes. This run deliberately spawns processes that OUTLIVE it -- the
# emulator (so `--skip-build` can reuse it), the adb server, a Gradle daemon -- and each of them
# inherits that descriptor. The first version shipped exactly that bug: a finished run left the
# lock held by the emulator it had booted, `/proc/locks` showed two lanes queued behind a process
# that was never going to exit, and both read it as a hang rather than as a queue.
#
# So the descriptor is opened here, on a numbered fd, handed to a holder process, and closed in
# this shell before anything else is spawned. Nothing this script starts can inherit it. The
# holder waits on this script's liveness rather than on a signal, so a `kill -9` releases the lock
# too -- which the previous design could not do at all.
#
# `TALDRO_E2E_LOCKED=1` says the caller already holds it; this script then takes nothing. That
# escape hatch is not decoration. `flock <file> app/e2e/run.sh` -- the obvious thing to type, and
# what this script's own docs used to advise -- deadlocks instantly without it: the outer flock
# holds one description, this script opens a second on the same file, and waits for a lock its own
# parent will not release until this script exits. Seen in the wild as two processes at
# `locks_lock_inode_wait` with no children, silent for the full timeout. Do not wrap this script
# in flock; if you must, export the variable.
E2E_LOCK="${TALDRO_E2E_LOCK:-/tmp/taldro-e2e.lock}"
E2E_LOCK_WAIT_S="${TALDRO_E2E_LOCK_WAIT_S:-3600}"
E2E_LOCK_PID=""
if [ "$PLATFORM" = "ios" ]; then
  : # a simulator is this run's own device; there is no shared one to serialise on
elif [ -n "${TALDRO_E2E_LOCKED:-}" ]; then
  echo "e2e: TALDRO_E2E_LOCKED is set; trusting the caller to hold $E2E_LOCK" >&2
elif command -v flock >/dev/null 2>&1; then
  exec 9>"$E2E_LOCK"
  if ! flock --nonblock 9 2>/dev/null; then
    echo "e2e: waiting for the emulator lock ($E2E_LOCK)" >&2
    flock -w "$E2E_LOCK_WAIT_S" 9 ||
      { echo "e2e: gave up waiting ${E2E_LOCK_WAIT_S}s for $E2E_LOCK" >&2; exit 1; }
  fi
  # The holder keeps the description open and exits with this script. It polls liveness rather
  # than waiting for a signal, so a `kill -9` of this shell releases the lock too -- the trap below
  # is the fast path, not the only one. `sleep 2 9>&-` and not `sleep 2`: the holder's own child
  # would otherwise inherit the descriptor and keep the lock for up to two seconds after the
  # holder is gone. Measured: it did exactly that.
  bash -c "while kill -0 $$ 2>/dev/null; do sleep 2 9>&-; done" &
  E2E_LOCK_PID=$!
  exec 9>&-
  trap 'if [ -n "${E2E_LOCK_PID:-}" ]; then kill "$E2E_LOCK_PID" 2>/dev/null || true; fi' EXIT
fi

E2E_DIR="$ROOT/app/e2e"
# shellcheck source=lib.sh
. "$E2E_DIR/lib.sh"
if [ "$PLATFORM" = "ios" ]; then
  # shellcheck source=lib.ios.sh
  . "$E2E_DIR/lib.ios.sh"
fi

FLOWS=""
SKIP_BUILD=0

usage() {
  cat <<'EOF'
usage: app/e2e/run.sh [--platform android|ios] [--flows LIST] [--skip-build] [--fake-printer]
  --platform P   android (default) or ios; ios needs macOS, Xcode and a simulator runtime
  --flows LIST   comma-separated flow numbers for pass 1 (e.g. 04,07); default: every flow
  --skip-build   reuse the installed debug app: skip the build, the install and the instrumented tests
  --fake-printer pair a fake print agent with the run's inventory (flows 04, 13, 27; label printers #420)
Environment: TALDRO_E2E_BASE_URL, TALDRO_E2E_SEED_TOKEN, and optionally TALDRO_E2E_OWNER_EMAIL /
             TALDRO_E2E_OWNER_PASSWORD (the staging owner, which flows 21, 22 and 25 sign in as because
             that account holds an Enterprise plan key on staging). Without them flows 21, 22 and 25 are
             left out of the DEFAULT selection with one loud line, and an explicit --flows 21, 22 or 25 fails.
             TALDRO_E2E_PLAN_EMAIL / TALDRO_E2E_PLAN_PASSWORD / TALDRO_E2E_PLAN_KEY (the staging e2e
             plan account and its key, for flow 24; without them 24 is left out of the default selection
             and an explicit --flows 24 fails).
             Flows 21 (ask taldro), 22 (draft from a photo) and 25 (find by photo) call the CONFIGURED AI PROVIDER against
             the target instance and cost about one cent per run. (from .env.e2e; required from task 3),
             RUN_ID (default: UTC timestamp). Output: app/e2e/out/<RUN_ID>/
             TALDRO_E2E_LOCK (default /tmp/taldro-e2e.lock), TALDRO_E2E_LOCK_WAIT_S (default 3600),
             TALDRO_E2E_LOCKED=1 if the caller already holds the lock,
             TALDRO_E2E_QEMU_EXIT_TIMEOUT_S (default 120) to wait for a dying emulator to free the AVD,
             TALDRO_E2E_BOOT_TIMEOUT_S (default 600) for a cold boot on a loaded host,
             TALDRO_E2E_MIN_FREE_MB (default 1536): below this much free /data the AVD is wiped once,
             IOS_SIM_NAME (default taldro-e2e), IOS_SIM_DEVICE (default "iPhone 17"),
             IOS_SKIP_FLOWS (default 05,09,22,25,26 -- the flows that need a camera, which a
                            simulator does not have; see lib.ios.sh).
Flow 16 asks the target instance for a password-reset mail for an address under the reserved TLD
`.invalid`, so no account can exist and no relay can deliver. It still spends ONE of the instance's
per-IP mail slots (TALDRO_MAIL_IP_LIMIT, default 10/1h): more than ten full-suite runs from the same
egress IP inside an hour will make it fail with `rate_limited`, which is an answer, not a flake.
It is skipped, with one loud line, on an instance whose GET /server reports "email": false.

Host tools: jq is required (seed.sh and import-fixture.sh die without it). qrencode and zint are
optional: they render the QR and EAN-13 posters for an interactive run, no flow reads either, and
seed.sh skips each with one line when it is missing (`apt install qrencode zint`; both on w0, #429).

This script takes the emulator lock itself. Do NOT run it under `flock` -- that deadlocks, silently,
for the whole timeout. One run at a time on the device is what the lock is for; just invoke it.
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --platform) PLATFORM="$2"; shift 2 ;;
    --platform=*) PLATFORM="${1#--platform=}"; shift ;;
    --flows) FLOWS="$2"; shift 2 ;;
    --flows=*) FLOWS="${1#--flows=}"; shift ;;
    --skip-build) SKIP_BUILD=1; shift ;;
    --fake-printer) export E2E_FAKE_PRINTER=1; shift ;;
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
# PLATFORM too: import-fixture.sh and check-export.sh put the file where this platform's picker looks.
export RUN_ID PLATFORM
OUT_DIR="$E2E_DIR/out/$RUN_ID"
mkdir -p "$OUT_DIR"
: "${TALDRO_E2E_BASE_URL:?set TALDRO_E2E_BASE_URL (an origin) in .env.e2e}"
: "${TALDRO_E2E_SEED_TOKEN:?set TALDRO_E2E_SEED_TOKEN in .env.e2e (Bitwarden: taldro staging seed owner)}"
export TALDRO_E2E_BASE_URL TALDRO_E2E_SEED_TOKEN OUT_DIR
log "run $RUN_ID ($PLATFORM, flows: ${FLOWS:-all}, skip-build: $SKIP_BUILD) -> $OUT_DIR"

# read_lines <array name>: stdin into that array, one element per line. `mapfile -t` does exactly
# this and is a bash 4 builtin, and macOS ships bash 3.2 and nothing else -- so `--platform ios`
# died at the first `mapfile` with `command not found` before it had booted anything. Empty lines
# are dropped, which `mapfile` does not do and which is what the iOS filter below wants anyway.
read_lines() {
  local __name="$1" __line
  eval "$__name=()"
  while IFS= read -r __line; do
    [ -n "$__line" ] || continue
    eval "$__name+=(\"\$__line\")"
  done
}

# select_flows <csv|""> -> the pass 1 flow files, in file-name order
# `owner_credentials_present` and `select_flows` live in lib.sh: `test-lib.sh` exercises the selection
# device-free, and sourcing run.sh to reach a function would run a whole e2e pass.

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
  # Maestro reads no shell environment, so the app id joins the other -e flags rather than being
  # exported: every flow header is `appId: ${APP_ID}`, on both platforms.
  flags+=(-e "APP_ID=$APP_ID")
  log "$label: maestro test on $MAESTRO_DEVICE ($# flow file(s))"
  maestro --device "$MAESTRO_DEVICE" test "${flags[@]}" \
    --format junit --output "$OUT_DIR/maestro-$label.xml" \
    --debug-output "$OUT_DIR/maestro-$label" "$@"
}

# run_pass <label> <env file> <flow files...>: run_maestro, and on iOS one re-run of the flows that failed only because
# the simulator's driver dropped its connection (ios_retry_driver_lost in lib.ios.sh). Android has no counterpart: its
# driver runs on the emulator through adb, and no Android run has lost it.
run_pass() {
  local label="$1" env_file="$2" status=0
  shift 2
  run_maestro "$label" "$env_file" "$@" || status=$?
  if [ "$status" -ne 0 ] && [ "$PLATFORM" = "ios" ]; then
    ios_retry_driver_lost "$label" "$env_file" "$status" "$@" || return $?
    return 0
  fi
  return "$status"
}

# The selection is resolved here, before anything is built, booted or seeded: an unknown flow number must fail in a
# second rather than after the emulator and the instrumented tests. A command substitution is a subshell like the
# process substitution this used to read from, but its exit status reaches this shell, so select_flows' die stops
# the run; with `mapfile < <(select_flows …)` it did not, and `--flows 02,99` quietly ran 02 alone.
# The debug bundle id is the same string on both platforms, so no flow needs a per-platform header.
# `MAESTRO_DEVICE` is the emulator serial on Android and the simulator udid on iOS, where
# `ensure_simulator` sets it below.
APP_ID="com.taldro.app.debug"
[ "$PLATFORM" = "ios" ] || MAESTRO_DEVICE="$ANDROID_SERIAL"
export APP_ID

SELECTED_FLOWS="$(select_flows "$FLOWS")" || die "could not resolve --flows '${FLOWS:-all}'"
read_lines PASS1_FLOWS <<<"$SELECTED_FLOWS"
if [ "${#PASS1_FLOWS[@]}" -eq 0 ] || [ ! -e "${PASS1_FLOWS[0]}" ]; then
  die "no flow file matches --flows '${FLOWS:-all}'"
fi
log "selected ${#PASS1_FLOWS[@]} flow file(s): $(basename -a "${PASS1_FLOWS[@]}" | paste -sd, -)"
if [ "$PLATFORM" = "ios" ]; then
  SELECTED_FLOWS="$(printf '%s\n' "${PASS1_FLOWS[@]}" | ios_filter_flows)"
  read_lines PASS1_FLOWS <<<"$SELECTED_FLOWS"
  if [ "${#PASS1_FLOWS[@]}" -eq 0 ] || [ ! -e "${PASS1_FLOWS[0]}" ]; then
    die "every selected flow is in IOS_SKIP_FLOWS ($IOS_SKIP_FLOWS); a simulator has no camera"
  fi
  log "ios: ${#PASS1_FLOWS[@]} flow file(s) after skipping $IOS_SKIP_FLOWS"
fi

STATUS=0

# 1. Emulator. The lock above serialises the lanes, but it cannot serialise the DEVICE: a previous lane's
# emulator outlives the lane that held it. So `ensure_emulator` asks what a qemu still on the AVD actually is
# -- one still coming up, which it waits out and reuses, or one shutting down, which it waits to let go of the
# AVD before cold-booting -- and boots with -no-snapshot so this run leaves no snapshot write behind for the
# next lane to trip over. See `qemu_alive` and `wait_for_boot_or_exit` in lib.sh.
if [ "$PLATFORM" = "ios" ]; then
  ensure_simulator
else
  ensure_sdk
  ensure_avd
  ensure_emulator
  prepare_device
fi
export MAESTRO_DEVICE

# 2. Build, install, instrumented tests (SmokeTest; TestTagAuditTest from task 14)
if [ "$SKIP_BUILD" -eq 0 ] && [ "$PLATFORM" = "ios" ]; then
  # No iOS counterpart of `connectedDebugAndroidTest`: the instrumented suite is Android's, and the
  # shared suite runs as `:shared:iosSimulatorArm64Test` in the `ios` CI job.
  log "step 2: build and install taldro.app on $MAESTRO_DEVICE"
  install_ios_app || STATUS=$?
elif [ "$SKIP_BUILD" -eq 0 ]; then
  log "step 2: installDebug + connectedDebugAndroidTest on $ANDROID_SERIAL"
  # connectedDebugAndroidTest uninstalls the app it tested when it finishes, installDebug's copy included, and the
  # Maestro passes below launch that app: the injected property keeps both APKs installed after the run.
  (cd "$ROOT/app" && ./gradlew --no-daemon -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
    :androidApp:installDebug :androidApp:connectedDebugAndroidTest) || STATUS=$?
else
  log "step 2 skipped (--skip-build)"
fi

# 2b. iOS: answer the one-time "Open in "taldro"?" for debug links, so no flow meets it (lib.ios.sh).
if [ "$STATUS" -eq 0 ] && [ "$PLATFORM" = "ios" ]; then
  log "step 2b: answer the open-link prompt"
  ios_answer_open_prompt
fi

# 3. Seed pass 1 (spec 9.5)
if [ "$STATUS" -eq 0 ]; then
  log "step 3: seed.sh pass1"
  "$E2E_DIR/seed.sh" pass1 || STATUS=$?
fi

# 3b. Flow 23 picks a real file out of the device's Downloads, so one has to be there before Maestro
# starts. Gated on the selection for the same reason step 4b is: a run of `--flows 05` must not build,
# push and index an archive nothing opens.
if [ "$STATUS" -eq 0 ] && printf '%s\n' "${PASS1_FLOWS[@]}" | grep -q '/23-'; then
  log "step 3b: import-fixture.sh push"
  "$E2E_DIR/import-fixture.sh" push || STATUS=$?
fi

# 4. Maestro pass 1
if [ "$STATUS" -eq 0 ]; then
  log "step 4: pass 1 (${#PASS1_FLOWS[@]} flow file(s))"
  run_pass pass1 "$OUT_DIR/env.pass1" "${PASS1_FLOWS[@]}" || STATUS=$?
fi

# 4b. Flow 18 saved a file through the system picker; this opens it. Gated on the selection for the
# same reason step 5 is -- a run of `--flows 05` must not fail on an export nothing made.
if [ "$STATUS" -eq 0 ] && printf '%s\n' "${PASS1_FLOWS[@]}" | grep -q '/18-'; then
  log "step 4b: check-export.sh"
  "$E2E_DIR/check-export.sh" || STATUS=$?
fi

# 4c. Flow 23 restored photographs through the app; this asks the API whether they arrived, byte for
# byte. Gated on the selection for the same reason step 3b is.
if [ "$STATUS" -eq 0 ] && printf '%s\n' "${PASS1_FLOWS[@]}" | grep -q '/23-'; then
  log "step 4c: import-fixture.sh check"
  "$E2E_DIR/import-fixture.sh" check || STATUS=$?
fi

# 5. Seed pass 2 and run the index-sensitive flows again with FORCE_NO_INDEX=true
#
# The two reasons to skip this are NOT the same reason, and the run said "no index-sensitive flow in this
# selection" for both: a run whose step 2, 3 or 4 had already failed reported a skip that reads like a fact
# about --flows, and the actual failure was thirty lines up. Each branch says its own reason now.
if [ "$STATUS" -ne 0 ]; then
  log "step 5 skipped: an earlier step failed (exit $STATUS), so there is nothing to re-run without the index"
elif printf '%s\n' "${PASS1_FLOWS[@]}" | grep -qE '/(07|08)-'; then
  log "step 5: seed.sh pass2 and the force_no_index pass"
  if "$E2E_DIR/seed.sh" pass2; then
    read_lines PASS2_FLOWS < <(printf '%s\n' "${PASS1_FLOWS[@]}" | grep -E '/(07|08)-')
    MAESTRO_EXTRA_ENV="FORCE_NO_INDEX=true" \
      run_pass pass2 "$OUT_DIR/env.pass2" "${PASS2_FLOWS[@]}" || STATUS=$?
  else
    STATUS=1
  fi
else
  log "step 5 skipped (no index-sensitive flow in this selection)"
fi

# 6. Collect
log "step 6: collecting the device log and the instrumented test report"
if [ "$PLATFORM" = "ios" ]; then
  collect_ios_logs
else
  adb_run -s "$ANDROID_SERIAL" logcat -d >"$OUT_DIR/logcat.txt" ||
    log "device log collection failed or timed out; continuing to teardown"
  if [ -d "$ROOT/app/androidApp/build/reports/androidTests/connected" ]; then
    mkdir -p "$OUT_DIR/instrumented"
    cp -r "$ROOT/app/androidApp/build/reports/androidTests/connected/." "$OUT_DIR/instrumented/"
  fi
fi

# 7. Teardown, unless a flow failed (spec 9.5: on failure everything stays for inspection)
if [ "$STATUS" -eq 0 ]; then
  # What flow 23 imported is a real inventory on the target instance, owned by this run's throwaway
  # user. seed.sh's teardown deletes every inventory that user owns and then the user itself, so this
  # is belt and braces -- and it is the line that says so by name when it cannot.
  if printf '%s\n' "${PASS1_FLOWS[@]}" | grep -q '/23-'; then
    log "step 7: import-fixture.sh cleanup"
    "$E2E_DIR/import-fixture.sh" cleanup || log "import cleanup reported a problem; check the API by hand"
  fi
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
