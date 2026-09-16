package com.taldro.app.android

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.taldro.app.scan.MlKitCodeScanner
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.coroutines.resume

/**
 * The formats decision (spec "Scanning"), proven against the real decoder rather than against a constant: an
 * EAN-13 is encoded here with zxing and read back by the ML Kit client the app builds.
 */
@RunWith(AndroidJUnit4::class)
class MlKitAllFormatsTest {
    @Test
    fun the_app_s_scanner_options_read_an_ean_13() {
        val digits = "4006381333931"
        val matrix = MultiFormatWriter().encode(digits, BarcodeFormat.EAN_13, 600, 300)
        val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                bitmap.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            }
        }
        val client =
            BarcodeScanning.getClient(
                BarcodeScannerOptions.Builder().setBarcodeFormats(MlKitCodeScanner.FORMATS).build(),
            )
        val read =
            runBlocking {
                suspendCancellableCoroutine { cont ->
                    client
                        .process(InputImage.fromBitmap(bitmap, 0))
                        .addOnSuccessListener { cont.resume(it.firstOrNull()?.rawValue) }
                        .addOnFailureListener { cont.resume(null) }
                }
            }
        client.close()
        assertEquals("the camera must read a product barcode, not only a QR code", digits, read)
    }
}
