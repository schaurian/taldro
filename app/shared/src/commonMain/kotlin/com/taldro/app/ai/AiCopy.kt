package com.taldro.app.ai

import com.taldro.app.net.TaldroError

/**
 * Every word the AI surfaces say, in one object.
 *
 * The web client ships the identical strings from its own copy file; changing one without the other is the
 * defect this object exists to prevent. The spec fixes these verbatim, so a screen never writes one inline --
 * a literal on a screen is a string the web lane cannot see.
 */
object AiCopy {
    const val SWITCH: String = "Draft items from photos automatically"
    const val ACTION: String = "Draft from photo"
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

    /** `details.reason` of the two 403s that are answers rather than faults (API "Errors"). */
    const val REASON_ALLOWANCE_USED: String = "ai_allowance_used"
    const val REASON_EMAIL_UNVERIFIED: String = "email_unverified"

    /** Actions, for the same reason [EXHAUSTED] says so: the allowance is not the draft screen's alone. */
    fun counter(left: Long): String = if (left == 1L) "1 free AI action left" else "$left free AI actions left"

    fun privacy(generic: Boolean): String =
        "Photos and questions are sent to the configured AI provider to draft items and answer questions. " +
            "Nothing is stored there. Provider: ${if (generic) "your own endpoint" else "Anthropic"}."

    /**
     * One line for every way a draft can fail.
     *
     * Only the two 403 reasons get a sentence of their own, because only they tell the person something they
     * can do about it -- wait for the allowance to matter, or confirm an address. Everything else is, from
     * where they are standing, the same fact: the draft did not happen, the photograph is still there, try
     * again. Five different sentences for it would be five different guesses about what to try next.
     */
    fun noticeFor(error: TaldroError): String =
        when {
            error is TaldroError.Forbidden && error.reason == REASON_ALLOWANCE_USED -> EXHAUSTED
            error is TaldroError.Forbidden && error.reason == REASON_EMAIL_UNVERIFIED -> UNVERIFIED
            else -> FAILED
        }
}
