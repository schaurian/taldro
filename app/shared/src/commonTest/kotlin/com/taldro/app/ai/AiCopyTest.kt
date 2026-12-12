package com.taldro.app.ai

import com.taldro.app.net.TaldroError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Every word an AI surface can show, pinned character for character. The spec fixes these verbatim and the
 * web client ships the same strings from its own copy file; a test that merely asserted "some message
 * appears" would let the two drift into two products, invisibly on either one alone.
 */
class AiCopyTest {
    @Test
    fun the_fixed_strings_are_exactly_the_spec_s() {
        assertEquals("AI draft from photos automatically", AiCopy.SWITCH)
        assertEquals("AI draft from photo", AiCopy.ACTION)
        assertEquals("Drafting from the photo…", AiCopy.PROGRESS)
        assertEquals("drafted", AiCopy.MARK)
        assertEquals("No draft this time", AiCopy.FAILED)
        assertEquals("Your AI actions are used up.", AiCopy.EXHAUSTED)
        assertEquals("Confirm your email address to use AI.", AiCopy.UNVERIFIED)
        assertEquals("generic model", AiCopy.GENERIC_MODEL)
    }

    /**
     * One action, not actions. The last of a lifetime allowance is exactly the number somebody is looking
     * at -- and it counts ACTIONS, because asking spends the same allowance drafting does.
     * Mutation: drop the `left == 1L` branch -> the first assertion reads "1 AI actions left".
     */
    @Test
    fun the_counter_says_one_action_in_the_singular() {
        assertEquals("1 AI action left", AiCopy.aiActionsLeft(1))
        assertEquals("0 AI actions left", AiCopy.aiActionsLeft(0))
        assertEquals("12 AI actions left", AiCopy.aiActionsLeft(12))
    }

    /**
     * The privacy paragraph names the provider the operator actually configured. On a self-hosted instance
     * pointed at its own endpoint, "Provider: Anthropic" would be false -- and this is the one paragraph in
     * the app whose whole job is to be true about where a photograph goes.
     * Mutation: return the Anthropic form unconditionally -> the second assertion fails.
     * Mutation: restore "Nothing is stored there." -> the first assertion fails. Same words as web `privacyCopy`.
     */
    @Test
    fun the_privacy_paragraph_names_the_provider_it_actually_is() {
        assertEquals(
            "Photos, receipts and questions are sent to Anthropic to draft items, read receipts and answer " +
                "questions. Anthropic deletes them within 30 days and does not train on them. Provider: Anthropic.",
            AiCopy.privacy(generic = false),
        )
        assertEquals(
            "Photos, receipts and questions are sent to your own AI endpoint to draft items, read receipts and " +
                "answer questions. What it keeps depends on that endpoint. Provider: your own endpoint.",
            AiCopy.privacy(generic = true),
        )
    }

    /**
     * Two of the failures tell a person something they can do; the rest are one fact with one sentence.
     * Mutation: collapse `noticeFor` to `= FAILED` -> the EXHAUSTED assertion fails.
     */
    @Test
    fun every_failure_gets_its_line() {
        val used = TaldroError.Forbidden(403, "no", null, reason = AiCopy.REASON_ALLOWANCE_USED)
        val unverified = TaldroError.Forbidden(403, "no", null, reason = AiCopy.REASON_EMAIL_UNVERIFIED)
        assertEquals(AiCopy.EXHAUSTED, AiCopy.noticeFor(used))
        assertEquals(AiCopy.UNVERIFIED, AiCopy.noticeFor(unverified))
        val failures =
            listOf(
                TaldroError.Server(502, "upstream", null),
                TaldroError.Server(503, "busy", null),
                TaldroError.RateLimited(41, 429, "slow down", null),
                TaldroError.Timeout(null, "took too long", null),
                TaldroError.Network(IllegalStateException("no route")),
                TaldroError.Forbidden(403, "viewer", null),
            )
        failures.forEach { assertEquals(AiCopy.FAILED, AiCopy.noticeFor(it), it.code) }
    }

    /**
     * Review r2: the consent dialog sends people to the screen that holds the switch, which the app calls
     * Account (the web's `consentWho` says the same). Mutation: "in Settings" again -> both asserts fail.
     */
    @Test
    fun theConsentDialogNamesTheAccountScreen() {
        listOf(true, false).forEach { generic ->
            val text = AiCopy.consentWho(generic)
            assertTrue(text.endsWith("you can turn it off again under Account."), text)
            assertFalse("Settings" in text, text)
        }
    }
}
