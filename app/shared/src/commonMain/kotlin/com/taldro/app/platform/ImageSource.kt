package com.taldro.app.platform

import androidx.compose.runtime.Composable

/** Where the bytes of a new photo come from. Both functions answer null when the user cancelled. */
interface ImageSource {
    suspend fun capture(): ByteArray?

    suspend fun pick(): ByteArray?
}

/** Android: a CameraX `ImageCapture` for `capture()`, `PickVisualMedia` for `pick()` (spec 7.4). */
@Composable
expect fun rememberImageSource(): ImageSource
