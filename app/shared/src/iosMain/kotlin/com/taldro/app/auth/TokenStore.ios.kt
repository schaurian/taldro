package com.taldro.app.auth

/** `KeychainTokenStore` arrives with the iOS port (spec 7.5); the actual exists so the Apple targets compile. */
actual fun tokenStore(): TokenStore =
    throw NotImplementedError("KeychainTokenStore arrives with the iOS port (spec 7.5)")
