#!/usr/bin/env bash
# Batched must-run mutations for PR P4 -- label printers on the web (issue #420, plan
# docs/superpowers/plans/2026-09-28-label-printers.md, task 27).
#
#   w0-build feat/ui-printers 'cd ui/web && npm ci --silent >/dev/null && cd ../.. && bash scripts/mut-ui-printers.sh; echo "EXIT=$?"'
#
# Each mutation applies one defect, runs ONLY the test meant to catch it, prints RED (good) with
# the assertion that broke or GREEN (BAD), and restores the file from a copy. A substitution whose
# anchor does not match exactly once is a failure of the batch, never a silent pass. RED without
# an assertion line (a compile or import error) is also a failure: red for the wrong reason.
set -uo pipefail
cd "$(dirname "$0")/.."

FILES=(
  ui/web/src/routes/printers/PrintSwitch.tsx
  ui/web/src/routes/items/NewPage.tsx
  ui/web/src/routes/printers/PrintersPage.tsx
)
BAK=$(mktemp -d)
restore() { for f in "${FILES[@]}"; do cp "$BAK/$(basename "$f")" "$f"; done; }
trap 'restore; rm -rf "$BAK"' EXIT
for f in "${FILES[@]}"; do cp "$f" "$BAK/$(basename "$f")"; done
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
  elif grep -qE "AssertionError|TestingLibraryElementError" <<<"$out"; then
    echo "RED (good)"
    grep -m1 -E "AssertionError|TestingLibraryElementError" <<<"$out" | sed 's/^/    /'
    grep -m1 -E "^ *❯ .*\.test\.tsx?:[0-9]+" <<<"$out" | sed 's/^/    /'
  else
    echo "RED WITHOUT AN ASSERTION (BAD)"
    tail -20 <<<"$out" | sed 's/^/    /'
    fail=1
  fi
}

mutate() { # mutate <label> <file> <old> <new> <test file> <test name>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then run_web "$5" "$6"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

# MW1 -- no printer, no switch.
mutate "MW1 the switch without a printer" ui/web/src/routes/printers/PrintSwitch.tsx \
  'if (!(printers.length > 0)) return null' 'if (!(true)) return null' \
  src/routes/items/NewPage.print.test.tsx 'shows no switch when the inventory has no printer'

# MW2 -- the switch off sends no print.
mutate "MW2 a print with the switch off" ui/web/src/routes/items/NewPage.tsx \
  'if (printOn && defaultPrinter !== null) {' 'if (true && defaultPrinter !== null) {' \
  src/routes/items/NewPage.print.test.tsx 'prints nothing when the switch is off'

# MW3 -- only owners see the pairing controls.
mutate "MW3 an editor manages printers" ui/web/src/routes/printers/PrintersPage.tsx \
  'const owner = caps.admin' 'const owner = caps.write' \
  src/routes/printers/PrintersPage.test.tsx 'an editor sees the printers but cannot add one'

git diff --quiet -- "${FILES[@]}" || {
  echo "DIRTY: a mutation did not revert"
  fail=1
}
exit $fail
