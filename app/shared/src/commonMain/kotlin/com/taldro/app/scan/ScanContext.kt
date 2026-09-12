package com.taldro.app.scan

/**
 * Where a scan arrives (spec section 4). `ScanContextProvider` derives the host from the back stack; a screen with
 * unsaved input sets `dirty` itself.
 */
enum class ScanHost { Scan, Item, Browse, Inert }

data class ScanContext(
    val host: ScanHost,
    val itemOnTop: String?,
    val dirty: Boolean,
    val pickMoveOf: String?,
    val pickAttachTag: String?,
) {
    companion object {
        val INITIAL = ScanContext(ScanHost.Inert, null, false, null, null)
    }
}
