/**
 * THE wording table of the demo (spec D13, plan Decided question 8). Every sentence the demo
 * landing, the ended screen, the banner and the disabled controls show is here and nowhere else;
 * the apps have no demo, so there is no second table.
 */
export const LANDING_TITLE = 'Try taldro'
/** The landing's first sentence on a demo with AI actions; it only invites what the demo offers. */
export const LANDING_BODY_AI =
  'A furnished home inventory with 38 things in it, yours for 30 minutes. Look around, move things, add your own, and try the AI.'
/** The same sentence on a demo without AI (`demo.ai_actions` is 0). */
export const LANDING_BODY =
  'A furnished home inventory with 38 things in it, yours for 30 minutes. Look around, move things and add your own.'
export const LANDING_NOTE =
  'Everything you do here is deleted after 30 minutes. Please do not enter personal data.'
export const LANDING_AI_NOTE =
  'The AI features send your photo or question to Anthropic. A demo has 3 AI actions.'
export const LANGUAGE_LABEL = 'Language of the inventory'
export const LANG_EN = 'English'
export const LANG_DE = 'Deutsch'
export const START = 'Start demo'
export const START_BUSY = 'Starting…'
export const FULL_TODAY = 'All demo slots are taken for today. Please come back tomorrow.'
export const BUSY_NOW = 'The demo is busy right now. Please try again in a few minutes.'
export const TOO_MANY = 'You have started several demos in a short time. Please try again later.'
export const REQUEST_INVITE = 'Request an invite'
export const REQUEST_INVITE_URL = 'mailto:taldro@schauer.to?subject=taldro%20invite'
export const NOT_IN_DEMO = 'Not available in the demo'
export const ENDED_TITLE = 'Your demo has ended'
export const ENDED_BODY =
  'After 30 minutes the demo and everything in it are deleted. You can start a fresh one.'
export const RESTART = 'Start a new demo'
/** `Demo · 27 min left · AI: 2 of 3 left`; the AI part is left out when `ai` is null. */
export function banner(minutes: number, ai: { left: number; total: number } | null): string {
  const time = minutes <= 1 ? 'less than a minute left' : `${minutes} min left`
  return ai === null ? `Demo · ${time}` : `Demo · ${time} · AI: ${ai.left} of ${ai.total} left`
}
