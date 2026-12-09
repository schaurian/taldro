#!/usr/bin/env bash
# final3: pair | unpair a fake label printer named "Hallway label printer" in Home (repo's fake-printer.sh recipe).
# Needs TALDRO_E2E_BASE_URL and TALDRO_E2E_SEED_TOKEN in the environment. State file: $2 (default ./printer.state)
set -euo pipefail
API="$TALDRO_E2E_BASE_URL/api/v1"; T="$TALDRO_E2E_SEED_TOKEN"; INV=01a136d1-0c3c-7431-8c77-7c0f14a38e84
S="${2:-./printer.state}"
call() { local args=(-sS -f -X "$1" -H 'Accept: application/json' -H "Authorization: Bearer $3"); [ -z "${4:-}" ] || args+=(-H 'Content-Type: application/json' -d "$4"); curl "${args[@]}" "$API$2"; }
case "$1" in
  pair)
    code=$(call POST "/inventories/$INV/printers/pairings" "$T" | jq -r .code)
    paired=$(curl -fsS -X POST -H 'Content-Type: application/json' -d "$(jq -nc --arg c "$code" '{code:$c,agent_name:"study-pc",version:"0.4.0"}')" "$API/agent/pair")
    agent=$(printf '%s' "$paired" | jq -r .agent_id); cred=$(printf '%s' "$paired" | jq -r .credential)
    call PUT /agent/printers "$cred" '{"queues":[{"queue":"Brother_QL_700","make_model":"Brother QL-700","media":{"width_mm":62,"length_mm":null,"kind":"continuous"},"media_source":"printer"}]}' > /dev/null
    printer=$(call POST "/inventories/$INV/printers" "$T" "$(jq -nc --arg a "$agent" '{agent_id:$a,queue:"Brother_QL_700"}')" | jq -r .id)
    call PATCH "/inventories/$INV/printers/$printer" "$T" '{"name":"Hallway label printer"}' > /dev/null
    printf 'AGENT=%s\nPRINTER=%s\n' "$agent" "$printer" > "$S"; echo "paired printer $printer agent $agent" ;;
  unpair)
    . "$S"
    call DELETE "/inventories/$INV/printers/$PRINTER" "$T" > /dev/null || echo "printer delete failed"
    call DELETE "/inventories/$INV/printer-agents/$AGENT" "$T" > /dev/null || echo "agent delete failed"
    rm -f "$S"; echo "unpaired" ;;
esac
call GET "/inventories/$INV/printers" "$T" | jq -c '{printers: [.printers[].name], agents: [.agents[].name]}'
