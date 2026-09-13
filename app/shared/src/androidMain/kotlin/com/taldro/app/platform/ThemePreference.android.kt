package com.taldro.app.platform

import android.content.Context

/** Its own `SharedPreferences` file, like `LastBaseUrl`'s: a sign-out wipes the session store, never this one. */
private const val PREFS_FILE = "taldro_appearance"

actual fun themePreference(): ThemePreference = AndroidThemePreference(PlatformContext.context)

private class AndroidThemePreference(
    context: Context,
) : ThemePreference {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun read(): ThemeChoice = ThemeChoice.fromWire(prefs.getString(ThemePreference.KEY, null))

    override fun write(choice: ThemeChoice) {
        prefs.edit().putString(ThemePreference.KEY, choice.wire).apply()
    }
}
