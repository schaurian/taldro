package com.taldro.app.platform

import androidx.compose.runtime.Composable

/** No PDF viewer hand-off on iOS in v1: the **Receipt** control for a PDF is not offered there. */
@Composable
actual fun rememberDocumentOpener(): DocumentOpener =
    object : DocumentOpener {
        override val available: Boolean = false

        override fun open(
            bytes: ByteArray,
            mime: String,
            name: String,
        ) = Unit
    }
