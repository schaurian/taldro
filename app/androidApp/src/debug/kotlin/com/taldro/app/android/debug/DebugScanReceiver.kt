package com.taldro.app.android.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The contract the delivery design fixes (section 7, spec 9.2):
 *   adb shell am broadcast -a com.taldro.app.debug.SCAN --es tag e2e-item-a -p com.taldro.app.debug
 * `delay_ms` is read as a long (`--el`), int (`--ei`) or string (`--es`) extra, because `am` gives no way to pass a
 * long through some shells and a flow author should not have to know which.
 */
class DebugScanReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != ACTION) return
        val tag = intent.getStringExtra(EXTRA_TAG) ?: return
        DebugScanInjector.inject(context, tag, intent.getStringExtra(EXTRA_SOURCE), intent.delayMs())
    }

    /**
     * Dispatches on the extra's runtime type. A typed getter against an extra of another type makes `BaseBundle`
     * catch the `ClassCastException` itself and log it with its stack trace, which is noise in exactly the logcat a
     * flow author reads when a delayed injection misbehaves; `Bundle.get` is the only accessor that stays quiet,
     * hence the suppression.
     */
    @Suppress("DEPRECATION")
    private fun Intent.delayMs(): Long? =
        when (val raw = extras?.get(EXTRA_DELAY_MS)) {
            is Long -> raw
            is Int -> raw.toLong()
            is String -> raw.toLongOrNull()
            else -> null
        }

    companion object {
        const val ACTION = "com.taldro.app.debug.SCAN"
        const val EXTRA_TAG = "tag"
        const val EXTRA_SOURCE = "source"
        const val EXTRA_DELAY_MS = "delay_ms"
    }
}
