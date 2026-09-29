package com.taldro.app.platform

import android.content.Context

/** Its own `SharedPreferences` file, like the AI switch's: a sign-out never wipes it. */
private const val PREFS_FILE = "taldro_print"

actual fun printPreference(): PrintPreference = AndroidPrintPreference(PlatformContext.context)

private class AndroidPrintPreference(
    context: Context,
) : PrintPreference {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun read(): Boolean? = PrintPreference.fromWire(prefs.getString(PrintPreference.KEY, null))

    override fun write(on: Boolean) {
        prefs.edit().putString(PrintPreference.KEY, PrintPreference.toWire(on)).apply()
    }
}
