export const meta = {
  name: 'sdd-resume',
  description: 'Resume one plan task at its fix loop from a known head and open findings, then publish and merge on green',
  phases: [
    { title: 'Fix', detail: 'up to 5 fix rounds from the given head, each followed by a scoped re-review' },
    { title: 'Publish', detail: 'push the branch, open the PR against main, merge when clean' },
  ],
}

const A = args
const IMPL_SCHEMA = {
  type: 'object',
  properties: {
    status: { type: 'string', enum: ['DONE', 'DONE_WITH_CONCERNS', 'BLOCKED', 'NEEDS_CONTEXT'] },
    head_sha: { type: 'string' },
    commits: { type: 'array', items: { type: 'string' } },
    test_summary: { type: 'string' },
    concerns: { type: 'string' },
    details: { type: 'string' },
  },
  required: ['status', 'head_sha', 'commits', 'test_summary', 'concerns', 'details'],
}
const FINDING = {
  type: 'object',
  properties: { severity: { type: 'string', enum: ['Critical', 'Important', 'Minor'] }, location: { type: 'string' }, summary: { type: 'string' }, why: { type: 'string' }, fix: { type: 'string' } },
  required: ['severity', 'location', 'summary', 'why', 'fix'],
}
const REREVIEW_SCHEMA = {
  type: 'object',
  properties: {
    verdicts: { type: 'array', items: { type: 'object', properties: { finding: { type: 'string' }, addressed: { type: 'boolean' }, evidence: { type: 'string' } }, required: ['finding', 'addressed', 'evidence'] } },
    new_breakage: { type: 'array', items: FINDING },
    out_of_scope: { type: 'array', items: { type: 'string' } },
  },
  required: ['verdicts', 'new_breakage', 'out_of_scope'],
}
const PR_SCHEMA = {
  type: 'object',
  properties: { pr_url: { type: 'string' }, head_sha: { type: 'string' }, merged: { type: 'boolean' }, merge_sha: { type: 'string' }, notes: { type: 'string' } },
  required: ['pr_url', 'head_sha', 'merged', 'merge_sha', 'notes'],
}

const common = `
Work from this directory for every command (cd there first): ${A.worktree}
You are on git branch ${A.branch}. Never switch branches, never rebase, never push, never open PRs, never run destructive git commands. Never touch files under docs/ or .superpowers/ except the report file named below. Never use git stash.
Database for tests: export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro (the compose Postgres is running). Port 8080 on this machine is occupied; use TALDRO_BIND=127.0.0.1:8090 for any manual server check.
Toolchain: cargo, cargo-nextest and sqlx-cli are installed; builds are already low-priority. If a cargo command complains about mise trust, run \`mise trust\`.
Commit messages: conventional commits with the scope the brief specifies, ending with a blank line and the Co-Authored-By trailer your own harness configuration mandates.
Never use SendMessage or any other channel to ask the controller anything; decide from the brief, the constraints and the context, and return NEEDS_CONTEXT or BLOCKED with the question in details only if a decision is genuinely impossible.
`

const fixPrompt = (round, findings) => `
You are continuing Task ${A.n}: ${A.title} of the taldro project. A prior implementer finished the work (branch head ${A.head}); a review found the issues below; this is fix round ${round}. Read the report file first for what was done, then fix every open finding.

## Task Description
Read the task brief: ${A.brief}

## Context and rulings that bind this round
${A.context}

## Global constraints
${A.constraints}
${common}
## Open findings to fix (verbatim from the reviewers)
${findings.map((f, i) => `${i + 1}. ${f}`).join('\n')}

Fix each one, re-run the tests that cover the amended code (name the covering test files), run the full suite plus cargo fmt --check and cargo clippy --all-targets -- -D warnings once before committing, run \`cargo sqlx prepare\` from api/ if any query macro changed and commit .sqlx/, commit with a conventional \`fix(api): ...\` message, and append a section "## Fix round ${round}" to the report file ${A.report}: what you changed, the covering tests, the command, and the output.

## You Do Not Dispatch Subagents
Do all of the work yourself.

Return the structured result: status, head_sha (git rev-parse HEAD), commits, test_summary, concerns, details.
`

const reReviewPrompt = (findings, fixBase, headSha, round) => `
You are re-reviewing fix round ${round} of Task ${A.n}: ${A.title}. A previous review produced findings; an implementer attempted to fix them. Verdict each finding and inspect the fix diff for new breakage. Nothing else.

Work from (cd first): ${A.worktree}
Read-only: do not mutate the working tree, index, HEAD or branches.

## The Task
Read the task brief: ${A.brief}
Rulings that bind this task (a fix that follows them is correct even where the finding text offered another option):
${A.context}

## The Findings Under Verification
${findings.map((f, i) => `${i + 1}. ${f}`).join('\n')}

## The Fix
Read the implementer's report (fix reports are appended at the end): ${A.report}
Fix base: ${fixBase}   Head: ${headSha}
Generate the fix diff, then read it once:
  ${A.reviewPackage} ${A.planReadme} ${fixBase} ${headSha} ${A.workspace}/rereview-task-${A.n}-round-${round}.diff

## You Do Not Dispatch Subagents
Do the whole re-review yourself.

## Scope
Verdict every finding: ADDRESSED only if the specific defect no longer exists (cite file:line); "attempted" is NOT ADDRESSED. Inspect the fix diff for problems the fix introduced. Do not re-review code the fix did not touch; anything outside the fix diff goes to out_of_scope and does not block.

## Tests
Confirm the fix report names the covering tests and shows the command and output. Do not re-run the suite; a single focused test only for a specific doubt.

## Output
Write the re-review to ${A.workspace}/rereview-task-${A.n}-round-${round}.md, then return the structured result. In verdicts, repeat each finding's text exactly as listed above.
`

const publishPrompt = (headSha, minors) => `
You are publishing Task ${A.n}: ${A.title} of the taldro project as a pull request and merging it.

Work from (cd first): ${A.worktree}
Branch: ${A.branch} (head ${headSha}). PR base branch: ${A.baseBranch}. Repository: github.com/schaurian/taldro (private).

Steps:
1. Read the task brief ${A.brief} and the implementer's report ${A.report}. Run \`git log --oneline ${A.base}..${headSha}\` and \`git diff --stat ${A.base}..${headSha}\`.
2. Write the PR body to ${A.workspace}/pr-task-${A.n}.md with these sections: Summary (what this task delivers, Task ${A.n} of ${A.total}); What changed (files and responsibilities from the diff stat); How it was verified (the exact test command and its summary line from the report, plus fmt/clippy; TDD evidence in a sentence); Review (independent spec-compliance and code-quality reviews, ${A.fixRoundsDone} fix round(s) before this resume plus the rounds in the report; deferred Minor findings verbatim: ${minors.length ? minors.join(' | ') : 'none'}${A.minorsFile ? `, plus every entry of the "minors" array in ${A.minorsFile}, reproduced verbatim` : ''}); Deviations from the plan text and why; Not in this PR. End the body with a blank line and then exactly this line:
   🤖 Generated with [Claude Code](https://claude.com/claude-code)
3. Push: \`env DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro git push -u origin ${A.branch}\` (the pre-push hook needs it).
4. Create the PR: \`gh pr create --base ${A.baseBranch} --head ${A.branch} --title "${A.prTitle}" --body-file ${A.workspace}/pr-task-${A.n}.md\`.
5. Merge on green: wait 90 seconds, then \`gh pr checks <url>\`; if checks exist run \`gh pr checks <url> --watch --fail-fast\` (up to 45 minutes) and merge only when every check passed with \`gh pr merge <url> --squash\`; if no checks are reported, merge directly. Never --admin, never --auto, never force. If a check fails, do not merge and do not retry: return merged=false with the failing check's name and \`gh run view <run-id> --log-failed | tail -80\` in notes.
6. After a merge: \`git fetch origin main\` and report \`git rev-parse origin/main\` as merge_sha.
Return pr_url, head_sha, merged, merge_sha and notes.
`

const oneLine = (f) => `[${f.severity}] ${f.location}: ${f.summary} — ${f.why} — fix: ${f.fix}`

phase('Fix')
const minors = [...(A.minors || [])]
let open = [...A.open]
let head = A.head
let fixBase = A.head
const rounds = []
let round = A.startRound || 1
while (open.length && round <= 5) {
  const fixer = await agent(fixPrompt(round, open), round >= 4
    ? { label: `fix-${round}:task-${A.n}`, phase: 'Fix', schema: IMPL_SCHEMA }
    : { model: 'opus', label: `fix-${round}:task-${A.n}`, phase: 'Fix', schema: IMPL_SCHEMA })
  if (!fixer || fixer.status === 'BLOCKED' || fixer.status === 'NEEDS_CONTEXT') {
    rounds.push({ round, result: fixer ? fixer.status : 'AGENT_LOST', details: fixer ? fixer.details : '' })
    break
  }
  head = fixer.head_sha
  const rr = await agent(reReviewPrompt(open, fixBase, head, round), { model: 'opus', label: `rereview-${round}:task-${A.n}`, phase: 'Fix', schema: REREVIEW_SCHEMA })
  if (!rr) { rounds.push({ round, result: 'REREVIEW_LOST' }); break }
  const stillOpen = rr.verdicts.filter(v => !v.addressed).map(v => v.finding)
  const breakage = rr.new_breakage.filter(b => b.severity !== 'Minor').map(oneLine)
  rr.new_breakage.filter(b => b.severity === 'Minor').forEach(b => minors.push(oneLine(b)))
  minors.push(...rr.out_of_scope.map(o => `out-of-scope (round ${round}): ${o}`))
  rounds.push({ round, addressed: rr.verdicts.filter(v => v.addressed).length, open: stillOpen.length + breakage.length, from: fixBase.slice(0, 7), to: head.slice(0, 7) })
  log(`Task ${A.n}: fix round ${round}/5 — ${rr.verdicts.filter(v => v.addressed).length} addressed, ${stillOpen.length + breakage.length} open`)
  open = Array.from(new Set([...stillOpen, ...breakage]))
  fixBase = head
  round++
}
if (open.length) return { status: 'OPEN_FINDINGS', head, open, minors, rounds, report: A.report }

phase('Publish')
A.fixRoundsDone = round - 1
const pr = await agent(publishPrompt(head, minors), { model: 'opus', label: `publish:task-${A.n}`, phase: 'Publish', schema: PR_SCHEMA })
return { status: pr && pr.merged ? 'MERGED' : 'PUBLISHED', head, pr: pr ? pr.pr_url : null, merge_sha: pr ? pr.merge_sha : '', pr_notes: pr ? pr.notes : 'publish agent lost', minors, rounds, report: A.report }
