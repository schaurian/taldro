package com.taldro.app.plan

import com.taldro.app.api.generated.models.PlanName
import com.taldro.app.api.generated.models.PlanStatus
import com.taldro.app.fake.NOW
import com.taldro.app.fake.at
import com.taldro.app.fake.heldPlan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * All 95 entries of the wording table (`docs/superpowers/plans/2026-09-21-plans-web.md`, decided question 1),
 * pinned against `PlanCopy` by id, in the table's order, character for character: U+00A0 in numbers, U+2019 in
 * "Acme GmbH’s", U+2014 in the About line.
 *
 * This file is the reason the two clients are one product. The strings were written once, in the web lane's
 * plan, and are copied here; a test that merely asserted "some message appears" would let the two drift apart,
 * and the drift would be invisible on either client alone. A string that has to change changes in that table
 * and in `ui/web/src/plan/copy.ts` in the same week, or it does not change.
 * Mutation: change any one character of any entry in `PlanCopy` -> the assertion under its id fails.
 */
class PlanCopyMappingTest {
    private val nbsp = " "
    private val oct1 = at("2026-10-01T12:00:00Z")
    private val oct15 = at("2026-10-15T12:00:00Z")
    private val nov1 = at("2026-11-01T12:00:00Z")
    private val nov14 = at("2026-11-14T12:00:00Z")
    private val oct1next = at("2027-10-01T12:00:00Z")

    @Test
    fun plan_names_and_the_about_line() {
        assertEquals("Free", PlanCopy.PLAN_NAMES[PlanName.FREE]) // plan.name.free
        assertEquals("Home", PlanCopy.PLAN_NAMES[PlanName.HOME]) // plan.name.home
        assertEquals("Teams", PlanCopy.PLAN_NAMES[PlanName.TEAMS]) // plan.name.teams
        assertEquals("Enterprise", PlanCopy.PLAN_NAMES[PlanName.ENTERPRISE]) // plan.name.enterprise
        assertEquals("Free, for personal use", PlanCopy.FREE_ABOUT) // plan.about.free
        assertEquals(
            "Licensed to Acme GmbH — Teams, 8 seats",
            PlanCopy.licensedLine("Acme GmbH", PlanName.TEAMS, 8),
        ) // plan.about.licensed
        assertEquals(
            "Licensed to Acme GmbH — Home, 1 seat",
            PlanCopy.licensedLine("Acme GmbH", PlanName.HOME, 1),
        ) // plan.about.licensed_one_seat
        assertEquals(
            "Licensed to Acme GmbH — Enterprise",
            PlanCopy.licensedLine("Acme GmbH", PlanName.ENTERPRISE, 0),
        ) // plan.about.licensed_no_seat_limit
        assertEquals(
            "Licensed to Acme GmbH — Enterprise",
            PlanCopy.licensedLine("Acme GmbH", PlanName.ENTERPRISE, null),
        ) // plan.about.licensed_no_seat_limit
        assertEquals(" — expired, grace until 15 Oct", PlanCopy.graceSuffix(oct15, NOW)) // plan.about.grace_suffix
        assertEquals(
            "Acme GmbH’s plan expired on 1 Oct.",
            PlanCopy.lapsedNote("Acme GmbH", oct1, NOW),
        ) // plan.about.lapsed_note
        assertEquals(
            "Acme GmbH’s plan starts on 1 Nov.",
            PlanCopy.notYetValidNote("Acme GmbH", nov1, NOW),
        ) // plan.about.not_yet_valid_note
    }

    @Test
    fun the_status_line() {
        assertEquals("Active. Renews on 1 Oct 2027.", PlanCopy.activeStatus(oct1next, NOW)) // plan.status.active
        assertEquals(
            "Your plan expired on 1 Oct; it renews when the invoice is paid. Nothing changes until 15 Oct.",
            PlanCopy.graceStatus(oct1, oct15, NOW),
        ) // plan.status.grace
        assertEquals(
            "This plan lapsed on 15 Oct. AI is paused and the Free limit of 2${nbsp}000 items applies. Nothing has " +
                "been deleted.",
            PlanCopy.lapsedStatus(oct15, 2000, NOW),
        ) // plan.status.lapsed
        assertEquals(
            "This plan starts on 1 Nov. Until then the Free tier applies.",
            PlanCopy.notYetValidStatus(nov1, NOW),
        ) // plan.status.not_yet_valid
    }

    @Test
    fun seats() {
        assertEquals("Seats", PlanCopy.SEATS_HEADING) // plan.seats.heading
        assertEquals("6 of 8 seats taken", PlanCopy.membersSeats(6, 8)) // plan.seats.members
        assertEquals(
            "A seat is a member who can edit. Viewers are free.",
            PlanCopy.SEATS_MEMBERS_NOTE,
        ) // plan.seats.members_note
        assertEquals(
            "12 members who can edit, no seat limit",
            PlanCopy.membersNoLimit(12),
        ) // plan.seats.members_no_limit
        assertEquals(
            "1 member who can edit, no seat limit",
            PlanCopy.membersNoLimit(1),
        ) // plan.seats.members_no_limit_one
        assertEquals(
            "More members can edit than the plan has seats. Nobody has lost access, and nobody new can be made an " +
                "editor until fewer than 8 can edit.",
            PlanCopy.seatsOver(8),
        ) // plan.seats.over
        assertEquals(
            "2 of 2 people using AI this month",
            PlanCopy.aiUsersSeats(2, 2, PlanCopy.THIS_MONTH),
        ) // plan.seats.ai_users
        assertEquals(
            "0 of 1 person using AI this month",
            PlanCopy.aiUsersSeats(0, 1, PlanCopy.THIS_MONTH),
        ) // plan.seats.ai_users_one_seat
        assertEquals(
            "A person takes a seat with their first AI action this year.",
            PlanCopy.aiUsersNote(PlanCopy.THIS_YEAR),
        ) // plan.seats.ai_users_note
        assertEquals("this month", PlanCopy.THIS_MONTH) // plan.period.this_month
        assertEquals("this year", PlanCopy.THIS_YEAR) // plan.period.this_year
    }

    @Test
    fun items() {
        assertEquals("Items", PlanCopy.ITEMS_HEADING) // plan.items.heading
        assertEquals("18${nbsp}432 of 20${nbsp}000 items", PlanCopy.itemsCount(18432, 20000)) // plan.items.count
        assertEquals("18${nbsp}432 items, no limit", PlanCopy.itemsNoLimit(18432)) // plan.items.no_limit
        assertEquals("1 item, no limit", PlanCopy.itemsNoLimit(1)) // plan.items.no_limit_one
        assertEquals("Items used", PlanCopy.ITEMS_BAR_LABEL) // plan.items.bar_label
        assertEquals(
            "At the limit: new items cannot be added until some are deleted and the trash is emptied.",
            PlanCopy.ITEMS_FULL,
        ) // plan.items.full
        assertEquals(
            "Over the limit, so everything on this plan is read-only: nothing can be added or changed until there " +
                "are 20${nbsp}000 or fewer. Nothing has been deleted, and export still works. Deleting items and " +
                "emptying the trash brings the count down.",
            PlanCopy.itemsOver(20000),
        ) // plan.items.over
    }

    @Test
    fun ai() {
        assertEquals("AI", PlanCopy.AI_HEADING) // plan.ai.heading
        assertEquals("1${nbsp}741 AI actions left until 14 Nov", PlanCopy.actionsLeft(1741, nov14, NOW)) // plan.ai.left
        assertEquals("1 AI action left until 14 Nov", PlanCopy.actionsLeft(1, nov14, NOW)) // plan.ai.left_one
        assertEquals("1${nbsp}741 AI actions left", PlanCopy.actionsLeft(1741, null, NOW)) // plan.ai.left_no_reset
        assertEquals("1 AI action left", PlanCopy.actionsLeft(1, null, NOW)) // plan.ai.left_one_no_reset
        assertEquals("No AI actions left until 14 Nov", PlanCopy.noActionsLeft(nov14, NOW)) // plan.ai.none_left
        assertEquals("No AI actions left on this plan", PlanCopy.noActionsLeft(null, NOW)) // plan.ai.none_left_no_reset
        assertEquals("AI actions are not counted on this plan.", PlanCopy.AI_UNLIMITED) // plan.ai.unlimited
        assertEquals("Shared by everyone on this plan.", PlanCopy.AI_POOLED) // plan.ai.pooled
        assertEquals("Each person on this plan has their own.", PlanCopy.AI_PER_PERSON) // plan.ai.per_person
        assertEquals(
            "The plan that paid for AI here has expired, so AI is paused.",
            PlanCopy.AI_LAPSED,
        ) // plan.ai.lapsed
        assertEquals("Your plan has expired, so AI is paused.", PlanCopy.AI_LAPSED_ACCOUNT) // plan.ai.lapsed_account
        assertEquals(
            "The plan that paid for AI here expired on 1 Oct, so AI is paused.",
            PlanCopy.aiExpired(oct1, NOW),
        ) // plan.ai.expired
        assertEquals(
            "Every AI seat on this plan is taken by someone else.",
            PlanCopy.AI_SEATS_TAKEN,
        ) // plan.ai.seats_taken
        assertEquals(
            "The plan covering this inventory does not include AI.",
            PlanCopy.AI_NOT_INCLUDED,
        ) // plan.ai.not_included
        assertEquals("Your plan does not include AI.", PlanCopy.AI_NOT_INCLUDED_ACCOUNT) // plan.ai.not_included_account
    }

    @Test
    fun refusals_on_existing_screens() {
        assertEquals(
            "No room for more items: the plan covering this inventory allows 2${nbsp}000, and all of them are in " +
                "use. Deleting items and emptying the trash makes room.",
            PlanCopy.itemsFullRefused(2000),
        ) // plan.refusal.items_full
        assertEquals(
            "This inventory is read-only for now: its plan allows 2${nbsp}000 items and 2${nbsp}104 are in use. " +
                "Nothing has been deleted, and export still works. Deleting items and emptying the trash makes it " +
                "editable again.",
            PlanCopy.itemsOverRefused(2000, 2104),
        ) // plan.refusal.items_over
        assertEquals(
            "This archive holds 600 items, and your plan allows 2${nbsp}000 with 1${nbsp}500 already in use.",
            PlanCopy.itemsImportRefused(600, 2000, 1500),
        ) // plan.refusal.items_import
        assertEquals(
            "No room for more items on the plan covering this inventory.",
            PlanCopy.ITEMS_REFUSED,
        ) // plan.refusal.items
        assertEquals(
            "Every seat on this inventory’s plan is taken, so you cannot join as someone who can edit. Ask an owner " +
                "to free a seat, or to invite you as a viewer.",
            PlanCopy.SEATS_JOIN_REFUSED,
        ) // plan.refusal.seats_join
        assertEquals(
            "Every seat on that inventory’s plan is taken, so this invite cannot be used right now and no account " +
                "was created. Ask whoever invited you to free a seat, or to send a viewer invite.",
            PlanCopy.SEATS_REGISTER_REFUSED,
        ) // plan.refusal.seats_register
        assertEquals(
            "Every seat on this inventory’s plan is taken (8 of 8). Make someone a viewer or remove them to free a " +
                "seat, or add seats to the plan.",
            PlanCopy.seatsPromoteRefused(8, 8),
        ) // plan.refusal.seats_promote
        assertEquals("Every seat on this inventory’s plan is taken.", PlanCopy.SEATS_REFUSED) // plan.refusal.seats
        assertEquals("See your plan", PlanCopy.PLAN_LINK) // plan.refusal.link
    }

    @Test
    fun the_plan_screen_and_the_settings_group() {
        assertEquals("Your plan", PlanCopy.PLAN_TITLE) // plan.page.title
        assertEquals("Plans are not available on this server yet.", PlanCopy.PLAN_UNAVAILABLE) // plan.page.unavailable
        assertEquals("Plan", PlanCopy.PLAN_CARD_TITLE) // plan.card.title
        assertEquals("Plan details and key", PlanCopy.PLAN_CARD_LINK) // plan.card.link
    }

    @Test
    fun entering_a_key() {
        assertEquals("Enter a plan key", PlanCopy.KEY_HEADING) // plan.key.heading
        assertEquals("Plan key", PlanCopy.KEY_LABEL) // plan.key.label
        assertEquals(
            "Paste the key from your mail. Spaces and line breaks are removed.",
            PlanCopy.KEY_DESCRIPTION,
        ) // plan.key.description
        assertEquals("taldro-plan-v1.…", PlanCopy.KEY_PLACEHOLDER) // plan.key.placeholder
        assertEquals("Use this key", PlanCopy.KEY_SUBMIT) // plan.key.submit
        assertEquals("Checking the key…", PlanCopy.KEY_SUBMITTING) // plan.key.submitting
        assertEquals(
            "Bought Home or Teams? The key arrives by mail. Paste it here to use the plan on this account.",
            PlanCopy.KEY_HINT_FREE,
        ) // plan.key.hint_free
        assertEquals(
            "A renewal arrives as a new key. Paste it here and it takes over from the one it renews.",
            PlanCopy.KEY_HINT_RENEWAL,
        ) // plan.key.hint_renewal
        assertEquals("Plan key accepted.", PlanCopy.KEY_ACCEPTED) // plan.key.accepted
        assertEquals(
            "Plan key accepted, but Acme GmbH’s plan expired on 1 Oct.",
            PlanCopy.keyAcceptedLapsed("Acme GmbH", oct1, NOW),
        ) // plan.key.accepted_lapsed
        assertEquals(
            "This server’s plan is set by its operator and covers every account here. There is no key to enter.",
            PlanCopy.INSTANCE_NOTE,
        ) // plan.key.instance
    }

    @Test
    fun key_refusals() {
        assertEquals(
            "That is not a plan key. Paste the whole key from your mail; it starts with taldro-plan-v1.",
            PlanCopy.KEY_MALFORMED,
        ) // plan.key.refusal.malformed
        assertEquals(
            "This key could not be verified. Check that the whole key was pasted exactly as it arrived.",
            PlanCopy.KEY_SIGNATURE,
        ) // plan.key.refusal.signature
        assertEquals(
            "This key needs a newer version of taldro than this server runs.",
            PlanCopy.KEY_UNKNOWN_VERSION,
        ) // plan.key.refusal.unknown_version
        assertEquals(
            "This key’s term has not started yet. Enter it on or after its start date.",
            PlanCopy.KEY_NOT_YET_VALID,
        ) // plan.key.refusal.not_yet_valid
        assertEquals(
            "This key is already in use by another account. If that is a mistake, reply to the mail the key came in.",
            PlanCopy.KEY_CLAIMED,
        ) // plan.key.refusal.claimed
        assertEquals(
            "This account already uses a newer key for the same plan, so this older one was not applied.",
            PlanCopy.KEY_SUPERSEDED,
        ) // plan.key.refusal.superseded
        assertEquals(
            "Too many tries from here. Try again in 42 seconds.",
            PlanCopy.keyRateLimited(42),
        ) // plan.key.refusal.rate_limited
        assertEquals(
            "Plan keys cannot be entered on this server yet.",
            PlanCopy.KEY_UNAVAILABLE,
        ) // plan.key.refusal.unavailable
        assertEquals(
            "The key could not be checked just now. Try again in a moment.",
            PlanCopy.KEY_FAILED,
        ) // plan.key.refusal.failed
    }

    @Test
    fun keys_held_and_removing_one() {
        val teams = heldPlan(expiresAt = oct1next)
        assertEquals("Your plan keys", PlanCopy.HELD_HEADING) // plan.held.heading
        assertEquals("Teams — Acme GmbH, until 1 Oct 2027", PlanCopy.heldLine(teams, NOW)) // plan.held.row
        assertEquals(
            "Teams — Acme GmbH, until 1 Oct (expired, in grace)",
            PlanCopy.heldLine(heldPlan(status = PlanStatus.GRACE, expiresAt = oct1), NOW),
        ) // plan.held.status.grace
        assertEquals(
            "Teams — Acme GmbH, until 1 Oct (expired)",
            PlanCopy.heldLine(heldPlan(status = PlanStatus.LAPSED, expiresAt = oct1), NOW),
        ) // plan.held.status.lapsed
        assertEquals(
            "Teams — Acme GmbH, until 1 Nov (not started yet)",
            PlanCopy.heldLine(heldPlan(status = PlanStatus.NOT_YET_VALID, expiresAt = nov1), NOW),
        ) // plan.held.status.not_yet_valid
        assertEquals("Remove key…", PlanCopy.REMOVE_ACTION) // plan.remove.action
        assertEquals(
            "Remove the Teams key for Acme GmbH",
            PlanCopy.removeActionLabel(teams),
        ) // plan.remove.action_label
        assertEquals("Remove this plan key?", PlanCopy.REMOVE_TITLE) // plan.remove.title
        assertEquals(
            "This account stops using Teams for Acme GmbH on this server. Nothing is deleted and nothing is reset: " +
                "paste the same key again at any time and the plan picks up where it left off.",
            PlanCopy.removeBody(teams),
        ) // plan.remove.body
        assertEquals("Remove key", PlanCopy.REMOVE_CONFIRM) // plan.remove.confirm
        assertEquals(
            "Plan key removed. Paste it again at any time to use the plan here.",
            PlanCopy.KEY_REMOVED,
        ) // plan.remove.done
        assertEquals("That key was already removed.", PlanCopy.KEY_ALREADY_REMOVED) // plan.remove.already
        assertEquals(
            "The key could not be removed just now. Try again in a moment.",
            PlanCopy.REMOVE_FAILED,
        ) // plan.remove.failed
    }
}
