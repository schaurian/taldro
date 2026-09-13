package com.taldro.app.platform

import platform.Foundation.NSUserDefaults

actual fun themePreference(): ThemePreference = IosThemePreference

private object IosThemePreference : ThemePreference {
    override fun read(): ThemeChoice =
        ThemeChoice.fromWire(NSUserDefaults.standardUserDefaults.stringForKey(ThemePreference.KEY))

    override fun write(choice: ThemeChoice) {
        NSUserDefaults.standardUserDefaults.setObject(choice.wire, ThemePreference.KEY)
    }
}
