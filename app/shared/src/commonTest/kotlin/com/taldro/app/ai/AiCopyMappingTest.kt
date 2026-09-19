package com.taldro.app.ai

import com.taldro.app.net.TaldroError
import kotlin.test.Test
import kotlin.test.assertEquals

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
     * Mutation: drop the `left == 1L` branch -> the first assertion reads "1 free AI actions left".
     */
    @Test
    fun the_counter_and_the_two_refusals_count_actions_now() {
        assertEquals("1 free AI action left", AiCopy.aiActionsLeft(1))
        assertEquals("0 free AI actions left", AiCopy.aiActionsLeft(0))
        assertEquals("12 free AI actions left", AiCopy.aiActionsLeft(12))
        assertEquals("Your free AI actions are used up.", AiCopy.EXHAUSTED)
        assertEquals("Confirm your email address to use AI.", AiCopy.UNVERIFIED)
        assertEquals("AI", AiCopy.AI_CARD_TITLE)
    }

    @Test
    fun every_word_of_asking_is_the_web_s_word() {
        assertEquals("Ask taldro", AiCopy.ASK_NAV)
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
            "Only you can see these conversations. Your questions and taldro's answers are kept on this " +
                "server so you can pick one up again, and are deleted after a while without use. You can " +
                "delete one, or all of them, at any time.",
            AiCopy.THREAD_PRIVACY,
        )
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

    @Test
    fun every_word_of_searching_by_meaning_is_the_web_s_word() {
        assertEquals("Also matching by meaning", AiCopy.MEANING_HEADING)
        assertEquals("matched by meaning", AiCopy.MEANING_MARK)
        assertEquals("Could not look by meaning this time", AiCopy.MEANING_FAILED)
        assertEquals(
            "Nothing matches those words, and nothing in here is close in meaning either.",
            AiCopy.NOTHING_BY_MEANING,
        )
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
}
