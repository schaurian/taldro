import { describe, expect, it } from 'vitest'

import { ApiError } from '@/api/errors'
import { importFailure } from '@/routes/inventories/importCopy'

function forbidden(detail: Record<string, unknown>): ApiError {
  return new ApiError({ status: 403, code: 'forbidden', message: 'x', detail })
}

describe('importFailure and the plan', () => {
  /**
   * An import is refused for what it would ADD (API decided question 16), so it says how much
   * that is and how much room there is -- and keeps the import's own promise that nothing was
   * created.
   * Mutation: leave the `forbidden` branch as it was -> the sentence reads "The import did not
   * finish. …".
   */
  it('says how much the archive would add and how much room the plan has', () => {
    expect(
      importFailure(
        forbidden({ reason: 'plan_items_exceeded', limit: 2000, used: 1500, adding: 600 }),
      ),
    ).toBe(
      'This archive holds 600 items, and your plan allows 2 000 with 1 500 already in use. Nothing was created — an import is all or nothing.',
    )
  })

  it('keeps the server’s own cap and a read-only token as they were', () => {
    expect(
      importFailure(forbidden({ reason: 'plan_item_limit', limit: 50000, items: 60000 })),
    ).toBe(
      'That export has more items than this server allows in one inventory. Nothing was created — an import is all or nothing.',
    )
    expect(importFailure(forbidden({ reason: 'token_read_only' }))).toBe(
      'The import did not finish. Nothing was created — an import is all or nothing.',
    )
  })
})
