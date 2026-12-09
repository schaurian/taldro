import type { ApiError } from '@/api/errors'
import type { MyAi, OpKind } from '@/api/types'
import { formatRelative } from '@/lib/format'
import {
  AI_LAPSED,
  AI_LAPSED_ACCOUNT,
  AI_NOT_INCLUDED,
  AI_NOT_INCLUDED_ACCOUNT,
  AI_SEATS_TAKEN,
  actionsLeft,
  noActionsLeft,
  planRefusalLine,
} from '@/plan/copy'
import { RECEIPT_SPENDING_IDS, words as receiptWords } from '@/routes/receipts/receiptCopy'

/**
 * Every user-visible word this slice puts on screen, in one module.
 *
 * Not an i18n layer and not a style: the Android app ships the same feature with the same
 * strings in the same release, and "the same" has to be checkable. One file per platform means
 * a reviewer can put them side by side; a string typed into the component that happened to need
 * it means nobody ever can. The taldro localisation work will take this file as its input.
 *
 * Slice 2's table in `docs/superpowers/plans/2026-09-18-ai-slice2-web.md` is the REFERENCE for
 * both clients: the Android plan maps onto it rather than writing its own.
 */

/**
 * The account-page switch.
 *
 * Owner rule, 2026-09-22 -- "call AI if it's AI": the switch turns on a provider call for every
 * photograph taken, so the word is in the label and not only in the card heading above it.
 */
export const AUTO_DRAFT_LABEL = 'AI draft from photos automatically'
/** The button on the create form: the retry, and the way in when the switch is off. */
export const DRAFT_ACTION = 'AI draft from photo'
/** While the provider is thinking. `role="status"`. */
export const DRAFTING = 'Drafting from the photo…'
/** The per-field mark, in Mantine's `description` slot so it is inside the field's own wrapper. */
export const DRAFTED = 'drafted'
/** Every failure that is not one of the two below. `role="alert"`. */
export const DRAFT_FAILED = 'No draft this time'
/**
 * `403 forbidden`, `details.reason = "ai_allowance_used"`. One allowance covers drafts AND
 * questions -- one question is one AI action -- so the sentence names neither.
 */
export const ALLOWANCE_USED = 'Your AI actions are used up.'
/** `403 forbidden`, `details.reason = "email_unverified"`. Same reason: one address, all of AI. */
export const EMAIL_UNVERIFIED = 'Confirm your email address to use AI.'
/**
 * The account card's heading. It covers everything about AI that belongs to the account, which
 * since slice 2 includes the allowance a question spends.
 */
export const AI_CARD_TITLE = 'AI'
/** Beside an AI result when the server is pointed at something other than Anthropic. */
export const GENERIC_MODEL = 'generic model'

/**
 * `MyAi.taste_remaining`, as a sentence. ACTIONS, not drafts: a draft is one and a question is
 * one, against the same lifetime counter, and `GET /me/ai` counts down by one for either.
 * Singular and plural are two sentences, not a suffix.
 */
export function aiActionsLeft(n: number): string {
  return n === 1 ? '1 AI action left' : `${n} AI actions left`
}

// --- Plans and capacity (#186): what stands where the taste counter stood ---

/** The line beside an AI action, and whether the action is worth offering at all. */
export interface AiCounter {
  /** The dimmed line beside the action. `null` is "no counter", never "none left". */
  text: string | null
  /** The next action can only be refused. The create form disables Draft on it. */
  exhausted: boolean
  /** Shown as an alert before anything was tried: the spent taste, exactly as slice 1 had it. */
  alert: string | null
}

export const NO_COUNTER: AiCounter = Object.freeze({ text: null, exhausted: false, alert: null })

function blocked(text: string): AiCounter {
  return { text, exhausted: true, alert: null }
}

/**
 * What `GET /me/ai` means for the line beside an AI action -- on the account card (`account`,
 * the account's strongest plan) and inside an inventory (`inventory`, the plan covering it).
 *
 * In order: a lapsed plan (it answers `plan_expired`, so a taste counter would offer an action
 * the API refuses) → an AI seat taken by others → the plan's allowance → a plan in force with no
 * allowance on a counting server, which sold no AI (the contract has no flag for it; this is the
 * one case of the three `allowance: null` means under `taste`) → the taste, as slice 1 wrote it.
 * Under `all` nothing is counted and AI works, so nothing is said.
 */
export function aiCounter(
  mine: MyAi | undefined,
  where: 'account' | 'inventory',
  now: Date = new Date(),
): AiCounter {
  if (mine === undefined) return NO_COUNTER
  const status = mine.plan_status ?? 'none'
  if (status === 'lapsed') return blocked(where === 'account' ? AI_LAPSED_ACCOUNT : AI_LAPSED)
  const seat = mine.seat ?? null
  if (seat !== null && !seat.held && seat.of > 0 && seat.used >= seat.of) {
    return blocked(AI_SEATS_TAKEN)
  }
  const allowance = mine.allowance ?? null
  if (allowance !== null) {
    // Optional in the document as well as nullable: absent is null (A10).
    const remaining = allowance.remaining ?? null
    const resetsAt = allowance.resets_at ?? null
    if (remaining === null) return NO_COUNTER
    if (remaining === 0) return blocked(noActionsLeft(resetsAt, now))
    return { text: actionsLeft(remaining, resetsAt, now), exhausted: false, alert: null }
  }
  const plan = mine.plan ?? 'free'
  if (mine.access === 'taste' && plan !== 'free' && (status === 'active' || status === 'grace')) {
    return blocked(where === 'account' ? AI_NOT_INCLUDED_ACCOUNT : AI_NOT_INCLUDED)
  }
  const n = mine.taste_remaining ?? null
  if (n === null) return NO_COUNTER
  return { text: aiActionsLeft(n), exhausted: n === 0, alert: n === 0 ? ALLOWANCE_USED : null }
}

/**
 * The paragraph beside the switch. An operator who pointed this server at their own endpoint is
 * not sending photographs to Anthropic, and the screen must not say they are.
 *
 * It says what the provider keeps, not that it keeps nothing: Anthropic deletes API inputs and
 * outputs within 30 days and does not train on them (privacy.claude.com, "How long do you store
 * my organization's data?" and "Is my data used for model training?", read 2026-10-02). What
 * somebody's own endpoint keeps, this screen cannot know.
 */
export function privacyCopy(generic: boolean): string {
  // Receipts (#377) joined the sentence: a receipt is sent to the same provider, and the
  // paragraph has to say so before anybody reads one.
  if (generic) {
    return (
      'Photos, receipts and questions are sent to your own AI endpoint to draft items, read ' +
      'receipts and answer questions. What it keeps depends on that endpoint. Provider: your ' +
      'own endpoint.'
    )
  }
  return (
    'Photos, receipts and questions are sent to Anthropic to draft items, read receipts and ' +
    'answer questions. Anthropic deletes them within 30 days and does not train on them. ' +
    'Provider: Anthropic.'
  )
}

// --- Who the AI is (review #5, App Store 5.1.2(i)): one line beside every AI control ---

/**
 * The line under Ask, the new-item AI draft, the receipt entry and Look up's AI photo. It names the
 * provider THIS server is configured with -- `AiInfo.generic` is the server's own
 * `TALDRO_AI_PROVIDER` read back, not a guess -- because the consent dialog only appears once, and
 * every later press of an AI button should still say where the content goes.
 *
 * An operator's own endpoint is never called Anthropic and never linked to Anthropic's section of
 * taldro.com's privacy policy: that policy speaks for taldro.com's servers, not for theirs.
 */
export function aiDisclosure(generic: boolean): string {
  return generic
    ? 'AI runs on this server’s own AI endpoint, only when you use it.'
    : 'AI by Anthropic, only when you use it.'
}
/** The link after it on a server that uses Anthropic: the privacy policy's AI section. */
export const AI_DISCLOSURE_LINK = 'What is sent'
export const AI_DISCLOSURE_URL = 'https://taldro.com/privacy#en-9'

// --- Permission to send content to the AI provider (App Store 5.1.2(i)) ---

/** What the person was about to do when they were asked: it decides what the dialog says is sent. */
export type AiConsentFor = 'draft' | 'find' | 'ask' | 'receipt'

export const AI_CONSENT_TITLE = 'Allow AI features?'
export const AI_CONSENT_ALLOW = 'Allow'
export const AI_CONSENT_NOT_NOW = 'Not now'
/** The account card's switch: on is `ai_consent_at` set, off is every AI route answering 403. */
export const AI_CONSENT_LABEL = 'Allow AI features'
export const PRIVACY_POLICY = 'Privacy policy'
export const PRIVACY_URL = 'https://taldro.com/privacy'
/** `403 forbidden`, `details.reason = "ai_consent_required"`: revoked elsewhere since this page read it. */
export const AI_CONSENT_NEEDED = 'AI is not allowed on this account. Try again to allow it.'

/**
 * The dialog's first sentence: WHAT is sent, for the action that asked. Each names the content
 * the API actually sends for that action -- a find sends a sample of item names with the photo,
 * an ask sends the items it found for the question.
 */
export function consentWhat(what: AiConsentFor, generic: boolean): string {
  const to = generic ? 'your own AI endpoint' : 'Anthropic'
  switch (what) {
    case 'draft':
      return `To draft this item, taldro sends the photo to ${to}.`
    case 'find':
      return `To look for it, taldro sends the photo and the names of some of your items to ${to}.`
    case 'ask':
      return `To answer, taldro sends your question and the items it may be about to ${to}.`
    case 'receipt':
      return `To read the receipt, taldro sends it to ${to}.`
  }
}

/**
 * The dialog's second paragraph: who that is, what they keep, and that it covers every AI
 * feature and can be taken back. Anthropic's terms as `privacyCopy` cites them; an operator's own
 * endpoint is not something this screen can speak for.
 */
export function consentWho(generic: boolean): string {
  const who = generic
    ? 'This server is set up with its own AI endpoint; what it keeps depends on that endpoint.'
    : 'Anthropic is an AI provider in the USA. It deletes what it receives within 30 days and ' +
      'does not train on it.'
  return (
    `${who} The same applies to every AI feature: drafts from photos, finding by photo, ` +
    'Ask taldro and reading receipts. Nothing is sent until you allow it, and you can turn it ' +
    'off again under Account.'
  )
}

// --- the new-item form (owner, 2026-09-22: "make it look better") ---

/**
 * The new-item form's four sections, in the order they are read (spec, *New item*).
 *
 * Headings, not a second set of cards: the form's four blocks are already this app's
 * `--card` panels, and another radius inside one of them reads as a second app. The
 * photo comes first because it is what the person has in their hand and what the AI action runs
 * on; the details last because somebody may never open them.
 *
 * Android's draft screen mirrors these ids one to one (`AiCopy.kt`), so they are wording and
 * live here rather than in the component.
 */
export const SECTION_PHOTO = 'Photo'
export const SECTION_WHAT = 'What it is'
export const SECTION_WHERE = 'Where and how many'
export const SECTION_DETAILS = 'Details'

/**
 * The accessible name of a drafted chip's dismiss. It names the FIELD, because a form with four
 * drafted chips has four dismisses and "Clear" four times over is a list a screen reader cannot
 * navigate -- every one of them reads the same and none of them says what it would undo.
 */
export function draftedClear(field: string): string {
  return `Clear the drafted ${field}`
}

// --- AI slice 2: ask taldro ---

/**
 * The way in to the chat, from the nav column and from Home: the feature's one name, the same as
 * the screen's (owner decision 2026-12-09, "one name per concept"; it used to be "Ask AI" here
 * and "Ask taldro" on the screen it opened). See `ASK_CONTROLS` for how the naming rule reads it.
 */
export const ASK_NAV = 'Ask taldro'
/**
 * The chat screen's own name, and only that.
 *
 * Decided question 1 of the find-by-photo plan: the entry says AI because pressing it is how
 * somebody spends an action; the screen is a place, and "Ask taldro" is what this product has
 * called it since slice 2 -- in the spec, in the threads list, in the privacy paragraph and on
 * both clients. Renaming a place to satisfy a rule about controls would cost five strings and
 * buy nothing.
 */
export const ASK_HEADING = 'Ask taldro'
/** The question box's label. */
export const ASK_LABEL = 'Your question'
/** Its placeholder: an example, so the first thing a person sees is the shape of a question. */
export const ASK_PLACEHOLDER = 'Where is the cordless drill?'
/** The send button, inside the screen called "Ask taldro" (owner decision 2026-12-09). */
export const ASK_SEND = 'Ask'
/** The send button while a question is in flight. */
export const ASK_SENDING = 'Asking…'
/** The pending turn, INSIDE the conversation log -- not a second live region. */
export const ASK_THINKING = 'Looking through this inventory…'
/** An empty conversation. It names the kinds of question the API actually answers. */
export const ASK_EMPTY =
  'Ask about anything in this inventory — where something is, what is in a box, how many you have.'
/** Every failure that is not one of the two answerable refusals. `role="alert"`. */
export const ASK_FAILED = 'No answer this time'
/** The label on a question turn. */
export const TURN_YOU = 'You'
/** The label on an answer turn. */
export const TURN_TALDRO = 'taldro'
/** The accessible name of the cited-item group. Not drawn as a heading: the links say it. */
export const ANSWER_ITEMS_LABEL = 'Items this answer is about'
/** Back to a fresh conversation, from an open one. */
export const NEW_CONVERSATION = 'New conversation'

// --- AI slice 2: the conversations kept on the server ---

export const THREADS_HEADING = 'Earlier conversations'
export const THREADS_EMPTY = 'No conversations yet.'
export const THREAD_DELETE = 'Delete this conversation'
export const THREADS_DELETE_ALL = 'Delete all conversations'
export const THREADS_DELETE_ALL_TITLE = 'Delete all conversations?'
export const THREADS_DELETE_ALL_BODY =
  'Every conversation you have had about this inventory is removed from the server. This cannot be undone.'
export const THREADS_DELETE_ALL_CONFIRM = 'Delete them all'

/**
 * What is kept, who can see it, and what you can do about it -- in one paragraph beside the list.
 *
 * The number of days is the server's own (`GET /server`'s `retention.ask_thread_days`, from
 * `TALDRO_AI_THREAD_RETENTION_DAYS`), so it is right on every instance (review r1, #10). `0` is
 * "stay until you delete them"; a server that does not say keeps the old words.
 *
 * The facts behind it: a thread belongs to one person and one inventory, another member of that
 * inventory gets a 404 for it, the stored body is the question as typed and the answer as
 * returned and never the assembled prompt, and deleting the account or the inventory takes the
 * threads with them.
 */
export function threadPrivacy(days: number | null): string {
  const kept =
    days === null
      ? 'are deleted after a while without use'
      : days === 0
        ? 'stay until you delete them'
        : `are deleted after ${daysWord(days)} without use`
  return (
    'Only you can see these conversations. Your questions and taldro’s answers are kept on ' +
    `this server so you can pick one up again, and ${kept}. ` +
    'You can delete one, or all of them, at any time.'
  )
}

/** "1 day", "30 days". */
export function daysWord(n: number): string {
  return n === 1 ? '1 day' : `${n} days`
}

/** The server that does not say: the paragraph as it read before the number was published. */
export const THREAD_PRIVACY = threadPrivacy(null)

/** A row's second line. Every screen in this app prepends its own word to the relative phrase. */
export function threadWhen(iso: string, now: Date = new Date()): string {
  return `Last used ${formatRelative(iso, now)}`
}

// --- find by photo (#342) ---

/**
 * The Look up option. It SPENDS, so it says AI (owner rule, 2026-09-22).
 *
 * Also the label of the action inside the surface, which is the control that actually spends:
 * the button on Look up opens the photo picker and costs nothing, and two names for one gesture
 * would be two things to learn.
 */
export const FIND_OPTION = 'AI photo'
/** Under the option, before anything is taken: what it does, in one line. */
export const FIND_HINT = 'Take a photo of the thing and taldro looks for it in this inventory.'
/** The result surface's own name. */
export const FIND_TITLE = 'Found with AI'
/** While the provider is thinking. */
export const FIND_WORKING = 'Looking for it in this inventory…'
/**
 * The confident answer. It names the item, because that is the whole answer: the person is
 * holding the thing and wants to know what they called it and where it is.
 */
export function findSure(name: string): string {
  return `Looks like: ${name}`
}
/** What opens the rest of the candidates under a confident answer. */
export const FIND_NOT_IT = 'Not it?'
/** The unsure answer. A comparison, which is why the API never sends a list of one here. */
export const FIND_MAYBE = 'Could be one of these'
/** The list's accessible name. */
export const FIND_LIST_LABEL = 'Things this could be'
export const FIND_NONE_TITLE = 'Nothing you have matches'
/**
 * …and what it looked for, because "nothing matches" without naming the thing says nothing
 * about whether the photograph worked or the inventory is simply missing it.
 */
export function findNoneBody(name: string): string {
  return `Nothing in this inventory is close to ${name}.`
}
/**
 * The way forward, offered in EVERY state and not only the empty one (spec: with this model an
 * item you do not own still scores near the nearest thing you do, so "could be one of these"
 * is often the honest way of saying "none of these").
 */
export const FIND_CREATE = 'Create it from this photo'
export const FIND_AGAIN = 'Try another photo'
/** Every failure that is not an answerable refusal, through `findFailureLine`. */
export const FIND_FAILED = 'No match this time'
/** `matched === 'words'`: no embeddings here, so this is a word match and not a judgement. */
export const FIND_WORDS_NOTE = 'This server matches on words only, so this is a guess.'

// --- AI slice 2: search by meaning ---

/**
 * Above the second section of the item list. Softer than a heading over the word matches on
 * purpose: these are the server's nearest guesses above `search::MEANING_FLOOR`, not matches.
 */
export const MEANING_HEADING = 'Close in meaning'
/** On every row of it. A WORD, never a tint: status is never carried by colour alone. */
export const MEANING_MARK = 'matched by meaning'
/** In the section's place when the search route fails. Quiet: the word list above still works. */
export const MEANING_FAILED = 'Could not look by meaning this time'
/**
 * The item list's empty state, on a server that searches by meaning. The old sentence --
 * "Search looks at names and descriptions — not tags, and not property values." -- is FALSE
 * there, and stays exactly as it is on a server that does not.
 */
export const NOTHING_BY_MEANING = 'Nothing in here is close in meaning either.'
/** The search's empty-state title, on every platform; it stands even over a meaning section. */
export function noItemsMatch(term: string): string {
  return `No items match “${term}”`
}

// --- reading a refusal ---

/**
 * The refusal both features share, or `null` when this failure is not one of the two.
 *
 * Only two failures get a sentence of their own, and both because there is something the person
 * can go and do: spend no more, or confirm an address.
 */
function answerableRefusal(error: ApiError): string | null {
  // A plan's refusal first (#186): the allowance paused until a date, a seat, a lapse, a plan
  // without AI, or a draft at the item limit -- each the plan's own sentence.
  const plan = planRefusalLine(error, 'ai')
  if (plan !== null) return plan
  if (error.code === 'forbidden') {
    const reason = error.objectDetail()?.['reason']
    if (reason === 'ai_allowance_used') return ALLOWANCE_USED
    if (reason === 'email_unverified') return EMAIL_UNVERIFIED
    if (reason === 'ai_consent_required') return AI_CONSENT_NEEDED
  }
  return null
}

/**
 * The draft's line. Branches on the CODE and then on `details.reason`, never on the status.
 *
 * A 502, a busy server, a 429, a timeout and an offline browser are all the same to somebody
 * standing in a garage holding a drill, and each of them means "try again or type it in" -- so
 * they get one line, and it does not make anybody read a number.
 */
export function failureLine(error: ApiError): string {
  return answerableRefusal(error) ?? DRAFT_FAILED
}

/**
 * The question's line. The same two refusals, and one sentence for everything else: a provider
 * that broke, a busy server, a rate limit, a timeout, an offline browser and a route that is
 * still only a contract are all the same to somebody holding a phone in a garage, and each of
 * them means "ask again in a moment". None of them makes anybody read a number.
 */
export function askFailureLine(error: ApiError): string {
  return answerableRefusal(error) ?? ASK_FAILED
}

/**
 * The find's line. The same two answerable refusals as a draft, and its own fall-through.
 *
 * Not a second function for the refusals: `answerableRefusal` already answers every plan
 * refusal, `ai_allowance_used` and `email_unverified`, and the `501` this route answers between
 * the contract and the implementation falls through here like every other failure -- nobody is
 * shown "not implemented" (Decided question 11).
 */
export function findFailureLine(error: ApiError): string {
  return answerableRefusal(error) ?? FIND_FAILED
}

// --- the naming rule: call AI if it's AI (owner, 2026-09-22) ---

/**
 * Every control whose action spends an AI action -- goes to the provider and costs somebody
 * money. Owner rule, 2026-09-22: each of these says "AI", and `copy.test.ts` is what keeps it
 * true when the sixth one is added.
 *
 * The LOCAL search by meaning is deliberately NOT here. It is computed in the API process, it
 * needs no provider, nothing leaves the server and nothing is billed; calling it AI would make
 * the word mean two different things and stop it warning anybody.
 *
 * The Android client maps onto these ids in `app/shared/.../ai/AiCopy.kt` and
 * `AiCopyMappingTest.kt` asserts the two agree. The find surface adds `'find.option'` here.
 */
export const AI_SPENDING_CONTROLS: Readonly<Record<string, string>> = Object.freeze({
  'draft.action': DRAFT_ACTION,
  'draft.switch': AUTO_DRAFT_LABEL,
  'ask.entry': ASK_NAV,
  'ask.send': ASK_SEND,
  'find.option': FIND_OPTION,
  // Receipts (#377): the seven controls of `routes/receipts/receiptCopy.ts` that spend.
  ...Object.fromEntries(RECEIPT_SPENDING_IDS.map((id) => [id, receiptWords(id)])),
})

/**
 * What each of those controls spends on: the `ai/…` route its press reaches, relative to
 * `/api/v1/inventories/{inv}/`.
 *
 * This is what makes the map above COMPLETE rather than merely correct. A label can be checked
 * against itself; whether the list has every control on it cannot -- so the list is tied to the
 * client's own AI calls instead. `copy.test.ts` reads `useAi.ts`, collects every route it POSTs
 * under `ai/`, and asserts that set is exactly the set of routes named here: a POST to an `ai/`
 * route is a call that reaches the provider and is billed, so a new one with no control named
 * for it is a control nobody has checked for the word "AI". The GETs and DELETEs under `ai/`
 * (the conversations) spend nothing and are deliberately not here.
 */
/**
 * The two Ask controls, which the owner named "Ask taldro" and "Ask" on 2026-12-09: they live on,
 * and lead to, a screen whose whole subject is the AI and which carries the AI disclosure itself,
 * so the word on the button is not the only warning there. Every OTHER spending control still
 * says AI, and `copy.test.ts` still holds them to it.
 */
export const ASK_CONTROLS: readonly string[] = Object.freeze(['ask.entry', 'ask.send'])

export const AI_SPENDING_ENDPOINTS: Readonly<Record<string, string>> = Object.freeze({
  'draft.action': 'ai/draft',
  'draft.switch': 'ai/draft',
  'ask.entry': 'ai/ask',
  'ask.send': 'ai/ask',
  'find.option': 'ai/find',
  ...Object.fromEntries(RECEIPT_SPENDING_IDS.map((id) => [id, 'ai/receipt'])),
})

// --- Ask actions (#460): the card under an answer that carries a proposal ---

/**
 * THE wording table of the proposal card, `ask.action.*` (plan 2026-10-02-ask-actions, Decided
 * question 12). Android's `AiCopy.kt` maps onto these ids one for one and writes no wording of its
 * own; `ASK_ACTION_COPY` below is the id map its `AiCopyMappingTest` reads against.
 *
 * Every line is a function of the STRUCTURED fields the server read from the database -- names,
 * paths, counts -- never of the model's prose (spec D11). `{path}` is the item's ancestors joined
 * with ` › `, or `top level` for an item at the top.
 *
 * Do it, Cancel and Undo spend nothing and do not say AI: they are in `AI_FREE_ENDPOINTS`.
 */
export const ACTION_HEADER = 'AI suggestion — nothing has changed yet'
/** `{to}` when the destination is the top of the inventory. */
export const ACTION_TOP = 'the top level'
/** `{path}` of an item with no ancestors. */
export const ACTION_PATH_TOP = 'top level'

/** An item's `{path}`: its ancestors, root first, joined with ` › `. */
export function actionPath(path: readonly { name: string }[]): string {
  return path.length === 0 ? ACTION_PATH_TOP : path.map((p) => p.name).join(' › ')
}

export function actionMove(item: string, path: string, to: string): string {
  return `Move ${item} (${path}) → ${to}`
}
export function actionMoveContents(n: number, box: string, path: string, to: string): string {
  return n === 1
    ? `Move the 1 thing in ${box} (${path}) → ${to}`
    : `Move the ${n} things in ${box} (${path}) → ${to}`
}
export function actionMore(k: number): string {
  return `and ${k} more`
}
/** `now` is null when the op names several items (the server sends one quantity per op). */
export function actionSet(item: string, path: string, n: number, now: number | null): string {
  return now === null
    ? `Set ${item} (${path}) to ${n}`
    : `Set ${item} (${path}) to ${n} (now ${now})`
}
export function actionTake(k: number, item: string, now: number | null): string {
  return now === null
    ? `Take ${k} from ${item}`
    : `Take ${k} from ${item} (now ${now} → ${now - k})`
}
export function actionAdd(k: number, item: string, now: number | null): string {
  return now === null ? `Add ${k} to ${item}` : `Add ${k} to ${item} (now ${now} → ${now + k})`
}
export function actionAddTag(tag: string, item: string): string {
  return `Add tag ${tag} to ${item}`
}
export function actionRemoveTag(tag: string, item: string): string {
  return `Remove tag ${tag} from ${item}`
}
export function actionRename(item: string, name: string): string {
  return `Rename ${item} → ${name}`
}
export function actionTrash(item: string, path: string): string {
  return `Trash ${item} (${path})`
}
export function actionTrashBox(item: string, path: string, n: number): string {
  return n === 1
    ? `Trash ${item} (${path}) and the 1 thing in it`
    : `Trash ${item} (${path}) and the ${n} things in it`
}

/** The fields `actionWhich` reads; `OpView` satisfies it. */
export interface WhichOp {
  op: OpKind
  amount?: number | null
  value: string
}
/**
 * An op whose item is still to be picked: its line with the item replaced by "which one?". The
 * spec's "which drill?" needs a noun the server does not have; the chips carry the names.
 */
export function actionWhich(op: WhichOp, to: string): string {
  const n = op.amount ?? 0
  switch (op.op) {
    case 'move':
      return `Move which one? → ${to}`
    case 'move_contents':
      return `Move the things in which one? → ${to}`
    case 'set_quantity':
      return `Set which one to ${n}?`
    case 'change_quantity':
      return n < 0 ? `Take ${-n} from which one?` : `Add ${n} to which one?`
    case 'add_tag':
      return `Add tag ${op.value} to which one?`
    case 'remove_tag':
      return `Remove tag ${op.value} from which one?`
    case 'rename':
      return `Rename which one → ${op.value}?`
    case 'trash':
      return 'Trash which one?'
  }
}
/** `{to}` of a move whose destination is still to be picked. */
export const ACTION_WHERE_TO = 'where?'
export function actionWhere(item: string, path: string): string {
  return `Move ${item} (${path}) → where?`
}
/** A choice chip: the name, and where it is. */
export function actionChip(name: string, path: string): string {
  return `${name} · ${path}`
}

export const BLOCKED_NOT_FOUND = 'No longer here — it is in the trash or gone.'
export function blockedPlaceGone(to: string): string {
  return `${to} is no longer here.`
}
export function blockedCycle(to: string, item: string): string {
  return `${to} is now inside ${item}.`
}
export function blockedTagTaken(tag: string, holder: string): string {
  return `'${tag}' is on ${holder}.`
}
export const BLOCKED_BELOW_ZERO = 'That would go below zero.'
export const BLOCKED_OUT_OF_RANGE = 'That would be more than 1,000,000.'
export function actionYields(tag: string, holder: string): string {
  return `'${tag}' moves from ${holder}, which is in the trash.`
}

/**
 * The confirm button. `n` counts the items written: an op's items, a move of contents its
 * contents, a trash 1 plus what is inside it. The count is always in the label once it is more
 * than one -- the card IS the confirmation, so it says how much it does.
 */
export function actionDoIt(n: number, every: 'move' | 'trash' | null): string {
  if (n === 1) return 'Do it'
  if (every === 'move') return `Move ${n} things`
  if (every === 'trash') return `Trash ${n} things`
  return `Do ${n} changes`
}
export const ACTION_CANCEL = 'Cancel'
export function actionDone(n: number): string {
  return n === 1 ? 'Done — 1 change.' : `Done — ${n} changes.`
}
export const ACTION_UNDO = 'Undo'
export const ACTION_UNDOING = 'Undoing…'
export const ACTION_UNDONE = 'Undone.'
export const ACTION_UNDONE_EXCEPT = 'Undone, except:'
export function leftChangedSince(name: string): string {
  return `${name} — changed since`
}
export function leftTagTaken(name: string): string {
  return `${name} — its tag is on another item now`
}
export function leftPlaceGone(name: string): string {
  return `${name} — its old place is gone`
}
export const ACTION_CANCELLED = 'Cancelled'
export const ACTION_EXPIRED = 'Expired — ask again'
export const ACTION_STALE = 'Something changed since. Check and tap again.'
export const ACTION_CLOSED = 'This suggestion is closed.'
export const ACTION_FAILED = 'Not done. Try again.'
/** Android only: spoken after the prose when Speak answers is on. The web speaks nothing. */
export const ACTION_TAP_TO_CONFIRM = 'Tap Do it to confirm.'

/**
 * Decided question 12 by id, with a representative rendering of each function row -- the list
 * `AiCopyMappingTest.kt` holds Android's `AiCopy` against. Tests here pin the same values.
 */
export const ASK_ACTION_COPY: Readonly<Record<string, string>> = Object.freeze({
  'ask.action.header': ACTION_HEADER,
  'ask.action.move': actionMove('Cordless drill', 'Garage › Shelf A', 'Attic'),
  'ask.action.top': ACTION_TOP,
  'ask.action.moveContents': actionMoveContents(14, 'Box 3', 'Basement', 'Attic'),
  'ask.action.more': actionMore(9),
  'ask.action.set': actionSet('AA batteries', 'Kitchen › Drawer', 12, 20),
  'ask.action.take': actionTake(2, 'AA batteries', 20),
  'ask.action.add': actionAdd(4, 'AA batteries', 20),
  'ask.action.addTag': actionAddTag('camping', 'Tent'),
  'ask.action.removeTag': actionRemoveTag('camping', 'Tent'),
  'ask.action.rename': actionRename('Drill', 'Bosch cordless drill'),
  'ask.action.trash': actionTrash('Old router', 'Office'),
  'ask.action.trashBox': actionTrashBox('Box 3', 'Basement', 14),
  'ask.action.which': actionWhich({ op: 'move', value: '' }, 'Attic'),
  'ask.action.where': actionWhere('Cordless drill', 'Garage'),
  'ask.action.chip': actionChip('Cordless drill', 'Garage › Shelf A'),
  'ask.action.blocked.notFound': BLOCKED_NOT_FOUND,
  'ask.action.blocked.placeGone': blockedPlaceGone('Attic'),
  'ask.action.blocked.cycle': blockedCycle('Box 3', 'Crate'),
  'ask.action.blocked.tagTaken': blockedTagTaken('camping', 'Sleeping bag'),
  'ask.action.blocked.belowZero': BLOCKED_BELOW_ZERO,
  'ask.action.blocked.outOfRange': BLOCKED_OUT_OF_RANGE,
  'ask.action.yields': actionYields('camping', 'Old tent'),
  'ask.action.doIt': actionDoIt(1, null),
  'ask.action.cancel': ACTION_CANCEL,
  'ask.action.done': actionDone(3),
  'ask.action.undo': ACTION_UNDO,
  'ask.action.undoing': ACTION_UNDOING,
  'ask.action.undone': ACTION_UNDONE,
  'ask.action.undoneExcept': ACTION_UNDONE_EXCEPT,
  'ask.action.left.changedSince': leftChangedSince('Cordless drill'),
  'ask.action.left.tagTaken': leftTagTaken('Cordless drill'),
  'ask.action.left.placeGone': leftPlaceGone('Cordless drill'),
  'ask.action.cancelled': ACTION_CANCELLED,
  'ask.action.expired': ACTION_EXPIRED,
  'ask.action.stale': ACTION_STALE,
  'ask.action.closed': ACTION_CLOSED,
  'ask.action.failed': ACTION_FAILED,
  'ask.action.speak': ACTION_TAP_TO_CONFIRM,
})

/**
 * The POSTs under `ai/` that spend NOTHING: acting on a proposal the person already paid one
 * action for (spec D7). They are controls without the word AI, and `copy.test.ts` accepts a POST
 * under `ai/` only when it is in exactly one of this map and `AI_SPENDING_ENDPOINTS`.
 */
export const AI_FREE_ENDPOINTS: Readonly<Record<string, string>> = Object.freeze({
  'action.confirm': 'ai/proposals/{id}/confirm',
  'action.cancel': 'ai/proposals/{id}/cancel',
  'action.undo': 'ai/changes/{change}/undo',
})
