/**
 * THE wording table of an invite that cannot be used, for BOTH clients. Android's `InviteCopy`
 * (`app/shared/src/commonMain/kotlin/com/taldro/app/vm/InviteCopy.kt`) maps onto these one to one
 * and writes nothing of its own; `InviteCopyMappingTest.kt` asserts it.
 *
 * `invite.expired` covers every 410 `invite_expired` -- expired, used up, or an owner removed the
 * reader after the invite was made (the preview and the accept answer that alike). One sentence for
 * all three: it says what to do, and it does not tell a removed member more than the API does.
 */

/** `invite.expired` */
export const INVITE_EXPIRED =
  'This invite is no longer valid. Ask an owner of the inventory for a new one.'
/** `invite.notFound` */
export const INVITE_NOT_FOUND =
  'There is no invite with that code. Check the link, or ask for a new one.'
