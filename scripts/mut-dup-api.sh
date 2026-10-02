#!/usr/bin/env bash
# Batched must-run mutations for PR P2 -- duplicate detection's API: the scoped statements and
# the search words (issue #378, plan docs/superpowers/plans/2026-10-01-duplicate-detection.md,
# task 9).
#
#   w0-build feat/duplicates-api 'bash scripts/mut-dup-api.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted. The
# sqlx macros run against the slot's live database, so a changed statement still compiles.
set -uo pipefail
cd "$(dirname "$0")/.."

DUP=api/src/items/duplicates.rs
FIND=api/src/ai/find.rs
BAK=$(mktemp -d)
restore() { cp "$BAK/duplicates.rs" "$DUP"; cp "$BAK/find.rs" "$FIND"; }
trap 'restore; rm -rf "$BAK"' EXIT
cp "$DUP" "$BAK/duplicates.rs"
cp "$FIND" "$BAK/find.rs"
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
  if ! (cd api && cargo nextest run --no-run --test "$1" >/dev/null 2>&1); then
    echo "DID NOT BUILD (BAD)"; fail=1; return
  fi
  local out
  if out=$(cd api && cargo nextest run --test "$1" -E "test(=$2)" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q "panicked at" <<<"$out"; then
    echo "RED (good)"
    grep -A3 "panicked at" <<<"$out" | head -4 | sed 's/^/    /'
  else
    echo "RED WITHOUT A PANIC (BAD: the run failed for another reason)"; fail=1
    tail -5 <<<"$out" | sed 's/^/    /'
  fi
}

mutate() { # mutate <label> <file> <old> <new> <test file> <test name>...
  local label=$1 file=$2 old=$3 new=$4 test=$5; shift 5
  for name in "$@"; do
    echo -n "$label [$test::$name]: "
    if swap "$file" "$old" "$new"; then run_api "$test" "$name"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
    restore
  done
}

# MA1 -- the exact statement is this inventory's. The first `where` line is unique to
# `exact_candidates`: `candidates_by_id` reads `where i.inventory_id = $1` + its id line.
mutate "MA1 exact_candidates unscoped" "$DUP" \
'            where i.inventory_id = $1
              and i.deleted_at is null
              and (   exists' \
'            where true
              and i.deleted_at is null
              and (   exists' \
  duplicates_scope another_inventorys_item_is_never_a_candidate

# MA2 -- a trashed item is never a candidate.
mutate "MA2 exact_candidates reads the trash" "$DUP" \
'            where i.inventory_id = $1
              and i.deleted_at is null
              and (   exists' \
'            where i.inventory_id = $1
              and (   exists' \
  duplicates_scope a_trashed_item_is_never_a_candidate

# MA3 -- candidates_by_id hydrates only this inventory's live items.
mutate "MA3 candidates_by_id unscoped" "$DUP" \
'            where i.inventory_id = $1
              and i.deleted_at is null
              and i.id = any($2)"#,' \
'            where i.deleted_at is null
              and i.id = any($2)"#,' \
  duplicates_scope an_id_from_another_inventory_hydrates_nothing

# MA4 -- `term` carries no serial and no barcode, for both callers.
mutate "MA4 term carries the identifiers" "$FIND" \
'        if key != crate::ai::draft::BRAND_KEY
            && key != crate::items::duplicates::SERIAL_KEY
            && key != crate::items::duplicates::BARCODE_KEY
        {' \
'        if key != crate::ai::draft::BRAND_KEY {' \
  term_identifiers placement_embeds_no_serial_or_barcode duplicates_embed_no_serial_or_barcode

exit $fail
