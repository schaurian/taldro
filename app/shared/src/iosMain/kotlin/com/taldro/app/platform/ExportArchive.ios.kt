package com.taldro.app.platform

/**
 * iOS ships in a later version, and no iOS screen reaches this: `rememberFilePicker` answers
 * "cancelled" there (`FilePick.ios.kt`), so there is never a handle to open or a manifest to send.
 */
actual fun exportArchives(): ExportArchives = IosExportArchives

private object IosExportArchives : ExportArchives {
    override fun open(handle: FileHandle): ArchiveReader =
        throw ArchiveUnreadable("iOS does not read export archives yet")

    override fun manifestOnly(manifest: ByteArray): ByteArray =
        throw ArchiveUnreadable("iOS does not write import archives yet")
}
