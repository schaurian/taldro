package com.taldro.app.android

import android.content.Intent

/**
 * Debug: `base_url` (an origin, task 3 writes it into `BaseUrl`) and `force_no_index` (`"true"` disables the tag
 * index, task 6) from the launch intent's string extras (spec 9.3). Maestro passes `launchApp` arguments this way.
 */
object LaunchExtras {
    const val BASE_URL = "base_url"
    const val FORCE_NO_INDEX = "force_no_index"

    fun read(intent: Intent?): Extras = read { key -> intent?.getStringExtra(key) }

    /** The reader over any key lookup, so the unit test needs no Intent. */
    internal fun read(extra: (String) -> String?): Extras =
        Extras(
            baseUrl = extra(BASE_URL)?.trim()?.takeIf { it.isNotEmpty() },
            forceNoIndex = extra(FORCE_NO_INDEX)?.trim() == "true",
        )
}
