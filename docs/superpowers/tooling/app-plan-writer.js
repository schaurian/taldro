export const meta = {
  name: 'app-plan-writer',
  description: 'Write the taldro app implementation plan: a README with shared interfaces, one task file per spec task written in parallel, per-task critiques and fixes, then a whole-plan consistency pass',
  phases: [
    { title: 'README', detail: 'header, constraints, file structure, task index, shared interfaces' },
    { title: 'Tasks', detail: 'one writer per task, then a critic and one fix round each' },
    { title: 'Consistency', detail: 'whole-plan cross-task check and fix' },
  ],
}
const A = args
const OUT = A.outDir
const STYLE = A.apiPlanReadme
const PATHS = `
Inputs (read in this order): the app spec ${A.appSpec} (all sections; section 13 is the task breakdown you must follow), the API spec ${A.apiSpec} (sections 7, 8, 9, 11 for every path, field and error code), the delivery spec ${A.deliverySpec} section 7 (app test automation contract), and the API plan README ${STYLE} as the model for structure and density (header block, Global Constraints, Conventions, File structure, Task index, Shared interfaces, Test harness interface).
`
const README_SCHEMA = { type: 'object', properties: { path: { type: 'string' }, tasks: { type: 'array', items: { type: 'object', properties: { n: { type: 'integer' }, slug: { type: 'string' }, title: { type: 'string' } }, required: ['n', 'slug', 'title'] } } }, required: ['path', 'tasks'] }
const TASK_SCHEMA = { type: 'object', properties: { path: { type: 'string' }, files_created: { type: 'array', items: { type: 'string' } }, gate: { type: 'string' } }, required: ['path', 'files_created', 'gate'] }
const CRIT_SCHEMA = { type: 'object', properties: { path: { type: 'string' }, blocking: { type: 'array', items: { type: 'string' } }, minor_count: { type: 'integer' } }, required: ['path', 'blocking', 'minor_count'] }

phase('README')
const readme = await agent(`
You are writing the README of the implementation plan for the taldro mobile app (Kotlin Multiplatform + Compose Multiplatform, Android first). ${PATHS}
Write ${OUT}/README.md with exactly these parts, modelled on the API plan README: the mandated header block ("> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development ..."), Goal, Architecture (3 sentences), Tech Stack with exact versions from spec section 2, Spec paths, Global Constraints (copied from the spec's binding rules: application ids, min SDK, generated client rule, testTag rules, seams, no offline sync, Maestro id-only selection, and the delivery spec section 7 items), Conventions for every task (commits with scope app, one PR per task, TDD with commonTest/JVM tests, how to run the emulator runner, how the generated client is regenerated and checked, what needs the staging API vs a local compose API), File structure (every file the plan creates, with its responsibility, taken from spec section 8), Task index (one row per spec section 13 task, in order, with a slug like 01-gradle-skeleton and the gate that closes it), Shared interfaces (exact Kotlin signatures for everything more than one task touches: TagScanner, CodeScanner, Haptics, TokenStore, Session and SessionCommand, ScanPipeline, ScanResolver, Resolution, Tape and TapeRow, JobRef and JobController, the repositories, the caches, the navigation routes, the debug injector contract, the testTag catalogue), and Test harness interface (the fakes used in commonTest: FakeApi, FakeTagScanner, FakeHaptics, FakeClock, and the Maestro/runner env variables). Every signature must match the spec verbatim; where the spec leaves a type unnamed, name it here so the task files agree. Do not spawn subagents. Return the path and the task list (n, slug, title).
`, { label: 'write:readme', phase: 'README', schema: README_SCHEMA })
if (!readme) return { status: 'README_LOST' }
log(`README written with ${readme.tasks.length} tasks`)

phase('Tasks')
const taskPrompt = (t) => `
You are writing task ${t.n} of the taldro app implementation plan: "${t.title}". ${PATHS}
Also read the plan README ${readme.path} in full: its Global Constraints, Shared interfaces and Test harness interface bind you; use those names and signatures verbatim.
Write ${OUT}/${String(t.n).padStart(2, '0')}-${t.slug}.md in the exact format of the API plan's task files (see ${A.apiTaskExample} as the model): a "# Task N: title" heading, a **Files:** block (Create/Modify/Test with exact paths), an **Interfaces:** block (Consumes / Produces with exact signatures), then checkbox steps. Every step is concrete: complete Kotlin/Gradle/Maestro code in fenced blocks (no "...", no TODO, no "similar to task N", no "add appropriate handling"), the exact commands to run (Gradle tasks with --no-daemon, adb, maestro), and the expected output. TDD: write the failing test first (commonTest with kotlin.test for shared logic, Robolectric or instrumented only where the spec says), run it to see it fail, implement, run it to see it pass, commit with a conventional message with scope app. The task ends with the gate named in the README's task index, executed. Scope discipline: implement only what spec section 13 assigns to this task; if your task depends on a file a later task creates, the README is wrong — say so in a final "## Plan defects found" section instead of inventing it. Do not spawn subagents. Return the path, the files the task creates, and its gate in one line.
`
const critiquePrompt = (t, taskPath) => `
You are a fresh-context critic of one task file of the taldro app implementation plan: ${taskPath} (task ${t.n}, "${t.title}"). Read the plan README ${readme.path} first, then the task file, then the app spec ${A.appSpec} sections the task cites, then the API spec ${A.apiSpec} sections 7 and 8 for any endpoint or field the task uses.
Check: placeholders or vagueness (any step an executor could not do without guessing; every code block complete; commands and expected output present); signature drift against the README's Shared interfaces and Test harness interface (exact names, parameters, return types, package paths); spec fidelity (states, testTags, screens, endpoints, fields, status codes match the spec; nothing invented the API cannot do); dependency order (the task uses nothing a later task creates); TDD structure present with a real failing test; the gate matches the README's task index. Write findings with severities (Blocking = must fix before execution; Minor) to ${OUT}/critique-${String(t.n).padStart(2, '0')}.md. Do not fix anything, do not spawn subagents. Return the path, the Blocking findings as one-line strings, and the Minor count.
`
const fixPrompt = (t, taskPath, findings) => `
You are revising task ${t.n} ("${t.title}") of the taldro app implementation plan at ${taskPath}. Read the plan README ${readme.path}, the task file, and the app spec ${A.appSpec} sections it cites. Fix every finding below in place, keeping the file's format; do not change anything else.
${findings.map((f, i) => `${i + 1}. ${f}`).join('\n')}
Do not spawn subagents. Return the path, the files the task creates, and its gate.
`
const results = await pipeline(
  readme.tasks,
  t => agent(taskPrompt(t), { label: `write:task-${t.n}`, phase: 'Tasks', schema: TASK_SCHEMA }).then(w => ({ t, w })),
  ({ t, w }) => w ? agent(critiquePrompt(t, w.path), { model: 'opus', label: `critique:task-${t.n}`, phase: 'Tasks', schema: CRIT_SCHEMA }).then(c => ({ t, w, c })) : { t, w: null, c: null },
  ({ t, w, c }) => (w && c && c.blocking.length) ? agent(fixPrompt(t, w.path, c.blocking), { label: `fix:task-${t.n}`, phase: 'Tasks', schema: TASK_SCHEMA }).then(f => ({ t, path: w.path, blocking: c.blocking.length, minor: c.minor_count, fixed: !!f })) : { t, path: w ? w.path : null, blocking: c ? c.blocking.length : -1, minor: c ? c.minor_count : -1, fixed: false },
)
const done = results.filter(Boolean)
log(`tasks: ${done.length} written; ${done.filter(r => r.blocking > 0).length} had blocking findings and were fixed`)

phase('Consistency')
const consistency = await agent(`
You are the whole-plan consistency critic for the taldro app implementation plan in ${OUT}/ (README.md and the task files 01-…md). Read the README, then every task file in order. Find cross-task defects only: a name, signature, package, route, testTag, env variable or file path that one task produces and another consumes differently; a task that uses something no earlier task creates; two tasks creating the same file; gates that reference later tasks; global constraints violated by any task; the task count and order differing from the README index. Fix each defect in place in the task files (and README if the README is the one that is wrong), preferring the README's Shared interfaces as the source of truth. Write a report of what you changed to ${OUT}/consistency-report.md. Do not spawn subagents. Return the report path, the count of fixes, and any defect you could not fix as one-line strings in blocking.
`, { label: 'consistency', phase: 'Consistency', schema: { type: 'object', properties: { path: { type: 'string' }, fixes: { type: 'integer' }, blocking: { type: 'array', items: { type: 'string' } } }, required: ['path', 'fixes', 'blocking'] } })
return { readme: readme.path, tasks: done, consistency }
