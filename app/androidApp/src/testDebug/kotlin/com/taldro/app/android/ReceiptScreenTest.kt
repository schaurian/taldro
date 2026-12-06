package com.taldro.app.android

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ReceiptActions
import com.taldro.app.ui.screens.ReceiptBody
import com.taldro.app.ui.theme.LightColors
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.ReceiptCopy
import com.taldro.app.vm.ReceiptUiState
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The receipt review on a device (#377, Task 20): the offered rows, **Not added** collapsed until asked, the Keep
 * switch, **Save n** counting the ticked rows, and the totals warning only when the lines do not add up.
 */
@RunWith(RobolectricTestRunner::class)
class ReceiptScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun composeResources() = installComposeResourcesContext()

    private val kept = mutableListOf<Boolean>()
    private var notAddedTaps = 0

    /** The review is a lazy list: a row below the fold is not composed until the list is scrolled to it. */
    private fun scrolled(tag: String): SemanticsNodeInteraction {
        compose.onNodeWithTag(Tags.RECEIPT_LIST).performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag)
    }

    private fun show(state: ReceiptUiState) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                ReceiptBody(
                    state,
                    ReceiptActions(setKeep = { kept += it }, toggleNotAdded = { notAddedTaps += 1 }),
                )
            }
        }
    }

    /** Two items and a consumable are offered; food and the deposit are not, and wait under **Not added**. */
    @Test
    fun the_offered_rows_show_and_not_added_is_collapsed() {
        show(ReceiptSamples.review())
        scrolled(Tags.receiptRowTick(0)).assertIsOn()
        scrolled(Tags.receiptRowTick(1)).assertIsOn()
        scrolled(Tags.receiptRowTick(2)).assertIsOff()
        compose.onNodeWithTag(Tags.receiptRow(3)).assertDoesNotExist()
        scrolled(Tags.RECEIPT_NOT_ADDED).assertTextEquals(ReceiptCopy.notAdded(2))
        compose.onNodeWithTag(Tags.RECEIPT_NOT_ADDED).performClick()
        assertEquals(1, notAddedTaps)
    }

    @Test
    fun not_added_expands_to_the_rest() {
        show(ReceiptSamples.review().copy(showNotAdded = true))
        scrolled(Tags.receiptRow(3)).assertIsDisplayed()
        scrolled(Tags.receiptRow(4)).assertIsDisplayed()
    }

    /** Keep is on by default and is one control: the row toggles and reports the new value. */
    @Test
    fun the_keep_switch() {
        show(ReceiptSamples.review())
        scrolled(Tags.RECEIPT_KEEP).assertIsOn().performClick()
        assertEquals(listOf(false), kept)
        compose.onNodeWithText(ReceiptCopy.KEEP_HINT).assertExists()
    }

    /** **Save n** counts what will be written: the two ticked rows. */
    @Test
    fun save_counts_the_ticked_rows() {
        show(ReceiptSamples.review())
        compose.onNodeWithTag(Tags.RECEIPT_SAVE).assertTextEquals(ReceiptCopy.save(2))
    }

    /** The warning appears exactly when the server says the lines do not add up. */
    @Test
    fun the_totals_warning() {
        show(ReceiptSamples.review(totalsAgree = false))
        scrolled(Tags.RECEIPT_TOTALS).assertTextEquals(ReceiptCopy.TOTALS)
    }

    /**
     * monochrome.md section 5: the totals line is a warning, so it is the ink and never the one red. The darkest
     * pixel of the line is a fully covered glyph pixel. MUTATION (R1): put `colorScheme.error` back as its colour
     * -> the darkest pixel is #D70015.
     */
    @Test
    fun the_totals_warning_is_the_ink_not_the_red() {
        show(ReceiptSamples.review(totalsAgree = false))
        val pixels = scrolled(Tags.RECEIPT_TOTALS).captureByPixelCopy().toPixelMap()
        val darkest =
            (0 until pixels.height)
                .flatMap { y -> (0 until pixels.width).map { x -> pixels[x, y] } }
                .minBy { it.luminance() }
        assertEquals(LightColors.onSurface, darkest)
    }

    @Test
    fun no_totals_warning_when_they_agree() {
        show(ReceiptSamples.review(totalsAgree = true))
        compose.onNodeWithTag(Tags.RECEIPT_TOTALS).assertDoesNotExist()
    }

    /** The choose stage says what is sent before anything is: the privacy line, and no photo where none is read. */
    @Test
    fun choosing_shows_the_privacy_line_and_offers_pdf_and_paste() {
        show(ReceiptSamples.choose())
        compose.onNodeWithTag(Tags.RECEIPT_PRIVACY).assertTextEquals(ReceiptCopy.PRIVACY)
        compose.onNodeWithTag(Tags.RECEIPT_PICK).assertIsDisplayed()
        compose.onNodeWithTag(Tags.RECEIPT_PASTE).assertIsDisplayed()
        compose.onNodeWithTag(Tags.RECEIPT_READ).assertTextEquals(ReceiptCopy.READ)
    }
}
