#!/usr/bin/env bash
# Provisioning for the Maestro flows (spec 9.5), driven by run.sh:
#   seed.sh pass1      e2e-<RUN_ID> and e2e-<RUN_ID>-other, two invites, throwaway user a, the fixtures, env.pass1
#   seed.sh pass2      e2e-<RUN_ID>-p2 with the same fixtures for the FORCE_NO_INDEX pass, env.pass2
#   seed.sh teardown   deletes what the run created, including user b from flow 02
#   seed.sh prune      only the stale e2e-* sweep pass1 starts with (below); RUN_ID may be any label
# Environment: TALDRO_E2E_BASE_URL, TALDRO_E2E_SEED_TOKEN, RUN_ID, OUT_DIR (run.sh exports all four), and
# optionally TALDRO_E2E_OWNER_EMAIL / TALDRO_E2E_OWNER_PASSWORD for flows 21 and 22 (see below). Neither
# needs anything seeded of its own: the owner owns every e2e-<RUN_ID> inventory this script creates, so the
# box flow 21 asks about is already there. Optionally TALDRO_E2E_PLAN_EMAIL / TALDRO_E2E_PLAN_PASSWORD /
# TALDRO_E2E_PLAN_KEY for flow 24 (see `plan_prepare`).
set -euo pipefail

E2E_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
. "$E2E_DIR/lib.sh"

API="${TALDRO_E2E_BASE_URL:?set TALDRO_E2E_BASE_URL}/api/v1"
SEED_TOKEN="${TALDRO_E2E_SEED_TOKEN:?set TALDRO_E2E_SEED_TOKEN}"
RUN_ID="${RUN_ID:?RUN_ID is set by run.sh}"
OUT_DIR="${OUT_DIR:-$E2E_DIR/out/$RUN_ID}"
E2E_PASSWORD="${E2E_PASSWORD:-e2e-correct-horse}"

# The staging OWNER, for flow 22 only. It holds an Enterprise plan key on staging (rollout G1 of
# docs/superpowers/plans/2026-09-21-plans-api.md), so its AI is uncounted and never meets the taste's
# verification rule or the daily cap; the throwaway user `pass1` registers never verifies its address.
# Bitwarden: "taldro staging seed owner".
#
# OPTIONAL, and that is a coordinator ruling rather than a convenience: flow 22 calls a real provider and
# costs money, so a provider outage or a spend limit must not be able to turn every other lane's full-suite
# run red. Without these two, run.sh leaves 22 out of the DEFAULT selection and says so in one loud line; an
# explicit `--flows 22` still fails, loudly, on the check in that flow's own selection.
OWNER_EMAIL="${TALDRO_E2E_OWNER_EMAIL:-}"
OWNER_PASSWORD="${TALDRO_E2E_OWNER_PASSWORD:-}"
# The plan account, for flow 24 only (docs/superpowers/plans/2026-09-21-plans-android.md, decided question 15).
# A FIXED account, not the throwaway user: a key is claimed at most once per server, and a run that died after
# redeeming would leave it claimed by a user nobody can sign in as again. Its inventory's name does not start
# with "e2e-", so neither prune_old nor the teardown of the seed owner's inventories can ever match it.
PLAN_EMAIL="${TALDRO_E2E_PLAN_EMAIL:-}"
PLAN_PASSWORD="${TALDRO_E2E_PLAN_PASSWORD:-}"
PLAN_KEY="${TALDRO_E2E_PLAN_KEY:-}"
PLAN_INVENTORY_NAME="e2e plan account"
# The `e2e qr` fixture's tag, and the payload of the poster flow 09 scans (task 12 renders it from this variable).
E2E_TAG_QR="TALDRO/e2e?run=$RUN_ID"
# The product barcode flow 20 injects: a real EAN-13 (Ritter Sport). NOT run-scoped, and deliberately: a
# barcode is the same thirteen digits on every tin in the world, which is the whole point of treating one as
# a tag. Nothing claims it — flow 20 only asserts that the sheet offers to — so it stays unknown across runs.
E2E_TAG_EAN="4006381333931"
command -v jq >/dev/null || die "jq is required (sudo apt install jq)"
mkdir -p "$OUT_DIR"

# Register, login, item create and DELETE /me answer 503 `unavailable` with a Retry-After header (whole seconds)
# while the server is at capacity (API 0.2.0). That is a wait, not a refusal: send sleeps as long as the header says
# and asks again, five attempts in all, as run.sh's teardown does, and the fifth answer counts like any other.
SEND_ATTEMPTS=5

# send <method> <path> <token|-> [json]: one API call, repeated on 503. Sets HTTP_STATUS and HTTP_BODY; returns 1
# when curl itself fails, so there is no status at all.
send() {
  local method="$1" path="$2" token="$3" body="${4:-}" response retry_after attempt
  local args=(-sS -X "$method" -H 'Accept: application/json' -w $'\n%{http_code} %header{retry-after}')
  [ "$token" = "-" ] || args+=(-H "Authorization: Bearer $token")
  [ -z "$body" ] || args+=(-H 'Content-Type: application/json' -d "$body")
  for ((attempt = 1; ; attempt++)); do
    response="$(curl "${args[@]}" "$API$path")" || return 1
    read -r HTTP_STATUS retry_after <<<"$(printf '%s' "$response" | tail -n1)"
    HTTP_BODY="$(printf '%s' "$response" | sed '$d')"
    if [ "$HTTP_STATUS" != "503" ] || [ "$attempt" -ge "$SEND_ATTEMPTS" ]; then
      return 0
    fi
    case "$retry_after" in '' | *[!0-9]*) retry_after=1 ;; esac
    log "$method $path: 503 unavailable (attempt $attempt of $SEND_ATTEMPTS); asking again in ${retry_after}s"
    sleep "$retry_after"
  done
}

# api <method> <path> <token|-> [json] -> response body; dies on a non-2xx, naming the API error code.
api() {
  local method="$1" path="$2"
  send "$@" || die "$method $path: curl failed"
  case "$HTTP_STATUS" in
    2*) printf '%s' "$HTTP_BODY" ;;
    *) die "$method $path -> $HTTP_STATUS $(printf '%s' "$HTTP_BODY" | jq -r '.error.code // "?"')" ;;
  esac
}

# api_try: like api, but prints nothing and returns 1 on a non-2xx (teardown uses it).
api_try() {
  send "$@" || return 1
  case "$HTTP_STATUS" in
    2*) printf '%s' "$HTTP_BODY" ;;
    *) return 1 ;;
  esac
}

login() { # <email> <password> -> token; a 503 is waited out in send
  api POST /auth/login - "$(jq -nc --arg e "$1" --arg p "$2" '{email:$e,password:$p,token_name:"e2e runner"}')" |
    jq -r .token
}

new_inventory() { # <name> -> id (as the seed owner)
  api POST /inventories "$SEED_TOKEN" "$(jq -nc --arg n "$1" '{name:$n}')" | jq -r .id
}

new_invite() { # <inventory id> -> code
  api POST "/inventories/$1/invites" "$SEED_TOKEN" '{"role":"editor","expires_in_hours":24,"max_uses":10}' |
    jq -r .code
}

new_item() { # <token> <inventory id> <name> <tag> [parent id] -> id
  local body
  body="$(jq -nc --arg n "$3" --arg t "$4" --arg p "${5:-}" \
    '{name:$n,tags:[$t]} + (if $p == "" then {} else {parent_id:$p} end)')"
  api POST "/inventories/$2/items" "$1" "$body" | jq -r .id
}

trash_item() { api DELETE "/inventories/$2/items/$3" "$1" >/dev/null; } # <token> <inv> <item>

plan_account_present() { [ -n "$PLAN_EMAIL" ] && [ -n "$PLAN_PASSWORD" ] && [ -n "$PLAN_KEY" ]; }

# plan_login <invite code> -> token: sign in, or -- on a server that has never seen the account -- register it
# once with the invite, which also makes it a member of that invite's inventory.
plan_login() {
  local body
  if body="$(api_try POST /auth/login - "$(jq -nc --arg e "$PLAN_EMAIL" --arg p "$PLAN_PASSWORD" \
    '{email:$e,password:$p,token_name:"e2e runner"}')")"; then
    printf '%s' "$body" | jq -r .token
    return 0
  fi
  api POST /auth/register - "$(jq -nc --arg e "$PLAN_EMAIL" --arg p "$PLAN_PASSWORD" --arg c "$1" \
    '{email:$e,password:$p,display_name:"e2e plan account",invite_code:$c,token_name:"e2e runner"}')" | jq -r .token
}

# plan_release <token>: every key the account holds, released -- so every run starts from Free, whatever the
# last one left behind. The key string is never printed: only key ids travel here.
plan_release() {
  # Collected first and looped over second, rather than piped into a `while`: under `set -euo pipefail` the
  # read side of a pipe is a subshell, and one empty line or one jq parse error in it would abort the whole
  # seed -- and with it every flow in the run -- over a key this function is only trying to tidy up. A key id
  # is a ULID, so splitting on whitespace is safe.
  local id ids
  ids="$({ api_try GET /me/plan "$1" || true; } | jq -r '.held[]?.key_id' 2>/dev/null || true)"
  for id in $ids; do
    api_try DELETE "/me/plan?key_id=$id" "$1" >/dev/null || log "could not release plan key $id"
  done
}

# plan_prepare <the run's -other invite> -> the KEY=VALUE lines flow 24 reads.
plan_prepare() {
  local token inv count i id
  token="$(plan_login "$1")"
  # A member of this run's -other inventory as well as of its own, so its picker always shows two rows and
  # sign-in-plan.yaml can pick by id, exactly as sign-in.yaml does for user a. A second accept is refused,
  # harmlessly, on the run that registered with this invite.
  api_try POST "/invites/$1/accept" "$token" >/dev/null || true
  plan_release "$token"
  inv="$(api GET /inventories "$token" | jq -r --arg n "$PLAN_INVENTORY_NAME" \
    '[.[] | select(.role == "owner" and .name == $n)][0].id // empty')"
  [ -n "$inv" ] || inv="$(api POST /inventories "$token" "$(jq -nc --arg n "$PLAN_INVENTORY_NAME" '{name:$n}')" | jq -r .id)"
  # At least FOUR live items: the e2e key allows three, so the redeemed plan is over its limit and read-only --
  # the spec's "read-only explanation" -- and removing the key makes it Free, and writable, again.
  count="$(api GET /inventories "$token" | jq -r --arg id "$inv" '.[] | select(.id == $id) | .item_count')"
  count="${count:-0}"
  for ((i = count; i < 4; i++)); do
    api POST "/inventories/$inv/items" "$token" "$(jq -nc --arg n "e2e plan item $i" '{name:$n}')" >/dev/null
  done
  # Every token but this one. The app signs in afresh on every run (`clearState`), and a FIXED account would
  # otherwise collect one device row per run until Settings' tokens card pushed the Plan group -- which flow 24
  # reads above that card -- out of the scroll the flow makes.
  api GET /me/tokens "$token" | jq -r '.[] | select(.current | not) | .id' | while read -r id; do
    api_try DELETE "/me/tokens/$id" "$token" >/dev/null || log "could not revoke plan account token $id"
  done
  api_try POST /auth/logout "$token" >/dev/null || true
  log "pass 1: plan account ready, inventory $inv"
  echo "E2E_PLAN_EMAIL=$PLAN_EMAIL"
  echo "E2E_PLAN_PASSWORD=$PLAN_PASSWORD"
  echo "E2E_PLAN_KEY=$PLAN_KEY"
  echo "E2E_PLAN_INVENTORY_ID=$inv"
}

# The `e2e qr` fixture's tag as a scannable poster (spec 9.5 step 3): TALDRO/e2e?run=<RUN_ID>, verbatim.
#
# No automated flow reads it. `set_scene_image` can load it into the emulator's virtual scene, but
# `Toren1BD.posters` fixes the wall poster at a position the default camera does not face, and the scene
# camera's pose follows the virtual sensors with no headless way to aim it — so `run.sh` no longer pays an
# emulator restart to place a poster nothing can see. It is rendered for the runs that CAN use it: a
# windowed emulator whose camera you drive by hand, and a physical device pointed at the printed file.
render_qr() {
  local payload="$1" out="$2"
  # A warning and not a `die`: no automated flow reads this poster (see the comment above), and the
  # iOS run is on a Mac where qrencode is not part of any toolchain this repository pins. Failing a
  # 14-flow suite for a convenience artefact nothing asserts on was the wrong trade.
  if ! command -v qrencode >/dev/null 2>&1; then
    log "qrencode is not installed, so no QR poster was rendered (brew install qrencode / apt install qrencode)"
    return 0
  fi
  mkdir -p "$(dirname "$out")"
  # PNG32, not qrencode's default: the default writes a 1-bit colormap PNG (bit depth 1, colour type 3) and
  # the emulator's virtual-scene poster loader wants a plain 8-bit RGBA one. A poster it cannot decode is not
  # an error anywhere — the scene just keeps its placeholder texture, which looks exactly like a poster the
  # camera is not pointed at. See the PR body for what is and is not proven about flow 09.
  qrencode -t PNG32 -o "$out" -s 24 -m 6 --level=H "$payload"
  log "poster $out for payload $payload"
}

# The `e2e` barcode as a scannable poster, beside [render_qr] and with the same caveat: no automated flow
# reads it, because `Toren1BD.posters` fixes the wall poster where the default camera does not look. It is
# rendered for an interactive run that wants to aim a real scene camera at something.
#
# Unlike [render_qr] this SKIPS rather than dies when its renderer is missing. `qrencode` is what flow 09's
# poster needs and the harness has always required it; `zint` is on no CI image, and a hard requirement here
# would fail the seed — and with it every flow in the run — over a poster nothing asserts against. w0 has it
# since 2026-10-01 (#429, where its skip line sat at the top of a failing log tail and was not the cause);
# run.sh's usage lists both renderers as the optional tools they are.
render_ean13() {
  local digits="$1" out="$2"
  if ! command -v zint >/dev/null 2>&1; then
    log "zint is not installed (apt install zint); skipping the barcode poster for $digits"
    return 0
  fi
  mkdir -p "$(dirname "$out")"
  zint --barcode=13 --data="$digits" --scale=6 --output="$out"
  log "poster $out for barcode $digits"
}

# The fixture shelf of spec 9.5, created in one inventory; prints the KEY=VALUE lines for it.
seed_fixtures() { # <token> <inventory id>
  local token="$1" inv="$2" box_a box_b in_b item_a item_c item_d stow trashed browse trashed_new id
  box_a="$(new_item "$token" "$inv" 'e2e box A' 'e2e-box-a')"
  box_b="$(new_item "$token" "$inv" 'e2e box B' 'e2e-box-b' "$box_a")"
  in_b="$(new_item "$token" "$inv" 'e2e in B' 'e2e-item-in-b' "$box_b")"
  item_a="$(new_item "$token" "$inv" 'e2e item A' 'e2e-item-a')"
  item_c="$(new_item "$token" "$inv" 'e2e item C' 'e2e-item-c' "$box_a")"
  item_d="$(new_item "$token" "$inv" 'e2e item D' 'e2e-item-d')"
  stow="$(new_item "$token" "$inv" 'e2e trashed for stow' 'e2e-item-trashed-stow')"
  trashed="$(new_item "$token" "$inv" 'e2e trashed' 'e2e-item-trashed')"
  browse="$(new_item "$token" "$inv" 'e2e trashed for browse' 'e2e-item-trashed-browse')"
  # Redesign 10.5: 11a creates a new item on this one's tag, which moves the tag off it for good.
  trashed_new="$(new_item "$token" "$inv" 'e2e trashed for a new item' 'e2e-item-trashed-new')"
  new_item "$token" "$inv" 'e2e qr' "$E2E_TAG_QR" >/dev/null
  for id in "$stow" "$trashed" "$browse" "$trashed_new"; do trash_item "$token" "$inv" "$id"; done
  cat <<EOF
E2E_TAG_BOX_A=e2e-box-a
E2E_BOX_A_ID=$box_a
E2E_TAG_BOX_B=e2e-box-b
E2E_BOX_B_ID=$box_b
E2E_TAG_ITEM_IN_B=e2e-item-in-b
E2E_ITEM_IN_B_ID=$in_b
E2E_TAG_ITEM_A=e2e-item-a
E2E_ITEM_A_ID=$item_a
E2E_TAG_ITEM_C=e2e-item-c
E2E_ITEM_C_ID=$item_c
E2E_TAG_ITEM_D=e2e-item-d
E2E_ITEM_D_ID=$item_d
E2E_TAG_TRASHED_STOW=e2e-item-trashed-stow
E2E_TAG_TRASHED=e2e-item-trashed
E2E_TRASHED_ID=$trashed
E2E_TAG_TRASHED_BROWSE=e2e-item-trashed-browse
E2E_TRASHED_BROWSE_ID=$browse
E2E_TAG_TRASHED_NEW=e2e-item-trashed-new
E2E_TRASHED_NEW_ID=$trashed_new
E2E_TAG_QR=$E2E_TAG_QR
E2E_TAG_EAN=$E2E_TAG_EAN
E2E_TAG_NEW=e2e-new-$RUN_ID
EOF
}

# The inventory flow 22 files its draft in (#374): a box holding two televisions and one unrelated thing at the
# top level, so the placement of the drafted TV answers from its likes -- "2 of the 3 things most like this
# are in it" -- rather than falling back to the newest box. The emulator's scene camera always faces the same
# flat-screen TV on a media console, and the draft names it so. Probed on staging 2026-09-28 against the drafts
# of runs 20260928T090427Z and pr402: likes 2 of 3 for both, and for a plain "Television" too.
#
# An inventory of its own, not the shared fixtures: flow 25 finds by photo in E2E_INVENTORY_ID, and two
# televisions there would change what it finds. Named e2e-<RUN_ID>-place, so teardown and prune_old take it.
# Prints the KEY=VALUE lines flow 22 reads.
seed_place() {
  local inv box
  inv="$(new_inventory "e2e-$RUN_ID-place")"
  box="$(api POST "/inventories/$inv/items" "$SEED_TOKEN" '{"name":"e2e living room"}' | jq -r .id)"
  api POST "/inventories/$inv/items" "$SEED_TOKEN" "$(jq -nc --arg p "$box" \
    '{name:"Flat-screen television",description:"A flat-screen TV on a wooden media console",parent_id:$p}')" >/dev/null
  api POST "/inventories/$inv/items" "$SEED_TOKEN" "$(jq -nc --arg p "$box" \
    '{name:"TV",description:"A television showing a test pattern",parent_id:$p}')" >/dev/null
  api POST "/inventories/$inv/items" "$SEED_TOKEN" '{"name":"Kochtopf","description":"A stainless steel cooking pot"}' >/dev/null
  log "pass 1: placement inventory $inv"
  # The box's name is not written here: env.pass1 is sourced by teardown, and a value with spaces would run.
  echo "E2E_PLACE_INVENTORY_ID=$inv"
}

# Inventories named e2e-* from ANY earlier run, not just this one, older than E2E_PRUNE_AGE_HOURS (6 by
# default): failed runs leave their fixtures behind, and 43 of them on staging made the flows scroll. 6 h is
# far longer than a run, so a concurrent Android or iOS run's inventories are never touched. The age is
# compared in epoch seconds inside jq, which reads the API's RFC 3339 created_at (fraction and offset
# stripped) the same way on GNU and BSD. A delete that fails is logged and skipped, never fatal: pruning
# is housekeeping, and the run it precedes must still start.
E2E_PRUNE_AGE_HOURS="${E2E_PRUNE_AGE_HOURS:-6}"
prune_old() {
  local cutoff id list kept pruned=0
  cutoff=$(($(date -u +%s) - E2E_PRUNE_AGE_HOURS * 3600))
  list="$(api GET /inventories "$SEED_TOKEN")"
  for id in $(printf '%s' "$list" | jq -r --argjson cutoff "$cutoff" '
      .[] | select(.role == "owner") | select(.name | startswith("e2e-"))
      | select((.created_at | sub("\\.[0-9]+"; "") | sub("(\\+00:00|Z)$"; "Z") | fromdateiso8601) < $cutoff)
      | .id'); do
    if api_try DELETE "/inventories/$id" "$SEED_TOKEN" >/dev/null; then
      pruned=$((pruned + 1))
    else
      log "prune: could not delete stale inventory $id (HTTP ${HTTP_STATUS:-none})"
    fi
  done
  kept="$(printf '%s' "$list" | jq '[.[] | select(.role == "owner") | select(.name | startswith("e2e-"))] | length')"
  log "prune: deleted $pruned stale e2e-* inventories older than ${E2E_PRUNE_AGE_HOURS}h; $((kept - pruned)) e2e-* left"
}

pass1() {
  prune_old
  local name="e2e-$RUN_ID" inv other invite_a invite_b invite_other email registered token other_tag server
  # Anonymous, and the only thing the harness asks about the INSTANCE rather than about its own fixtures.
  # Flow 16 reads `email` to decide whether it has anything to assert at all; `registration` is written
  # beside it for the register flows to gate on next.
  server="$(api GET /server -)"
  inv="$(new_inventory "$name")"
  other="$(new_inventory "$name-other")"
  invite_a="$(new_invite "$inv")"          # user a registers with this one
  invite_b="$(new_invite "$inv")"          # flow 02 registers user b with this one
  invite_other="$(new_invite "$other")"
  email="e2e-$RUN_ID-a@taldro.test"
  registered="$(api POST /auth/register - "$(jq -nc --arg e "$email" --arg p "$E2E_PASSWORD" --arg c "$invite_a" \
    '{email:$e,password:$p,display_name:"e2e user a",invite_code:$c,token_name:"e2e runner"}')")"
  token="$(printf '%s' "$registered" | jq -r .token)"
  api POST "/invites/$invite_other/accept" "$token" >/dev/null
  other_tag="$(new_item "$token" "$other" 'e2e other' 'e2e-item-other')"
  log "pass 1: inventory $inv, other $other, user $email"
  # Label printers (#420, plan decided question 30): only with run.sh --fake-printer.
  if [ "${E2E_FAKE_PRINTER:-}" = 1 ]; then
    API="$API" SEED_TOKEN="$SEED_TOKEN" "$E2E_DIR/fake-printer.sh" "$inv"
  fi
  {
    echo "BASE_URL=$TALDRO_E2E_BASE_URL"
    echo "RUN_ID=$RUN_ID"
    echo "E2E_EMAIL=$email"
    echo "E2E_PASSWORD=$E2E_PASSWORD"
    # Written only when set: an empty `-e E2E_OWNER_EMAIL=` would have Maestro type nothing into the field
    # and fail flow 22 twenty seconds later on a picker that never appears, instead of at its selection.
    [ -z "$OWNER_EMAIL" ] || echo "E2E_OWNER_EMAIL=$OWNER_EMAIL"
    [ -z "$OWNER_PASSWORD" ] || echo "E2E_OWNER_PASSWORD=$OWNER_PASSWORD"
    # Only flow 22 reads it, and flow 22 runs only with the owner's credentials.
    [ -z "$OWNER_EMAIL" ] || seed_place
    echo "E2E_EMAIL_B=e2e-$RUN_ID-b@taldro.test"
    echo "E2E_INVITE_CODE=$invite_a"
    echo "E2E_INVITE_CODE_B=$invite_b"
    echo "E2E_INVENTORY_ID=$inv"
    echo "E2E_INVENTORY_NAME=$name"
    echo "E2E_OTHER_INVENTORY_ID=$other"
    echo "E2E_TAG_OTHER=e2e-item-other"
    echo "E2E_OTHER_ITEM_ID=$other_tag"
    echo "E2E_SERVER_EMAIL=$(printf '%s' "$server" | jq -r .email)"
    echo "E2E_REGISTRATION=$(printf '%s' "$server" | jq -r .registration)"
    # Always written, true or false: flow 13 compares it, and an absent variable is not "false" to Maestro.
    if [ "${E2E_FAKE_PRINTER:-}" = 1 ]; then echo "E2E_FAKE_PRINTER=true"; else echo "E2E_FAKE_PRINTER=false"; fi
    seed_fixtures "$token" "$inv"
    ! plan_account_present || plan_prepare "$invite_other"
  } >"$OUT_DIR/env.pass1"
  # The poster flow 09 scans (spec 9.5 step 3): the payload is the `e2e qr` fixture's tag, verbatim.
  render_qr "$E2E_TAG_QR" "$E2E_DIR/qr/$RUN_ID.png"
  # Flow 20's barcode, for the same interactive use and with the same caveat (see [render_ean13]).
  render_ean13 "$E2E_TAG_EAN" "$E2E_DIR/qr/$RUN_ID-ean13.png"
  log "pass 1: wrote $OUT_DIR/env.pass1"
}

pass2() {
  [ -f "$OUT_DIR/env.pass1" ] || die "pass2 needs pass1 (no $OUT_DIR/env.pass1)"
  # shellcheck disable=SC1091
  set -a && . "$OUT_DIR/env.pass1" && set +a
  local name="e2e-$RUN_ID-p2" inv invite token
  inv="$(new_inventory "$name")"
  invite="$(new_invite "$inv")"
  token="$(login "$E2E_EMAIL" "$E2E_PASSWORD")"
  api POST "/invites/$invite/accept" "$token" >/dev/null
  log "pass 2: inventory $inv"
  {
    echo "BASE_URL=$TALDRO_E2E_BASE_URL"
    echo "RUN_ID=$RUN_ID"
    echo "E2E_EMAIL=$E2E_EMAIL"
    echo "E2E_PASSWORD=$E2E_PASSWORD"
    echo "E2E_INVENTORY_ID=$inv"
    echo "E2E_INVENTORY_NAME=$name"
    # Flow 08 scans the foreign tag in both passes; user a is still a member of the -other inventory.
    echo "E2E_TAG_OTHER=$E2E_TAG_OTHER"
    seed_fixtures "$token" "$inv"
  } >"$OUT_DIR/env.pass2"
  log "pass 2: wrote $OUT_DIR/env.pass2"
}

teardown() {
  [ -f "$OUT_DIR/env.pass1" ] || { log "teardown: no env.pass1, nothing to do"; return 0; }
  # shellcheck disable=SC1091
  set -a && . "$OUT_DIR/env.pass1" && set +a
  local token id
  # 1. user a: the inventories it owns (flow 03 creates one), then the account itself.
  if token="$(login "$E2E_EMAIL" "$E2E_PASSWORD" 2>/dev/null)"; then
    api GET /inventories "$token" | jq -r '.[] | select(.role == "owner") | .id' | while read -r id; do
      api_try DELETE "/inventories/$id" "$token" >/dev/null || log "teardown: could not delete inventory $id"
    done
    api_try DELETE /me "$token" "$(jq -nc --arg p "$E2E_PASSWORD" '{password:$p}')" >/dev/null ||
      log "teardown: could not delete $E2E_EMAIL"
  fi
  # 2. user b, when flow 02 ran; a failed login just means it did not.
  if token="$(login "$E2E_EMAIL_B" "$E2E_PASSWORD" 2>/dev/null)"; then
    api_try DELETE /me "$token" "$(jq -nc --arg p "$E2E_PASSWORD" '{password:$p}')" >/dev/null ||
      log "teardown: could not delete $E2E_EMAIL_B"
  fi
  # 3. the seed owner: every inventory of this run, pass 2 included.
  api GET /inventories "$SEED_TOKEN" |
    jq -r --arg run "e2e-$RUN_ID" '.[] | select(.role == "owner") | select(.name | startswith($run)) | .id' |
    while read -r id; do
      api_try DELETE "/inventories/$id" "$SEED_TOKEN" >/dev/null || log "teardown: could not delete inventory $id"
    done
  # 4. the plan account: release its key, whatever flow 24 left. The account and its inventory stay.
  if plan_account_present && token="$(login "$PLAN_EMAIL" "$PLAN_PASSWORD" 2>/dev/null)"; then
    plan_release "$token"
    api_try POST /auth/logout "$token" >/dev/null || true
  fi
  log "teardown: done"
}

# Sourced (by test-lib.sh), it only defines the functions.
[ "${BASH_SOURCE[0]}" = "$0" ] || return 0
case "${1:-}" in
  prune) prune_old ;;
  pass1) pass1 ;;
  pass2) pass2 ;;
  teardown) teardown ;;
  *) die "usage: seed.sh prune|pass1|pass2|teardown" ;;
esac
