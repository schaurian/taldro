package com.taldro.app.ui.labels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.TaldroMark
import com.taldro.app.ui.theme.extended

/**
 * One page of the sheet, drawn to scale (spec "Printing"). It is a PREVIEW and never the print: the pixels that
 * reach paper come from `LabelPdf`, and the two share [LabelLayout] so they cannot drift.
 *
 * The page scales to whatever width it is given, so a phone shows the whole A4 at once; every measurement below
 * is a millimetre multiplied by that one factor.
 *
 * Paper is white and ink is black in either theme (docs/design/monochrome.md section 8): the preview is the
 * label, not a themed surface, so it ignores the palette. Only the 1 dp `--border` edge follows the theme, so a
 * white sheet still reads as a page on the light ground.
 */
@Composable
fun LabelSheet(
    placed: List<Placed>,
    modifier: Modifier = Modifier,
    firstIndex: Int = 0,
    showLogo: Boolean = false,
) {
    BoxWithConstraints(modifier) {
        val perMm = maxWidth / LabelLayout.A4_MM.widthMm.dp
        Box(
            Modifier
                .requiredSize(
                    width = (LabelLayout.A4_MM.widthMm * perMm).dp,
                    height = (LabelLayout.A4_MM.heightMm * perMm).dp,
                ).border(1.dp, MaterialTheme.extended.border)
                .background(Color.White),
        ) {
            placed.forEachIndexed { index, cell ->
                LabelCell(
                    label = cell.label,
                    showLogo = showLogo,
                    sideDp = (LabelLayout.LABEL_MM * perMm).dp,
                    modifier =
                        Modifier
                            .offset(x = (cell.xMm * perMm).dp, y = (cell.yMm * perMm).dp)
                            .testTag(Tags.labelAt(firstIndex + index)),
                )
            }
        }
    }
}

/**
 * The 25 mm square: the QR with its quiet zone on top, then the number, then the name in one line. An inventory
 * that numbers `off` has no number, and the name takes the line it would have had rather than leaving a gap.
 */
@Composable
private fun LabelCell(
    label: Label,
    showLogo: Boolean,
    sideDp: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val matrix = remember(label.payload) { QrMatrix.of(label.payload) }
    val qrDp = sideDp * QR_SHARE
    // Match the PDF's 7 pt number and 5 pt name at this preview's millimetre scale.
    val numberSize = with(LocalDensity.current) { (sideDp * (7f * 25.4f / 72f / 25f)).toSp() }
    val nameSize = with(LocalDensity.current) { (sideDp * (5f * 25.4f / 72f / 25f)).toSp() }
    Column(
        modifier = modifier.size(sideDp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(qrDp)) {
            val module = size.minDimension / matrix.size
            for (row in 0 until matrix.size) {
                for (col in 0 until matrix.size) {
                    if (!matrix.dark(row, col)) continue
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(col * module, row * module),
                        size = Size(module, module),
                    )
                }
            }
        }
        val first = label.number.ifBlank { label.name }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (showLogo) {
                TaldroMark(modifier = Modifier.size(width = sideDp * 0.16f, height = sideDp * 0.1f), onPaper = true)
            }
            Text(
                text = first,
                style = MaterialTheme.typography.labelSmall,
                fontSize = numberSize,
                lineHeight = numberSize * 1.1f,
                modifier = Modifier.weight(1f),
                color = Color.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        if (label.number.isNotBlank()) {
            Text(
                text = label.name,
                style = MaterialTheme.typography.labelSmall,
                fontSize = nameSize,
                lineHeight = nameSize * 1.1f,
                color = Color.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** How much of the 25 mm square the QR takes; the rest is the two text lines. Shared with `LabelPdf`. */
const val QR_SHARE: Float = 0.72f
