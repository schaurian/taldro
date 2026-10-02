package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.DuplicateMatch
import com.taldro.app.api.generated.models.DuplicateProbe
import com.taldro.app.api.generated.models.DuplicateSignal
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.screens.ItemAddedLine
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.AddedLine
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.DuplicateAnswerFor
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * DU01-DU04 of duplicate detection (#378) on Android, light and dark, composed from FIXED state: no view model,
 * no server. The rows are the web's (`docs/superpowers/specs/web-parity-shots/DU0*-web-*.png`), with the same
 * answers: a tag match, a barcode match, a name match with **Add 1 to it**, and the item's added line with
 * **Undo**.
 *
 * Written into the debug app's `files/brand-screenshots` and read back with
 * `adb exec-out run-as com.taldro.app.debug cat files/brand-screenshots/<name>.png` in the same build-host call,
 * AFTER the Maestro flows (`launchApp { clearState }` would take the directory with it).
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class DuplicateShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val dark = mutableStateOf(false)

    private fun match(
        signal: DuplicateSignal,
        addOffer: Boolean,
    ) = DuplicateMatch(
        childCount = 0,
        createdAt = STAMP,
        description = "",
        id = "i1",
        inventoryId = "inv-1",
        name = "Bohrmaschine",
        properties = emptyMap(),
        quantity = 1,
        tags = emptyList(),
        updatedAt = STAMP,
        addOffer = addOffer,
        path = listOf(PathEntry("g", "Garage"), PathEntry("r", "Regal A")),
        signal = signal,
    )

    private fun form(match: DuplicateMatch) =
        DraftUiState(
            parentId = null,
            stage = DraftStage.Editing,
            photo = ByteArray(8),
            name = "Bohrmaschine",
            duplicates =
                DuplicateAnswerFor(
                    DuplicateProbe(
                        name = "Bohrmaschine",
                        description = "",
                        properties = emptyMap(),
                        tags = emptyList(),
                    ),
                    listOf(match),
                ),
        )

    @Test
    fun du01TheSameThing() =
        row("DU01", Tags.DUP_ROW) { DraftForm(form(match(DuplicateSignal.TAG, false)), DraftFormActions()) }

    @Test
    fun du02TheSameProduct() =
        row("DU02", Tags.DUP_ROW) { DraftForm(form(match(DuplicateSignal.BARCODE, true)), DraftFormActions()) }

    @Test
    fun du03TheSameNameWithAdd() =
        row("DU03", Tags.DUP_ROW) { DraftForm(form(match(DuplicateSignal.NAME, true)), DraftFormActions()) }

    @Test
    fun du04TheAddedLineWithUndo() =
        row("DU04", null) {
            Surface {
                Column(Modifier.padding(16.dp)) {
                    Text("Bohrmaschine", style = MaterialTheme.typography.headlineSmall)
                    ItemAddedLine(line = AddedLine(1), name = "Bohrmaschine", onUndo = {})
                }
            }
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
