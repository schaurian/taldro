#!/usr/bin/env bash
# #168's mutations, batched: apply one, run ONLY the test it must break, record RED or GREEN, revert.
#
#   bash scripts/mut-app-banner-request-id.sh
#
# Runs on the build host, on the device the emulator run left booted, and LAST in that call:
# `connectedDebugAndroidTest` uninstalls the app it tested, which takes the capture PNGs in
# `files/brand-screenshots` with it, so the pictures are pulled off the device before this script starts.
#
# All three mutations are instrumented, because what this PR changes is a rendering: the rule cannot be
# falsified anywhere but on a composed tree.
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

# record <id> <file> <gradle args...>
# Every mutation here is RED: the named test must FAIL while it is applied.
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

BANNER=app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ErrorBanner.kt
LINE=app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ErrorLine.kt

# The runner-argument property, not `--tests`: it is what the instrumentation runner itself reads, so the
# filter cannot be quietly ignored and report a green over tests that never ran.
INSTR=":androidApp:connectedDebugAndroidTest"
CLASS="-Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.ErrorRequestIdTest"

# --- MRID1 (MUST-RUN): the banner shows the id the refusal carried --------------------------------------
# Assertion it must break: ErrorRequestIdTest::a_banner_shows_the_request_id_the_refusal_carried,
#   compose.onNodeWithTag(Tags.requestIdOf(Tags.HOME_ERROR)).assertTextEquals("req_01JB8QF2")
# This is the whole issue: the banner rendered the message and the code and dropped the id for eight
# releases, and nothing but this node fails when it is dropped again.
perl -0pi -e 's/^ +\QErrorRequestId(error.requestId, tag)\E\n//m' "$BANNER"
record MRID1 "$BANNER" "$INSTR" "$CLASS"

# --- MRID2 (MUST-RUN): a refusal with no id composes NOTHING --------------------------------------------
# Assertion it must break: ErrorRequestIdTest::a_banner_without_a_request_id_shows_nothing_where_it_would_be,
#   compose.onNodeWithTag(Tags.requestIdOf(Tags.HOME_ERROR)).assertDoesNotExist()
# The guard AND the `?:` it protects, together: dropping the guard alone will not compile (a `String?` in a
# `Text`), so the mutation is the shape the careless fix would really take -- an empty monospace line under
# every `Network`, `Refused` and `Overflow`, which is a handle that leads nowhere.
perl -0pi -e 's/\Q    if (requestId == null) return\E\n//' "$LINE"
perl -0pi -e 's/\Q        text = requestId,\E\n/        text = requestId.orEmpty(),\n/' "$LINE"
# Both halves or neither: half of this mutation does not COMPILE, and a build failure would be recorded as
# a red the assertion never earned.
if ! grep -q 'text = requestId.orEmpty(),' "$LINE"; then
  echo "MUTATION SETUP FAILED: the second half of MRID2 did not match in $LINE"
  FAILED=1
  revert "$LINE"
else
  record MRID2 "$LINE" "$INSTR" "$CLASS"
fi

# --- MRID3 (MUST-RUN): the error line shows it too ------------------------------------------------------
# Assertion it must break: ErrorRequestIdTest::an_error_line_shows_the_request_id_the_refusal_carried.
# `ErrorLine` is Trash, Members, Settings and the Hub -- four of the seven surfaces row T7 names -- and it
# is a second call site, so MRID1 says nothing about it.
perl -0pi -e 's/^ +\QErrorRequestId(error.requestId, tag)\E\n//m' "$LINE"
record MRID3 "$LINE" "$INSTR" "$CLASS"

git status --porcelain -- "$BANNER" "$LINE"
if [ "$FAILED" -ne 0 ]; then
  echo "=== one or more mutations did not behave; see above"
  exit 1
fi
echo "=== every mutation RED, every file reverted"
