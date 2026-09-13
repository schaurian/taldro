package com.taldro.app.fake

import com.taldro.app.platform.ImageSource

/** The `ImageSource` seam without a camera: `PhotoScreen` is driven by Maestro, `PhotoViewModel` by this. */
class FakeImageSource(
    var captureBytes: ByteArray? = null,
    var pickBytes: ByteArray? = null,
) : ImageSource {
    var captures: Int = 0
        private set
    var picks: Int = 0
        private set

    override suspend fun capture(): ByteArray? {
        captures++
        return captureBytes
    }

    override suspend fun pick(): ByteArray? {
        picks++
        return pickBytes
    }
}
