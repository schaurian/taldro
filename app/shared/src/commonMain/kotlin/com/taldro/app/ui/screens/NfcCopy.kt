package com.taldro.app.ui.screens

import com.taldro.app.platform.platformName

/**
 * Where to hold a tag, said the way each phone needs it (design review r2, NFC banner). An Android phone reads NFC
 * at its BACK and listens all the time; an iPhone reads at its TOP edge, and only inside the reader session its
 * **Scan** button opens. "Hold a tag to the back of the phone" was right on one and wrong on the other, and it was
 * what iOS showed on the idle band, the empty Home and the Look up panel.
 *
 * [topEdge] is a parameter rather than read inside, so both sentences are testable on either platform; the screens
 * pass [topEdge], which asks the platform.
 */
internal object NfcCopy {
    /** True on an iPhone. */
    val topEdge: Boolean get() = platformName() == "iOS"

    /** The idle band's sentence. */
    fun holdTag(topEdge: Boolean): String =
        if (topEdge) "Tap Scan, then hold the top of your iPhone to a tag" else "Hold a tag to the back of the phone"

    /** An empty inventory's hint: the two ways the first thing gets in. */
    fun emptyBody(topEdge: Boolean): String =
        if (topEdge) {
            "Add the first thing with New item, or tap Scan and hold the top of your iPhone to a tag."
        } else {
            "Add the first thing with New item, or hold a tag to the back of the phone."
        }

    /**
     * The first line of the Look up panel, which leads into the field under it. It ended "…, or —", a dash that
     * pointed at nothing a reader could name (review r2, P3); it says what the field is for now.
     */
    fun lookupLead(topEdge: Boolean): String =
        if (topEdge) {
            "Tap Scan and hold the top of your iPhone to a tag, or type its tag or number here."
        } else {
            "Hold a tag to the back of the phone, or type its tag or number here."
        }
}
