#!/usr/bin/env bash
# Verification item of spec 11.6: a QR payload containing /, ?, # and a space round-trips through
# GET /api/v1/lookup/{tag} and GET /api/v1/inventories/{inv}/lookup/{tag} as one percent-encoded path
# segment. Reads TALDRO_E2E_BASE_URL and TALDRO_E2E_SEED_TOKEN (source .env.e2e first).
# Creates one inventory named client-spike-<stamp> and deletes it again, unless a check failed.
set -euo pipefail

BASE="${TALDRO_E2E_BASE_URL:?set TALDRO_E2E_BASE_URL to an origin}"
TOKEN="${TALDRO_E2E_SEED_TOKEN:?set TALDRO_E2E_SEED_TOKEN}"
API="${BASE%/}/api/v1"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
TAG='TALDRO/spike?run=1#frag with space'

jqf() { python3 -c 'import json,sys;print(json.load(sys.stdin)["'"$1"'"])'; }
enc() { python3 -c 'import sys,urllib.parse;print(urllib.parse.quote(sys.argv[1], safe=""))' "$1"; }
api() {
  local method="$1" path="$2"
  shift 2
  curl -fsS -X "$method" "$API$path" -H "Authorization: Bearer $TOKEN" \
    -H 'Content-Type: application/json' "$@"
}

INV="$(api POST /inventories -d "{\"name\":\"client-spike-$STAMP\"}" | jqf id)"
cleanup() { api DELETE "/inventories/$INV" >/dev/null || true; }
trap cleanup EXIT

ITEM="$(api POST "/inventories/$INV/items" \
  -d "$(python3 -c 'import json,sys;print(json.dumps({"name":"spike","tags":[sys.argv[1]]}))' "$TAG")" | jqf id)"
ENCODED="$(enc "$TAG")"
echo "tag        : $TAG"
echo "encoded    : $ENCODED"

GLOBAL="$(api GET "/lookup/$ENCODED" |
  python3 -c 'import json,sys;m=json.load(sys.stdin)["matches"];print(len(m), m[0]["item"]["id"] if m else "-")')"
SCOPED="$(api GET "/inventories/$INV/lookup/$ENCODED" | jqf id)"

echo "global     : $GLOBAL"
echo "scoped     : $SCOPED"
[ "$GLOBAL" = "1 $ITEM" ] || { echo "FAIL: GET /lookup/{tag} did not return the item" >&2; trap - EXIT; exit 1; }
[ "$SCOPED" = "$ITEM" ] || { echo "FAIL: the per-inventory lookup did not return the item" >&2; trap - EXIT; exit 1; }
echo "PASS: the payload round-trips as one percent-encoded path segment"
