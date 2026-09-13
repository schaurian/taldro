package com.taldro.app.platform

import android.content.Intent
import android.net.Uri
import android.provider.Settings

actual fun openNfcSystemSettings() {
    start(Intent(Settings.ACTION_NFC_SETTINGS))
}

actual fun openAppSystemSettings() {
    val context = PlatformContext.context
    start(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ),
    )
}

/** Started from a non-Activity Context, so NEW_TASK is required. */
private fun start(intent: Intent) {
    PlatformContext.context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

actual fun appVersion(): String {
    val context = PlatformContext.context
    return runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        .getOrNull()
        ?: "unknown"
}

actual fun shareText(text: String) {
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
    val chooser = Intent.createChooser(send, null).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    PlatformContext.context.startActivity(chooser)
}
