#!/usr/bin/env bash
# Batched must-run mutations for PR P4 -- placement on Android (issue #374, plan
# docs/superpowers/plans/2026-09-25-where-does-this-belong.md, task 17).
#
#   w0-build feat/app-placement 'bash scripts/mut-app-place.sh; echo "EXIT=$?"'
#
# Each mutation is applied, its ONE named test runs, the result is printed with the assertion that broke,
# and the file is restored. A red caused by a compile error is a failure of the batch, not a kill.
set -uo pipefail
cd "$(dirname "$0")/.."

VM=app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt
PL=app/shared/src/commonMain/kotlin/com/taldro/app/vm/Placement.kt
BAK=$(mktemp -d)
trap 'cp "$BAK/vm" "$VM"; cp "$BAK/pl" "$PL"; rm -rf "$BAK"' EXIT
cp "$VM" "$BAK/vm"
cp "$PL" "$BAK/pl"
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
    # The assertion that broke, from the JUnit report (`-q` keeps it out of the console).
    grep -h -m1 -o '<failure message="[^"]*"' app/shared/build/test-results/testDebugUnitTest/TEST-*DraftPlacementTest.xml |
      sed 's/^<failure message=/    assertion: /'
  fi
}

# MA1 -- the place the screen opened with is never replaced.
echo -n "MA1 a given place starts open: "
if swap "$VM" 'placePinned = parentId != null, placeFixed' 'placePinned = false, placeFixed'; then
  run_kt "*DraftPlacementTest.the_place_the_screen_opened_with_is_never_replaced"
else
  echo "SUBSTITUTION DID NOT APPLY"
  fail=1
fi
cp "$BAK/vm" "$VM"

# MA2 -- a place picked in the form is never replaced.
echo -n "MA2 a pick does not pin: "
if swap "$PL" '        placePinned = true,' '        placePinned = placePinned,'; then
  run_kt "*DraftPlacementTest.a_place_picked_in_the_form_is_never_replaced"
else
  echo "SUBSTITUTION DID NOT APPLY"
  fail=1
fi
cp "$BAK/pl" "$PL"

exit $fail
