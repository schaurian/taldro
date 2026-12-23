package com.taldro.app.auth

import com.taldro.app.net.TaldroError

/**
 * Every word the auth surfaces say, in one object.
 *
 * The web client ships the identical sentences from `ui/web/src/auth/copy.ts`, written by a different lane,
 * and **the web's wording is the reference** (coordinator ruling 1 of both plans): wherever a concept exists
 * on both clients the string here is the web's, character for character. The constant NAMES stay this plan's,
 * so the mapping is a table rather than a rename; `AuthCopyTest` is what stops this side moving away from it.
 * Screens never write one of these strings inline -- a literal on a screen is a string the web lane cannot see.
 *
 * The one allowed difference is the platform's own noun: where the web says "browser", this says "device"
 * ([SESSION_REQUIRED]). Strings that exist only here -- [FORGOT_BACK], [LINK_OPENS_IN_BROWSER], the register
 * toggle, the connection and timeout lines -- have no web counterpart to drift from.
 *
 * The `*Failure` functions are the whole of "every rate limit and every error is answered with a plain
 * sentence": each API call has exactly one of them, and the sentence for a given error is decided here rather
 * than in a view model, so two surfaces cannot say two different things about the same 429.
 */
@Suppress("TooManyFunctions")
object AuthCopy {
    // --- details.reason values, spelled once (api/src/error.rs) ---
    const val REASON_EMAIL_DISABLED: String = "email_disabled"
    const val REASON_REGISTRATION_CLOSED: String = "registration_closed"
    const val REASON_EMAIL_DISPOSABLE: String = "email_disposable"
    const val REASON_SIGNUPS_PAUSED: String = "signups_paused_today"
    const val REASON_SESSION_REQUIRED: String = "session_required"
    const val REASON_TOKEN_READ_ONLY: String = "token_read_only"

    // --- sign-in and forgot ---
    const val SERVER_LABEL: String = "Server"

    /** The one link the Server field hides behind on sign-in, register and forgot (review r2). */
    const val USE_ANOTHER_SERVER: String = "Use another server"
    const val FORGOT_LINK: String = "Forgot password?"
    const val FORGOT_TITLE: String = "Reset your password"
    const val FORGOT_BODY: String =
        "Type the address you sign in with. If it has an account, we will send a link for choosing a new password."
    const val FORGOT_SUBMIT: String = "Send the link"
    const val FORGOT_BACK: String = "Back to sign in"

    /**
     * The one sentence `POST /auth/forgot` is allowed to produce (the web's `MAIL_ON_ITS_WAY`). It is the same
     * for an address with a verified account, an address with an unverified one, an unknown address and a
     * string that is not an address at all, because the API answers 202 to all four -- and a client that said
     * anything more precise would leak exactly what that 202 exists to hide.
     */
    const val FORGOT_SENT: String = "If that address has an account, a mail is on its way."

    /** Under every "a mail is on its way": the app does not open these links (plan, "Which auth surfaces"). */
    const val LINK_OPENS_IN_BROWSER: String = "The link opens taldro in your browser."

    // --- registration ---
    const val REGISTER_TOGGLE_INVITE: String = "Have an invite?"
    const val REGISTER_TOGGLE_OPEN: String = "Create an account"

    /** The register mode's heading, the web's `RegisterPage` panel title. */
    const val REGISTER_TITLE: String = "Create your taldro account"

    /** The register mode's ONE way back, the web's "Already have an account? Sign in." */
    const val REGISTER_BACK: String = "Already have an account? Sign in"
    const val REGISTER_SUBMIT: String = "Create account"
    const val DISPLAY_NAME_LABEL: String = "Display name"

    /** Under the password in the register mode, as under the web's: the API's own 8..128 rule, in advance. */
    const val PASSWORD_RULE: String = "8 to 128 characters."
    const val INVITE_CODE_LABEL: String = "Invite code"
    const val INVITE_CODE_NEEDED: String = "Invite code needed"
    const val INVITE_REQUIRED_NOTE: String =
        "You need an invite code from someone who already uses this taldro. " +
            "The first account on a new server needs none."
    const val INVITE_OPTIONAL_NOTE: String = "Leave this empty unless somebody sent you a code."
    const val REGISTRATION_CLOSED: String = "A code is required here. Ask somebody already on this taldro for one."

    /** 403 `forbidden` + reason `email_disposable`: an open server's blocklist (web `EMAIL_DISPOSABLE`). */
    const val EMAIL_DISPOSABLE: String =
        "This taldro does not accept addresses from disposable email services. Use an address you keep."

    /** 503 `unavailable` + reason `signups_paused_today`: an open server's daily cap (web `SIGNUPS_PAUSED`). */
    const val SIGNUPS_PAUSED: String =
        "New sign-ups are paused for today. Try again tomorrow, or use an invite code if somebody sent you one."

    // --- an unencrypted server (see com.taldro.app.net.OriginKind) ---

    /** Under the Server field, whenever the address is plain http on a private network. */
    const val PLAIN_HTTP_WARNING: String =
        "This address is not encrypted. Your password and your photos cross this network in the clear, where " +
            "anything on it can read them. Only do this on a network you trust."

    /** The switch beside that warning. */
    const val PLAIN_HTTP_CONFIRM: String = "Connect without encryption"

    /** Sign in or register attempted on such an address with the switch off. */
    const val PLAIN_HTTP_NOT_CONFIRMED: String =
        "This server is not encrypted. Turn on \"Connect without encryption\" if you mean to."

    /** Plain http to a host that is not on a private network. There is no switch for this one. */
    const val PLAIN_HTTP_REFUSED: String =
        "That server is on the internet and is not encrypted, so taldro will not send your password to it. " +
            "Use an https:// address."

    // --- verification ---
    const val EMAIL_VERIFIED: String = "Confirmed"
    const val EMAIL_UNVERIFIED: String = "Not confirmed yet"
    const val RESEND: String = "Resend"
    const val RESEND_SENT: String = "Sent. Open the link in the mail to confirm this address."

    /** The spec's own sentence, em dash and address included. */
    fun verifyBanner(email: String): String = "Verify your email — we sent a link to $email"

    // --- email change ---
    const val EMAIL_TITLE: String = "Email"
    const val CHANGE_EMAIL: String = "Change email"
    const val NEW_EMAIL_LABEL: String = "New email address"

    /**
     * Today's literal in the password block of `SettingsScreen`, moved here unchanged so the two password
     * fields on that screen cannot drift apart. The email block uses [EMAIL_PASSWORD_LABEL] instead -- two
     * fields with the same accessible name on one screen is ambiguous for a reader and for a test.
     */
    const val CURRENT_PASSWORD_LABEL: String = "Current password"
    const val EMAIL_PASSWORD_LABEL: String = "Confirm with your password"
    const val CHANGE_EMAIL_WHY: String = "Your password, so a stolen session cannot move your account somewhere else."
    const val EMAIL_TAKEN: String = "That address already belongs to another account."
    const val EMAIL_SAME: String = "That is already your address."
    const val EMAIL_INVALID: String = "That does not look like an email address."
    const val PASSWORD_WRONG: String = "That is not your current password."
    const val EMAIL_FIXED: String = "This server does not send email, so the address cannot be changed here."

    fun changeEmailSent(email: String): String = "Check $email for a link. Your address changes when you open it."

    // --- the shared failures ---
    const val MAIL_OFF: String = "This server does not send email."
    const val NO_CONNECTION: String = "No connection"
    const val TIMEOUT: String = "The server took too long"
    const val SIGNED_OUT: String = "You are signed out. Sign in again."
    const val SOMETHING_WENT_WRONG: String = "Something went wrong"

    /**
     * "1 second" or "n seconds". The singular is reachable: a cooldown counts down to exactly one, and that
     * last second is the moment somebody is watching the sentence.
     */
    private fun seconds(n: Long): String = if (n == 1L) "1 second" else "$n seconds"

    /**
     * `details.retry_after_seconds`, or nothing when the API did not say. Zero is treated as "did not say":
     * the value is whole seconds and a limiter that has just elapsed reports 0, which as a sentence would read
     * "try again in 0 seconds" -- true, useless, and the reader taps again and is refused.
     *
     * Public because it is the SHARED mapping for every "try again {when}" sentence in the app, import's
     * included: the import copy table names this function as the one that turns the number into words, and a
     * second implementation is exactly the drift that table exists to stop.
     */
    fun whenAgain(retryAfterSeconds: Long?): String =
        if (retryAfterSeconds == null || retryAfterSeconds <= 0) "shortly" else "in ${seconds(retryAfterSeconds)}"

    /**
     * The per-ADDRESS mail cooldown: **Resend** and **Change email**, where the reader's own address is the
     * subject and the limit is about the mail that just went to it.
     */
    fun mailRateLimited(retryAfterSeconds: Long?): String =
        "A mail went out a moment ago. Try again ${whenAgain(retryAfterSeconds)}."

    /**
     * The per-IP limit: **Forgot password** and **Register**, which `api/src/auth/handlers.rs` refuses before
     * it has even parsed the address -- so the sentence must not imply the app knows whose address it was.
     */
    fun tooManyAttempts(retryAfterSeconds: Long?): String =
        "Too many requests from here. Try again ${whenAgain(retryAfterSeconds)}."

    // --- tokens ---
    const val TOKENS_HEADING: String = "Devices"
    const val TOKENS_INTRO: String =
        "Everywhere you are signed in, and the keys you made for scripts. Revoking one signs it out at once."
    const val BADGE_THIS_DEVICE: String = "This device"
    const val BADGE_API_TOKEN: String = "Script key"
    const val BADGE_READ_ONLY: String = "Read-only"

    /** Sign in's one line after a session ended (spec 11.4): the account's own deletion is not a revoked token. */
    const val SIGNED_OUT_REVOKED: String = "Signed out — your token was revoked"
    const val ACCOUNT_DELETED: String = "Your account was deleted."

    fun signedOutNotice(reason: SignOutReason): String =
        when (reason) {
            SignOutReason.AccountDeleted -> ACCOUNT_DELETED
            SignOutReason.Expired, SignOutReason.UserRequested -> SIGNED_OUT_REVOKED
        }

    const val EXPIRES_NEVER: String = "never expires"
    const val CREATE_TOKEN: String = "Create script key"
    const val CREATE_TOKEN_TITLE: String = "Create a script key"
    const val TOKEN_NAME_LABEL: String = "Name"
    const val TOKEN_NAME_HELP: String = "What it is for, like “Backup script”."
    const val TOKEN_EXPIRY_LABEL: String = "Expires"
    const val EXPIRY_NEVER: String = "Never"
    const val EXPIRY_30: String = "In 30 days"
    const val EXPIRY_90: String = "In 90 days"
    const val EXPIRY_365: String = "In a year"
    const val READ_ONLY_LABEL: String = "Read-only"
    const val READ_ONLY_HELP: String = "A read-only key can read everything you can read, and change nothing."
    const val TOKEN_SECRET_LABEL: String = "Your new key"
    const val TOKEN_CREATED: String = "Copy it now. This is the only time it is shown."
    const val COPY: String = "Copy"
    const val COPIED: String = "Key copied."
    const val COPY_FAILED: String = "Could not copy. Select the key and copy it by hand."
    const val TOKEN_DONE: String = "Done"
    const val TOKEN_NAME_REQUIRED: String = "Give the key a name."
    const val TOKEN_NAME_TAKEN: String = "You already have a key with that name."
    const val TOKEN_READ_ONLY_REFUSED: String = "This key is read-only. It can read, and nothing else."

    /** The web says "browser" here; this is the one string where the platform's own noun differs. */
    const val SESSION_REQUIRED: String =
        "Only a signed-in device can create a key. A script key cannot create another one."
    const val REVOKE: String = "Revoke"
    const val SIGN_OUT: String = "Sign out"

    /**
     * Every failure the mail-triggering calls share. A 503 is two facts under one code and only `reason`
     * separates them: `email_disabled` is a sentence, everything else on a 503 is a wait and gets the
     * generic line. The 429 here is the per-address cooldown; [forgotFailure] uses the per-IP sentence.
     */
    fun mailFailure(error: TaldroError): String =
        when {
            error is TaldroError.RateLimited -> mailRateLimited(error.retryAfterSeconds)
            error is TaldroError.Server && error.reason == REASON_EMAIL_DISABLED -> MAIL_OFF
            error is TaldroError.Network -> NO_CONNECTION
            error is TaldroError.Timeout -> TIMEOUT
            error is TaldroError.Unauthorized -> SIGNED_OUT
            else -> SOMETHING_WENT_WRONG
        }

    /**
     * `POST /auth/forgot` adds no answer of its own -- every other outcome is the uniform 202 -- but its 429
     * is the per-IP limiter, which runs before the address is parsed, so it gets the sentence that does not
     * pretend to know whose address it was.
     */
    fun forgotFailure(error: TaldroError): String =
        if (error is TaldroError.RateLimited) tooManyAttempts(error.retryAfterSeconds) else mailFailure(error)

    /** `POST /me/email` adds the three answers only it can give. */
    fun changeEmailFailure(error: TaldroError): String =
        when {
            error is TaldroError.EmailTaken -> EMAIL_TAKEN
            error is TaldroError.InvalidCredentials -> PASSWORD_WRONG
            error is TaldroError.Validation && error.fields.any { it.field == "new_email" } -> EMAIL_INVALID
            else -> mailFailure(error)
        }

    /**
     * `POST /me/tokens` sends no mail, so it shares only the transport failures. A 422 renders the API's own
     * field message: the bounds (1-64 characters, 1-3650 days) are the server's and quoting them here would
     * be a second copy of a number that lives in `api/src/auth/tokens.rs`.
     */
    fun createTokenFailure(error: TaldroError): String =
        when {
            error is TaldroError.TokenNameTaken -> TOKEN_NAME_TAKEN
            error is TaldroError.Forbidden && error.reason == REASON_SESSION_REQUIRED -> SESSION_REQUIRED
            error is TaldroError.Forbidden && error.reason == REASON_TOKEN_READ_ONLY -> TOKEN_READ_ONLY_REFUSED
            error is TaldroError.Validation ->
                error.fields
                    .filter { it.message.isNotBlank() }
                    .joinToString("; ") { it.message }
                    .ifBlank { SOMETHING_WENT_WRONG }
            error is TaldroError.Network -> NO_CONNECTION
            error is TaldroError.Timeout -> TIMEOUT
            error is TaldroError.Unauthorized -> SIGNED_OUT
            else -> SOMETHING_WENT_WRONG
        }
}
