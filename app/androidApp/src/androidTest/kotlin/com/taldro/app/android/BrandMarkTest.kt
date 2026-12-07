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
        val light = compose.onNodeWithContentDescription("taldro").captureToImage().toPixelMap()
        val paper = compose.onNodeWithTag("paper").captureToImage().toPixelMap()
        save("android-mark-light")
        compose.runOnIdle { dark.value = true }
        val night = compose.onNodeWithContentDescription("taldro").captureToImage().toPixelMap()
        val nightPaper = compose.onNodeWithTag("paper").captureToImage().toPixelMap()
        save("android-mark-dark")
        // Sample the middle of the box's top stroke, away from antialiased edges.
        val x = light.width / 2
        val y = light.height * 88 / 200
        // A light capture that is all ground means the mark was not drawn at all (zero inked pixels), not misplaced.
        // Mutation (B2): put `android:fillColor="#00000000"` back on the paths of taldro_mark_light.xml -> Compose
        // takes the transparent fill and the black stroke for one tintable colour, tints the mark with the fill's
        // alpha 0, and the light capture has no inked pixel.
        assertTrue(
            "dark stroke ${night[x, y]} is not lighter than ${light[x, y]}; light inked pixels: ${inked(light)}",
            night[x, y].red > light[x, y].red,
        )
        // The box has square corners, as in the approved SVG. (108, 84) in the 320x200 viewport lies inside the
        // outer corner of a mitred stroke and outside a bevelled one; a bevel is what Compose draws when the
        // vector leaves strokeMiterLimit at the parser's default of 1.
        val cornerX = light.width * 108 / 320
        val cornerY = light.height * 84 / 200
        assertTrue("box corner is cut off", light[cornerX, cornerY] == light[x, y])
        assertTrue("box corner is cut off in the dark theme", night[cornerX, cornerY] == night[x, y])
        assertTrue(paper[x, y] == nightPaper[x, y])
        // The printed mark stays one ink (labels are black on white paper), so every pixel of the paper capture is a
        // neutral grey. Mutation (B1): drop TaldroMark's black tint for onPaper -> the coloured light mark (teal arms,
        // kraft box) is drawn on the label and a hue is found; that was main from #4 until this test was fixed.
        for (py in 0 until paper.height) {
            for (px in 0 until paper.width) {
                val c = paper[px, py]
                assertTrue("paper mark pixel ($px, $py) is not neutral: $c", c.red == c.green && c.green == c.blue)
            }
        }
        // On screen the mark is taldro's own (docs/design/theme.md section 9): a kraft box, teal arms, the dark
        // scheme's lighter pair at night. Mutation (B3): make the box of taldro_mark_light.xml black -> fails.
        assertEquals("the light box stroke is kraft", Color(0xFFBB9864).toArgb(), light[x, y].toArgb())
        assertEquals("the dark box stroke is the light kraft", Color(0xFFDDB97F).toArgb(), night[x, y].toArgb())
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
     * (docs/design/theme.md section 8), so what the screen shows is what the printer gets. The cell's corner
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
     * A refusal on the label sheet is the one red plus words (docs/design/theme.md section 5): a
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

    /** How many pixels of [pixels] differ from its corner, the ground the mark is drawn on. */
    private fun inked(pixels: PixelMap): Int =
        (0 until pixels.height).sumOf { y -> (0 until pixels.width).count { pixels[it, y] != pixels[0, 0] } }

    private fun save(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "brand-screenshots").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

private val COFFEE_GRINDER = Label("https://ui.taldro.com/t/tt-abcdefghijklmn23", "000-041", "Coffee grinder")
