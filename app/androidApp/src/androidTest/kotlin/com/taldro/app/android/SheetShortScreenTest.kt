package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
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
@RunWith(AndroidJUnit4::class)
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

    private val item =
        ItemDto(
            childCount = 0,
            createdAt = at,
            description = "",
            id = "item-c",
            inventoryId = inventory.id,
            name = "Cordless drill",
            properties = emptyMap(),
            quantity = 1,
            tags = listOf("t-drill"),
            updatedAt = at,
            parentId = "box-a",
        )

    private val tag = ScannedTag("t-drill", ScanSource.NFC, at)

    /** The variant with the tallest band: Open plus all three secondaries, which is what squeezed the content. */
    private fun liveSheetModel() =
        SheetModel(
            state = ScanState.Resolved(tag, Resolution.Here(tag.value, item, inventory, elsewhere = emptyList())),
            place = SheetPath.Known(listOf(PathEntry(id = "box-a", name = "Garage shelf B"))),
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

    private fun sheetInAWindow(
        widthDp: Int,
        heightDp: Int,
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                Box(modifier = Modifier.requiredSize(widthDp.dp, heightDp.dp)) {
                    SheetSurface(
                        imeVisible = false,
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                    ) {
                        ResolveSheet(
                            model = liveSheetModel(),
                            images = null,
                            onInput = {},
                            onDirtyChanged = {},
                        )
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
}
