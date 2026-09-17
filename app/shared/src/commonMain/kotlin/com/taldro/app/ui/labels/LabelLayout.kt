package com.taldro.app.ui.labels

/** One printable label: the payload its QR carries, plus the two lines under it. */
data class Label(
    val payload: String,
    val number: String,
    val name: String,
)

/**
 * A sheet of blank labels, in millimetres. [startAt] is 1-based and counts cells, not labels: it is how a
 * part-used sheet is fed back through the printer.
 */
data class SheetSpec(
    val columns: Int,
    val rows: Int,
    val marginLeftMm: Double,
    val marginTopMm: Double,
    val startAt: Int,
    val showLogo: Boolean = false,
) {
    val perPage: Int get() = columns * rows
}

/** Where one label lands: which page, and the top-left corner of its 25 mm square in millimetres. */
data class Placed(
    val label: Label,
    val page: Int,
    val xMm: Double,
    val yMm: Double,
)

/**
 * The geometry of a label sheet, in millimetres and nothing else — no Compose, no PDF, no pixels, so the same
 * arithmetic answers the on-screen preview, the printed PDF and its tests.
 *
 * Its twin is `ui/web/src/routes/labels/layout.ts`, which is the same constants and the same arithmetic for the
 * web; `LabelLayoutTest.kt` and `layout.test.ts` are case-for-case equal and are what keeps the two honest.
 *
 * The defaults are the common 7 × 10 A4 sheet: 7 × 25 = 175 mm leaves 17.5 mm either side of A4's 210 mm, and
 * 10 × 25 = 250 mm leaves 23.5 mm top and bottom of its 297 mm.
 */
object LabelLayout {
    const val LABEL_MM: Double = 25.0

    val A4_MM: Size = Size(widthMm = 210.0, heightMm = 297.0)

    val DEFAULT_SHEET: SheetSpec =
        SheetSpec(columns = 7, rows = 10, marginLeftMm = 17.5, marginTopMm = 23.5, startAt = 1)

    data class Size(
        val widthMm: Double,
        val heightMm: Double,
    )

    /** Every label placed in reading order, the first one in cell `spec.startAt`. */
    fun place(
        labels: List<Label>,
        spec: SheetSpec,
    ): List<Placed> {
        val offset = spec.startAt - 1
        return labels.mapIndexed { index, label ->
            val slot = offset + index
            val within = slot % spec.perPage
            Placed(
                label = label,
                page = slot / spec.perPage,
                xMm = spec.marginLeftMm + (within % spec.columns) * LABEL_MM,
                yMm = spec.marginTopMm + (within / spec.columns) * LABEL_MM,
            )
        }
    }

    /** How many sheets [count] labels need, `startAt` included. Zero labels is zero pages, not a blank sheet. */
    fun pageCount(
        count: Int,
        spec: SheetSpec,
    ): Int = if (count <= 0) 0 else (spec.startAt - 1 + count - 1) / spec.perPage + 1

    /**
     * A spec that fits A4 and whose `startAt` names a cell that exists. The screen's controls are free-typed,
     * so a sheet that would run off the paper is corrected here rather than drawn off the edge.
     */
    fun clamp(spec: SheetSpec): SheetSpec {
        val widest = ((A4_MM.widthMm - spec.marginLeftMm) / LABEL_MM).toInt().coerceAtLeast(1)
        val tallest = ((A4_MM.heightMm - spec.marginTopMm) / LABEL_MM).toInt().coerceAtLeast(1)
        val columns = spec.columns.coerceIn(1, widest)
        val rows = spec.rows.coerceIn(1, tallest)
        return spec.copy(
            columns = columns,
            rows = rows,
            marginLeftMm = spec.marginLeftMm.coerceIn(0.0, A4_MM.widthMm - LABEL_MM),
            marginTopMm = spec.marginTopMm.coerceIn(0.0, A4_MM.heightMm - LABEL_MM),
            startAt = spec.startAt.coerceIn(1, columns * rows),
        )
    }
}
