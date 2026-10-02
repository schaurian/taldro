package com.taldro.app.platform

import platform.Foundation.NSString
import platform.Foundation.localizedCompare

actual fun nameCollator(): Comparator<String> = Comparator { a, b -> (a as NSString).localizedCompare(b).toInt() }
