#!/usr/bin/env bash
# #169's mutations, batched: apply one, run ONLY the test it must break, record RED or GREEN, revert.
#
#   bash scripts/mut-app-trash-answer.sh
#
# Runs on the build host. The three unit mutations come first, because they are seconds; the instrumented one
# needs the device the emulator run left booted, and this script is the LAST thing in that call -- a
# `connectedDebugAndroidTest` uninstalls the app it tested, which takes the capture PNGs in
# `files/brand-screenshots` with it, so the pictures are pulled off the device before this starts.
#
# Every mutation is a `perl -0pi -e` substitution on one file, with `-0` so a pattern may span lines. A
# substitution that no longer matches (a formatter moved a line) makes this script FAIL rather than silently
# report a green it never tested: `assert_changed` diffs the file and stops.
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

# record <id> <file> <gradle args...>: the named test must FAIL while the mutation is applied.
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

COPY=app/shared/src/commonMain/kotlin/com/taldro/app/ui/text/TrashCopy.kt
VM=app/shared/src/commonMain/kotlin/com/taldro/app/vm/TrashViewModel.kt
SCREEN=app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/TrashScreen.kt

UNIT=":shared:testDebugUnitTest"
# The runner-argument property, not `--tests`: it is what the instrumentation runner itself reads, so the
# filter cannot be quietly ignored and report a green over tests that never ran.
INSTR=":androidApp:connectedDebugAndroidTest"

# --- MT1 (MUST-RUN, data): the destination is a fact about the move, not a fixed sentence ----------------
# Assertion it must break: TrashViewModelTest::a_restore_says_where_the_api_actually_put_it_and_not_where_the_row_was
#   assertEquals(TrashCopy.restored("e2e in B", null), answering.answers[...])
# The whole sentence exists because a restore may re-parent: collapsing the two arms says "into its nearest
# surviving container" about an item that landed at the TOP LEVEL, which is the wrong place to go looking.
perl -0pi -e 's/\Q        if (parentId == null) {\E/        if (parentId != null) {/' "$COPY"
record MT1 "$COPY" "$UNIT" --tests "com.taldro.app.vm.TrashViewModelTest"

# --- MT2 (MUST-RUN, data): the destination comes from the API's answer, not the row's old path -----------
# Assertion it must break: the same test. The row still names the box it was filed in; the response says the
# top level, because that box is in the trash too. Only the response knows where the item actually went.
perl -0pi -e 's/\QTrashCopy.restored(result.value.name, result.value.parentId)\E/TrashCopy.restored(result.value.name, mutable.value.entries.first { it.item.id == id }.item.parentId)/' "$VM"
record MT2 "$VM" "$UNIT" --tests "com.taldro.app.vm.TrashViewModelTest"

# --- MT3 (MUST-RUN, data): a purge answers too -----------------------------------------------------------
# Assertion it must break: TrashViewModelTest::a_purge_answers_in_the_row_it_removed.
# `purge_item` is the one irreversible operation in the app, and it was the most silent of the three.
perl -0pi -e 's/\Qis ApiResult.Ok -> Landed(result, id to TrashCopy.purged(nameOf(id)))\E/is ApiResult.Ok -> Landed(result)/' "$VM"
record MT3 "$VM" "$UNIT" --tests "com.taldro.app.vm.TrashViewModelTest"

# --- MT4 (MUST-RUN): the row DRAWS the answer ------------------------------------------------------------
# Assertion it must break: TrashScreenTest::the_row_that_changed_says_so_in_place_and_offers_nothing_to_press.
# The view model can answer perfectly and the screen can throw it away; three unit mutations above say nothing
# about whether the sentence is ever on a screen.
perl -0pi -e 's/\Q    val answer = state.answers[entry.item.id]\E\n/    val answer: String? = null\n/' "$SCREEN"
record MT4 "$SCREEN" "$INSTR" "-Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.TrashScreenTest"

git status --porcelain -- "$COPY" "$VM" "$SCREEN"
if [ "$FAILED" -ne 0 ]; then
  echo "=== one or more mutations did not behave; see above"
  exit 1
fi
echo "=== every mutation RED, every file reverted"
