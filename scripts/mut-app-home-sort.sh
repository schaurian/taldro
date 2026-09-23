#!/usr/bin/env bash
# #167's mutations, batched: apply one, run ONLY the test it must break, record RED or GREEN, revert.
#
#   bash scripts/mut-app-home-sort.sh
#
# Runs on the build host. The two comparator mutations are unit tests and come first because they are seconds;
# the two menu ones need the device the emulator run left booted, so this script is the LAST thing in that call
# -- a `connectedDebugAndroidTest` uninstalls the app it tested, which takes the capture PNGs in
# `files/brand-screenshots` with it, so the pictures are pulled off the device before this starts.
#
# Every mutation is a `perl -0pi -e` substitution on one file, with `-0` so a pattern may span lines. A
# substitution that no longer matches (a formatter moved a line) makes this script FAIL rather than silently
# report a green it never tested: `assert_changed` diffs the file and stops.
#
# Note what the expected values in these tests are NOT: none of them is built by calling the function under
# test. #169's first batch shipped an assertion of that shape and the mutation that should have broken it
# changed both sides at once and passed.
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

VM=app/shared/src/commonMain/kotlin/com/taldro/app/vm/HomeViewModel.kt
SCREEN=app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/HomeScreen.kt

UNIT=":shared:testDebugUnitTest"
# The runner-argument property, not `--tests`: it is what the instrumentation runner itself reads, so the
# filter cannot be quietly ignored and report a green over tests that never ran.
INSTR=":androidApp:connectedDebugAndroidTest"
MENU="-Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.HomeSortMenuTest"

# --- MH1 (MUST-RUN): Number compares the DIGITS, not the text -------------------------------------------
# Assertion it must break: HomeSortTest::number_orders_by_the_digits_and_not_by_the_text,
#   assertEquals(listOf("four", "forty-two", "nine", "ten"), names(items, HomeSort.NUMBER))
# The counter pads to three, so a text comparison agrees with a numeric one for every number the counter ever
# hands out -- and swaps `9` and `10` the moment somebody types a custom number. This is the sort a person
# matching a shelf against a printed run of labels asked for, so the wrong order is the whole failure.
perl -0pi -e 's/\Q.thenComparator { a, b -> compareNumbers(a.number.orEmpty(), b.number.orEmpty()) }\E/.thenBy { it.number.orEmpty() }/' "$VM"
record MH1 "$VM" "$UNIT" --tests "com.taldro.app.vm.HomeSortTest"

# --- MH2 (MUST-RUN): Quantity counts DOWN ---------------------------------------------------------------
# Assertion it must break: HomeSortTest::quantity_counts_down_and_breaks_its_ties_by_name,
#   assertEquals(listOf("nails", "screws", "anvil", "brush"), ...)
# "How many of these have I got" is the question; ascending answers it upside down, and a list that opens on
# the thing there is one of is a list nobody asked for.
perl -0pi -e 's/\QcompareByDescending<ItemDto> { it.quantity }.thenBy { it.name.lowercase() }\E/compareBy<ItemDto> { it.quantity }.thenBy { it.name.lowercase() }/' "$VM"
record MH2 "$VM" "$UNIT" --tests "com.taldro.app.vm.HomeSortTest"

# --- MH3 (MUST-RUN): the menu offers all FIVE -----------------------------------------------------------
# Assertion it must break: HomeSortMenuTest::the_chip_opens_a_menu_of_exactly_five_with_the_current_one_checked
# Three is what the cycle could reach, and row H8a is precisely the two it could not.
perl -0pi -e 's/\Q            HomeSort.entries.forEach { sort ->\E\n/            HomeSort.entries.take(3).forEach { sort ->\n/' "$SCREEN"
record MH3 "$SCREEN" "$INSTR" "$MENU"

# --- MH4 (MUST-RUN): choosing one reaches the screen -----------------------------------------------------
# Assertion it must break: HomeSortMenuTest::choosing_a_sort_reaches_the_screen_and_closes_the_menu,
#   assertEquals(HomeSort.QUANTITY, picked)
# A menu that offers five and applies none is the old screen with an extra tap in it.
perl -0pi -e 's/\Q                menuOpen = false\E\n\Q                onSort(sort)\E\n/                menuOpen = false\n/' "$SCREEN"
record MH4 "$SCREEN" "$INSTR" "$MENU"

git status --porcelain -- "$VM" "$SCREEN"
if [ "$FAILED" -ne 0 ]; then
  echo "=== one or more mutations did not behave; see above"
  exit 1
fi
echo "=== every mutation RED, every file reverted"
