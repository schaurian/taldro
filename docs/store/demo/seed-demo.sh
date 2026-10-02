#!/usr/bin/env bash
# Seeds the store-screenshot demo inventory into an account on a taldro server.
#
#   TALDRO_DEMO_BASE_URL=https://staging.api.taldro.com \
#   TALDRO_DEMO_EMAIL=… TALDRO_DEMO_PASSWORD=… \
#   docs/store/demo/seed-demo.sh en|de
#
# Reads inventory.<lang>.json beside this script: an inventory name and a tree of items (name, description,
# quantity, properties, photo key, children). The photos are fetched from Wikimedia Commons by the file names
# in photos.tsv (all CC0 or public domain) into $TALDRO_DEMO_PHOTOS (default ~/.cache/taldro-store-photos).
# An inventory of the same name in that account is DELETED first, so a re-run gives the same inventory.
# Prints `INVENTORY_ID=<uuid>` last.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
LANG_CODE="${1:?usage: seed-demo.sh en|de}"
TREE="$DIR/inventory.$LANG_CODE.json"
[ -f "$TREE" ] || { echo "no $TREE" >&2; exit 1; }
API="${TALDRO_DEMO_BASE_URL:?set TALDRO_DEMO_BASE_URL}/api/v1"
PHOTOS="${TALDRO_DEMO_PHOTOS:-$HOME/.cache/taldro-store-photos}"
UA="taldro-store-demo/1.0 (https://taldro.com)"
mkdir -p "$PHOTOS"

# api <method> <path> [json file]: prints the body; fails on any status >= 400.
api() {
  local out status
  out="$(mktemp)"
  if [ -n "${3:-}" ]; then
    status="$(curl -sS -o "$out" -w '%{http_code}' -X "$1" -H "Authorization: Bearer $TOKEN" \
      -H 'Content-Type: application/json' --data-binary "@$3" "$API$2")"
  else
    status="$(curl -sS -o "$out" -w '%{http_code}' -X "$1" -H "Authorization: Bearer $TOKEN" "$API$2")"
  fi
  if [ "$status" -ge 400 ]; then
    echo "$1 $2 -> $status: $(head -c 400 "$out")" >&2
    rm -f "$out"
    return 1
  fi
  cat "$out"
  rm -f "$out"
}

# photo <key>: path of a JPEG at most 1280 px wide, downloaded once.
photo() {
  local key="$1" title url
  if [ ! -s "$PHOTOS/$key.jpg" ]; then
    title="$(awk -F'\t' -v k="$key" '$1==k{print $2}' "$DIR/photos.tsv")"
    [ -n "$title" ] || { echo "photo key $key not in photos.tsv" >&2; return 1; }
    url="$(curl -sS -A "$UA" -G 'https://commons.wikimedia.org/w/api.php' \
      --data-urlencode "titles=$title" -d action=query -d prop=imageinfo -d iiprop=url -d iiurlwidth=1280 \
      -d format=json | jq -r '.query.pages[].imageinfo[0].thumburl')"
    curl -sSf -A "$UA" -o "$PHOTOS/$key.jpg" "$url"
  fi
  printf '%s' "$PHOTOS/$key.jpg"
}

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

if [ -n "${TALDRO_DEMO_TOKEN:-}" ]; then
  TOKEN="$TALDRO_DEMO_TOKEN"
else
  jq -n --arg e "${TALDRO_DEMO_EMAIL:?set TALDRO_DEMO_EMAIL}" --arg p "${TALDRO_DEMO_PASSWORD:?set TALDRO_DEMO_PASSWORD}" \
    '{email:$e,password:$p,token_name:"store demo seed"}' >"$TMP/login.json"
  TOKEN="$(curl -sSf -H 'Content-Type: application/json' --data-binary "@$TMP/login.json" "$API/auth/login" | jq -r .token)"
fi

NAME="$(jq -r .name "$TREE")"
for old in $(api GET /inventories | jq -r --arg n "$NAME" '.[] | select(.name==$n and .role=="owner") | .id'); do
  echo "deleting the earlier \"$NAME\" ($old)" >&2
  api DELETE "/inventories/$old" >/dev/null
done
jq -n --arg n "$NAME" '{name:$n}' >"$TMP/inv.json"
INV="$(api POST /inventories "$TMP/inv.json" | jq -r .id)"
echo "created \"$NAME\" ($INV)" >&2

# create <parent id or ""> <node json>: the item, then its children, depth first.
create() {
  local parent="$1" node="$2" key body id
  key="$(jq -r '.photo // empty' <<<"$node")"
  jq --arg p "$parent" '{name, description: (.description // ""), quantity: (.quantity // 1),
      properties: (.properties // {}), tags: (.tags // []), parent_id: (if $p == "" then null else $p end)}' <<<"$node" >"$TMP/item.json"
  if [ -n "$key" ]; then
    body="$(photo "$key")"
    base64 -w0 "$body" >"$TMP/b64"
    jq --rawfile b "$TMP/b64" '. + {image: {base64: $b, mime: "image/jpeg"}}' "$TMP/item.json" >"$TMP/item2.json"
    mv "$TMP/item2.json" "$TMP/item.json"
  fi
  id="$(api POST "/inventories/$INV/items" "$TMP/item.json" | jq -r .id)"
  echo "  + $(jq -r .name <<<"$node")" >&2
  jq -c '.children // [] | .[]' <<<"$node" | while IFS= read -r child; do create "$id" "$child"; done
}

jq -c '.items[]' "$TREE" | while IFS= read -r node; do create "" "$node"; done
echo "INVENTORY_ID=$INV"
