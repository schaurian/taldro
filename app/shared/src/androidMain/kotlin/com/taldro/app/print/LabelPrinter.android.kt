package com.taldro.app.print

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import com.taldro.app.platform.PlatformContext
import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.LabelLayout
import com.taldro.app.ui.labels.SheetSpec
import java.io.FileOutputStream

/**
 * Android's print flow (spec "Printing"). `PrintManager.print` refuses any Context that is not an Activity —
 * the dialog is attached to a window — so this reads the foreground Activity [PlatformContext] tracks and does
 * nothing at all when there is none, which is the state a print can only be asked for from anyway.
 *
 * The attributes name A4 with no margins, because the sheet's own margins are measured from the paper's edge:
 * a printer margin applied on top would shift every label by the amount it took.
 */
actual fun printLabels(
    labels: List<Label>,
    spec: SheetSpec,
    jobName: String,
) {
    val activity = PlatformContext.activity ?: return
    val manager = activity.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
    manager.print(
        jobName,
        LabelDocumentAdapter(labels, spec, jobName),
        PrintAttributes
            .Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .setResolution(PrintAttributes.Resolution("taldro-300", "300 dpi", PRINT_DPI, PRINT_DPI))
            .build(),
    )
}

private const val PRINT_DPI = 300

private class LabelDocumentAdapter(
    private val labels: List<Label>,
    private val spec: SheetSpec,
    private val jobName: String,
) : PrintDocumentAdapter() {
    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes?,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?,
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }
        val pages = maxOf(1, LabelLayout.pageCount(labels.size, spec))
        callback.onLayoutFinished(
            PrintDocumentInfo
                .Builder("$jobName.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(pages)
                .build(),
            true,
        )
    }

    /**
     * Every page, every time: the sheet is a page or two of 25 mm squares, and rendering a subset would mean
     * re-deriving the placement for a page range the spooler asked for — the same arithmetic twice.
     */
    override fun onWrite(
        pages: Array<out PageRange>?,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback,
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onWriteCancelled()
            return
        }
        runCatching {
            FileOutputStream(destination.fileDescriptor).use { LabelPdf.write(labels, spec, it) }
        }.onFailure { callback.onWriteFailed(it.message) }
            .onSuccess { callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) }
    }
}
