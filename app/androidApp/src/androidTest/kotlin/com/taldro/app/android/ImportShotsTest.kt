package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.repo.PhotoReason
import com.taldro.app.repo.PhotoTally
import com.taldro.app.ui.screens.ImportBlockBody
import com.taldro.app.ui.text.ImportCopy
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.InventoriesUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The import block in each of the photo phases issue #281 adds, light and dark, from fixed state: no view
 * model, no server and no file. Evidence and not assertions -- the words are `ImportCopyTest`'s and the
 * states are `InventoriesImportTest`'s; these are what a person actually sees while photographs go up.
 *
 * Written into the debug app's `files/brand-screenshots`, read back with
 * `adb exec-out run-as com.taldro.app.debug cat files/brand-screenshots/<name>.png`.
 */
@RunWith(AndroidJUnit4::class)
class ImportShotsTest {
    @get:Rule
    val compose = createComposeRule()

    /** Two photographs expected, both arrived, and one in the trash that could never come. */
    private val tally =
        PhotoTally(2, 2, PhotoReason.entries.associateWith { if (it == PhotoReason.TRASHED) 1L else 0L })

    private fun shoot(
        name: String,
        state: InventoriesUiState,
    ) {
        val dark = mutableStateOf(false)
        compose.setContent { TaldroTheme(darkTheme = dark.value) { Frame { Block(state) } } }
        save("$name-android-light")
        compose.runOnIdle { dark.value = true }
        save("$name-android-dark")
    }

    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { content() }
        }
    }

    @Composable
    private fun Block(state: InventoriesUiState) =
        ImportBlockBody(state = state, onPick = {}, onImport = {}, onContinue = {}, onForget = {})

    /** The photographs going up: the progress line, and the sentence that leaving pauses them. */
    @Test
    fun importUploading() =
        shoot(
            "import-uploading",
            InventoriesUiState(
                busy = true,
                importBusy = true,
                photosRunning = true,
                importStatus = ImportCopy.uploading(12, 340),
            ),
        )

    /** The end: what was imported, how many photographs arrived, and why one did not. */
    @Test
    fun importFinished() =
        shoot("import-finished", InventoriesUiState(importStatus = ImportCopy.summary("Home", 42, tally)))

    /** A pause, with the two buttons that are the way on. */
    @Test
    fun importPaused() =
        shoot(
            "import-paused",
            InventoriesUiState(photosPaused = true, importStatus = ImportCopy.paused(12, 340)),
        )

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
