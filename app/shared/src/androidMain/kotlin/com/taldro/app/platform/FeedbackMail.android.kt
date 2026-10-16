package com.taldro.app.platform

import android.os.Build

actual fun platformName(): String = "Android"

actual fun osVersion(): String = "${Build.VERSION.RELEASE.orEmpty()} (API ${Build.VERSION.SDK_INT})"
