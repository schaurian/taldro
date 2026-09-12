package com.taldro.app.images

import com.taldro.app.api.generated.models.ItemDto

/** An image path from the API: absolute and already carrying `/api/v1/…?v=<version>` (spec 6.5, API 8). */
data class ImageRef(
    val path: String,
)

fun ItemDto.thumbRef(): ImageRef? = image?.thumbUrl?.let(::ImageRef)

fun ItemDto.imageRef(): ImageRef? = image?.url?.let(::ImageRef)
