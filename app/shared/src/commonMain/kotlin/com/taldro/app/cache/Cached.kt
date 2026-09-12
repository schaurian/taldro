package com.taldro.app.cache

import kotlin.time.Instant

/** A cached list with the moment it was fetched and whether its TTL has run out (spec 6.3). */
data class Cached<T>(
    val value: T,
    val fetchedAt: Instant,
    val stale: Boolean,
)
