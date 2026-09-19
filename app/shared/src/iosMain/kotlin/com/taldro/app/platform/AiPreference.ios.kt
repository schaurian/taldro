package com.taldro.app.platform

import platform.Foundation.NSUserDefaults

actual fun aiPreference(): AiPreference = IosAiPreference

private object IosAiPreference : AiPreference {
    private val defaults get() = NSUserDefaults.standardUserDefaults

    override fun read(): Boolean? = AiPreference.fromWire(defaults.stringForKey(AiPreference.KEY))

    override fun write(on: Boolean) {
        defaults.setObject(AiPreference.toWire(on), AiPreference.KEY)
    }
}
