package com.taldro.app.platform

import android.content.Context

/** The same `SharedPreferences` file the auto-draft switch uses: both are "what AI does without being asked". */
private const val PREFS_FILE = "taldro_ai"

actual fun speakPreference(): SpeakPreference = AndroidSpeakPreference(PlatformContext.context)

private class AndroidSpeakPreference(
    context: Context,
) : SpeakPreference {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun read(): Boolean = SpeakPreference.fromWire(prefs.getString(SpeakPreference.KEY, null))

    override fun write(on: Boolean) {
        prefs.edit().putString(SpeakPreference.KEY, SpeakPreference.toWire(on)).apply()
    }
}
