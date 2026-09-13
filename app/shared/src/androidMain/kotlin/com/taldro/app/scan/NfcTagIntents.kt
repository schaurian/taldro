package com.taldro.app.scan

import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import com.taldro.app.platform.AppClock
import kotlin.time.Instant

/** The UID reader mode reads (spec 7.1): `Tag.getId()`, empty when the stack reports none. */
fun Tag.uid(): ByteArray = id ?: ByteArray(0)

/**
 * The OS launch path (spec 7.1): the `Tag` an NFC dispatch Intent carries, turned into the `ScannedTag` reader mode
 * would have produced for the same UID. Both go through [Tag.uid] and [ScannedTag.nfc], so the pipeline cannot tell
 * a tag that launched the app from one read while it was open.
 *
 * `EXTRA_ID` is the same bytes: the NFC service puts `tag.getId()` beside `EXTRA_TAG` on every dispatch Intent. It
 * is read when the `Tag` parcel is absent — which is how the instrumented test drives this path on an emulator,
 * where nothing can mint a real `Tag`. Any other action (the launcher's `MAIN`, a debug link) answers null.
 *
 * So does a dispatch Intent replayed from Recents. A tag that launched taldro leaves its `TECH_DISCOVERED` Intent
 * as the task's base Intent; once the user backs out of the app the task stays in Recents, and reopening it from
 * there starts `MainActivity` again with that same Intent — `Tag` parcel and `EXTRA_ID` still inside — with no
 * saved state, since the Activity was finished, not recreated. The one mark the system leaves on such a replay is
 * `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`; an Intent carrying it is not a tag near the phone and answers null.
 */
object NfcTagIntents {
    private val DISPATCH_ACTIONS =
        setOf(
            NfcAdapter.ACTION_TECH_DISCOVERED,
            NfcAdapter.ACTION_NDEF_DISCOVERED,
            NfcAdapter.ACTION_TAG_DISCOVERED,
        )

    fun scannedTag(
        intent: Intent?,
        at: Instant,
    ): ScannedTag? = uidOf(intent)?.let { ScannedTag.nfc(it, at) }

    /** Stamped from [clock], for a caller outside the module's `ExperimentalTime` opt-in (MainActivity). */
    fun scannedTag(
        intent: Intent?,
        clock: AppClock,
    ): ScannedTag? = scannedTag(intent, clock.now())

    fun uidOf(intent: Intent?): ByteArray? {
        if (intent == null || intent.action !in DISPATCH_ACTIONS) return null
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        val tag =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
            }
        return tag?.uid() ?: intent.getByteArrayExtra(NfcAdapter.EXTRA_ID)
    }
}
