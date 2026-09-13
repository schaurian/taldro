package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

private object NoImageSource : ImageSource {
    override suspend fun capture(): ByteArray? = null

    override suspend fun pick(): ByteArray? = null
}

/** v1 has no iOS camera or picker (spec 7.5); both answers are "cancelled". */
@Composable
actual fun rememberImageSource(): ImageSource = remember { NoImageSource }
