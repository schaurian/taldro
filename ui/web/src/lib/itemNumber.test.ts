import { describe, expect, it } from 'vitest'

import { COUNTER_EXHAUSTED, counterNumber } from './itemNumber'

describe('counterNumber', () => {
  it('renders the counter the way the API does', () => {
    // `{:03}-{:03}` of `n / 1000` and `n % 1000` (API spec section 9). Both halves are padded,
    // which is the whole reason a list sorted by number as TEXT is sorted by number.
    expect(counterNumber(0)).toBe('000-000')
    expect(counterNumber(42)).toBe('000-042')
    expect(counterNumber(999)).toBe('000-999')
    expect(counterNumber(1000)).toBe('001-000')
    expect(counterNumber(1042)).toBe('001-042')
    expect(counterNumber(999_999)).toBe('999-999')
  })

  it('has no number for the counter’s end, or for anything below its start', () => {
    // 1 000 000 is "every number is used", not a number: `1000-000` would name something no
    // inventory can hold, and a settings screen that printed it would offer a value the API
    // refuses to hand out. The screens say it in words instead.
    expect(counterNumber(COUNTER_EXHAUSTED)).toBeNull()
    expect(counterNumber(COUNTER_EXHAUSTED + 1)).toBeNull()
    expect(counterNumber(-1)).toBeNull()
    expect(counterNumber(Number.NaN)).toBeNull()
  })
})
