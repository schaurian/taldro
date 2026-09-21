package com.taldro.app.platform

import androidx.compose.runtime.Composable

/**
 * iOS ships in a later version (spec 7.5). No iOS screen calls this yet, and cancelling is the
 * honest stub because it is the one answer every caller already handles without an error.
 *
 * (`PlatformHost.rootViewController` does exist and `IosImageSource` already presents a picker
 * through it, so a real `UIDocumentPickerViewController` is possible here whenever iOS is
 * unparked. It is the screens that are missing, not the plumbing.)
 */
@Composable
actual fun rememberFilePicker(): FilePicker =
    object : FilePicker {
        override suspend fun open(mimeType: String): FileHandle? = null
    }
