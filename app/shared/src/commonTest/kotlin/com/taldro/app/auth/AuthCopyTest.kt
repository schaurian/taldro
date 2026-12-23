package com.taldro.app.auth

import com.taldro.app.net.FieldError
import com.taldro.app.net.TaldroError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every string an auth surface can show, pinned character for character against the web's `copy.ts`.
 *
 * This file exists because the web client ships the same sentences from its own copy file and the two are
 * written by two different lanes. A test that merely asserted "some message appears" would let the two drift
 * into two products, and the drift would be invisible on either one alone. The web's *Exact copy* table is
 * the reference (ruling 1); this test is what stops the Kotlin side moving away from it.
 */
class AuthCopyTest {
    @Test
    fun the_sign_in_strings_are_exactly_the_spec_s() {
        assertEquals("Forgot password?", AuthCopy.FORGOT_LINK)
        assertEquals("Reset your password", AuthCopy.FORGOT_TITLE)
        assertEquals(
            "Type the address you sign in with. If it has an account, we will send a link for choosing a " +
                "new password.",
            AuthCopy.FORGOT_BODY,
        )
        assertEquals("Send the link", AuthCopy.FORGOT_SUBMIT)
        assertEquals("Back to sign in", AuthCopy.FORGOT_BACK)
        assertEquals("If that address has an account, a mail is on its way.", AuthCopy.FORGOT_SENT)
        assertEquals("The link opens taldro in your browser.", AuthCopy.LINK_OPENS_IN_BROWSER)
    }

    @Test
    fun the_registration_strings_say_which_kind_of_server_this_is() {
        assertEquals("Have an invite?", AuthCopy.REGISTER_TOGGLE_INVITE)
        assertEquals("Create an account", AuthCopy.REGISTER_TOGGLE_OPEN)
        assertEquals("Already have an account? Sign in", AuthCopy.REGISTER_BACK)
        assertEquals("Create account", AuthCopy.REGISTER_SUBMIT)
        assertEquals("Create your taldro account", AuthCopy.REGISTER_TITLE)
        assertEquals("Display name", AuthCopy.DISPLAY_NAME_LABEL)
        assertEquals("8 to 128 characters.", AuthCopy.PASSWORD_RULE)
        assertEquals("Invite code", AuthCopy.INVITE_CODE_LABEL)
        assertEquals("Invite code needed", AuthCopy.INVITE_CODE_NEEDED)
        assertEquals(
            "You need an invite code from someone who already uses this taldro. " +
                "The first account on a new server needs none.",
            AuthCopy.INVITE_REQUIRED_NOTE,
        )
        assertEquals("Leave this empty unless somebody sent you a code.", AuthCopy.INVITE_OPTIONAL_NOTE)
        assertEquals(
            "A code is required here. Ask somebody already on this taldro for one.",
            AuthCopy.REGISTRATION_CLOSED,
        )
        assertEquals(
            "This taldro does not accept addresses from disposable email services. Use an address you keep.",
            AuthCopy.EMAIL_DISPOSABLE,
        )
        assertEquals(
            "New sign-ups are paused for today. Try again tomorrow, or use an invite code if somebody sent you one.",
            AuthCopy.SIGNUPS_PAUSED,
        )
    }

    /**
     * MUST-RUN mutation: soften the warning to "This connection is not private." -> the first assertion fails
     * with "expected:<This address is not encrypted. Your password and your photos cross this network...>".
     *
     * These four sentences are the whole of the confirmation the app asks for before it will speak plain
     * `http`, so the wording is load-bearing rather than decorative: the person is agreeing to a password
     * crossing a network in the clear, and the sentence has to say that in those words -- who can read it, and
     * what "it" is. [AuthCopy.PLAIN_HTTP_REFUSED] is the other half: the one case with no switch at all, which
     * has to say why rather than just refuse. Neither string has a web counterpart -- a browser cannot hold a
     * `__Host-` session cookie over plain http at all, so the web never offers this choice.
     */
    @Test
    fun the_unencrypted_server_strings_say_who_can_read_your_password() {
        assertEquals(
            "This address is not encrypted. Your password and your photos cross this network in the clear, " +
                "where anything on it can read them. Only do this on a network you trust.",
            AuthCopy.PLAIN_HTTP_WARNING,
        )
        assertEquals("Connect without encryption", AuthCopy.PLAIN_HTTP_CONFIRM)
        assertEquals(
            "This server is not encrypted. Turn on \"Connect without encryption\" if you mean to.",
            AuthCopy.PLAIN_HTTP_NOT_CONFIRMED,
        )
        assertEquals(
            "That server is on the internet and is not encrypted, so taldro will not send your password to " +
                "it. Use an https:// address.",
            AuthCopy.PLAIN_HTTP_REFUSED,
        )
        // The switch and the sentence that refers to it are one string apart; a rename of one without the
        // other leaves a person hunting for a control that is no longer called that.
        assertTrue(
            AuthCopy.PLAIN_HTTP_CONFIRM in AuthCopy.PLAIN_HTTP_NOT_CONFIRMED,
            "the refusal must name the switch it asks for",
        )
    }

    /**
     * The banner is the spec's own sentence, em dash included, with the address in it: "we sent a link" with
     * no address beside it is a sentence a person cannot check against their inbox.
     * Mutation: drop the interpolation -> the assertion reads "Verify your email — we sent a link to ".
     */
    @Test
    fun the_verification_strings_name_the_address() {
        assertEquals("Verify your email — we sent a link to k@example.com", AuthCopy.verifyBanner("k@example.com"))
        assertEquals("Resend", AuthCopy.RESEND)
        assertEquals("Sent. Open the link in the mail to confirm this address.", AuthCopy.RESEND_SENT)
        assertEquals("Confirmed", AuthCopy.EMAIL_VERIFIED)
        assertEquals("Not confirmed yet", AuthCopy.EMAIL_UNVERIFIED)
    }

    @Test
    fun the_email_change_strings_say_when_the_address_actually_moves() {
        assertEquals("Email", AuthCopy.EMAIL_TITLE)
        assertEquals("Change email", AuthCopy.CHANGE_EMAIL)
        assertEquals("New email address", AuthCopy.NEW_EMAIL_LABEL)
        assertEquals("Current password", AuthCopy.CURRENT_PASSWORD_LABEL)
        assertEquals("Confirm with your password", AuthCopy.EMAIL_PASSWORD_LABEL)
        assertEquals(
            "Your password, so a stolen session cannot move your account somewhere else.",
            AuthCopy.CHANGE_EMAIL_WHY,
        )
        assertEquals(
            "Check k@example.com for a link. Your address changes when you open it.",
            AuthCopy.changeEmailSent("k@example.com"),
        )
        assertEquals("That address already belongs to another account.", AuthCopy.EMAIL_TAKEN)
        assertEquals("That is already your address.", AuthCopy.EMAIL_SAME)
        assertEquals("That does not look like an email address.", AuthCopy.EMAIL_INVALID)
        assertEquals("That is not your current password.", AuthCopy.PASSWORD_WRONG)
        assertEquals(
            "This server does not send email, so the address cannot be changed here.",
            AuthCopy.EMAIL_FIXED,
        )
    }

    /**
     * Two rate-limit sentences, not one (ruling 1, following the web). The per-address cooldown is about the
     * mail that just went to the reader's own inbox; the per-IP limiter refuses before `api/src/auth/handlers.rs`
     * has parsed an address at all, and a sentence naming "your" mail there would claim knowledge the server
     * deliberately did not use.
     *
     * One second, not seconds: the cooldown counts down to exactly one, and that is the moment somebody is
     * watching the sentence.
     * Mutation: drop the `n == 1L` branch of `seconds` -> the "in 1 second" assertion fails.
     */
    @Test
    fun the_rate_limit_sentences_count_in_the_singular_at_one() {
        assertEquals("A mail went out a moment ago. Try again in 1 second.", AuthCopy.mailRateLimited(1))
        assertEquals("A mail went out a moment ago. Try again in 45 seconds.", AuthCopy.mailRateLimited(45))
        assertEquals("A mail went out a moment ago. Try again shortly.", AuthCopy.mailRateLimited(null))
        // Zero is a value that already elapsed, not a count: the sentence has to stay actionable.
        assertEquals("A mail went out a moment ago. Try again shortly.", AuthCopy.mailRateLimited(0))
        assertEquals("Too many requests from here. Try again in 1 second.", AuthCopy.tooManyAttempts(1))
        assertEquals("Too many requests from here. Try again in 45 seconds.", AuthCopy.tooManyAttempts(45))
        assertEquals("Too many requests from here. Try again shortly.", AuthCopy.tooManyAttempts(null))
    }

    /**
     * Every failure a mail-triggering call can answer, in one place, because "answer every rate limit and
     * error with a plain sentence" is a rule about the SET being complete. A `when` with no `else` would be
     * the compiler's version of this test; `TaldroError` is a sealed interface with twenty variants and most
     * of them cannot happen here, so the set is pinned by enumeration instead.
     * Mutation: fold the `email_disabled` branch into the generic one -> the MAIL_OFF assertion reads
     * "Something went wrong".
     */
    @Test
    fun every_mail_failure_gets_its_own_sentence() {
        assertEquals(
            "A mail went out a moment ago. Try again in 60 seconds.",
            AuthCopy.mailFailure(TaldroError.RateLimited(60, 429, "slow down", null)),
        )
        assertEquals(
            "This server does not send email.",
            AuthCopy.mailFailure(TaldroError.Server(503, "no mail", null, reason = "email_disabled")),
        )
        assertEquals(
            "Something went wrong",
            AuthCopy.mailFailure(TaldroError.Server(503, "at capacity", null)),
        )
        assertEquals("No connection", AuthCopy.mailFailure(TaldroError.Network(RuntimeException("down"))))
        assertEquals("The server took too long", AuthCopy.mailFailure(TaldroError.Timeout(null, "slow", null)))
        assertEquals(
            "You are signed out. Sign in again.",
            AuthCopy.mailFailure(TaldroError.Unauthorized(401, "gone", null)),
        )
        assertEquals("Something went wrong", AuthCopy.mailFailure(TaldroError.BadRequest(400, "eh", null)))
    }

    /**
     * `POST /auth/forgot` differs from the rest of the mail set in exactly one answer: its 429 comes from the
     * per-IP limiter, which ran before the address was read.
     * Mutation: make `forgotFailure` delegate its 429 to `mailFailure` -> the first assertion reads
     * "A mail went out a moment ago. Try again in 30 seconds."
     */
    @Test
    fun forgot_answers_its_429_without_claiming_to_know_the_address() {
        assertEquals(
            "Too many requests from here. Try again in 30 seconds.",
            AuthCopy.forgotFailure(TaldroError.RateLimited(30, 429, "slow down", null)),
        )
        assertEquals(
            "This server does not send email.",
            AuthCopy.forgotFailure(TaldroError.Server(503, "no mail", null, reason = "email_disabled")),
        )
        assertEquals("No connection", AuthCopy.forgotFailure(TaldroError.Network(RuntimeException("down"))))
    }

    /**
     * Change email adds three answers of its own on top of the mail set, and each is a different thing to do
     * next: use another address, type the password again, or check the spelling.
     * Mutation: remove the `EmailTaken` branch -> the first assertion reads "Something went wrong".
     */
    @Test
    fun change_email_adds_its_own_three_answers() {
        assertEquals(
            "That address already belongs to another account.",
            AuthCopy.changeEmailFailure(TaldroError.EmailTaken(409, "taken", null)),
        )
        assertEquals(
            "That is not your current password.",
            AuthCopy.changeEmailFailure(TaldroError.InvalidCredentials(401, "no", null)),
        )
        assertEquals(
            "That does not look like an email address.",
            AuthCopy.changeEmailFailure(
                TaldroError.Validation(listOf(FieldError("new_email", "is not an email")), 422, "check", null),
            ),
        )
        assertEquals(
            "A mail went out a moment ago. Try again in 12 seconds.",
            AuthCopy.changeEmailFailure(TaldroError.RateLimited(12, 429, "wait", null)),
        )
    }

    /**
     * `POST /me/tokens` answers refusals nothing else does, and each names something the reader controls:
     * the name, or which credential they are holding.
     * Mutation: drop the `session_required` check and answer on the bare `Forbidden` -> the SESSION_REQUIRED
     * assertion reads "Something went wrong".
     */
    @Test
    fun creating_a_token_has_its_own_refusals() {
        assertEquals(
            "You already have a key with that name.",
            AuthCopy.createTokenFailure(TaldroError.TokenNameTaken(409, "taken", null)),
        )
        assertEquals(
            "Only a signed-in device can create a key. A script key cannot create another one.",
            AuthCopy.createTokenFailure(TaldroError.Forbidden(403, "no", null, reason = "session_required")),
        )
        assertEquals(
            "This key is read-only. It can read, and nothing else.",
            AuthCopy.createTokenFailure(TaldroError.Forbidden(403, "no", null, reason = "token_read_only")),
        )
        assertEquals(
            "must be 1 to 64 characters",
            AuthCopy.createTokenFailure(
                TaldroError.Validation(listOf(FieldError("name", "must be 1 to 64 characters")), 422, "x", null),
            ),
        )
        assertEquals("No connection", AuthCopy.createTokenFailure(TaldroError.Network(RuntimeException("down"))))
    }

    @Test
    fun the_token_strings_say_that_the_secret_is_shown_once() {
        assertEquals("Devices", AuthCopy.TOKENS_HEADING)
        assertEquals(
            "Everywhere you are signed in, and the keys you made for scripts. Revoking one signs it out at once.",
            AuthCopy.TOKENS_INTRO,
        )
        assertEquals("This device", AuthCopy.BADGE_THIS_DEVICE)
        assertEquals("Script key", AuthCopy.BADGE_API_TOKEN)
        assertEquals("Read-only", AuthCopy.BADGE_READ_ONLY)
        assertEquals("never expires", AuthCopy.EXPIRES_NEVER)
        assertEquals("Create script key", AuthCopy.CREATE_TOKEN)
        assertEquals("Create a script key", AuthCopy.CREATE_TOKEN_TITLE)
        assertEquals("Name", AuthCopy.TOKEN_NAME_LABEL)
        assertEquals("What it is for, like “Backup script”.", AuthCopy.TOKEN_NAME_HELP)
        assertEquals("Expires", AuthCopy.TOKEN_EXPIRY_LABEL)
        assertEquals("Never", AuthCopy.EXPIRY_NEVER)
        assertEquals("In 30 days", AuthCopy.EXPIRY_30)
        assertEquals("In 90 days", AuthCopy.EXPIRY_90)
        assertEquals("In a year", AuthCopy.EXPIRY_365)
        assertEquals("Read-only", AuthCopy.READ_ONLY_LABEL)
        assertEquals(
            "A read-only key can read everything you can read, and change nothing.",
            AuthCopy.READ_ONLY_HELP,
        )
        assertEquals("Your new key", AuthCopy.TOKEN_SECRET_LABEL)
        assertEquals("Copy it now. This is the only time it is shown.", AuthCopy.TOKEN_CREATED)
        assertEquals("Copy", AuthCopy.COPY)
        assertEquals("Key copied.", AuthCopy.COPIED)
        assertEquals("Could not copy. Select the key and copy it by hand.", AuthCopy.COPY_FAILED)
        assertEquals("Done", AuthCopy.TOKEN_DONE)
        assertEquals("Give the key a name.", AuthCopy.TOKEN_NAME_REQUIRED)
        assertEquals("You already have a key with that name.", AuthCopy.TOKEN_NAME_TAKEN)
        assertEquals("This key is read-only. It can read, and nothing else.", AuthCopy.TOKEN_READ_ONLY_REFUSED)
        assertEquals("Revoke", AuthCopy.REVOKE)
        assertEquals("Sign out", AuthCopy.SIGN_OUT)
    }

    /**
     * Coordinator, 2026-12-09: after deleting the account, Sign in said "your token was revoked". Mutation: map
     * AccountDeleted to SIGNED_OUT_REVOKED -> red.
     */
    @Test
    fun a_deleted_account_says_so_on_sign_in_and_other_sign_outs_keep_their_line() {
        assertEquals("Your account was deleted.", AuthCopy.signedOutNotice(SignOutReason.AccountDeleted))
        assertEquals("Signed out — your token was revoked", AuthCopy.signedOutNotice(SignOutReason.Expired))
        assertEquals("Signed out — your token was revoked", AuthCopy.signedOutNotice(SignOutReason.UserRequested))
    }
}
