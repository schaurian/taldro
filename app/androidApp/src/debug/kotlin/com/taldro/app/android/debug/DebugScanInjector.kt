package com.taldro.app.android.debug

import android.content.Context
import android.util.Log
import com.taldro.app.scan.ScanSource
import kotlin.time.Duration.Companion.milliseconds

/**
 * The one implementation behind both debug entry points (spec 9.2). `source` is `nfc` (default) or `qr`; anything else
 * is logged and read as `nfc`. `delay_ms` defaults to 0 and is never negative. An empty tag is dropped here rather
 * than in the pipeline, so a mistyped `adb` line is visible in logcat instead of silently becoming a REFUSED scan.
 */
object DebugScanInjector {
    private const val TAG = "TaldroDebugScan"

    fun inject(
        context: Context,
        tag: String,
        source: String?,
        delayMs: Long?,
    ) {
        val value = tag.trim()
        if (value.isEmpty()) {
            Log.w(TAG, "ignored an empty tag for ${context.packageName}")
            return
        }
        val scanSource =
            when (source?.trim()?.lowercase()) {
                null, "", "nfc" -> ScanSource.NFC
                "qr" -> ScanSource.QR
                else -> {
                    Log.w(TAG, "unknown source '$source', using nfc")
                    ScanSource.NFC
                }
            }
        val delay = (delayMs ?: 0L).coerceAtLeast(0L).milliseconds
        Log.i(TAG, "inject tag=$value source=$scanSource delay=$delay")
        DebugGraph.injector.inject(value, scanSource, delay)
    }
}
