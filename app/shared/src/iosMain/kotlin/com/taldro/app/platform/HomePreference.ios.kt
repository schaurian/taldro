package com.taldro.app.platform

import platform.Foundation.NSUserDefaults

actual fun homePreference(): HomePreference = IosHomePreference

private object IosHomePreference : HomePreference {
    private val defaults get() = NSUserDefaults.standardUserDefaults

    override fun read(): HomeView =
        HomeView(
            scope = HomeScope.fromWire(defaults.stringForKey(HomePreference.KEY_SCOPE)),
            sort = HomeSort.fromWire(defaults.stringForKey(HomePreference.KEY_SORT)),
            layout = HomeLayout.fromWire(defaults.stringForKey(HomePreference.KEY_LAYOUT)),
        )

    override fun write(view: HomeView) {
        defaults.setObject(view.scope.wire, HomePreference.KEY_SCOPE)
        defaults.setObject(view.sort.wire, HomePreference.KEY_SORT)
        defaults.setObject(view.layout.wire, HomePreference.KEY_LAYOUT)
    }
}
