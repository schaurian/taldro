package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Role
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.ui.SheetSurface
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ResolveSheet
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SheetModel
import com.taldro.app.vm.SheetPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Redesign 4.1: the place is the HEADLINE, so it is the one thing that may never be pushed off the sheet.
 *
 * 45 % is a fraction of the window while the action band is a fixed number of dp, so the two diverge as the
 * screen gets shorter. On a 360x640 dp phone 45 % is 288 dp and the `Here` band — Open at 56 dp over a
 * `FlowRow` of three 48 dp secondaries, which wraps to two rows at that width — takes about 168 of them; the
 * content column's `weight(1f)` then resolved to ZERO and the place block and the item row rendered at zero
 * height with nothing on screen to say so. 2595073 fixed exactly this at 411 dp by shrinking the secondaries;
 * one screen size down it came back, which is why the fix this pins is the height arithmetic
 * (`collapsedSheetFraction`) rather than another nudge to the band.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class SheetShortScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val at = Instant.parse("2026-09-11T00:00:00Z")

    private val inventory =
        InventorySummary(
            createdAt = at,
            id = "inv-1",
            itemCount = 3,
            name = "Home",
            role = Role.OWNER,
            updatedAt = at,
        )

    private fun itemOf(number: String? = null) =
        ItemDto(
            childCount = 0,
            createdAt = at,
            description = "",
            id = "item-c",
            inventoryId = inventory.id,
            // Two lines of name at 360 dp: the row the number has to share its budget with, at its tallest.
            name = "Cordless drill with a long enough name to wrap",
            properties = emptyMap(),
            quantity = 1,
            tags = listOf("t-drill"),
            updatedAt = at,
            number = number,
            parentId = "box-a",
        )

    private val tag = ScannedTag("t-drill", ScanSource.NFC, at)

    /** The variant with the tallest band: Open plus all three secondaries, which is what squeezed the content. */
    private fun liveSheetModel(
        number: String? = null,
        path: List<PathEntry> = listOf(PathEntry(id = "box-a", name = "Garage shelf B")),
    ) = SheetModel(
        state =
            ScanState.Resolved(
                tag,
                Resolution.Here(tag.value, itemOf(number), inventory, elsewhere = emptyList()),
            ),
        place = SheetPath.Known(path),
        strip = null,
        writesEnabled = true,
        viewer = false,
        error = null,
    )

    private fun heightOf(tag: String): Int =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .size
            .height

    private fun boundsOf(tag: String) =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .boundsInRoot

    private fun sheetInAWindow(
        widthDp: Int,
        heightDp: Int,
        number: String? = null,
        path: List<PathEntry>? = null,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                TaldroTheme(darkTheme = false) {
                    Box(modifier = Modifier.requiredSize(widthDp.dp, heightDp.dp)) {
                        SheetSurface(
                            imeVisible = false,
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                        ) {
                            ResolveSheet(
                                model = path?.let { liveSheetModel(number, it) } ?: liveSheetModel(number),
                                images = null,
                                onInput = {},
                                onDirtyChanged = {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun the_place_headline_and_the_item_row_survive_a_360x640_phone() {
        sheetInAWindow(widthDp = 360, heightDp = 640)
        assertTrue("the place headline rendered at zero height", heightOf(Tags.RESOLVE_PATH) > 0)
        assertTrue("the parent chip rendered at zero height", heightOf(Tags.RESOLVE_PARENT) > 0)
        assertTrue("the item's name rendered at zero height", heightOf(Tags.RESOLVE_NAME) > 0)
    }

    /** The same sheet on the size the design was drawn at, so the fix is not a short-screen special case. */
    @Test
    fun and_on_the_screen_the_design_was_drawn_at() {
        sheetInAWindow(widthDp = 411, heightDp = 891)
        assertTrue(heightOf(Tags.RESOLVE_PATH) > 0)
        assertTrue(heightOf(Tags.RESOLVE_PARENT) > 0)
        assertTrue(heightOf(Tags.RESOLVE_NAME) > 0)
    }

    /**
     * The NUMBER is what a person holding a printed label is matching, so it is the one thing on this sheet
     * that may be neither cut off the side nor pushed off the bottom. Both halves are asserted, because the
     * two failures had different causes and either one alone leaves the reader with the wrong number:
     *
     *  - SIDEWAYS. The name was squeezed to `maxLines = 1` and the number shared its column beside a 64 dp
     *    photo, so `№ e2e-num-1789451973007` rendered as `№ e2e-num-17894519` — a real number, a DIFFERENT
     *    one, with nothing to say it had been shortened. `hasVisualOverflow` is exactly that question.
     *  - DOWNWARDS. The number now has a line of its own, and a line the collapsed sheet does not pay for is
     *    scrollable-to and invisible. The action band is where the scrolling column's viewport ends.
     *
     * MUTATION for the first: put the number back inside the name's column (`Modifier.weight(1f)` on the
     * `Column`, the name at `maxLines = 1`) — the 20-character number overflows at 360 dp and
     * `hasVisualOverflow` is true.
     *
     * The second half is a GUARD here and not a proof, and the difference is worth stating. Putting
     * `SHEET_MIN_DP` back to 380f was run on the device and this test still passed: a composition rule's
     * window is not the app's, and the remaining difference is bigger than the gesture bar below allows for.
     * What proved the height was the app itself — e2e flow 15 asserts `resolve.number` is visible, and it
     * FAILED at 380 dp and passes at 432. That is the mutation for [SHEET_MIN_DP]; this case keeps the slack
     * from silently collapsing between runs of it.
     *
     * The heights are what the SLOT is offered, not the window: `SheetSurface` is a `BoxWithConstraints` on
     * the room it is given, which is the window less the status bar. On the e2e AVD that is 914 − 49 = 865,
     * and on the shortest phone the design is drawn for 640 − 49 = 591. Testing the window heights instead is
     * how the first version of this test passed while the app clipped — it handed the sheet 49 dp the real
     * one never has.
     *
     * The slack asked for is a margin and NOT a model of the app's window. Demanding a gesture bar's worth of
     * it was tried and measured 45 px at 411x865 against 84 px asked, while the SAME content at 360x591 had
     * more than 84 — the two sizes are not comparable, because a `requiredSize` taller than the rule's own
     * activity window is clipped by it. An absolute figure from this rule therefore says nothing about the
     * phone, which is the same lesson as the paragraph above, one layer down.
     */
    @Test
    fun a_twenty_character_number_is_whole_and_inside_the_collapsed_sheet_on_the_e2e_phone() {
        sheetInAWindow(widthDp = 411, heightDp = 865, number = "SN-1178-2026-000-042")
        assertTheWholeNumberIsInsideTheCollapsedSheet()
    }

    @Test
    fun and_on_the_shortest_phone_the_design_is_drawn_for() {
        sheetInAWindow(widthDp = 360, heightDp = 591, number = "SN-1178-2026-000-042")
        assertTheWholeNumberIsInsideTheCollapsedSheet()
    }

    /**
     * A thing two levels down -- "Basement › Shelf 1", so the place block is a crumb line ABOVE the parent chip --
     * is the row this sheet is opened on most, and the floor did not pay for that crumb line: on the e2e AVD the
     * item row was cut through its middle under Open ("Christmas" with half a quantity stepper, no number), the
     * capture of 2026-12-12. Run in a window as tall as that phone's (`w411dp-h914dp`), because in the rule's
     * default window the 865 dp box is clipped and a floor change is invisible -- the reason the case above is
     * only a guard.
     *
     * MUTATION (run): put `SHEET_MIN_DP` back to 432f -- the number sits under the action band and this fails.
     */
    @Test
    @Config(qualifiers = "w411dp-h914dp")
    fun a_thing_two_levels_down_keeps_its_number_inside_the_collapsed_sheet_on_the_e2e_phone() {
        sheetInAWindow(
            widthDp = 411,
            heightDp = 865,
            number = "000-002",
            path = listOf(PathEntry(id = "room", name = "Basement"), PathEntry(id = "box-a", name = "Shelf 1")),
        )
        assertTheWholeNumberIsInsideTheCollapsedSheet()
    }

    /**
     * The same thing on an iPhone 17's slot (402 x 874 pt, less a 62 pt status bar), where the band's three
     * secondaries no longer fit one row and wrap to two: on the simulator the parent chip was cut in half and
     * the item row was not on screen at all (capture of 2026-12-12). The floor pays for that second row too.
     * iOS sets the same words wider than this rule does, so the wrap is reproduced at a 1.15 text scale -- a
     * setting a phone can have anyway.
     *
     * MUTATION (run): put `SHEET_MIN_DP` back to 492f -- the number is clipped and this fails.
     */
    @Test
    @Config(qualifiers = "w402dp-h874dp")
    fun and_on_an_iphone_width_where_the_band_wraps() {
        sheetInAWindow(
            widthDp = 402,
            heightDp = 812,
            number = "000-002",
            path = listOf(PathEntry(id = "room", name = "Basement"), PathEntry(id = "box-a", name = "Shelf 1")),
            fontScale = WIDER_TEXT,
        )
        assertTheWholeNumberIsInsideTheCollapsedSheet()
    }

    private fun assertTheWholeNumberIsInsideTheCollapsedSheet() {
        assertTrue("the name rendered at zero height", heightOf(Tags.RESOLVE_NAME) > 0)
        assertTrue("the number rendered at zero height", heightOf(Tags.RESOLVE_NUMBER) > 0)
        val number = boundsOf(Tags.RESOLVE_NUMBER)
        // `boundsInRoot` is CLIPPED to the scrolling viewport, and a line scrolled wholly out of it reports an empty
        // rect at the origin -- whose bottom, 0, sits comfortably above the band, so the slack below read as a pass
        // for a number nobody could see. Whole means the drawn height is the laid-out height.
        assertEquals(
            "the number is clipped by the sheet's viewport",
            heightOf(Tags.RESOLVE_NUMBER).toFloat(),
            number.height,
            1f,
        )
        val band = boundsOf(Tags.RESOLVE_PRIMARY)
        val slack = band.top - number.bottom
        val needed = with(compose.density) { CLEARANCE_DP.dp.toPx() }
        assertTrue(
            "only ${slack}px of slack under the number; it needs ${needed}px to be a line and not a sliver",
            slack >= needed,
        )
        val drawn = textLayoutOf(Tags.RESOLVE_NUMBER)
        assertFalse(
            "the number was truncated: '${drawn.layoutInput.text}' did not fit the line it was given",
            drawn.hasVisualOverflow,
        )
    }

    private companion object {
        /** A margin, so "the number's bottom pixel is the band's top pixel" does not read as a pass. */
        const val CLEARANCE_DP = 8

        /** iOS's text at its default size measures about this much wider than the rule's. */
        const val WIDER_TEXT = 1.15f
    }

    /**
     * What the number's `Text` actually LAID OUT, which is the only witness to a truncation: the node is there
     * and its bounds are inside the sheet either way, and an ellipsis is drawn rather than reported.
     */
    private fun textLayoutOf(tag: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose
            .onNodeWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(results)
        return results.first()
    }
}
