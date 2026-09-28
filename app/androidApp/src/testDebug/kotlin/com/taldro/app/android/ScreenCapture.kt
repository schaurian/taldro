package com.taldro.app.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import org.junit.Assert.assertEquals
import org.robolectric.Shadows.shadowOf
import kotlin.math.roundToInt

/**
 * `captureToImage()` for the screen tests under Robolectric: the node's window bounds, copied out of its window
 * with `PixelCopy`, which Robolectric's NATIVE graphics renders from the live view hierarchy.
 *
 * `captureToImage()` itself cannot run here. Before it copies, it invalidates the window and sleeps on the test
 * thread until a frame has been drawn -- and under Robolectric the frame is a Choreographer callback on the very
 * main looper that thread is sleeping in, so no frame ever comes and it fails after 2 s with "Condition still not
 * satisfied". Only the wait is skipped: the pixels come from the same `PixelCopy` of the same bounds.
 */
fun SemanticsNodeInteraction.captureByPixelCopy(): ImageBitmap {
    val node = fetchSemanticsNode("capture")
    val view = (node.root as ViewRootForTest).view
    val bounds = node.boundsInWindow
    val rect =
        Rect(bounds.left.roundToInt(), bounds.top.roundToInt(), bounds.right.roundToInt(), bounds.bottom.roundToInt())
    val bitmap = Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
    var result = Int.MIN_VALUE
    PixelCopy.request(view.context.activity().window, rect, bitmap, { result = it }, Handler(Looper.getMainLooper()))
    shadowOf(Looper.getMainLooper()).idle()
    assertEquals("PixelCopy of $rect", PixelCopy.SUCCESS, result)
    return bitmap.asImageBitmap()
}

private tailrec fun Context.activity(): Activity =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activity()
        else -> error("no Activity behind $this")
    }
