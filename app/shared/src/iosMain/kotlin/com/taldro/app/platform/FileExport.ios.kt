package com.taldro.app.platform

import androidx.compose.runtime.Composable

/**
 * iOS ships in a later version (spec 7.5). A document picker needs a root view controller `shared`
 * does not hold, and no iOS screen calls this yet; cancelling is the honest stub, because it is the
 * one answer the caller already handles without an error.
 */
@Composable
actual fun rememberFileExporter(): FileExporter =
    object : FileExporter {
        override suspend fun create(
            suggestedName: String,
            mimeType: String,
        ): FileSink? = null
    }
