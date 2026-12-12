import { describe, expect, it } from 'vitest'

import * as copy from './printCopy'

describe('printCopy', () => {
  // Mutation (MW4): change one word of PRINT_SWITCH -> the first expectation fails.
  it('says exactly what the spec says', () => {
    expect(copy.PRINT_SWITCH).toBe('Print label')
    expect(copy.labelSent('Werkstatt')).toBe('Label sent to Werkstatt')
    expect(copy.waitingFor('Werkstatt')).toBe('Waiting for Werkstatt')
    expect(copy.notPrinted('out of labels')).toBe('Label not printed: out of labels')
    expect(copy.PRINT_AGAIN).toBe('Print again')
    expect(copy.sendTo('Werkstatt')).toBe('Send to Werkstatt')
    expect(copy.USE_PRINTER).toBe('Use this printer')
    expect(copy.TEST_PRINT).toBe('Test print')
    expect(copy.CANCEL).toBe('Cancel')
    expect(copy.CANCEL_ALL).toBe('Cancel all')
    expect(copy.REMOVE_AGENT).toBe('Remove agent')
    expect(copy.SHOW_NAME).toBe('Show name')
    expect(copy.LARGE).toBe('Large')
    expect(copy.ADD_PRINTER).toBe('Add printer')
    expect(copy.PRINTERS_TITLE).toBe('Printers')
  })

  it('writes the pairing command with or without the API address', () => {
    expect(copy.pairCommand('https://api.taldro.com', 'ABCD2345')).toBe(
      'taldro-print pair https://api.taldro.com ABCD2345',
    )
    expect(copy.pairCommand(null, 'ABCD2345')).toBe('taldro-print pair <api url> ABCD2345')
  })

  it('counts labels sent', () => {
    expect(copy.sentCount(1, 'Werkstatt')).toBe('1 label sent to Werkstatt')
    expect(copy.sentCount(3, 'Werkstatt')).toBe('3 labels sent to Werkstatt')
  })

  it('puts CUPS reasons into words and keeps the ones it does not know', () => {
    expect(copy.reasonWords('media-empty')).toBe('out of labels')
    expect(copy.reasonWords('offline')).toBe('the printer is offline')
    expect(copy.reasonWords('media_changed')).toBe('the labels kept changing')
    expect(copy.reasonWords('media_unknown')).toBe('nobody has said which labels are loaded')
    expect(copy.reasonWords('no_printer')).toBe('no printer is set up')
    expect(copy.reasonWords('toner-low')).toBe('toner-low')
    expect(copy.reasonWords(null)).toBe('unknown')
  })

  it('describes media and where it was read', () => {
    expect(copy.mediaLine({ width_mm: 62, length_mm: null, kind: 'continuous' }, 'printer')).toBe(
      '62 mm continuous, read from the printer',
    )
    expect(copy.mediaLine({ width_mm: 29, length_mm: 90, kind: 'die_cut' }, 'manual')).toBe(
      '29 × 90 mm, chosen here',
    )
  })

  it('lists the spec’s stocks', () => {
    expect(copy.STOCKS.map((s) => s.label)).toEqual([
      'Brother DK 62 mm continuous',
      'Brother DK 29 × 90 mm',
      'Brother DK 12 mm continuous',
      'Dymo 11354, 57 × 32 mm',
      'Dymo 99012, 36 × 89 mm',
      'Dymo 99014, 54 × 101 mm',
      '12 mm tape',
      '19 mm tape',
      '24 mm tape',
    ])
  })
})

/**
 * "No printers yet." keeps its full stop on every platform (design review r2): the apps split the
 * one sentence at ". " and keep the stop on the heading, so the web's heading has it too.
 * Mutation: drop the stop from `PRINTERS_EMPTY_TITLE` -> the first assertion fails.
 */
describe('the empty printers heading', () => {
  it('is a sentence with its full stop, and the line is that heading and its body', () => {
    expect(copy.PRINTERS_EMPTY_TITLE).toBe('No printers yet.')
    expect(copy.PRINTERS_EMPTY).toBe(`No printers yet. ${copy.PRINTERS_EMPTY_BODY}`)
  })
})
