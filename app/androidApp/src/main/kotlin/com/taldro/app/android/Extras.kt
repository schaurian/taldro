package com.taldro.app.android

/** What the launch intent may carry (spec 9.3). Release builds always read `Extras(null, false)`. */
data class Extras(
    val baseUrl: String?,
    val forceNoIndex: Boolean,
)
