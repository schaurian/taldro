#!/usr/bin/env bash
# The simulator half of app/e2e/run.sh (iOS design, "Testing"): the iOS twin of lib.sh's AVD functions.
# Sourced by run.sh when --platform ios, never executed. macOS only.

SIM_NAME="${IOS_SIM_NAME:-taldro-e2e}"
SIM_DEVICE="${IOS_SIM_DEVICE:-iPhone 17}"
IOS_APP_ID="com.taldro.app.debug"
# What a simulator cannot do, and nothing else. 05, 09, 22 and 25 need a camera, which no simulator has (22
# is the photo-draft flow and 25 the find by photo; the whole subject of each is a capture). 26 (receipt) RUNS
# here: New item's capture stage does open on a simulator (Gallery / Take photo, with AI read a receipt above), and
# the flow pastes the receipt's text rather than photographing it (passed on w7, run 20261212T023043Z).
#
# 18 (export) and 23 (import) RUN here since the iOS document picker landed (#9). The picker is a remote,
# out-of-process view: Maestro's hierarchy does not contain it, so no text or id inside it can be asserted or
# tapped. It does take taps by position, and the flows' `when: platform: iOS` blocks do exactly that -- Save at
# the top right of the export picker, the picker's Search field, and the first search result -- on the run's own
# simulator model (IOS_SIM_DEVICE, iPhone 17 by default). The fixture is copied into the simulator's
# "On My iPhone" storage (`ios_files_dir`), and check-export.sh reads the export back from there.
#
# NFC is not in this list because no flow needs a reader: tags arrive through the debug build's
# `taldro-debug://scan` injector on both platforms. What the flows do differently on iOS lives in their
# `when: platform: iOS` blocks and in subflows/ios-back.yaml and subflows/ios-settle.yaml; what the app needed is
# in #145's PRs (the Keychain read, the ad-hoc signed simulator build, the tag field's Done).
IOS_SKIP_FLOWS="${IOS_SKIP_FLOWS:-05,09,22,25}"

# The simulator's "On My iPhone" folder on the host, created if the Files provider has not made it yet: what the
# document picker lists under Browse > On My iPhone and in Recents. Needs MAESTRO_DEVICE (ensure_simulator).
ios_files_dir() {
  local group
  group="$(xcrun simctl get_app_container "$MAESTRO_DEVICE" com.apple.DocumentsApp groups 2>/dev/null |
    awk '$1 == "group.com.apple.FileProvider.LocalStorage" { $1 = ""; sub(/^ /, ""); print; exit }')"
  [ -n "$group" ] || die "no Files local storage on simulator $MAESTRO_DEVICE"
  mkdir -p "$group/File Provider Storage"
  printf '%s\n' "$group/File Provider Storage"
}

# The udid of the named simulator, or the empty string. `simctl create` is idempotent only in the
# sense that a second call makes a SECOND device with the same name, so the lookup comes first.
ios_udid() {
  xcrun simctl list devices -j |
    python3 -c 'import json,sys;d=json.load(sys.stdin)["devices"];print(next((x["udid"] for r in d.values() for x in r if x["name"]==sys.argv[1]),""))' \
      "$SIM_NAME"
}

ensure_simulator() {
  command -v xcrun >/dev/null || die "xcrun not found; this needs Xcode on macOS"
  MAESTRO_DEVICE="$(ios_udid)"
  if [ -z "$MAESTRO_DEVICE" ]; then
    local runtime device_type
    runtime="$(xcrun simctl list runtimes -j |
      python3 -c 'import json,sys;r=[x for x in json.load(sys.stdin)["runtimes"] if x["isAvailable"] and x["platform"]=="iOS"];print(r[-1]["identifier"] if r else "")')"
    [ -n "$runtime" ] || die "no available iOS runtime; install one from Xcode > Settings > Components"
    device_type="$(xcrun simctl list devicetypes -j |
      python3 -c 'import json,sys;t=json.load(sys.stdin)["devicetypes"];print(next((x["identifier"] for x in t if x["name"]==sys.argv[1]),""))' \
        "$SIM_DEVICE")"
    [ -n "$device_type" ] || die "no simulator device type named '$SIM_DEVICE'"
    MAESTRO_DEVICE="$(xcrun simctl create "$SIM_NAME" "$device_type" "$runtime")"
    log "created simulator $SIM_NAME ($MAESTRO_DEVICE)"
  fi
  export MAESTRO_DEVICE
  # `bootstatus -b` boots AND waits; on an already-booted device it returns at once. There is no
  # equivalent of the AVD snapshot guard here -- a simulator is a process tree, not a disk image, so
  # none of lib.sh's qemu_alive machinery has a counterpart and a second run simply reuses the device.
  xcrun simctl bootstatus "$MAESTRO_DEVICE" -b >"$OUT_DIR/simulator.log" 2>&1 ||
    die "simulator $SIM_NAME did not boot (see $OUT_DIR/simulator.log)"
  log "simulator $SIM_NAME ($MAESTRO_DEVICE) booted"
}

install_ios_app() {
  "$ROOT/app/iosApp/build.sh" --simulator || die "the iOS app did not build"
  local app="$ROOT/app/iosApp/build/Build/Products/Debug-iphonesimulator/taldro.app"
  [ -d "$app" ] || die "no taldro.app at $app"
  # Uninstall first: `simctl install` over an existing bundle keeps the container, and flow 01 asserts
  # signin.root after `clearState: true`. The Keychain item outlives even this, which is exactly what
  # KeychainTokenStore's install-id rule is for.
  xcrun simctl uninstall "$MAESTRO_DEVICE" "$IOS_APP_ID" >/dev/null 2>&1 || true
  xcrun simctl install "$MAESTRO_DEVICE" "$app"
  log "installed $IOS_APP_ID on $MAESTRO_DEVICE"
}

# ios_answer_open_prompt: answer iOS's one-time "Open in "taldro"?" for `taldro-debug://` links before pass 1
# (flows/subflows/ios-open-prompt.yaml says why once is enough). A failure here is logged, not fatal: a flow that
# then meets the alert fails on its own, with the alert in its screenshot.
ios_answer_open_prompt() {
  maestro --device "$MAESTRO_DEVICE" test -e "APP_ID=$APP_ID" "$E2E_DIR/flows/subflows/ios-open-prompt.yaml" \
    >"$OUT_DIR/ios-open-prompt.log" 2>&1 ||
    log "the open-link prompt could not be answered; see $OUT_DIR/ios-open-prompt.log"
}

collect_ios_logs() {
  # The simulator's unified log, filtered to this app; the counterpart of `adb logcat -d`.
  xcrun simctl spawn "$MAESTRO_DEVICE" log show --last 30m --style compact \
    --predicate "subsystem CONTAINS 'taldro' OR process == 'taldro'" >"$OUT_DIR/simulator-log.txt" 2>&1 || true
}

kill_simulator() {
  xcrun simctl shutdown "$MAESTRO_DEVICE" >/dev/null 2>&1 || true
}

# The pass-1 selection minus what a simulator cannot do, preserving file-name order. Reads stdin.
ios_filter_flows() {
  local pattern
  pattern="$(printf '%s' "$IOS_SKIP_FLOWS" | sed 's/,/|/g')"
  grep -Ev "/($pattern)-" || true
}

# The one Maestro failure that says nothing about the app: the XCUITest driver Maestro installs on the simulator
# went away mid-flow. Run pr388-ios-r6 lost it in flow 24, in the middle of a view-hierarchy request after nine
# passing steps, and the same flow passed on the re-run. Maestro reports it as "Unknown error" in the JUnit file, so
# the report cannot tell it from a real failure; the flow's commands-(<name>).json in the debug output carries the
# message. Port 7001 is the driver's (Maestro's "Selected device ... using port 7001").
IOS_DRIVER_LOST='Failed to connect to /127.0.0.1:7001'

# ios_driver_lost_flows <junit xml> <debug dir> <flow files...>: of the given flow files, the ones whose failure was
# the lost driver connection, one per line. Exit 0 when that accounts for every failure in the report, 1 when any
# flow failed on something else (or the report is unreadable), so the caller knows whether a re-run can clear the pass.
# A testcase is matched to its file by the flow number its name starts with: `name:` headers ("02 register with an
# invite") keep the number, file names are `NN[a-z]-...yaml`.
ios_driver_lost_flows() {
  python3 - "$IOS_DRIVER_LOST" "$@" <<'PY'
import os, re, sys
import xml.etree.ElementTree as ET

needle, junit, debug, files = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4:]
try:
    cases = ET.parse(junit).getroot().iter("testcase")
except (OSError, ET.ParseError):
    sys.exit(1)
logs = {}
for top, _, names in os.walk(debug):
    for n in names:
        if n.startswith("commands-(") and n.endswith(").json"):
            logs[n[len("commands-("):-len(").json")]] = os.path.join(top, n)
lost, other = [], 0
for case in cases:
    if case.find("failure") is None and case.find("error") is None:
        continue
    name = case.get("name", "")
    path = logs.get(name)
    with_needle = False
    if path:
        with open(path, encoding="utf-8", errors="replace") as f:
            with_needle = needle in f.read()
    number = re.match(r"(\d+[a-z]?)[- ]", name)
    match = [p for p in files if number and os.path.basename(p).startswith(number.group(1) + "-")]
    if with_needle and len(match) == 1:
        lost.append(match[0])
    else:
        other += 1
for p in lost:
    print(p)
sys.exit(1 if other else 0)
PY
}

# ios_retry_driver_lost <label> <env file> <status> <flow files...>: after a failed Maestro pass, run the flows that
# failed ONLY on the lost driver once more, in a fresh `maestro test` (which installs and starts a new driver), as
# "<label>-retry". Nothing that failed on an assertion is re-run, and the pass stays failed if anything did: the
# retry clears the pass only when the driver accounts for every failure AND every re-run flow passes. Returns the
# status the pass ends with.
ios_retry_driver_lost() {
  local label="$1" env_file="$2" status="$3" lost all_lost=0
  shift 3
  lost="$(ios_driver_lost_flows "$OUT_DIR/maestro-$label.xml" "$OUT_DIR/maestro-$label" "$@")" || all_lost=1
  [ -n "$lost" ] || return "$status"
  local retry=() line
  while IFS= read -r line; do retry+=("$line"); done <<<"$lost"
  log "$label: the simulator's driver dropped the connection in ${#retry[@]} flow(s); running them once more: $(basename -a "${retry[@]}" | paste -sd, -)"
  run_maestro "$label-retry" "$env_file" "${retry[@]}" || return $?
  [ "$all_lost" -eq 0 ] || return "$status"
  return 0
}
