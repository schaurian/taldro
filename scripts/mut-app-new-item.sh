#!/usr/bin/env bash
# PR N3's mutations, batched: apply one, run ONLY the test it must break, record RED or GREEN, revert.
#
#   bash scripts/mut-app-new-item.sh
#
# Runs on the build host, on the device the emulator run left booted. It is deliberately the LAST thing in
# that call: `connectedDebugAndroidTest` uninstalls the app it tested, which takes the capture PNGs in
# `files/brand-screenshots` with it, so the pictures are pulled off the device before this script starts.
#
# And the captures are written by a LATER `connectedDebugAndroidTest` than the flows, never an earlier one:
# every Maestro flow launches with `clearState: true`, which is `pm clear` on the app and wipes its files
# directory. `NewItemShotsTest` running inside `run.sh`'s step 2 leaves four PNGs that step 4 deletes.
#
# Every mutation is a `perl -0pi -e` substitution on one file, with `-0` so a pattern may span lines. A
# substitution that no longer matches (a formatter moved a line) makes this script FAIL rather than silently
# report a green it never tested: `assert_changed` diffs the file and stops.
#
# The unit mutations run first, because they are seconds; the two instrumented ones need the device.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

FAILED=0

revert() { git checkout -- "$1"; }

assert_changed() {
  if git diff --quiet -- "$1"; then
    echo "MUTATION SETUP FAILED: the substitution did not match in $1"
    FAILED=1
    return 1
  fi
  return 0
}

# record <id> <expectation> <file> <gradle args...>
# <expectation> is RED: the named test must FAIL while the mutation is applied.
record() {
  local id="$1" file="$2"; shift 2
  assert_changed "$file" || { revert "$file"; return; }
  echo "=== mutation $id: running $*"
  if (cd app && ./gradlew --no-daemon --console=plain "$@"); then
    echo "=== mutation $id: GREEN (BAD) -- the test passed with the rule removed"
    FAILED=1
  else
    echo "=== mutation $id: RED (good)"
  fi
  revert "$file"
}

VM=app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt
SCREEN=app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/DraftScreen.kt
COPY=app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt

UNIT=":shared:testDebugUnitTest"
# The runner-argument property, not `--tests`: it is what the instrumentation runner itself reads, so the
# filter cannot be quietly ignored and report a green over tests that never ran.
INSTR=":androidApp:connectedDebugAndroidTest"

# --- MD3a (MUST-RUN, data): the dismiss clears the VALUE ------------------------------------------------
# Assertion it must break: DraftViewModelTest::dismissing_a_drafted_chip_clears_the_field_it_filled,
#   assertEquals("", after.name)
# Nothing else keeps it true: `setName` drops the mark as a side effect of a changed value, so every other
# test on this screen still passes with the model's words left in the box.
perl -0pi -e 's/\Qfun clearDraftedName() = mutable.update { it.copy(name = "", nameDrafted = false) }\E/fun clearDraftedName() = mutable.update { it.copy(nameDrafted = false) }/' "$VM"
record MD3a "$VM" "$UNIT" --tests "com.taldro.app.vm.DraftViewModelTest"

# --- MD3b (MUST-RUN, data): the dismiss clears the MARK -------------------------------------------------
# Assertion it must break: the same test, assertFalse(after.nameDrafted)
perl -0pi -e 's/\Qfun clearDraftedName() = mutable.update { it.copy(name = "", nameDrafted = false) }\E/fun clearDraftedName() = mutable.update { it.copy(name = "") }/' "$VM"
record MD3b "$VM" "$UNIT" --tests "com.taldro.app.vm.DraftViewModelTest"

# --- MN-refusal (MUST-RUN, money): a plan's refusal still reaches the draft screen's line ----------------
# Assertion it must break: AiCounterTest, the `noticeFor` rows (AI_SEATS_TAKEN, itemsFullRefused).
perl -0pi -e 's/(fun noticeFor\(error: TaldroError\): String =.*?)PlanCopy\.planRefusalLine\(error, PlanContext\.AI\)\s*\?\:\s*when \{/${1}when {/s' "$COPY"
record REFUSAL "$COPY" "$UNIT" --tests "com.taldro.app.ai.AiCounterTest"

# --- MD-copy: the dismiss names its field ---------------------------------------------------------------
# Assertion it must break: AiCopyMappingTest::every_word_of_the_new_item_form_is_the_web_s_word
# No `\Q...\E` here: the string it matches contains `$field`, and inside `\Q` a backslash-escaped `$` is
# quoted as a LITERAL backslash, so `\Q...\$field...\E` looked for `\$field` and matched nothing. `[^"]*`
# spans the interpolation without naming the dollar at all.
perl -0pi -e 's/fun draftedClear\(field: String\): String = "[^"]*"/fun draftedClear(field: String): String = "Clear"/' "$COPY"
record CLEARNAME "$COPY" "$UNIT" --tests "com.taldro.app.ai.AiCopyMappingTest"

# --- MD2 (MUST-RUN, money): the counter gates the action ------------------------------------------------
# Assertion it must break: DraftActionTest::a_spent_allowance_offers_no_action, assertIsNotEnabled
perl -0pi -e 's/\Qenabled = !counter.exhausted && !drafting,\E/enabled = !drafting,/' "$SCREEN"
record MD2 "$SCREEN" "$INSTR" "-Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.DraftActionTest"

# --- MD-action: the action reaches the draft call -------------------------------------------------------
# Assertion it must break: DraftActionTest::the_action_reaches_the_draft_call, assertEquals(1, taps)
perl -0pi -e 's/\Q            onClick = onDraftNow,\E\n(\s*)\/\/ A refusal/            onClick = {},\n${1}\/\/ A refusal/' "$SCREEN"
record ACTIONCALL "$SCREEN" "$INSTR" "-Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.DraftActionTest"

# --- MD-chip (MUST-RUN, data): a drafted field shows the chip AND its dismiss ----------------------------
# Assertion it must break: DraftChipTest::dismissing_a_drafted_chip_clears_the_field_it_filled -- with the
# chip gone the dismiss has no node and the click fails.
perl -0pi -e 's/\Q            onClearDrafted = actions.clearDraftedName,\E\n/            onClearDrafted = null,\n/' "$SCREEN"
record MDCHIP "$SCREEN" "$INSTR" "-Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.DraftChipTest"

git status --porcelain -- "$VM" "$SCREEN" "$COPY"
if [ "$FAILED" -ne 0 ]; then
  echo "=== one or more mutations did not behave; see above"
  exit 1
fi
echo "=== every mutation RED, every file reverted"
