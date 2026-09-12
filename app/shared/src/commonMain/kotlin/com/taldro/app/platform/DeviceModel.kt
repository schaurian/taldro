package com.taldro.app.platform

/** The device name SignIn puts into the token name, `"<device model> (taldro)"` (spec 4.1). */
expect fun deviceModel(): String
