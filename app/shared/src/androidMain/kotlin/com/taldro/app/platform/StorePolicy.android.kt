package com.taldro.app.platform

/** Google Play: a key bought on the web may be entered (see [StorePolicy]). */
actual fun storePolicy(): StorePolicy = StorePolicy(planKeyEntry = true)
