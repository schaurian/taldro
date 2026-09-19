package com.taldro.app.platform

import android.content.Context

/** Its own `SharedPreferences` file, like the theme's and Home's: a sign-out never wipes it. */
private const val PREFS_FILE = "taldro_ai"

actual fun aiPreference(): AiPreference = AndroidAiPreference(PlatformContext.context)

private class AndroidAiPreference(
    context: Context,
) : AiPreference {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun read(): Boolean? = AiPreference.fromWire(prefs.getString(AiPreference.KEY, null))

    override fun write(on: Boolean) {
        prefs.edit().putString(AiPreference.KEY, AiPreference.toWire(on)).apply()
    }
}
