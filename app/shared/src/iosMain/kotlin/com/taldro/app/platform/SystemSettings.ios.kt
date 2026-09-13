package com.taldro.app.platform

import platform.Foundation.NSBundle

/** Stub: 7.5 opens UIApplicationOpenSettingsURLString; iOS has no NFC settings page at all. */
actual fun openNfcSystemSettings() = Unit

actual fun openAppSystemSettings() = Unit

actual fun appVersion(): String =
    NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "unknown"

/**
 * iOS ships in a later version (spec 7.5); a UIActivityViewController needs a root view controller `shared`
 * does not hold, and no iOS screen calls this yet.
 */
actual fun shareText(text: String) = Unit
