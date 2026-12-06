package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.api.generated.models.Role
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.AccountSegments
import com.taldro.app.ui.screens.MemberRow
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanItemsWarning
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.screens.accountOutlineBorder
import com.taldro.app.ui.theme.DarkColors
import com.taldro.app.ui.theme.DarkExtendedColors
import com.taldro.app.ui.theme.LightColors
import com.taldro.app.ui.theme.LightExtendedColors
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.MembersUiState
import com.taldro.app.vm.PlanUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The account and admin screens in the monochrome tokens (docs/design/monochrome.md): cards are `--card` with a
 * `--border` edge, chips are `--muted`, the segmented control raises its selected segment, the secondary button
 * has a 1.5 dp foreground edge, the warning is outlined in the foreground, and the progress bar is 6 dp on the
 * `--divider` track. Dark is where most of these differ from the roles they replaced, so most cases render dark.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class AccountMonochromeTest {
    @get:Rule
    val compose = createComposeRule()

    /**
     * A member row is a card: `--card` (#0A0A0A in dark) with the #333333 `--border` edge.
     * Mutation (A1): `AccountCard` back on `surfaceContainer` -> the fill is #141414.
     * Mutation (A2): drop `AccountCard`'s border -> the edge pixel is the fill.
     */
    @Test
    fun aMemberRowIsTheCardStepWithItsBorderEdge() {
        compose.setContent { TaldroTheme(darkTheme = true) { Column(Modifier.fillMaxWidth()) { viewerRow() } } }
        val pixels = compose.onNodeWithTag(Tags.membersRow(USER)).captureByPixelCopy().toPixelMap()
        assertEquals("fill", DarkColors.surfaceContainerLow, dominant(pixels))
        // Halfway down the left edge: the 1 dp edge, clear of the 16 dp corners.
        assertEquals("edge", DarkExtendedColors.border, pixels[1, pixels.height / 2])
    }

    /**
     * A role a viewer cannot change is a `--muted` chip (#292929 in dark).
     * Mutation (A3): put `secondaryContainer` back as `RoleChip`'s colour -> #333333.
     */
    @Test
    fun aReadOnlyRoleIsAMutedChip() {
        compose.setContent { TaldroTheme(darkTheme = true) { Column(Modifier.fillMaxWidth()) { viewerRow() } } }
        val pixels = compose.onNodeWithTag(Tags.membersRole(USER)).captureByPixelCopy().toPixelMap()
        assertEquals(DarkColors.surfaceVariant, dominant(pixels))
    }

    /**
     * The selected segment is raised off the `--muted` track (#333333 on #292929 in dark), it alone is
     * `selected`, and a tap selects.
     * Mutation (A4): paint the selected segment `surfaceVariant` -> its fill is the track's.
     * Mutation (A5): drop `selectable` -> `assertIsSelected` finds no selected state.
     */
    @Test
    fun theSelectedSegmentIsRaisedOffTheMutedTrack() {
        var picked = ""
        compose.setContent {
            TaldroTheme(darkTheme = true) {
                AccountSegments(
                    options = listOf("System", "Light", "Dark"),
                    selected = "Light",
                    label = { it },
                    tag = { "seg.$it" },
                    onSelect = { picked = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        val on = compose.onNodeWithTag("seg.Light").captureByPixelCopy().toPixelMap()
        val off = compose.onNodeWithTag("seg.System").captureByPixelCopy().toPixelMap()
        assertEquals("selected", DarkExtendedColors.segmentSelected, dominant(on))
        assertEquals("track", DarkColors.surfaceVariant, dominant(off))
        compose.onNodeWithTag("seg.Light").assertIsSelected()
        compose.onNodeWithTag("seg.System").assertIsNotSelected().performClick()
        assertEquals("System", picked)
    }

    /**
     * A secondary button's edge is 1.5 dp of `--foreground` (white in dark), not M3's 1 dp `outline` (#8A8A8A).
     * Mutation (A6): `accountOutlineBorder` back to `outline` -> the edge pixel is grey.
     */
    @Test
    fun theSecondaryButtonIsOutlinedInTheForeground() {
        compose.setContent {
            TaldroTheme(darkTheme = true) {
                Box(Modifier.wrapContentSize(Alignment.TopStart)) {
                    OutlinedButton(onClick = {}, border = accountOutlineBorder(), modifier = Modifier.testTag(TAG)) {
                        Text("Save name")
                    }
                }
            }
        }
        val pixels = compose.onNodeWithTag(TAG).captureByPixelCopy().toPixelMap()
        assertEquals(DarkColors.onSurface, pixels[pixels.width / 2, 1])
    }

    /**
     * The plan warning is the spec's Warning: `--muted` with a 1 dp `--foreground` edge, never a fill alone.
     * Mutation (A7): drop `PlanItemsWarning`'s border -> the edge pixel is the `--muted` fill.
     */
    @Test
    fun thePlanWarningIsOutlinedInTheForeground() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Column(Modifier.fillMaxWidth()) {
                    PlanItemsWarning("Read-only until items are removed", Modifier.testTag(TAG))
                }
            }
        }
        val pixels = compose.onNodeWithTag(TAG).captureByPixelCopy().toPixelMap()
        assertEquals("fill", LightColors.surfaceVariant, dominant(pixels))
        assertEquals("edge", LightColors.onSurface, pixels[1, pixels.height / 2])
        compose.onNodeWithText("Read-only until items are removed").assertExists()
    }

    /**
     * The plan's items bar is 6 dp on the `--divider` track (#E5E5E5), not M3's 4 dp on `secondaryContainer`.
     * Mutation (A8): `BAR_DP` back to 4 -> the bar is 4 dp tall.
     * Mutation (A9): the track back on `secondaryContainer` -> the unfilled end is #E0E0E0.
     */
    @Test
    fun theItemsBarIsSixDpOnTheDividerTrack() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                PlanScreen(
                    state = PlanUiState(plan = PlanSamples.teams()),
                    actions = PlanActions(onBack = {}, onRetry = {}),
                    now = PlanSamples.NOW,
                )
            }
        }
        val pixels = compose.onNodeWithTag(Tags.PLAN_ITEMS_BAR).captureByPixelCopy().toPixelMap()
        val sixDp = with(compose.density) { 6.dp.toPx() }
        assertTrue("height ${pixels.height} vs $sixDp", abs(pixels.height - sixDp) <= 1f)
        // 18 432 of 20 000 is 92 %: the last eighth of the bar is track, well inside the rounded end.
        val trackX = pixels.width - pixels.width / TRACK_SAMPLE
        assertEquals("track", LightExtendedColors.chartTrack, pixels[trackX, pixels.height / 2])
        assertEquals("fill", LightColors.onSurface, pixels[pixels.width / 2, pixels.height / 2])
    }

    @Composable
    private fun viewerRow() {
        MemberRow(
            member =
                MemberDto(
                    displayName = "Nadia",
                    email = "nadia@example.com",
                    joinedAt = Instant.parse("2026-03-04T12:00:00Z"),
                    role = Role.EDITOR,
                    userId = USER,
                ),
            state = MembersUiState(isOwner = false, meUserId = "u-me"),
            onCycleRole = {},
            onRemove = {},
        )
    }

    /** The most common colour in a capture: its fill, since glyphs and edges cover far less of it. */
    private fun dominant(pixels: PixelMap): Color {
        val counts = mutableMapOf<Color, Int>()
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) counts.merge(pixels[x, y], 1, Int::plus)
        return counts.maxByOrNull { it.value }?.key ?: error("nothing captured")
    }

    private companion object {
        const val TAG = "account.mono"
        const val USER = "u-nadia"
        const val TRACK_SAMPLE = 32
    }
}
