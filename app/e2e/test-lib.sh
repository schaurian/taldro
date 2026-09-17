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

run_case bounded_adb
run_case wedged_qemu_recovers
run_case surviving_qemu_never_reboots
run_case booting_qemu_is_reused
run_case exited_qemu_cold_boots
run_case shutdown_escalates_when_adb_times_out
run_case probe_time_counts_toward_boot_deadline
