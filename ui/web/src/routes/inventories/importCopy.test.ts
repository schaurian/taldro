import { describe, expect, it } from 'vitest'

import { ApiError } from '@/api/errors'
import * as copy from '@/routes/inventories/importCopy'
import type { Reason, Tally } from '@/routes/inventories/photoLoop'

function tally(expected = 0, arrived = 0, missed: Partial<Record<Reason, number>> = {}): Tally {
  return {
    expected,
    arrived,
    missed: { trashed: 0, tooLarge: 0, unsupported: 0, unreadable: 0, gone: 0, ...missed },
  }
}

describe('importCopy', () => {
  it('says what an import made in one sentence, singular at one', () => {
    expect(copy.done('Home', 1, tally())).toBe('Imported Home: 1 item.')
    expect(copy.done('Home', 12, tally(1, 0))).toBe('Imported Home: 12 items, 0 of 1 photo.')
    expect(copy.done('Home', 3, tally(2, 2))).toBe('Imported Home: 3 items, 2 of 2 photos.')
  })

  it.each([
    [
      'trashed',
      '1 photo belongs to an item in the trash and was not brought across.',
      '2 photos belong to items in the trash and were not brought across.',
    ],
    [
      'tooLarge',
      '1 photo is larger than this server accepts.',
      '2 photos are larger than this server accepts.',
    ],
    [
      'unsupported',
      '1 photo is in a format this server does not store.',
      '2 photos are in a format this server does not store.',
    ],
    [
      'unreadable',
      '1 photo could not be read from the file.',
      '2 photos could not be read from the file.',
    ],
    [
      'gone',
      '1 photo was not uploaded because its item was deleted in the meantime.',
      '2 photos were not uploaded because their items were deleted in the meantime.',
    ],
  ] as const)('says why %s photographs did not arrive, one and many', (reason, one, two) => {
    expect(copy.missed(reason, 1)).toBe(one)
    expect(copy.missed(reason, 2)).toBe(two)
  })

  it('names only the reasons that happened, in a fixed order, after the first sentence', () => {
    expect(copy.summary('Home', 3, tally(2, 1, { gone: 1, trashed: 2 }))).toBe(
      'Imported Home: 3 items, 1 of 2 photos. 2 photos belong to items in the trash and were not brought across. 1 photo was not uploaded because its item was deleted in the meantime.',
    )
    expect(copy.summary('Home', 3, tally(2, 2))).toBe('Imported Home: 3 items, 2 of 2 photos.')
  })

  it('says every other line of the table exactly', () => {
    expect(copy.TOO_LARGE).toBe(
      'The items in that file come to more than this server takes in one import (12 MB).',
    )
    expect(copy.STAY).toBe('Leaving pauses the upload; you can continue later with the same file.')
    expect(copy.CONTINUE).toBe('Continue uploading photos')
    expect(copy.FORGET).toBe('Stop uploading photos')
    expect(copy.uploading(12, 340)).toBe('Uploading photos: 12 of 340.')
    expect(copy.paused(12, 340)).toBe(
      'The photo upload paused at 12 of 340: the connection dropped or the server was busy.',
    )
    expect(copy.pending('Home')).toBe(
      'Photos for Home are not all uploaded yet. Choose the file it was imported from to continue.',
    )
    expect(copy.wrongFile('Home')).toBe('That is not the file Home was imported from.')
    expect(copy.stoppedNoAccess('Home')).toBe(
      'The photo upload stopped: you can no longer change Home.',
    )
    expect(copy.stoppedGone('Home')).toBe(
      'The photo upload stopped: Home is gone, or you are no longer a member of it.',
    )
    expect(copy.openInventory('Home')).toBe('Open Home')
  })
})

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
      copy.importFailure(
        forbidden({ reason: 'plan_items_exceeded', limit: 2000, used: 1500, adding: 600 }),
      ),
    ).toBe(
      'This archive holds 600 items, and your plan allows 2 000 with 1 500 already in use. Nothing was created — an import is all or nothing.',
    )
  })

  it('keeps the server’s own cap and a read-only token as they were', () => {
    expect(
      copy.importFailure(forbidden({ reason: 'plan_item_limit', limit: 50000, items: 60000 })),
    ).toBe(
      'That export has more items than this server allows in one inventory. Nothing was created — an import is all or nothing.',
    )
    expect(copy.importFailure(forbidden({ reason: 'token_read_only' }))).toBe(
      'The import did not finish. Nothing was created — an import is all or nothing.',
    )
  })
})
