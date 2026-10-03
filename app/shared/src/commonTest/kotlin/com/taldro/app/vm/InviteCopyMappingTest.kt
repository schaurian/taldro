package com.taldro.app.vm

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every word of an unusable invite, pinned character for character against the web's
 * `ui/web/src/auth/inviteCopy.ts` -- THE table. If a string here has to change, it changes there first.
 */
class InviteCopyMappingTest {
    /** Mutation: change `InviteCopy.EXPIRED` alone -> the first assertion fails. */
    @Test
    fun every_word_of_an_unusable_invite_is_the_web_s_word() {
        assertEquals("This invite is no longer valid. Ask an owner of the inventory for a new one.", InviteCopy.EXPIRED)
        assertEquals("There is no invite with that code. Check the link, or ask for a new one.", InviteCopy.NOT_FOUND)
    }
}
