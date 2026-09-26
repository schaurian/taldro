import { describe, expect, it } from 'vitest'

import {
  CONTROL,
  EMPTY,
  MAX_LENGTH,
  TOO_LONG,
  UNUSABLE,
  isTaldroLink,
  normaliseCodePayload,
} from './codePayload'

/**
 * The same table as `app/shared/src/commonTest/kotlin/com/taldro/app/scan/CodePayloadTest.kt`, case for case
 * and sentence for sentence: a printed label has to behave the same whichever client read it.
 */
function tag(raw: string): string {
  const r = normaliseCodePayload(raw)
  return 'tag' in r ? r.tag : `REFUSED:${r.refused}`
}

describe('normaliseCodePayload', () => {
  it('turns a taldro link into its tag, with or without a trailing slash', () => {
    expect(tag('https://ui.taldro.com/t/tt-abcdefghijklmn23')).toBe('tt-abcdefghijklmn23')
    expect(tag('https://ui.taldro.com/t/tt-abcdefghijklmn23/')).toBe('tt-abcdefghijklmn23')
    expect(tag('  http://taldro.lan:8091/t/tt-abcdefghijklmn23  ')).toBe('tt-abcdefghijklmn23')
  })

  it('leaves any other url whole', () => {
    expect(tag('https://example.com/p/123')).toBe('https://example.com/p/123')
    // /t/ with something that is not a generated tag is somebody else's short link, not ours.
    expect(tag('https://t.co/t/abc')).toBe('https://t.co/t/abc')
  })

  it('keeps a product barcode as its digits and trims whitespace', () => {
    expect(tag('4006381333931')).toBe('4006381333931')
    expect(tag('\n4006381333931\t')).toBe('4006381333931')
  })

  it('refuses a payload that cannot be a tag with the sentence that names the rule', () => {
    expect(tag('   ')).toBe(`REFUSED:${EMPTY}`)
    expect(tag('x'.repeat(MAX_LENGTH + 1))).toBe(`REFUSED:${TOO_LONG}`)
    expect(tag('shelf')).toBe(`REFUSED:${CONTROL}`)
  })

  it('refuses a C1 control as the API does, not only C0 and DEL', () => {
    // U+0085 NEXT LINE: Rust's `char::is_control` is true for it, and JS's `trim` does not strip it.
    // The same case as `TagHygieneTest.kt`.
    expect(tag('shelf\u0085b')).toBe(`REFUSED:${CONTROL}`)
    expect(tag('\u0085')).toBe(`REFUSED:${CONTROL}`)
  })

  it('needs the whole tag part to be a generated tag, not just its start', () => {
    // `tt-` + 16 base32 characters and then more is not a label of ours: the link is left whole.
    const junk = 'https://x/t/tt-abcdefghijklmn23junk'
    expect(tag(junk)).toBe(junk)
    expect(isTaldroLink(junk)).toBe(false)
  })

  it('counts unicode scalars, not utf-16 units', () => {
    // 128 emoji is 256 UTF-16 units and exactly the API's limit.
    expect(tag('🙂'.repeat(MAX_LENGTH))).toBe('🙂'.repeat(MAX_LENGTH))
    expect(tag('🙂'.repeat(MAX_LENGTH + 1))).toBe(`REFUSED:${TOO_LONG}`)
  })

  it('has one unusable code: a taldro link with no tag after it', () => {
    expect(tag('https://ui.taldro.com/t/')).toBe(`REFUSED:${UNUSABLE}`)
  })

  it('recognises a label by the shape of its tag and not by its origin', () => {
    expect(isTaldroLink('https://whatever.example/t/tt-abcdefghijklmn23')).toBe(true)
    expect(isTaldroLink('  https://ui.taldro.com/t/tt-abcdefghijklmn23/  ')).toBe(true)
    expect(isTaldroLink('https://t.co/t/abc')).toBe(false)
    expect(isTaldroLink('tt-abcdefghijklmn23')).toBe(false)
  })
})
