package com.taldro.app.platform

actual suspend fun compressForUpload(
    bytes: ByteArray,
    maxEdge: Int,
    quality: Int,
): ByteArray = error("compressForUpload arrives with the iOS port over UIImage (spec 7.5); bytes=${bytes.size}")
