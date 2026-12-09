#!/usr/bin/env bash
# Shared helpers for app/e2e/run.sh: SDK paths, the taldro-e2e AVD, the emulator and the virtual-scene poster.
# Sourced by run.sh, never executed. Functions report through `log` and fail through `die`; run.sh sets OUT_DIR.

AVD_NAME="taldro-e2e"
EMULATOR_PORT=5554
export ANDROID_SERIAL="emulator-${EMULATOR_PORT}"
SYSTEM_IMAGE="system-images;android-36;google_apis_playstore;x86_64"
# 600s, raised from 300 (#429): a cold boot takes 20-30s on a quiet build host, but on 2026-09-28 one took
# longer than 300s and on 2026-10-01 one was measured at 465s, both with w0's IO pressure above 50% (CI
# runners and other lanes on the same disk). The bound only has to tell a slow boot from a dead one.
BOOT_TIMEOUT_S="${TALDRO_E2E_BOOT_TIMEOUT_S:-600}"
# The least free space on the device's /data a run starts with. Below it the AVD is cold-booted with
# -wipe-data once (see [prepare_device]); 1536 MiB is about three times what one run writes.
MIN_FREE_MB="${TALDRO_E2E_MIN_FREE_MB:-1536}"
# How long a dying qemu is given to let go of the AVD. 120s covers what the build host has actually been
# measured at (over a minute with three lanes on it since the disk migration); see [qemu_alive].
QEMU_EXIT_TIMEOUT_S="${TALDRO_E2E_QEMU_EXIT_TIMEOUT_S:-120}"

log() { printf '[e2e] %s\n' "$*" >&2; }
die() { log "error: $*"; exit 1; }

# Bound every client call, including probes and diagnostics. SIGKILL also bounds clients that
# ignore SIGTERM; the adb server itself is allowed to outlive a successful client.
adb_run() {
  local limit=30 arg
  for arg in "$@"; do
    case "$arg" in
      logcat) limit=60; break ;;
      install | install-multiple | install-multi-package) limit=300; break ;;
      # A push crosses the same adb bridge an install does. The import fixture is a few KiB, but the
      # bridge is shared with whatever else is on the box, and 30s has not been measured as enough.
      push) limit=300; break ;;
    esac
  done
  timeout --kill-after=5s "${limit}s" "$ADB" "$@"
}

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

# True when .env.e2e carries the staging owner's credentials, which is what flows 21, 22, 25 and 26 sign in as.
owner_credentials_present() {
  [ -n "${TALDRO_E2E_OWNER_EMAIL:-}" ] && [ -n "${TALDRO_E2E_OWNER_PASSWORD:-}" ]
}

# True when .env.e2e carries the plan account and its key, which is what flow 24 signs in as and redeems
# (docs/superpowers/plans/2026-09-21-plans-android.md, decided question 15; the coordinator's gate GA).
plan_account_present() {
  [ -n "${TALDRO_E2E_PLAN_EMAIL:-}" ] && [ -n "${TALDRO_E2E_PLAN_PASSWORD:-}" ] && [ -n "${TALDRO_E2E_PLAN_KEY:-}" ]
}

# select_flows <csv|""> -> the pass 1 flow files, in file-name order.
#
# Here rather than in run.sh because `test-lib.sh` exercises the selection device-free, and sourcing run.sh
# to reach one function would run a whole e2e pass.
select_flows() {
  local csv="$1" number matches
  if [ -z "$csv" ]; then
    local all
    all="$(printf '%s\n' "$E2E_DIR"/flows/[0-9]*.yaml)"
    # Flows 21, 22, 25 and 26 call a real AI provider and cost money, so they are NOT in the default selection
    # unless this host has the owner's credentials. A provider outage or a spend limit must not be able to
    # turn every other lane's full-suite run red for a reason that is nothing to do with their change; the
    # lane that owns the AI slice, and the release gate, set the two variables and get them. Flow 27 calls no
    # AI, but removes a print agent, an owner's write, so it signs in as the owner too and goes with them.
    if ! owner_credentials_present; then
      log "flows 21, 22, 25, 26 and 27 SKIPPED: no owner credentials in .env.e2e (TALDRO_E2E_OWNER_EMAIL/PASSWORD)"
      all="$(printf '%s\n' "$all" | grep -vE '/(21|22|25|26|27)-')"
    fi
    # Flow 24 redeems a real plan key as a fixed account (#186); without that account there is nothing to redeem.
    if ! plan_account_present; then
      log "flow 24 SKIPPED: no plan account in .env.e2e (TALDRO_E2E_PLAN_EMAIL/PASSWORD/KEY)"
      all="$(printf '%s\n' "$all" | grep -vE '/24-')"
    fi
    # Flow 28 deletes user a, and pass 2 (07, 08), the export check (18), the import check (23) and the teardown
    # all sign in as user a after pass 1. It is never in the default selection; asked for by name it runs, and
    # nothing that needs user a may be named with it.
    log "flow 28 SKIPPED: it deletes the run's user, so it runs only by name (--flows 28)"
    all="$(printf '%s\n' "$all" | grep -vE '/28-')"
    printf '%s\n' "$all"
    return 0
  fi
  case ",$(printf '%s' "$csv" | tr -d '[:space:]')," in
    *,28,*)
      case ",$(printf '%s' "$csv" | tr -d '[:space:]')," in
        *,07,* | *,08,* | *,18,* | *,23,*) die "flow 28 deletes user a, which flows 07, 08, 18 and 23 still need after it; run it on its own" ;;
      esac
      ;;
  esac
  local IFS=,
  for number in $csv; do
    number="$(printf '%s' "$number" | tr -d '[:space:]')"
    # Asked for by name, it is an error rather than a skip: somebody who typed `--flows 21` wants the AI
    # flow, and quietly running nothing would be a green run that never asked whether AI works.
    if { [ "$number" = "21" ] || [ "$number" = "22" ] || [ "$number" = "25" ] || [ "$number" = "26" ] || [ "$number" = "27" ]; } &&
      ! owner_credentials_present; then
      die "flow $number needs TALDRO_E2E_OWNER_EMAIL and TALDRO_E2E_OWNER_PASSWORD in .env.e2e (Bitwarden: taldro staging seed owner)"
    fi
    if [ "$number" = "24" ] && ! plan_account_present; then
      die "flow 24 needs TALDRO_E2E_PLAN_EMAIL, TALDRO_E2E_PLAN_PASSWORD and TALDRO_E2E_PLAN_KEY in .env.e2e (Bitwarden: taldro staging e2e plan account)"
    fi
    matches=("$E2E_DIR"/flows/"$number"-*.yaml)
    [ -e "${matches[0]}" ] || die "no flow file matches '$number' in $E2E_DIR/flows"
    printf '%s\n' "${matches[@]}"
  done
}

ensure_avd() {
  if "$AVDMANAGER" list avd 2>/dev/null | grep -q "Name: ${AVD_NAME}\$"; then
    return 0
  fi
  die "AVD ${AVD_NAME} does not exist. Create it once:
  echo no | \"$AVDMANAGER\" create avd -n ${AVD_NAME} -k \"${SYSTEM_IMAGE}\" -d pixel_6"
}

emulator_running() {
  adb_run -s "$ANDROID_SERIAL" get-state >/dev/null 2>&1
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
  pgrep -f "qemu-system.*-avd ${AVD_NAME}([[:space:]]|$)" >/dev/null 2>&1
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
  [ "$(adb_run -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]
}

# wait_for_boot_or_exit [seconds]: a qemu is holding the AVD and there are exactly two things that can mean.
# Waits for whichever it is instead of assuming, and says which:
#   0  adb reports the device booted -- it was an emulator still coming up, so reuse it
#   1  the qemu is gone -- it was a shutdown in progress, so the AVD is free for a cold boot
#   2  neither happened within the bound -- [ensure_emulator] force-stops it before cold booting
# Never kills anything; like [wait_for_qemu_exit] it only reports. The bound is the BOOT timeout because
# that is the slower of the two outcomes; a shutdown returns as soon as the process is gone, so nothing
# waits five minutes to find out it could have cold-booted.
wait_for_boot_or_exit() {
  local limit="${1:-$BOOT_TIMEOUT_S}" waited=0 started=$SECONDS
  adb_run start-server >/dev/null 2>&1 || true
  while qemu_alive; do
    if booted; then
      log "${ANDROID_SERIAL} answered adb after ${waited}s"
      return 0
    fi
    waited=$((SECONDS - started))
    if [ "$waited" -ge "$limit" ]; then
      return 2
    fi
    sleep 5
    waited=$((waited + 5))
    if [ $((waited % 30)) -eq 0 ]; then
      log "the qemu on ${AVD_NAME} has neither booted nor exited after ${waited}s"
    fi
  done
  log "the qemu holding ${AVD_NAME} exited after ${waited}s"
  return 1
}

# Boots the AVD headless with the arguments the delivery design fixes (section 7) and the poster, when one is set.
boot_emulator() {
  # `-no-snapshot` turns OFF BOTH halves of quickboot: nothing is loaded at start and nothing is written at
  # shutdown. The save half is the one this is here for. Writing the quickboot snapshot is the work that kept
  # qemu alive and holding the AVD long after adb had gone quiet, and that is what tripped the next lane (see
  # [qemu_alive]); with saving off, this run's shutdown leaves the lane after it nothing to trip over rather
  # than merely a shorter window to trip in. The load half is along for the ride and costs nothing either way:
  # with saving off there is never a fresh snapshot to load, so every run cold-boots regardless. That cold
  # boot, about a minute per lane, is the whole price -- paid instead of a lost run.
  local args=(-avd "$AVD_NAME" -port "$EMULATOR_PORT" -no-window -no-audio -no-boot-anim
              -gpu swiftshader_indirect -camera-back virtualscene -no-snapshot)
  if [ "${WIPE_DATA:-0}" -eq 1 ]; then
    args+=(-wipe-data)
  fi
  if [ -n "${TALDRO_SCENE_IMAGE:-}" ]; then
    args+=(-virtualscene-poster "wall=${TALDRO_SCENE_IMAGE}" -virtualscene-poster "table=${TALDRO_SCENE_IMAGE}")
  fi
  mkdir -p "$OUT_DIR"
  log "booting ${AVD_NAME} headless (log: $OUT_DIR/emulator.log)"
  nohup "$EMULATOR_BIN" "${args[@]}" >"$OUT_DIR/emulator.log" 2>&1 &
  echo $! >"$OUT_DIR/emulator.pid"
}

wait_for_boot() {
  local waited=0 started=$SECONDS
  adb_run start-server >/dev/null
  until booted; do
    sleep 5
    waited=$((SECONDS - started))
    [ "$waited" -lt "$BOOT_TIMEOUT_S" ] || die "emulator did not boot within ${BOOT_TIMEOUT_S}s (see $OUT_DIR/emulator.log)"
  done
  adb_run -s "$ANDROID_SERIAL" shell input keyevent 82 >/dev/null 2>&1 || true
  log "emulator ${ANDROID_SERIAL} booted after ${waited}s"
}

ensure_emulator() {
  if emulator_running && booted; then
    log "emulator ${ANDROID_SERIAL} already running"
    return 0
  fi
  # run.sh holds the emulator lock by the time this is called, so a qemu on this AVD is never a SECOND live
  # run -- but it is still one of two things, and they want opposite handling. It is either an emulator that
  # is simply not up yet (this run's, or one a previous lane left booting), which should be ridden out and
  # reused as this function did before the exit-wait was added; or it is the previous lane's on its way out,
  # still holding the AVD's snapshot guard, which must be let go of before anything new is booted. Treating
  # every live qemu as the second kind is what made a perfectly good in-progress boot die after 120s.
  #
  # Both answers are polled in one loop rather than guessed at, which is what keeps each case fast: a
  # shutdown is recognised the moment qemu exits and is never charged the boot timeout first.
  if qemu_alive; then
    log "a qemu already holds ${AVD_NAME}; waiting up to ${BOOT_TIMEOUT_S}s to see which kind it is"
    local verdict=0
    wait_for_boot_or_exit "$BOOT_TIMEOUT_S" || verdict=$?
    case "$verdict" in
      0)
        # An emulator that was still coming up. wait_for_boot returns at once and sends the unlock keyevent.
        log "the qemu holding ${AVD_NAME} was an emulator still booting; reusing it"
        wait_for_boot
        return 0
        ;;
      2)
        log "a qemu on ${AVD_NAME} neither reached adb nor exited within ${BOOT_TIMEOUT_S}s; sending SIGKILL"
        force_stop_qemu
        ;;
    esac
    # verdict 1: it let go of the AVD. Fall through to a cold boot.
  fi
  boot_emulator
  wait_for_boot
}

# device_free_mb: the free space on the booted device's /data, in MiB; empty when adb gives no answer.
device_free_mb() {
  adb_run -s "$ANDROID_SERIAL" shell df -k /data 2>/dev/null | tr -d '\r' | awk 'NR == 2 && $4 ~ /^[0-9]+$/ { print int($4 / 1024) }'
}

# reset_display_settings: font scale 1.0, no forced density, the image's navigation mode. They live in the
# AVD's /data, so whatever another run or a manual session left (the accessibility lane left font_scale 2.0
# on 2026-10-02) outlives reboots and silently changes every layout a flow taps through. Each one is put
# back on every run and logged when it was off. A wiped device has the image defaults, gestural navigation
# (navigation_mode 2) on the API 36 Play image; TALDRO_E2E_NAV_MODE overrides that (0 three-button,
# 1 two-button). An unreadable value is left alone, and a failed reset is logged, never fatal.
E2E_NAV_MODE="${TALDRO_E2E_NAV_MODE:-2}"
device_setting() { # <namespace> <key> -> value ("null" when unset), empty when adb gives no answer
  adb_run -s "$ANDROID_SERIAL" shell settings get "$1" "$2" 2>/dev/null | tr -d '\r' | head -n1
}
reset_display_settings() {
  local old overlay
  old="$(device_setting system font_scale)"
  case "$old" in '' | null | 1 | 1.0) ;; *) log "font_scale was ${old}; resetting it to 1.0" ;; esac
  adb_run -s "$ANDROID_SERIAL" shell settings put system font_scale 1.0 >/dev/null 2>&1 ||
    log "could not reset font_scale; layouts may not match the flows"
  old="$(device_setting secure display_density_forced)"
  if [ -n "$old" ] && [ "$old" != null ]; then
    log "display_density_forced was ${old}; resetting the density"
    adb_run -s "$ANDROID_SERIAL" shell wm density reset >/dev/null 2>&1 ||
      log "could not reset the display density; layouts may not match the flows"
  fi
  old="$(device_setting secure navigation_mode)"
  if [ -n "$old" ] && [ "$old" != null ] && [ "$old" != "$E2E_NAV_MODE" ]; then
    case "$E2E_NAV_MODE" in 0) overlay=threebutton ;; 1) overlay=twobutton ;; *) overlay=gestural ;; esac
    log "navigation_mode was ${old}; switching it back to ${E2E_NAV_MODE} (${overlay})"
    adb_run -s "$ANDROID_SERIAL" shell cmd overlay enable-exclusive --category \
      "com.android.internal.systemui.navbar.${overlay}" >/dev/null 2>&1 ||
      log "could not switch the navigation mode; flows may swipe the wrong way"
  fi
}

# prepare_device: a device fit to drive -- default display settings (see [reset_display_settings]), no stale ANR dialog in front (see [hide_error_dialogs]), new ones
# hidden, and room on /data. The AVD's /data only ever grows. Nothing in a run wipes it, every run leaves an
# export in Downloads, and the Play-enabled image updates its own apps in the background; by 2026-09-30 it
# was 5.0 of 5.8 GiB with 627 MiB free, and `installDebug` died with INSTALL_FAILED_INSUFFICIENT_STORAGE
# before a single flow ran (#429). So every Android run first deletes what earlier runs left in Downloads
# (the exports flow 18 saves and the import fixture), then measures, and below MIN_FREE_MB cold-boots the
# AVD once with -wipe-data: a wiped device boots to the launcher with Gboard as the keyboard, which is
# everything the flows assume, and frees about 4 GiB. A device still short after the wipe is a real fault.
prepare_device() {
  adb_run -s "$ANDROID_SERIAL" shell \
    'rm -f /storage/emulated/0/Download/e2e-*.zip /storage/emulated/0/Download/taldro-import-fixture.zip' \
    >/dev/null 2>&1 || log "could not clear earlier runs' files from Downloads; continuing"
  reset_display_settings
  if anr_dialog_focused; then
    log "an ANR dialog left over from an earlier run holds the device's focus; cold booting ${AVD_NAME}"
    kill_emulator
    boot_emulator
    wait_for_boot
  fi
  local free
  free="$(device_free_mb)"
  [ -n "$free" ] || die "could not read the free space on ${ANDROID_SERIAL}'s /data"
  if [ "$free" -ge "$MIN_FREE_MB" ]; then
    log "device /data has ${free} MiB free"
    hide_error_dialogs
    return 0
  fi
  log "device /data has only ${free} MiB free (< ${MIN_FREE_MB}); cold booting ${AVD_NAME} with -wipe-data"
  kill_emulator
  WIPE_DATA=1 boot_emulator
  wait_for_boot
  free="$(device_free_mb)"
  if [ -z "$free" ] || [ "$free" -lt "$MIN_FREE_MB" ]; then
    die "device /data still has only ${free:-unknown} MiB free after -wipe-data (need ${MIN_FREE_MB})"
  fi
  log "device /data has ${free} MiB free after the wipe"
  hide_error_dialogs
}

# anr_dialog_focused: whether an "<app> isn't responding" dialog holds the device's focus right now.
anr_dialog_focused() {
  adb_run -s "$ANDROID_SERIAL" shell dumpsys window 2>/dev/null | grep -q 'mCurrentFocus=.*Application Not Responding'
}

# hide_error_dialogs: on a loaded build host System UI itself misses its input deadline, and the modal
# "System UI isn't responding -- Close app / Wait" then sits over whatever a flow is waiting for: runs
# 20261001T204604Z and 20261001T205541Z (#429) failed flow 23 on `signin.root` with the sign-in screen
# fully drawn behind it. The dialog had been raised before either run started, on the emulator they both
# reused, and nothing ever dismissed it. Android's own test switch keeps NEW crash and ANR dialogs from
# being shown; one already on screen is what [prepare_device] reboots away. Set on every run,
# because a -wipe-data boot forgets it.
hide_error_dialogs() {
  adb_run -s "$ANDROID_SERIAL" shell settings put global hide_error_dialogs 1 >/dev/null 2>&1 ||
    log "could not hide the device's error dialogs; an ANR dialog may cover a flow"
}

force_stop_qemu() {
  pkill -9 -f "qemu-system.*-avd ${AVD_NAME}([[:space:]]|$)" || true
  wait_for_qemu_exit 30 "cold booting" ||
    die "a qemu on ${AVD_NAME} survived SIGKILL; the AVD is still held"
}

kill_emulator() {
  # Bounded, because `adb emu kill` writes to the emulator's console socket and then waits for a reply: against
  # a qemu that is wedged rather than merely slow the reply never comes, this line never returns, and the whole
  # SIGTERM/SIGKILL ladder below it is unreachable. Measured at over ten minutes with no further output before
  # the run was killed by hand. 30s is far past a healthy emulator's answer, and losing the console just means
  # the ladder does the work instead.
  adb_run -s "$ANDROID_SERIAL" emu kill >/dev/null 2>&1 || true
  local waited=0 started=$SECONDS
  while emulator_running; do
    sleep 2
    waited=$((SECONDS - started))
    if [ "$waited" -ge 60 ]; then
      log "emulator did not stop within 60s; killing the process"
      pkill -f "qemu-system.*-avd ${AVD_NAME}([[:space:]]|$)" || true
      break
    fi
  done
  # This is the line the whole of [qemu_alive] is about: adb going quiet is not the emulator being gone, and
  # this function used to return on exactly that. Its one in-run caller, [set_scene_image], reboots two lines
  # later, and its across-run caller is whatever ran last.
  if ! wait_for_qemu_exit "$QEMU_EXIT_TIMEOUT_S" "returning"; then
    # Logging and returning 0 here -- which is what this did -- hands [set_scene_image] an AVD that is still
    # held and lets it boot straight into the collision the wait exists to prevent, two lines later. `emu
    # kill` and the plain `pkill` above have both already been tried and the process is still there, so
    # escalate the way [ensure_emulator] does about the same situation: SIGKILL, look again, and die rather
    # than report success over an AVD that is not free.
    log "a qemu on ${AVD_NAME} is STILL alive after ${QEMU_EXIT_TIMEOUT_S}s; sending SIGKILL"
    force_stop_qemu
  fi
}

# set_scene_image <png>: the QR poster the virtual scene shows (delivery design section 7; flow 09, task 12).
# Flow 20's barcode poster (`qr/<RUN_ID>-ean13.png`) is the second image this would place, and for the same
# reason neither is placed automatically: the poster the scene fixes on the wall is outside the default
# camera's field of view, so a run that called this would restart the emulator to show something nothing can
# see. Both flows drive their payload through the debug injector instead, and what the camera itself can read
# is proven by `ZxingFrameDecoderTest` (`:shared:testDebugUnitTest`) against the app's own decoder.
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
