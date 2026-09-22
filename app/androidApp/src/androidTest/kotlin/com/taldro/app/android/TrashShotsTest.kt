package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.TrashEntry
import com.taldro.app.ui.screens.TrashScreen
import com.taldro.app.ui.text.TrashCopy
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.TrashUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime

/**
 * Evidence for #169, not assertions: the trash answering a restore in the row it changed, and the empty state
 * that answers **Empty the trash**, light and dark. [TrashScreenTest] is what holds the rules.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class TrashShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val removed = Clock.System.now() - 9.days

    private fun item(
        id: String,
        name: String,
    ) = ItemDto(
        childCount = 0L,
        createdAt = removed,
        description = "",
        id = id,
        inventoryId = "inv-1",
        name = name,
        properties = emptyMap(),
        quantity = 1,
        tags = emptyList(),
        updatedAt = removed,
        deletedAt = removed,
    )

    private fun filled() =
        TrashUiState(
            entries =
                listOf(
                    TrashEntry(contains = 4L, item = item("itm-1", "e2e box A")),
                    TrashEntry(contains = 0L, item = item("itm-2", "e2e item D")),
                ),
            canEdit = true,
            loaded = true,
        )

    private fun shoot(
        name: String,
        state: TrashUiState,
    ) {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                TrashScreen(state = state, onBack = {}, onRestore = {}, onPurge = {}, onEmpty = {})
            }
        }
        save("$name-light")
        compose.runOnIdle { dark.value = true }
        save("$name-dark")
    }

    /** The restored row saying where it landed, beside a row that has not been touched. */
    @Test
    fun the_answered_row_renders_in_both_themes() =
        shoot(
            "android-trash-answer",
            filled().copy(answers = mapOf("itm-1" to TrashCopy.restored("e2e box A", null))),
        )

    /** The panel **Empty the trash** leaves behind. */
    @Test
    fun the_emptied_panel_renders_in_both_themes() =
        shoot("android-trash-emptied", TrashUiState(canEdit = true, loaded = true, emptied = true))

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
