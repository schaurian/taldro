#!/usr/bin/env bash
# A fake print agent for the Maestro run (label printers plan, decided question 30): pairs with the
# run's inventory as the seed owner, reports queue `e2e` with a 62 mm roll, and makes it the printer
# "E2E printer". Nothing drains its jobs; the teardown deletes the inventory and with it everything.
#   fake-printer.sh <inventory id>      (API and SEED_TOKEN from the environment seed.sh exports)
set -euo pipefail
INV="${1:?inventory id}"
: "${API:?}" "${SEED_TOKEN:?}"
# One call; dies naming the status and the API's error code, so a 501 (the print API not deployed yet)
# says so instead of failing on an empty jq read.
call() { # <method> <path> <bearer> [json] -> body
  local method="$1" path="$2" bearer="$3" body="${4:-}" out status
  local args=(-sS -X "$method" -H 'Accept: application/json' -H "Authorization: Bearer $bearer" -w $'\n%{http_code}')
  [ -z "$body" ] || args+=(-H 'Content-Type: application/json' -d "$body")
  out="$(curl "${args[@]}" "$API$path")"
  status="$(printf '%s' "$out" | tail -n1)"
  out="$(printf '%s' "$out" | sed '$d')"
  case "$status" in
    2*) printf '%s' "$out" ;;
    *) echo "fake-printer: $method $path -> $status $(printf '%s' "$out" | jq -r '.error.code // "?"')" >&2; exit 1 ;;
  esac
}
code="$(call POST "/inventories/$INV/printers/pairings" "$SEED_TOKEN" | jq -r .code)"
paired="$(curl -fsS -X POST -H 'Content-Type: application/json' \
  -d "$(jq -nc --arg c "$code" '{code:$c,agent_name:"e2e agent",version:"e2e"}')" "$API/agent/pair")"
agent="$(printf '%s' "$paired" | jq -r .agent_id)"
credential="$(printf '%s' "$paired" | jq -r .credential)"
call PUT /agent/printers "$credential" \
  '{"queues":[{"queue":"e2e","make_model":"fake","media":{"width_mm":62,"length_mm":null,"kind":"continuous"},"media_source":"printer"}]}' \
  >/dev/null
printer="$(call POST "/inventories/$INV/printers" "$SEED_TOKEN" \
  "$(jq -nc --arg a "$agent" '{agent_id:$a,queue:"e2e"}')" | jq -r .id)"
call PATCH "/inventories/$INV/printers/$printer" "$SEED_TOKEN" '{"name":"E2E printer"}' >/dev/null
echo "fake printer $printer in $INV" >&2
