package com.taldro.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.taldro.app.brand.resources.Res
import com.taldro.app.brand.resources.taldro_mark_dark
import com.taldro.app.brand.resources.taldro_mark_light
import org.jetbrains.compose.resources.painterResource

/** Approved SVG geometry; follows the app's selected theme, including its manual override. */
@Composable
fun TaldroMark(
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    onPaper: Boolean = false,
) {
    val dark = !onPaper && MaterialTheme.colorScheme.background.luminance() < 0.5f
    Image(
        painter = painterResource(if (dark) Res.drawable.taldro_mark_dark else Res.drawable.taldro_mark_light),
        contentDescription = contentDescription,
        modifier = modifier.size(width = 48.dp, height = 30.dp),
    )
}
