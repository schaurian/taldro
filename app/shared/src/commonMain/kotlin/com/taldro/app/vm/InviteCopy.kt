package com.taldro.app.vm

import com.taldro.app.net.TaldroError

/**
 * An invite that cannot be used, in the web's words: `ui/web/src/auth/inviteCopy.ts` is THE table and this
 * maps onto it one to one (`InviteCopyMappingTest`). A 410 `invite_expired` is an expired or used-up invite,
 * or a reader an owner removed after it was made -- the preview and the accept answer that alike.
 */
object InviteCopy {
    /** `invite.expired` */
    const val EXPIRED = "This invite is no longer valid. Ask an owner of the inventory for a new one."

    /** `invite.notFound` */
    const val NOT_FOUND = "There is no invite with that code. Check the link, or ask for a new one."

    /** The line for an invite refusal, or `null` when [error] is not one this table words. */
    fun line(error: TaldroError): String? = if (error is TaldroError.InviteExpired) EXPIRED else null
}
