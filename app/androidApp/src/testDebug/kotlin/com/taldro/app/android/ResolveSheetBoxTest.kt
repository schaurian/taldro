package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.ResolveSheet
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.SheetModel
import com.taldro.app.vm.SheetPath
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The tag sheet for a BOX, after design review r2 (P2, tag sheet): no quantity stepper beside a box, the box
 * glyph where a photoless box drew a blank grey square, no all-caps "IN" over the place, and the move action
 * worded **Move…** as on the item screen, not "Put in box…".
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class ResolveSheetBoxTest {
    @get:Rule
    val compose = createComposeRule()

    private val tag = ScannedTag("04a1b2c3", ScanSource.NFC, Instant.parse("2026-09-15T09:00:00Z"))

    private fun show(childCount: Long) {
        val hit =
            Resolution.Here(
                tag.value,
                item(name = "Christmas box", childCount = childCount),
                inventory("Home"),
                emptyList(),
            )
        val model =
            SheetModel(
                state = ScanState.Resolved(tag, hit),
                place = SheetPath.Known(emptyList()),
                strip = null,
                writesEnabled = true,
                viewer = false,
                error = null,
                queued = false,
            )
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(Modifier.fillMaxWidth().height(SHEET_H.dp)) {
                    ResolveSheet(model = model, images = null, onInput = { }, onDirtyChanged = { })
                }
            }
        }
    }

    /**
     * A box asks no "how many". MUTATION: pass the stepper as `trailing` whatever `box` says -> the minus
     * control exists again.
     */
    @Test
    fun aBoxHasNoQuantityStepper() {
        show(childCount = 4)
        compose.onNodeWithTag(Tags.RESOLVE_NAME).assertIsDisplayed()
        compose.onNodeWithTag(Tags.RESOLVE_QTY_MINUS).assertDoesNotExist()
        compose.onNodeWithTag(Tags.RESOLVE_QTY_PLUS).assertDoesNotExist()
    }

    /** A single thing keeps its stepper: the change above is about boxes, not about the stepper. */
    @Test
    fun aSingleThingKeepsItsStepper() {
        show(childCount = 0)
        compose.onNodeWithTag(Tags.RESOLVE_QTY_MINUS).assertIsDisplayed()
        compose.onNodeWithTag(Tags.PHOTO_EMPTY_ITEM, useUnmergedTree = true).assertExists()
    }

    /**
     * A photoless box draws the box glyph, as Browse and the trash do. MUTATION: drop the `PhotoPlaceholder`
     * branch from `ReservedPhoto` -> no `photo.empty.box` node, the blank grey square is back.
     */
    @Test
    fun aPhotolessBoxDrawsTheBoxGlyph() {
        show(childCount = 4)
        compose.onNodeWithTag(Tags.PHOTO_EMPTY_BOX, useUnmergedTree = true).assertExists()
    }

    /**
     * No all-caps "IN", and the move action says **Move…**. MUTATION: put `Text("IN")` back in `PlaceBlock`,
     * or the "Put in box…" label back on `resolve.putInBox` -> the matching assertion fails.
     */
    @Test
    fun thePlaceHasNoAllCapsLabelAndTheMoveActionSaysMove() {
        show(childCount = 4)
        compose.onNodeWithText("IN").assertDoesNotExist()
        compose.onNodeWithText("Put in box…").assertDoesNotExist()
        compose.onNodeWithTag(Tags.RESOLVE_PUT_IN_BOX).assertExists()
        compose.onNodeWithText("Move…").assertExists()
    }

    private companion object {
        const val SHEET_H = 640
    }
}
