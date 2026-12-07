#!/usr/bin/env bash
# Flow 23's other half: an import needs a real archive on the device before the picker can pick one.
#   import-fixture.sh push      builds a small export, puts it in Downloads, names it in env.pass1
#   import-fixture.sh check     asserts the photographs flow 23 restored are on the server
#   import-fixture.sh cleanup   removes it from the device and deletes the inventory the import made
#
# The archive is built from a THROWAWAY inventory this script makes, fills with three items and then
# deletes -- not from the run's seeded inventory. Three reasons, each of which cost a design round:
#   * the export cooldown is per inventory per 60 s, and flow 18 exports the seeded one from inside the
#     app; two exports of one inventory in the same run is a 429 and a flaky flow that means nothing;
#   * the item count is then EXACTLY known, so the flow can assert that the summary the app shows is the
#     archive's own shape rather than "some number of items";
#   * deleting the source before the import makes it a real restore -- nothing on the server still holds
#     what the archive describes.
# Nothing personal is in it: three items called "e2e import one|two|three", two photographs of 69 bytes
# and one in the trash, a few KiB.
#
# The archive is not committed. A fixture in git would be a v1 export frozen at the day it was made, and
# the first format change would turn flow 23 red for a reason that is not a bug.
#
# `/storage/emulated/0/Download` and NOT `/sdcard`: see check-export.sh's header for what the symlink
# costs. A pushed file is also invisible to DocumentsUI until MediaProvider has indexed it, which is why
# the scan calls below are followed by a query that DECIDES rather than by a hopeful `|| true`.
set -euo pipefail

E2E_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
. "$E2E_DIR/lib.sh"
if [ "${PLATFORM:-android}" = "ios" ]; then
  # shellcheck source=lib.ios.sh
  . "$E2E_DIR/lib.ios.sh"
fi

API="${TALDRO_E2E_BASE_URL:?set TALDRO_E2E_BASE_URL}/api/v1"
RUN_ID="${RUN_ID:?RUN_ID is set by run.sh}"
OUT_DIR="${OUT_DIR:-$E2E_DIR/out/$RUN_ID}"
FIXTURE_NAME="taldro-import-fixture.zip"
REMOTE="/storage/emulated/0/Download/$FIXTURE_NAME"
# 200 KB, and the check is a guard rather than a limit: three text-only items export to a few KiB, so a
# file anywhere near this means the seeding built something other than what this script thinks it did.
MAX_FIXTURE_BYTES=204800
IMPORT_ITEMS=3
# A 1 x 1 PNG the API decodes and stores byte for byte. Two of the three items carry it, and a fourth
# item that carries it is thrown away before the export -- so the archive holds what flow 23 must bring
# across (two photographs) and what it must say it did not (one, in the trash; decided question 8).
PNG_B64='iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQaDgAAAH0AVG6YzPlAAAAAElFTkSuQmCC'
IMPORT_PHOTOS=2
command -v jq >/dev/null || die "jq is required (sudo apt install jq)"

# api <method> <path> <token> [json] -> body; dies on a non-2xx, naming the API error code.
api() {
  local method="$1" path="$2" token="$3" body="${4:-}" response status
  local args=(-sS -X "$method" -H 'Accept: application/json' -w $'\n%{http_code}')
  [ "$token" = "-" ] || args+=(-H "Authorization: Bearer $token")
  [ -z "$body" ] || args+=(-H 'Content-Type: application/json' -d "$body")
  response="$(curl "${args[@]}" "$API$path")" || die "$method $path: curl failed"
  status="$(printf '%s' "$response" | tail -n1)"
  body="$(printf '%s' "$response" | sed '$d')"
  case "$status" in
    2*) printf '%s' "$body" ;;
    *) die "$method $path -> $status $(printf '%s' "$body" | jq -r '.error.code // "?"')" ;;
  esac
}

load_env() {
  [ -f "$OUT_DIR/env.pass1" ] || die "no $OUT_DIR/env.pass1; seed.sh pass1 runs first"
  set -a
  # shellcheck disable=SC1091
  . "$OUT_DIR/env.pass1"
  set +a
}

user_token() {
  api POST /auth/login - \
    "$(jq -nc --arg e "$E2E_EMAIL" --arg p "$E2E_PASSWORD" '{email:$e,password:$p,token_name:"e2e import"}')" |
    jq -r .token
}

push() {
  load_env
  if [ "${PLATFORM:-android}" = "android" ]; then
    : "${ANDROID_SERIAL:?ANDROID_SERIAL is set by run.sh}"
    ensure_sdk
  fi
  local token inv name local_zip size
  token="$(user_token)"
  name="e2e-$RUN_ID-import"
  inv="$(api POST /inventories "$token" "$(jq -nc --arg n "$name" '{name:$n}')" | jq -r .id)"
  local n id ids=()
  for n in one two three; do
    id="$(api POST "/inventories/$inv/items" "$token" \
      "$(jq -nc --arg n "e2e import $n" --arg t "e2e-import-$n-$RUN_ID" '{name:$n,tags:[$t]}')" | jq -r .id)"
    ids+=("$id")
  done
  local photo
  photo="$(jq -nc --arg b "$PNG_B64" '{image:{base64:$b,mime:"image/png"}}')"
  api PATCH "/inventories/$inv/items/${ids[0]}" "$token" "$photo" >/dev/null
  api PATCH "/inventories/$inv/items/${ids[1]}" "$token" "$photo" >/dev/null
  id="$(api POST "/inventories/$inv/items" "$token" "$(jq -nc '{name:"e2e import gone"}')" | jq -r .id)"
  api PATCH "/inventories/$inv/items/$id" "$token" "$photo" >/dev/null
  api DELETE "/inventories/$inv/items/$id" "$token" >/dev/null

  mkdir -p "$OUT_DIR/import"
  local_zip="$OUT_DIR/import/$FIXTURE_NAME"
  curl -sS -f -H "Authorization: Bearer $token" -o "$local_zip" "$API/inventories/$inv/export" ||
    die "could not export the fixture inventory $inv"
  size="$(wc -c <"$local_zip")"
  [ "$size" -le "$MAX_FIXTURE_BYTES" ] || die "the fixture archive is $size bytes, over $MAX_FIXTURE_BYTES"

  IMPORT_ITEMS="$(python3 - "$local_zip" "$IMPORT_ITEMS" <<'PY'
import json, sys, zipfile
path, want = sys.argv[1], int(sys.argv[2])
with zipfile.ZipFile(path) as archive:
    bad = archive.testzip()
    if bad is not None:
        raise SystemExit(f"corrupt entry in {path}: {bad}")
    if "inventory.json" not in archive.namelist():
        raise SystemExit(f"{path} holds {archive.namelist()}, with no inventory.json")
    doc = json.loads(archive.read("inventory.json"))
# Version 2 (#377 P2, #541) adds purchases and receipts; the server imports 1 and 2, so either is the export
# this flow can restore. Anything else is a format this harness has not been taught.
if doc.get("format") != "taldro-export" or doc.get("version") not in (1, 2):
    raise SystemExit(f"inventory.json says format={doc.get('format')} version={doc.get('version')}")
live = [i for i in doc.get("items", []) if i.get("deleted_at") is None]
if len(live) != want:
    raise SystemExit(f"the fixture holds {len(live)} live items, not {want}")
photographed = [i for i in live if i.get("image")]
trashed_photos = [i for i in doc.get("items", []) if i.get("deleted_at") is not None and i.get("image")]
if len(photographed) != 2 or len(trashed_photos) != 1:
    raise SystemExit(f"the fixture holds {len(photographed)} live and {len(trashed_photos)} trashed photographs, not 2 and 1")
print(len(live))
PY
)" || die "the fixture archive is not the export this flow expects"

  # The source goes before the import runs: what flow 23 restores must exist nowhere else on the server.
  api DELETE "/inventories/$inv" "$token" >/dev/null
  log "import: built $local_zip ($size bytes, $IMPORT_ITEMS items) and dropped inventory $inv"

  if [ "${PLATFORM:-android}" = "ios" ]; then
    # The simulator's On My iPhone: the document picker lists it there and in Recents, and flow 23 finds it
    # through the picker's Search field. No index to wait for; a copied file is listed at once.
    cp "$local_zip" "$(ios_files_dir)/$FIXTURE_NAME" || die "could not copy $local_zip into the simulator's Files"
    write_env
    log "import: $FIXTURE_NAME is in the simulator's On My iPhone and named in env.pass1"
    return 0
  fi
  adb_run -s "$ANDROID_SERIAL" push "$local_zip" "$REMOTE" >/dev/null || die "could not push $local_zip"
  # Which of these two the platform answers differs by Android version, so both are tried and neither is
  # trusted; the query below is what decides. A file DocumentsUI cannot list is a flow that times out on
  # a picker with nothing in it, twenty minutes into a run.
  adb_run -s "$ANDROID_SERIAL" shell content call --uri content://media --method scan_file \
    --arg "$REMOTE" >/dev/null 2>&1 || true
  adb_run -s "$ANDROID_SERIAL" shell content call --uri content://media --method scan_volume \
    --arg external_primary >/dev/null 2>&1 || true
  local listed
  listed="$(adb_run -s "$ANDROID_SERIAL" shell content query --uri content://media/external/downloads \
    --projection _display_name 2>/dev/null | tr -d '\r')"
  printf '%s' "$listed" | grep -qF "$FIXTURE_NAME" ||
    die "$FIXTURE_NAME is on the device but MediaProvider does not list it; the picker will not show it"

  write_env
  log "import: $REMOTE is listed and named in env.pass1"
}

# What flow 23 reads: the file's name, the inventory it restores, and the counts its notice states. Uses
# push()'s `name` and the globals.
write_env() {
  {
    echo "E2E_IMPORT_FILE=$FIXTURE_NAME"
    echo "E2E_IMPORT_NAME=$name"
    echo "E2E_IMPORT_ITEMS=$IMPORT_ITEMS"
    echo "E2E_IMPORT_PHOTOS=$IMPORT_PHOTOS"
  } >>"$OUT_DIR/env.pass1"
}

# After flow 23: the photographs the app says it brought across are on the server, byte for byte. The
# notice is the app's claim; this is the API's answer to it.
check() {
  load_env
  local token id items with_photo item
  token="$(user_token)"
  id="$(api GET /inventories "$token" |
    jq -r --arg n "$E2E_IMPORT_NAME" '[.[] | select(.role == "owner") | select(.name == $n) | .id] | first // empty')"
  [ -n "$id" ] || die "import: no inventory called $E2E_IMPORT_NAME after flow 23"
  items="$(api GET "/inventories/$id/items?limit=1000" "$token")"
  with_photo="$(printf '%s' "$items" | jq '[.items[] | select(.image != null)] | length')"
  [ "$with_photo" -eq "$E2E_IMPORT_PHOTOS" ] ||
    die "import: $with_photo live items carry a photograph, expected $E2E_IMPORT_PHOTOS"
  mkdir -p "$OUT_DIR/import"
  printf '%s' "$PNG_B64" | base64 -d >"$OUT_DIR/import/fixture.png"
  for item in $(printf '%s' "$items" | jq -r '.items[] | select(.image != null) | .id'); do
    curl -sS -f -H "Authorization: Bearer $token" -o "$OUT_DIR/import/$item.png" \
      "$API/inventories/$id/items/$item/image" || die "import: could not read the photograph of $item"
    cmp -s "$OUT_DIR/import/$item.png" "$OUT_DIR/import/fixture.png" ||
      die "import: the photograph of $item is not the fixture's bytes"
  done
  log "import: $with_photo photographs arrived byte for byte"
}

cleanup() {
  load_env
  if [ "${PLATFORM:-android}" = "ios" ]; then
    rm -f "$(ios_files_dir)/$FIXTURE_NAME"
  else
    ensure_sdk
    adb_run -s "$ANDROID_SERIAL" shell rm -f "$REMOTE" >/dev/null 2>&1 || true
  fi
  [ -n "${E2E_IMPORT_NAME:-}" ] || { log "import: nothing was pushed, so nothing to clean up"; return 0; }
  # An import creates a NEW inventory owned by whoever ran it, and this one runs on staging: a run that
  # left it behind would leave one per run, for ever. seed.sh's teardown deletes every inventory this
  # user owns and then the user, so this is belt and braces -- and the loud line when it cannot.
  local token id
  # `api` dies on a non-2xx, which run.sh turns into one loud line beside its teardown: a staging
  # inventory nobody deleted is worth a red line and not a silent success.
  token="$(user_token)"
  api GET /inventories "$token" |
    jq -r --arg n "$E2E_IMPORT_NAME" '.[] | select(.role == "owner") | select(.name == $n) | .id' |
    while read -r id; do
      log "import: deleting the imported inventory $id"
      api DELETE "/inventories/$id" "$token" >/dev/null || log "import: could not delete inventory $id"
    done
}

case "${1:-}" in
  push) push ;;
  check) check ;;
  cleanup) cleanup ;;
  *) die "usage: import-fixture.sh push|check|cleanup" ;;
esac
