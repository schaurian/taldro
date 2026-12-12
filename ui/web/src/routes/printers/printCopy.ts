/**
 * THE wording table of label printing (#420), for BOTH clients. Android's `PrintCopy`
 * (`app/shared/src/commonMain/kotlin/com/taldro/app/print/PrintCopy.kt`) maps onto these ids one to
 * one and writes nothing of its own; `PrintCopyMappingTest.kt` asserts it. Decided question 32 of
 * docs/superpowers/plans/2026-09-28-label-printers.md is the source of every string here.
 */
import type { Media, MediaSource } from '@/api/types'

export const PRINT_SWITCH = 'Print label'
export const labelSent = (printer: string): string => `Label sent to ${printer}`
export const waitingFor = (printer: string): string => `Waiting for ${printer}`
export const notPrinted = (reason: string): string => `Label not printed: ${reason}`
export const PRINT_AGAIN = 'Print again'
export const sendTo = (printer: string): string => `Send to ${printer}`
export const sentCount = (n: number, printer: string): string =>
  n === 1 ? `1 label sent to ${printer}` : `${n} labels sent to ${printer}`

export const PRINTERS_TITLE = 'Printers'
/** The overview tile's line: `PrintersCopy.HUB_SENTENCE` on the apps' hub. */
export const PRINTERS_HUB_SENTENCE = 'Label printers, their settings and the labels waiting.'
/**
 * The empty state's heading and its line: the apps' `EmptyState` splits `PRINTERS_EMPTY` the same way, and
 * the heading keeps its full stop there, so it does here too (design review r2).
 */
export const PRINTERS_EMPTY_TITLE = 'No printers yet.'
export const PRINTERS_EMPTY_BODY =
  'taldro-print, a small program on a computer next to the printer, fetches the labels and prints them.'
export const PRINTERS_EMPTY = `${PRINTERS_EMPTY_TITLE} ${PRINTERS_EMPTY_BODY}`
export const ADD_PRINTER = 'Add printer'
export const PAIRING_TITLE = 'Pairing code'
export const PAIRING_HELP =
  'Run this on the computer the printer is connected to. The code works once, for 10 minutes.'
export const pairCommand = (apiUrl: string | null | undefined, code: string): string =>
  `taldro-print pair ${apiUrl ?? '<api url>'} ${code}`
export const PAIRING_NO_URL = 'Replace <api url> with the address the taldro app uses.'
export const USE_PRINTER = 'Use this printer'
export const REMOVE_PRINTER = 'Remove printer'
export const REMOVE_AGENT = 'Remove agent'
export const DEFAULT_BADGE = 'Default'
export const MAKE_DEFAULT = 'Make default'
export const ONLINE = 'Online'
export const OFFLINE = 'Offline'
export const TEST_PRINT = 'Test print'
export const CONTENT_LABEL = 'On the label'
export const CONTENT_QR_AND_NUMBER = 'QR code and number'
export const CONTENT_QR_ONLY = 'QR code only'
export const CONTENT_NUMBER_ONLY = 'Number only'
export const SHOW_NAME = 'Show name'
export const LARGE = 'Large'
export const MEDIA_LABEL = 'Loaded labels'
export const MEDIA_QUESTION = 'Which labels are loaded?'
export const MEDIA_OTHER = 'Other size'
export const SOURCE_PRINTER = 'read from the printer'
export const SOURCE_CUPS = 'set on that computer'
export const SOURCE_MANUAL = 'chosen here'
export const TOO_SMALL =
  'These labels are too small for a readable QR code. Choose Number only, or load larger labels.'
export const WAITING_JOBS = 'Waiting labels'
export const CANCEL = 'Cancel'
export const CANCEL_ALL = 'Cancel all'
export const QUEUE_FULL =
  '500 labels are already waiting for this printer. Cancel some, or bring the printer back online.'
export const SETUP_ON_WEB = 'Printers are set up in taldro on the web.'
export const OPEN_ON_WEB = 'Open printer settings'

const SOURCES: Record<MediaSource, string> = {
  printer: SOURCE_PRINTER,
  cups: SOURCE_CUPS,
  manual: SOURCE_MANUAL,
}

/** `62 mm continuous, read from the printer` / `29 × 90 mm, chosen here`. */
export function mediaLine(media: Media, source: MediaSource): string {
  const size =
    media.length_mm === null || media.length_mm === undefined
      ? `${media.width_mm} mm continuous`
      : `${media.width_mm} × ${media.length_mm} mm`
  return `${size}, ${SOURCES[source]}`
}

const REASONS: Record<string, string> = {
  'media-empty': 'out of labels',
  'media-jam': 'labels jammed',
  'cover-open': 'the cover is open',
  offline: 'the printer is offline',
  media_changed: 'the labels kept changing',
  label_too_small: 'the labels are too small',
  media_unknown: 'nobody has said which labels are loaded',
  no_printer: 'no printer is set up',
}

/**
 * A refused print in words (no job was made): the queue ceiling, else `Label not printed: <reason>`
 * from the table -- `unknown` without a reason, never the server's own message. Android's
 * `AutoPrint.refusal` says the same.
 */
export function refusal(reason: string | null | undefined): string {
  return reason === 'print_queue_full' ? QUEUE_FULL : notPrinted(reasonWords(reason))
}

/** A CUPS reason (without its severity) or a server reason, in words; unknown ones as they are. */
export function reasonWords(reason: string | null | undefined): string {
  if (reason === null || reason === undefined || reason === '') return 'unknown'
  return REASONS[reason] ?? reason
}

export interface Stock {
  id: string
  label: string
  media: Media
}

const roll = (w: number): Media => ({ width_mm: w, length_mm: null, kind: 'continuous' })
const die = (w: number, l: number): Media => ({ width_mm: w, length_mm: l, kind: 'die_cut' })

/** The spec's list for a printer that cannot say what is loaded (*Automatic label fit*, 3). */
export const STOCKS: readonly Stock[] = [
  { id: 'dk-62', label: 'Brother DK 62 mm continuous', media: roll(62) },
  { id: 'dk-29x90', label: 'Brother DK 29 × 90 mm', media: die(29, 90) },
  { id: 'dk-12', label: 'Brother DK 12 mm continuous', media: roll(12) },
  { id: 'dymo-11354', label: 'Dymo 11354, 57 × 32 mm', media: die(57, 32) },
  { id: 'dymo-99012', label: 'Dymo 99012, 36 × 89 mm', media: die(36, 89) },
  { id: 'dymo-99014', label: 'Dymo 99014, 54 × 101 mm', media: die(54, 101) },
  { id: 'tape-12', label: '12 mm tape', media: roll(12) },
  { id: 'tape-19', label: '19 mm tape', media: roll(19) },
  { id: 'tape-24', label: '24 mm tape', media: roll(24) },
]

/** Every sentence this feature can put on screen, for the naming test. */
export const PRINT_WORDS: readonly string[] = [
  PRINT_SWITCH,
  PRINT_AGAIN,
  PRINTERS_TITLE,
  PRINTERS_HUB_SENTENCE,
  PRINTERS_EMPTY,
  ADD_PRINTER,
  PAIRING_TITLE,
  PAIRING_HELP,
  PAIRING_NO_URL,
  USE_PRINTER,
  REMOVE_PRINTER,
  REMOVE_AGENT,
  DEFAULT_BADGE,
  MAKE_DEFAULT,
  ONLINE,
  OFFLINE,
  TEST_PRINT,
  CONTENT_LABEL,
  CONTENT_QR_AND_NUMBER,
  CONTENT_QR_ONLY,
  CONTENT_NUMBER_ONLY,
  SHOW_NAME,
  LARGE,
  MEDIA_LABEL,
  MEDIA_QUESTION,
  MEDIA_OTHER,
  TOO_SMALL,
  WAITING_JOBS,
  CANCEL,
  CANCEL_ALL,
  QUEUE_FULL,
  SETUP_ON_WEB,
  OPEN_ON_WEB,
  labelSent('X'),
  waitingFor('X'),
  notPrinted('x'),
  sendTo('X'),
]
