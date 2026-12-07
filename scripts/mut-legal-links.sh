#!/usr/bin/env bash
# Batched mutations for PR #551 -- legal links on web and app, robots.txt on the UI host, og:image.
# Since the Impressum was taken down, the legal nav carries the privacy policy only (M2b, M7b).
#
#   w0-build app-legal-links 'cd ui/web && npm ci --silent >/dev/null && cd ../.. && bash scripts/mut-legal-links.sh; echo "EXIT=$?"'
#
# Each mutation applies one defect, runs ONLY the test meant to catch it, prints RED (good) with the
# line that broke or GREEN (BAD), and restores the file. An anchor that does not match exactly once is
# a failure of the batch, never a silent pass. rust-embed reads ui/web/dist at compile time, so the
# SPA is built once before the Rust mutation.
set -uo pipefail
cd "$(dirname "$0")/.."

BAK=$(mktemp -d)
FILES=(
  ui/server/src/lib.rs
  ui/web/src/components/LegalLinks.tsx
  ui/web/src/components/AuthPanel.tsx
  ui/web/src/routes/account/AccountPage.tsx
  ui/web/index.html
  app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/LegalLinks.kt
  app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SignInScreen.kt
)
restore() { for f in "${FILES[@]}"; do cp "$BAK/$(echo "$f" | tr / _)" "$f"; done; }
for f in "${FILES[@]}"; do cp "$f" "$BAK/$(echo "$f" | tr / _)"; done
trap 'restore; rm -rf -- "${BAK:?}"' EXIT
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

verdict() { # verdict <exit> <output> <regex for the assertion line>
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

web() { # web <test file> <test name>
  local out rc
  out=$(cd ui/web && npx vitest run "$1" -t "$2" 2>&1)
  rc=$?
  verdict $rc "$out" "AssertionError|TestingLibraryElementError|expect\(element\)|Expected the element"
}

rust() { # rust <test binary> <test name>
  local out rc
  out=$(cd ui/server && cargo test -q --test "$1" -- "$2" 2>&1)
  rc=$?
  verdict $rc "$out" "assertion|panicked"
}

kt() { # kt <test filter>
  local out rc
  rm -rf -- app/androidApp/build/test-results/testDebugUnitTest # no stale XML can stand in for this run's
  out=$(cd app && ./gradlew --no-daemon -q :androidApp:testDebugUnitTest --tests "$1" 2>&1)
  rc=$?
  # Gradle's -q console names no assertion; the JUnit XML does. Its first <failure> line is appended.
  out+=$'\n'$(grep -h -m1 -o '<failure message="[^"]*' app/androidApp/build/test-results/testDebugUnitTest/*.xml 2>/dev/null | head -1)
  verdict $rc "$out" "<failure message="
}

mutate() { # mutate <label> <file> <old> <new> <runner> <args...>
  local label=$1 file=$2 old=$3 new=$4 runner=$5
  shift 5
  # ONLY=M2 runs one mutation (a re-run after fixing the script, without the whole batch).
  [ -n "${ONLY:-}" ] && [ "${label%% *}" != "$ONLY" ] && return
  echo -n "$label: "
  if swap "$file" "$old" "$new"; then "$runner" "$@"; else echo "SUBSTITUTION DID NOT APPLY"; fail=1; fi
  restore
}

[ -n "${ONLY:-}" ] || (cd ui/web && npm run build >/dev/null 2>&1) || { echo "SPA build failed"; exit 1; }

mutate "M1 no robots.txt route" ui/server/src/lib.rs \
  '        .route("/robots.txt", get(assets::robots_txt))' '' \
  rust robots robots_txt_disallows_every_crawler

mutate "M2 web privacy URL wrong" ui/web/src/components/LegalLinks.tsx \
  "export const PRIVACY_URL = 'https://taldro.com/privacy'" \
  "export const PRIVACY_URL = 'https://taldro.com/datenschutz'" \
  web src/components/LegalLinks.test.tsx 'links only the privacy policy'

mutate "M2b web second legal link" ui/web/src/components/LegalLinks.tsx \
  '        Privacy
      </Anchor>' \
  '        Privacy
      </Anchor>
      <Anchor href="https://taldro.com/">Other</Anchor>' \
  web src/components/LegalLinks.test.tsx 'links only the privacy policy'

mutate "M3 AuthPanel without links (sign in)" ui/web/src/components/AuthPanel.tsx \
  '        <LegalLinks />' '' \
  web src/auth/SignInPage.test.tsx 'links the privacy policy'

mutate "M4 AuthPanel without links (register)" ui/web/src/components/AuthPanel.tsx \
  '        <LegalLinks />' '' \
  web src/auth/RegisterPage.test.tsx 'links the privacy policy'

mutate "M5 account page without links" ui/web/src/routes/account/AccountPage.tsx \
  '      <LegalLinks />' '' \
  web src/routes/account/AccountPage.test.tsx 'links the privacy policy'

mutate "M6 og:image relative again" ui/web/index.html \
  'content="https://production.taldro.com/opengraph.png"' 'content="/opengraph.png"' \
  web src/indexHtml.test.ts 'absolute https og:image'

mutate "M7 app privacy URL wrong" app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/LegalLinks.kt \
  'const val PRIVACY_URL = "https://taldro.com/privacy"' 'const val PRIVACY_URL = "https://taldro.com/datenschutz"' \
  kt '*LegalLinksTest.theOnlyLinkOpensThePrivacyPageOnTaldroCom'

mutate "M7b app second legal link" app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/LegalLinks.kt \
  '        ) { Text(Legal.PRIVACY, textDecoration = TextDecoration.Underline) }' \
  '        ) { Text(Legal.PRIVACY, textDecoration = TextDecoration.Underline) }
        TaldroTextButton(onClick = {}) { Text("Other") }' \
  kt '*LegalLinksTest.theOnlyLinkOpensThePrivacyPageOnTaldroCom'

mutate "M8 sign-in screen without links" app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/SignInScreen.kt \
  '        LegalLinks(Modifier.align(Alignment.CenterHorizontally))' '' \
  kt '*LegalLinksTest.theSignInScreenCarriesThePrivacyLink'

git diff --quiet -- "${FILES[@]}" || {
  echo "DIRTY: a mutation did not revert"
  fail=1
}
exit $fail
