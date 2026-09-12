package com.taldro.app.images

import coil3.map.Mapper
import coil3.request.Options
import kotlinx.coroutines.flow.StateFlow

/** Prefixes the origin from `BaseUrl`, never the `/api/v1/` default request base (6.5). */
class ImageRefMapper(
    private val baseUrl: StateFlow<String>,
) : Mapper<ImageRef, String> {
    override fun map(
        data: ImageRef,
        options: Options,
    ): String = absoluteImageUrl(baseUrl.value, data)
}

/** The full URL is Coil's cache key, so a replaced image (`?v=` changes) is a new key. */
fun absoluteImageUrl(
    origin: String,
    ref: ImageRef,
): String = origin.trimEnd('/') + ref.path
