// Survivors out of StrykerJS JSON reports, for the nightly's issue.
//
//   node scripts/stryker-survivors.mjs REPORT.json...
//
// Prints one line per surviving mutant to stdout -- `ui/web/<file>:<line>:<column> <mutator> <replacement>`,
// sorted -- and the totals to stderr. Nothing on stdout means nothing survived, which is how the
// workflow decides between opening the issue and closing it. "Survived" and "NoCoverage" both count:
// a mutant no test even runs is a line nothing tests, the same finding as one the tests run and miss.
// Timeouts count as caught, as Stryker's own score does.

import { readFileSync } from 'node:fs'
import { isAbsolute, relative } from 'node:path'
import { fileURLToPath } from 'node:url'

export const SURVIVING = new Set(['Survived', 'NoCoverage'])
const CAUGHT = new Set(['Killed', 'Timeout'])

/** Every surviving mutant in one report, as sorted lines. */
export function survivors(report, root = process.cwd()) {
  const lines = []
  for (const [path, file] of Object.entries(report.files ?? {})) {
    const rel = isAbsolute(path) ? relative(root, path) : path
    for (const mutant of file.mutants ?? []) {
      if (!SURVIVING.has(mutant.status)) continue
      const { line, column } = mutant.location.start
      const replacement = (mutant.replacement ?? '').replace(/\s+/g, ' ').trim()
      const shown = replacement.length > 80 ? `${replacement.slice(0, 77)}...` : replacement
      const status = mutant.status === 'NoCoverage' ? ' (no test runs it)' : ''
      lines.push(`ui/web/${rel}:${line}:${column} ${mutant.mutatorName} -> ${shown}${status}`)
    }
  }
  return lines.sort((a, b) => a.localeCompare(b, 'en', { numeric: true }))
}

/** Counts across reports, and the mutation score as Stryker computes it over covered + uncovered. */
export function totals(reports) {
  const count = { files: 0, mutants: 0, caught: 0, surviving: 0, other: 0 }
  for (const report of reports) {
    for (const file of Object.values(report.files ?? {})) {
      count.files += 1
      for (const mutant of file.mutants ?? []) {
        count.mutants += 1
        if (CAUGHT.has(mutant.status)) count.caught += 1
        else if (SURVIVING.has(mutant.status)) count.surviving += 1
        else count.other += 1
      }
    }
  }
  const scored = count.caught + count.surviving
  count.score = scored === 0 ? null : (100 * count.caught) / scored
  return count
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const reports = process.argv.slice(2).map((p) => JSON.parse(readFileSync(p, 'utf8')))
  for (const line of reports.flatMap((r) => survivors(r))) console.log(line)
  const t = totals(reports)
  const score = t.score === null ? 'n/a' : `${t.score.toFixed(1)}%`
  console.error(
    `files ${t.files}, mutants ${t.mutants}, caught ${t.caught}, surviving ${t.surviving}, ` +
      `not scored ${t.other}, score ${score}`,
  )
}
