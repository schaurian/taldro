package com.taldro.app.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * New item's receipt entry reads the web's words, "AI read a receipt", on Android and iOS too (design review r2:
 * the capture stage said "Receipt (AI)" where the web's New item said "AI read a receipt").
 */
class CaptureReceiptLabelTest {
    /** MUTATION: point `CAPTURE_RECEIPT_LABEL` back at `ReceiptCopy.MODE` -> "Receipt (AI)" and this fails. */
    @Test
    fun the_capture_stage_names_the_receipt_entry_as_the_web_does() {
        assertEquals("AI read a receipt", CAPTURE_RECEIPT_LABEL)
    }
}
