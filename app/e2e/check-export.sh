#!/usr/bin/env bash
# Flow 18's other half: the file the picker saved is pulled off the device and opened. A flow can
# assert that the app says "Saved …"; only this can assert that what it saved is an archive.
#
# The device is searched rather than one directory read: ACTION_CREATE_DOCUMENT lets the person --
# here, DocumentsUI's default -- choose where the document goes, and which root that is differs by
# Android version. The name is ours, so the search is exact enough: `e2e-<run id>-<date>.zip`.
#
# The search starts at /storage/emulated/0 and NOT at /sdcard. /sdcard is a symlink, and a symlink
# named as find(1)'s starting point is not descended into without -L -- so `find /sdcard -name ...`
# reports nothing, silently, however many matching files are underneath. That cost one full run:
# the flow passed, MediaProvider logged the file it had just written
# ("Identical paths /storage/emulated/0/Download/e2e-…zip; not moving"), and this script still said
# there was none. -L is passed as well so the fallback root behaves if the canonical one ever moves.
#
# On iOS (`run.sh --platform ios`) the picker saved into the simulator's On My iPhone, which is a folder on
# the Mac (lib.ios.sh `ios_files_dir`), and the file is taken from there.
set -euo pipefail

E2E_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
. "$E2E_DIR/lib.sh"

RUN_ID="${RUN_ID:?RUN_ID is set by run.sh}"
OUT_DIR="${OUT_DIR:-$E2E_DIR/out/$RUN_ID}"
slug="$(printf '%s' "e2e-$RUN_ID" | tr '[:upper:]' '[:lower:]' | tr -c 'a-z0-9' '-' | sed -e 's/--*/-/g' -e 's/^-//' -e 's/-$//')"
mkdir -p "$OUT_DIR/export"

if [ "${PLATFORM:-android}" = "ios" ]; then
  # shellcheck source=lib.ios.sh
  . "$E2E_DIR/lib.ios.sh"
  : "${MAESTRO_DEVICE:?MAESTRO_DEVICE is set by run.sh}"
  # Flow 18 saved into the simulator's On My iPhone, which is a folder on this Mac.
  files="$(ios_files_dir)"
  log "export: looking for ${slug}-*.zip in $files"
  found="$(find "$files" -maxdepth 1 -name "${slug}-*.zip" -type f | head -1)"
  [ -n "$found" ] || die "no ${slug}-*.zip in the simulator's On My iPhone; flow 18 said it saved one"
  local_zip="$OUT_DIR/export/$(basename "$found")"
  mv "$found" "$local_zip"
else
  : "${ANDROID_SERIAL:?ANDROID_SERIAL is set by run.sh}"
  ensure_sdk
  log "export: looking for ${slug}-*.zip on $ANDROID_SERIAL"
  remote="$(adb_run -s "$ANDROID_SERIAL" shell \
    "find -L /storage/emulated/0 /sdcard -name '${slug}-*.zip' -type f 2>/dev/null | head -1" | tr -d '\r')"
  if [ -z "$remote" ]; then
    # Say what IS there, so the next failure is diagnosed by the run that hit it.
    log "export: nothing matched; /storage/emulated/0/Download holds:"
    adb_run -s "$ANDROID_SERIAL" shell "ls -la /storage/emulated/0/Download 2>&1 | head -20" >&2 || true
    die "no ${slug}-*.zip anywhere on the device; flow 18 said it saved one"
  fi
  local_zip="$OUT_DIR/export/$(basename "$remote")"
  adb_run -s "$ANDROID_SERIAL" pull "$remote" "$local_zip" >/dev/null || die "could not pull $remote"
  # The device is shared between runs, so the archive does not outlive the run that made it (on iOS the
  # `mv` above does the same).
  adb_run -s "$ANDROID_SERIAL" shell rm -f "$remote" >/dev/null || true
fi
log "export: $local_zip ($(wc -c <"$local_zip") bytes)"

python3 - "$local_zip" <<'PY'
import json, sys, zipfile
path = sys.argv[1]
with zipfile.ZipFile(path) as archive:
    bad = archive.testzip()
    if bad is not None:
        raise SystemExit(f"corrupt entry in {path}: {bad}")
    names = archive.namelist()
    if "inventory.json" not in names:
        raise SystemExit(f"{path} holds {names}, with no inventory.json")
    doc = json.loads(archive.read("inventory.json"))
# Version 2 is what the API writes now; 1 is still accepted, as in import-fixture.sh. Checking
# `!= 1` failed every nightly from 2026-10-14 on after all 22 flows had passed (#573).
if doc.get("format") != "taldro-export" or doc.get("version") not in (1, 2):
    raise SystemExit(f"inventory.json says format={doc.get('format')} version={doc.get('version')}")
if not doc.get("items"):
    raise SystemExit("inventory.json holds no items; the seeded shelf should be in it")
print(f"[e2e] export: {path} is a taldro-export v{doc['version']} with {len(doc['items'])} items", file=sys.stderr)
PY
