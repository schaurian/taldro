package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.taldro.app.auth.VerificationState
import com.taldro.app.ui.SheetScrim
import com.taldro.app.ui.SheetSurface
import com.taldro.app.ui.components.DraftedMark
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.ItemCard
import com.taldro.app.ui.components.QueuedChip
import com.taldro.app.ui.components.TaldroButton
import com.taldro.app.ui.components.TaldroOutlinedButton
import com.taldro.app.ui.components.VerificationBanner
import com.taldro.app.ui.theme.DarkColors
import com.taldro.app.ui.theme.DarkExtendedColors
import com.taldro.app.ui.theme.LightColors
import com.taldro.app.ui.theme.LightExtendedColors
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

/**
 * The shared components and the shell, painted from docs/design/theme.md and nothing else: variants told
 * apart by fill, edge or none (section 3), `--muted` chips with ink text (section 5), cards on a `--border` edge
 * and floating layers on `--popover` (section 7), and the spec's scrim (section 1). Each test names the mutation
 * that turns it red.
 */
@RunWith(RobolectricTestRunner::class)
class MonochromeComponentsTest {
    @get:Rule
    val compose = createComposeRule()

    /** Mutation (M1): give `TaldroOutlinedButton` the 1 dp `outline` edge -> its edge is #767676, not the ink. */
    @Test
    fun theSecondaryButtonIsEdgedInTheInk() {
        show { TaldroOutlinedButton(onClick = {}) { Text("Cancel") } }
        val pixels = capture()
        assertEquals(LightColors.onSurface, pixels[1, pixels.height / 2])
    }

    /** Mutation (M2): drop `disabledContainerColor = Transparent` -> M3 fills it with the ink at 12 %. */
    @Test
    fun aDisabledPrimaryButtonLosesItsFill() {
        show { TaldroButton(onClick = {}, enabled = false) { Text("Save") } }
        assertEquals(LightColors.background, dominant(capture()))
    }

    /** Mutation (M3): ignore `destructive` in `filledColors` -> the confirm is the black primary fill. */
    @Test
    fun aDestructiveConfirmIsTheOneRed() {
        show { TaldroButton(onClick = {}, destructive = true) { Text("Delete") } }
        assertEquals(LightColors.error, dominant(capture()))
    }

    /** Mutation (M4): put the edge back to `outline` on a non-destructive hold -> #767676 at the edge. */
    @Test
    fun aHoldIsEdgedLikeTheSecondaryButton() {
        show { HoldToConfirm(label = "Stow here", onConfirm = {}) }
        // The outline sits inside the hold's own 16 dp side padding, so the edge is the first pixel off the ground.
        val pixels = capture()
        val row = pixels.height / 2
        val edge = (0 until pixels.width).first { pixels[it, row] != LightColors.background }
        assertEquals(LightColors.onSurface, pixels[edge, row])
    }

    /** Mutation (M5): drop the card's `border` -> the left edge is the `--card` ground (#FAFAFA). */
    @Test
    fun anItemCardStandsOnTheBorderEdge() {
        show(Modifier.width(CARD_DP.dp)) {
            ItemCard(item = item("Drill"), rowTag = "row", enterTag = "enter", onOpen = {}, onEnter = null)
        }
        val pixels = capture()
        assertEquals(LightExtendedColors.border, pixels[1, pixels.height / 2])
    }

    /** Mutation (M6): put back the disabled `AssistChip` -> the words are the 38 % disabled ink, not black. */
    @Test
    fun theQueuedChipWritesInTheFullInk() {
        show { QueuedChip() }
        val darkest = darkest(capture())
        assertTrue("darkest glyph pixel $darkest is not the ink", darkest.luminance() < INK_LUMINANCE)
    }

    /** Mutation (M7): paint `DraftedMark` in `surfaceVariant` again -> the brand tint is gone. */
    @Test
    fun theDraftedMarkIsABrandTintedChip() {
        show(dark = true) { DraftedMark(tag = "drafted") }
        assertEquals(DarkColors.primaryContainer, dominant(capture()))
    }

    /** Mutation (M8): put `surfaceVariant` back on the banner -> the dark amber tint is gone. */
    @Test
    fun theVerificationBannerIsAnAmberWarning() {
        show(Modifier.width(CARD_DP.dp), dark = true) {
            VerificationBanner(
                state = VerificationState(show = true, email = "a@b.c", busy = false, notice = null),
                onResend = {},
                bannerTag = "banner",
                resendTag = "resend",
                noticeTag = "notice",
            )
        }
        assertEquals(DarkExtendedColors.trashedContainer, dominant(capture()))
    }

    /** Mutation (M9): drop the sheet's `color` -> M3's default `surface` (#FFFFFF), not `--popover` (#F5F5F5). */
    @Test
    fun theSheetIsThePopoverLayer() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.requiredSize(SHEET_W_DP.dp, SHEET_H_DP.dp).testTag(TAG)) {
                    SheetSurface(imeVisible = false, modifier = Modifier.align(Alignment.BottomCenter)) {}
                }
            }
        }
        compose.waitForIdle()
        val pixels = capture()
        assertEquals(LightColors.surfaceContainer, pixels[pixels.width / 2, pixels.height - BODY_INSET_PX])
    }

    /** Mutation (M10): put `colorScheme.scrim.copy(alpha = 0.32f)` back -> white dims to #ADADAD, not #999999. */
    @Test
    fun theScrimIsTheSpecsFortyPercent() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.requiredSize(SHEET_W_DP.dp, SHEET_W_DP.dp).testTag(TAG)) { SheetScrim(onDismiss = {}) }
            }
        }
        compose.waitForIdle()
        val pixels = capture()
        val red = pixels[pixels.width / 2, pixels.height / 2].red
        // Black at .40 over white: 0.6 of full in each channel.
        assertTrue("scrim channel $red is not 0.6", abs(red - SCRIM_OVER_WHITE) < TOLERANCE)
    }

    private fun show(
        modifier: Modifier = Modifier,
        dark: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = dark) {
                Box(modifier.wrapContentSize(Alignment.TopStart).testTag(TAG)) { content() }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(): PixelMap = compose.onNodeWithTag(TAG).captureByPixelCopy().toPixelMap()

    private fun dominant(pixels: PixelMap): Color {
        val counts = mutableMapOf<Color, Int>()
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) counts.merge(pixels[x, y], 1, Int::plus)
        return counts.maxByOrNull { it.value }?.key ?: error("nothing captured")
    }

    private fun darkest(pixels: PixelMap): Color {
        var best = Color.White
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                if (pixels[x, y].luminance() < best.luminance()) best = pixels[x, y]
            }
        }
        return best
    }

    private companion object {
        const val TAG = "mono.probe"
        const val CARD_DP = 200
        const val SHEET_W_DP = 300
        const val SHEET_H_DP = 600
        const val BODY_INSET_PX = 20
        const val INK_LUMINANCE = 0.05f
        const val SCRIM_OVER_WHITE = 0.6f
        const val TOLERANCE = 0.02f
    }
}
