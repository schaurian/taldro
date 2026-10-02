#!/usr/bin/env bash
# The App Store screenshots, on a Mac (w7): docs/store/capture/capture-ios.sh <en|de> <inventory id> <out dir>
# Needs the debug app built (app/iosApp/build.sh --simulator), Maestro, and in the environment
# TALDRO_E2E_BASE_URL, TALDRO_E2E_OWNER_EMAIL, TALDRO_E2E_OWNER_PASSWORD (the account seed-demo.sh seeded).
# Shoots on an "iPhone 17 Pro Max" simulator (6.9", 1320 x 2868) named taldro-store-69, four light screens and
# one dark, then derives the 6.5" set (1284 x 2778) from them.
set -euo pipefail
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$DIR/../../.." && pwd)"
# shellcheck source=docs/store/capture/lang.sh
. "$DIR/lang.sh"
LANG_CODE="$1"; INV="$2"; OUT="$(mkdir -p "$3" && cd "$3" && pwd)"
lang_vars "$LANG_CODE"
APP="$ROOT/app/iosApp/build/Build/Products/Debug-iphonesimulator/taldro.app"
[ -d "$APP" ] || { echo "build first: app/iosApp/build.sh --simulator" >&2; exit 1; }
IOS_SIM_NAME=taldro-store-69 "$ROOT/app/iosApp/run-sim.sh" --device-name "iPhone 17 Pro Max" \
  --base-url "$TALDRO_E2E_BASE_URL" >/dev/null 2>&1 || true
UDID="$(xcrun simctl list devices -j | python3 -c 'import json,sys;print(next(x["udid"] for r in json.load(sys.stdin)["devices"].values() for x in r if x["name"]=="taldro-store-69"))')"
xcrun simctl install "$UDID" "$APP"
xcrun simctl status_bar "$UDID" override --time 9:41 --batteryState charged --batteryLevel 100 --cellularBars 4 --wifiBars 3
run() {
  (cd "$DIR" && maestro --device "$UDID" test -e APP_ID=com.taldro.app.debug -e BASE_URL="$TALDRO_E2E_BASE_URL" \
    -e FORCE_NO_INDEX=false -e E2E_OWNER_EMAIL="$TALDRO_E2E_OWNER_EMAIL" -e E2E_OWNER_PASSWORD="$TALDRO_E2E_OWNER_PASSWORD" \
    -e E2E_INVENTORY_ID="$INV" -e OUT="$OUT/6.9" -e BOX_TAG="$BOX_TAG" \
    -e ASK_Q="$ASK_Q" "$@")
}
mkdir -p "$OUT/6.9" "$OUT/6.5"
xcrun simctl ui "$UDID" appearance light; sleep 4
run shots.yaml
xcrun simctl ui "$UDID" appearance dark; sleep 4
run -e NAME=04-box-dark box.yaml
xcrun simctl ui "$UDID" appearance light
# 6.5": scale to 1284 wide (1284 x 2790) and trim 6 px top and bottom; the aspect ratios differ by 0.4 %.
for f in "$OUT"/6.9/*.png; do
  sips -Z 2790 "$f" --out "$OUT/6.5/$(basename "$f")" >/dev/null
  sips -c 2778 1284 "$OUT/6.5/$(basename "$f")" >/dev/null
done
sips -g pixelWidth -g pixelHeight "$OUT"/6.9/*.png "$OUT"/6.5/*.png | paste - - - | awk '{print $1, $3"x"$5}'
