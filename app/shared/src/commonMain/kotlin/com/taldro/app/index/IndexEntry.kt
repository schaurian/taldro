package com.taldro.app.index

import kotlin.time.Instant

/** The projection of an item the index keeps (spec 5.5). Never an `ItemDto`. */
data class IndexEntry(
    val itemId: String,
    val name: String,
    val parentId: String?,
    val thumbUrl: String?,
    val childCount: Int,
    val tags: List<String>,
    val updatedAt: Instant,
)
