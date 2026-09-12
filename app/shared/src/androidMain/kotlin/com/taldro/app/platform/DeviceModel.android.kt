package com.taldro.app.platform

import android.os.Build

actual fun deviceModel(): String {
    val manufacturer = Build.MANUFACTURER.orEmpty().trim()
    val model = Build.MODEL.orEmpty().trim()
    val name = if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model".trim()
    return name.ifEmpty { "Android" }
}
