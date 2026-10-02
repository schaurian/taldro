#!/usr/bin/env bash
# Batched must-run mutations for PR P4 -- duplicate detection on Android (issue #378, plan
# docs/superpowers/plans/2026-10-01-duplicate-detection.md, task 16).
#
#   w0-build feat/app-duplicates 'bash scripts/mut-app-dup.sh; echo "EXIT=$?"'
#
# Each mutation applies its defect by exact anchor, runs ONLY the test meant to catch it, prints RED (good)
# with the assertion that broke or GREEN (BAD), and restores the file. An anchor that does not match exactly
# once, or a compile error, fails the batch.
set -uo pipefail
cd "$(dirname "$0")/.."

VM=app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt
TEST="*DraftDuplicateTest.add_sends_a_delta_and_creates_nothing"
BAK=$(mktemp -d)
restore() { cp "$BAK/DraftViewModel.kt" "$VM"; }
trap 'restore; rm -rf "$BAK"' EXIT
cp "$VM" "$BAK/DraftViewModel.kt"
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

run_kt() {
  local log="$BAK/log"
  if (cd app && ./gradlew --no-daemon -q :shared:testDebugUnitTest --tests "$1" >"$log" 2>&1); then
    echo "GREEN (BAD)"
    fail=1
  elif grep -q '^e: ' "$log"; then
    echo "COMPILE ERROR (batch failure)"
    grep -m3 '^e: ' "$log"
    fail=1
  else
    echo "RED (good)"
    grep -h -m1 -o '<failure message="[^"]*"' app/shared/build/test-results/testDebugUnitTest/TEST-*DraftDuplicateTest.xml |
      sed 's/^<failure message=/    assertion: /'
  fi
}

# MAA1 -- Add writes an absolute quantity instead of a relative delta.
echo -n "MAA1 add sends an absolute quantity: "
if swap "$VM" 'when (items.addToQuantity(match.id, n)) {' 'when (items.setQuantity(match.id, match.quantity + n)) {'; then
  run_kt "$TEST"
else
  echo "SUBSTITUTION DID NOT APPLY"
  fail=1
fi
restore

# MAA2 -- Add also creates the draft as a new item once the add has landed.
echo -n "MAA2 add also creates: "
if swap "$VM" 'channel.tryEmit(DraftEvent.Added(match.id, n))' 'channel.tryEmit(DraftEvent.Added(match.id, n))
                    save()'; then
  run_kt "$TEST"
else
  echo "SUBSTITUTION DID NOT APPLY"
  fail=1
fi
restore

git diff --quiet -- "$VM" || {
  echo "DIRTY: a mutation did not revert"
  fail=1
}
exit $fail
