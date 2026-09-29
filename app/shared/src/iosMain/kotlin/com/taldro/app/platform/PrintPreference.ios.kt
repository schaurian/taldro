package com.taldro.app.platform

import platform.Foundation.NSUserDefaults

actual fun printPreference(): PrintPreference = IosPrintPreference

private object IosPrintPreference : PrintPreference {
    private val defaults get() = NSUserDefaults.standardUserDefaults

    override fun read(): Boolean? = PrintPreference.fromWire(defaults.stringForKey(PrintPreference.KEY))

    override fun write(on: Boolean) {
        defaults.setObject(PrintPreference.toWire(on), PrintPreference.KEY)
    }
}
