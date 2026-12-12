package com.taldro.app.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.scan.ScannerState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.LocateLine
import com.taldro.app.ui.screens.CameraGround
import com.taldro.app.ui.screens.HomeEmptyState
import com.taldro.app.ui.screens.HomeList
import com.taldro.app.ui.screens.InventoryPickSheet
import com.taldro.app.ui.screens.LookupPanel
import com.taldro.app.ui.screens.ScanStrip
import com.taldro.app.ui.screens.SearchField
import com.taldro.app.ui.theme.DarkColors
import com.taldro.app.ui.theme.ExtendedColors
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.ui.theme.extended
import com.taldro.app.vm.HomeRow
import com.taldro.app.vm.HomeUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Home's surfaces, on the three things `commonTest` cannot reach: what is actually laid out, what is actually
 * painted, and where the focus actually goes.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class HomeSurfacesTest {
    @get:Rule
    val compose = createComposeRule()

    // --- the bite the tape strip takes out of the list ---

    /**
     * The strip is drawn OVER the list rather than above it, so the list has to end short of it. Without the
     * inset the last row was clipped and — worse — `home.loadMore` and `home.terminator` sat underneath a
     * Surface that consumes the tap, so the keyboard-reachable path to the next page could not be reached at
     * all once a Stow session had started.
     *
     * What is measured is the GAP between the end of the content and the bottom of the scroll container, both
     * read in the same coordinate space, for one state of the composition and then the other. Absolute bounds
     * were no use: `getBoundsInRoot` is measured from the test activity's root rather than from the box this
     * list was handed. The list is longer than the box and pinned to its true end first, because a short list
     * is top-aligned and a list merely scrolled far enough to reveal its last row has not reached the end.
     */
    @Test
    fun theListEndsAboveTheBandTheTapeStripDrawsOver() {
        var inset by mutableStateOf(0.dp)
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(modifier = Modifier.fillMaxWidth().height(BOX)) {
                    HomeList(
                        state = state(rows = rows(12)),
                        onOpen = {},
                        onEnter = {},
                        onLoadMore = {},
                        onLookup = {},
                        bottomInset = inset,
                    )
                }
            }
        }

        // No session: the only thing under the last row is the list's own gutter.
        val withoutStrip = gapUnderTheContent()

        // One scan in: the strip covers the bottom STRIP dp, and the content must stop above it.
        compose.runOnIdle { inset = STRIP }
        compose.waitForIdle()
        val withStrip = gapUnderTheContent()

        assertTrue(
            "the content stops $withStrip above the end of the list with the strip and $withoutStrip " +
                "without it: it is not making room for the $STRIP the strip draws over",
            withStrip - withoutStrip >= STRIP - SLACK,
        )
    }

    // --- the look-up button's ink ---

    /**
     * `TextButton`'s default content colour is the scheme's `primary`, which knows nothing about the ground it
     * is on. The strip's ground is the state's container colour, and the review measured 3.6-3.9 against the
     * four of them in dark — under AA's 4.5. The word must take the ink the band was built with.
     *
     * In the monochrome palette (docs/design/theme.md) the band's ink and `primary` are the same white, so
     * this case no longer tells them apart; it holds the ink to the band's own and to AA, and the refused case
     * below (red ink, not primary) is the one that still fails if the button falls back to `primary`.
     */
    @Test
    fun theLookUpWordTakesTheStripsOwnInkAndNotTheSchemesPrimary() {
        var extended: ExtendedColors? = null
        compose.setContent {
            TaldroTheme(darkTheme = true) {
                extended = MaterialTheme.extended
                ScanStrip(
                    state = ScanState.Idle,
                    scanner = ScannerState.Armed,
                    status = null,
                    onLookup = {},
                    onTapToScan = {},
                )
            }
        }
        compose.waitForIdle()

        val colors = requireNotNull(extended)
        val ink = dominantInk(background = colors.unknownContainer)

        assertEquals("the word is not painted in the band's own ink", colors.onUnknownContainer.value, ink.value)
        val ratio = contrast(ink, colors.unknownContainer)
        assertTrue("contrast $ratio is under AA's 4.5 against the strip", ratio >= AA_CONTRAST)
    }

    /** The ink follows the STATE: a resolved band is a different colour and the word is legible on that too. */
    @Test
    fun theLookUpWordIsLegibleOnEveryStateTheStripCanBeIn() {
        var extended: ExtendedColors? = null
        compose.setContent {
            TaldroTheme(darkTheme = true) {
                extended = MaterialTheme.extended
                ScanStrip(
                    state = ScanState.Failed(tag(), TaldroError.Network(IllegalStateException("offline")), null),
                    scanner = ScannerState.Armed,
                    status = null,
                    onLookup = {},
                    onTapToScan = {},
                )
            }
        }
        compose.waitForIdle()

        val colors = requireNotNull(extended)
        val ink = dominantInk(background = colors.refusedContainer)
        assertEquals(colors.onRefusedContainer.value, ink.value)
        assertTrue("contrast is under AA on the refused band", contrast(ink, colors.refusedContainer) >= AA_CONTRAST)
    }

    // --- the search field's IME action ---

    /**
     * The query is live as you type, so Search has nothing to send. What it must do is get out of the way: an
     * empty `onSearch` left the keyboard standing over the results it had just filtered.
     */
    @Test
    fun theSearchActionClearsTheFocusSoTheResultsAreVisible() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                var query by remember { mutableStateOf("") }
                SearchField(state = state().copy(query = query), onQuery = { query = it })
            }
        }

        compose.onNodeWithTag(Tags.BROWSE_SEARCH).performClick()
        compose.onNodeWithTag(Tags.BROWSE_SEARCH).performTextInput("drill")
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.BROWSE_SEARCH).assertIsFocused()

        compose.onNodeWithTag(Tags.BROWSE_SEARCH).performImeAction()

        // NOT `waitForIdle()`. Clearing the focus travels the focus owner and the platform's input connection,
        // neither of which is a composition or an animation, so "idle" can be true with the field still
        // focused — and this case failed intermittently for exactly that. Wait on the thing being asserted.
        compose.waitUntil(FOCUS_TIMEOUT_MS) {
            compose
                .onAllNodes(hasTestTag(Tags.BROWSE_SEARCH))
                .fetchSemanticsNodes()
                .any { it.config.getOrNull(SemanticsProperties.Focused) == false }
        }
        compose.onNodeWithTag(Tags.BROWSE_SEARCH).assertIsNotFocused()
    }

    // --- what an empty list says ---

    /** A listing that FAILED is not an empty one, and must not invite a first item under its own error. */
    @Test
    fun aFailedListingSaysSoInsteadOfInvitingAFirstItem() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                HomeEmptyState(
                    state = state().copy(error = TaldroError.Network(IllegalStateException("offline"))),
                    onLookup = {},
                )
            }
        }

        compose.onNodeWithText("Couldn't load your things").assertIsDisplayed()
        assertAbsent("Nothing here yet")
    }

    /** The first page in flight has a sign of its own: a blank Home is indistinguishable from an empty one. */
    @Test
    fun aFirstPageInFlightDrawsTheHairlineRatherThanABlankScreen() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(modifier = Modifier.fillMaxWidth().height(400.dp)) {
                    HomeList(
                        state = state().copy(loading = true),
                        onOpen = {},
                        onEnter = {},
                        onLoadMore = {},
                        onLookup = {},
                    )
                }
            }
        }

        compose.onNodeWithTag(Tags.HOME_PROGRESS, useUnmergedTree = true).assertExists()
        assertAbsent("Nothing here yet")
    }

    // --- the monochrome floating layers, the camera's ground, the control radius ---

    /**
     * Look up is a sheet over Home (theme.md section 7): its scrim is the spec's black at .40 in light,
     * not the 0.32 the panel used to hard-code, and its ground is `--popover` (`surfaceContainer`), the
     * floating-layer surface, not the dialog step above it.
     *
     * MUTATION: put `scrim.copy(alpha = 0.32f)` back in `LookupPanel` and the first assertion fails (#ADADAD is
     * not #999999); put `surfaceContainerHigh` back as the panel's colour and the second fails (#EBEBEB).
     */
    @Test
    fun theLookupPanelDimsWithTheSpecScrimAndSitsOnThePopoverGround() {
        var scrim = Color.Unspecified
        var page = Color.Unspecified
        var popover = Color.Unspecified
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                scrim = MaterialTheme.extended.scrim
                page = MaterialTheme.colorScheme.background
                popover = MaterialTheme.colorScheme.surfaceContainer
                Box(Modifier.fillMaxSize().background(page)) {
                    LookupPanel(onSubmit = {}, onCamera = {}, onClose = {}, onDirtyChanged = {})
                }
            }
        }
        compose.waitForIdle()

        val dimmed = scrim.compositeOver(page)
        val corner = compose.onNodeWithTag(Tags.SCAN_LOOKUP_SCRIM).captureByPixelCopy().toPixelMap()[2, 2]
        assertTrue("the scrim paints $corner, not the spec's $dimmed", near(dimmed, corner))
        val ground =
            dominantColour(
                compose.onNodeWithText("Hold a tag to the back of the phone, or type its tag or number here."),
            )
        assertEquals("the panel is not on the popover ground", popover.value, ground.value)
    }

    /**
     * The camera and the photo keep their black ground in either theme, so what is drawn over it has to come
     * from the dark scheme. In light mode the inherited primary was a black fill on that black ground.
     *
     * MUTATION: drop the `MaterialTheme(colorScheme = DarkColors, ...)` wrapper from `CameraGround` (keep the
     * black Box) and the button's fill is the light primary, black, and the assertion fails.
     */
    @Test
    fun theCameraGroundDrawsItsControlsInTheDarkSchemeInLightMode() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                CameraGround {
                    Button(onClick = {}, modifier = Modifier.testTag(PROBE)) { Text("Close") }
                }
            }
        }
        compose.waitForIdle()

        val fill = dominantColour(compose.onNodeWithTag(PROBE))
        assertEquals("the camera's primary is not the dark scheme's white fill", DarkColors.primary.value, fill.value)
    }

    /**
     * Buttons take the 10 dp control radius (section 2), not M3's pill. A point 4 dp in from a corner of a
     * 56 dp button is inside a 10 dp rounding and outside a 28 dp one, so it reads the fill or the ground.
     *
     * MUTATION: drop `shape = MaterialTheme.shapes.medium` from the confirm `Button` in `InventoryPickSheet` and
     * the corner sample is the sheet's white ground, not the black fill.
     */
    @Test
    fun aButtonTakesTheControlRadiusNotThePill() {
        var fill = Color.Unspecified
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                fill = MaterialTheme.colorScheme.primary
                InventoryPickSheet(
                    choices = listOf(inventory("Home")),
                    preselected = "00000000-0000-7000-8000-0000000000ff",
                    onPick = {},
                    onCancel = {},
                )
            }
        }
        compose.waitForIdle()

        val node = compose.onNodeWithTag(Tags.SHARE_PICK_CONFIRM)
        val inset = with(compose.density) { CORNER_PROBE.roundToPx() }
        val corner = node.captureByPixelCopy().toPixelMap()[inset, inset]
        assertTrue("4 dp into the corner is $corner, not the button's $fill: a pill", near(fill, corner))
    }

    // ------------------------------------------------------------ helpers

    /**
     * How much empty space the list leaves under its last item, once it is scrolled as far as it goes. The
     * swipes are what make "as far as it goes" true: `performScrollToNode` stops the moment the node is
     * visible, which for the last item is not the same as the end of the list.
     */
    private fun gapUnderTheContent(): Dp {
        val list = compose.onNode(hasScrollAction())
        list.performScrollToNode(hasTestTag(Tags.HOME_TERMINATOR))
        compose.waitForIdle()
        repeat(SWIPES_TO_THE_END) {
            list.performTouchInput { swipeUp() }
            compose.waitForIdle()
        }
        val terminator = compose.onNodeWithTag(Tags.HOME_TERMINATOR, useUnmergedTree = true)
        terminator.assertIsDisplayed()
        return list.getBoundsInRoot().bottom - terminator.getBoundsInRoot().bottom
    }

    private fun assertAbsent(text: String) {
        assertTrue(
            "\"$text\" is on screen when it should not be",
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty(),
        )
    }

    /** The most common colour in the captured node: the ground of a run of text, the fill of a button. */
    private fun dominantColour(node: SemanticsNodeInteraction): Color {
        val pixels = node.captureByPixelCopy().toPixelMap()
        val counts = mutableMapOf<ULong, Int>()
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val c = pixels[x, y].value
                counts[c] = (counts[c] ?: 0) + 1
            }
        }
        return Color(requireNotNull(counts.maxByOrNull { it.value }).key)
    }

    /**
     * The most common colour in the captured node that is not its background. For a run of text on a flat
     * ground that is the ink the glyphs are drawn with: the core of every stroke is the exact colour and only
     * the edges are blended into the ground.
     */
    private fun dominantInk(background: Color): Color {
        val pixels = compose.onNodeWithTag(Tags.SCAN_LOOKUP, useUnmergedTree = true).captureByPixelCopy().toPixelMap()
        val counts = mutableMapOf<ULong, Int>()
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val c = pixels[x, y]
                if (near(c, background)) continue
                counts[c.value] = (counts[c.value] ?: 0) + 1
            }
        }
        val top = counts.maxByOrNull { it.value } ?: error("the node is a flat field of its background colour")
        return Color(top.key)
    }

    private fun near(
        a: Color,
        b: Color,
    ): Boolean =
        abs(a.red - b.red) < CHANNEL_EPS &&
            abs(a.green - b.green) < CHANNEL_EPS &&
            abs(a.blue - b.blue) < CHANNEL_EPS

    /** WCAG 2.1 contrast ratio, so the assertion is the same number the review quoted. */
    private fun contrast(
        a: Color,
        b: Color,
    ): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun luminance(c: Color): Double {
        fun channel(v: Float): Double {
            val s = v.toDouble()
            return if (s <= SRGB_KNEE) s / SRGB_SLOPE else ((s + SRGB_OFFSET) / SRGB_SCALE).pow(SRGB_GAMMA)
        }
        return R_WEIGHT * channel(c.red) + G_WEIGHT * channel(c.green) + B_WEIGHT * channel(c.blue)
    }

    private fun tag() = ScannedTag("e2e-item-c", ScanSource.NFC, Instant.fromEpochSeconds(0))

    private fun state(rows: List<HomeRow> = emptyList()) =
        HomeUiState(inventoryName = "Home", hasInventory = true, rows = rows)

    private fun rows(n: Int): List<HomeRow> =
        (1..n).map { i ->
            HomeRow(
                item =
                    ItemDto(
                        childCount = 0,
                        createdAt = Instant.fromEpochSeconds(0),
                        description = "",
                        id = "itm-$i",
                        inventoryId = "inv-1",
                        name = "Thing $i",
                        properties = emptyMap(),
                        quantity = 1,
                        tags = emptyList(),
                        updatedAt = Instant.fromEpochSeconds(0),
                    ),
                locate = LocateLine.TopLevel,
            )
        }

    private companion object {
        /** A collapsed-to-expanded tape strip is 48-288 dp; this stands in for one of them. */
        val STRIP = 120.dp
        val BOX = 600.dp

        /** Enough to pin a twelve-row list to its end; further swipes at the end are inert. */
        const val SWIPES_TO_THE_END = 4

        /** Inside a 10 dp corner rounding, outside a pill's. */
        val CORNER_PROBE = 4.dp
        const val PROBE = "test.cameraProbe"

        /** One dp for the rounding between a Dp boundary and a laid-out pixel. */
        val SLACK = 1.dp

        const val AA_CONTRAST = 4.5
        const val CHANNEL_EPS = 0.02f

        /** Long enough for a focus clear that has to cross the platform input connection; it takes ms. */
        const val FOCUS_TIMEOUT_MS = 3_000L
        const val SRGB_KNEE = 0.03928
        const val SRGB_SLOPE = 12.92
        const val SRGB_OFFSET = 0.055
        const val SRGB_SCALE = 1.055
        const val SRGB_GAMMA = 2.4
        const val R_WEIGHT = 0.2126
        const val G_WEIGHT = 0.7152
        const val B_WEIGHT = 0.0722
    }
}
