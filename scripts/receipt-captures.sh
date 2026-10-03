#!/usr/bin/env bash
# #377 P5: the receipt captures RC01-RC05, web and Android, light and dark, into
# docs/superpowers/specs/web-parity-shots/.
#
#   w0-build <ref> 'bash scripts/receipt-captures.sh; echo "EXIT=$?"'
#
# Web: the production bundle under `vite preview`, every API request answered from fixtures
# (ui/web/scripts/receipt-shots.mjs). Android: `ReceiptShotsTest` on the shared emulator, which must
# already be booted (run `app/e2e/run.sh` first); the e2e lock is taken for the device part, and the
# PNGs are pulled with `run-as` before anything else can clear the app's files.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
ROOT=$PWD
SHOTS=docs/superpowers/specs/web-parity-shots
PW="${PW:-/home/schaurian/pw/node_modules/playwright-core/index.mjs}"
PORT="${RECEIPT_SHOTS_PORT:-5189}"
LOG="$(mktemp -d)"

echo "== web"
(cd ui/web && npm ci --silent >"$LOG/npm.log" 2>&1 && npm run build >"$LOG/build.log" 2>&1)
(cd ui/web && exec npx vite preview --port "$PORT" --strictPort --host 127.0.0.1 >"$LOG/preview.log" 2>&1) &
PREVIEW=$!
trap 'kill "$PREVIEW" 2>/dev/null || true' EXIT
for _ in $(seq 1 60); do curl -fsS "http://127.0.0.1:$PORT/" >/dev/null 2>&1 && break; sleep 1; done
(cd ui/web && BASE="http://127.0.0.1:$PORT" PLAYWRIGHT_MODULE="$PW" node scripts/receipt-shots.mjs)

echo "== android"
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
SERIAL="${ANDROID_SERIAL:-emulator-5554}"
# The lock's descriptor is closed for every child (`9>&-`): an adb server or a Gradle daemon that
# inherited it would hold the device past this script (see app/e2e/run.sh).
exec 9>"${TALDRO_E2E_LOCK:-/tmp/taldro-e2e.lock}"
flock -w 3600 9
[ "$(adb -s "$SERIAL" shell getprop sys.boot_completed 9>&- | tr -d '\r')" = "1" ] ||
  { echo "the emulator $SERIAL is not booted: run app/e2e/run.sh first" >&2; exit 1; }
(cd app && ANDROID_SERIAL="$SERIAL" ./gradlew --no-daemon --console=plain -q \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.ReceiptShotsTest \
  :androidApp:connectedDebugAndroidTest 9>&-)
for n in 1 2 3 4 5; do
  for mode in light dark; do
    name="RC0$n-android-$mode"
    adb -s "$SERIAL" exec-out run-as com.taldro.app.debug cat "files/brand-screenshots/$name.png" \
      >"$ROOT/$SHOTS/$name.png" 9>&-
    [ -s "$ROOT/$SHOTS/$name.png" ] || { echo "missing $name" >&2; exit 1; }
    echo "$ROOT/$SHOTS/$name.png"
  done
done
