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

function invalid(detail?: unknown): ApiError {
  return new ApiError({ status: 422, code: 'validation_failed', message: 'x', detail })
}

describe('whenAgain', () => {
  // Nightly #196: `seconds <= 0` -> `< 0` read "in 0 seconds"; `||` -> `&&` dropped both guards.
  it('says "shortly" for nothing, zero and less, and counts whole seconds otherwise', () => {
    expect(copy.whenAgain(null)).toBe('shortly')
    expect(copy.whenAgain(0)).toBe('shortly')
    expect(copy.whenAgain(-2)).toBe('shortly')
    expect(copy.whenAgain(1)).toBe('in 1 second')
    expect(copy.whenAgain(7)).toBe('in 7 seconds')
  })
})

describe('importFailure on a 422', () => {
  // Nightly #196: `first?.field` -> `first.field`, and `first !== undefined` -> `true`, threw on a
  // 422 that carried no field at all.
  it('reads a 422 with no field as "not an export", and names any other field as damage', () => {
    const tail = ` ${copy.NOTHING_KEPT}`
    expect(copy.importFailure(invalid())).toBe(copy.NOT_AN_EXPORT + tail)
    expect(copy.importFailure(invalid([{ field: 'format', message: 'm' }]))).toBe(
      copy.NOT_AN_EXPORT + tail,
    )
    expect(copy.importFailure(invalid([{ field: 'version', message: 'm' }]))).toBe(
      copy.TOO_NEW + tail,
    )
    expect(copy.importFailure(invalid([{ field: 'items.json', message: 'bad' }]))).toBe(
      copy.damaged('items.json: bad') + tail,
    )
  })

  // Nightly #196: `objectDetail()?.[...]` -> `objectDetail()[...]` threw on a 403 with no detail.
  it('reads a 403 with no detail as a plain failure', () => {
    expect(
      copy.importFailure(new ApiError({ status: 403, code: 'forbidden', message: 'x' })),
    ).toBe(`${copy.FAILED} ${copy.NOTHING_KEPT}`)
  })
})
