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
import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftProperty
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Light and dark captures of the New item form, empty and after a draft, saved the way `AskShotsTest` saves
 * its own. They are the change record for PR N3 and evidence a person can look at; nothing in the repository
 * compares them.
 *
 * Both cases compose the STATELESS half from fixed state -- no view model, no server, no provider -- which is
 * also the one place that proves this screen still has such a half.
 */
@RunWith(AndroidJUnit4::class)
class NewItemShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun base() =
        DraftUiState(
            parentId = null,
            stage = DraftStage.Editing,
            photo = ByteArray(8),
            canDraft = true,
            generic = false,
            myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 12),
        )

    /** The form as it stands the moment the photograph is taken and the switch is off: nothing filled yet. */
    @Test
    fun the_new_item_form_renders_empty_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) { DraftForm(base(), DraftFormActions()) }
        }
        save("android-new-item-empty-light")
        compose.runOnIdle { dark.value = true }
        save("android-new-item-empty-dark")
    }

    /** The same form after a draft came back: two chips, a marked property, and a tag on offer. */
    @Test
    fun the_new_item_form_renders_drafted_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                DraftForm(
                    base().copy(
                        name = "Cordless drill",
                        nameDrafted = true,
                        description = "Blue 18 V drill with a battery",
                        descriptionDrafted = true,
                        properties =
                            listOf(
                                DraftProperty("brand", "Bosch", drafted = true),
                                DraftProperty("serial", "SN-4711", drafted = true),
                            ),
                        suggestedTags = listOf("tool", "power"),
                    ),
                    DraftFormActions(),
                )
            }
        }
        save("android-new-item-drafted-light")
        compose.runOnIdle { dark.value = true }
        save("android-new-item-drafted-dark")
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
