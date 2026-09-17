package com.taldro.app.android

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import com.taldro.app.print.LabelPdf
import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.LabelLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Spec "Testing", Android e2e 19: the PDF the print path produces is rasterised and both QR codes are decoded.
 * On the device rather than on the host — `PdfRenderer` is here, the emulator has it, and the host has no
 * rasteriser or zxing CLI the runner could depend on.
 */
@RunWith(AndroidJUnit4::class)
class LabelPdfTest {
    @Test
    fun page_one_carries_both_labels_and_both_decode_to_their_links() {
        assertLabelsDecode(showLogo = false)
    }

    @Test
    fun logo_does_not_interfere_with_either_qr_code() {
        assertLabelsDecode(showLogo = true)
    }

    private fun assertLabelsDecode(showLogo: Boolean) {
        val links =
            listOf(
                "https://ui.taldro.com/t/tt-abcdefghijklmn23",
                "https://ui.taldro.com/t/tt-zyxwvutsrqpon765",
            )
        val labels = links.mapIndexed { i, link -> Label(payload = link, number = "000-00$i", name = "Item $i") }
        val file = File(ApplicationProvider.getApplicationContext<android.content.Context>().filesDir, "labels.pdf")
        file.outputStream().use { LabelPdf.write(labels, LabelLayout.DEFAULT_SHEET.copy(showLogo = showLogo), it) }

        val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(fd)
        assertEquals(1, renderer.pageCount)
        val page = renderer.openPage(0)
        // 300 dpi over A4: a 25 mm label is ~295 px, so a QR module is several pixels across.
        val scale = DPI / 72f
        val bitmap =
            Bitmap.createBitmap(
                (page.width * scale).toInt(),
                (page.height * scale).toInt(),
                Bitmap.Config.ARGB_8888,
            )
        bitmap.eraseColor(android.graphics.Color.WHITE)
        page.render(
            bitmap,
            null,
            android.graphics.Matrix().apply { setScale(scale, scale) },
            PdfRenderer.Page.RENDER_MODE_FOR_PRINT,
        )
        page.close()
        renderer.close()
        fd.close()

        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
        val found =
            GenericMultipleBarcodeReader(MultiFormatReader())
                .decodeMultiple(
                    BinaryBitmap(HybridBinarizer(source)),
                    mapOf(DecodeHintType.TRY_HARDER to true),
                ).map { it.text }
                .sorted()
        assertEquals(links.sorted(), found)
    }

    private companion object {
        const val DPI = 300f
    }
}
