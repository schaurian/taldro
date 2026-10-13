package com.taldro.app.plan

import com.taldro.app.api.generated.models.BillingPeriod
import com.taldro.app.api.generated.models.ItemsDto
import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanSource
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.api.generated.models.SeatCount
import com.taldro.app.api.generated.models.SeatsDto
import com.taldro.app.fake.NOW
import com.taldro.app.fake.at
import com.taldro.app.fake.freePlan
import com.taldro.app.fake.heldPlan
import com.taldro.app.fake.lapsedPlan
import com.taldro.app.fake.planAi
import com.taldro.app.fake.teamsPlan
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The decisions of the wording table: which entry, for which state, with which numbers. `PlanCopyMappingTest`
 * pins every entry's characters; this file pins the choosing. It is `ui/web/src/plan/copy.test.ts`, case for
 * case, so the two clients decide alike as well as speak alike.
 *
 * Every date is at 12:00 UTC and every call passes [NOW] (2026-10-20T12:00:00Z), so `formatDate` gives the
 * same day in every zone and "1 Oct 2027" versus "1 Oct" is decided by the year alone.
 */
class PlanCopyTest {
    private val nbsp = " "

    @Suppress("LongParameterList") // The refusal's own fields, each defaulted; a case names only what it carries.
    private fun refused(
        reason: PlanReason,
        limit: Long? = null,
        used: Long? = null,
        adding: Long? = null,
        seats: Long? = null,
        resetsAt: String? = null,
        expiredAt: String? = null,
    ): TaldroError =
        TaldroError.PlanRefused(
            PlanRefusal(reason, limit, used, adding, seats, resetsAt?.let(::at), expiredAt?.let(::at)),
            403,
            "the API said this",
            "r1",
        )

    /**
     * One rule, and both clients print it: groups of three joined by a NO-BREAK SPACE, so a number never wraps.
     * Mutation: join with a plain space -> the `2 000` assertion fails on the character.
     */
    @Test
    fun groups_thousands_with_a_no_break_space() {
        assertEquals("0", PlanCopy.formatCount(0))
        assertEquals("999", PlanCopy.formatCount(999))
        assertEquals("2${nbsp}000", PlanCopy.formatCount(2000))
        assertEquals("18${nbsp}432", PlanCopy.formatCount(18432))
        assertEquals("1${nbsp}000${nbsp}000", PlanCopy.formatCount(1_000_000))
    }

    @Test
    fun says_free_for_personal_use_without_a_key() {
        val v = PlanCopy.planView(freePlan(), NOW)
        assertEquals(PlanCopy.FREE_ABOUT, v.about)
        assertNull(v.aboutNote)
        assertNull(v.status)
    }

    /**
     * The spec's own sentence, its singular and its Enterprise: one seat is "1 seat", and Enterprise's `0` is no
     * limit -- which the About line says by saying nothing.
     * Mutation: always print `, {n} seats` -> the Home assertion reads "1 seats".
     */
    @Test
    fun names_the_licensee_the_plan_and_its_seats_while_the_key_is_in_force() {
        assertEquals("Licensed to Acme GmbH — Teams, 8 seats", PlanCopy.planView(teamsPlan(), NOW).about)
        val home =
            teamsPlan().copy(plan = PlanName.HOME, seats = SeatsDto(counts = SeatCount.AI_USERS, of = 1, used = 0))
        assertEquals("Licensed to Acme GmbH — Home, 1 seat", PlanCopy.planView(home, NOW).about)
        val enterprise =
            teamsPlan().copy(
                plan = PlanName.ENTERPRISE,
                seats = SeatsDto(counts = SeatCount.MEMBERS, of = 0, used = 12),
            )
        assertEquals("Licensed to Acme GmbH — Enterprise", PlanCopy.planView(enterprise, NOW).about)
        assertEquals("Active until 1 Oct 2027.", PlanCopy.planView(teamsPlan(), NOW).status)
    }

    /** In grace nothing changes, and the line says until when (spec, *Expiry and grace*). */
    @Test
    fun adds_the_grace_to_the_line_and_names_no_invoice_or_payment() {
        val grace =
            teamsPlan().copy(
                status = PlanStatus.GRACE,
                expiresAt = at("2026-10-01T12:00:00Z"),
                graceUntil = at("2026-10-15T12:00:00Z"),
            )
        val v = PlanCopy.planView(grace, NOW)
        assertEquals("Licensed to Acme GmbH — Teams, 8 seats — expired, grace until 15 Oct", v.about)
        assertEquals(
            "Your plan expired on 1 Oct. Nothing changes until 15 Oct.",
            v.status,
        )
    }

    /**
     * **MUST-RUN mutation MA3.** A lapsed key arrives as plan "free" WITH its licensee, so a client can say whose
     * plan it was. The About line follows the STATUS: Free, and a second line saying whose plan expired -- never
     * "Licensed to …" for a plan that no longer applies.
     * Mutation: `val inForce = p.licensee != null` in `planView` -> `about` reads "Licensed to Acme GmbH — Free"
     * and the first assertion fails. Nothing else sets `about`: `FREE_ABOUT` is replaced only inside the
     * `inForce` branch, and only `status` tells this body apart from one in force.
     */
    @Test
    fun shows_a_lapsed_key_as_free_and_says_whose_plan_expired() {
        val v = PlanCopy.planView(lapsedPlan(), NOW)
        assertEquals("Free, for personal use", v.about)
        assertEquals("Acme GmbH’s plan expired on 1 Oct.", v.aboutNote)
        assertEquals(
            "This plan lapsed on 15 Oct. AI is paused and the Free limit of 2${nbsp}000 items applies. " +
                "Nothing has been deleted.",
            v.status,
        )
        assertNull(v.seats)
    }

    @Test
    fun shows_a_key_that_has_not_started_as_free_with_when_it_starts() {
        val early =
            freePlan().copy(
                status = PlanStatus.NOT_YET_VALID,
                source = PlanSource.INSTANCE,
                redeemable = false,
                licensee = "Acme GmbH",
                startsAt = at("2026-11-01T12:00:00Z"),
                expiresAt = at("2027-11-01T12:00:00Z"),
                graceUntil = at("2027-11-15T12:00:00Z"),
            )
        val v = PlanCopy.planView(early, NOW)
        assertEquals(PlanCopy.FREE_ABOUT, v.about)
        assertEquals("Acme GmbH’s plan starts on 1 Nov.", v.aboutNote)
        assertEquals("This plan starts on 1 Nov. Until then the Free tier applies.", v.status)
    }

    @Test
    fun counts_members_who_can_edit_and_says_viewers_are_free() {
        val v = PlanCopy.planView(teamsPlan(), NOW)
        assertEquals("6 of 8 seats taken", v.seats)
        assertEquals(PlanCopy.SEATS_MEMBERS_NOTE, v.seatsNote)
    }

    /** Over is reachable only by a downgrade; it is reported, not punished (spec, *Seats*). */
    @Test
    fun says_so_when_more_can_edit_than_the_plan_has_seats() {
        val v =
            PlanCopy.planView(teamsPlan().copy(seats = SeatsDto(counts = SeatCount.MEMBERS, of = 8, used = 10)), NOW)
        assertEquals("10 of 8 seats taken", v.seats)
        assertEquals(
            "More members can edit than the plan has seats. Nobody has lost access, and nobody new can be made " +
                "an editor until fewer than 8 can edit.",
            v.seatsNote,
        )
    }

    @Test
    fun has_no_seat_limit_on_enterprise_and_a_singular_for_one() {
        fun enterprise(used: Long) =
            teamsPlan().copy(
                plan = PlanName.ENTERPRISE,
                seats = SeatsDto(counts = SeatCount.MEMBERS, of = 0, used = used),
            )
        assertEquals("1 member who can edit, no seat limit", PlanCopy.planView(enterprise(1), NOW).seats)
        assertEquals("12 members who can edit, no seat limit", PlanCopy.planView(enterprise(12), NOW).seats)
    }

    /**
     * A Home seat is a person who uses AI, and it resets with the plan's period. Where AI is not counted, "0 of 2
     * people using AI" is false.
     * Mutation: drop the `ai == null` guard in `seatsOf` -> the last assertion reads a sentence.
     */
    @Test
    fun counts_the_people_who_use_ai_on_home_in_the_period_that_resets_it() {
        fun home(
            of: Int = 2,
            used: Long = 2,
            period: BillingPeriod = BillingPeriod.MONTH,
            withAi: Boolean = true,
        ) = teamsPlan().copy(
            plan = PlanName.HOME,
            seats = SeatsDto(counts = SeatCount.AI_USERS, of = of, used = used),
            ai = if (withAi) planAi(pooled = false, period = period) else null,
        )
        assertEquals("2 of 2 people using AI this month", PlanCopy.planView(home(), NOW).seats)
        assertEquals(
            "A person takes a seat with their first AI action this month.",
            PlanCopy.planView(home(), NOW).seatsNote,
        )
        // A yearly key's seat is the month's too (the allowance is the year's, the seat is not).
        assertEquals(
            "2 of 2 people using AI this month",
            PlanCopy.planView(home(period = BillingPeriod.YEAR), NOW).seats,
        )
        assertEquals(
            "A person takes a seat with their first AI action this month.",
            PlanCopy.planView(home(period = BillingPeriod.YEAR), NOW).seatsNote,
        )
        assertEquals("0 of 1 person using AI this month", PlanCopy.planView(home(of = 1, used = 0), NOW).seats)
        assertNull(PlanCopy.planView(home(withAi = false), NOW).seats)
    }

    @Test
    fun counts_the_items_against_the_limit_with_a_bar() {
        val v = PlanCopy.planView(teamsPlan(), NOW)
        assertEquals("18${nbsp}432 of 20${nbsp}000 items", v.items)
        assertEquals(92, v.itemsPercent)
        assertNull(v.itemsWarning)
    }

    /**
     * Exactly at the limit edits still work and creates do not; over it the server says `read_only`. Two
     * different warnings, and the server's flag -- not a recount -- decides the second.
     * Mutation: ignore `readOnly` and warn "full" whenever `used >= limit` -> the over assertion reads ITEMS_FULL.
     */
    @Test
    fun warns_at_the_limit_and_says_what_read_only_means_over_it() {
        val full = teamsPlan().copy(items = ItemsDto(limit = 20000, readOnly = false, used = 20000))
        assertEquals(PlanCopy.ITEMS_FULL, PlanCopy.planView(full, NOW).itemsWarning)
        val over =
            PlanCopy.planView(teamsPlan().copy(items = ItemsDto(limit = 20000, readOnly = true, used = 20412)), NOW)
        assertEquals(100, over.itemsPercent)
        assertEquals(
            "Over the limit, so everything on this plan is read-only: nothing can be added or changed until there " +
                "are 20${nbsp}000 or fewer. Nothing has been deleted, and export still works. Deleting items and " +
                "emptying the trash brings the count down.",
            over.itemsWarning,
        )
    }

    @Test
    fun draws_no_bar_where_there_is_no_limit() {
        val v = PlanCopy.planView(teamsPlan().copy(items = ItemsDto(limit = 0, readOnly = false, used = 18432)), NOW)
        assertEquals("18${nbsp}432 items, no limit", v.items)
        assertNull(v.itemsPercent)
        assertEquals(
            "1 item, no limit",
            PlanCopy.planView(teamsPlan().copy(items = ItemsDto(limit = 0, readOnly = false, used = 1)), NOW).items,
        )
    }

    /**
     * The spec's three answers: what is left and when more arrives, "No AI actions left until …" instead of a
     * zero, and nothing at all when the plan sells no AI.
     * Mutation: print `actionsLeft(0, …)` at zero -> the second assertion reads "0 AI actions left until 14 Nov".
     */
    @Test
    fun says_what_is_left_and_when_more_arrives_and_never_says_zero() {
        assertEquals("1${nbsp}741 AI actions left until 14 Nov", PlanCopy.planView(teamsPlan(), NOW).ai)
        assertEquals(
            "No AI actions left until 14 Nov",
            PlanCopy.planView(teamsPlan().copy(ai = planAi(remaining = 0)), NOW).ai,
        )
        assertEquals(
            "1 AI action left until 14 Nov",
            PlanCopy.planView(teamsPlan().copy(ai = planAi(remaining = 1)), NOW).ai,
        )
        assertNull(PlanCopy.planView(freePlan(), NOW).ai)
    }

    /** A yearly term and the grace have no next grant: `resets_at` is null (API decided question 27). */
    @Test
    fun names_no_date_when_no_more_arrives_this_term() {
        assertEquals(
            "1${nbsp}741 AI actions left",
            PlanCopy.planView(teamsPlan().copy(ai = planAi(resetsAt = null)), NOW).ai,
        )
        assertEquals(
            "No AI actions left on this plan",
            PlanCopy.planView(teamsPlan().copy(ai = planAi(remaining = 0, resetsAt = null)), NOW).ai,
        )
    }

    @Test
    fun says_whose_the_actions_are_and_that_an_unbounded_pool_is_not_counted() {
        assertEquals(PlanCopy.AI_POOLED, PlanCopy.planView(teamsPlan(), NOW).aiNote)
        assertEquals(
            PlanCopy.AI_PER_PERSON,
            PlanCopy.planView(teamsPlan().copy(ai = planAi(pooled = false)), NOW).aiNote,
        )
        val unbounded =
            PlanCopy.planView(
                teamsPlan().copy(ai = planAi(remaining = null, granted = null, rolledOver = null)),
                NOW,
            )
        assertEquals(PlanCopy.AI_UNLIMITED, unbounded.ai)
        assertNull(unbounded.aiNote)
    }

    /**
     * **MUST-RUN mutation MA2.** Each refusal is worded by its reason, and the spec names the pair that must never
     * read the same: a key this server cannot verify and a key another account holds are different problems
     * with different fixes.
     * Mutation: the `plan_key_signature` arm of `keyRefusalLine` returns `KEY_CLAIMED` -> the signature row fails
     * on `assertEquals(PlanCopy.KEY_SIGNATURE, …)`. Nothing else produces `KEY_SIGNATURE`: it is returned by that
     * arm and no other.
     */
    @Test
    fun words_every_key_refusal_by_its_reason_and_a_forged_key_never_reads_as_a_claimed_one() {
        val cases: List<Pair<TaldroError, String>> =
            listOf(
                TaldroError.BadRequest(400, "x", "r", reason = "plan_key_malformed") to PlanCopy.KEY_MALFORMED,
                TaldroError.Forbidden(403, "x", "r", reason = "plan_key_signature") to PlanCopy.KEY_SIGNATURE,
                TaldroError.Forbidden(403, "x", "r", reason = "plan_key_unknown_version") to
                    PlanCopy.KEY_UNKNOWN_VERSION,
                TaldroError.Forbidden(403, "x", "r", reason = "plan_key_not_yet_valid") to PlanCopy.KEY_NOT_YET_VALID,
                TaldroError.Conflict("plan_key_claimed", 409, "x", "r") to PlanCopy.KEY_CLAIMED,
                TaldroError.Conflict("plan_key_superseded", 409, "x", "r") to PlanCopy.KEY_SUPERSEDED,
                TaldroError.Conflict("plan_instance_key", 409, "x", "r") to PlanCopy.INSTANCE_NOTE,
                TaldroError.PayloadTooLarge(413, "x", "r") to PlanCopy.KEY_MALFORMED,
                TaldroError.Server(501, "x", "r") to PlanCopy.KEY_UNAVAILABLE,
                TaldroError.BadRequest(400, "x", "r") to PlanCopy.KEY_FAILED,
                TaldroError.Forbidden(403, "x", "r", reason = "token_read_only") to PlanCopy.KEY_FAILED,
                TaldroError.Conflict("something_new", 409, "x", "r") to PlanCopy.KEY_FAILED,
                TaldroError.Server(502, "x", "r") to PlanCopy.KEY_FAILED,
                TaldroError.Network(IllegalStateException("offline")) to PlanCopy.KEY_FAILED,
                TaldroError.Timeout(null, "slow", null) to PlanCopy.KEY_FAILED,
                TaldroError.RateLimited(1800, 429, "x", "r") to "Too many tries from here. Try again in 30 minutes.",
            )
        cases.forEach { (error, line) -> assertEquals(line, PlanCopy.keyRefusalLine(error), "${error.code} $error") }
        assertNotEquals(PlanCopy.KEY_SIGNATURE, PlanCopy.KEY_CLAIMED)
    }

    /**
     * The redemption limit is per address and an hour long by default, so the wait is minutes: "in 1800 seconds"
     * is a sum, not an answer.
     * Mutation: always print seconds -> the 1800 assertion reads "in 1800 seconds".
     */
    @Test
    fun says_how_long_to_wait_in_words_a_person_reads() {
        assertEquals("Too many tries from here. Try again shortly.", PlanCopy.keyRateLimited(null))
        assertEquals("Too many tries from here. Try again shortly.", PlanCopy.keyRateLimited(0))
        assertEquals("Too many tries from here. Try again in 1 second.", PlanCopy.keyRateLimited(1))
        assertEquals("Too many tries from here. Try again in 42 seconds.", PlanCopy.keyRateLimited(42))
        assertEquals("Too many tries from here. Try again in a minute.", PlanCopy.keyRateLimited(60))
        assertEquals("Too many tries from here. Try again in 2 minutes.", PlanCopy.keyRateLimited(61))
        assertEquals("Too many tries from here. Try again in 30 minutes.", PlanCopy.keyRateLimited(1800))
    }

    @Test
    fun reads_a_failed_removal_the_same_way_and_a_lapsed_key_accepted_says_so() {
        assertEquals(
            PlanCopy.INSTANCE_NOTE,
            PlanCopy.releaseFailureLine(TaldroError.Conflict("plan_instance_key", 409, "x", "r")),
        )
        assertEquals(PlanCopy.KEY_UNAVAILABLE, PlanCopy.releaseFailureLine(TaldroError.Server(501, "x", "r")))
        assertEquals(PlanCopy.REMOVE_FAILED, PlanCopy.releaseFailureLine(TaldroError.Server(500, "x", "r")))
        assertEquals(
            PlanCopy.REMOVE_FAILED,
            PlanCopy.releaseFailureLine(TaldroError.Network(IllegalStateException("x"))),
        )
        assertEquals(PlanCopy.KEY_ACCEPTED, PlanCopy.keyAccepted(teamsPlan(), NOW))
        assertEquals(
            "Plan key accepted, but Acme GmbH’s plan expired on 1 Oct.",
            PlanCopy.keyAccepted(lapsedPlan(), NOW),
        )
    }

    /**
     * One reason, three situations, told apart by the numbers the refusal carries: an import says what it would
     * add, over the limit says read-only, at the limit says there is no room.
     * Mutation: drop the `used > limit` branch -> the over assertion reads the "no room" sentence.
     */
    @Test
    fun words_the_item_limit_from_the_numbers_it_carries() {
        assertEquals(
            "No room for more items: the plan covering this inventory allows 2${nbsp}000, and all of them are in " +
                "use. Deleting items and emptying the trash makes room.",
            PlanCopy.planRefusalLine(refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2000), now = NOW),
        )
        assertEquals(
            "This inventory is read-only for now: its plan allows 2${nbsp}000 items and 2${nbsp}104 are in use. " +
                "Nothing has been deleted, and export still works. Deleting items and emptying the trash makes it " +
                "editable again.",
            PlanCopy.planRefusalLine(refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2104), now = NOW),
        )
        assertEquals(
            "This archive holds 600 items, and your plan allows 2${nbsp}000 with 1${nbsp}500 already in use.",
            PlanCopy.planRefusalLine(
                refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 1500, adding = 600),
                now = NOW,
            ),
        )
        assertEquals(PlanCopy.ITEMS_REFUSED, PlanCopy.planRefusalLine(refused(PlanReason.ITEMS_EXCEEDED), now = NOW))
    }

    /**
     * The same `plan_seats_used` from four routes means four things, and only the screen knows which (web plan,
     * decided question 5).
     * Mutation: ignore `context` -> every row but the last two reads `SEATS_REFUSED`.
     */
    @Test
    fun words_a_seat_refusal_by_the_screen_it_happened_on() {
        val seats = refused(PlanReason.SEATS_USED, seats = 8, used = 8)
        assertEquals(PlanCopy.AI_SEATS_TAKEN, PlanCopy.planRefusalLine(seats, PlanContext.AI, NOW))
        assertEquals(PlanCopy.SEATS_JOIN_REFUSED, PlanCopy.planRefusalLine(seats, PlanContext.JOIN, NOW))
        assertEquals(PlanCopy.SEATS_REGISTER_REFUSED, PlanCopy.planRefusalLine(seats, PlanContext.REGISTER, NOW))
        assertEquals(
            "Every seat on this inventory’s plan is taken (8 of 8). Make someone a viewer or remove them to free a " +
                "seat.",
            PlanCopy.planRefusalLine(seats, PlanContext.PROMOTE, NOW),
        )
        assertEquals(PlanCopy.SEATS_REFUSED, PlanCopy.planRefusalLine(seats, PlanContext.NONE, NOW))
        assertEquals(
            PlanCopy.SEATS_REFUSED,
            PlanCopy.planRefusalLine(refused(PlanReason.SEATS_USED), PlanContext.PROMOTE, NOW),
        )
    }

    @Test
    fun words_the_three_ai_refusals_and_leaves_every_other_failure_alone() {
        assertEquals(
            "No AI actions left until 14 Nov",
            PlanCopy.planRefusalLine(
                refused(PlanReason.ALLOWANCE_USED, resetsAt = "2026-11-14T12:00:00Z"),
                PlanContext.AI,
                NOW,
            ),
        )
        assertEquals(
            "No AI actions left on this plan",
            PlanCopy.planRefusalLine(refused(PlanReason.ALLOWANCE_USED), PlanContext.AI, NOW),
        )
        assertEquals(
            "The plan that covered AI here expired on 1 Oct, so AI is paused.",
            PlanCopy.planRefusalLine(
                refused(PlanReason.EXPIRED, expiredAt = "2026-10-01T12:00:00Z"),
                PlanContext.AI,
                NOW,
            ),
        )
        assertEquals(PlanCopy.AI_LAPSED, PlanCopy.planRefusalLine(refused(PlanReason.EXPIRED), PlanContext.AI, NOW))
        assertEquals(PlanCopy.AI_NOT_INCLUDED, PlanCopy.planRefusalLine(refused(PlanReason.NO_AI), PlanContext.AI, NOW))
        assertNull(
            PlanCopy.planRefusalLine(
                TaldroError.Forbidden(403, "x", "r", reason = "ai_allowance_used"),
                PlanContext.AI,
                NOW,
            ),
        )
        assertNull(
            PlanCopy.planRefusalLine(TaldroError.Forbidden(403, "x", "r", reason = "plan_item_limit"), now = NOW),
        )
        assertNull(PlanCopy.planRefusalLine(TaldroError.Conflict("plan_key_claimed", 409, "x", "r"), now = NOW))
    }

    /** The reader's own plan is the lever for items and AI, never for a seat on somebody else's plan. */
    @Test
    fun offers_the_way_to_the_plan_only_where_the_plan_is_the_lever() {
        assertTrue(PlanCopy.offersPlanLink(refused(PlanReason.ITEMS_EXCEEDED)))
        assertTrue(PlanCopy.offersPlanLink(refused(PlanReason.ALLOWANCE_USED)))
        assertTrue(PlanCopy.offersPlanLink(refused(PlanReason.EXPIRED)))
        assertTrue(PlanCopy.offersPlanLink(refused(PlanReason.NO_AI)))
        assertFalse(PlanCopy.offersPlanLink(refused(PlanReason.SEATS_USED)))
        assertFalse(PlanCopy.offersPlanLink(TaldroError.Forbidden(403, "x", "r", reason = "token_read_only")))
    }

    @Test
    fun names_each_key_by_its_plan_licensee_and_term_and_its_state_when_it_is_not_in_force() {
        assertEquals("Teams — Acme GmbH, until 1 Oct 2027", PlanCopy.heldLine(heldPlan(), NOW))
        assertEquals(
            "Teams — Acme GmbH, until 1 Oct (expired, in grace)",
            PlanCopy.heldLine(heldPlan(status = PlanStatus.GRACE, expiresAt = at("2026-10-01T12:00:00Z")), NOW),
        )
        assertEquals(
            "Teams — Acme GmbH, until 1 Oct (expired)",
            PlanCopy.heldLine(heldPlan(status = PlanStatus.LAPSED, expiresAt = at("2026-10-01T12:00:00Z")), NOW),
        )
        assertEquals(
            "Home — Acme GmbH, until 1 Nov 2027 (not started yet)",
            PlanCopy.heldLine(
                heldPlan(
                    plan = PlanName.HOME,
                    status = PlanStatus.NOT_YET_VALID,
                    expiresAt = at("2027-11-01T12:00:00Z"),
                ),
                NOW,
            ),
        )
    }

    /** The confirmation says the one thing that makes removing safe: it can be pasted back. */
    @Test
    fun names_the_key_a_removal_is_about_and_says_it_can_be_pasted_back() {
        val h = heldPlan(plan = PlanName.HOME, licensee = "The Schauers")
        assertEquals("Remove the Home key for The Schauers", PlanCopy.removeActionLabel(h))
        assertEquals(
            "This account stops using Home for The Schauers on this server. Nothing is deleted and nothing is " +
                "reset: paste the same key again at any time and the plan picks up where it left off.",
            PlanCopy.removeBody(h),
        )
    }

    /**
     * Every surface that prints `error.message` speaks the plan's words because the message IS the sentence
     * (plans plan, decided question 6). The API's words stay on `apiMessage` and nothing shows them.
     * Mutation: `override val message: String get() = apiMessage` in `PlanRefused` -> the first assertion reads
     * "the API said this".
     */
    @Test
    fun a_plan_refusal_s_message_is_the_plan_s_sentence() {
        val over = refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2104)
        assertEquals(PlanCopy.itemsOverRefused(2000, 2104), over.message)
        assertEquals("the API said this", (over as TaldroError.PlanRefused).apiMessage)
        assertEquals(PlanCopy.SEATS_REFUSED, refused(PlanReason.SEATS_USED, seats = 8, used = 8).message)
        assertEquals("forbidden", over.code)
    }

    /**
     * Nothing in the app may invite buying (owner, 2026-10-13; App Store guideline 3.1.1, Play payments policy):
     * purchasing a plan is not possible yet. The key hints, the status lines, the seat and AI lines and the taste
     * counter are checked against the words that point at a purchase. The web's `copy.test.ts` checks every export.
     * Mutation: restore KEY_HINT_FREE to "Bought Home or Teams? The key arrives by mail. ..." -> this test names it.
     */
    @Test
    fun says_nothing_that_invites_buying() {
        val buying =
            Regex(
                "\\b(buy|bought|purchas\\w*|invoices?|price[sd]?|pricing|upgrade\\w*|checkout|paid|pay|renew\\w*|" +
                    "subscri\\w*|free AI)\\b|€",
                RegexOption.IGNORE_CASE,
            )
        val lines =
            listOf(
                PlanCopy.KEY_HEADING,
                PlanCopy.KEY_DESCRIPTION,
                PlanCopy.KEY_HINT_FREE,
                PlanCopy.KEY_HINT_RENEWAL,
                PlanCopy.KEY_MALFORMED,
                PlanCopy.KEY_CLAIMED,
                PlanCopy.KEY_REMOVED,
                PlanCopy.SEATS_MEMBERS_NOTE,
                PlanCopy.AI_LAPSED,
                PlanCopy.AI_LAPSED_ACCOUNT,
                PlanCopy.AI_NOT_INCLUDED,
                PlanCopy.AI_UNLIMITED,
                PlanCopy.PLAN_UNAVAILABLE,
                PlanCopy.activeStatus(at("2027-10-01T12:00:00Z"), NOW),
                PlanCopy.graceStatus(at("2026-10-01T12:00:00Z"), at("2026-10-15T12:00:00Z"), NOW),
                PlanCopy.aiExpired(at("2026-10-01T12:00:00Z"), NOW),
                PlanCopy.seatsPromoteRefused(8, 8),
                com.taldro.app.ai.AiCopy.EXHAUSTED,
                com.taldro.app.ai.AiCopy
                    .aiActionsLeft(1),
                com.taldro.app.ai.AiCopy
                    .aiActionsLeft(25),
            )
        assertEquals(emptyList(), lines.filter { buying.containsMatchIn(it) })
    }
}
