#!/usr/bin/env bash
# Shared helpers for app/e2e/run.sh: SDK paths, the taldro-e2e AVD, the emulator and the virtual-scene poster.
# Sourced by run.sh, never executed. Functions report through `log` and fail through `die`; run.sh sets OUT_DIR.

AVD_NAME="taldro-e2e"
EMULATOR_PORT=5554
export ANDROID_SERIAL="emulator-${EMULATOR_PORT}"
SYSTEM_IMAGE="system-images;android-36;google_apis_playstore;x86_64"
BOOT_TIMEOUT_S=300

log() { printf '[e2e] %s\n' "$*" >&2; }
die() { log "error: $*"; exit 1; }

sdk_root() {
  if [ -n "${ANDROID_HOME:-}" ]; then
    printf '%s' "$ANDROID_HOME"
  elif [ -n "${ANDROID_SDK_ROOT:-}" ]; then
    printf '%s' "$ANDROID_SDK_ROOT"
  else
    printf '%s' "$HOME/Android/Sdk"
  fi
}

# Resolves the SDK binaries once; exports ANDROID_HOME for Gradle.
ensure_sdk() {
  SDK="$(sdk_root)"
  EMULATOR_BIN="$SDK/emulator/emulator"
  ADB="$SDK/platform-tools/adb"
  AVDMANAGER="$SDK/cmdline-tools/latest/bin/avdmanager"
  [ -x "$EMULATOR_BIN" ] || die "emulator not found at $EMULATOR_BIN (set ANDROID_HOME)"
  [ -x "$ADB" ] || die "adb not found at $ADB"
  [ -x "$AVDMANAGER" ] || die "avdmanager not found at $AVDMANAGER (install cmdline-tools;latest)"
  export ANDROID_HOME="$SDK"
}

ensure_avd() {
  if "$AVDMANAGER" list avd 2>/dev/null | grep -q "Name: ${AVD_NAME}\$"; then
    return 0
  fi
  die "AVD ${AVD_NAME} does not exist. Create it once:
  echo no | \"$AVDMANAGER\" create avd -n ${AVD_NAME} -k \"${SYSTEM_IMAGE}\" -d pixel_6"
}

emulator_running() {
  "$ADB" -s "$ANDROID_SERIAL" get-state >/dev/null 2>&1
}

booted() {
  [ "$("$ADB" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]
}

# Boots the AVD headless with the arguments the delivery design fixes (section 7) and the poster, when one is set.
boot_emulator() {
  local args=(-avd "$AVD_NAME" -port "$EMULATOR_PORT" -no-window -no-audio -no-boot-anim
              -gpu swiftshader_indirect -camera-back virtualscene)
  if [ -n "${TALDRO_SCENE_IMAGE:-}" ]; then
    args+=(-virtualscene-poster "wall=${TALDRO_SCENE_IMAGE}" -virtualscene-poster "table=${TALDRO_SCENE_IMAGE}")
  fi
  mkdir -p "$OUT_DIR"
  log "booting ${AVD_NAME} headless (log: $OUT_DIR/emulator.log)"
  nohup "$EMULATOR_BIN" "${args[@]}" >"$OUT_DIR/emulator.log" 2>&1 &
  echo $! >"$OUT_DIR/emulator.pid"
}

wait_for_boot() {
  local waited=0
  "$ADB" start-server >/dev/null
  until booted; do
    sleep 5
    waited=$((waited + 5))
    [ "$waited" -lt "$BOOT_TIMEOUT_S" ] || die "emulator did not boot within ${BOOT_TIMEOUT_S}s (see $OUT_DIR/emulator.log)"
  done
  "$ADB" -s "$ANDROID_SERIAL" shell input keyevent 82 >/dev/null 2>&1 || true
  log "emulator ${ANDROID_SERIAL} booted after ${waited}s"
}

ensure_emulator() {
  if emulator_running && booted; then
    log "emulator ${ANDROID_SERIAL} already running"
  else
    boot_emulator
    wait_for_boot
  fi
}

kill_emulator() {
  "$ADB" -s "$ANDROID_SERIAL" emu kill >/dev/null 2>&1 || true
  local waited=0
  while emulator_running; do
    sleep 2
    waited=$((waited + 2))
    if [ "$waited" -ge 60 ]; then
      log "emulator did not stop within 60s; killing the process"
      pkill -f "qemu-system.*${AVD_NAME}" || true
      break
    fi
  done
}

# set_scene_image <png>: the QR poster the virtual scene shows (delivery design section 7; flow 09, task 12).
# The emulator takes posters on its command line only (-virtualscene-poster <name>=<file>; names wall and table),
# so a running emulator that was booted with a different poster is restarted. Fallback if this stops working:
# v4l2loopback fed by ffmpeg with `-camera-back webcam0`, implemented in this function and nowhere else.
set_scene_image() {
  local image="$1"
  [ -f "$image" ] || die "scene image not found: $image"
  image="$(readlink -f "$image")"
  if [ "${TALDRO_SCENE_IMAGE:-}" != "$image" ]; then
    export TALDRO_SCENE_IMAGE="$image"
    if emulator_running; then
      log "restarting the emulator with poster $image"
      kill_emulator
      boot_emulator
      wait_for_boot
    fi
  fi
}
