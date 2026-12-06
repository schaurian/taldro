package com.taldro.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.theme.extended

/*
 * The app's one button family, docs/design/monochrome.md section 3. Every screen composes these instead of M3's
 * `Button` / `OutlinedButton` / `TextButton` directly, for two reasons the raw M3 controls get wrong on their own:
 *
 * - M3 resolves `ButtonDefaults.shape` from the `CornerFull` token straight to a pill and never reads
 *   `MaterialTheme.shapes`; the spec's radius for a control is 10 (`shapes.medium`).
 * - The variants are told apart by FILL, OUTLINE or NONE and never by colour: primary is the ink fill, secondary a
 *   1.5 dp ink edge, ghost no edge at all, and a disabled control of any variant loses its fill, keeps a 12 % ink
 *   edge and writes its label in `--disabled-foreground`.
 *
 * The one hue appears only through [destructive]: a filled red for a confirm dialog's destructive action, and red
 * text on a ghost for an inline "Delete" (which must also carry the `Trash` icon or the word, never red alone).
 * Hover and pressed fills are M3's state layers over these colours; a touch screen has no hover to draw.
 */

/** Primary (filled, one per view), or the destructive confirm when [destructive]. */
@Composable
fun TaldroButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = BUTTON_HEIGHT_DP.dp),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        colors = filledColors(destructive),
        border = if (enabled) null else disabledEdge(),
        contentPadding = contentPadding,
        content = content,
    )
}

/** Secondary: a 1.5 dp ink edge on no fill. */
@Composable
fun TaldroOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = BUTTON_HEIGHT_DP.dp),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        colors = ghostColors(destructive = false),
        border = if (enabled) BorderStroke(OUTLINE_DP.dp, ink) else disabledEdge(),
        contentPadding = contentPadding,
        content = content,
    )
}

/** Ghost: cancel, toolbar and in-row actions. With [destructive], the inline "Delete" in `--destructive` ink. */
@Composable
fun TaldroTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = BUTTON_HEIGHT_DP.dp),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        colors = ghostColors(destructive),
        contentPadding = contentPadding,
        content = content,
    )
}

@Composable
private fun filledColors(destructive: Boolean): ButtonColors {
    val s = MaterialTheme.colorScheme
    return ButtonDefaults.buttonColors(
        containerColor = if (destructive) s.error else s.primary,
        contentColor = if (destructive) s.onError else s.onPrimary,
        disabledContainerColor = Color.Transparent,
        disabledContentColor = MaterialTheme.extended.disabledForeground,
    )
}

@Composable
private fun ghostColors(destructive: Boolean): ButtonColors =
    ButtonDefaults.textButtonColors(
        containerColor = Color.Transparent,
        contentColor = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        disabledContainerColor = Color.Transparent,
        disabledContentColor = MaterialTheme.extended.disabledForeground,
    )

@Composable
private fun disabledEdge(): BorderStroke =
    BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_EDGE_ALPHA))

/**
 * Spec section 7: a floating layer (sheet, menu, dialog) casts its 3 dp shadow in LIGHT mode only; on black a
 * shadow is invisible, so dark steps through the surfaces instead. Read from the scheme in force, so the manual
 * theme override is honoured the same way `TaldroMark` honours it.
 */
@Composable
@ReadOnlyComposable
fun floatingShadowElevation(): Dp =
    if (MaterialTheme.colorScheme.background.luminance() < HALF) 0.dp else FLOATING_SHADOW_DP.dp

/** Spec section 3: a button is 44 tall; M3's own 48 dp touch target still wraps it. */
const val BUTTON_HEIGHT_DP: Int = 44

/** The secondary variant's ink edge. */
const val OUTLINE_DP: Float = 1.5f

/** "Border fg at 12 %" on a disabled control of any variant. */
const val DISABLED_EDGE_ALPHA: Float = 0.12f

private const val FLOATING_SHADOW_DP = 3
private const val HALF = 0.5f
