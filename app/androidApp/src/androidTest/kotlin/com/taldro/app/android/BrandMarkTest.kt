package com.taldro.app.android

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.TaldroMark
import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.LabelLayout
import com.taldro.app.ui.labels.LabelSheet
import com.taldro.app.ui.screens.LabelsScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.LabelsUiState
import org.junit.Assert.assertEquals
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
        val light = drawnMark { compose.onNodeWithContentDescription("taldro") }
        val paper = drawnMark { compose.onNodeWithTag("paper") }
        save("android-mark-light")
        compose.runOnIdle { dark.value = true }
        val night = drawnMark { compose.onNodeWithContentDescription("taldro") }
        // The paper mark is black on the black ground here, so there is no "drawn" to wait for; its vector is the
        // light one, already loaded above.
        val nightPaper = compose.onNodeWithTag("paper").captureToImage().toPixelMap()
        save("android-mark-dark")
        // Sample the middle of the box's top stroke, away from antialiased edges.
        val x = light.width / 2
        val y = light.height * 88 / 200
        assertTrue("dark stroke ${night[x, y]} is not lighter than ${light[x, y]}", night[x, y].red > light[x, y].red)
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

    /**
     * The preview is the label, not a themed surface: white paper and black ink under the dark theme too
     * (docs/design/monochrome.md section 8), so what the screen shows is what the printer gets. The cell's corner
     * is the QR's white quiet zone; every pixel is a neutral grey (black, white or their antialiased blend).
     * Mutation (P1): paint the sheet's ground with `MaterialTheme.colorScheme.background` in LabelSheet -> the
     * dark capture's quiet zone is black.
     */
    @Test
    fun the_label_preview_stays_black_on_white_in_the_dark_theme() {
        compose.setContent {
            TaldroTheme(darkTheme = true) {
                LabelSheet(
                    placed = LabelLayout.place(listOf(COFFEE_GRINDER), LabelLayout.DEFAULT_SHEET),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        val cell = compose.onNodeWithTag(Tags.labelAt(0)).captureToImage().toPixelMap()
        assertEquals("the quiet zone is white paper", Color.White.toArgb(), cell[1, 1].toArgb())
        var black = 0
        for (py in 0 until cell.height) {
            for (px in 0 until cell.width) {
                val c = cell[px, py]
                assertTrue("label pixel ($px, $py) is not neutral: $c", c.red == c.green && c.green == c.blue)
                if (c.toArgb() == Color.Black.toArgb()) black++
            }
        }
        assertTrue("the QR prints in black ink", black > 0)
    }

    /**
     * A refusal on the label sheet is the one red plus words (docs/design/monochrome.md section 5): a
     * `--destructive` bar and glyph beside `--foreground` text, in both themes. Mutation (P2): put LabelsScreen's
     * error back on the neutral `extended.unknownContainer` Surface -> no pixel carries the theme's error red.
     */
    @Test
    fun a_label_sheet_refusal_carries_the_one_red_and_words() {
        val dark = mutableStateOf(false)
        var red = Color.Unspecified
        compose.setContent {
            TaldroTheme(darkTheme = dark.value) {
                red = MaterialTheme.colorScheme.error
                LabelsScreen(
                    state = LabelsUiState(started = true, labels = listOf(COFFEE_GRINDER), error = "Out of tags"),
                    onBack = {},
                    onStartAt = {},
                    onPrint = {},
                )
            }
        }
        for (night in listOf(false, true)) {
            compose.runOnIdle { dark.value = night }
            compose.onNodeWithTag(Tags.LABELS_ERROR).assertTextEquals("Out of tags")
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            val ink = red.toArgb()
            val reds =
                (0 until pixels.height).sumOf { y -> (0 until pixels.width).count { pixels[it, y].toArgb() == ink } }
            assertTrue("dark=$night: the refusal shows no error red", reds > 0)
        }
        save("android-labels-error")
    }

    /**
     * The mark's capture once its vector is on screen. Compose resources load a drawable off the composition, so
     * the first frame after `setContent` or a theme flip can still be the bare ground, and a capture taken then
     * reads the ground's colour where the box's top stroke belongs (an emulator run saw white for the light
     * theme's black stroke). Drawn means the stroke's sample differs from the ground in the capture's corner.
     */
    private fun drawnMark(find: () -> SemanticsNodeInteraction): PixelMap {
        var pixels = find().captureToImage().toPixelMap()
        compose.waitUntil(MARK_LOAD_MS) {
            pixels = find().captureToImage().toPixelMap()
            pixels[pixels.width / 2, pixels.height * 88 / 200] != pixels[0, 0]
        }
        return pixels
    }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

private val COFFEE_GRINDER = Label("https://ui.taldro.com/t/tt-abcdefghijklmn23", "000-041", "Coffee grinder")

private const val MARK_LOAD_MS = 5_000L
