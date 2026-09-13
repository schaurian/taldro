package com.taldro.app.platform

import android.content.Context

/** A `SharedPreferences` file of its own — never `taldro_session.preferences_pb`, which `TokenStore.clear()` wipes. */
private const val PREFS_FILE = "taldro_base_url"

actual fun lastBaseUrl(): LastBaseUrl = AndroidLastBaseUrl(PlatformContext.context)

private class AndroidLastBaseUrl(
    context: Context,
) : LastBaseUrl {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(LastBaseUrl.KEY, null)

    override fun write(origin: String) {
        prefs.edit().putString(LastBaseUrl.KEY, origin).apply()
    }
}
