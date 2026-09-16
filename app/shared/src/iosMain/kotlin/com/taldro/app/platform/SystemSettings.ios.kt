package com.taldro.app.platform

import platform.Foundation.NSBundle
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.popoverPresentationController

/**
 * iOS has no NFC settings page at all — the radio is always on and there is nothing to send the user to —
 * so this one stays a no-op. `ScanScreen` only offers it when the scanner reports `Disabled`, which
 * `CoreNfcTagScanner` never does (it reports `Unavailable` on a phone without CoreNFC), so the control
 * that would call this is never on screen.
 */
actual fun openNfcSystemSettings() = Unit

actual fun openAppSystemSettings() {
    val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
    UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any>(), completionHandler = null)
}

actual fun appVersion(): String =
    NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "unknown"

/** Hands `text` to the share sheet; `members.newCodeShare` (spec 4.9). */
actual fun shareText(text: String) {
    val presenter = PlatformHost.rootViewController ?: return
    val sheet = UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
    // iPad presents this as a popover and crashes without an anchor; the presenter's own view is the anchor.
    sheet.popoverPresentationController?.sourceView = presenter.view
    presenter.presentViewController(sheet, animated = true, completion = null)
}
