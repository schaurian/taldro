// The nightly Stryker job opens its issue when scripts/stryker-survivors.mjs prints anything and
// CLOSES it when it prints nothing, so a filter that drops a status it should keep is not a cosmetic
// bug: it silently turns a night with survivors into "all clear".
import { spawnSync } from 'node:child_process'
import { mkdtempSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

import { describe, expect, it } from 'vitest'

import { nothingScored, survivors, totals } from '../scripts/stryker-survivors.mjs'

const script = fileURLToPath(new URL('../scripts/stryker-survivors.mjs', import.meta.url))

const at = (line: number, column: number) => ({
  start: { line, column },
  end: { line, column: column + 1 },
})

const report = {
  files: {
    'src/lib/format.ts': {
      mutants: [
        {
          mutatorName: 'ConditionalExpression',
          replacement: 'true',
          status: 'Survived',
          location: at(12, 5),
        },
        {
          mutatorName: 'BlockStatement',
          replacement: '{\n  }',
          status: 'NoCoverage',
          location: at(3, 20),
        },
        {
          mutatorName: 'EqualityOperator',
          replacement: 'a !== b',
          status: 'Killed',
          location: at(4, 1),
        },
        { mutatorName: 'StringLiteral', replacement: '""', status: 'Timeout', location: at(5, 1) },
        {
          mutatorName: 'ArrayDeclaration',
          replacement: '[]',
          status: 'CompileError',
          location: at(6, 1),
        },
        { mutatorName: 'StringLiteral', replacement: '""', status: 'Ignored', location: at(7, 1) },
      ],
    },
  },
}

describe('stryker survivors', () => {
  it('lists survived and uncovered mutants, never caught or unscored ones', () => {
    expect(survivors(report)).toEqual([
      'ui/web/src/lib/format.ts:3:20 BlockStatement -> { } (no test runs it)',
      'ui/web/src/lib/format.ts:12:5 ConditionalExpression -> true',
    ])
  })

  it('makes an absolute path relative to the web root', () => {
    const absolute = { files: { '/w/ui/web/src/a.ts': report.files['src/lib/format.ts'] } }
    expect(survivors(absolute, '/w/ui/web')[0]).toBe(
      'ui/web/src/a.ts:3:20 BlockStatement -> { } (no test runs it)',
    )
  })

  it('scores caught over caught plus surviving, as Stryker does', () => {
    expect(totals([report])).toEqual({
      files: 1,
      mutants: 6,
      caught: 2,
      surviving: 2,
      other: 2,
      score: 50,
    })
  })

  it('has nothing to say about an empty report', () => {
    expect(survivors({ files: {} })).toEqual([])
    expect(totals([])).toMatchObject({ mutants: 0, score: null })
  })

  // Run 48520193024: a file whose dry run timed out left no report, and a night where nothing
  // finished must go red rather than print no survivors and close the issue.
  it('cannot vouch for a night with no report at all', () => {
    expect(nothingScored([])).toMatch(/no Stryker report/)
  })

  it('cannot vouch for mutants that all failed to compile or run', () => {
    const broken = {
      files: {
        'src/a.ts': {
          mutants: [
            { mutatorName: 'X', replacement: 'y', status: 'CompileError', location: at(1, 1) },
            { mutatorName: 'X', replacement: 'y', status: 'Ignored', location: at(2, 1) },
          ],
        },
      },
    }
    expect(nothingScored([broken])).toBe('no mutant was scored: all 2 were CompileError')
  })

  it('vouches for a scored night, and for a file with only ignored or no mutants', () => {
    expect(nothingScored([report])).toBeNull()
    const quiet = {
      files: {
        'src/copy.ts': {
          mutants: [{ mutatorName: 'X', replacement: 'y', status: 'Ignored', location: at(1, 1) }],
        },
        'src/types.ts': { mutants: [] },
      },
    }
    expect(nothingScored([quiet])).toBeNull()
  })

  it('exits 3 from the command line when there is nothing to vouch for, 0 otherwise', () => {
    const none = spawnSync(process.execPath, [script], { encoding: 'utf8' })
    expect(none.stderr).toMatch(/no Stryker report/)
    expect(none.status).toBe(3)
    const file = join(mkdtempSync(join(tmpdir(), 'stryker-')), 'mutation.json')
    writeFileSync(file, JSON.stringify(report))
    const scored = spawnSync(process.execPath, [script, file], { encoding: 'utf8' })
    expect(scored.stderr).toMatch(/score 50\.0%/)
    expect(scored.status).toBe(0)
  })
})
