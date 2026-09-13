package com.taldro.app.platform

import platform.Foundation.NSUserDefaults

actual fun lastBaseUrl(): LastBaseUrl = IosLastBaseUrl

private object IosLastBaseUrl : LastBaseUrl {
    override fun read(): String? = NSUserDefaults.standardUserDefaults.stringForKey(LastBaseUrl.KEY)

    override fun write(origin: String) {
        NSUserDefaults.standardUserDefaults.setObject(origin, LastBaseUrl.KEY)
    }
}
