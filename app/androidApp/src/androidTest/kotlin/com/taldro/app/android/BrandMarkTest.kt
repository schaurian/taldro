package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.components.TaldroMark
import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.LabelLayout
import com.taldro.app.ui.screens.LabelsScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.LabelsUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class BrandMarkTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun selected_theme_changes_the_mark_but_not_the_print_palette() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                Column {
                    TaldroMark(Modifier.size(320.dp, 200.dp), contentDescription = "taldro")
                    TaldroMark(Modifier.size(320.dp, 200.dp).testTag("paper"), onPaper = true)
                }
            }
        }
        val light = compose.onNodeWithContentDescription("taldro").captureToImage().toPixelMap()
        val paper = compose.onNodeWithTag("paper").captureToImage().toPixelMap()
        save("android-mark-light")
        compose.runOnIdle { dark.value = true }
        val night = compose.onNodeWithContentDescription("taldro").captureToImage().toPixelMap()
        val nightPaper = compose.onNodeWithTag("paper").captureToImage().toPixelMap()
        // Sample the middle of the box's top stroke, away from antialiased edges.
        val x = light.width / 2
        val y = light.height * 88 / 200
        assertTrue(night[x, y].red > light[x, y].red)
        // The box has square corners, as in the approved SVG. (108, 84) in the 320x200 viewport lies inside the
        // outer corner of a mitred stroke and outside a bevelled one; a bevel is what Compose draws when the
        // vector leaves strokeMiterLimit at the parser's default of 1.
        val cornerX = light.width * 108 / 320
        val cornerY = light.height * 84 / 200
        assertTrue("box corner is cut off", light[cornerX, cornerY] == light[x, y])
        assertTrue("box corner is cut off in the dark theme", night[cornerX, cornerY] == night[x, y])
        assertTrue(paper[x, y] == nightPaper[x, y])
        // Monochrome (docs/design/monochrome.md section 8): one ink, black on light and white on dark, so every pixel
        // of either capture is a neutral grey; antialiasing blends black and white, never a hue. Mutation (B1): put
        // the teal #0C6871 back as an arm stroke in taldro_mark_light.xml -> the light capture finds a hue.
        for ((name, pixels) in listOf("light" to light, "dark" to night, "paper" to paper)) {
            for (py in 0 until pixels.height) {
                for (px in 0 until pixels.width) {
                    val c = pixels[px, py]
                    assertTrue("$name mark pixel ($px, $py) is not neutral: $c", c.red == c.green && c.green == c.blue)
                }
            }
        }
        assertTrue("the light box stroke is black", light[x, y].red == 0f)
        assertTrue("the dark box stroke is white", night[x, y].red == 1f)
        save("android-mark-dark")
    }

    @Test
    fun branded_label_sheets_render_in_both_themes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                LabelsScreen(
                    state =
                        LabelsUiState(
                            started = true,
                            labels =
                                listOf(
                                    Label("https://ui.taldro.com/t/tt-abcdefghijklmn23", "000-041", "Coffee grinder"),
                                ),
                            spec = LabelLayout.DEFAULT_SHEET.copy(showLogo = true),
                        ),
                    onBack = {},
                    onStartAt = {},
                    onPrint = {},
                )
            }
        }
        save("android-labels-light")
        compose.runOnIdle { dark.value = true }
        save("android-labels-dark")
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
