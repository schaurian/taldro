#!/usr/bin/env bash
# Device-free regression harness. No real adb, emulator or process-killing commands are used.
# Stubs are called indirectly by the sourced library; each case intentionally owns its clock.
# shellcheck disable=SC2317,SC2030,SC2031
set -euo pipefail
cd "$(dirname "$0")"

run_case() (
  # shellcheck source=lib.sh
  . ./lib.sh
  ADB=/stub/adb
  sleep() { SECONDS=$((SECONDS + $1)); }
  "$@"
  printf 'PASS %s\n' "$1"
)

bounded_adb() {
  timeout() {
    [ "$1" = --kill-after=5s ] || exit 99
    [ "$2" = "$expected" ] || exit 99
    [ "$3" = /stub/adb ] || exit 99
    return 124
  }
  local expected=30s result=0
  adb_run -s emulator-5554 get-state || result=$?
  [ "$result" -eq 124 ]
  expected=60s
  result=0
  adb_run -s emulator-5554 logcat -d || result=$?
  [ "$result" -eq 124 ]
  expected=300s
  result=0
  adb_run -s emulator-5554 install app.apk || result=$?
  [ "$result" -eq 124 ]
}

wedged_qemu_recovers() {
  local alive=1 killed=0 boots=0
  BOOT_TIMEOUT_S=5
  emulator_running() { return 1; }
  booted() { return 1; }
  adb_run() { return 124; }
  qemu_alive() { [ "$alive" -eq 1 ]; }
  pkill() {
    [ "$1" = -9 ] && [ "$2" = -f ] || exit 99
    [ "$3" = 'qemu-system.*-avd taldro-e2e([[:space:]]|$)' ] || exit 99
    killed=1
    alive=0
  }
  boot_emulator() { [ "$killed" -eq 1 ]; boots=$((boots + 1)); }
  wait_for_boot() { :; }
  ensure_emulator
  [ "$boots" -eq 1 ]
}

surviving_qemu_never_reboots() {
  emulator_running() { return 1; }
  qemu_alive() { return 0; }
  wait_for_boot_or_exit() { return 2; }
  pkill() { :; }
  wait_for_qemu_exit() { return 1; }
  boot_emulator() { exit 99; }
  local result=0
  (ensure_emulator) || result=$?
  [ "$result" -eq 1 ]
}

booting_qemu_is_reused() {
  local reused=0
  emulator_running() { return 1; }
  qemu_alive() { return 0; }
  wait_for_boot_or_exit() { return 0; }
  wait_for_boot() { reused=1; }
  pkill() { exit 99; }
  boot_emulator() { exit 99; }
  ensure_emulator
  [ "$reused" -eq 1 ]
}

exited_qemu_cold_boots() {
  local boots=0
  emulator_running() { return 1; }
  qemu_alive() { return 0; }
  wait_for_boot_or_exit() { return 1; }
  pkill() { exit 99; }
  boot_emulator() { boots=$((boots + 1)); }
  wait_for_boot() { :; }
  ensure_emulator
  [ "$boots" -eq 1 ]
}

shutdown_escalates_when_adb_times_out() {
  local killed=0
  adb_run() { return 124; }
  emulator_running() { return 1; }
  wait_for_qemu_exit() { [ "$killed" -eq 1 ]; }
  pkill() { [ "$1" = -9 ]; killed=1; }
  kill_emulator
  [ "$killed" -eq 1 ]
}

probe_time_counts_toward_boot_deadline() {
  local probes=0
  adb_run() { return 0; }
  qemu_alive() { return 0; }
  booted() { probes=$((probes + 1)); SECONDS=$((SECONDS + 30)); return 1; }
  local result=0
  wait_for_boot_or_exit 30 || result=$?
  [ "$result" -eq 2 ]
  [ "$probes" -eq 1 ]
}

# Every `runFlow` in every flow points at a file that is there.
#
# This exists because nothing else notices until a device is booked. Maestro resolves a flow's references
# when it loads the SUITE, so one dangling path refuses the whole run -- every flow, not just the one that
# holds it -- with "Flow file does not exist", after the emulator has booted, the app has been built and
# installed and the instrumented suite has run. On 2026-09-17 `fix: restore what the squash of #204
# reverted` (a92dd3f) brought back 19-print-labels.yaml and 20-scan-barcode.yaml from a revision that still
# called `subflows/confirm-open-link.yaml`, which #201 had deleted along with its other four call sites, and
# a full-suite run could not start for two days before the nightly job caught it (issue #257).
#
# Both spellings are checked: `- runFlow: path.yaml` and the block form's `file: path.yaml`. The path is
# resolved against the REFERRING file's own directory, which is what Maestro does.
every_runflow_reference_resolves() {
  local flow ref dir missing=0
  while IFS= read -r flow; do
    dir="$(dirname "$flow")"
    while IFS= read -r ref; do
      [ -n "$ref" ] || continue
      [ -f "$dir/$ref" ] && continue
      printf 'dangling flow reference: %s -> %s\n' "$flow" "$ref" >&2
      missing=$((missing + 1))
    done < <(sed -nE 's/^[[:space:]]*-?[[:space:]]*(runFlow|file):[[:space:]]*"?([^"#[:space:]]+\.yaml)"?[[:space:]]*$/\2/p' "$flow")
  done < <(find flows -name '*.yaml' -type f | sort)
  [ "$missing" -eq 0 ]
}

# Flows 21, 22, 25, 26 and 27 are in the default selection only where the owner's credentials are (27 is
# no AI flow, but it removes a print agent, which only the owner may).
#
# They call a REAL AI provider and cost money, so a provider outage or a spend limit must not be able to
# turn every other lane's full-suite run red for a reason that is nothing to do with their change
# (coordinator ruling, 2026-09-18). Without the two variables the default selection leaves 21, 22 and 25
# out and says so in one loud line; asked for BY NAME either is an error instead, because somebody who
# typed `--flows 21` wants the AI flow and a silent skip would be a green run that never asked whether AI
# works.
#
# Mutation: drop `25` from `select_flows`' owner-credential grep -> the first assertion fails for 25.
#
# Device-free: this sources run.sh's selection only. `E2E_DIR` is what `select_flows` reads, and nothing
# below boots, installs or dials anything.
the_ai_flow_is_opt_in() {
  E2E_DIR="$PWD"

  local number
  for number in 21 22 25 26 27; do
    TALDRO_E2E_OWNER_EMAIL="" TALDRO_E2E_OWNER_PASSWORD="" \
      select_flows "" | grep -q "/$number-" && return 1
    TALDRO_E2E_OWNER_EMAIL=owner@taldro.test TALDRO_E2E_OWNER_PASSWORD=secret \
      select_flows "" | grep -q "/$number-" || return 1

    local status=0
    ( TALDRO_E2E_OWNER_EMAIL="" TALDRO_E2E_OWNER_PASSWORD="" select_flows "$number" >/dev/null 2>&1 ) ||
      status=$?
    [ "$status" -ne 0 ] || return 1
  done

  # The skip is LOUD: a run that quietly dropped the AI flows would look like a full suite and would not be
  # one. `select_flows` logs to stderr, so the line is captured from there.
  local said
  said="$(TALDRO_E2E_OWNER_EMAIL="" TALDRO_E2E_OWNER_PASSWORD="" select_flows "" 2>&1 >/dev/null)"
  case "$said" in
    *"flows 21, 22, 25, 26 and 27 SKIPPED"*) return 0 ;;
    *) return 1 ;;
  esac
}

# Flow 24 redeems a real plan key on the target instance, as a fixed account, so it runs only where the build
# host's .env.e2e carries that account and its key (docs/superpowers/plans/2026-09-21-plans-android.md, decided
# question 15). Without the three variables the default selection leaves 24 out and SAYS so; asked for by name it
# is an error, because a silent skip would be a green run that never redeemed anything.
#
# Mutation: drop the `grep -vE '/24-'` line from `select_flows` -> the first assertion fails.
the_plan_flow_is_opt_in() {
  E2E_DIR="$PWD"
  TALDRO_E2E_PLAN_EMAIL="" TALDRO_E2E_PLAN_PASSWORD="" TALDRO_E2E_PLAN_KEY="" \
    select_flows "" 2>/dev/null | grep -q "/24-" && return 1
  TALDRO_E2E_PLAN_EMAIL=plan@taldro.test TALDRO_E2E_PLAN_PASSWORD=secret TALDRO_E2E_PLAN_KEY=k \
    select_flows "" 2>/dev/null | grep -q "/24-" || return 1

  local status=0
  ( TALDRO_E2E_PLAN_EMAIL="" TALDRO_E2E_PLAN_PASSWORD="" TALDRO_E2E_PLAN_KEY="" select_flows 24 >/dev/null 2>&1 ) ||
    status=$?
  [ "$status" -ne 0 ] || return 1

  # The skip is LOUD, as the AI flows' is: `select_flows` logs to stderr, so the line is captured from there.
  local said
  said="$(TALDRO_E2E_PLAN_EMAIL="" TALDRO_E2E_PLAN_PASSWORD="" TALDRO_E2E_PLAN_KEY="" select_flows "" 2>&1 >/dev/null)"
  case "$said" in
    *"flow 24 SKIPPED"*) return 0 ;;
    *) return 1 ;;
  esac
}

# Review #6: flow 28 deletes the run's user a in the app, and pass 2, the export and import checks and the
# teardown all sign in as user a after pass 1. So it is never in the default selection, it runs by name, and it
# cannot be named with a flow that needs user a after it.
#
# Mutation: drop the `grep -vE '/28-'` line from `select_flows` -> the first assertion fails.
the_delete_account_flow_runs_only_by_name() {
  E2E_DIR="$PWD"
  TALDRO_E2E_OWNER_EMAIL=owner@taldro.test TALDRO_E2E_OWNER_PASSWORD=secret \
    select_flows "" 2>/dev/null | grep -q "/28-" && return 1
  select_flows 28 2>/dev/null | grep -q "/28-" || return 1
  local status=0
  ( select_flows 07,28 >/dev/null 2>&1 ) || status=$?
  [ "$status" -ne 0 ]
}

# #429: a full /data is measured, not assumed. The device's own `df -k` answer, CRs and all, is read in MiB.
free_space_reads_device_df() {
  adb_run() {
    [ "$3" = shell ] && [ "$4" = df ] || exit 99
    printf 'Filesystem      1K-blocks    Used Available Use%% Mounted on\r\n'
    printf '/dev/block/dm-55   6061632 5419072    642560  90%% /data/user/0\r\n'
  }
  [ "$(device_free_mb)" = 627 ]
}

# #429: below the floor the AVD is cold-booted once with -wipe-data, and the run goes on.
low_storage_wipes_once() {
  # device_free_mb runs in a command substitution, so its call count lives in a file, not a variable.
  local wipes=0 killed=0 asked
  asked="$(mktemp)"
  adb_run() { :; }
  device_free_mb() { echo x >>"$asked"; if [ "$killed" -eq 1 ]; then printf '4710'; else printf '627'; fi; }
  kill_emulator() { killed=1; }
  boot_emulator() { [ "$killed" -eq 1 ] && [ "${WIPE_DATA:-0}" -eq 1 ] || exit 99; wipes=$((wipes + 1)); }
  wait_for_boot() { :; }
  prepare_device 2>/dev/null
  local calls
  calls="$(wc -l <"$asked")"
  rm -f "$asked"
  [ "$wipes" -eq 1 ] && [ "$calls" -eq 2 ]
}

# Enough room is left alone: a wipe costs a slow first boot and must never happen on a healthy device.
enough_storage_never_wipes() {
  adb_run() { :; }
  device_free_mb() { printf '4710'; }
  kill_emulator() { exit 99; }
  boot_emulator() { exit 99; }
  prepare_device 2>/dev/null
}

# A device still short after the wipe is a fault the run reports, not one it boots around for ever.
still_low_after_wipe_fails() {
  adb_run() { :; }
  device_free_mb() { printf '627'; }
  kill_emulator() { :; }
  boot_emulator() { :; }
  wait_for_boot() { :; }
  local result=0
  (prepare_device 2>/dev/null) || result=$?
  [ "$result" -eq 1 ]
}

# #429: the ANR dialog is hidden on every run, the wiped device included (a wipe forgets the setting).
error_dialogs_hidden_every_run() {
  local log_file wiped=0
  log_file="$(mktemp)"
  adb_run() { case "$*" in *"settings put global hide_error_dialogs 1"*) echo set >>"$log_file" ;; esac; }
  device_free_mb() { printf '4710'; }
  prepare_device 2>/dev/null
  device_free_mb() { if [ "$wiped" -eq 1 ]; then printf '4710'; else printf '627'; fi; }
  kill_emulator() { :; }
  boot_emulator() { wiped=1; }
  wait_for_boot() { :; }
  prepare_device 2>/dev/null
  local sets
  sets="$(wc -l <"$log_file")"
  rm -f "$log_file"
  [ "$sets" -eq 2 ]
}

# A run puts back font scale, density and navigation mode that an earlier session left changed, logging each
# old value; on a device already at the defaults it only re-puts font_scale and logs nothing.
display_settings_reset_every_run() {
  local cmds out
  cmds="$(mktemp)"
  out="$(mktemp)"
  device_free_mb() { printf '4710'; }
  adb_run() {
    case "$*" in
      *"settings get system font_scale") printf '2.0\r\n' ;;
      *"settings get secure display_density_forced") printf '560\r\n' ;;
      *"settings get secure navigation_mode") printf '0\r\n' ;;
      *"shell rm -f"* | *hide_error_dialogs* | *dumpsys*) ;;
      *) printf '%s\n' "$*" >>"$cmds" ;;
    esac
  }
  prepare_device 2>"$out"
  if ! { grep -qx -- '-s emulator-5554 shell settings put system font_scale 1.0' "$cmds" &&
    grep -qx -- '-s emulator-5554 shell wm density reset' "$cmds" &&
    grep -qx -- '-s emulator-5554 shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural' "$cmds" &&
    grep -q 'font_scale was 2.0' "$out" && grep -q 'display_density_forced was 560' "$out" &&
    grep -q 'navigation_mode was 0' "$out"; }; then
    cat "$cmds" "$out" >&2
    exit 1
  fi
  : >"$cmds"
  : >"$out"
  adb_run() {
    case "$*" in
      *"settings get system font_scale") printf '1.0\r\n' ;;
      *"settings get secure display_density_forced") printf 'null\r\n' ;;
      *"settings get secure navigation_mode") printf '2\r\n' ;;
      *"shell rm -f"* | *hide_error_dialogs* | *dumpsys*) ;;
      *) printf '%s\n' "$*" >>"$cmds" ;;
    esac
  }
  prepare_device 2>"$out"
  if [ "$(cat "$cmds")" != '-s emulator-5554 shell settings put system font_scale 1.0' ] || grep -q ' was ' "$out"; then
    cat "$cmds" "$out" >&2
    exit 1
  fi
  rm -f "$cmds" "$out"
}

# #429: an ANR dialog a previous run left focused is rebooted away before anything is driven; none, no reboot.
stale_anr_dialog_reboots() {
  local boots=0 killed=0
  adb_run() {
    case "$*" in
      *"dumpsys window"*) [ "$killed" -eq 1 ] || echo '  mCurrentFocus=Window{9a26325 u0 Application Not Responding: com.android.systemui}' ;;
    esac
  }
  device_free_mb() { printf '4710'; }
  kill_emulator() { killed=1; }
  boot_emulator() { [ "$killed" -eq 1 ] && [ "${WIPE_DATA:-0}" -eq 0 ] || exit 99; boots=$((boots + 1)); }
  wait_for_boot() { :; }
  prepare_device 2>/dev/null
  [ "$boots" -eq 1 ] || return 1
  # The focused window is the launcher: nothing to reboot away.
  boots=0
  prepare_device 2>/dev/null
  [ "$boots" -eq 0 ]
}

# -wipe-data reaches the emulator's command line only when asked for.
wipe_flag_only_when_asked() {
  local argv
  OUT_DIR="$(mktemp -d)"
  EMULATOR_BIN=/stub/emulator
  nohup() { printf '%s\n' "$*" >"$OUT_DIR/argv"; }
  boot_emulator 2>/dev/null; wait
  argv="$(cat "$OUT_DIR/argv")"
  case "$argv" in *-wipe-data*) return 1 ;; esac
  WIPE_DATA=1 boot_emulator 2>/dev/null; wait
  argv="$(cat "$OUT_DIR/argv")"
  rm -rf "$OUT_DIR"
  case "$argv" in *-wipe-data*) return 0 ;; *) return 1 ;; esac
}

# iOS: a pass's report with three failures -- flow 02 (a `name:` header) and flow 24 lost the simulator's driver, flow
# 17 failed an assertion. Writes the report and the per-flow command logs under $1.
driver_lost_fixture() {
  local dir="$1" t
  t="$dir/maestro-pass1/.maestro/tests/2026-10-02_140039"
  mkdir -p "$t"
  cat >"$dir/maestro-pass1.xml" <<'XML'
<?xml version='1.0' encoding='UTF-8'?>
<testsuites><testsuite name="Test Suite" tests="4" failures="3">
  <testcase id="01-login" name="01-login" status="SUCCESS"/>
  <testcase id="02 register with an invite" name="02 register with an invite" status="ERROR"><failure>Unknown error</failure></testcase>
  <testcase id="17-api-token" name="17-api-token" status="ERROR"><failure>Assertion is false: "Read-only" is visible</failure></testcase>
  <testcase id="24-plan-key" name="24-plan-key" status="ERROR"><failure>Unknown error</failure></testcase>
</testsuite></testsuites>
XML
  printf '[{"metadata":{"status":"FAILED","error":{"message":"Failed to connect to /127.0.0.1:7001"}}}]' \
    >"$t/commands-(02 register with an invite).json"
  printf '[{"metadata":{"status":"FAILED","error":{"message":"Assertion is false"}}}]' >"$t/commands-(17-api-token).json"
  printf '[{"metadata":{"status":"FAILED","error":{"message":"Failed to connect to /127.0.0.1:7001"}}}]' \
    >"$t/commands-(24-plan-key).json"
}

# Only the flows whose own command log names the lost driver come back, and the exit says something else failed too.
ios_driver_lost_picks_only_the_connection() {
  # shellcheck source=lib.ios.sh
  . ./lib.ios.sh
  local dir out result=0
  dir="$(mktemp -d)"
  driver_lost_fixture "$dir"
  out="$(ios_driver_lost_flows "$dir/maestro-pass1.xml" "$dir/maestro-pass1" \
    flows/01-login.yaml flows/02-register-invite.yaml flows/17-api-token.yaml flows/24-plan-key.yaml)" || result=$?
  rm -rf "$dir"
  [ "$result" -eq 1 ] || return 1
  [ "$out" = "$(printf 'flows/02-register-invite.yaml\nflows/24-plan-key.yaml')" ]
}

# The retry re-runs the lost flows alone, and clears the pass only when nothing else failed and the re-run passed.
ios_retry_clears_only_a_pure_driver_loss() {
  # shellcheck source=lib.ios.sh
  . ./lib.ios.sh
  local ran="" retry_status=0 result=0
  run_maestro() { ran="$1 ${*:3}"; return "$retry_status"; }
  OUT_DIR="$(mktemp -d)"
  driver_lost_fixture "$OUT_DIR"
  # Mixed: 17 failed for real, so the pass stays failed even though the re-run of 02 and 24 passed.
  ios_retry_driver_lost pass1 env 1 flows/02-register-invite.yaml flows/17-api-token.yaml flows/24-plan-key.yaml \
    2>/dev/null || result=$?
  [ "$result" -eq 1 ] || return 1
  [ "$ran" = "pass1-retry flows/02-register-invite.yaml flows/24-plan-key.yaml" ] || return 1
  # Pure driver loss: the re-run decides.
  rm "$OUT_DIR/maestro-pass1/.maestro/tests/2026-10-02_140039/commands-(17-api-token).json"
  sed -i.bak '/17-api-token/d' "$OUT_DIR/maestro-pass1.xml"
  result=0
  ios_retry_driver_lost pass1 env 1 flows/02-register-invite.yaml flows/24-plan-key.yaml 2>/dev/null || result=$?
  [ "$result" -eq 0 ] || return 1
  retry_status=1
  result=0
  ios_retry_driver_lost pass1 env 1 flows/02-register-invite.yaml flows/24-plan-key.yaml 2>/dev/null || result=$?
  [ "$result" -eq 1 ] || return 1
  # Nothing lost: no re-run, the pass keeps its status.
  ran=""
  printf '[]' >"$OUT_DIR/maestro-pass1/.maestro/tests/2026-10-02_140039/commands-(24-plan-key).json"
  printf '[]' >"$OUT_DIR/maestro-pass1/.maestro/tests/2026-10-02_140039/commands-(02 register with an invite).json"
  result=0
  ios_retry_driver_lost pass1 env 1 flows/02-register-invite.yaml flows/24-plan-key.yaml 2>/dev/null || result=$?
  rm -rf "$OUT_DIR"
  [ "$result" -eq 1 ] && [ -z "$ran" ]
}

# seed.sh's stale sweep: every run's e2e-* inventory older than 6 h goes, whoever made it; younger ones
# (a concurrent run's), other names and ones the seed owner does not own stay; a failed delete is skipped.
prune_sweeps_every_runs_stale_inventories() (
  TALDRO_E2E_BASE_URL=http://stub TALDRO_E2E_SEED_TOKEN=stub RUN_ID=test OUT_DIR="$(mktemp -d)"
  # shellcheck source=seed.sh
  . ./seed.sh
  local ago7 ago5 deleted=""
  ago7="$(date -u -d '7 hours ago' +%Y-%m-%dT%H:%M:%S.123456Z)"
  ago5="$(date -u -d '5 hours ago' +%Y-%m-%dT%H:%M:%S+00:00)"
  api() {
    [ "$1 $2" = "GET /inventories" ] || exit 99
    jq -nc --arg o "$ago7" --arg y "$ago5" '[
      {id:"old-run-a", name:"e2e-20260930-1", role:"owner", created_at:$o},
      {id:"old-fails", name:"e2e-20260930-2-other", role:"owner", created_at:$o},
      {id:"old-run-b", name:"e2e-20260929-9-p2", role:"owner", created_at:$o},
      {id:"concurrent", name:"e2e-20261002-1", role:"owner", created_at:$y},
      {id:"not-e2e", name:"Home", role:"owner", created_at:$o},
      {id:"not-owner", name:"e2e-foreign", role:"editor", created_at:$o}]'
  }
  api_try() {
    [ "$1" = DELETE ] || exit 99
    [ "$2" != /inventories/old-fails ] || { HTTP_STATUS=500; return 1; }
    printf '%s\n' "$2" >>"$OUT_DIR/deleted"
  }
  log() { :; }
  prune_old
  deleted="$(sort "$OUT_DIR/deleted" | tr '\n' ' ')"
  [ "$deleted" = "/inventories/old-run-a /inventories/old-run-b " ] || { echo "deleted: $deleted" >&2; exit 1; }
  printf 'PASS %s\n' prune_sweeps_every_runs_stale_inventories
)

# The simulator skips only the camera flows: 26 (receipt) pastes its text, and it runs on iOS (lib.ios.sh says why).
ios_filter_keeps_the_receipt_flow() {
  unset IOS_SKIP_FLOWS
  # shellcheck source=lib.ios.sh
  . ./lib.ios.sh
  local out
  out="$(printf '%s\n' flows/04-create-item-properties.yaml flows/05-photo.yaml flows/09-camera-mode.yaml \
    flows/22-photo-draft.yaml flows/25-find-by-photo.yaml flows/26-receipt.yaml flows/27-printers-remove-agent.yaml |
    ios_filter_flows)"
  [ "$out" = "$(printf 'flows/04-create-item-properties.yaml\nflows/26-receipt.yaml\nflows/27-printers-remove-agent.yaml')" ]
}

run_case bounded_adb
run_case wedged_qemu_recovers
run_case surviving_qemu_never_reboots
run_case booting_qemu_is_reused
run_case exited_qemu_cold_boots
run_case shutdown_escalates_when_adb_times_out
run_case probe_time_counts_toward_boot_deadline
run_case every_runflow_reference_resolves
run_case the_ai_flow_is_opt_in
run_case the_plan_flow_is_opt_in
run_case the_delete_account_flow_runs_only_by_name
run_case free_space_reads_device_df
run_case low_storage_wipes_once
run_case enough_storage_never_wipes
run_case still_low_after_wipe_fails
run_case wipe_flag_only_when_asked
run_case error_dialogs_hidden_every_run
run_case stale_anr_dialog_reboots
run_case display_settings_reset_every_run
run_case ios_driver_lost_picks_only_the_connection
run_case ios_retry_clears_only_a_pure_driver_loss
run_case ios_filter_keeps_the_receipt_flow
prune_sweeps_every_runs_stale_inventories
