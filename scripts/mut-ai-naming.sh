#!/usr/bin/env bash
# Batched mutations for PR N1 -- the naming rule "call AI if it's AI" (issue #343, plan
# docs/superpowers/plans/2026-09-22-find-by-photo.md, task 3).
#
# Each mutation must print RED: the rule it removes has to take a named test down with it.
# Run it on the build host, from the repository root, with ui/web's dependencies installed:
#
#   w0-build feat/ai-naming 'cd ui/web && npm ci >/dev/null && cd ../.. && bash scripts/mut-ai-naming.sh; echo "EXIT=$?"'
#
# It edits files in place and restores them from a copy taken first, so a failed run leaves the
# tree as it found it and never touches git state on the shared checkout.
set -uo pipefail
cd "$(dirname "$0")/.."

WEB_COPY=ui/web/src/ai/copy.ts
WEB_HOOKS=ui/web/src/ai/useAi.ts
APP_COPY=app/shared/src/commonMain/kotlin/com/taldro/app/ai/AiCopy.kt
BAK=$(mktemp -d)
trap 'rm -rf "$BAK"' EXIT

save() { mkdir -p "$BAK/$(dirname "$1")" && cp "$1" "$BAK/$1"; }
restore() { cp "$BAK/$1" "$1"; }

# A mutation that no longer applies is a silent pass, so every substitution is checked.
edited() { ! diff -q "$BAK/$1" "$1" >/dev/null; }

run_web() {
  if (cd ui/web && npm run test -- "$1" >/dev/null 2>&1); then echo "GREEN (BAD)"; else echo "RED (good)"; fi
}
run_app() {
  if (cd app && ./gradlew --no-daemon -q :shared:testDebugUnitTest --tests "$1" >/dev/null 2>&1); then
    echo "GREEN (BAD)"
  else
    echo "RED (good)"
  fi
}

save "$WEB_COPY"
save "$WEB_HOOKS"
save "$APP_COPY"
fail=0

# MN1 (MUST-RUN) -- the rule itself, on the web. The label is read from the exported map rather
# than from a component, so no render, no snapshot and no type check can keep the assertion true:
# the only thing that satisfies /\bAI\b/ for `draft.action` is the string.
# Breaks: copy.test.ts "every control that spends an AI action says AI"
#         -> "draft.action spends an AI action and must say so".
echo -n "MN1 web: draft.action loses AI: "
perl -0pi -e "s/export const DRAFT_ACTION = 'AI draft from photo'/export const DRAFT_ACTION = 'Draft from photo'/" "$WEB_COPY"
edited "$WEB_COPY" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_web src/ai/copy.test.ts
restore "$WEB_COPY"

# MN2 -- the other half: the free, local search by meaning must NOT be relabelled AI.
# Breaks: copy.test.ts "the free search by meaning is not an AI control".
echo -n "MN2 web: search by meaning relabelled AI: "
perl -0pi -e "s/export const MEANING_HEADING = 'Also matching by meaning'/export const MEANING_HEADING = 'Also matching with AI'/" "$WEB_COPY"
edited "$WEB_COPY" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_web src/ai/copy.test.ts
restore "$WEB_COPY"

# MN4 -- completeness, web. A control dropped from the map is a control nobody checks for "AI".
# Breaks: copy.test.ts "names a control for every AI call this client can make" (the id sets stop
# matching) and "every control that spends an AI action says AI" (the count).
echo -n "MN4 web: a spending control falls out of the map: "
perl -0pi -e "s/  'ask.send': ASK_SEND,\n//" "$WEB_COPY"
edited "$WEB_COPY" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_web src/ai/copy.test.ts
restore "$WEB_COPY"

# MN5 -- completeness, the mechanism itself: a NEW AI call with no control named for it. This is
# the shape the find lanes will add (`useFindByPhoto` -> POST .../ai/find), so it is the one that
# proves the map is tied to the client rather than to itself.
# Breaks: copy.test.ts "names a control for every AI call this client can make" -> the posted set
# reads ['ai/ask','ai/draft','ai/find'] against the two the map names.
echo -n "MN5 web: a new AI call with no control named for it: "
perl -0pi -e "s|      unwrap\(api\.POST\('/api/v1/inventories/\{inv\}/ai/ask'|      unwrap(api.POST('/api/v1/inventories/{inv}/ai/find', { params: { path: { inv } }, body })) \&\& unwrap(api.POST('/api/v1/inventories/{inv}/ai/ask'|" "$WEB_HOOKS"
edited "$WEB_HOOKS" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_web src/ai/copy.test.ts
restore "$WEB_HOOKS"

# MN3 (MUST-RUN on this client) -- the rule on Android, and the drift the mapping test exists for.
# Breaks: AiCopyMappingTest "the_spending_controls_read_the_same_on_both_clients" on `draft.action`
# (and AiCopyTest's exact-string assertion with it).
echo -n "MN3 app: draft.action loses AI and drifts from the web: "
perl -0pi -e 's/const val ACTION: String = "AI draft from photo"/const val ACTION: String = "Draft from photo"/' "$APP_COPY"
edited "$APP_COPY" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_app "com.taldro.app.ai.AiCopyMappingTest"
restore "$APP_COPY"

# MN6 -- completeness, Android: the same control dropped from this client's map.
# Breaks: AiCopyMappingTest "the_spending_controls_read_the_same_on_both_clients" on the missing key.
echo -n "MN6 app: a spending control falls out of the map: "
perl -0pi -e 's/\s+"ask\.send" to ASK_SEND,\n//' "$APP_COPY"
edited "$APP_COPY" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_app "com.taldro.app.ai.AiCopyMappingTest"
restore "$APP_COPY"

exit "$fail"
