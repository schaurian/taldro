package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ResolveSheet
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SheetModel
import com.taldro.app.vm.SheetPath
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Two claims the sheet's own unit tests cannot reach, because both are about what `ResolveSheet` COMPOSES out
 * of a `SheetModel` rather than about how the model is built.
 *
 *  - redesign 4.3's generic "Location not recorded" is reachable, and a live hit is what reaches it;
 *  - N6's "disabled, not live and inert" covers `Several`'s match rows, which were the one exception.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class ResolveSheetGatesTest {
    @get:Rule
    val compose = createComposeRule()

    private val tag = ScannedTag("04a1b2c3", ScanSource.NFC, Instant.parse("2026-09-15T09:00:00Z"))

    private fun show(model: SheetModel) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                // The sheet fills its host; a bounded box is the host the sheet's own `fillMaxSize` needs.
                Box(Modifier.fillMaxWidth().height(SHEET_H.dp)) {
                    ResolveSheet(model = model, images = null, onInput = { }, onDirtyChanged = { })
                }
            }
        }
    }

    private fun model(
        resolution: Resolution,
        place: SheetPath,
        queued: Boolean = false,
    ) = SheetModel(
        state = ScanState.Resolved(tag, resolution),
        place = place,
        strip = null,
        writesEnabled = true,
        viewer = false,
        error = null,
        queued = queued,
    )

    private fun match(inventoryName: String) =
        LookupMatch(inventory = inventory(inventoryName), item = item(name = "cordless drill"))

    // --- 4.3: the third place state, and WHOSE sentence it is ---

    /**
     * A review read `PlaceBlock`'s `NotRecorded` arm as dead copy and proposed deleting it. It is not dead: a
     * LIVE hit reaches it whenever the chain is genuinely unknown — `ScanPipeline` answers a failed `FetchPath`
     * GET with `PathUnavailable`, `ScanMachine` marks this sheet's state, and `ScanViewModel.localPath` returns
     * `NotRecorded` rather than a skeleton nothing is going to fill (`SheetPlaceTest` pins that half). This is
     * the other half: that the sheet then draws the GENERIC sentence, under the same `resolve.path` node that a
     * chain would have used, and not the trashed one.
     *
     * MUTATION: make `PlaceBlock`'s `SheetPath.NotRecorded` arm compose nothing (the "delete the dead copy"
     * change) and the second assertion fails — `resolve.path` is an empty column with an "IN" label over it,
     * which is exactly the blank line 4.3 exists to prevent.
     */
    @Test
    fun aLiveHitWhosePathTheServerCouldNotAnswerSaysSoInWords() {
        show(
            model(
                Resolution.Here(tag.value, item(name = "cordless drill"), inventory("Home"), elsewhere = emptyList()),
                SheetPath.NotRecorded,
            ),
        )

        compose.onNodeWithTag(Tags.RESOLVE_PATH).assertIsDisplayed()
        compose.onNodeWithText("Location not recorded").assertIsDisplayed()
        assertEquals(
            "the trashed sentence belongs to the trashed variant alone",
            0,
            compose.nodesWithText("Where it was is no longer recorded."),
        )
    }

    /** And the trashed variant still gets its own sentence, so the fix above is not "one sentence for both". */
    @Test
    fun aTrashedHitKeepsItsOwnSentence() {
        show(
            model(
                Resolution.TrashedHere(tag.value, item(name = "cordless drill"), inventory("Home")),
                SheetPath.NotRecorded,
            ),
        )

        compose.onNodeWithText("Where it was is no longer recorded.").assertIsDisplayed()
        assertEquals(0, compose.nodesWithText("Location not recorded"))
    }

    // --- 5.9 / N6: every control on a queued sheet is disabled, the match rows included ---

    /**
     * `queued()` in `ScanMachine` answers `Create`, `Dismiss` and `Back` and DROPS everything else — `Pick`
     * included. Every other control on the sheet is gated on `!queued` and draws disabled; `Several`'s rows,
     * which ARE that variant's only control, were not, so the one thing a `Several` sheet exists to let you do
     * stayed live and did nothing at all when tapped.
     *
     * MUTATION: pass `enabled = true` at `ForeignMatches`' `Several` call site and both rows come back enabled,
     * failing the two assertions below.
     */
    @Test
    fun theMatchRowsOfSeveralAreDisabledWhileAScanWaits() {
        show(
            model(
                Resolution.Several(tag.value, listOf(match("Home"), match("Shed"))),
                SheetPath.NotRecorded,
                queued = true,
            ),
        )

        compose.onNodeWithTag(Tags.SCAN_QUEUED_CHIP).assertIsDisplayed()
        compose.onNodeWithTag(Tags.resolveMatch(0)).assertIsNotEnabled()
        compose.onNodeWithTag(Tags.resolveMatch(1)).assertIsNotEnabled()
        // Dismiss is one of the three inputs the reducer still answers, so the gate is about `Pick` and not
        // about the sheet being inert: a test that only proved "everything is off" would pass with the sheet
        // rendered as a picture.
        compose.onNodeWithTag(Tags.RESOLVE_DISMISS).assertIsEnabled()
    }

    /** With nothing waiting the row is the control it has always been, and it sends `Pick(n)` for ITS n. */
    @Test
    fun aMatchRowPicksItsOwnMatchWhenNothingIsWaiting() {
        val sent = mutableListOf<ScanInput>()
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.fillMaxWidth().height(SHEET_H.dp)) {
                    ResolveSheet(
                        model =
                            model(
                                Resolution.Several(tag.value, listOf(match("Home"), match("Shed"))),
                                SheetPath.NotRecorded,
                            ),
                        images = null,
                        onInput = { sent += it },
                        onDirtyChanged = { },
                    )
                }
            }
        }

        compose.onNodeWithTag(Tags.resolveMatch(1)).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf<ScanInput>(ScanInput.Pick(1)), sent)
    }

    private companion object {
        const val SHEET_H = 640
    }
}
