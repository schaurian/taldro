#!/usr/bin/env bash
# The simulator half of app/e2e/run.sh (iOS design, "Testing"): the iOS twin of lib.sh's AVD functions.
# Sourced by run.sh when --platform ios, never executed. macOS only.

SIM_NAME="${IOS_SIM_NAME:-taldro-e2e}"
SIM_DEVICE="${IOS_SIM_DEVICE:-iPhone 17}"
IOS_APP_ID="com.taldro.app.debug"
# What a simulator cannot do, and nothing else. 05, 09, 22 and 25 need a camera, which no simulator has (22
# is the photo-draft flow and 25 the find by photo; the whole subject of each is a capture). 18 and 23 need
# a document picker: iOS's
# `rememberFileExporter` and `rememberFilePicker` are still the stubs that answer "cancelled"
# (FileExport.ios.kt, FilePick.ios.kt). The SHARED code they drive does compile for Apple --
# `:shared:compileKotlinIosArm64` proves the `expect`/`actual` pairs are whole -- so what is skipped is the
# picker and not the feature. The surfaces these six stand in for are verified by hand on a device before a
# TestFlight build.
#
# Every other flow runs on the simulator and passed in run ios-a1 (2026-09-25: 01-04, 06-08, 10-17, 19-21,
# 24, and 07 + 08 again without the index). NFC is not in this list because no flow needs a reader: tags
# arrive through the debug build's `taldro-debug://scan` injector on both platforms. What the flows do
# differently on iOS lives in their `when: platform: iOS` blocks and in subflows/ios-back.yaml and
# subflows/ios-settle.yaml; what the app needed is in #145's PRs (the Keychain read, the ad-hoc signed
# simulator build, the tag field's Done).
IOS_SKIP_FLOWS="${IOS_SKIP_FLOWS:-05,09,18,22,23,25}"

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
