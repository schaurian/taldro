package com.taldro.app.platform

/** The iOS device name arrives with the port (spec 7.5); the actual exists so the Apple targets compile. */
actual fun deviceModel(): String = throw NotImplementedError("deviceModel() arrives with the iOS port (spec 7.5)")
