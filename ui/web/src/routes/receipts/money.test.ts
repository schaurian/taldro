import { describe, expect, it } from 'vitest'

import { formatMoney, minorToText, textToMinor } from '@/routes/receipts/money'

describe('textToMinor', () => {
  /** Money: a German "89,99" is 8999 cents, not 899 900. */
  it.each([
    ['89,99', 'EUR', 8999],
    ['89.99', 'EUR', 8999],
    ['89', 'EUR', 8900],
    ['12,5', 'EUR', 1250],
    ['1.299,00', 'EUR', 129900],
    ['1,299.00', 'USD', 129900],
    ['1 299,00', 'EUR', 129900],
    ['1500', 'JPY', 1500],
    ['1.500', 'JPY', 1500],
  ])('%s %s is %i', (text, currency, minor) => {
    expect(textToMinor(text, currency)).toBe(minor)
  })

  it('is null when empty and undefined when not an amount', () => {
    expect(textToMinor('  ', 'EUR')).toBeNull()
    expect(textToMinor('zwölf', 'EUR')).toBeUndefined()
    expect(textToMinor('-3', 'EUR')).toBeUndefined()
    expect(textToMinor('999999999999', 'EUR')).toBeUndefined()
  })
})

describe('minorToText and formatMoney', () => {
  it('round-trips', () => {
    expect(minorToText(8999, 'EUR')).toBe('89.99')
    expect(minorToText(5, 'EUR')).toBe('0.05')
    expect(minorToText(-6750, 'EUR')).toBe('-67.50')
    expect(minorToText(1500, 'JPY')).toBe('1500')
    expect(minorToText(null, 'EUR')).toBe('')
    expect(textToMinor(minorToText(8999, 'EUR'), 'EUR')).toBe(8999)
    expect(formatMoney(15847, 'EUR')).toBe('158.47 EUR')
  })
})
