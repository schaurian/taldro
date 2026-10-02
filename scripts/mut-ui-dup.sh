#!/usr/bin/env bash
# Batched must-run mutations for PR P3 -- duplicate detection on the web (issue #378, plan
# docs/superpowers/plans/2026-10-01-duplicate-detection.md, task 13).
#
#   w0-build feat/ui-duplicates 'cd ui/web && npm ci --silent >/dev/null && cd ../.. && bash scripts/mut-ui-dup.sh; echo "EXIT=$?"'
#
# Each mutation applies its defect (one or more exact substitutions), runs ONLY the test meant to
# catch it, prints RED (good) with the assertion that broke or GREEN (BAD), and restores the files.
# A substitution whose anchor does not match exactly once fails the batch, never a silent pass.
# RED without an assertion line (a compile or import error) is also a failure.
set -uo pipefail
cd "$(dirname "$0")/.."

HINTS=ui/web/src/routes/items/DuplicateHints.tsx
ITEM=ui/web/src/routes/items/useItem.ts
TEST=src/routes/items/NewPage.duplicates.test.tsx
NAME='add sends quantity_delta and creates nothing'
BAK=$(mktemp -d)
restore() { cp "$BAK/DuplicateHints.tsx" "$HINTS"; cp "$BAK/useItem.ts" "$ITEM"; }
trap 'restore; rm -rf "$BAK"' EXIT
cp "$HINTS" "$BAK/DuplicateHints.tsx"
cp "$ITEM" "$BAK/useItem.ts"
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
    grep -m1 -E "^ *❯ .*NewPage\.duplicates\.test\.tsx:[0-9]+" <<<"$out" | sed 's/^/    /'
  else
    echo "RED WITHOUT AN ASSERTION (BAD)"
    tail -20 <<<"$out" | sed 's/^/    /'
    fail=1
  fi
}

# MW1 -- Add sends an absolute quantity (`match.quantity + n`) instead of a relative delta.
echo -n "MW1 add sends an absolute quantity: "
if swap "$HINTS" '{ id: m.id, delta: n },' '{ id: m.id, delta: m.quantity + n },' &&
  swap "$ITEM" 'body: { quantity_delta: delta },' 'body: { quantity: delta },'; then
  run_web "$TEST" "$NAME"
else
  echo "SUBSTITUTION DID NOT APPLY"
  fail=1
fi
restore

# MW2 -- Add also creates the item after the add succeeds.
echo -n "MW2 add also creates: "
if swap "$HINTS" "import { useAddToQuantity } from './useItem'" \
  "import { useAddToQuantity, useCreateItem } from './useItem'" &&
  swap "$HINTS" '  const add = useAddToQuantity(inv)' \
    '  const add = useAddToQuantity(inv)
  const create = useCreateItem(inv)' &&
  swap "$HINTS" 'onSuccess: () =>
                          void navigate({' 'onSuccess: () =>
                          create.mutate({ name: m.name }) ?? void navigate({'; then
  run_web "$TEST" "$NAME"
else
  echo "SUBSTITUTION DID NOT APPLY"
  fail=1
fi
restore

git diff --quiet -- "$HINTS" "$ITEM" || {
  echo "DIRTY: a mutation did not revert"
  fail=1
}
exit $fail
