package com.taldro.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.ui.Tags
import com.taldro.app.ui.icons.TaldroIcons

/**
 * What an empty photo box draws (review r1, P1 #4): a kraft tint -- the cardboard of the mark -- and one small
 * glyph centred in it, [TaldroIcons.Box] for a container and [TaldroIcons.Item] for anything else. A grid of
 * photoless items used to be a wall of bare grey squares, on every platform and in both schemes. The web's
 * `Photo` draws the same two glyphs on the same tint.
 *
 * It fills the box it is put in; the caller owns the size, the clip and the shape, exactly as before.
 */
@Composable
fun PhotoPlaceholder(
    container: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(placeholderTint(scheme.tertiaryContainer, scheme.surfaceContainerLow))
                .testTag(placeholderTag(container)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (container) TaldroIcons.Box else TaldroIcons.Item,
            contentDescription = null,
            tint = scheme.tertiary.copy(alpha = GLYPH_ALPHA),
            modifier = Modifier.size(minOf(maxWidth * GLYPH_FRACTION, GLYPH_MAX_DP.dp)),
        )
    }
}

/** `color-mix(in srgb, tertiaryContainer 55%, card)`, the web's `.photo-empty` background. */
fun placeholderTint(
    kraft: Color,
    card: Color,
): Color = kraft.copy(alpha = TINT_ALPHA).compositeOver(card)

/** Whether [item] draws the box glyph: it has something inside it. */
fun ItemDto.isContainer(): Boolean = childCount > 0

/** The empty box's tag: which glyph it drew, for the screen tests. */
fun placeholderTag(container: Boolean): String = if (container) Tags.PHOTO_EMPTY_BOX else Tags.PHOTO_EMPTY_ITEM

private const val TINT_ALPHA = 0.55f
private const val GLYPH_ALPHA = 0.8f
private const val GLYPH_FRACTION = 0.34f
private const val GLYPH_MAX_DP = 56

