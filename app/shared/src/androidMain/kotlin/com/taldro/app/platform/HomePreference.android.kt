package com.taldro.app.platform

import android.content.Context

/** Its own `SharedPreferences` file, like `LastBaseUrl`'s and the theme's: a sign-out never wipes it. */
private const val PREFS_FILE = "taldro_home"

actual fun homePreference(): HomePreference = AndroidHomePreference(PlatformContext.context)

private class AndroidHomePreference(
    context: Context,
) : HomePreference {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun read(): HomeView =
        HomeView(
            scope = HomeScope.fromWire(prefs.getString(HomePreference.KEY_SCOPE, null)),
            sort = HomeSort.fromWire(prefs.getString(HomePreference.KEY_SORT, null)),
            layout = HomeLayout.fromWire(prefs.getString(HomePreference.KEY_LAYOUT, null)),
        )

    override fun write(view: HomeView) {
        prefs
            .edit()
            .putString(HomePreference.KEY_SCOPE, view.scope.wire)
            .putString(HomePreference.KEY_SORT, view.sort.wire)
            .putString(HomePreference.KEY_LAYOUT, view.layout.wire)
            .apply()
    }
}
