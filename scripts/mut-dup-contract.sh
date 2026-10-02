#!/usr/bin/env bash
# Batched must-run mutations for PR P1 -- duplicate detection's contract and `quantity_delta`
# (issue #378, plan docs/superpowers/plans/2026-10-01-duplicate-detection.md, task 5).
#
#   w0-build feat/duplicates-contract 'bash scripts/mut-dup-contract.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted. The
# sqlx macros run against the slot's live database, so a changed statement still compiles.
set -uo pipefail
cd "$(dirname "$0")/.."

DUP=api/src/items/duplicates.rs
HAN=api/src/items/handlers.rs
BAK=$(mktemp -d)
restore() { cp "$BAK/duplicates.rs" "$DUP"; cp "$BAK/handlers.rs" "$HAN"; }
trap 'restore; rm -rf "$BAK"' EXIT
cp "$DUP" "$BAK/duplicates.rs"
cp "$HAN" "$BAK/handlers.rs"
export SQLX_OFFLINE=false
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

# Compiles first, so a mutation that does not build is reported as such and not as RED.
run_api() {
  if ! (cd api && cargo nextest run --no-run --test it >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  local out
  if out=$(cd api && cargo nextest run --test it -E "test(=$1::$2)" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"
    grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1
    tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run_api "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

# MC1 -- only an editor may ask.
mutate "MC1 a viewer may ask" "$DUP" \
'    _m: Member<Editor>,' \
'    _m: Member<crate::inventories::extract::Viewer>,' \
  duplicates_contract a_viewer_is_refused

# MC2 -- a delta adds to what is there, under concurrency.
mutate "MC2 the delta is an absolute set" "$HAN" \
'               quantity = coalesce($5, quantity + $9, quantity),' \
'               quantity = coalesce($5, $9, quantity),' \
  items_quantity_delta two_concurrent_adds_both_count

# MC3 -- a delta never takes the quantity out of range.
mutate "MC3 no range guard on the delta" "$HAN" \
'           where inventory_id = $1 and id = $2
             and ($9::int is null or quantity + $9 between 0 and 1000000)"#,' \
'           where inventory_id = $1 and id = $2"#,' \
  items_quantity_delta a_delta_below_zero_is_refused

exit $fail
