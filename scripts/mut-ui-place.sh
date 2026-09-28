#!/usr/bin/env bash
# Batched must-run mutations for PR P3 -- placement on the web (issue #374, plan
# docs/superpowers/plans/2026-09-25-where-does-this-belong.md, task 13).
#
#   w0-build feat/ui-placement 'cd ui/web && npm ci --silent >/dev/null && cd ../.. && bash scripts/mut-ui-place.sh; echo "EXIT=$?"'
#
# Each mutation applies one defect, runs ONLY the test meant to catch it, prints RED (good) with
# the assertion that broke or GREEN (BAD), and restores the file from a copy. A substitution whose
# anchor does not match exactly once is a failure of the batch, never a silent pass. RED without
# an assertion line (a compile or import error) is also a failure: red for the wrong reason.
set -uo pipefail
cd "$(dirname "$0")/.."

PLACE=ui/web/src/routes/items/place.ts
BAK=$(mktemp -d)
trap 'cp "$BAK/place.ts" "$PLACE"; rm -rf "$BAK"' EXIT
cp "$PLACE" "$BAK/place.ts"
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

run_web() { # run_web <test file> <test name>
  local out
  out=$(cd ui/web && npx vitest run "$1" -t "$2" 2>&1)
  if [ $? -eq 0 ]; then
    echo "GREEN (BAD)"
    fail=1
  elif grep -q "AssertionError" <<<"$out"; then
    echo "RED (good)"
    grep -m1 -E "AssertionError" <<<"$out" | sed 's/^/    /'
    grep -m1 -E "^ *❯ .*place\.test\.ts:[0-9]+" <<<"$out" | sed 's/^/    /'
  else
    echo "RED WITHOUT AN ASSERTION (BAD)"
    tail -20 <<<"$out" | sed 's/^/    /'
    fail=1
  fi
}

mutate() { # mutate <label> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$PLACE" "$2" "$3"; then run_web "$4" "$5"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  cp "$BAK/place.ts" "$PLACE"
}

# MW1 -- a place the form opened with is never replaced.
mutate "MW1 a given place is open" '    pinned: !open,' '    pinned: false,' \
  src/routes/items/place.test.ts 'a place the form opened with is never replaced'

# MW2 -- a place picked in the form is never replaced.
mutate "MW2 a pick does not pin" '    pinned: true,' '    pinned: p.pinned,' \
  src/routes/items/place.test.ts 'a place picked in the form is never replaced'

git diff --quiet -- "$PLACE" || {
  echo "DIRTY: a mutation did not revert"
  fail=1
}
exit $fail
