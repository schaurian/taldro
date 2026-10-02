import { useSyncExternalStore } from 'react'

import type { PrintJob } from '@/api/types'

import { labelSent, notPrinted, reasonWords, waitingFor } from './printCopy'

/**
 * The note an item shows after it was saved with **Print label** on (#420, decided question 24):
 * in memory only -- never page storage -- keyed by item id. A reload forgets it; the printer's
 * settings page still lists the job.
 */
export const WAITING_AFTER_MS = 60_000

export interface PrintNote {
  job: string
  printer: string
  /** `Date.now()` when the print was answered. */
  sentAt: number
  /** The printer the job went to, so **Print again** asks the same one after a refusal too. */
  printerId?: string | undefined
  /** The words of a refused print (no job was made); the note then says them with Print again. */
  refused?: string
}

const notes = new Map<string, PrintNote>()
const listeners = new Set<() => void>()

function emit(): void {
  for (const l of [...listeners]) l()
}

export function setNote(item: string, note: PrintNote): void {
  notes.set(item, note)
  emit()
}

export function clearNote(item: string): void {
  if (notes.delete(item)) emit()
}

export function useNote(item: string): PrintNote | null {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l)
      return () => {
        listeners.delete(l)
      }
    },
    () => notes.get(item) ?? null,
    () => null,
  )
}

export type NoteView = { kind: 'sent' | 'waiting' | 'failed'; text: string } | null

/** What the note says now, or `null` once there is nothing to say. */
export function noteView(note: PrintNote, job: PrintJob | undefined, now: number): NoteView {
  if (note.refused !== undefined) return { kind: 'failed', text: note.refused }
  const state = job?.state ?? 'waiting'
  if (state === 'printed' || state === 'cancelled') return null
  if (state === 'failed') return { kind: 'failed', text: notPrinted(reasonWords(job?.reason)) }
  if (now - note.sentAt >= WAITING_AFTER_MS)
    return { kind: 'waiting', text: waitingFor(note.printer) }
  return { kind: 'sent', text: labelSent(note.printer) }
}
