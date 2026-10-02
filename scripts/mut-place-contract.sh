#!/usr/bin/env bash
# Batched must-run mutations for PR P1 -- the placement contract (issue #374, plan
# docs/superpowers/plans/2026-09-25-where-does-this-belong.md, task 3).
#
#   w0-build feat/placement-contract 'export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro_place; bash scripts/mut-place-contract.sh; echo "EXIT=$?"'
#
# Edits in place and restores from a copy, so a failed run leaves the tree as it found it.
set -uo pipefail
cd "$(dirname "$0")/.."

PLACE=api/src/items/placement.rs
GUARD=api/src/plan/guard.rs
BAK=$(mktemp -d)
trap 'cp "$BAK/placement.rs" "$PLACE"; cp "$BAK/guard.rs" "$GUARD"; rm -rf "$BAK"' EXIT
cp "$PLACE" "$BAK/placement.rs"
cp "$GUARD" "$BAK/guard.rs"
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
  if (cd api && cargo nextest run --test it -E "test(/^$1::/) & test($2)" >"$BAK/out.log" 2>&1); then
    echo "GREEN (BAD)"; fail=1
  elif grep -q 'panicked at' "$BAK/out.log"; then
    echo "RED (good)"
    # The assertion that broke, so the report names it rather than only a colour.
    grep -E -m3 'panicked at|left:|right:' "$BAK/out.log"
  else
    # A mutant that does not compile proves nothing about the test.
    echo "RED WITHOUT AN ASSERTION (BAD)"; tail -20 "$BAK/out.log"; fail=1
  fi
}

# MP1 (MUST-RUN) -- only an editor may ask. Breaks placement_contract::a_viewer_is_refused
# (501 where 403 was expected); the extractor is the only role check on this route.
echo -n "MP1 a viewer reaches the handler: "
if swap "$PLACE" '_m: Member<Editor>,' '_m: Member<crate::inventories::extract::Viewer>,'; then
  run_api placement_contract a_viewer_is_refused
else
  echo "SUBSTITUTION DID NOT APPLY"; fail=1
fi
cp "$BAK/placement.rs" "$PLACE"

# MP1b (added by the lane) -- a full inventory is still answered. Breaks
# placement_contract::a_full_inventory_is_still_answered (403 plan_items_exceeded where 501 was
# expected); the guard's table is the only thing that classes this route.
echo -n "MP1b the placement route is classed a create: "
if swap "$GUARD" '("POST", "/api/v1/inventories/{inv}/placement", Class::Exit),' '("POST", "/api/v1/inventories/{inv}/placement", Class::Create),'; then
  run_api placement_contract a_full_inventory_is_still_answered
else
  echo "SUBSTITUTION DID NOT APPLY"; fail=1
fi
cp "$BAK/guard.rs" "$GUARD"

exit $fail
