package com.taldro.app.platform

/**
 * Applies EXIF orientation, scales the longest edge down to [maxEdge] (never up) and re-encodes JPEG at
 * [quality] (spec 6.5). The result is what `ItemRepository.setImage` base64-encodes; the API decodes it,
 * rejects anything over the configured limit with 413 and anything that is not JPEG or PNG with 415 — WebP is
 * sniffed and then refused, even though `image` can decode it (`api/src/images/decode.rs`).
 */
expect suspend fun compressForUpload(
    bytes: ByteArray,
    maxEdge: Int,
    quality: Int,
): ByteArray
