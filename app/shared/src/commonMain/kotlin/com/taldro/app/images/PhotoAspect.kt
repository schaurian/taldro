package com.taldro.app.images

import com.taldro.app.api.generated.models.ImageInfo

/**
 * How tall `Item` reserves its photo box, as Compose's width ÷ height ratio.
 *
 * The box used to be 4:3 unconditionally, which was wrong at both ends. With NO photo it reserved about 31 % of
 * the viewport for a dashed **Add a photo** button — a third of the screen spent saying "there is no picture"
 * — so a photoless item is a compact row now and this function is not consulted at all. WITH a photo, a
 * PORTRAIT one was letterboxed inside a landscape box: `ContentScale.Fit` shrank it until its full height
 * fitted 3:4 of the width, leaving more than 46 % of the box as bare `surfaceVariant` down both sides. The box
 * takes the photograph's own shape instead.
 *
 * Clamped, because "its own shape" cannot mean any shape: a panorama would reserve a 40 dp letterbox slot and a
 * scanned receipt would push everything below it off the screen. [PORTRAIT] and [LANDSCAPE] are the ends, and
 * anything outside them is fitted inside the nearest one — the only case where a bar is still painted, and by
 * then it is the lesser evil.
 */
fun photoAspect(image: ImageInfo): Float = photoAspect(image.width, image.height)

/** The same, from raw pixels. Zero or negative dimensions cannot describe a shape, so they get [LANDSCAPE]. */
fun photoAspect(
    width: Int,
    height: Int,
): Float {
    if (width <= 0 || height <= 0) return LANDSCAPE
    return (width.toFloat() / height.toFloat()).coerceIn(PORTRAIT, LANDSCAPE)
}

/** 4:3. The widest the box goes, and the shape a dimensionless image falls back to. */
const val LANDSCAPE: Float = 4f / 3f

/** 3:4. The tallest the box goes; a phone photograph held upright lands exactly here. */
const val PORTRAIT: Float = 3f / 4f
