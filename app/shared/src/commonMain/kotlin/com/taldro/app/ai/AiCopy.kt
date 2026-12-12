package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.AiSeatDto
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.OpKind
import com.taldro.app.api.generated.models.PathEntry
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
    const val EXHAUSTED: String = "Your AI actions are used up."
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
    fun aiActionsLeft(left: Long): String = if (left == 1L) "1 AI action left" else "$left AI actions left"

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

    // --- who the AI is (review #5): one line beside every AI control; word for word the web's `aiDisclosure` ---

    /**
     * Under Ask, the draft's AI action and the find's **AI photo**. `generic` is the server's `ai.generic`, i.e. its
     * configured provider read back: an operator's own endpoint is never called Anthropic, and never linked to
     * taldro.com's policy, which does not speak for that server.
     */
    fun disclosure(generic: Boolean): String =
        if (generic) {
            "AI runs on this server’s own AI endpoint, only when you use it."
        } else {
            "AI by Anthropic, only when you use it."
        }

    /** The link after it on an Anthropic server: the privacy policy's AI section. */
    const val DISCLOSURE_LINK: String = "What is sent"
    const val DISCLOSURE_URL: String = "https://taldro.com/privacy#en-9"

    // --- the permission to send content to the AI provider (App Store 5.1.2(i)); word for word the web's ---

    const val CONSENT_TITLE: String = "Allow AI features?"
    const val CONSENT_ALLOW: String = "Allow"
    const val CONSENT_NOT_NOW: String = "Not now"

    /** Settings' switch: on is `ai_consent_at` set, off is every AI route answering 403. */
    const val CONSENT_LABEL: String = "Allow AI features"
    const val PRIVACY_POLICY: String = "Privacy policy"
    const val PRIVACY_URL: String = "https://taldro.com/privacy"

    /** **Allow** could not be saved: the dialog stays, and nothing is sent. */
    const val CONSENT_FAILED: String = "That did not save. Nothing was sent; try again."

    /** `403 ai_consent_required`: taken back elsewhere since this app read it. The next try asks. */
    const val CONSENT_NEEDED: String = "AI is not allowed on this account. Try again to allow it."

    /** The dialog's first sentence: WHAT is sent, for the action that asked. The web's `consentWhat`. */
    fun consentWhat(
        what: AiConsentFor,
        generic: Boolean,
    ): String {
        val to = if (generic) "your own AI endpoint" else "Anthropic"
        return when (what) {
            AiConsentFor.DRAFT -> "To draft this item, taldro sends the photo to $to."
            AiConsentFor.FIND -> "To look for it, taldro sends the photo and the names of some of your items to $to."
            AiConsentFor.ASK -> "To answer, taldro sends your question and the items it may be about to $to."
            AiConsentFor.RECEIPT -> "To read the receipt, taldro sends it to $to."
        }
    }

    /** The dialog's second paragraph: who, what they keep, and that it can be taken back. The web's `consentWho`. */
    fun consentWho(generic: Boolean): String {
        val who =
            if (generic) {
                "This server is set up with its own AI endpoint; what it keeps depends on that endpoint."
            } else {
                "Anthropic is an AI provider in the USA. It deletes what it receives within 30 days and does not " +
                    "train on it."
            }
        return "$who The same applies to every AI feature: drafts from photos, finding by photo, Ask taldro and " +
            "reading receipts. Nothing is sent until you allow it, and you can turn it off again under Account."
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
                AiConsent.isConsentRefusal(error) -> CONSENT_NEEDED
                else -> FAILED
            }

    // --- ask taldro ---

    /**
     * The way in to the chat: the feature's one name, the same as the screen's (owner decision 2026-12-09,
     * "one name per concept"; it was "Ask AI" here and "Ask taldro" on the screen it opened).
     */
    const val ASK_NAV: String = "Ask taldro"

    /**
     * The chat screen's own name. The entry says AI because pressing it spends an action; the screen is a
     * place, and "Ask taldro" is what the spec, the threads list and the privacy paragraph have called it
     * since slice 2 (web decided question 1).
     */
    const val ASK_HEADING: String = "Ask taldro"
    const val ASK_LABEL: String = "Your question"
    const val ASK_PLACEHOLDER: String = "Where is the cordless drill?"

    /** The send button, inside the screen called "Ask taldro" (owner decision 2026-12-09). */
    const val ASK_SEND: String = "Ask"
    const val ASK_SENDING: String = "Asking…"

    /** The pending turn, INSIDE the conversation, replaced in place by the answer it becomes. */
    const val ASK_THINKING: String = "Looking through this inventory…"

    /** The empty conversation's heading: not [ASK_HEADING] again, which the header above it already says. */
    const val ASK_EMPTY_TITLE: String = "What are you looking for?"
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
     * The web's `threadPrivacy`: the server's own number of days (`GET /server`'s `retention.ask_thread_days`,
     * review r1 #10), `0` as "stay until you delete them", and the old words when the server does not say.
     */
    fun threadPrivacy(days: Int?): String {
        val kept =
            when (days) {
                null -> "are deleted after a while without use"
                0 -> "stay until you delete them"
                else -> "are deleted after ${daysWord(days)} without use"
            }
        return "Only you can see these conversations. Your questions and taldro’s answers are kept on this server " +
            "so you can pick one up again, and $kept. You can delete one, or all of them, at any time."
    }

    /** "1 day", "30 days". */
    fun daysWord(n: Int): String = if (n == 1) "1 day" else "$n days"

    /** The server that does not say. */
    val THREAD_PRIVACY: String = threadPrivacy(null)

    /** [relative] comes from `ui/text/Dates.kt`, which owns every relative phrase this product prints. */
    fun threadWhen(relative: String): String = "Last used $relative"

    // --- search by meaning ---

    /** Softer than a heading over matches: the server's nearest guesses above its floor, not matches. */
    const val MEANING_HEADING: String = "Close in meaning"

    /** On every row of that section. A WORD, never a tint: state is never carried by colour alone. */
    const val MEANING_MARK: String = "matched by meaning"
    const val MEANING_FAILED: String = "Could not look by meaning this time"
    const val NOTHING_BY_MEANING: String = "Nothing in here is close in meaning either."

    /** The search's empty-state title, the web's `noItemsMatch`; it stands even over the meaning section. */
    fun noItemsMatch(term: String): String = "No items match “$term”"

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
                AiConsent.isConsentRefusal(error) -> CONSENT_NEEDED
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
                AiConsent.isConsentRefusal(error) -> CONSENT_NEEDED
                else -> FIND_FAILED
            }

    // --- Ask actions (#460): the card under an answer that carries a proposal ---
    //
    // THE wording table is the web's: `ui/web/src/ai/copy.ts`, section "Ask actions (#460)", ids `ask.action.*`.
    // Every name below is the web's constant or function name, and every line is a function of the STRUCTURED
    // fields the server read from the database -- never of the model's prose. `AiCopyMappingTest` holds
    // [ASK_ACTION_COPY] against the web's `ASK_ACTION_COPY`, id for id and character for character.

    const val ACTION_HEADER: String = "AI suggestion — nothing has changed yet"

    /** `{to}` when the destination is the top of the inventory. */
    const val ACTION_TOP: String = "the top level"

    /** `{path}` of an item with no ancestors. */
    const val ACTION_PATH_TOP: String = "top level"

    /** An item's `{path}`: its ancestors, root first, joined with ` › `. */
    fun actionPath(path: List<PathEntry>): String =
        if (path.isEmpty()) ACTION_PATH_TOP else path.joinToString(" › ") { it.name }

    fun actionMove(
        item: String,
        path: String,
        to: String,
    ): String = "Move $item ($path) → $to"

    fun actionMoveContents(
        n: Int,
        box: String,
        path: String,
        to: String,
    ): String = if (n == 1) "Move the 1 thing in $box ($path) → $to" else "Move the $n things in $box ($path) → $to"

    fun actionMore(k: Int): String = "and $k more"

    /** [now] is null when the op names several items (the server sends one quantity per op). */
    fun actionSet(
        item: String,
        path: String,
        n: Int,
        now: Int?,
    ): String = if (now == null) "Set $item ($path) to $n" else "Set $item ($path) to $n (now $now)"

    fun actionTake(
        k: Int,
        item: String,
        now: Int?,
    ): String = if (now == null) "Take $k from $item" else "Take $k from $item (now $now → ${now - k})"

    fun actionAdd(
        k: Int,
        item: String,
        now: Int?,
    ): String = if (now == null) "Add $k to $item" else "Add $k to $item (now $now → ${now + k})"

    fun actionAddTag(
        tag: String,
        item: String,
    ): String = "Add tag $tag to $item"

    fun actionRemoveTag(
        tag: String,
        item: String,
    ): String = "Remove tag $tag from $item"

    fun actionRename(
        item: String,
        name: String,
    ): String = "Rename $item → $name"

    fun actionTrash(
        item: String,
        path: String,
    ): String = "Trash $item ($path)"

    fun actionTrashBox(
        item: String,
        path: String,
        n: Int,
    ): String =
        if (n == 1) "Trash $item ($path) and the 1 thing in it" else "Trash $item ($path) and the $n things in it"

    /**
     * An op whose item is still to be picked: its line with the item replaced by "which one?". The spec's
     * "which drill?" needs a noun the server does not have; the chips carry the names.
     */
    fun actionWhich(
        op: OpKind,
        amount: Int?,
        value: String,
        to: String,
    ): String {
        val n = amount ?: 0
        return when (op) {
            OpKind.MOVE -> "Move which one? → $to"
            OpKind.MOVE_CONTENTS -> "Move the things in which one? → $to"
            OpKind.SET_QUANTITY -> "Set which one to $n?"
            OpKind.CHANGE_QUANTITY -> if (n < 0) "Take ${-n} from which one?" else "Add $n to which one?"
            OpKind.ADD_TAG -> "Add tag $value to which one?"
            OpKind.REMOVE_TAG -> "Remove tag $value from which one?"
            OpKind.RENAME -> "Rename which one → $value?"
            OpKind.TRASH -> "Trash which one?"
        }
    }

    /** `{to}` of a move whose destination is still to be picked. */
    const val ACTION_WHERE_TO: String = "where?"

    fun actionWhere(
        item: String,
        path: String,
    ): String = "Move $item ($path) → where?"

    /** A choice chip: the name, and where it is. */
    fun actionChip(
        name: String,
        path: String,
    ): String = "$name · $path"

    const val BLOCKED_NOT_FOUND: String = "No longer here — it is in the trash or gone."

    fun blockedPlaceGone(to: String): String = "$to is no longer here."

    fun blockedCycle(
        to: String,
        item: String,
    ): String = "$to is now inside $item."

    fun blockedTagTaken(
        tag: String,
        holder: String,
    ): String = "'$tag' is on $holder."

    const val BLOCKED_BELOW_ZERO: String = "That would go below zero."
    const val BLOCKED_OUT_OF_RANGE: String = "That would be more than 1,000,000."

    fun actionYields(
        tag: String,
        holder: String,
    ): String = "'$tag' moves from $holder, which is in the trash."

    /**
     * The confirm button. [n] counts the items written: an op's items, a move of contents its contents, a trash
     * 1 plus what is inside it. The count is in the label once it is more than one -- the card IS the
     * confirmation, so it says how much it does. [every] is the web's `'move' | 'trash' | null`.
     */
    fun actionDoIt(
        n: Int,
        every: OpKind?,
    ): String =
        when {
            n == 1 -> "Do it"
            every == OpKind.MOVE -> "Move $n things"
            every == OpKind.TRASH -> "Trash $n things"
            else -> "Do $n changes"
        }

    const val ACTION_CANCEL: String = "Cancel"

    fun actionDone(n: Int): String = if (n == 1) "Done — 1 change." else "Done — $n changes."

    const val ACTION_UNDO: String = "Undo"
    const val ACTION_UNDOING: String = "Undoing…"
    const val ACTION_UNDONE: String = "Undone."
    const val ACTION_UNDONE_EXCEPT: String = "Undone, except:"

    fun leftChangedSince(name: String): String = "$name — changed since"

    fun leftTagTaken(name: String): String = "$name — its tag is on another item now"

    fun leftPlaceGone(name: String): String = "$name — its old place is gone"

    const val ACTION_CANCELLED: String = "Cancelled"
    const val ACTION_EXPIRED: String = "Expired — ask again"
    const val ACTION_STALE: String = "Something changed since. Check and tap again."
    const val ACTION_CLOSED: String = "This suggestion is closed."
    const val ACTION_FAILED: String = "Not done. Try again."

    /** Spoken after the prose when Speak answers is on and the answer carries a proposal. Apps only. */
    const val ACTION_TAP_TO_CONFIRM: String = "Tap Do it to confirm."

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
