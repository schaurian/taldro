#!/usr/bin/env bash
# Flow 18's other half: the file the picker saved is pulled off the device and opened. A flow can
# assert that the app says "Saved …"; only this can assert that what it saved is an archive.
#
# The device is searched rather than one directory read: ACTION_CREATE_DOCUMENT lets the person --
# here, DocumentsUI's default -- choose where the document goes, and which root that is differs by
# Android version. The name is ours, so the search is exact enough: `e2e-<run id>-<date>.zip`.
set -euo pipefail

E2E_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
. "$E2E_DIR/lib.sh"

RUN_ID="${RUN_ID:?RUN_ID is set by run.sh}"
OUT_DIR="${OUT_DIR:-$E2E_DIR/out/$RUN_ID}"
: "${ANDROID_SERIAL:?ANDROID_SERIAL is set by run.sh}"
ensure_sdk

slug="$(printf '%s' "e2e-$RUN_ID" | tr '[:upper:]' '[:lower:]' | tr -c 'a-z0-9' '-' | sed -e 's/--*/-/g' -e 's/^-//' -e 's/-$//')"
log "export: looking for ${slug}-*.zip on $ANDROID_SERIAL"
remote="$("$ADB" -s "$ANDROID_SERIAL" shell "find /sdcard -name '${slug}-*.zip' -type f 2>/dev/null | head -1" | tr -d '\r')"
[ -n "$remote" ] || die "no ${slug}-*.zip anywhere under /sdcard; flow 18 said it saved one"

mkdir -p "$OUT_DIR/export"
local_zip="$OUT_DIR/export/$(basename "$remote")"
"$ADB" -s "$ANDROID_SERIAL" pull "$remote" "$local_zip" >/dev/null || die "could not pull $remote"
log "export: pulled $local_zip ($(wc -c <"$local_zip") bytes)"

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
if doc.get("format") != "taldro-export" or doc.get("version") != 1:
    raise SystemExit(f"inventory.json says format={doc.get('format')} version={doc.get('version')}")
if not doc.get("items"):
    raise SystemExit("inventory.json holds no items; the seeded shelf should be in it")
print(f"[e2e] export: {path} is a taldro-export v1 with {len(doc['items'])} items", file=sys.stderr)
PY

# The device is shared between runs, so the archive does not outlive the run that made it.
"$ADB" -s "$ANDROID_SERIAL" shell rm -f "$remote" >/dev/null || true
