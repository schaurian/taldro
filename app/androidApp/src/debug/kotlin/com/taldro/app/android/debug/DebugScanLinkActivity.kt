package com.taldro.app.android.debug

import android.app.Activity
import android.os.Bundle

/**
 * `taldro-debug://scan?tag=<urlencoded>&source=…&delay_ms=…` (spec 9.2). Maestro has no shell step, so `openLink` is
 * the only way a flow injects mid-flow. Theme.NoDisplay, noHistory and excludeFromRecents keep it off the screen and
 * off the back stack: MainActivity stays resumed and the scan lands exactly as a tap would.
 * `Uri.getQueryParameter` percent-decodes, which is what makes a QR payload with `?`, `#` or a space survive.
 */
class DebugScanLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        val tag = data?.getQueryParameter("tag")
        if (tag != null) {
            DebugScanInjector.inject(
                context = this,
                tag = tag,
                source = data.getQueryParameter("source"),
                delayMs = data.getQueryParameter("delay_ms")?.toLongOrNull(),
            )
        }
        finish()
    }
}
