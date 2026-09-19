package com.taldro.app.platform

import platform.Foundation.NSUserDefaults

actual fun speakPreference(): SpeakPreference = IosSpeakPreference

private object IosSpeakPreference : SpeakPreference {
    override fun read(): Boolean =
        SpeakPreference.fromWire(NSUserDefaults.standardUserDefaults.stringForKey(SpeakPreference.KEY))

    override fun write(on: Boolean) {
        NSUserDefaults.standardUserDefaults.setObject(SpeakPreference.toWire(on), SpeakPreference.KEY)
    }
}
