package com.taldro.app.android

import com.taldro.app.ui.theme.LightColors
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.taldro.app.api.generated.models.Purchase
import com.taldro.app.api.generated.models.PurchaseWrite
import com.taldro.app.api.generated.models.WarrantySource
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PurchaseActions
import com.taldro.app.ui.screens.PurchaseSection
import com.taldro.app.ui.theme.TaldroTheme
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Purchase section (#377, Task 22): its states, the receipt controls for editors only, and what a save sends.
 */
@RunWith(RobolectricTestRunner::class)
class PurchaseSectionTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun composeResources() = installComposeResourcesContext()

    private val saved = mutableListOf<PurchaseWrite?>()
    private var attached = 0
    private var aiAsked = 0

    private fun show(
        purchase: Purchase?,
        canEdit: Boolean = true,
        aiReceipts: Boolean = false,
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                PurchaseSection(
                    purchase = purchase,
                    canEdit = canEdit,
                    editable = canEdit,
                    busy = false,
                    error = null,
                    defaultWarrantyMonths = 24,
                    aiReceipts = aiReceipts,
                    actions =
                        PurchaseActions(
                            save = { saved += it },
                            attach = { attached += 1 },
                            aiReceipt = { aiAsked += 1 },
                        ),
                )
            }
        }
    }

    @Test
    fun a_set_purchase_shows_its_fields() {
        show(ReceiptSamples.PURCHASE)
        compose.onNodeWithTag(Tags.PURCHASE_PRICE).assertTextEquals("Price: 89.99 EUR")
        compose.onNodeWithTag(Tags.PURCHASE_SHOP).assertTextEquals("Shop: Baumarkt Nord")
        compose.onNodeWithTag(Tags.PURCHASE_WARRANTY).assertTextEquals("Warranty until 3 Oct 2029 · from the receipt")
        compose.onNodeWithTag(Tags.PURCHASE_RECEIPT).assertIsDisplayed()
    }

    /** Decided question 7: `receipt_url` reaches a viewer, the **Receipt** control does not. */
    @Test
    fun a_viewer_sees_no_receipt() {
        show(ReceiptSamples.PURCHASE, canEdit = false)
        compose.onNodeWithTag(Tags.PURCHASE_PRICE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.PURCHASE_RECEIPT).assertDoesNotExist()
        compose.onNodeWithTag(Tags.PURCHASE_EDIT).assertDoesNotExist()
    }

    /** No purchase: **Add purchase details**, and **Attach receipt** -- which is a plain upload, no AI. */
    @Test
    fun no_purchase_offers_add_and_attach() {
        show(null, aiReceipts = true)
        compose.onNodeWithTag(Tags.PURCHASE_ADD).assertIsDisplayed()
        compose.onNodeWithTag(Tags.PURCHASE_ATTACH).performClick()
        assertEquals(1, attached)
        assertEquals(0, aiAsked)
        compose.onNodeWithTag(Tags.RECEIPT_ENTRY_ITEM).assertTextEquals("AI add receipt")
    }

    /** A date entered with no warranty set brings the default, and the save is the whole purchase. */
    @Test
    fun a_date_brings_the_default_warranty_and_save_sends_the_whole_purchase() {
        show(null)
        compose.onNodeWithTag(Tags.PURCHASE_ADD).performClick()
        compose.onNodeWithTag(Tags.PURCHASE_PRICE).performTextInput("49,99")
        compose.onNodeWithTag(Tags.PURCHASE_DATE).performTextInput("2026-10-03")
        compose.onNodeWithTag(Tags.PURCHASE_SAVE).performClick()
        val write = saved.single()!!
        assertEquals(4_999L, write.priceMinor)
        assertEquals("EUR", write.currency)
        assertEquals(LocalDate(2028, 10, 3), write.warrantyUntil)
        assertEquals(WarrantySource.DEFAULT, write.warrantySource)
    }

    /**
     * monochrome.md section 3: a secondary button is a 1.5 dp edge in the foreground ink, not M3's grey
     * `outline`. Down the middle of **Attach**'s top quarter (above the label), the darkest pixel is the ink.
     * MUTATION (P1): make `monoOutlineEdge` return `MaterialTheme.colorScheme.outline` -> #767676.
     */
    @Test
    fun a_secondary_button_is_edged_in_the_ink() {
        show(purchase = null)
        val pixels = compose.onNodeWithTag(Tags.PURCHASE_ATTACH).captureByPixelCopy().toPixelMap()
        val x = pixels.width / 2
        val darkest = (0 until pixels.height / 4).map { pixels[x, it] }.minBy { it.luminance() }
        assertEquals(LightColors.onSurface, darkest)
    }
}
