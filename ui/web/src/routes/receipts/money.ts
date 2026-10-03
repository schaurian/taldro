/**
 * Amounts on screen and back (#377). The API carries minor units; a person types "89,99" or
 * "89.99". Two digits after the separator for every currency but the five the API names
 * (`receipt::minor_digits`), so a yen price is never a hundred times off.
 */

const ZERO_DIGIT = new Set(['JPY', 'KRW', 'ISK', 'CLP', 'VND'])

/** The currencies the purchase form offers, the inventory's own first when it has one. */
export const CURRENCIES = [
  'EUR',
  'USD',
  'GBP',
  'CHF',
  'SEK',
  'NOK',
  'DKK',
  'PLN',
  'CZK',
  'HUF',
  'CAD',
  'AUD',
  'JPY',
] as const

export function minorDigits(currency: string | null): number {
  return currency !== null && ZERO_DIGIT.has(currency) ? 0 : 2
}

/** `8999, 'EUR'` -> `"89.99"`: a plain number for an input, no symbol and no grouping. */
export function minorToText(minor: number | null, currency: string | null): string {
  if (minor === null) return ''
  const digits = minorDigits(currency)
  if (digits === 0) return String(minor)
  const sign = minor < 0 ? '-' : ''
  const abs = Math.abs(minor)
  return `${sign}${Math.floor(abs / 100)}.${String(abs % 100).padStart(2, '0')}`
}

/**
 * What a person typed, in minor units: `"89,99"`, `"89.99"`, `"89"`, `"1.299,00"`. The LAST `,`
 * or `.` followed by at most the currency's digits is the decimal mark, every other one is a
 * thousands mark. Empty is `null`; anything else that is not an amount is `undefined`.
 */
export function textToMinor(text: string, currency: string | null): number | null | undefined {
  const t = text.trim().replace(/[\s']/g, '')
  if (t === '') return null
  if (!/^\d[\d.,]*$/.test(t)) return undefined
  const digits = minorDigits(currency)
  const last = Math.max(t.lastIndexOf(','), t.lastIndexOf('.'))
  const tail = last === -1 ? '' : t.slice(last + 1)
  const decimal =
    last !== -1 && tail.length >= 1 && tail.length <= Math.max(digits, 0) && digits > 0
  const int = (decimal ? t.slice(0, last) : t).replace(/[.,]/g, '')
  const frac = decimal ? tail.padEnd(digits, '0') : ''.padEnd(digits, '0')
  if (int === '' && !decimal) return undefined
  const v = Number((int === '' ? '0' : int) + frac)
  return Number.isSafeInteger(v) && v <= 99_999_999_999 ? v : undefined
}

/** For reading: `8999, 'EUR'` -> `"89.99 EUR"`. */
export function formatMoney(minor: number | null, currency: string | null): string {
  if (minor === null) return ''
  return currency === null
    ? minorToText(minor, null)
    : `${minorToText(minor, currency)} ${currency}`
}
