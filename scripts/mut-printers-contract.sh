#!/usr/bin/env bash
# Batched must-run mutations for PR P1 -- label printers, the contract (issue #420, plan
# docs/superpowers/plans/2026-09-28-label-printers.md, task 3).
#
#   w0-build feat/printers-contract 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_printing; bash scripts/mut-printers-contract.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

BAK=$(mktemp -d)
FILES=(api/src/printing/jobs.rs api/src/printing/agent_auth.rs)
for f in "${FILES[@]}"; do mkdir -p "$BAK/$(dirname "$f")"; cp "$f" "$BAK/$f"; done
restore() { for f in "${FILES[@]}"; do cp "$BAK/$f" "$f"; done; }
trap 'restore; rm -rf "$BAK"' EXIT
fail=0

swap() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys
path, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
s = open(path).read()
if s.count(old) != 1:
    print(f"ANCHOR NOT FOUND ({s.count(old)} matches) in {path}", file=sys.stderr)
    sys.exit(1)
open(path, "w").write(s.replace(old, new))
PY
}

run_api() {
  if ! (cd api && cargo nextest run --no-run --test it >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  local out
  if out=$(cd api && cargo nextest run --test it -E "test(/^$1::/) & test($2)" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"; grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1; tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run_api "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

mutate "MC1 a viewer prints" api/src/printing/jobs.rs \
'    _m: Member<Editor>,
    AppPath(_p): AppPath<ItemPath>,' \
'    _m: Member<Viewer>,
    AppPath(_p): AppPath<ItemPath>,' \
  printing_contract a_viewer_cannot_print_and_an_editor_reaches_the_stub

mutate "MC2 any bearer is an agent" api/src/printing/agent_auth.rs \
'        let plain = bearer(parts)' \
'        return Ok(Agent { id: Uuid::nil(), inventory_id: Uuid::nil() });
        #[allow(unreachable_code)]
        let plain = bearer(parts)' \
  printing_contract agent_routes_refuse_every_credential_until_pairing_ships

exit $fail
