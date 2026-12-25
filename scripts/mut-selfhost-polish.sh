#!/usr/bin/env bash
# Batched mutations for the self-hosting polish PR: the operator's legal links (API, compose, web,
# app, chart). Each mutation applies one defect, runs ONLY the test meant to catch it, prints RED
# (good) with the line that broke or GREEN (BAD), and restores the file. An anchor that does not
# match exactly once fails the batch, never passes silently.
#
#   w0-build selfhost-polish 'cd ui/web && npm ci --silent >/dev/null && cd ../.. && bash scripts/mut-selfhost-polish.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

BAK=$(mktemp -d)
FILES=(
  api/src/auth/server_info.rs
  api/src/config.rs
  selfhost/compose.yml
  ui/web/src/components/LegalLinks.tsx
  ui/web/src/ai/AiDisclosure.tsx
  ui/web/src/components/FeedbackLink.tsx
  app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerLegal.kt
  app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/LegalLinks.kt
  deploy/helm/taldro/templates/configmap.yaml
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

# name, then the command that must FAIL with the mutation in place.
run() {
  local name=$1; shift
  local out
  out=$("$@" 2>&1)
  if [ $? -ne 0 ]; then
    echo "RED   $name :: $(grep -m1 -E 'assert|panicked|AssertionError|expected|Expected|FAIL|differ|chart-lint:|[+-]  TALDRO' <<<"$out" | cut -c1-200)"
  else
    echo "GREEN $name  <-- the test did not catch it"; fail=1
  fi
  restore
}

api_it() { (cd api && cargo nextest run --test it -E "test($1)" --no-fail-fast); }
api_lib() { (cd api && cargo nextest run --lib -E "test($1)"); }
vt() { (cd ui/web && npx vitest run "$1" -t "$2"); }
gradle_test() { (cd app && ./gradlew --no-daemon -q "$1" --tests "$2"); }

swap api/src/auth/server_info.rs 'privacy_url: state.config.legal.privacy_url.clone(),' 'privacy_url: None,' || exit 1
run "M1 api: GET /server drops the privacy URL" api_it server_info_names_the_operators_legal_links

swap api/src/config.rs '?.or_else(|| privacy_url.clone());' '?;' || exit 1
run "M2 api: the AI link no longer falls back to the policy" api_lib the_legal_links_are_optional_validated_and_the_ai_one_falls_back

swap api/src/config.rs 'Some(v) if v.matches('"'"'@'"'"').count() == 1' 'Some(v) if true || v.matches('"'"'@'"'"').count() == 1' || exit 1
run "M3 api: any support address boots" api_lib the_legal_links_are_optional_validated_and_the_ai_one_falls_back

swap selfhost/compose.yml '      TALDRO_PRIVACY_URL: ${TALDRO_PRIVACY_URL:-}
' '' || exit 1
run "M4 compose: the privacy URL never reaches the API" api_it the_operators_legal_links_reach_the_api

swap ui/web/src/components/LegalLinks.tsx '  if (privacyUrl === null) return null
' '' || exit 1
swap ui/web/src/components/LegalLinks.tsx 'href={privacyUrl}' "href={privacyUrl ?? 'https://taldro.com/privacy'}" || exit 1
run "M5 web (MUST-RUN privacy): no policy falls back to taldro.com" vt src/components/LegalLinks.test.tsx 'draws no link'

swap ui/web/src/components/LegalLinks.tsx 'href={privacyUrl}' "href={'https://taldro.com/privacy'}" || exit 1
run "M6 web: the operator's policy is ignored" vt src/components/LegalLinks.test.tsx "operator's own policy"

swap ui/web/src/ai/AiDisclosure.tsx 'generic || aiPrivacyUrl === null ? null' 'generic ? null' || exit 1
swap ui/web/src/ai/AiDisclosure.tsx 'href={aiPrivacyUrl}' "href={aiPrivacyUrl ?? 'https://taldro.com/privacy#en-9'}" || exit 1
run "M7 web (MUST-RUN privacy): AI link falls back to taldro.com" vt src/ai/AiDisclosure.test.tsx "operator's AI section"

swap ui/web/src/components/FeedbackLink.tsx 'useLegal().supportEmail ?? FEEDBACK_ADDRESS' 'FEEDBACK_ADDRESS' || exit 1
run "M8 web: help ignores the operator's address" vt src/components/LegalLinks.test.tsx "support address"

swap app/shared/src/commonMain/kotlin/com/taldro/app/net/ServerLegal.kt 'if (this == null) ServerLegal.HOSTED else ServerLegal(privacyUrl, aiPrivacyUrl, supportEmail)' 'ServerLegal.HOSTED' || exit 1
run "M9 app: the server's links are ignored" gradle_test :shared:testDebugUnitTest '*ServerCapabilitiesTest*'

swap app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/LegalLinks.kt 'LocalServerLegal.current.privacyUrl ?: return' 'LocalServerLegal.current.privacyUrl ?: Legal.PRIVACY_URL' || exit 1
run "M10 app (MUST-RUN privacy): no policy falls back to taldro.com" gradle_test :androidApp:testDebugUnitTest '*LegalLinksTest*'

swap deploy/helm/taldro/templates/configmap.yaml '  {{- with .Values.config.privacyUrl }}
  TALDRO_PRIVACY_URL: {{ . | quote }}
  {{- end }}
' '' || exit 1
run "M11 chart: prod loses its privacy link" bash scripts/chart-lint.sh

exit "$fail"
