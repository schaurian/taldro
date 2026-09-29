#!/usr/bin/env bash
# Batched must-run mutations for PR P5 -- label printers on Android (issue #420, plan
# docs/superpowers/plans/2026-09-28-label-printers.md, task 31): MA1-MA5.
#
#   w0-build feat/app-printers 'bash scripts/mut-app-printers.sh; echo "EXIT=$?"'
#
# Each mutation is applied, its ONE named test runs, the result is printed with the assertion that broke,
# and the file is restored. A red caused by a compile error, or an anchor that no longer matches, is a
# failure of the batch, not a kill.
set -uo pipefail
cd "$(dirname "$0")/.."

AP=app/shared/src/commonMain/kotlin/com/taldro/app/print/AutoPrint.kt
PC=app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintCopy.kt
BAK=$(mktemp -d)
trap 'cp "$BAK/ap" "$AP"; cp "$BAK/pc" "$PC"; rm -rf "$BAK"' EXIT
cp "$AP" "$BAK/ap"
cp "$PC" "$BAK/pc"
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

# run_kt <test class> <method>
run_kt() {
  local log="$BAK/log"
  if (cd app && ./gradlew --no-daemon -q :shared:testDebugUnitTest --tests "com.taldro.app.vm.$1.$2" >"$log" 2>&1); then
    echo "GREEN (BAD)"
    fail=1
  elif grep -q '^e: ' "$log"; then
    echo "COMPILE ERROR (batch failure)"
    grep -m3 '^e: ' "$log"
    fail=1
  else
    echo "RED (good)"
    grep -h -m1 -o '<failure message="[^"]*"' "app/shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.vm.$1.xml" |
      sed 's/^<failure message=/    assertion: /'
  fi
}

# mutate <label> <file> <old> <new> <test class> <method>
mutate() {
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then
    run_kt "$5" "$6"
  else
    echo "SUBSTITUTION DID NOT APPLY"
    fail=1
  fi
  cp "$BAK/ap" "$AP"
  cp "$BAK/pc" "$PC"
}

mutate "MA1 the switch without a printer" "$AP" \
  'val showSwitch: Boolean get() = printerName != null' 'val showSwitch: Boolean get() = true' \
  AutoPrintTest no_printer_no_switch
mutate "MA2 a print with the switch off" "$AP" \
  '        if (!state.value.on) return
' '' \
  AutoPrintTest switch_off_sends_nothing
mutate "MA3 no note after the save" "$AP" \
  'records.update { it + (itemId to NoteRecord(r.value.job.id, r.value.job.printerName, clock.now())) }' 'Unit' \
  AutoPrintTest a_save_with_the_switch_on_says_label_sent
mutate "MA4 a word of its own" "$PC" \
  'const val SWITCH = "Print label"' 'const val SWITCH = "Print a label"' \
  PrintCopyMappingTest every_word_of_printing_is_the_web_s_word
mutate "MA5 the choice is forgotten" "$AP" \
  '        preference.write(on)
' '' \
  AutoPrintTest the_choice_survives_a_new_graph

exit $fail
