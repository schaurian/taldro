#!/usr/bin/env bash
# The simulator half of app/e2e/run.sh (iOS design, "Testing"): the iOS twin of lib.sh's AVD functions.
# Sourced by run.sh when --platform ios, never executed. macOS only.

SIM_NAME="${IOS_SIM_NAME:-taldro-e2e}"
SIM_DEVICE="${IOS_SIM_DEVICE:-iPhone 17}"
IOS_APP_ID="com.taldro.app.debug"
# 05, 09 and 22 need a camera, which no simulator has; 18 needs a document picker, and iOS's
# `rememberFileExporter` is still the stub that answers "cancelled" (FileExport.ios.kt). 22 is the
# photo-draft flow and its whole subject is a capture, so there is nothing of it left on a simulator.
# 23 imports an inventory: the same document picker as 18, from the other side, and iOS's
# `rememberFilePicker` is the stub that answers "cancelled" (FilePick.ios.kt). The SHARED code it drives
# does compile for Apple -- `:shared:compileKotlinIosArm64` is what proves the `expect`/`actual` pair is
# whole -- so what is skipped is the picker and not the feature.
# 21 asks taldro: it needs the owner's credentials and a real provider, and iOS's `SpeechRecogniser` and
# `Speaker` actuals are stubs while iOS is parked -- so the surfaces it stands in for are verified by hand
# on a device before a TestFlight build, like the other two.
# They stay Android-only, and the surfaces they stand in for are verified by hand on a device before a
# TestFlight build. iOS is parked at the owner's request; nothing in the AI slice is iOS-specific, and
# `:shared:compileKotlinIosArm64` is what proves the shared code still builds there.
# 24 redeems a plan key: it relies on Android's BACK-based `hideKeyboard` rule and has never run on a simulator.
IOS_SKIP_FLOWS="${IOS_SKIP_FLOWS:-05,09,18,19,21,22,23,24}"

# NOT skipped, and deliberately not added to the list above: seven flows still FAIL on the simulator
# and the run is red because of them. They are left failing, and named here with what each one is
# actually blocked on, because a skip would say "a simulator cannot do this" -- which is true of 05,
# 09 and 18 and false of every line below. Last measured on run ios-r5 (7 of 14 passed: 01, 03, 08,
# 10, 11b, 12, 14; the 3 that passed before this branch were 01, 03, 12).
#
#   02  The cold restart does not bring the session back. `launchApp: clearState: false, stopApp:
#       true` relaunches signed OUT and the flow fails on `scan.root` with SignIn up, so either the
#       Keychain item or KeychainTokenStore's install-id rule does not survive what Maestro's
#       `clearState` did to the container earlier in the same flow. App side, not flow side.
#   04  `item.back` is tapped but the app stays on Item: the flow has just scrolled to
#       `item.prop.0`, so the top bar is off screen. The node is still in the semantics tree, so
#       Maestro reports the tap COMPLETED and the tap lands nowhere -- the same "the node is real but
#       off screen" shape flow 02 hit on `signin.displayName`. Needs a scroll back up first.
#   06  The drag on `resolve.handle` (3.3) loses the sheet: after `swipe ... direction: UP` on the
#       handle, `resolve.create` is gone. On Android the same drag expands the sheet and keeps it.
#   07  The Here sheet's `resolve.parent` is visible but does not contain the box name the flow
#       asserts, so the parent crumb renders differently here.
#   11a `resolve.create` is gone by the time it is tapped, right after the iOS keyboard-hide Enter:
#       the Done action appears to take the Unknown sheet with it, or to let its 8 s timer resume.
#   13  No back target at all on that screen (`Element not found: .*\.back`), so the iOS substitute
#       for Back has nothing to tap there.
#   15  The injected scan of the new number tag never resolves to `In this inventory`.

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
