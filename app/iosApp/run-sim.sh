#!/usr/bin/env bash
# Boots a simulator, installs the debug app and launches it against an API (iOS design, "Rollout" 1).
#   app/iosApp/run-sim.sh [--device-name "iPhone 17"] [--base-url https://staging.api.taldro.com] [--shots DIR]
# With --shots it also captures one PNG per appearance, which is what a PR carries.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DEVICE_NAME="${IOS_SIM_DEVICE:-iPhone 17}"
SIM_NAME="${IOS_SIM_NAME:-taldro-sim}"
BASE_URL="${TALDRO_E2E_BASE_URL:-}"
SHOTS=""

while [ $# -gt 0 ]; do
  case "$1" in
    --device-name) DEVICE_NAME="$2"; shift 2 ;;
    --base-url) BASE_URL="$2"; shift 2 ;;
    --shots) SHOTS="$2"; shift 2 ;;
    -h|--help) sed -n '2,4p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 1 ;;
  esac
done

: "${BASE_URL:?set --base-url or TALDRO_E2E_BASE_URL (an origin)}"

"$ROOT/app/iosApp/build.sh" --simulator
APP="$ROOT/app/iosApp/build/Build/Products/Debug-iphonesimulator/taldro.app"
[ -d "$APP" ] || { echo "no taldro.app at $APP" >&2; exit 1; }

# One named device, reused across runs. `simctl create` is idempotent only in the sense that a second
# call makes a SECOND device with the same name, which then makes `-devicename` ambiguous for Maestro;
# so the udid is looked up first and a device is created only when there is none.
UDID="$(xcrun simctl list devices -j |
  python3 -c 'import json,sys;d=json.load(sys.stdin)["devices"];print(next((x["udid"] for r in d.values() for x in r if x["name"]==sys.argv[1]),""))' "$SIM_NAME")"
if [ -z "$UDID" ]; then
  RUNTIME="$(xcrun simctl list runtimes -j |
    python3 -c 'import json,sys;r=[x for x in json.load(sys.stdin)["runtimes"] if x["isAvailable"] and x["platform"]=="iOS"];print(r[-1]["identifier"] if r else "")')"
  [ -n "$RUNTIME" ] || { echo "no available iOS runtime; install one from Xcode > Settings > Components" >&2; exit 1; }
  DEVICE_TYPE="$(xcrun simctl list devicetypes -j |
    python3 -c 'import json,sys;t=json.load(sys.stdin)["devicetypes"];print(next((x["identifier"] for x in t if x["name"]==sys.argv[1]),""))' "$DEVICE_NAME")"
  [ -n "$DEVICE_TYPE" ] || { echo "no simulator device type named '$DEVICE_NAME'" >&2; exit 1; }
  UDID="$(xcrun simctl create "$SIM_NAME" "$DEVICE_TYPE" "$RUNTIME")"
  echo "[ios] created $SIM_NAME ($UDID) on $RUNTIME"
fi
export IOS_SIM_UDID="$UDID"

xcrun simctl bootstatus "$UDID" -b
xcrun simctl install "$UDID" "$APP"
echo "[ios] $SIM_NAME ($UDID) booted with taldro installed"

APP_ID="com.taldro.app.debug"

launch() {
  xcrun simctl terminate "$UDID" "$APP_ID" >/dev/null 2>&1 || true
  # `-key value`: iOS puts launch arguments into NSUserDefaults' NSArgumentDomain, which is exactly
  # where IosAppHost reads base_url and force_no_index from. `debug` is not one of them -- it is the
  # bundle id, so a Debug build is a debug build whatever anyone passes.
  xcrun simctl launch "$UDID" "$APP_ID" \
    -base_url "$BASE_URL" -force_no_index false >/dev/null
}

# `simctl launch` returns as soon as the process exists, which is well before the first frame; and an
# appearance change restarts SpringBoard, which kills whatever was in front of it. The first run of
# this script screenshotted the home screen for exactly that reason, and the second one did it again
# with a launchctl poll that never matched (the simulator does not list a UIKitApplication job). So
# the waits are plain and on both sides of the launch. The second one also outlasts a system
# notification banner, which lives about five seconds and covered the top of the first screenshot.
SETTLE_AFTER_APPEARANCE_S=4
SETTLE_AFTER_LAUNCH_S=12

if [ -z "$SHOTS" ]; then
  launch
  echo "[ios] launched against $BASE_URL; IOS_SIM_UDID=$UDID"
  exit 0
fi

mkdir -p "$SHOTS"
# A fixed status bar, so two runs of this script differ only where the app differs.
xcrun simctl status_bar "$UDID" override \
  --time "9:41" --batteryState charged --batteryLevel 100 --cellularBars 4 --wifiBars 3 || true
for appearance in light dark; do
  xcrun simctl ui "$UDID" appearance "$appearance"
  sleep "$SETTLE_AFTER_APPEARANCE_S"
  launch
  sleep "$SETTLE_AFTER_LAUNCH_S"
  xcrun simctl io "$UDID" screenshot "$SHOTS/signin-$appearance.png" >/dev/null
  echo "[ios] wrote $SHOTS/signin-$appearance.png"
done
echo "[ios] screenshots in $SHOTS; drive the remaining surfaces by hand and re-run simctl io per screen"
