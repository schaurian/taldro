export const meta = {
  name: 'sdd-task',
  description: 'Implement one plan task: fresh implementer, two-lens review, fix loop with scoped re-reviews, then push, open the PR and merge it on green',
  phases: [
    { title: 'Implement', detail: 'fresh implementer works the task brief with TDD and commits' },
    { title: 'Review', detail: 'two independent reviewers: spec compliance lens and code quality lens' },
    { title: 'Fix', detail: 'up to 5 fix rounds, each followed by a scoped re-review' },
    { title: 'Publish', detail: 'push the branch, open the PR against main, merge when clean' },
  ],
}

const A = args
const IMPL_SCHEMA = {
  type: 'object',
  properties: {
    status: { type: 'string', enum: ['DONE', 'DONE_WITH_CONCERNS', 'BLOCKED', 'NEEDS_CONTEXT'] },
    head_sha: { type: 'string', description: 'output of git rev-parse HEAD after your last commit' },
    commits: { type: 'array', items: { type: 'string' }, description: 'short sha + subject, one per commit you made' },
    test_summary: { type: 'string' },
    concerns: { type: 'string', description: 'empty string if none' },
    details: { type: 'string', description: 'for BLOCKED/NEEDS_CONTEXT: what you need; otherwise empty' },
  },
  required: ['status', 'head_sha', 'commits', 'test_summary', 'concerns', 'details'],
}
const FINDING = {
  type: 'object',
  properties: {
    severity: { type: 'string', enum: ['Critical', 'Important', 'Minor'] },
    location: { type: 'string', description: 'file:line' },
    summary: { type: 'string', description: 'one line: what is wrong' },
    why: { type: 'string' },
    fix: { type: 'string' },
  },
  required: ['severity', 'location', 'summary', 'why', 'fix'],
}
const REVIEW_SCHEMA = {
  type: 'object',
  properties: {
    spec_verdict: { type: 'string', enum: ['compliant', 'issues'] },
    spec_gaps: { type: 'array', items: FINDING, description: 'missing, extra or misunderstood requirements; severity Important unless it breaks the task (Critical)' },
    cannot_verify: { type: 'array', items: { type: 'string' } },
    strengths: { type: 'array', items: { type: 'string' } },
    findings: { type: 'array', items: FINDING },
    quality: { type: 'string', enum: ['Approved', 'Needs fixes'] },
    report_path: { type: 'string' },
  },
  required: ['spec_verdict', 'spec_gaps', 'cannot_verify', 'strengths', 'findings', 'quality', 'report_path'],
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
Database for tests: run \`docker compose up -d postgres\` from the repository root ${A.repoRoot} and export DATABASE_URL=postgres://taldro:taldro@localhost:5432/taldro before running cargo tests. Port 8080 on this machine is occupied by another service; use TALDRO_BIND=127.0.0.1:8090 for any manual server check.
Toolchain: cargo, cargo-nextest and sqlx-cli are installed. Builds are already low-priority through a rustc wrapper; do not add nice/ionice yourself.
Commit messages: conventional commits with the scope the brief specifies, and end every commit message with a blank line followed by the Co-Authored-By trailer your own harness configuration mandates.
Never use SendMessage or any other channel to ask the controller anything: a reply would resume you as a second concurrent copy of yourself in the same worktree. Decide from the brief and the constraints; if a decision is genuinely impossible, finish what you can, and return status NEEDS_CONTEXT or BLOCKED with the question in details.
`

const implementerPrompt = (round, findings) => `
You are implementing Task ${A.n}: ${A.title} of the taldro project.
${round ? `A prior implementer attempted this task; you own it now. This is fix round ${round}. Read the report file first for what was done and tried, then address every open finding below.` : ''}

## Task Description
Read your task brief first — it is your requirements, with the exact code, values and test cases to use verbatim: ${A.brief}
Copy the test code and the implementation code from the brief as written; adjust only what does not compile or does not pass, and say what you changed and why in the report.

## Context
${A.context}

## Global constraints (bind every task)
${A.constraints}
${common}
${round ? `## Open findings to fix (verbatim from the reviewers)\n${findings.map((f, i) => `${i + 1}. ${f}`).join('\n')}\n\nFix each one, re-run the tests that cover the amended code (name the covering test files), run the full suite once before committing, and append a fix report to the same report file: what you changed, the covering tests, the command, and the output.` : `## Before You Begin
If the brief is ambiguous in a way that changes what you would build, put the question in the details field with status NEEDS_CONTEXT and stop. Otherwise proceed.

## Your Job
1. Follow the brief's steps in order. TDD: write the failing tests, run them and record the failure, implement, run them and record the pass.
2. Run the full suite once before committing, plus cargo fmt --check and cargo clippy --all-targets -- -D warnings; fix warnings. Test output must be pristine.
3. Run \`cargo sqlx prepare\` from api/ when the brief says so and commit the .sqlx directory.
4. Commit with the message the brief specifies.
5. Self-review your diff: completeness against the brief, names, YAGNI, tests verify behaviour.`}

## You Do Not Dispatch Subagents
Do all of this task's work yourself. Never spawn a subagent or a reviewer; review is scheduled by the controller after you report.

## When You're in Over Your Head
It is always OK to stop with status BLOCKED and say what you are stuck on, what you tried, and what would help. Bad work is worse than no work.

## Report
Write your full report to ${A.report}${round ? ' (append a section "## Fix round ' + round + '")' : ''}:
- What you implemented; deviations from the brief and why
- Tests run and results, with TDD evidence: the RED command and relevant failing output, the GREEN command and passing output
- Files changed
- Self-review findings
- Concerns
Then return the structured result: status, head_sha (git rev-parse HEAD), commits, test_summary, concerns, details.
`

const reviewerPrompt = (lens, headSha) => `
You are reviewing one task's implementation through the ${lens === 'spec' ? 'SPEC COMPLIANCE' : 'CODE QUALITY'} lens. This is a task-scoped gate, not a merge review. A second reviewer covers the other lens; do only yours, thoroughly.

Work from (cd first): ${A.worktree}
Your review is read-only: do not mutate the working tree, index, HEAD or branches. Do not switch branches.

## What Was Requested
Read the task brief: ${A.brief}
Global constraints from the spec that bind this task:
${A.constraints}
The spec itself, for anything the brief argues from: ${A.spec}

## What the Implementer Claims
Read the implementer's report: ${A.report}
Treat it as unverified claims. Rationales in it are the implementer grading their own work.

## Diff Under Review
Base: ${A.base}   Head: ${headSha}
Generate the review package first, then read it once:
  ${A.reviewPackage} ${A.planReadme} ${A.base} ${headSha} ${A.workspace}/review-task-${A.n}-${lens}.diff
It contains the commit list, stat summary and full diff with context. The diff's context lines ARE the changed files; do not Read a changed file separately unless a hunk you must judge is cut off, and say so. Do not crawl the codebase; inspect code outside the diff only for a concrete risk you can name, one focused check per risk, and name both in your report.

## You Do Not Dispatch Subagents
Do the whole review yourself.

## Tests
The implementer ran the tests and reported TDD evidence. Do not re-run the suite. Run a single focused test only when reading the code raises a specific doubt no existing run answers. Warnings or noise in the reported test output are findings. If the report's evidence is missing or truncated, report that as a gap.

${lens === 'spec' ? `## Your lens: spec compliance
Compare the diff against the brief, line by line where the brief gives code:
- Missing: requirements skipped or claimed without implementing (every test in the brief must exist and assert what the brief says; every endpoint, field, status code, error code, validation limit and header the brief names)
- Extra: features not requested, over-engineering
- Misunderstood: right feature built the wrong way
- Deviations from the brief's code that change behaviour, and whether the report explains them
- Global constraints: exact values, formats, error shape, naming
Requirements you cannot verify from this diff alone go under cannot_verify.` : `## Your lens: code quality
- Correctness risks: error handling, transactions, SQL semantics (recursive CTEs, nullability, escaping), concurrency, edge cases
- Tests: do they verify real behaviour; are the brief's edge cases covered; is the output pristine
- Structure: one responsibility per file, follows the plan's file structure, no verbatim duplication of logic blocks, no premature abstraction
- Rust hygiene: clippy-clean, no unwrap on fallible paths in non-test code, no needless clones or allocations on hot paths
- Anything the brief mandates that this rubric calls a defect is still a finding: report it as Important and label it plan-mandated.`}

## Calibration
Critical: the task is broken. Important: cannot be trusted until fixed (incorrect or fragile behaviour, a missed requirement, maintainability damage you would block a merge over). Minor: polish, broader coverage. Every finding cites file:line. Acknowledge what was done well.

## Output
Write the full review to ${A.workspace}/review-task-${A.n}-${lens}.md (spec verdict, cannot-verify items, strengths, issues by severity with file:line, assessment). Then return the structured result with report_path set to that file. spec_gaps carries missing/extra/misunderstood requirements (spec lens; the quality lens leaves it empty unless it stumbles on one); findings carries everything else.
`

const reReviewPrompt = (findings, fixBase, headSha, round) => `
You are re-reviewing fix round ${round} of Task ${A.n}: ${A.title}. A previous review produced findings; an implementer attempted to fix them. Verdict each finding and inspect the fix diff for new breakage. Nothing else.

Work from (cd first): ${A.worktree}
Read-only: do not mutate the working tree, index, HEAD or branches.

## The Task
Read the task brief: ${A.brief}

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
Verdict every finding: ADDRESSED only if the specific defect no longer exists (cite file:line); "attempted" is NOT ADDRESSED. Inspect the fix diff for problems the fix introduced. Do not re-review code the fix did not touch; anything you notice outside the fix diff goes to out_of_scope and does not block.

## Tests
Confirm the fix report names the covering tests and shows the command and output. Do not re-run the suite; a single focused test only for a specific doubt.

## Output
Write the re-review to ${A.workspace}/rereview-task-${A.n}-round-${round}.md, then return the structured result. In verdicts, repeat each finding's text exactly as listed above.
`

const publishPrompt = (headSha, minors) => `
You are publishing Task ${A.n}: ${A.title} of the taldro project as a pull request${A.merge ? ' and merging it' : ''}.

Work from (cd first): ${A.worktree}
Branch: ${A.branch} (head ${headSha}). PR base branch: ${A.baseBranch}. Repository: github.com/schaurian/taldro (private).

Steps:
1. Read the task brief ${A.brief} and the implementer's report ${A.report}. Run \`git log --oneline ${A.base}..${headSha}\` and \`git diff --stat ${A.base}..${headSha}\`.
2. Write the PR body to ${A.workspace}/pr-task-${A.n}.md with these sections, in prose a reviewer who did not watch the work can follow:
   - Summary: what this task delivers and where it sits in the plan (Task ${A.n} of ${A.total}).
   - What changed: files and their responsibility, from the diff stat.
   - How it was verified: the exact test command and its summary line from the report, plus fmt/clippy; TDD evidence in one or two sentences.
   - Review: this PR went through an independent spec-compliance review and a code-quality review, with ${A.fixRoundsDone} fix round(s); list the deferred Minor findings verbatim: ${minors.length ? minors.join(' | ') : 'none'}.
   - Deviations from the plan text, if the report names any, and why.
   - Not in this PR: what the plan deliberately leaves to later tasks.
   End the body with a blank line and then exactly this line:
   🤖 Generated with [Claude Code](https://claude.com/claude-code)
3. Push: \`git push -u origin ${A.branch}\`.
4. Create the PR: \`gh pr create --base ${A.baseBranch} --head ${A.branch} --title "${A.prTitle}" --body-file ${A.workspace}/pr-task-${A.n}.md\`.
${A.merge ? `5. Merge on green. Branch protection is not available on this private repository, so you are the gate: wait 90 seconds after creating the PR, then run \`gh pr checks <url>\`. If checks exist, run \`gh pr checks <url> --watch --fail-fast\` (up to 45 minutes) and merge only when every check passed: \`gh pr merge <url> --squash\`. If no checks are reported after the wait (no CI workflow on main yet), merge directly with \`gh pr merge <url> --squash\`. Never use --admin, never --auto, never force. If any check fails, do not merge and do not retry: return merged=false with the failing check's name and \`gh run view <run-id> --log-failed | tail -80\` in notes.
6. After a merge: \`git fetch origin main\` and report the merge commit sha as merge_sha (\`git rev-parse origin/main\`).` : '5. Do NOT merge, do NOT enable auto-merge, do NOT request reviewers, do NOT change branch protection. merged=false, merge_sha="".'}
Return pr_url, head_sha, merged, merge_sha and any notes (e.g. push warnings).
`

const oneLine = (f) => `[${f.severity}] ${f.location}: ${f.summary} — ${f.why} — fix: ${f.fix}`

phase('Implement')
log(`Task ${A.n}: dispatching implementer on ${A.branch} (base ${A.base})`)
const impl = await agent(implementerPrompt(0, []), { model: 'opus', label: `implement:task-${A.n}`, phase: 'Implement', schema: IMPL_SCHEMA })
if (!impl) return { status: 'AGENT_LOST', stage: 'implement' }
if (impl.status === 'BLOCKED' || impl.status === 'NEEDS_CONTEXT') {
  return { status: impl.status, details: impl.details, concerns: impl.concerns, report: A.report }
}
let head = impl.head_sha
log(`Task ${A.n}: implementer ${impl.status} at ${head.slice(0, 7)} — ${impl.test_summary}`)

phase('Review')
const reviews = await parallel([
  () => agent(reviewerPrompt('spec', head), { model: 'opus', label: `review-spec:task-${A.n}`, phase: 'Review', schema: REVIEW_SCHEMA }),
  () => agent(reviewerPrompt('quality', head), { model: 'opus', label: `review-quality:task-${A.n}`, phase: 'Review', schema: REVIEW_SCHEMA }),
])
const got = reviews.filter(Boolean)
if (got.length < 2) log(`Task ${A.n}: warning — ${2 - got.length} reviewer(s) returned nothing`)
const minors = []
let open = []
const cannotVerify = []
for (const r of got) {
  for (const f of [...r.spec_gaps, ...r.findings]) {
    if (f.severity === 'Minor') minors.push(oneLine(f)); else open.push(oneLine(f))
  }
  cannotVerify.push(...r.cannot_verify)
}
open = Array.from(new Set(open))
log(`Task ${A.n}: review done — ${open.length} blocking finding(s), ${minors.length} minor, ${cannotVerify.length} cannot-verify`)

phase('Fix')
const rounds = []
let fixBase = head
let round = 0
while (open.length && round < 5) {
  round++
  const fixer = await agent(implementerPrompt(round, open), round >= 4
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
}

if (open.length) {
  return { status: 'OPEN_FINDINGS', head, open, minors, cannotVerify, rounds, report: A.report }
}

phase('Publish')
A.fixRoundsDone = round
const pr = await agent(publishPrompt(head, minors), { model: 'opus', label: `publish:task-${A.n}`, phase: 'Publish', schema: PR_SCHEMA })
return { status: pr && pr.merged ? 'MERGED' : 'PUBLISHED', head, pr: pr ? pr.pr_url : null, merge_sha: pr ? pr.merge_sha : '', pr_notes: pr ? pr.notes : 'publish agent lost', minors, cannotVerify, rounds, concerns: impl.concerns, report: A.report }
