package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.screens.PlacePicker
import com.taldro.app.ui.screens.PlacePickerActions
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.PlaceCopy
import com.taldro.app.vm.PlacePick
import com.taldro.app.vm.PlacePickerState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * WB01-WB04 of "where does this belong?" (#374) on Android, light and dark, composed from FIXED state: no view
 * model, no server. The rows are the web's (`docs/superpowers/specs/web-parity-shots/WB0*-web-*.png`), with the
 * same answers: 3 of 4 likes, the newest box, the picker with Garage picked, Top level with no reason.
 *
 * Written into the debug app's `files/brand-screenshots` and read back with
 * `adb exec-out run-as com.taldro.app.debug cat files/brand-screenshots/<name>.png` in the same build-host call,
 * AFTER the Maestro flows (`launchApp { clearState }` would take the directory with it).
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class PlaceShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val dark = mutableStateOf(false)

    private fun form(
        name: String?,
        path: List<PathEntry>,
        reason: String?,
    ) = DraftUiState(
        parentId = null,
        stage = DraftStage.Editing,
        photo = ByteArray(8),
        name = "HDMI cable",
        placeName = name,
        placePath = path,
        placeReason = reason,
    )

    @Test
    fun wb01TheLikes() =
        row("WB01", Tags.DRAFT_PLACE_REASON) {
            DraftForm(form("Video cables", listOf(PathEntry("g", "Garage")), PlaceCopy.likes(3, 4)), DraftFormActions())
        }

    @Test
    fun wb02TheNewestBox() =
        row("WB02", Tags.DRAFT_PLACE_REASON) {
            DraftForm(form("Box 13", emptyList(), PlaceCopy.NEWEST), DraftFormActions())
        }

    @Test
    fun wb03ThePicker() =
        row("WB03", null) {
            PlacePicker(
                PlacePickerState(
                    rows = listOf(item("g", "Garage"), item("k", "Kitchen"), item("h", "Hallway")),
                    picked = PlacePick("g", "Garage"),
                    loading = false,
                ),
                PlacePickerActions(),
            )
        }

    @Test
    fun wb04TopLevel() =
        row("WB04", Tags.DRAFT_PLACE) {
            DraftForm(form(null, emptyList(), null), DraftFormActions())
        }

    private fun row(
        name: String,
        scrollTo: String?,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { TaldroTheme(darkTheme = dark.value) { content() } }
        compose.waitForIdle()
        scrollTo?.let { compose.onNodeWithTag(it).performScrollTo() }
        save("$name-android-light")
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        save("$name-android-dark")
    }

    private fun item(
        id: String,
        name: String,
    ) = ItemDto(
        childCount = 1L,
        createdAt = STAMP,
        description = "",
        id = id,
        inventoryId = "inv-1",
        name = name,
        properties = emptyMap(),
        quantity = 1,
        tags = emptyList(),
        updatedAt = STAMP,
    )

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        val STAMP: Instant = Instant.parse("2026-01-01T00:00:00Z")
    }
}
