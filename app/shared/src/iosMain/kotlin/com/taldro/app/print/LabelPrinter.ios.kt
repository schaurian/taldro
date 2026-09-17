package com.taldro.app.print

import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.SheetSpec

/**
 * iOS has no printing yet (spec "Rollout": Android printing first). The `actual` exists so `commonMain` — which
 * this module compiles for both iOS targets — builds, and it does nothing rather than crashing a shell that is
 * still being ported. `UIPrintInteractionController` over a `CGPDFContext` drawn from `LabelLayout` is the
 * shape it will take; the geometry is already shared.
 */
actual fun printLabels(
    labels: List<Label>,
    spec: SheetSpec,
    jobName: String,
) {
    // Deliberately empty; see the KDoc.
}
