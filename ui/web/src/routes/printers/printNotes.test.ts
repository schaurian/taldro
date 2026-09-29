import { describe, expect, it } from 'vitest'

import type { PrintJob } from '@/api/types'

import { WAITING_AFTER_MS, noteView } from './printNotes'

const note = { job: 'j1', printer: 'Werkstatt', sentAt: 1_000_000 }
const job = (over: Partial<PrintJob>): PrintJob => ({
  id: 'j1',
  printer_id: 'p1',
  printer_name: 'Werkstatt',
  item_id: 'i1',
  item_name: 'Drill',
  state: 'waiting',
  reason: null,
  created_at: '2026-09-28T10:00:00Z',
  sent_at: null,
  finished_at: null,
  ...over,
})

describe('noteView', () => {
  it('says the label was sent right after the save', () => {
    expect(noteView(note, undefined, note.sentAt)).toEqual({
      kind: 'sent',
      text: 'Label sent to Werkstatt',
    })
    expect(noteView(note, job({ state: 'sent' }), note.sentAt + 5_000)?.text).toBe(
      'Label sent to Werkstatt',
    )
  })

  // Mutation (MW5): WAITING_AFTER_MS = Infinity -> a minute later it still says "sent".
  it('says Waiting for after a minute', () => {
    expect(noteView(note, job({}), note.sentAt + WAITING_AFTER_MS)).toEqual({
      kind: 'waiting',
      text: 'Waiting for Werkstatt',
    })
    expect(WAITING_AFTER_MS).toBe(60_000)
  })

  it('says why a label was not printed', () => {
    expect(noteView(note, job({ state: 'failed', reason: 'media-empty' }), note.sentAt)).toEqual({
      kind: 'failed',
      text: 'Label not printed: out of labels',
    })
  })

  it('goes away once printed or cancelled', () => {
    expect(noteView(note, job({ state: 'printed' }), note.sentAt)).toBeNull()
    expect(noteView(note, job({ state: 'cancelled' }), note.sentAt)).toBeNull()
  })
})
