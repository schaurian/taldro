import { beforeEach, describe, expect, it, vi } from 'vitest'

import { clearPending, readPending, writePending } from '@/routes/inventories/pendingPhotos'
import type { PendingPhotos } from '@/routes/inventories/pendingPhotos'
import { A, EXPORTED_AT, SOURCE_INVENTORY } from '../../../test/exportFixture'

const RECORD: PendingPhotos = {
  user: 'owner',
  inventory: 'inv-new',
  source: { inventory: SOURCE_INVENTORY, exportedAt: EXPORTED_AT },
  ids: { [A]: 'item-a' },
}

describe('pendingPhotos', () => {
  beforeEach(() => window.localStorage.clear())

  /** MUST-RUN (W3). One slot per browser, and it is one person's. */
  it('a record is only ever read back for the person who wrote it', () => {
    expect(writePending(RECORD)).toBe(true)
    expect(readPending('owner')).toEqual(RECORD)
    expect(readPending('someone-else')).toBeNull()
  })

  it("clearing for someone else leaves the owner's record where it is", () => {
    writePending(RECORD)
    clearPending('someone-else')
    expect(readPending('owner')).toEqual(RECORD)
    clearPending('owner')
    expect(readPending('owner')).toBeNull()
  })

  it('a record that is not one is ignored rather than trusted', () => {
    window.localStorage.setItem('taldro.importPhotos.v1', '{"user":"owner","ids":[1]}')
    expect(readPending('owner')).toBeNull()
    window.localStorage.setItem('taldro.importPhotos.v1', 'not json')
    expect(readPending('owner')).toBeNull()
  })

  it('a browser that refuses storage costs the later resume, never the run', () => {
    const refuse = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('full', 'QuotaExceededError')
    })
    expect(writePending(RECORD)).toBe(false)
    refuse.mockRestore()
  })
})
