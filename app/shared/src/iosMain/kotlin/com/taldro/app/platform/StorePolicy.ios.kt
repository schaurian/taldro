package com.taldro.app.platform

/** The App Store: no key entry, guideline 3.1.1 (see [StorePolicy]). */
actual fun storePolicy(): StorePolicy = StorePolicy(planKeyEntry = false)
