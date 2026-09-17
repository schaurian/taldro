package com.taldro.app.print

import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.SheetSpec

/**
 * Hands a sheet to the platform's own print flow (spec "Printing"). The client-facing seam: `LabelsScreen`
 * knows this function and nothing about `PdfDocument`, `PrintManager` or a `UIPrintInteractionController`.
 *
 * It returns as soon as the job is handed over — the dialog, the printer choice and the spooling are the
 * platform's, and there is no result to wait for.
 */
expect fun printLabels(
    labels: List<Label>,
    spec: SheetSpec,
    jobName: String,
)
