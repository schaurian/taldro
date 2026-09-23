package com.taldro.app.fake

import com.taldro.app.platform.ArchiveEntry
import com.taldro.app.platform.ArchiveReader
import com.taldro.app.platform.ExportArchives
import com.taldro.app.platform.FileHandle
import com.taldro.app.platform.MANIFEST_ENTRY
import com.taldro.app.repo.ManifestItem
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

const val SOURCE_INVENTORY: String = "018f4b2c-0000-7000-8000-000000000001"
const val EXPORTED_AT: String = "2026-09-21T10:00:00Z"

/** The web fixture's four items, by the same letters: A photographed, B not, C trashed and photographed, D too. */
val FIXTURE_ITEMS: List<ManifestItem> =
    listOf(
        ManifestItem("arc-a", null, "images/arc-a.png"),
        ManifestItem("arc-b", null, null),
        ManifestItem("arc-c", "2026-09-10T10:00:00Z", "images/arc-c.png"),
        ManifestItem("arc-d", null, "images/arc-d.png"),
    )

/** Not a real PNG: nothing in these tests decodes it, and the fake server stores "has an image". */
val PNG: ByteArray = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 1, 2, 3)

fun manifestOf(
    items: List<ManifestItem>,
    exportedAt: String = EXPORTED_AT,
    version: Int = 1,
): ByteArray =
    buildJsonObject {
        put("format", "taldro-export")
        put("version", version)
        put("exported_at", exportedAt)
        put("exported_by", "Owner")
        putJsonObject("inventory") {
            put("id", SOURCE_INVENTORY)
            put("name", "Home")
        }
        putJsonArray("items") {
            items.forEach { item ->
                addJsonObject {
                    put("id", item.id)
                    put("deleted_at", item.deletedAt)
                    put("image", item.image)
                }
            }
        }
    }.toString().encodeToByteArray()

/** The export as a list of entries, manifest first, photographs in file order. */
fun fixtureEntries(manifest: ByteArray = manifestOf(FIXTURE_ITEMS)): List<Pair<String, ByteArray>> =
    listOf(
        MANIFEST_ENTRY to manifest,
        "images/arc-a.png" to PNG,
        "images/arc-c.png" to PNG,
        "images/arc-d.png" to PNG,
    )

/** An archive that is a list. `manifestOnly` answers the manifest behind a marker, so a test sees what was sent. */
class FakeArchives(
    private val entries: List<Pair<String, ByteArray>>,
) : ExportArchives {
    val readers = mutableListOf<FakeReader>()

    override fun open(handle: FileHandle): ArchiveReader = FakeReader(entries, handle).also { readers += it }

    override fun manifestOnly(manifest: ByteArray): ByteArray = zipOf(manifest)

    companion object {
        private val MARK = "manifest-only:".encodeToByteArray()

        fun zipOf(manifest: ByteArray): ByteArray = MARK + manifest
    }
}

class FakeReader(
    private val entries: List<Pair<String, ByteArray>>,
    private val handle: FileHandle?,
) : ArchiveReader {
    private var at = 0
    var closed = false
        private set

    override suspend fun next(maxBytes: Int): ArchiveEntry? {
        val (name, bytes) = entries.getOrNull(at) ?: return null
        at += 1
        return ArchiveEntry(name, bytes.takeIf { it.size <= maxBytes })
    }

    override suspend fun close() {
        if (closed) return
        closed = true
        handle?.close()
    }
}
