package com.taldro.app.plan

import com.taldro.app.api.generated.models.HeldPlanDto
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.api.generated.models.SeatCount
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.ui.text.formatDate
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Which screen a `plan_seats_used` came from: the body cannot say (web plan, decided question 5). `AI` is a draft
 * or a question; `NONE` is any other screen.
 */
enum class PlanContext { NONE, AI, JOIN, REGISTER, PROMOTE }

/** `GET /me/plan` as the lines the plan screen and the Settings group print. */
data class PlanView(
    val about: String,
    val aboutNote: String?,
    val status: String?,
    val seats: String?,
    val seatsNote: String?,
    val items: String,
    /** 0-100 for the bar; null where there is no limit and so no bar. */
    val itemsPercent: Int?,
    val itemsWarning: String?,
    val ai: String?,
    val aiNote: String?,
)

/**
 * Every user-visible word about plans, seats, item limits, AI allowances and plan keys, in one object.
 *
 * **Nothing here is written on this side.** This is the wording table of issue #186 --
 * `docs/superpowers/plans/2026-09-21-plans-web.md`, decided question 1, 95 entries -- under the SAME names
 * `ui/web/src/plan/copy.ts` uses, so the two files can be read side by side and every difference is a defect.
 * `PlanCopyMappingTest` pins every entry by id. A change here is a change to that table and to the web's file,
 * in the same week.
 *
 * Numbers go through [formatCount] and dates through `ui/text/Dates.kt`'s `formatDate`, which the web's
 * `formatDate` mirrors, so both clients print the same characters for the same value.
 */
@Suppress("TooManyFunctions", "LargeClass") // One table; splitting it would split what the mapping test reads as one.
object PlanCopy {
    // --- numbers ---

    /** Groups of three joined by a NO-BREAK SPACE (U+00A0): "18 432", "2 000". Never wraps across two lines. */
    fun formatCount(n: Long): String =
        n
            .toString()
            .reversed()
            .chunked(3)
            .joinToString(" ")
            .reversed()

    // --- plan names and the About line ---

    val PLAN_NAMES: Map<PlanName, String> =
        mapOf(
            PlanName.FREE to "Free",
            PlanName.HOME to "Home",
            PlanName.TEAMS to "Teams",
            PlanName.ENTERPRISE to "Enterprise",
        )

    private fun name(plan: PlanName): String = PLAN_NAMES.getValue(plan)

    /** Every plan not in force: none, lapsed, not yet valid. The strategy's own words. */
    const val FREE_ABOUT: String = "Free, for personal use"

    /** `seats` 0 (Enterprise) or null says nothing about seats: there is no limit to state. */
    fun licensedLine(
        licensee: String,
        plan: PlanName,
        seats: Int?,
    ): String {
        val head = "Licensed to $licensee — ${name(plan)}"
        if (seats == null || seats == 0) return head
        return if (seats == 1) "$head, 1 seat" else "$head, ${formatCount(seats.toLong())} seats"
    }

    /** Appended to the licensed line in grace: nothing has changed yet, and this says until when. */
    fun graceSuffix(
        graceUntil: Instant,
        now: Instant = Clock.System.now(),
    ): String = " — expired, grace until ${formatDate(graceUntil, now)}"

    fun lapsedNote(
        licensee: String,
        expiresAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "$licensee’s plan expired on ${formatDate(expiresAt, now)}."

    fun notYetValidNote(
        licensee: String,
        startsAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "$licensee’s plan starts on ${formatDate(startsAt, now)}."

    // --- the status line ---

    fun activeStatus(
        expiresAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "Active. Renews on ${formatDate(expiresAt, now)}."

    /** The spec's own sentence for the grace, and the date the grace ends. */
    fun graceStatus(
        expiresAt: Instant,
        graceUntil: Instant,
        now: Instant = Clock.System.now(),
    ): String =
        "Your plan expired on ${formatDate(expiresAt, now)}; it renews when the invoice is paid. " +
            "Nothing changes until ${formatDate(graceUntil, now)}."

    /** When it lapsed and what changed: AI pauses, the Free limit applies, nothing is deleted. */
    fun lapsedStatus(
        lapsedOn: Instant,
        freeLimit: Long,
        now: Instant = Clock.System.now(),
    ): String =
        "This plan lapsed on ${formatDate(lapsedOn, now)}. AI is paused and the Free limit of " +
            "${formatCount(freeLimit)} items applies. Nothing has been deleted."

    fun notYetValidStatus(
        startsAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "This plan starts on ${formatDate(startsAt, now)}. Until then the Free tier applies."

    // --- seats ---

    const val SEATS_HEADING: String = "Seats"
    const val SEATS_MEMBERS_NOTE: String = "A seat is a member who can edit. Viewers are free."
    const val THIS_MONTH: String = "this month"

    fun membersSeats(
        used: Long,
        of: Long,
    ): String = "${formatCount(used)} of ${formatCount(of)} seats taken"

    fun membersNoLimit(used: Long): String =
        if (used == 1L) {
            "1 member who can edit, no seat limit"
        } else {
            "${formatCount(used)} members who can edit, no seat limit"
        }

    /** Reachable only by a downgrade or a reissue with fewer seats. Reported, never punished. */
    fun seatsOver(of: Long): String =
        "More members can edit than the plan has seats. Nobody has lost access, and nobody new can be made an " +
            "editor until fewer than ${formatCount(of)} can edit."

    fun aiUsersSeats(
        used: Long,
        of: Long,
        period: String,
    ): String =
        if (of == 1L) {
            "${formatCount(used)} of 1 person using AI $period"
        } else {
            "${formatCount(used)} of ${formatCount(of)} people using AI $period"
        }

    fun aiUsersNote(period: String): String = "A person takes a seat with their first AI action $period."

    // --- items ---

    const val ITEMS_HEADING: String = "Items"
    const val ITEMS_BAR_LABEL: String = "Items used"

    /** Exactly at the limit: edits still work, creates do not (API decided question 13). */
    const val ITEMS_FULL: String =
        "At the limit: new items cannot be added until some are deleted and the trash is emptied."

    fun itemsCount(
        used: Long,
        limit: Long,
    ): String = "${formatCount(used)} of ${formatCount(limit)} items"

    fun itemsNoLimit(used: Long): String =
        if (used == 1L) "1 item, no limit" else "${formatCount(used)} items, no limit"

    /** The spec's "plain warning": what stops, until when, that nothing was deleted, and that export works. */
    fun itemsOver(limit: Long): String =
        "Over the limit, so everything on this plan is read-only: nothing can be added or changed until there are " +
            "${formatCount(limit)} or fewer. Nothing has been deleted, and export still works. Deleting items and " +
            "emptying the trash brings the count down."

    // --- AI ---

    const val AI_HEADING: String = "AI"
    const val AI_UNLIMITED: String = "AI actions are not counted on this plan."
    const val AI_POOLED: String = "Shared by everyone on this plan."
    const val AI_PER_PERSON: String = "Each person on this plan has their own."
    const val AI_LAPSED: String = "The plan that paid for AI here has expired, so AI is paused."
    const val AI_LAPSED_ACCOUNT: String = "Your plan has expired, so AI is paused."
    const val AI_SEATS_TAKEN: String = "Every AI seat on this plan is taken by someone else."
    const val AI_NOT_INCLUDED: String = "The plan covering this inventory does not include AI."
    const val AI_NOT_INCLUDED_ACCOUNT: String = "Your plan does not include AI."

    /** `resetsAt` null -- a yearly term, or the grace -- has no "until": nothing more arrives this term. */
    fun actionsLeft(
        n: Long,
        resetsAt: Instant?,
        now: Instant = Clock.System.now(),
    ): String {
        val count = if (n == 1L) "1 AI action left" else "${formatCount(n)} AI actions left"
        return if (resetsAt == null) count else "$count until ${formatDate(resetsAt, now)}"
    }

    /** Where a counter would say zero, and what `plan_allowance_used` says: a pause, not an error. */
    fun noActionsLeft(
        resetsAt: Instant?,
        now: Instant = Clock.System.now(),
    ): String =
        if (resetsAt == null) {
            "No AI actions left on this plan"
        } else {
            "No AI actions left until ${formatDate(resetsAt, now)}"
        }

    fun aiExpired(
        expiredAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "The plan that paid for AI here expired on ${formatDate(expiredAt, now)}, so AI is paused."

    // --- the plan screen, as lines ---

    const val PLAN_TITLE: String = "Your plan"
    const val PLAN_UNAVAILABLE: String = "Plans are not available on this server yet."
    const val PLAN_CARD_TITLE: String = "Plan"
    const val PLAN_CARD_LINK: String = "Plan details and key"

    /** App-only, iOS: the link without "and key", because the iOS plan screen has no key form (`StorePolicy`). */
    const val PLAN_CARD_LINK_NO_KEY: String = "Plan details"

    /**
     * `GET /me/plan` as the lines the plan screen and the Settings group print.
     *
     * `status` decides, never `plan` or `licensee`: a lapsed or not-yet-valid key arrives as plan "free" WITH its
     * licensee (so a client can say whose plan it was), and a branch on the licensee would print "Licensed to
     * Acme GmbH — Free" for a plan that no longer applies.
     */
    @Suppress("CyclomaticComplexMethod") // The web's `planView`, branch for branch: one per status, one per field.
    fun planView(
        p: PlanDto,
        now: Instant = Clock.System.now(),
    ): PlanView {
        val inForce = p.status == PlanStatus.ACTIVE || p.status == PlanStatus.GRACE
        val licensee = p.licensee
        val expires = p.expiresAt
        val grace = p.graceUntil
        var about = FREE_ABOUT
        var aboutNote: String? = null
        var status: String? = null
        if (inForce && licensee != null) {
            about = licensedLine(licensee, p.plan, p.seats?.of)
            if (p.status == PlanStatus.GRACE && grace != null) about += graceSuffix(grace, now)
        }
        when (p.status) {
            PlanStatus.ACTIVE -> if (expires != null) status = activeStatus(expires, now)
            PlanStatus.GRACE -> if (expires != null && grace != null) status = graceStatus(expires, grace, now)
            PlanStatus.LAPSED ->
                if (licensee != null && expires != null) {
                    aboutNote = lapsedNote(licensee, expires, now)
                    status = lapsedStatus(grace ?: expires, p.items.limit.toLong(), now)
                }
            PlanStatus.NOT_YET_VALID -> {
                val starts = p.startsAt
                if (licensee != null && starts != null) {
                    aboutNote = notYetValidNote(licensee, starts, now)
                    status = notYetValidStatus(starts, now)
                }
            }
            PlanStatus.NONE -> Unit
        }
        val (seats, seatsNote) = seatsOf(p)
        val (items, percent, warning) = itemsOf(p)
        val (ai, aiNote) = aiOf(p, now)
        return PlanView(about, aboutNote, status, seats, seatsNote, items, percent, warning, ai, aiNote)
    }

    private fun seatsOf(p: PlanDto): Pair<String?, String?> {
        val s = p.seats ?: return null to null
        val of = s.of.toLong()
        if (s.counts == SeatCount.MEMBERS) {
            if (of == 0L) return membersNoLimit(s.used) to SEATS_MEMBERS_NOTE
            return membersSeats(s.used, of) to (if (s.used > of) seatsOver(of) else SEATS_MEMBERS_NOTE)
        }
        // A Home seat is taken by USING AI. Where AI is not counted (`ai` null: an `all` server, or a key sold
        // without AI) the number means nothing, and a key with no seat limit has nothing to say.
        val ai = p.ai
        // The seat is held for a month on every key, a yearly one included: the server frees it when the key's
        // month ends (plans design, *Seats*), so "this year" would be false.
        if (ai == null || of == 0L) return null to null
        return aiUsersSeats(s.used, of, THIS_MONTH) to aiUsersNote(THIS_MONTH)
    }

    private fun itemsOf(p: PlanDto): Triple<String, Int?, String?> {
        val limit = p.items.limit.toLong()
        val used = p.items.used
        if (limit == 0L) return Triple(itemsNoLimit(used), null, null)
        // `readOnly` is the server's statement and is not recomputed here. "Full" is the one case it does not
        // flag: exactly at the limit, where edits still work and creates do not.
        val warning =
            when {
                p.items.readOnly -> itemsOver(limit)
                used >= limit -> ITEMS_FULL
                else -> null
            }
        return Triple(itemsCount(used, limit), min(PERCENT, (used * PERCENT.toDouble() / limit).roundToInt()), warning)
    }

    private fun aiOf(
        p: PlanDto,
        now: Instant,
    ): Pair<String?, String?> {
        val a = p.ai ?: return null to null
        val remaining = a.remaining ?: return AI_UNLIMITED to null
        val line = if (remaining == 0L) noActionsLeft(a.resetsAt, now) else actionsLeft(remaining, a.resetsAt, now)
        return line to (if (a.pooled) AI_POOLED else AI_PER_PERSON)
    }

    // --- refusals on the screens that already exist ---

    const val ITEMS_REFUSED: String = "No room for more items on the plan covering this inventory."
    const val SEATS_JOIN_REFUSED: String =
        "Every seat on this inventory’s plan is taken, so you cannot join as someone who can edit. " +
            "Ask an owner to free a seat, or to invite you as a viewer."
    const val SEATS_REGISTER_REFUSED: String =
        "Every seat on that inventory’s plan is taken, so this invite cannot be used right now and no account " +
            "was created. Ask whoever invited you to free a seat, or to send a viewer invite."
    const val SEATS_REFUSED: String = "Every seat on this inventory’s plan is taken."
    const val PLAN_LINK: String = "See your plan"

    fun itemsFullRefused(limit: Long): String =
        "No room for more items: the plan covering this inventory allows ${formatCount(limit)}, and all of them " +
            "are in use. Deleting items and emptying the trash makes room."

    fun itemsOverRefused(
        limit: Long,
        used: Long,
    ): String =
        "This inventory is read-only for now: its plan allows ${formatCount(limit)} items and ${formatCount(used)} " +
            "are in use. Nothing has been deleted, and export still works. Deleting items and emptying the trash " +
            "makes it editable again."

    fun itemsImportRefused(
        adding: Long,
        limit: Long,
        used: Long,
    ): String =
        "This archive holds ${formatCount(adding)} items, and your plan allows ${formatCount(limit)} with " +
            "${formatCount(used)} already in use."

    fun seatsPromoteRefused(
        seats: Long,
        used: Long,
    ): String =
        "Every seat on this inventory’s plan is taken (${formatCount(used)} of ${formatCount(seats)}). Make " +
            "someone a viewer or remove them to free a seat, or add seats to the plan."

    /**
     * The plan's sentence for one refusal. [context] decides only a seat refusal; every other reason is worded
     * from its numbers, and a number the body did not carry falls back to the sentence that needs none.
     * `TaldroError.PlanRefused.message` calls this with no context (plans plan, decided question 6).
     */
    fun refusalSentence(
        r: PlanRefusal,
        context: PlanContext = PlanContext.NONE,
        now: Instant = Clock.System.now(),
    ): String =
        when (r.reason) {
            PlanReason.ITEMS_EXCEEDED -> itemsRefused(r)
            PlanReason.SEATS_USED -> seatsRefused(r, context)
            PlanReason.ALLOWANCE_USED -> noActionsLeft(r.resetsAt, now)
            PlanReason.EXPIRED -> r.expiredAt?.let { aiExpired(it, now) } ?: AI_LAPSED
            PlanReason.NO_AI -> AI_NOT_INCLUDED
        }

    private fun itemsRefused(r: PlanRefusal): String {
        val limit = r.limit ?: return ITEMS_REFUSED
        val used = r.used ?: return ITEMS_REFUSED
        val adding = r.adding
        return when {
            adding != null -> itemsImportRefused(adding, limit, used)
            used > limit -> itemsOverRefused(limit, used)
            else -> itemsFullRefused(limit)
        }
    }

    private fun seatsRefused(
        r: PlanRefusal,
        context: PlanContext,
    ): String {
        val seats = r.seats
        val used = r.used
        return when (context) {
            PlanContext.AI -> AI_SEATS_TAKEN
            PlanContext.JOIN -> SEATS_JOIN_REFUSED
            PlanContext.REGISTER -> SEATS_REGISTER_REFUSED
            PlanContext.PROMOTE ->
                if (seats != null && used != null) seatsPromoteRefused(seats, used) else SEATS_REFUSED
            PlanContext.NONE -> SEATS_REFUSED
        }
    }

    /** The web's `planRefusalLine`: the plan's sentence for [error], or null when it is not a plan refusal. */
    fun planRefusalLine(
        error: TaldroError,
        context: PlanContext = PlanContext.NONE,
        now: Instant = Clock.System.now(),
    ): String? = (error as? TaldroError.PlanRefused)?.let { refusalSentence(it.refusal, context, now) }

    /** Whether the reader's OWN plan is the lever: items and AI yes, a seat on somebody else's plan no. */
    fun offersPlanLink(error: TaldroError): Boolean =
        error is TaldroError.PlanRefused && error.refusal.reason != PlanReason.SEATS_USED

    // --- entering a key ---

    const val KEY_HEADING: String = "Enter a plan key"
    const val KEY_LABEL: String = "Plan key"
    const val KEY_DESCRIPTION: String = "Paste the key from your mail. Spaces and line breaks are removed."
    const val KEY_PLACEHOLDER: String = "taldro-plan-v1.…"
    const val KEY_SUBMIT: String = "Use this key"
    const val KEY_SUBMITTING: String = "Checking the key…"
    const val KEY_HINT_FREE: String =
        "Bought Home or Teams? The key arrives by mail. Paste it here to use the plan on this account."
    const val KEY_HINT_RENEWAL: String =
        "A renewal arrives as a new key. Paste it here and it takes over from the one it renews."
    const val KEY_ACCEPTED: String = "Plan key accepted."
    const val INSTANCE_NOTE: String =
        "This server’s plan is set by its operator and covers every account here. There is no key to enter."

    const val KEY_MALFORMED: String =
        "That is not a plan key. Paste the whole key from your mail; it starts with taldro-plan-v1."
    const val KEY_SIGNATURE: String =
        "This key could not be verified. Check that the whole key was pasted exactly as it arrived."
    const val KEY_UNKNOWN_VERSION: String = "This key needs a newer version of taldro than this server runs."
    const val KEY_NOT_YET_VALID: String = "This key’s term has not started yet. Enter it on or after its start date."
    const val KEY_CLAIMED: String =
        "This key is already in use by another account. If that is a mistake, reply to the mail the key came in."
    const val KEY_SUPERSEDED: String =
        "This account already uses a newer key for the same plan, so this older one was not applied."
    const val KEY_UNAVAILABLE: String = "Plan keys cannot be entered on this server yet."
    const val KEY_FAILED: String = "The key could not be checked just now. Try again in a moment."

    fun keyAcceptedLapsed(
        licensee: String,
        expiresAt: Instant,
        now: Instant = Clock.System.now(),
    ): String = "Plan key accepted, but $licensee’s plan expired on ${formatDate(expiresAt, now)}."

    /**
     * The line after a redemption. It does not name a plan: the answer is the account's STRONGEST key, not
     * necessarily the one just pasted (web plan, decided question 9). If even the strongest is lapsed, the
     * pasted one is too, and that is worth saying.
     */
    fun keyAccepted(
        p: PlanDto,
        now: Instant = Clock.System.now(),
    ): String {
        val licensee = p.licensee
        val expires = p.expiresAt
        return if (p.status == PlanStatus.LAPSED && licensee != null && expires != null) {
            keyAcceptedLapsed(licensee, expires, now)
        } else {
            KEY_ACCEPTED
        }
    }

    /** The redemption limit is per address and an hour by default: minutes, not a sum of seconds. */
    fun keyRateLimited(seconds: Long?): String {
        val head = "Too many tries from here. Try again"
        if (seconds == null || seconds <= 0) return "$head shortly."
        if (seconds < MINUTE) return "$head in ${if (seconds == 1L) "1 second" else "$seconds seconds"}."
        val minutes = (seconds + MINUTE - 1) / MINUTE
        return "$head in ${if (minutes == 1L) "a minute" else "$minutes minutes"}."
    }

    /**
     * One line for a refused key, always. A wrong signature and an already-claimed key never read the same
     * (spec, *Clients*): they are different problems with different fixes. Branches on the error's type and
     * its reason, never on the status and never on the API's own message.
     */
    @Suppress("CyclomaticComplexMethod") // The web's `keyRefusalLine`, arm for arm: one per code and reason.
    fun keyRefusalLine(error: TaldroError): String =
        when (error) {
            is TaldroError.BadRequest -> if (error.reason == REASON_MALFORMED) KEY_MALFORMED else KEY_FAILED
            // A key is about 380 characters. Whatever was pasted, it was not one.
            is TaldroError.PayloadTooLarge -> KEY_MALFORMED
            is TaldroError.Forbidden ->
                when (error.reason) {
                    REASON_SIGNATURE -> KEY_SIGNATURE
                    REASON_UNKNOWN_VERSION -> KEY_UNKNOWN_VERSION
                    REASON_NOT_YET_VALID -> KEY_NOT_YET_VALID
                    else -> KEY_FAILED
                }
            is TaldroError.Conflict ->
                when (error.reason) {
                    REASON_CLAIMED -> KEY_CLAIMED
                    REASON_SUPERSEDED -> KEY_SUPERSEDED
                    REASON_INSTANCE -> INSTANCE_NOTE
                    else -> KEY_FAILED
                }
            is TaldroError.RateLimited -> keyRateLimited(error.retryAfterSeconds)
            else -> if (error.code == NOT_IMPLEMENTED) KEY_UNAVAILABLE else KEY_FAILED
        }

    // --- the keys held, and removing one ---

    const val HELD_HEADING: String = "Your plan keys"
    const val REMOVE_ACTION: String = "Remove key…"
    const val REMOVE_TITLE: String = "Remove this plan key?"
    const val REMOVE_CONFIRM: String = "Remove key"
    const val KEY_REMOVED: String = "Plan key removed. Paste it again at any time to use the plan here."
    const val KEY_ALREADY_REMOVED: String = "That key was already removed."
    const val REMOVE_FAILED: String = "The key could not be removed just now. Try again in a moment."

    private fun heldStatus(status: PlanStatus): String? =
        when (status) {
            PlanStatus.ACTIVE, PlanStatus.NONE -> null
            PlanStatus.GRACE -> "expired, in grace"
            PlanStatus.LAPSED -> "expired"
            PlanStatus.NOT_YET_VALID -> "not started yet"
        }

    fun heldLine(
        h: HeldPlanDto,
        now: Instant = Clock.System.now(),
    ): String {
        val line = "${name(h.plan)} — ${h.licensee}, until ${formatDate(h.expiresAt, now)}"
        return heldStatus(h.status)?.let { "$line ($it)" } ?: line
    }

    /** The button's accessible name, as the token list names its revoke controls. */
    fun removeActionLabel(h: HeldPlanDto): String = "Remove the ${name(h.plan)} key for ${h.licensee}"

    /** Says the one thing that makes removing safe: nothing is lost, and it can be pasted back. */
    fun removeBody(h: HeldPlanDto): String =
        "This account stops using ${name(h.plan)} for ${h.licensee} on this server. Nothing is deleted and nothing " +
            "is reset: paste the same key again at any time and the plan picks up where it left off."

    /** A removal that failed. A 404 is not here: it means "already removed" (web plan, decided question 10). */
    fun releaseFailureLine(error: TaldroError): String =
        when {
            error is TaldroError.Conflict && error.reason == REASON_INSTANCE -> INSTANCE_NOTE
            error.code == NOT_IMPLEMENTED -> KEY_UNAVAILABLE
            else -> REMOVE_FAILED
        }

    private const val PERCENT = 100
    private const val MINUTE = 60L
    private const val NOT_IMPLEMENTED = "not_implemented"
    private const val REASON_MALFORMED = "plan_key_malformed"
    private const val REASON_SIGNATURE = "plan_key_signature"
    private const val REASON_UNKNOWN_VERSION = "plan_key_unknown_version"
    private const val REASON_NOT_YET_VALID = "plan_key_not_yet_valid"
    private const val REASON_CLAIMED = "plan_key_claimed"
    private const val REASON_SUPERSEDED = "plan_key_superseded"
    private const val REASON_INSTANCE = "plan_instance_key"
}
