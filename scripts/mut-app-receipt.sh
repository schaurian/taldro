#!/usr/bin/env bash
# #377 P4's must-run mutations (MAA1-MAA3), batched: apply one, run ONLY the test it must break, record RED or
# GREEN with the failing assertion, revert.
#
#   w0-build feat/app-receipts 'bash scripts/mut-app-receipt.sh; echo "EXIT=$?"'
#
# Every mutation is a `perl -0pi -e` substitution on one file. A substitution that no longer matches (a formatter
# moved a line) FAILS the batch rather than report a green it never tested: `assert_changed` diffs the file.
# MAA4 (change `ReceiptCopy.KEEP` alone -> ReceiptCopyMappingTest) is listed in the PR as not run.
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

STATE=app/shared/src/commonMain/kotlin/com/taldro/app/vm/Receipt.kt
SESSION=app/shared/src/commonMain/kotlin/com/taldro/app/auth/Session.kt

# --- MAA1 (MUST-RUN): Keep off uploads nothing ---------------------------------------------------------------
# planSave always uploads. Assertion it must break: ReceiptStateTest::keep_off_uploads_nothing,
#   assertEquals(listOf(ReceiptStep.Create(0), ReceiptStep.Attach(1, "dup-1")), steps)
perl -0pi -e 's/\Qif (r.keep && r.receiptId == null && rows.isNotEmpty()) steps += ReceiptStep.Upload\E/steps += ReceiptStep.Upload/' "$STATE"
record MAA1 "$STATE" com.taldro.app.vm.ReceiptStateTest keep_off_uploads_nothing

# --- MAA2 (MUST-RUN): a retry never writes a row twice -------------------------------------------------------
# planSave ignores `saved`. Assertion it must break: ReceiptStateTest::retry_skips_written_rows,
#   assertEquals(listOf(ReceiptStep.Create(2)), planSave(r))
perl -0pi -e 's/\Q    val rows = pending(r)\E\n/    val rows = r.rows.indices.filter { r.rows[it].ticked }\n/' "$STATE"
record MAA2 "$STATE" com.taldro.app.vm.ReceiptStateTest retry_skips_written_rows

# --- MAA3 (MUST-RUN): sign-out clears the cached review and its document ---------------------------------------
# Drop `receiptCache.clear()` from the sign-out wipe. Assertion it must break:
#   ReceiptCacheTest::sign_out_clears_the_receipt, assertTrue(sh.receiptFiles.files.isEmpty(), ...)
perl -0pi -e 's/\n\Q        parts.receiptCache?.clear()\E//' "$SESSION"
record MAA3 "$SESSION" com.taldro.app.platform.ReceiptCacheTest sign_out_clears_the_receipt

if [ "$FAILED" -ne 0 ]; then
  echo "MUTATION BATCH: FAILED"
  exit 1
fi
echo "MUTATION BATCH: all RED"
