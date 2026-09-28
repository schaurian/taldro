#!/usr/bin/env bash
# PR F4's mutations, batched: apply one, run ONLY the test it must break, record RED or GREEN, revert.
#
#   bash scripts/mut-app-find.sh
#
# Runs on the build host, on the device the emulator run left booted. It is deliberately the LAST thing in
# that call: `connectedDebugAndroidTest` uninstalls the app it tested, which takes the capture PNGs in
# `files/brand-screenshots` with it, so the pictures are pulled off the device before this script starts.
#
# And the captures are written by a LATER `connectedDebugAndroidTest` than the flows, never an earlier one:
# every Maestro flow launches with `clearState: true`, which is `pm clear` on the app and wipes its files
# directory.
#
# Every mutation is a `perl -0pi -e` substitution on one file, with `-0` so a pattern may span lines. A
# substitution that no longer matches (a formatter moved a line) makes this script FAIL rather than silently
# report a green it never tested: `assert_changed` diffs the file and stops.
#
# The unit mutations run first, because they are seconds; the instrumented ones need the device.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

FAILED=0

revert() { git checkout -- "$@"; }

assert_changed() {
  for f in "$@"; do
    if git diff --quiet -- "$f"; then
      echo "MUTATION SETUP FAILED: the substitution did not match in $f"
      FAILED=1
      return 1
    fi
  done
  return 0
}

# record <id> <files…> -- <gradle args…>
# Every mutation is expected RED: the named test must FAIL while it is applied.
record() {
  local id="$1"; shift
  local files=()
  while [ "$1" != "--" ]; do files+=("$1"); shift; done
  shift
  assert_changed "${files[@]}" || { revert "${files[@]}"; return; }
  echo "=== mutation $id: running $*"
  if (cd app && ./gradlew --no-daemon --console=plain "$@"); then
    echo "=== mutation $id: GREEN (BAD) -- the test passed with the rule removed"
    FAILED=1
  else
    echo "=== mutation $id: RED (good)"
  fi
  revert "${files[@]}"
}

COPY=app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt
STATE=app/shared/src/commonMain/kotlin/com/taldro/app/ai/FindState.kt
FINDVM=app/shared/src/commonMain/kotlin/com/taldro/app/vm/FindViewModel.kt
DRAFTVM=app/shared/src/commonMain/kotlin/com/taldro/app/vm/DraftViewModel.kt
PANEL=app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/FindPanel.kt
LOOKUP=app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/LookupPanel.kt

UNIT=":shared:testDebugUnitTest"
# The runner-argument property, not `--tests`: it is what the instrumentation runner itself reads, so the
# filter cannot be quietly ignored and report a green over tests that never ran.
INSTR=":androidApp:connectedDebugAndroidTest"

# --- MF11 (MUST-RUN, money): Create it from this photo spends NOTHING -----------------------------------
# Assertion it must break: FindViewModelTest::creating_from_the_photo_makes_no_second_ai_call,
#   assertEquals(0, g.server.count("POST", draftPath(g)))
# It is a real second provider call and it compiles: `AiRepository.draft` is already injected into this view
# model for nothing else, so the mutant is exactly the defect -- the hand-off still happens AND the photograph
# is drafted a second time, at a second person's expense.
# Nothing else keeps that assertion true: the hand-off would still fire, so `handed` is still 1 and every
# other case in the file still passes; the fake answers `ai/draft` successfully, so no error path fails; and
# no other test in the module counts requests to `ai/draft` while a `FindViewModel` is alive.
# NOTE: `\n` inside `\Q…\E` is quoted as a LITERAL backslash-n -- the trap `scripts/mut-app-new-item.sh`
# records for `\$field` -- so every newline in a pattern below steps OUT of the quote with `\E\n\Q`.
perl -0pi -e 's/\Q        handoff.hand(inv, draft, photo)\E\n\Q        onCreate?.invoke()\E/        handoff.hand(inv, draft, photo)\n        viewModelScope.launch { ai.draft(photo) }\n        onCreate?.invoke()/' "$FINDVM"
record MF11 "$FINDVM" -- "$UNIT" --tests "com.taldro.app.vm.FindViewModelTest"

# --- ORDER: the API's ranking stands, and is never recomputed here ---------------------------------------
# Assertion it must break: FindStateTest::the_unsure_list_keeps_the_order_the_api_ranked_them_in
# Nothing else keeps it: `score` is drawn nowhere, so a re-sorted list looks identical on screen and every
# instrumented test still passes -- this pure function is the only place the order can be asserted at all.
perl -0pi -e 's/\Q        candidates = answer.candidates,\E/        candidates = answer.candidates.sortedByDescending { it.score },/' "$STATE"
record ORDER "$STATE" -- "$UNIT" --tests "com.taldro.app.ai.FindStateTest"

# --- MARKS: the handed draft arrives MARKED, so the chips and their undo are drawn -----------------------
# Assertion it must break: FindViewModelTest::the_draft_screen_opens_prefilled_and_drafts_nothing_on_arrival,
#   assertTrue(state.nameDrafted, …)
# The mutant fills the field without going through `apply`, which is the one function that sets the marks --
# the form then holds the model's words with nothing saying so, and dismissing them is impossible.
perl -0pi -e 's/\Q                apply(handed.draft)\E/                mutable.update { st -> st.copy(name = handed.draft.name) }/' "$DRAFTVM"
record MARKS "$DRAFTVM" -- "$UNIT" --tests "com.taldro.app.vm.FindViewModelTest"

# --- MAP: every control that spends an AI action says AI, and the list is complete -----------------------
# Assertion it must break: AiCopyMappingTest::the_spending_controls_read_the_same_on_both_clients
# The web proves the map COMPLETE by reading its own client's `ai/…` POSTs; this source set compiles for iOS
# and cannot read files, so completeness arrives here the only way it can -- by being equal, entry for entry,
# to the table that was proved complete there.
perl -0pi -e 's/\Q            "find.option" to FIND_OPTION,\E\n//' "$COPY"
record MAP "$COPY" -- "$UNIT" --tests "com.taldro.app.ai.AiCopyMappingTest"

# --- WRITE (MUST-RUN, a gate): the create follows the active inventory ----------------------------------
# Assertion it must break:
#   FindViewModelTest::the_create_follows_the_inventory_even_when_the_surface_was_built_before_one_was_chosen
# This view model belongs to the app's START destination, which composes before an inventory has been chosen,
# so a one-shot read sees null, answers false, and an OWNER never gets **Create it from this photo** at all --
# the defect the real run against staging found. Nothing else keeps it true: `canWrite` reaches the surface
# through this one field, and every other case in the file builds the view model after a selection.
# The mutant COLLECTS, and collects exactly once, from the value the constructor happened to see -- which is
# what a one-shot read is, spelled so that nothing else about the function changes.
perl -0pi -e 's/\Qactive.current.collect { inventory ->\E/kotlinx.coroutines.flow.flowOf(active.current.value).collect { inventory ->/' "$FINDVM"
record WRITE "$FINDVM" -- "$UNIT" --tests "com.taldro.app.vm.FindViewModelTest"

# --- MF12 (MUST-RUN): a server with no provider offers NO find ------------------------------------------
# Assertion it must break: LookupPanelTest::offers_no_ai_photo_on_a_server_without_it
# Nothing else keeps the option off the screen: `ai.find` reaches this panel through one parameter, and every
# other test composes it with the default `false`, so a deleted guard is invisible everywhere but there.
perl -0pi -e 's/\Q                    if (aiFind) {\E/                    if (true) {/' "$LOOKUP"
record MF12 "$LOOKUP" -- "$INSTR" "-Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.LookupPanelTest"

# --- SURE: a confident answer names ONE and keeps the rest behind Not it? --------------------------------
# Assertion it must break: FindPanelTest::a_sure_answer_names_one_and_keeps_the_rest_behind_not_it,
#   onNodeWithTag(Tags.findRow(1)).assertDoesNotExist()
# "Behind" means NOT COMPOSED, not merely zero-high: a panel that is present is still read out, still
# reachable and still found by a test that looks for a name.
perl -0pi -e 's/\Qif (showOthers) CandidateList(answer.others, from = 1, onOpen = onOpen)\E/CandidateList(answer.others, from = 1, onOpen = onOpen)/' "$PANEL"
record SURE "$PANEL" -- "$INSTR" "-Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.FindPanelTest"

# --- PLAN: a plan refusal is the plan's OWN banner where the action is -----------------------------------
# Assertion it must break: FindPanelTest::a_plan_refusal_is_the_plan_s_own_banner_and_everything_else_is_one_line,
#   onNodeWithTag(Tags.FIND_REFUSAL_CODE).assertTextEquals("forbidden")
# The mutant still SAYS the plan's sentence, which is the point: only `ErrorBanner` composes the wire code,
# **See your plan** and the request id, and only it leaves Retry out -- so a refusal worded as an ordinary
# line reads as a fault the reader should try again, which is the opposite of what it is.
perl -0pi -e 's/\QErrorBanner(error = it, tag = Tags.FIND_REFUSAL, codeTag = Tags.FIND_REFUSAL_CODE)\E/Text(it.message, Modifier.testTag(Tags.FIND_REFUSAL))/' "$PANEL"
record PLAN "$PANEL" -- "$INSTR" "-Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.FindPanelTest"

# --- PRIVACY (MUST-RUN): the photograph reaches no saved state ------------------------------------------
# Assertion it must break: FindPhotoNotKeptTest::the_photograph_is_in_no_saved_state
# `rememberSaveable` is the one way a surface writes the saved instance state, which Android may put on disk
# when the process is killed in the background -- the platform's own version of the web's `sessionStorage`
# (MF13). Nothing else in the suite looks there after a find.
perl -0pi -e 's/\Qimport androidx.compose.runtime.remember\E\n/import androidx.compose.runtime.remember\nimport androidx.compose.runtime.saveable.rememberSaveable\n/' "$PANEL"
perl -0pi -e 's/\Q    var showOthers by remember { mutableStateOf(false) }\E/    var showOthers by remember { mutableStateOf(false) }\n    @Suppress("UNUSED_VARIABLE") val kept = rememberSaveable { state.photo?.decodeToString().orEmpty() }/' "$PANEL"
record PRIVACY "$PANEL" -- "$INSTR" "-Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.FindPhotoNotKeptTest"

git status --porcelain -- "$COPY" "$STATE" "$FINDVM" "$DRAFTVM" "$PANEL" "$LOOKUP"
if [ "$FAILED" -ne 0 ]; then
  echo "=== one or more mutations did not behave; see above"
  exit 1
fi
echo "=== every mutation RED, every file reverted"
