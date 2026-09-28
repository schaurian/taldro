// The nightly Stryker job opens its issue when scripts/stryker-survivors.mjs prints anything and
// CLOSES it when it prints nothing, so a filter that drops a status it should keep is not a cosmetic
// bug: it silently turns a night with survivors into "all clear".
import { describe, expect, it } from 'vitest'

import { survivors, totals } from '../scripts/stryker-survivors.mjs'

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
})
