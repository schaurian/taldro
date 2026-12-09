package com.taldro.app.ai

import com.taldro.app.api.generated.models.OpKind
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.net.TaldroError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every word of AI slice 2, pinned character for character against the web's `ui/web/src/ai/copy.ts`.
 *
 * This file is the reason the two clients are one product. The strings are written once in the web lane's plan
 * and copied here; a test that merely asserted "some message appears" would let the two drift into two
 * products, and the drift would be invisible on either one alone. If a string here has to change, it changes
 * in `ui/web/src/ai/copy.ts` in the same week or it does not change.
 */
class AiCopyMappingTest {
    /**
     * The counter this slice renames, because the number counts questions as well as drafts: one question is
     * one AI action against the same ledger, and a name that said `counter` on the draft screen hid that.
     * Mutation: drop the `left == 1L` branch -> the first assertion reads "1 AI actions left".
     */
    @Test
    fun the_counter_and_the_two_refusals_count_actions_now() {
        assertEquals("1 AI action left", AiCopy.aiActionsLeft(1))
        assertEquals("0 AI actions left", AiCopy.aiActionsLeft(0))
        assertEquals("12 AI actions left", AiCopy.aiActionsLeft(12))
        assertEquals("Your AI actions are used up.", AiCopy.EXHAUSTED)
        assertEquals("Confirm your email address to use AI.", AiCopy.UNVERIFIED)
        assertEquals("AI", AiCopy.AI_CARD_TITLE)
    }

    @Test
    fun every_word_of_asking_is_the_web_s_word() {
        assertEquals("Ask taldro", AiCopy.ASK_NAV)
        assertEquals("Ask taldro", AiCopy.ASK_HEADING)
        assertEquals("Your question", AiCopy.ASK_LABEL)
        assertEquals("Where is the cordless drill?", AiCopy.ASK_PLACEHOLDER)
        assertEquals("Ask", AiCopy.ASK_SEND)
        assertEquals("Asking…", AiCopy.ASK_SENDING)
        assertEquals("Looking through this inventory…", AiCopy.ASK_THINKING)
        assertEquals(
            "Ask about anything in this inventory — where something is, what is in a box, how many you have.",
            AiCopy.ASK_EMPTY,
        )
        assertEquals("No answer this time", AiCopy.ASK_FAILED)
        assertEquals("You", AiCopy.TURN_YOU)
        assertEquals("taldro", AiCopy.TURN_TALDRO)
        assertEquals("Items this answer is about", AiCopy.ANSWER_ITEMS_LABEL)
        assertEquals("New conversation", AiCopy.NEW_CONVERSATION)
    }

    /**
     * The new-item form's words, from `ui/web/src/ai/copy.ts` (ids `newitem.photo`, `newitem.what`,
     * `newitem.where`, `newitem.details`, `draft.clear`). `SECTION_WHERE` is asserted although no Android
     * screen draws it: the mapping is one to one with the table, and a table entry this client silently
     * dropped would be the drift this file exists to catch.
     * Mutation (MD3's twin): change `draftedClear` to `"Clear"` -> the fifth assertion fails.
     */
    @Test
    fun every_word_of_the_new_item_form_is_the_web_s_word() {
        assertEquals("Photo", AiCopy.SECTION_PHOTO)
        assertEquals("What it is", AiCopy.SECTION_WHAT)
        assertEquals("Where and how many", AiCopy.SECTION_WHERE)
        assertEquals("Details", AiCopy.SECTION_DETAILS)
        assertEquals("Clear the drafted Name", AiCopy.draftedClear("Name"))
        assertEquals("Clear the drafted Description", AiCopy.draftedClear("Description"))
        assertEquals("drafted", AiCopy.MARK)
    }

    @Test
    fun every_word_of_the_conversations_list_is_the_web_s_word() {
        assertEquals("Earlier conversations", AiCopy.THREADS_HEADING)
        assertEquals("No conversations yet.", AiCopy.THREADS_EMPTY)
        assertEquals("Delete this conversation", AiCopy.THREAD_DELETE)
        assertEquals("Delete all conversations", AiCopy.THREADS_DELETE_ALL)
        assertEquals("Delete all conversations?", AiCopy.THREADS_DELETE_ALL_TITLE)
        assertEquals(
            "Every conversation you have had about this inventory is removed from the server. " +
                "This cannot be undone.",
            AiCopy.THREADS_DELETE_ALL_BODY,
        )
        assertEquals("Delete them all", AiCopy.THREADS_DELETE_ALL_CONFIRM)
        assertEquals(
            "Only you can see these conversations. Your questions and taldro’s answers are kept on this " +
                "server so you can pick one up again, and are deleted after a while without use. You can " +
                "delete one, or all of them, at any time.",
            AiCopy.THREAD_PRIVACY,
        )
    }

    /**
     * Review r1, #10: the web's `threadPrivacy` with the server's own number of days.
     * Mutation: hard-code 30 in `AiCopy.threadPrivacy` -> the 45 assertion fails.
     */
    @Test
    fun the_retention_sentence_names_the_servers_days() {
        assertTrue(AiCopy.threadPrivacy(45).contains("and are deleted after 45 days without use."))
        assertTrue(AiCopy.threadPrivacy(1).contains("after 1 day without use."))
        assertTrue(AiCopy.threadPrivacy(0).contains("and stay until you delete them."))
        assertEquals(AiCopy.THREAD_PRIVACY, AiCopy.threadPrivacy(null))
    }

    /**
     * The trash's line, the web's `trashRetentionLine`; null (no line) when the server does not say.
     * Mutation: return the 0 sentence for every number -> the 45 assertion fails.
     */
    @Test
    fun the_trash_names_the_servers_days() {
        assertEquals("Trashed items are removed for good after 45 days.", com.taldro.app.ui.text.TrashCopy.retention(45))
        assertEquals("Trashed items stay until you empty the trash.", com.taldro.app.ui.text.TrashCopy.retention(0))
        assertEquals(null, com.taldro.app.ui.text.TrashCopy.retention(null))
    }

    /**
     * Android takes the already-formatted phrase rather than an ISO string, because `ui/text/Dates.kt` owns
     * every relative phrase this product prints and takes a clock so a test can pin one without a clock. The
     * SENTENCE is the web's; only the argument differs.
     * Mutation: return the phrase without the prefix -> both assertions fail.
     */
    @Test
    fun a_row_says_when_it_was_last_used() {
        assertEquals("Last used 2 days ago", AiCopy.threadWhen("2 days ago"))
        assertEquals("Last used just now", AiCopy.threadWhen("just now"))
    }

    /**
     * The owner's rule of 2026-09-22, on this client, pinned to the web's own map.
     *
     * The ids and the strings are `ui/web/src/ai/copy.ts`'s `AI_SPENDING_CONTROLS`, copied here character for
     * character. Two clients that disagree about what a button is called are two products; this is the file
     * that stops that, and it has to be a table rather than four loose assertions so that a control added on
     * one side and forgotten on the other is a failing map instead of a silent gap.
     *
     * The web proves the map COMPLETE by reading its own client: every `ai/…` route the SPA posts to has a
     * control named for it (`copy.test.ts`, "names a control for every AI call this client can make"). This
     * source set compiles for iOS as well as Android and cannot read files, so completeness arrives here the
     * only way it can -- by being equal, entry for entry, to the table that was proved complete there.
     * Mutation (MN3): change `AiCopy.ACTION` alone -> the `draft.action` entry fails.
     * Mutation: delete an entry from `AiCopy.AI_SPENDING_CONTROLS` -> the map equality fails on the missing key.
     */
    @Test
    fun the_spending_controls_read_the_same_on_both_clients() {
        assertEquals(
            mapOf(
                "draft.action" to "AI draft from photo",
                "draft.switch" to "AI draft from photos automatically",
                // The owner's 2026-12-09 exception: the feature's own name and a plain "Ask", on a screen
                // whose subject is the AI. Every other control here still says AI.
                "ask.entry" to "Ask taldro",
                "ask.send" to "Ask",
                // FIVE since the find surface (#342). The option on Look up opens a camera and a provider
                // call, so it says AI like every other control that spends.
                "find.option" to "AI photo",
                // TWELVE since receipt intake (#377): the web's `RECEIPT_SPENDING_IDS`, all on `ai/receipt`.
                "receipt.entry" to "AI read a receipt",
                "receipt.entryItem" to "AI add receipt",
                "receipt.entryHere" to "AI add from receipt here",
                "receipt.mode" to "Receipt (AI)",
                "receipt.share" to "Read receipt (AI)",
                "receipt.read" to "Read with AI",
                "receipt.tryAgain" to "Try again (AI)",
            ),
            AiCopy.AI_SPENDING_CONTROLS,
        )
        // The screen and its way in share one name since 2026-12-09.
        assertEquals("Ask taldro", AiCopy.ASK_HEADING)
    }

    /**
     * Find by photo (#342): the fourteen entries of `ui/web/src/ai/copy.ts`'s find section, character for
     * character, in the order the table lists them.
     *
     * Android writes NO wording of its own. These strings were decided in the web lane's table and copied
     * here; if one has to change it changes there and here in the same wave, and this is the file that makes
     * a one-sided change a red test rather than two products.
     * Mutation: drop the space from "AI photo" -> the first assertion fails, and so does the spending map.
     * Mutation: `findNoneBody` without the trailing full stop -> the tenth fails.
     */
    @Test
    fun every_word_of_finding_by_photo_is_the_web_s_word() {
        assertEquals("AI photo", AiCopy.FIND_OPTION)
        assertEquals("Take a photo of the thing and taldro looks for it in this inventory.", AiCopy.FIND_HINT)
        assertEquals("Found with AI", AiCopy.FIND_TITLE)
        assertEquals("Looking for it in this inventory…", AiCopy.FIND_WORKING)
        assertEquals("Looks like: Bohrmaschine", AiCopy.findSure("Bohrmaschine"))
        assertEquals("Not it?", AiCopy.FIND_NOT_IT)
        assertEquals("Could be one of these", AiCopy.FIND_MAYBE)
        assertEquals("Things this could be", AiCopy.FIND_LIST_LABEL)
        assertEquals("Nothing you have matches", AiCopy.FIND_NONE_TITLE)
        assertEquals(
            "Nothing in this inventory is close to Espressomaschine.",
            AiCopy.findNoneBody("Espressomaschine"),
        )
        assertEquals("Create it from this photo", AiCopy.FIND_CREATE)
        assertEquals("Try another photo", AiCopy.FIND_AGAIN)
        assertEquals("No match this time", AiCopy.FIND_FAILED)
        assertEquals("This server matches on words only, so this is a guess.", AiCopy.FIND_WORDS_NOTE)
    }

    /**
     * A find fails the way a draft and a question do: only the two 403 reasons get a sentence of their own,
     * because only they tell somebody something they can go and do. Everything else -- the provider, a busy
     * instance, the limiter, a timeout, a phone with no signal, and the `501` this route answers between the
     * contract and its implementation -- is ONE line, and nobody is ever shown "not implemented".
     * Mutation: return `AiCopy.FAILED` (the draft's words) as the fall-through -> every row of the list fails.
     */
    @Test
    fun every_failure_of_a_find_gets_its_line() {
        val used = TaldroError.Forbidden(403, "no", null, reason = AiCopy.REASON_ALLOWANCE_USED)
        val unverified = TaldroError.Forbidden(403, "no", null, reason = AiCopy.REASON_EMAIL_UNVERIFIED)
        assertEquals(AiCopy.EXHAUSTED, AiCopy.noticeForFind(used))
        assertEquals(AiCopy.UNVERIFIED, AiCopy.noticeForFind(unverified))
        listOf(
            TaldroError.Server(502, "upstream", null),
            TaldroError.Server(503, "busy", null, reason = "ai_busy"),
            TaldroError.Server(501, "not yet", null),
            TaldroError.RateLimited(41, 429, "slow down", null),
            TaldroError.Timeout(null, "took too long", null),
            TaldroError.Network(IllegalStateException("no route")),
            TaldroError.Forbidden(403, "viewer", null),
        ).forEach { assertEquals(AiCopy.FIND_FAILED, AiCopy.noticeForFind(it), it.code) }
    }

    /**
     * The free half of the rule: searching by meaning runs in the API process, needs no provider and bills
     * nothing, so it is not an AI control and does not say so.
     * Mutation (MN2 on this client): add `AiCopy.MEANING_HEADING` to the map -> the map equality above fails
     * on the extra key, and this fails on the membership.
     */
    @Test
    fun the_free_search_by_meaning_is_not_an_ai_control() {
        assertEquals("Close in meaning", AiCopy.MEANING_HEADING)
        assertEquals(false, AiCopy.AI_SPENDING_CONTROLS.containsValue(AiCopy.MEANING_HEADING))
        assertEquals(false, AiCopy.AI_SPENDING_CONTROLS.containsValue(AiCopy.MEANING_MARK))
    }

    @Test
    fun every_word_of_searching_by_meaning_is_the_web_s_word() {
        assertEquals("Close in meaning", AiCopy.MEANING_HEADING)
        assertEquals("matched by meaning", AiCopy.MEANING_MARK)
        assertEquals("Could not look by meaning this time", AiCopy.MEANING_FAILED)
        assertEquals("Nothing in here is close in meaning either.", AiCopy.NOTHING_BY_MEANING)
        assertEquals("No items match “xyzzyqq”", AiCopy.noItemsMatch("xyzzyqq"))
    }

    /**
     * The same rule slice 1 wrote for drafts, with the ask's own fallback sentence. Only the two 403 reasons
     * get a line of their own, because only they tell somebody something they can do; the provider being down,
     * the instance being busy, the limiter, a timeout and a phone with no signal are one fact from where the
     * person is standing, and five sentences for it would be five guesses about what to try next.
     * Mutation: return `AiCopy.FAILED` (the draft's words) as the fallback -> the last assertion fails.
     */
    @Test
    fun every_failure_of_an_ask_gets_its_line() {
        val used = TaldroError.Forbidden(403, "no", null, reason = AiCopy.REASON_ALLOWANCE_USED)
        val unverified = TaldroError.Forbidden(403, "no", null, reason = AiCopy.REASON_EMAIL_UNVERIFIED)
        assertEquals(AiCopy.EXHAUSTED, AiCopy.noticeForAsk(used))
        assertEquals(AiCopy.UNVERIFIED, AiCopy.noticeForAsk(unverified))
        listOf(
            TaldroError.Server(502, "upstream", null),
            TaldroError.Server(503, "busy", null, reason = "ai_busy"),
            TaldroError.Server(501, "not yet", null),
            TaldroError.RateLimited(41, 429, "slow down", null),
            TaldroError.Timeout(null, "took too long", null),
            TaldroError.Network(IllegalStateException("no route")),
            TaldroError.Forbidden(403, "viewer", null),
        ).forEach { assertEquals(AiCopy.ASK_FAILED, AiCopy.noticeForAsk(it), it.code) }
    }

    /**
     * Ask actions (#460): THE wording table is the web's `ASK_ACTION_COPY` (`ui/web/src/ai/copy.ts`), and the
     * right-hand side below is `copy.test.ts`'s "says exactly the table, id for id", copied value for value. The
     * left-hand side renders each id through [AiCopy] with the web's own sample arguments.
     * Mutation (MD4): change one `AiCopy` action string (e.g. `ACTION_UNDONE` to "Undone") -> this fails.
     */
    @Test
    fun every_word_of_a_proposal_is_the_web_s_word() {
        assertEquals(webActionSamples, androidActionSamples())
        // The singular and plural forms and the path rule the samples do not reach.
        assertEquals(
            "Move the 1 thing in Box 3 (Basement) → Attic",
            AiCopy.actionMoveContents(1, "Box 3", "Basement", "Attic"),
        )
        assertEquals("Trash Box 3 (Basement) and the 1 thing in it", AiCopy.actionTrashBox("Box 3", "Basement", 1))
        assertEquals("Done — 1 change.", AiCopy.actionDone(1))
        assertEquals("Move 14 things", AiCopy.actionDoIt(14, OpKind.MOVE))
        assertEquals("Trash 2 things", AiCopy.actionDoIt(2, OpKind.TRASH))
        assertEquals("Do 3 changes", AiCopy.actionDoIt(3, null))
        assertEquals("top level", AiCopy.actionPath(emptyList()))
        assertEquals("Garage › Shelf A", AiCopy.actionPath(listOf(PathEntry("g", "Garage"), PathEntry("s", "Shelf A"))))
    }

    /** Each id of the table rendered through [AiCopy] with the web's own sample arguments. */
    private fun androidActionSamples(): Map<String, String> =
        with(AiCopy) {
            mapOf(
                "ask.action.header" to ACTION_HEADER,
                "ask.action.move" to actionMove("Cordless drill", "Garage › Shelf A", "Attic"),
                "ask.action.top" to ACTION_TOP,
                "ask.action.moveContents" to actionMoveContents(14, "Box 3", "Basement", "Attic"),
                "ask.action.more" to actionMore(9),
                "ask.action.set" to actionSet("AA batteries", "Kitchen › Drawer", 12, 20),
                "ask.action.take" to actionTake(2, "AA batteries", 20),
                "ask.action.add" to actionAdd(4, "AA batteries", 20),
                "ask.action.addTag" to actionAddTag("camping", "Tent"),
                "ask.action.removeTag" to actionRemoveTag("camping", "Tent"),
                "ask.action.rename" to actionRename("Drill", "Bosch cordless drill"),
                "ask.action.trash" to actionTrash("Old router", "Office"),
                "ask.action.trashBox" to actionTrashBox("Box 3", "Basement", 14),
                "ask.action.which" to actionWhich(OpKind.MOVE, null, "", "Attic"),
                "ask.action.where" to actionWhere("Cordless drill", "Garage"),
                "ask.action.chip" to actionChip("Cordless drill", "Garage › Shelf A"),
                "ask.action.blocked.notFound" to BLOCKED_NOT_FOUND,
                "ask.action.blocked.placeGone" to blockedPlaceGone("Attic"),
                "ask.action.blocked.cycle" to blockedCycle("Box 3", "Crate"),
                "ask.action.blocked.tagTaken" to blockedTagTaken("camping", "Sleeping bag"),
                "ask.action.blocked.belowZero" to BLOCKED_BELOW_ZERO,
                "ask.action.blocked.outOfRange" to BLOCKED_OUT_OF_RANGE,
                "ask.action.yields" to actionYields("camping", "Old tent"),
                "ask.action.doIt" to actionDoIt(1, null),
                "ask.action.cancel" to ACTION_CANCEL,
                "ask.action.done" to actionDone(3),
                "ask.action.undo" to ACTION_UNDO,
                "ask.action.undoing" to ACTION_UNDOING,
                "ask.action.undone" to ACTION_UNDONE,
                "ask.action.undoneExcept" to ACTION_UNDONE_EXCEPT,
                "ask.action.left.changedSince" to leftChangedSince("Cordless drill"),
                "ask.action.left.tagTaken" to leftTagTaken("Cordless drill"),
                "ask.action.left.placeGone" to leftPlaceGone("Cordless drill"),
                "ask.action.cancelled" to ACTION_CANCELLED,
                "ask.action.expired" to ACTION_EXPIRED,
                "ask.action.stale" to ACTION_STALE,
                "ask.action.closed" to ACTION_CLOSED,
                "ask.action.failed" to ACTION_FAILED,
                "ask.action.speak" to ACTION_TAP_TO_CONFIRM,
            )
        }

    /** `copy.test.ts`'s "says exactly the table, id for id", value for value. */
    private val webActionSamples: Map<String, String> =
        mapOf(
            "ask.action.header" to "AI suggestion — nothing has changed yet",
            "ask.action.move" to "Move Cordless drill (Garage › Shelf A) → Attic",
            "ask.action.top" to "the top level",
            "ask.action.moveContents" to "Move the 14 things in Box 3 (Basement) → Attic",
            "ask.action.more" to "and 9 more",
            "ask.action.set" to "Set AA batteries (Kitchen › Drawer) to 12 (now 20)",
            "ask.action.take" to "Take 2 from AA batteries (now 20 → 18)",
            "ask.action.add" to "Add 4 to AA batteries (now 20 → 24)",
            "ask.action.addTag" to "Add tag camping to Tent",
            "ask.action.removeTag" to "Remove tag camping from Tent",
            "ask.action.rename" to "Rename Drill → Bosch cordless drill",
            "ask.action.trash" to "Trash Old router (Office)",
            "ask.action.trashBox" to "Trash Box 3 (Basement) and the 14 things in it",
            "ask.action.which" to "Move which one? → Attic",
            "ask.action.where" to "Move Cordless drill (Garage) → where?",
            "ask.action.chip" to "Cordless drill · Garage › Shelf A",
            "ask.action.blocked.notFound" to "No longer here — it is in the trash or gone.",
            "ask.action.blocked.placeGone" to "Attic is no longer here.",
            "ask.action.blocked.cycle" to "Box 3 is now inside Crate.",
            "ask.action.blocked.tagTaken" to "'camping' is on Sleeping bag.",
            "ask.action.blocked.belowZero" to "That would go below zero.",
            "ask.action.blocked.outOfRange" to "That would be more than 1,000,000.",
            "ask.action.yields" to "'camping' moves from Old tent, which is in the trash.",
            "ask.action.doIt" to "Do it",
            "ask.action.cancel" to "Cancel",
            "ask.action.done" to "Done — 3 changes.",
            "ask.action.undo" to "Undo",
            "ask.action.undoing" to "Undoing…",
            "ask.action.undone" to "Undone.",
            "ask.action.undoneExcept" to "Undone, except:",
            "ask.action.left.changedSince" to "Cordless drill — changed since",
            "ask.action.left.tagTaken" to "Cordless drill — its tag is on another item now",
            "ask.action.left.placeGone" to "Cordless drill — its old place is gone",
            "ask.action.cancelled" to "Cancelled",
            "ask.action.expired" to "Expired — ask again",
            "ask.action.stale" to "Something changed since. Check and tap again.",
            "ask.action.closed" to "This suggestion is closed.",
            "ask.action.failed" to "Not done. Try again.",
            "ask.action.speak" to "Tap Do it to confirm.",
        )

    /**
     * Review #5: the line beside every AI control, word for word the web's `aiDisclosure`, and never Anthropic on
     * an operator's own endpoint. Mutation: swap the two arms of `AiCopy.disclosure` -> both assertions fail.
     */
    @Test
    fun who_does_the_ai_is_the_web_s_line() {
        assertEquals("AI by Anthropic, only when you use it.", AiCopy.disclosure(generic = false))
        assertEquals("AI runs on this server’s own AI endpoint, only when you use it.", AiCopy.disclosure(true))
        assertEquals("What is sent", AiCopy.DISCLOSURE_LINK)
        assertEquals("https://taldro.com/privacy#en-9", AiCopy.DISCLOSURE_URL)
    }
}
