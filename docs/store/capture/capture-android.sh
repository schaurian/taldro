#!/usr/bin/env bash
# The Google Play phone screenshots, on w0's emulator:
#   w0-build <ref> 'bash docs/store/capture/capture-android.sh <en|de> <inventory id> <out dir>  # maestro'
# (the "maestro" in the command is what makes w0-build give the run the exclusive emulator slot).
# Needs TALDRO_E2E_BASE_URL, TALDRO_E2E_OWNER_EMAIL, TALDRO_E2E_OWNER_PASSWORD (w0-build installs .env.e2e).
# Takes the e2e emulator lock, installs this ref's debug app, shoots at 1080 x 2160 (exactly the Play maximum
# aspect, 2:1), five light screens and one dark, and puts the device's size, density and theme back.
set -euo pipefail
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$DIR/../../.." && pwd)"
. "$ROOT/app/e2e/lib.sh"
# shellcheck source=docs/store/capture/lang.sh
. "$DIR/lang.sh"
LANG_CODE="$1"; INV="$2"; OUT="$(mkdir -p "$3" && cd "$3" && pwd)"
lang_vars "$LANG_CODE"
export OUT_DIR="${OUT_DIR:-/tmp/taldro-store-emulator}"  # lib.sh keeps the emulator log there
if [ -f "$ROOT/.env.e2e" ]; then set -a; . "$ROOT/.env.e2e"; set +a; fi

# The emulator lock, held the way app/e2e/run.sh holds it: a holder process keeps the descriptor, so the
# emulator this may boot does not inherit it and keep the lock after this script ends.
exec 9>"${TALDRO_E2E_LOCK:-/tmp/taldro-e2e.lock}"
flock -w 3600 9 || die "gave up waiting for the emulator lock"
bash -c "while kill -0 $$ 2>/dev/null; do sleep 2 9>&-; done" &
HOLDER=$!
exec 9>&-

ensure_sdk
ensure_avd
ensure_emulator
prepare_device
# Another lane's run may have left a newer build on the shared emulator, which installDebug refuses as a downgrade.
adb_run uninstall com.taldro.app.debug >/dev/null 2>&1 || true
(cd "$ROOT/app" && ./gradlew --no-daemon -q :androidApp:installDebug)

FONT_SCALE="$(adb_run shell settings get system font_scale | tr -d '\r')"
log "font_scale was ${FONT_SCALE}; shooting at 1.0"
restore() {
  adb_run shell settings put system font_scale "${FONT_SCALE:-1.0}" || true
  adb_run shell wm size reset || true
  adb_run shell wm density reset || true
  adb_run shell cmd uimode night no || true
  adb_run shell am broadcast -a com.android.systemui.demo -e command exit >/dev/null || true
  kill "$HOLDER" 2>/dev/null || true
}
trap restore EXIT
adb_run shell settings put system font_scale 1.0
adb_run shell wm size 1080x2160
adb_run shell wm density 420
adb_run shell settings put global sysui_demo_allowed 1
for c in "clock -e hhmm 0941" "battery -e level 100 -e plugged false" "network -e wifi hide" "network -e mobile hide" "notifications -e visible false"; do
  # shellcheck disable=SC2086
  adb_run shell am broadcast -a com.android.systemui.demo -e command $c >/dev/null
done
# The photo find by photo picks: the same sleeping bag as the demo item, photographed differently.
PHOTO="$OUT/.find-photo.png"
curl -sSf -A "taldro-store-demo/1.0 (https://taldro.com)" -G 'https://commons.wikimedia.org/w/api.php' \
  --data-urlencode 'titles=File:Compactsleepingbag - sleeping bag without background.png' \
  -d action=query -d prop=imageinfo -d iiprop=url -d iiurlwidth=1200 -d format=json |
  jq -r '.query.pages[].imageinfo[0].thumburl' | xargs curl -sSf -A "taldro-store-demo/1.0" -o "$PHOTO"
adb_run shell rm -f /sdcard/Pictures/taldro-find.png
adb_run push "$PHOTO" /sdcard/Pictures/taldro-find.png >/dev/null
adb_run shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/taldro-find.png >/dev/null
rm -f "$PHOTO"

run() {
  (cd "$DIR" && maestro --device "$ANDROID_SERIAL" test -e APP_ID=com.taldro.app.debug \
    -e BASE_URL="$TALDRO_E2E_BASE_URL" -e FORCE_NO_INDEX=false -e E2E_OWNER_EMAIL="$TALDRO_E2E_OWNER_EMAIL" \
    -e E2E_OWNER_PASSWORD="$TALDRO_E2E_OWNER_PASSWORD" -e E2E_INVENTORY_ID="$INV" -e OUT="$OUT" \
    -e BOX_TAG="$BOX_TAG" -e ASK_Q="$ASK_Q" "$@")
}
run shots.yaml
# shots.yaml launches with a cleared state, which takes the camera grant back; the AI photo sheet then opens on the
# system's permission dialog, over the Gallery button the next flow taps. Grant it again before that flow.
adb_run shell pm grant com.taldro.app.debug android.permission.CAMERA
run android-extra.yaml
adb_run shell cmd uimode night yes
sleep 3
run -e NAME=06-box-dark box.yaml
adb_run shell cmd uimode night no
for f in "$OUT"/*.png; do echo "$f $(file -b "$f" | cut -d, -f2)"; done
