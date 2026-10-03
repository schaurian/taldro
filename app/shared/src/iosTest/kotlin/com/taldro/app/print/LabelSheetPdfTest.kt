package com.taldro.app.print

import com.taldro.app.platform.toByteArray
import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.LabelLayout
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGDataProviderCreateWithCFData
import platform.CoreGraphics.CGPDFDocumentCreateWithProvider
import platform.CoreGraphics.CGPDFDocumentGetNumberOfPages
import platform.CoreGraphics.CGPDFDocumentGetPage
import platform.CoreGraphics.CGPDFPageGetBoxRect
import platform.CoreGraphics.kCGPDFMediaBox
import platform.Foundation.CFBridgingRetain
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The PDF iOS hands to `UIPrintInteractionController`, read back with CoreGraphics' own PDF parser: a real PDF,
 * A4 pages, as many as the shared drawing says. The geometry inside is `LabelDrawingTest`'s.
 */
@OptIn(ExperimentalForeignApi::class)
class LabelSheetPdfTest {
    private fun labels(n: Int) =
        List(n) { Label(payload = "https://x/t/tt-$it", number = "000-0$it", name = "Item $it") }

    /**
     * Mutation: `context.beginPage()` moved out of the page loop (one page for the whole sheet) -> the 71-label
     * sheet reads as one page.
     */
    @Test
    fun the_sheet_is_a_pdf_of_a4_pages_one_per_seventy_labels() {
        val data = labelSheetPdf(labels(71), LabelLayout.DEFAULT_SHEET.copy(showLogo = true))
        val bytes = data.toByteArray()
        assertTrue(bytes.size > 1000, "a sheet of 71 QR codes is more than a header: ${bytes.size} bytes")
        assertEquals("%PDF", bytes.copyOfRange(0, 4).decodeToString())
        val provider = CGDataProviderCreateWithCFData(CFBridgingRetain(data)?.reinterpret())
        val doc = CGPDFDocumentCreateWithProvider(provider)
        assertEquals(2uL, CGPDFDocumentGetNumberOfPages(doc))
        val box = CGPDFPageGetBoxRect(CGPDFDocumentGetPage(doc, 1uL), kCGPDFMediaBox)
        box.useContents {
            assertEquals(595, size.width.roundToInt())
            assertEquals(842, size.height.roundToInt())
        }
    }
}
