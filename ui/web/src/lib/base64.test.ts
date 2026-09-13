import { describe, expect, it } from 'vitest'

import { payloadOf } from './base64'

describe('payloadOf', () => {
  it('strips the data URL prefix', () => {
    expect(payloadOf('data:image/jpeg;base64,AAECAwQ=')).toBe('AAECAwQ=')
  })

  it('splits at the ;base64, marker, which here is the LAST comma and not the first', () => {
    // A base64 payload never contains a comma, but a media type parameter can, and on this URL
    // the parameter's comma comes first: splitting there would hand back `b;base64,QUJD`, which
    // is not base64 at all. The marker is what actually delimits the payload, so the marker is
    // what decides -- and on this input the marker IS the last comma, which is why naming this
    // case after the first comma described the opposite of what it asserts.
    expect(payloadOf('data:image/jpeg;name=a,b;base64,QUJD')).toBe('QUJD')
  })

  it('refuses a data URL that is not base64-encoded', () => {
    // readAsDataURL always produces base64 for a Blob, but a hand-built URL might not, and a
    // percent-encoded payload sent as base64 is a 400 the user cannot act on.
    expect(() => payloadOf('data:image/jpeg,%FF%D8%FF')).toThrow(/base64/i)
  })

  it('refuses a payload the marker split found inside the DATA rather than the metadata', () => {
    // The marker search runs over the whole string, so a plain-text data URL whose payload
    // happens to contain `;base64,` is split at the wrong place: the metadata ends at the first
    // comma and the real payload is `hello;base64,x`, yet the marker alone yields `x`. Checking
    // the split refuses it -- base64 has no group shorter than four characters.
    expect(() => payloadOf('data:text/plain,hello;base64,x')).toThrow(/base64/i)
  })

  it('refuses a payload that is not standard base64', () => {
    // URL-safe base64, whitespace and an empty payload all decode to something other than the
    // bytes the caller meant, and the API answers all three the same unactionable way.
    expect(() => payloadOf('data:image/jpeg;base64,AA-_')).toThrow(/base64/i)
    expect(() => payloadOf('data:image/jpeg;base64,QU JD')).toThrow(/base64/i)
    expect(() => payloadOf('data:image/jpeg;base64,')).toThrow(/base64/i)
    // Three `=` is one more than base64 can ever need, so the group is malformed.
    expect(() => payloadOf('data:image/jpeg;base64,A===')).toThrow(/base64/i)
  })

  it('refuses anything that is not a data URL', () => {
    expect(() => payloadOf('blob:http://x/y')).toThrow()
  })
})
