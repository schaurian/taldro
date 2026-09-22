#!/usr/bin/env bash
# Batched mutations for PR N2 -- the New item form's one AI action, its drafted chips and its
# four sections (issue #343, plan docs/superpowers/plans/2026-09-22-find-by-photo.md, task 6).
#
# Each mutation must print RED: the rule it removes has to take a named test down with it.
# Run it on the build host, from the repository root, with ui/web's dependencies installed:
#
#   w0-build feat/new-item-web 'cd ui/web && npm ci >/dev/null && cd ../.. && bash scripts/mut-ui-new-item.sh; echo "EXIT=$?"'
#
# It edits files in place and restores them from a copy taken first, so a failed run leaves the
# tree as it found it and never touches git state on the shared checkout.
set -uo pipefail
cd "$(dirname "$0")/.."

NEW_PAGE=ui/web/src/routes/items/NewPage.tsx
DRAFT_STATE=ui/web/src/ai/draftState.ts
AI_ACTION=ui/web/src/ai/AiAction.tsx
CHIP=ui/web/src/ai/DraftedChip.tsx
BANNER=ui/web/src/components/ErrorBanner.tsx
BAK=$(mktemp -d)
trap 'rm -rf "$BAK"' EXIT

save() { mkdir -p "$BAK/$(dirname "$1")" && cp "$1" "$BAK/$1"; }
restore() { cp "$BAK/$1" "$1"; }

# A mutation that no longer applies is a silent pass, so every substitution is checked.
edited() { ! diff -q "$BAK/$1" "$1" >/dev/null; }

run_web() {
  if (cd ui/web && npm run test -- "$1" >/dev/null 2>&1); then echo "GREEN (BAD)"; else echo "RED (good)"; fi
}

for f in "$NEW_PAGE" "$DRAFT_STATE" "$AI_ACTION" "$CHIP" "$BANNER"; do save "$f"; done
fail=0

# MD1 (MUST-RUN) -- dismissing a drafted chip clears the VALUE, not just the mark. This is the
# one that can save a name nobody wrote: the chip disappears either way, because its visibility
# is driven by `marks`, so the "the chip is gone" assertion stays green on its own and the only
# thing that fails is the value. Nothing else covers it -- the handler still type-checks with the
# value write gone, no other test reads a field after a dismiss, and nothing is submitted there.
# Breaks: NewPage.test.tsx "dismissing a drafted chip clears the field it filled"
#         -> expect(getByLabelText(/^name$/i)).toHaveValue('') received 'Cordless drill'.
echo -n "MD1 the dismissed chip leaves the model's words in the field: "
perl -0pi -e "s/      const form = field === 'name' \? \{ \.\.\.s\.form, name: '' \} : \{ \.\.\.s\.form, description: '' \}\n/      const form = s.form\n/" "$NEW_PAGE"
edited "$NEW_PAGE" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_web src/routes/items/NewPage.test.tsx
restore "$NEW_PAGE"

# MD1b -- the other half of the same rule: the MARK goes too. `cleared` is what takes it off
# here (the handler does not route through `edited`), so removing the delete leaves a "drafted"
# chip standing over a field somebody just emptied.
# Breaks: NewPage.test.tsx "dismissing a drafted chip clears the field it filled" on the
#         `queryByRole(draftedClear('Name'))` assertion, and draftState.test.ts "forgets that a
#         cleared field was ever drafted".
echo -n "MD1b the dismissed chip keeps its mark: "
perl -0pi -e "s/  marks\.delete\(field\)\n//" "$DRAFT_STATE"
edited "$DRAFT_STATE" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_web src/ai/draftState.test.ts
restore "$DRAFT_STATE"

# MD2 (MUST-RUN) -- the AI action is not offered when the next one can only be refused. A
# control offered and then 403'd costs somebody an AI action's worth of their time and none of
# their money. The counter is the only thing that knows, so nothing else can keep this true.
# Breaks: AiAction.test.tsx "offers no AI action when the next one can only be refused".
echo -n "MD2 the counter stops gating the action: "
perl -0pi -e "s/  const disabled = onRun === null \|\| running \|\| counter\.exhausted\n/  const disabled = onRun === null || running\n/" "$AI_ACTION"
edited "$AI_ACTION" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_web src/ai/AiAction.test.tsx
restore "$AI_ACTION"

# MD3 (MUST-RUN) -- the action still reaches the draft endpoint. The layout moved the control
# into a new component and a new section; a button that draws beautifully and posts nothing
# would pass every other assertion in this PR.
# Breaks: NewPage.test.tsx "drafts nothing by itself when the switch is off, and once when
#         asked" -> expect(drafts).toBe(1) received 0.
echo -n "MD3 the AI action no longer runs the draft: "
perl -0pi -e "s/                    : \(\) => runDraft\(form\.image as ImageWrite\)\n/                    : () => undefined\n/" "$NEW_PAGE"
edited "$NEW_PAGE" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_web src/routes/items/NewPage.test.tsx
restore "$NEW_PAGE"

# MD4 (MUST-RUN) -- a drafted field still says so, and still offers its undo. The chip replaced
# `draftedMark` on these two fields, so the mark's whole existence on them rests on it.
# Breaks: NewPage.test.tsx "drafts from the photo by itself and marks every field it filled"
#         (the accessible description is empty) and "dismissing a drafted chip…" (no dismiss).
echo -n "MD4 a drafted field gets no chip: "
perl -0pi -e "s/  if \(!marks\.has\(field\)\) return \{\}\n/  if (marks.has(field)) return {}\n/" "$CHIP"
edited "$CHIP" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_web src/routes/items/NewPage.test.tsx
restore "$CHIP"

# MD5 (MUST-RUN) -- a plan's refusal still reaches this form in the plan's words, through
# `PlanNotice`. The banner moved above four new sections; a refusal that fell out of the tree
# with it would be an API message on a form, which is exactly what #186 removed.
# Breaks: NewPage.test.tsx "explains the item limit where the create is, with a way to the plan"
#         -> the banner prints "the plan's item limit is reached".
echo -n "MD5 the plan refusal stops going through PlanNotice: "
perl -0pi -e "s/  const plan = planRefusalLine\(e, planContext\)\n/  const plan: string | null = null\n/" "$BANNER"
edited "$BANNER" || { echo "SUBSTITUTION DID NOT APPLY"; fail=1; }
run_web src/routes/items/NewPage.test.tsx
restore "$BANNER"

exit "$fail"
