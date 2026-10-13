#!/usr/bin/env bash
# Batched must-run mutations for PR T -- the demo's template inventories and their copy (plan
# docs/superpowers/plans/2026-10-13-demo-instance.md, Task 4): MT1. MT2 and MT3 are listed in the
# PR as not run.
#
#   w0-build demo-template 'bash scripts/mut-demo-template.sh; echo "EXIT=$?"'
#
# Each mutation is applied by exact anchor (an anchor that no longer matches fails the batch),
# runs only its named test, records RED/GREEN with the assertion line, and is reverted. The queries
# change, so the macros check them against the live database (SQLX_OFFLINE=false).
set -uo pipefail
cd "$(dirname "$0")/.."

FILES=(api/src/demo/template.rs)
BAK=$(mktemp -d)
for f in "${FILES[@]}"; do cp "$f" "$BAK/$(echo "$f" | tr / _)"; done
restore() { for f in "${FILES[@]}"; do cp "$BAK/$(echo "$f" | tr / _)" "$f"; done; }
trap 'restore; rm -rf -- "${BAK:?}"' EXIT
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

mutate() { # mutate <label> <file> <old> <new> <test module> <test name>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run_api "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

# The unmutated tests first: a red baseline would make every RED below meaningless.
echo -n "baseline: "
if (cd api && cargo nextest run --test it -E 'test(/^demo_template::/)' >/dev/null 2>&1); then
  echo "GREEN (good)"
else
  echo "RED (BAD)"; fail=1
fi

# MT1 -- a copy is complete: without the tags CTE it has no tags and no numbers.
mutate "MT1 the copy without its tags CTE" api/src/demo/template.rs \
'        tags as (
          insert into item_tags (inventory_id, tag, item_id, kind)
          select $2, t.tag, m.new_id, t.kind
            from item_tags t join map m on m.old_id = t.item_id
           where t.inventory_id = $1
        ),
' \
'' \
  demo_template a_copy_equals_the_template

exit "$fail"
