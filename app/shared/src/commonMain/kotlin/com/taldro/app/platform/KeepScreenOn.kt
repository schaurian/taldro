package com.taldro.app.platform

import androidx.compose.runtime.Composable

/** Holds the screen awake while composed (spec 3.3, 7.4); `Scan` uses it. Idempotent and self-clearing. */
@Composable
expect fun KeepScreenOn(enabled: Boolean)
