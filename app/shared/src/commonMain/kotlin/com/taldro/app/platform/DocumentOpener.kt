package com.taldro.app.platform

import androidx.compose.runtime.Composable

/**
 * Opens a stored receipt the app cannot draw itself -- a PDF (#377) -- in whatever the platform views it with.
 * Android: a copy in the receipt cache's directory, handed out through a `FileProvider` with a read grant, and
 * deleted with that cache on sign-out. iOS: QuickLook over a copy in the receipt cache (DocumentOpener.ios.kt).
 */
interface DocumentOpener {
    val available: Boolean

    fun open(
        bytes: ByteArray,
        mime: String,
        name: String,
    )
}

@Composable
expect fun rememberDocumentOpener(): DocumentOpener
