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

# Flows 21, 22 and 25 are in the default selection only where the owner's credentials are.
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
  for number in 21 22 25; do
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
    *"flows 21, 22 and 25 SKIPPED"*) return 0 ;;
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
