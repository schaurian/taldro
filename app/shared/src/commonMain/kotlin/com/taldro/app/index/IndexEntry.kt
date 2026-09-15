package com.taldro.app.index

import kotlin.time.Instant

/** The projection of an item the index keeps (spec 5.5). Never an `ItemDto`. */
data class IndexEntry(
    val itemId: String,
    val name: String,
    val parentId: String?,
    val thumbUrl: String?,
    val childCount: Int,
    val tags: List<String>,
    val updatedAt: Instant,
    /**
     * The item's number, or null. It is NOT one of [tags] — the API is explicit that "the number is not among
     * them" — but it lives in the same per-inventory namespace, so it resolves the same way; see [lookupKeys].
     * Last, with a default, so a test fixture that builds an entry positionally still reads.
     */
    val number: String? = null,
) {
    /**
     * Every string that resolves to this item: its tags AND its number (API section 9, "a lookup finds an item
     * by its number exactly as it finds one by a tag"). The index keyed on `tags` alone, so a number scanned
     * off a printed label — or typed into **Look up** — missed the local guess and took 5.4's slow path even
     * for an item the index was holding. One property, so `applyInto` and `removeInto` cannot disagree about
     * which keys an entry owns.
     */
    val lookupKeys: List<String> get() = if (number == null) tags else tags + number
}
