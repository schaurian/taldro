#!/usr/bin/env bash
# #377 P5's mutations for the share target's refusal sentences (none is must-run; these prove the new tests),
# batched: apply one, run ONLY the test it must break, record RED or GREEN with the failing assertion, revert.
#
#   w0-build <ref> 'bash scripts/mut-app-receipt-p5.sh; echo "EXIT=$?"'
#
# Every mutation is a `perl -0pi -e` substitution on one file. A substitution that no longer matches (a formatter
# moved a line) FAILS the batch rather than report a green it never tested: `assert_changed` diffs the file.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

FAILED=0
RESULTS=app/shared/build/test-results/testDebugUnitTest

revert() { git checkout -- "$1"; }

assert_changed() {
  if git diff --quiet -- "$1"; then
    echo "MUTATION SETUP FAILED: the substitution did not match in $1"
    FAILED=1
    return 1
  fi
  return 0
}

# record <id> <file> <test class> <test method>
record() {
  local id="$1" file="$2" class="$3" method="$4"
  assert_changed "$file" || { revert "$file"; return; }
  echo "=== mutation $id: running $class.$method"
  rm -rf "$RESULTS"
  if (cd app && ./gradlew --no-daemon --console=plain -q :shared:testDebugUnitTest --tests "$class.$method"); then
    echo "=== mutation $id: GREEN (BAD) -- the test passed with the rule removed"
    FAILED=1
  else
    local xml="$RESULTS/TEST-$class.xml"
    if [ -f "$xml" ] && grep -q "<failure" "$xml"; then
      echo "=== mutation $id: RED (good): $(grep -o '<failure message="[^"]*"' "$xml" | head -1 | cut -c1-240)"
    else
      # No test result means the build itself failed: a red the assertion never earned.
      echo "=== mutation $id: BUILD FAILED, not a test failure -- counted as a failed batch"
      FAILED=1
    fi
  fi
  revert "$file"
}

HOME_SCREEN=app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt
VM=app/shared/src/commonMain/kotlin/com/taldro/app/vm/ReceiptViewModel.kt

# --- P5R1: Home says the generic sentence for every refusal (the P4 gap) ---------------------------------------
# Assertion it must break: ReceiptViewModelTest::a_refused_share_says_why,
#   assertEquals("This file is too large to read.", said(ShareRefusal.TOO_LARGE))
perl -0pi -e 's/\Qis SessionNotice.ReceiptRefused -> notice.why.text\E/is SessionNotice.ReceiptRefused -> ReceiptCopy.FAILED/' "$HOME_SCREEN"
perl -0pi -e 's/^(import com\.taldro\.app\.vm\.)/import com.taldro.app.vm.ReceiptCopy\n$1/m' "$HOME_SCREEN"
record P5R1 "$HOME_SCREEN" com.taldro.app.vm.ReceiptViewModelTest a_refused_share_says_why

# --- P5R2: the route drops the source's own reason ------------------------------------------------------------
# Assertion it must break: ReceiptViewModelTest::the_share_target_asks_which_inventory_with_two,
#   assertEquals(ShareDecision.Refuse(ShareRefusal.TOO_LARGE), routeShare(tooLarge, ...))
perl -0pi -e 's/\Qshared is SharedReceipt.Refused -> ShareDecision.Refuse(shared.why)\E/shared is SharedReceipt.Refused -> ShareDecision.Refuse(ShareRefusal.UNREADABLE)/' "$VM"
record P5R2 "$VM" com.taldro.app.vm.ReceiptViewModelTest the_share_target_asks_which_inventory_with_two

# --- P5R3: a server without receipts reads as "no inventory" ---------------------------------------------------
# Assertion it must break: the same test,
#   assertEquals(ShareDecision.Refuse(ShareRefusal.UNAVAILABLE), routeShare(text, false, ...))
perl -0pi -e 's/\Q!receipts -> ShareDecision.Refuse(ShareRefusal.UNAVAILABLE)\E/!receipts -> ShareDecision.Refuse(ShareRefusal.NO_INVENTORY)/' "$VM"
record P5R3 "$VM" com.taldro.app.vm.ReceiptViewModelTest the_share_target_asks_which_inventory_with_two

git diff --quiet -- "$HOME_SCREEN" "$VM" || { echo "DIRTY: a mutation did not revert"; FAILED=1; }
echo "batch: FAILED=$FAILED"
exit "$FAILED"
