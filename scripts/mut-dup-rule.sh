#!/usr/bin/env bash
# Batched must-run mutations for PR P0 -- duplicate detection's pure rule and its calibration
# (issue #378, plan docs/superpowers/plans/2026-10-01-duplicate-detection.md, task 3).
#
#   w0-build feat/duplicates-rule 'bash scripts/mut-dup-rule.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted.
set -uo pipefail
cd "$(dirname "$0")/.."

DUP=api/src/items/duplicates.rs
BAK=$(mktemp -d)
trap 'cp "$BAK/duplicates.rs" "$DUP"; rm -rf "$BAK"' EXIT
cp "$DUP" "$BAK/duplicates.rs"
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

mutate() { # mutate <label> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$DUP" "$2" "$3"; then run_api "$4" "$5"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  cp "$BAK/duplicates.rs" "$DUP"
}

# MD1 -- a disagreeing property vetoes `name` and `meaning`.
mutate "MD1 vetoed is the box alone" \
'    c.is_box || disagrees(&probe.properties, &c.properties)' \
'    c.is_box' \
  duplicates_pure a_disagreeing_property_vetoes_name_and_meaning

# MD2 -- a box matches only through tag, serial, barcode.
mutate "MD2 a box is not vetoed" \
'    c.is_box || disagrees(&probe.properties, &c.properties)' \
'    disagrees(&probe.properties, &c.properties)' \
  duplicates_pure a_box_matches_only_exactly

# MD3 -- below DUP_FLOOR nothing is a meaning match: the floor lowered to exactly the highest
# unvetoed D/E score the calibration recorded (Christbaumständer -> Christbaumkugeln, 0.8974).
mutate "MD3 floor at the highest D/E score" \
'pub const DUP_FLOOR: Option<f32> = Some(0.91);' \
'pub const DUP_FLOOR: Option<f32> = Some(0.8974);' \
  duplicates_rule no_hint_for_a_different_or_absent_thing

# MD4 -- a serial on either side offers no Add.
mutate "MD4 serials ignored by add_offer" \
'    ) && !has_serial(&probe.properties)
        && !has_serial(&c.properties)' \
'    ) && !has_serial(&BTreeMap::new())' \
  duplicates_pure a_serial_on_either_side_offers_no_add

exit $fail
