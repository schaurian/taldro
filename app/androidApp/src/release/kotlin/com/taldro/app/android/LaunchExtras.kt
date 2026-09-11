package com.taldro.app.android

import android.content.Intent

/** Release: launch extras are never read (spec 9.1). */
@Suppress("UNUSED_PARAMETER", "UnusedParameter")
object LaunchExtras {
    private val none = Extras(baseUrl = null, forceNoIndex = false)

    fun read(intent: Intent?): Extras = none

    internal fun read(extra: (String) -> String?): Extras = none
}
