package com.taldro.app.platform

/**
 * ADDED rises with the Stow session count: 0.4 at the first row, 0.9 from the eleventh (spec 3.4).
 * In `commonMain` because both actuals scale the same way — Android a composition primitive, iOS a
 * `UIImpactFeedbackGenerator` intensity — and one table is what keeps them saying the same thing.
 */
internal fun addedScale(intensity: Float): Float = 0.4f + 0.5f * intensity.coerceIn(0f, 1f)
