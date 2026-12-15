package com.taldro.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.labels.QrMatrix

/**
 * A QR code on screen: [QrMatrix]'s modules in black on white, quiet zone included, in both themes -- a scanner
 * reads dark on light, and a dark-mode inversion is a code half the readers in the world refuse. The web's
 * `QrCode` component is the same thing for the invite link.
 */
@Composable
fun QrImage(
    payload: String,
    description: String,
    modifier: Modifier = Modifier,
    side: Dp = 128.dp,
) {
    val matrix = remember(payload) { QrMatrix.of(payload) }
    Box(
        modifier
            .size(side)
            .background(Color.White)
            .semantics { contentDescription = description },
    ) {
        Canvas(Modifier.size(side)) {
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
    }
}
