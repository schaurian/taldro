#!/usr/bin/env bash
# Batched mutations for the tidewater palette PR (web theme tokens, the brand/kraft palettes, the
# screenshot harness, the Compose schemes).
#
#   w0-build tidewater-palette 'cd ui/web && npm ci --silent >/dev/null && cd ../.. && bash scripts/mut-tidewater.sh; echo "EXIT=$?"'
#   MUT_APP=0 ... skips the two Gradle mutations.
#
# Each mutation applies one defect, runs ONLY the test meant to catch it, prints RED (good) with
# the assertion that broke or GREEN (BAD), and restores the file with `git checkout`. A
# substitution whose anchor does not match exactly once is a failure of the batch, never a silent
# pass; so is RED without an assertion line (red for the wrong reason).
set -uo pipefail
cd "$(dirname "$0")/.."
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

verdict() { # verdict <exit> <output> <assertion pattern>
  if [ "$1" -eq 0 ]; then
    echo "GREEN (BAD)"
    fail=1
  elif grep -qE "$3" <<<"$2"; then
    echo "RED (good)"
    grep -m1 -E "$3" <<<"$2" | sed 's/^/    /'
  else
    echo "RED WITHOUT AN ASSERTION (BAD)"
    tail -20 <<<"$2" | sed 's/^/    /'
    fail=1
  fi
}

web() { # web <label> <file> <old> <new> <test name>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then
    local out rc
    out=$(cd ui/web && npx vitest run src/theme.tokens.test.ts -t "$5" 2>&1)
    rc=$?
    verdict "$rc" "$out" "AssertionError"
  else
    echo "SUBSTITUTION DID NOT APPLY"
    fail=1
  fi
  git checkout -q -- "$2"
}

app() { # app <label> <file> <old> <new> <gradle task> <test filter>
  echo -n "$1: "
  if swap "$2" "$3" "$4"; then
    local out rc
    out=$(cd app && ./gradlew --no-daemon -q "$5" --tests "$6" 2>&1)
    rc=$?
    # Gradle's -q output names no assertion; the JUnit XML does.
    out+=$'\n'$(grep -ho 'failure message="[^"]*' app/*/build/test-results/*/TEST-"$6"*.xml 2>/dev/null | head -1)
    verdict "$rc" "$out" "failure message=\"java.lang.AssertionError"
  else
    echo "SUBSTITUTION DID NOT APPLY"
    fail=1
  fi
  git checkout -q -- "$2"
}

THEME=ui/web/src/theme.ts
web "T1 body text is Mantine's #000" "$THEME" "  black: anchors.light.onSurface," "" "is the onSurface ink"
web "T2 a disabled literal is back" "$THEME" \
  "'--mantine-color-disabled-color': anchors.light.onSurfaceVariant," \
  "'--mantine-color-disabled-color': '#5f574c'," "reads the anchors"
web "T3 teal is back on a tag" ui/web/src/components/ItemCard.tsx 'color="kraft"' 'color="teal"' \
  "is what every color prop"
web "T4 red is back on an import alert" ui/web/src/routes/inventories/ImportPanel.tsx \
  '<Alert role="alert" color="danger" variant="light">
            {phase.sentence}' '<Alert role="alert" color="red" variant="light">
            {phase.sentence}' "is what every color prop"
web "T5 the old boot fallback ink" ui/web/src/styles/reset.css "#554d44" "#5a5249" \
  "uses the onSurface and onSurfaceVariant"
web "T6 the harness without brand.css" ui/web/src/screenshots/main.tsx "import '@/styles/brand.css'
" "" "imports every global stylesheet"

if [ "${MUT_APP:-1}" = 1 ]; then
  app "P1 unknown is a copied hex" app/shared/src/commonMain/kotlin/com/taldro/app/ui/theme/ExtendedColors.kt \
    "        unknown = LightColors.primary," "        unknown = androidx.compose.ui.graphics.Color(0xFF0F6E77)," \
    :shared:testDebugUnitTest "com.taldro.app.ui.theme.PaletteTest"
  app "K1 a tag on primaryContainer" app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/TagBadge.kt \
    "        color = MaterialTheme.colorScheme.tertiaryContainer," \
    "        color = MaterialTheme.colorScheme.primaryContainer," \
    :androidApp:testDebugUnitTest "com.taldro.app.android.KraftBadgesTest"
fi

echo
[ "$fail" -eq 0 ] && echo "ALL MUTATIONS RED" || echo "SOME MUTATIONS FAILED"
exit "$fail"
