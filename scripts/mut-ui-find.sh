#!/usr/bin/env bash
# Batched must-run mutations for PR F3 (find by photo, the web half — #342).
#
# Each one applies a defect somebody could plausibly write, runs ONLY the test that is supposed
# to catch it, prints RED (good) or GREEN (BAD), and reverts. One `w0-build` call runs the lot,
# and the script merges with the PR so a reviewer can rerun any of them.
#
#   w0-build feat/find-web 'cd ui/web && npm ci --silent >/dev/null && cd ../.. && bash scripts/mut-ui-find.sh; echo "EXIT=$?"'
set -uo pipefail
cd "$(dirname "$0")/.."

fails=0
run_web() {
  if (cd ui/web && npm run test -- "$1" >/dev/null 2>&1); then
    echo "GREEN (BAD)"
    fails=$((fails + 1))
  else
    echo "RED (good)"
  fi
}

echo -n "MF10 the option is rendered without ai.find:           "
perl -0pi -e 's/\{inv !== null && ai\.find \? \(/{inv !== null ? (/' ui/web/src/routes/lookup/LookupView.tsx
run_web src/routes/lookup/LookupView.test.tsx
git checkout ui/web/src/routes/lookup/LookupView.tsx

echo -n "MF9  create from this photo drafts again:              "
perl -0pi -e "s/import \{ useFindByPhoto \} from '\.\/useAi'/import { useDraftFromPhoto, useFindByPhoto } from '.\/useAi'/" ui/web/src/ai/FindByPhoto.tsx
perl -0pi -e 's/  const find = useFindByPhoto\(inv\)/  const find = useFindByPhoto(inv)\n  const draftAgain = useDraftFromPhoto(inv)/' ui/web/src/ai/FindByPhoto.tsx
perl -0pi -e 's/                  if \(photo !== null\) handPhoto\(inv, photo\)/                  if (photo !== null) { handPhoto(inv, photo); draftAgain.mutate(photo) }/' ui/web/src/ai/FindByPhoto.tsx
run_web src/ai/FindByPhoto.test.tsx
git checkout ui/web/src/ai/FindByPhoto.tsx

echo -n "SURE the others are not behind Not it?:                "
perl -0pi -e 's/                  \{showOthers \? \(/                  {true ? (/' ui/web/src/ai/FindByPhoto.tsx
run_web src/ai/FindByPhoto.test.tsx
git checkout ui/web/src/ai/FindByPhoto.tsx

echo -n "ORDER the unsure list is re-ranked by the client:      "
perl -0pi -e 's/    candidates: answer\.candidates,/    candidates: [...answer.candidates].reverse(),/' ui/web/src/ai/findState.ts
run_web src/ai/findState.test.ts
git checkout ui/web/src/ai/findState.ts

echo -n "MARKS the handed draft is applied without its marks:   "
perl -0pi -e 's/    const drafted = applyDraft\(fresh, handed\)/    const drafted = { ...fresh, form: { ...fresh.form, name: handed.name, description: handed.description } }/' ui/web/src/routes/items/NewPage.tsx
run_web src/routes/items/NewPage.test.tsx
git checkout ui/web/src/routes/items/NewPage.tsx

echo -n "HANDOFF the draft never leaves the find surface:       "
perl -0pi -e 's/                  onCreate\(answer\.draft\)/                  onCreate({ ...answer.draft, name: "" })/' ui/web/src/ai/FindByPhoto.tsx
run_web src/routes/lookup/routes.test.tsx
git checkout ui/web/src/ai/FindByPhoto.tsx

echo -n "MAP find.option leaves the spending controls:          "
perl -0pi -e "s/  'find\.option': FIND_OPTION,\n//" ui/web/src/ai/copy.ts
run_web src/ai/copy.test.ts
git checkout ui/web/src/ai/copy.ts

echo -n "PLAN the refusal is a plain line, not a PlanNotice:    "
perl -0pi -e 's/  const plan = find\.error === null \? null : planRefusalLine\(find\.error, .ai.\)/  const plan = null/' ui/web/src/ai/FindByPhoto.tsx
run_web src/ai/FindByPhoto.test.tsx
git checkout ui/web/src/ai/FindByPhoto.tsx

git diff --quiet || {
  echo "DIRTY: a mutation did not revert"
  fails=$((fails + 1))
}
echo "mutations that failed to go red: ${fails}"
exit "${fails}"
