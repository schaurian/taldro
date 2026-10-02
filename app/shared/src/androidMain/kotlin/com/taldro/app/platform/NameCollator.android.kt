package com.taldro.app.platform

import java.text.Collator

actual fun nameCollator(): Comparator<String> {
    // `Collator` is not thread-safe; one per call keeps a sort on any dispatcher safe, and a sort is one call.
    val collator = Collator.getInstance()
    return Comparator { a, b -> collator.compare(a, b) }
}
