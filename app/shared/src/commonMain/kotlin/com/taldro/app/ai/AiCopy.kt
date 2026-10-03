package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.AiSeatDto
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanContext
import com.taldro.app.plan.PlanCopy
import com.taldro.app.vm.ReceiptCopy
import kotlin.time.Clock
import kotlin.time.Instant

/** Which answer a counter stands for: the account's strongest plan (Settings) or the plan paying here. */
enum class AiWhere { ACCOUNT, INVENTORY }

/**
 * The line beside an AI action, and whether the action is worth offering. [text] null is "no counter", never
 * "none left"; [exhausted] is "the next action can only be refused" -- the draft form disables **AI draft from
 * photo** on it, as it did on a spent taste. The web's third field, `alert`, has no counterpart here: this app's
 * slice 1 never raised a spent taste as an alert before an attempt (plans plan, decided question 9).
 */
data class AiCounter(
    val text: String?,
    val exhausted: Boolean,
)

/**
 * Every word the AI surfaces say, in one object.
 *
 * The web client ships the identical strings from its own copy file; changing one without the other is the
 * defect this object exists to prevent. The spec fixes these verbatim, so a screen never writes one inline --
 * a literal on a screen is a string the web lane cannot see.
 */
object AiCopy {
    /** Owner rule, 2026-09-22 ("call AI if it's AI"): this switch turns on a provider call per photograph. */
    const val SWITCH: String = "AI draft from photos automatically"
    const val ACTION: String = "AI draft from photo"
    const val PROGRESS: String = "Drafting from the photo…"

    /** The word beside every field a draft wrote. Lower case: it is a state of the field, not a heading. */
    const val MARK: String = "drafted"

    /** 502, 503 `ai_busy`, 429, a timeout and a phone with no signal all say this. See [noticeFor]. */
    const val FAILED: String = "No draft this time"

    /**
     * "actions", not "drafts": ONE allowance covers drafting and asking, and the web generalised both
     * sentences when slice 2's chat landed. A client that still said "drafts" would be telling somebody
     * whose questions used the allowance up that their drafts had run out.
     */
    const val EXHAUSTED: String = "Your free AI actions are used up."
    const val UNVERIFIED: String = "Confirm your email address to use AI."

    /** Shown wherever an AI result is, when the operator configured a provider that is not Anthropic. */
    const val GENERIC_MODEL: String = "generic model"

    // --- the new-item form (web decided question 1; ids `newitem.*` and `draft.clear`) ---

    /**
     * The form's sections, in the order they are read, from `ui/web/src/ai/copy.ts`.
     *
     * Headings, not a second set of cards: the draft screen is already one surface and a panel inside it would
     * read as a second widget. The photo comes first because it is what the person has in their hand and what
     * the AI action runs on; the details last because somebody may never open them.
     */
    const val SECTION_PHOTO: String = "Photo"
    const val SECTION_WHAT: String = "What it is"

    /**
     * The web's third section, mapped so this file stays diffable against `copy.ts` entry for entry, and drawn
     * on no Android screen: the draft form has neither a quantity nor a number control (`DraftViewModel` sends
     * `number = null` and the quantity is the API's default 1), and a heading over nothing is worse than no
     * heading. Parity row C1 already ratifies that difference. Same treatment as [THREADS_DELETE_ALL_TITLE].
     */
    @Suppress("unused")
    const val SECTION_WHERE: String = "Where and how many"
    const val SECTION_DETAILS: String = "Details"

    /**
     * The dismiss's accessible name on a drafted chip. It names the FIELD, because a form with four drafted
     * chips has four dismisses and "Clear" four times over is a list a screen reader cannot navigate -- every
     * one of them reads the same and none of them says what it would undo.
     */
    fun draftedClear(field: String): String = "Clear the drafted $field"

    /** `details.reason` of the two 403s that are answers rather than faults (API "Errors"). */
    const val REASON_ALLOWANCE_USED: String = "ai_allowance_used"
    const val REASON_EMAIL_UNVERIFIED: String = "email_unverified"

    /** The Settings group's heading, which slice 1 spelled inline. In here so the two clients share one word. */
    const val AI_CARD_TITLE: String = "AI"

    /**
     * The allowance, counted in ACTIONS and not in drafts: one question and one draft each spend one, against
     * one ledger, and `GET /me/ai`'s `taste_remaining` counts down by one for either. Slice 1 called this
     * `counter`; the name said draft screen and the number never was one.
     */
    fun aiActionsLeft(left: Long): String = if (left == 1L) "1 free AI action left" else "$left free AI actions left"

    // --- Plans and capacity (#186): what stands where the taste counter stood ---

    val NO_COUNTER: AiCounter = AiCounter(text = null, exhausted = false)

    private fun blocked(text: String): AiCounter = AiCounter(text, exhausted = true)

    /**
     * An AI seat this reader does not hold, on a plan whose AI seats are all taken by other people -- the web's
     * four terms, in one named predicate. `of > 0` matters: a plan that sells no seats at all is not a plan
     * whose seats are taken, and it is worded by `AI_NOT_INCLUDED` further down.
     */
    private fun seatTakenByOthers(seat: AiSeatDto?): Boolean =
        seat != null && !seat.held && seat.of > 0 && seat.used >= seat.of

    /**
     * `GET /me/ai` as the line beside an AI action: `ui/web/src/ai/copy.ts`'s `aiCounter`, branch for branch.
     *
     * In order: a lapsed plan (it answers `plan_expired`, so a taste counter would offer an action the API
     * refuses) -> an AI seat taken by others -> the plan's allowance -> a plan in force with no allowance on a
     * counting server, which sold no AI (the contract has no flag for it; this is the one case of the three
     * `allowance: null` means under `taste`) -> the taste, as slice 1 wrote it. Under `all` nothing is counted.
     */
    @Suppress("CyclomaticComplexMethod") // The web's `aiCounter`, branch for branch: one per case it words.
    fun aiCounter(
        mine: MyAi?,
        where: AiWhere,
        now: Instant = Clock.System.now(),
    ): AiCounter {
        if (mine == null) return NO_COUNTER
        val status = mine.planStatus ?: PlanStatus.NONE
        if (status == PlanStatus.LAPSED) {
            return blocked(if (where == AiWhere.ACCOUNT) PlanCopy.AI_LAPSED_ACCOUNT else PlanCopy.AI_LAPSED)
        }
        if (seatTakenByOthers(mine.seat)) return blocked(PlanCopy.AI_SEATS_TAKEN)
        val allowance = mine.allowance
        if (allowance != null) {
            val remaining = allowance.remaining ?: return NO_COUNTER
            if (remaining == 0L) return blocked(PlanCopy.noActionsLeft(allowance.resetsAt, now))
            return AiCounter(PlanCopy.actionsLeft(remaining, allowance.resetsAt, now), exhausted = false)
        }
        val plan = mine.plan ?: PlanName.FREE
        val inForce = status == PlanStatus.ACTIVE || status == PlanStatus.GRACE
        if (mine.access == AiAccess.TASTE && plan != PlanName.FREE && inForce) {
            return blocked(if (where == AiWhere.ACCOUNT) PlanCopy.AI_NOT_INCLUDED_ACCOUNT else PlanCopy.AI_NOT_INCLUDED)
        }
        val n = mine.tasteRemaining ?: return NO_COUNTER
        return AiCounter(aiActionsLeft(n), exhausted = n == 0L)
    }

    /**
     * Word for word the web's `privacyCopy`. It says what the provider keeps, never that it keeps nothing:
     * Anthropic deletes API inputs and outputs within 30 days and does not train on them (privacy.claude.com,
     * read 2026-10-02); what somebody's own endpoint keeps, this screen cannot know. Receipts (#377) joined the
     * sentence on both clients: a receipt goes to the same provider.
     */
    fun privacy(generic: Boolean): String =
        if (generic) {
            "Photos, receipts and questions are sent to your own AI endpoint to draft items, read receipts and " +
                "answer questions. What it keeps depends on that endpoint. Provider: your own endpoint."
        } else {
            "Photos, receipts and questions are sent to Anthropic to draft items, read receipts and answer " +
                "questions. Anthropic deletes them within 30 days and does not train on them. Provider: Anthropic."
        }

    /**
     * One line for every way a draft can fail.
     *
     * Only the two 403 reasons get a sentence of their own, because only they tell the person something they
     * can do about it -- wait for the allowance to matter, or confirm an address. Everything else is, from
     * where they are standing, the same fact: the draft did not happen, the photograph is still there, try
     * again. Five different sentences for it would be five different guesses about what to try next.
     */
    fun noticeFor(error: TaldroError): String =
        // A plan's refusal first (#186): the allowance paused until a date, a seat, a lapse, a plan without AI,
        // or a draft at the item limit -- each the plan's own sentence.
        PlanCopy.planRefusalLine(error, PlanContext.AI)
            ?: when {
                error is TaldroError.Forbidden && error.reason == REASON_ALLOWANCE_USED -> EXHAUSTED
                error is TaldroError.Forbidden && error.reason == REASON_EMAIL_UNVERIFIED -> UNVERIFIED
                else -> FAILED
            }

    // --- ask taldro ---

    /** The way in to the chat. It spends, so it says AI; the screen it opens is [ASK_HEADING]. */
    const val ASK_NAV: String = "Ask AI"

    /**
     * The chat screen's own name. The entry says AI because pressing it spends an action; the screen is a
     * place, and "Ask taldro" is what the spec, the threads list and the privacy paragraph have called it
     * since slice 2 (web decided question 1).
     */
    const val ASK_HEADING: String = "Ask taldro"
    const val ASK_LABEL: String = "Your question"
    const val ASK_PLACEHOLDER: String = "Where is the cordless drill?"
    const val ASK_SEND: String = "Ask AI"
    const val ASK_SENDING: String = "Asking…"

    /** The pending turn, INSIDE the conversation, replaced in place by the answer it becomes. */
    const val ASK_THINKING: String = "Looking through this inventory…"
    const val ASK_EMPTY: String =
        "Ask about anything in this inventory — where something is, what is in a box, how many you have."

    /** Every failure that is not one of the two 403 refusals. See [noticeForAsk]. */
    const val ASK_FAILED: String = "No answer this time"
    const val TURN_YOU: String = "You"
    const val TURN_TALDRO: String = "taldro"

    /** The chip group's accessible name. Never drawn as a heading: it is what a screen reader hears. */
    const val ANSWER_ITEMS_LABEL: String = "Items this answer is about"
    const val NEW_CONVERSATION: String = "New conversation"

    // --- conversations ---

    const val THREADS_HEADING: String = "Earlier conversations"
    const val THREADS_EMPTY: String = "No conversations yet."
    const val THREAD_DELETE: String = "Delete this conversation"
    const val THREADS_DELETE_ALL: String = "Delete all conversations"

    /**
     * The web's confirmation dialog. THIS APP HAS NO DIALOGS (`HoldToConfirm`'s KDoc), so the title and the
     * button below are deliberately unused here and the body is the dimmed sentence beside the press-and-hold.
     * They are kept so this file stays diffable against `ui/web/src/ai/copy.ts` line for line.
     */
    @Suppress("unused")
    const val THREADS_DELETE_ALL_TITLE: String = "Delete all conversations?"
    const val THREADS_DELETE_ALL_BODY: String =
        "Every conversation you have had about this inventory is removed from the server. " +
            "This cannot be undone."

    @Suppress("unused")
    const val THREADS_DELETE_ALL_CONFIRM: String = "Delete them all"

    /**
     * No number of days, on purpose. Retention is `TALDRO_AI_THREAD_RETENTION_DAYS` -- 30 by default, `0`
     * meaning for ever -- and no endpoint publishes it, so "kept for 30 days" would be this screen stating a
     * server setting it cannot read and being wrong on the first self-hosted instance that changed it.
     */
    const val THREAD_PRIVACY: String =
        "Only you can see these conversations. Your questions and taldro’s answers are kept on this server " +
            "so you can pick one up again, and are deleted after a while without use. You can delete one, " +
            "or all of them, at any time."

    /** [relative] comes from `ui/text/Dates.kt`, which owns every relative phrase this product prints. */
    fun threadWhen(relative: String): String = "Last used $relative"

    // --- search by meaning ---

    const val MEANING_HEADING: String = "Also matching by meaning"

    /** On every row of that section. A WORD, never a tint: state is never carried by colour alone. */
    const val MEANING_MARK: String = "matched by meaning"
    const val MEANING_FAILED: String = "Could not look by meaning this time"
    const val NOTHING_BY_MEANING: String =
        "Nothing matches those words, and nothing in here is close in meaning either."

    /**
     * One line for every way an ask can fail. [noticeFor]'s twin, and separate from it for one word: a draft
     * that fails says "No draft this time" and a question that fails says "No answer this time". Collapsing
     * the two into one function with a parameter would have put the decision at every call site.
     */
    fun noticeForAsk(error: TaldroError): String =
        // The plan's refusal first (#186), exactly as [noticeFor]: one wording table for both notices.
        PlanCopy.planRefusalLine(error, PlanContext.AI)
            ?: when {
                error is TaldroError.Forbidden && error.reason == REASON_ALLOWANCE_USED -> EXHAUSTED
                error is TaldroError.Forbidden && error.reason == REASON_EMAIL_UNVERIFIED -> UNVERIFIED
                else -> ASK_FAILED
            }

    // --- find by photo (#342) ---

    /**
     * The Look up option. It SPENDS, so it says AI (owner rule, 2026-09-22).
     *
     * Also the label of the action inside the surface, which is the control that actually spends: the button
     * on Look up opens the camera and costs nothing, and two names for one gesture would be two things to
     * learn.
     */
    const val FIND_OPTION: String = "AI photo"

    /** Under the option, before anything is taken: what it does, in one line. */
    const val FIND_HINT: String = "Take a photo of the thing and taldro looks for it in this inventory."

    /** The result surface's own name. */
    const val FIND_TITLE: String = "Found with AI"

    /** While the provider is thinking. */
    const val FIND_WORKING: String = "Looking for it in this inventory…"

    /**
     * The confident answer. It names the item, because that is the whole answer: the person is holding the
     * thing and wants to know what they called it and where it is.
     */
    fun findSure(name: String): String = "Looks like: $name"

    /** What opens the rest of the candidates under a confident answer. */
    const val FIND_NOT_IT: String = "Not it?"

    /** The unsure answer. A comparison, which is why the API never sends a list of one here. */
    const val FIND_MAYBE: String = "Could be one of these"

    /** The list's accessible name. */
    const val FIND_LIST_LABEL: String = "Things this could be"
    const val FIND_NONE_TITLE: String = "Nothing you have matches"

    /**
     * …and what it looked for, because "nothing matches" without naming the thing says nothing about whether
     * the photograph worked or the inventory is simply missing it.
     */
    fun findNoneBody(name: String): String = "Nothing in this inventory is close to $name."

    /**
     * The way forward, offered in EVERY state and not only the empty one (spec: with this model an item you
     * do not own still scores near the nearest thing you do, so "could be one of these" is often the honest
     * way of saying "none of these").
     */
    const val FIND_CREATE: String = "Create it from this photo"
    const val FIND_AGAIN: String = "Try another photo"

    /** Every failure that is not an answerable refusal, through [noticeForFind]. */
    const val FIND_FAILED: String = "No match this time"

    /** `matched == words`: no embeddings here, so this is a word match and not a judgement. */
    const val FIND_WORDS_NOTE: String = "This server matches on words only, so this is a guess."

    /**
     * The find's line. The same two answerable refusals a draft has, and its own fall-through.
     *
     * Not a second function for the refusals: [PlanCopy.planRefusalLine] already answers every plan refusal,
     * and the `501` this route answers between the contract and the implementation falls through here like
     * every other failure -- nobody is shown "not implemented" (plan, decided question 11).
     */
    fun noticeForFind(error: TaldroError): String =
        PlanCopy.planRefusalLine(error, PlanContext.AI)
            ?: when {
                error is TaldroError.Forbidden && error.reason == REASON_ALLOWANCE_USED -> EXHAUSTED
                error is TaldroError.Forbidden && error.reason == REASON_EMAIL_UNVERIFIED -> UNVERIFIED
                else -> FIND_FAILED
            }

    // --- the naming rule: call AI if it's AI (owner, 2026-09-22) ---

    /**
     * Every control whose action spends an AI action, by the web's own ids.
     *
     * `ui/web/src/ai/copy.ts`'s `AI_SPENDING_CONTROLS` is the reference; `AiCopyMappingTest` asserts this map
     * equals it entry for entry, so a control renamed on one client and not the other is a red test rather
     * than two products. The LOCAL search by meaning is deliberately absent: it is computed on the server,
     * needs no provider and bills nothing. The find surface's own option is the fifth entry.
     */
    val AI_SPENDING_CONTROLS: Map<String, String> =
        mapOf(
            "draft.action" to ACTION,
            "draft.switch" to SWITCH,
            "ask.entry" to ASK_NAV,
            "ask.send" to ASK_SEND,
            "find.option" to FIND_OPTION,
        ) + ReceiptCopy.SPENDING
}
