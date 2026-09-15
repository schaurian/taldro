#!/usr/bin/env bash
# Shared helpers for app/e2e/run.sh: SDK paths, the taldro-e2e AVD, the emulator and the virtual-scene poster.
# Sourced by run.sh, never executed. Functions report through `log` and fail through `die`; run.sh sets OUT_DIR.

AVD_NAME="taldro-e2e"
EMULATOR_PORT=5554
export ANDROID_SERIAL="emulator-${EMULATOR_PORT}"
SYSTEM_IMAGE="system-images;android-36;google_apis_playstore;x86_64"
BOOT_TIMEOUT_S=300
# How long a dying qemu is given to let go of the AVD. 120s covers what the build host has actually been
# measured at (over a minute with three lanes on it since the disk migration); see [qemu_alive].
QEMU_EXIT_TIMEOUT_S="${TALDRO_E2E_QEMU_EXIT_TIMEOUT_S:-120}"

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

# Whether a qemu still HOLDS this AVD, which is not the same question as whether adb answers -- and the
# difference is what cost four runs in one morning. adb goes quiet the moment the emulator begins shutting
# down; qemu lives on after that writing the quickboot snapshot, slow on the build host since the disk
# migration and measured at over a minute with three lanes on the box. The AVD's snapshot guard is held by
# that dying process, so a boot started in the gap dies with
#   FATAL | A snapshot operation for 'taldro-e2e' is pending and timeout has expired.
# and the lane reads it as its own failure. `-no-snapshot-load -no-snapshot-save` does not help: the guard
# is on the AVD, not on the image. The emulator lock does not help either -- the holder has already exited.
qemu_alive() {
  pgrep -f "qemu-system.*-avd ${AVD_NAME}" >/dev/null 2>&1
}

# wait_for_qemu_exit [seconds] [what]: 0 when the AVD is free, 1 when it is still held. Never kills anything;
# a qemu that outlives the bound belongs to something this run does not understand, and the caller decides.
wait_for_qemu_exit() {
  local limit="${1:-$QEMU_EXIT_TIMEOUT_S}" what="${2:-continuing}" waited=0
  qemu_alive || return 0
  log "a qemu still holds ${AVD_NAME}; waiting up to ${limit}s before ${what}"
  while qemu_alive; do
    if [ "$waited" -ge "$limit" ]; then
      return 1
    fi
    sleep 2
    waited=$((waited + 2))
    if [ $((waited % 20)) -eq 0 ]; then
      log "${AVD_NAME} still held after ${waited}s"
    fi
  done
  log "${AVD_NAME} is free after ${waited}s"
  return 0
}

booted() {
  [ "$("$ADB" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]
}

# Boots the AVD headless with the arguments the delivery design fixes (section 7) and the poster, when one is set.
boot_emulator() {
  # `-no-snapshot` is neither load nor save, and the SAVE half is the point: this run's own shutdown then
  # writes no quickboot snapshot, so the lane after it has nothing to trip over rather than merely a shorter
  # window to trip in. The cost is a cold boot, about a minute, paid once per lane instead of a lost run.
  local args=(-avd "$AVD_NAME" -port "$EMULATOR_PORT" -no-window -no-audio -no-boot-anim
              -gpu swiftshader_indirect -camera-back virtualscene -no-snapshot)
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
    return 0
  fi
  # run.sh holds the emulator lock by the time this is called, so a qemu on this AVD is the PREVIOUS lane's,
  # on its way out -- it is never a second live run. Waiting for it to let go is the whole fix; starting a
  # second emulator beside it is the collision itself, which is why this dies rather than booting anyway.
  wait_for_qemu_exit "$QEMU_EXIT_TIMEOUT_S" "booting" ||
    die "a qemu on ${AVD_NAME} is still alive after ${QEMU_EXIT_TIMEOUT_S}s; not starting a second one"
  boot_emulator
  wait_for_boot
}

kill_emulator() {
  "$ADB" -s "$ANDROID_SERIAL" emu kill >/dev/null 2>&1 || true
  local waited=0
  while emulator_running; do
    sleep 2
    waited=$((waited + 2))
    if [ "$waited" -ge 60 ]; then
      log "emulator did not stop within 60s; killing the process"
      pkill -f "qemu-system.*-avd ${AVD_NAME}" || true
      break
    fi
  done
  # This is the line the whole of [qemu_alive] is about: adb going quiet is not the emulator being gone, and
  # this function used to return on exactly that. Its one in-run caller, [set_scene_image], reboots two lines
  # later, and its across-run caller is whatever ran last.
  wait_for_qemu_exit "$QEMU_EXIT_TIMEOUT_S" "returning" ||
    log "a qemu on ${AVD_NAME} is STILL alive after ${QEMU_EXIT_TIMEOUT_S}s; the next boot may lose the race"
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
