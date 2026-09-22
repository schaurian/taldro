package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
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
import com.taldro.app.ui.screens.SettingsAiBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftProperty
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.SettingsUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Light and dark captures of the two AI surfaces, saved the way `BrandMarkTest` saves its own. They are
 * evidence for `docs/brand/validation.md`, not assertions: nothing in the repository compares them.
 */
@RunWith(AndroidJUnit4::class)
class AiScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun the_draft_form_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                DraftForm(
                    DraftUiState(
                        parentId = null,
                        stage = DraftStage.Editing,
                        photo = ByteArray(8),
                        name = "Cordless drill",
                        nameDrafted = true,
                        description = "Blue 18 V drill with one battery and a charger",
                        descriptionDrafted = true,
                        properties =
                            listOf(
                                DraftProperty("brand", "Bosch", drafted = true),
                                DraftProperty("colour", "blue", drafted = true),
                                DraftProperty("serial", "SN-4711", drafted = true),
                            ),
                        suggestedTags = listOf("tool", "power", "4006381333931"),
                        canDraft = true,
                        myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 12),
                    ),
                    DraftFormActions(),
                )
            }
        }
        save("android-draft-light")
        compose.runOnIdle { dark.value = true }
        save("android-draft-dark")
    }

    @Test
    fun the_settings_ai_block_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                Column(Modifier.fillMaxWidth()) {
                    SettingsAiBlock(
                        SettingsUiState(
                            aiDrafts = true,
                            aiGeneric = false,
                            autoDraft = true,
                            myAi = MyAi(access = AiAccess.TASTE, tasteRemaining = 12),
                        ),
                        onAutoDraft = {},
                        onSpeak = {},
                    )
                }
            }
        }
        save("android-settings-ai-light")
        compose.runOnIdle { dark.value = true }
        save("android-settings-ai-dark")
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
