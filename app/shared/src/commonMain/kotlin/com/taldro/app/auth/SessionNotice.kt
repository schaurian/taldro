package com.taldro.app.auth

import com.taldro.app.repo.PhotoTally
import com.taldro.app.vm.ShareRefusal

/** The one-line message the next screen shows once (spec 6.2, 6.8); the screen calls `Session.clearNotice()`. */
sealed interface SessionNotice {
    /** "Signed out — your token was revoked", on SignIn. */
    data class SignedOut(
        val reason: SignOutReason,
    ) : SessionNotice

    /** "You no longer have access to <name>", on Inventories or Scan (task 4 raises it). */
    data class AccessLost(
        val inventoryName: String,
    ) : SessionNotice

    /** restore() could not reach the server: the "No connection" banner on Scan. */
    data object Offline : SessionNotice

    /**
     * The import's summary, on the screen the import OPENS.
     *
     * An import ends by selecting what it made and closing Inventories onto it, exactly as Create and Join
     * do -- so the sentence cannot be said on the screen that started it, which is gone by the time the
     * answer arrives. The web shows it in the panel with an "Open {name}" button; this app has no snackbar
     * host and no dialogs (spec 3.3), and this is the mechanism it has for "the one-line message the NEXT
     * screen shows once".
     *
     * The numbers and not the sentence, because the words belong in `ImportCopy` with the web's: `noticeText`
     * renders them.
     */
    data class Imported(
        val inventoryName: String,
        val items: Long,
        val tally: PhotoTally,
    ) : SessionNotice

    /**
     * A receipt shared to taldro that could not be read here (#377): no inventory this account can write to,
     * a server that reads no receipts, or a document over the client's limits. Nothing was sent; [why] picks the
     * sentence.
     */
    data class ReceiptRefused(
        val why: ShareRefusal,
    ) : SessionNotice
}
