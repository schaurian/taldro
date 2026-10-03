package com.taldro.app.repo

import com.taldro.app.api.generated.models.PurchaseWrite
import com.taldro.app.api.generated.models.ReceiptSource
import com.taldro.app.fake.FIXTURE_ITEMS
import com.taldro.app.fake.FakeReader
import com.taldro.app.fake.PNG
import com.taldro.app.fake.fixtureEntries
import com.taldro.app.fake.manifestOf
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.MANIFEST_ENTRY
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PhotoLoopTest {
    private val ids = mapOf("arc-a" to "itm-a", "arc-b" to "itm-b", "arc-c" to "itm-c", "arc-d" to "itm-d")

    /** The server as the loop sees it: which live items there are, and which have a photograph. */
    private class FakeIo(
        has: Set<String> = emptySet(),
        private val live: List<String> = listOf("itm-a", "itm-b", "itm-d"),
        private val listing: TaldroError? = null,
        private val fail: (String, Int) -> TaldroError? = { _, _ -> null },
    ) : PhotoIo {
        private val has = has.toMutableSet()
        private val tries = mutableMapOf<String, Int>()
        val attempts = mutableListOf<String>()
        val sent = mutableListOf<String>()
        val waits = mutableListOf<Long>()

        override suspend fun imageState(inventoryId: String): ApiResult<Map<String, Boolean>> =
            listing?.let { ApiResult.Err(it) } ?: ApiResult.Ok(live.associateWith { it in has }, null)

        override suspend fun upload(
            inventoryId: String,
            itemId: String,
            bytes: ByteArray,
            mime: String,
        ): ApiResult<Unit> {
            attempts += itemId
            val n = (tries[itemId] ?: 0) + 1
            tries[itemId] = n
            fail(itemId, n)?.let { return ApiResult.Err(it) }
            sent += itemId
            has += itemId
            return ApiResult.Ok(Unit, null)
        }

        override suspend fun wait(millis: Long) {
            waits += millis
        }

        val stored = mutableListOf<ReceiptSource>()
        val attached = mutableListOf<Pair<String, PurchaseWrite>>()

        override suspend fun storeReceipt(
            inventoryId: String,
            source: ReceiptSource,
        ): ApiResult<String> {
            stored += source
            return ApiResult.Ok("rcpt-${stored.size}", null)
        }

        override suspend fun attachReceipt(
            inventoryId: String,
            itemId: String,
            purchase: PurchaseWrite,
        ): ApiResult<Unit> {
            attached += itemId to purchase
            return ApiResult.Ok(Unit, null)
        }
    }

    /**
     * #377 (Decided question 15): two items sharing one archive receipt -> ONE `POST receipts`, then both
     * purchases written again with that one id, each whole (price and date kept).
     * Mutation: upload per job instead of per entry -> `stored` has two sources.
     */
    @Test
    fun oneUploadForTwoItemsSharingAReceipt() =
        runTest {
            val bought =
                ManifestPurchase(
                    priceMinor = 4_999,
                    currency = "EUR",
                    purchasedOn = "2026-10-03",
                    receipt = "receipts/r1.pdf",
                )
            val items =
                listOf(
                    ManifestItem("arc-a", purchase = bought),
                    ManifestItem("arc-b", purchase = bought.copy(priceMinor = 999)),
                    ManifestItem("arc-c", deletedAt = "2026-10-01T00:00:00Z", purchase = bought),
                )
            val io = FakeIo()
            val pdf = "%PDF-1.4 receipt".encodeToByteArray()
            val plan = planPhotos(items, ids)
            val end =
                PhotoLoop("inv-new", plan, FakeReader(listOf("receipts/r1.pdf" to pdf), handle = null), io).run {
                    _,
                    _,
                    ->
                }
            assertIs<LoopEnd.Finished>(end)
            assertEquals(1, io.stored.size)
            assertEquals(ReceiptSource.Kind.PDF, io.stored.single().kind)
            assertEquals(listOf("itm-a", "itm-b"), io.attached.map { it.first })
            assertEquals(listOf("rcpt-1", "rcpt-1"), io.attached.map { it.second.receiptId })
            assertEquals(listOf(4_999L, 999L), io.attached.map { it.second.priceMinor })
            assertEquals(0L, end.tally.receiptsMissed)
        }

    /**
     * #377: export version 2 carries purchases and receipts and is read; a version this app does not know yet
     * is still refused as too new.
     * Mutation: keep `manifest.version > 1` -> the version 2 file is refused.
     */
    @Test
    fun versionTwoIsReadAndThreeIsTooNew() =
        runTest {
            val two =
                readExport(FakeReader(listOf(MANIFEST_ENTRY to manifestOf(FIXTURE_ITEMS, version = 2)), handle = null))
            assertIs<ExportRead.Ok>(two)
            val three =
                readExport(FakeReader(listOf(MANIFEST_ENTRY to manifestOf(FIXTURE_ITEMS, version = 3)), handle = null))
            assertEquals(ExportRead.Refused(ExportProblem.TOO_NEW), three)
        }

    /** A receipt the file never carried is counted, and said (`receipt.importMissed`). */
    @Test
    fun aReceiptTheFileNeverCarriedIsCounted() =
        runTest {
            val items = listOf(ManifestItem("arc-a", purchase = ManifestPurchase(receipt = "receipts/gone.png")))
            val end =
                PhotoLoop(
                    "inv-new",
                    planPhotos(items, ids),
                    FakeReader(emptyList(), handle = null),
                    FakeIo(),
                ).run {
                    _,
                    _,
                    ->
                }
            assertEquals(1L, end.tally.receiptsMissed)
        }

    private fun loop(
        io: PhotoIo,
        entries: List<Pair<String, ByteArray>> = fixtureEntries().drop(1),
    ) = PhotoLoop("inv-new", planPhotos(FIXTURE_ITEMS, ids), FakeReader(entries, handle = null), io)

    /** Two photographs expected; the trashed one always counted apart. */
    private fun tally(
        arrived: Long,
        vararg missed: Pair<PhotoReason, Long>,
    ): PhotoTally {
        val counts = mapOf(PhotoReason.TRASHED to 1L) + missed
        return PhotoTally(2, arrived, PhotoReason.entries.associateWith { counts[it] ?: 0L })
    }

    private val network = TaldroError.Network(Exception("the connection dropped"))

    @Test
    fun theLivePhotographedItemsArePlannedAndTheTrashedOneIsCountedApart() {
        val plan = planPhotos(FIXTURE_ITEMS, ids)
        assertEquals(
            listOf(PhotoJob("arc-a", "itm-a", "images/arc-a.png"), PhotoJob("arc-d", "itm-d", "images/arc-d.png")),
            plan.jobs,
        )
        assertEquals(1, plan.trashed)
        assertEquals(0, plan.unmapped)
        assertEquals(1, planPhotos(FIXTURE_ITEMS, mapOf("arc-a" to "itm-a")).unmapped)
    }

    @Test
    fun everyPhotographGoesOnceToTheItemTheMapNames() =
        runTest {
            val io = FakeIo()
            val progress = mutableListOf<Pair<Int, Int>>()
            val end = loop(io).run { done, total -> progress += done to total }
            assertEquals(LoopEnd.Finished(tally(2)), end)
            assertEquals(listOf("itm-a", "itm-d"), io.sent)
            assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), progress)
        }

    /** MUST-RUN (A2). The rule that makes a retry a retry and not a restart. */
    @Test
    fun aRunSkipsEveryItemThatAlreadyHasItsPhotograph() =
        runTest {
            val io = FakeIo(has = setOf("itm-a"))
            val end = loop(io).run { _, _ -> }
            assertEquals(listOf("itm-d"), io.sent)
            assertEquals(LoopEnd.Finished(tally(2)), end)
        }

    @Test
    fun aDroppedConnectionIsRetriedTwiceThenPausesAndContinueResumesThere() =
        runTest {
            val io = FakeIo(fail = { id, n -> if (id == "itm-d" && n <= 3) network else null })
            val photos = loop(io)
            assertEquals(LoopEnd.Paused(tally(1), done = 1, total = 2), photos.run { _, _ -> })
            assertEquals(listOf(1_000L, 2_000L), io.waits)

            assertEquals(LoopEnd.Finished(tally(2)), photos.run { _, _ -> })
            assertEquals(listOf("itm-a", "itm-d", "itm-d", "itm-d", "itm-d"), io.attempts)
            assertEquals(listOf("itm-a", "itm-d"), io.sent)
        }

    /** MUST-RUN (A5). Demoted to viewer, a read-only token, an inventory over its plan: never retried. */
    @Test
    fun aForbiddenStopsTheRunAndNothingElseIsSent() =
        runTest {
            val forbidden = TaldroError.Forbidden(403, "editor required", null)
            val io = FakeIo(fail = { id, _ -> if (id == "itm-a") forbidden else null })
            val end = loop(io).run { _, _ -> }
            assertEquals(LoopEnd.Stopped(StopReason.NO_ACCESS, tally(0)), end)
            assertEquals(listOf("itm-a"), io.attempts)
        }

    /**
     * MUST-RUN. A plan's 403 -- the envelope as the API sends it, through the parser, so the parse and the
     * verdict are tested together -- is a stop like any 403 (decided question 11), never a retry that
     * pauses and keeps the resume record forever.
     */
    @Test
    fun aPlanRefusalStopsTheRunLikeAnyForbidden() =
        runTest {
            val body =
                """{"error":{"code":"forbidden","message":"The plan has expired",""" +
                    """"details":{"reason":"plan_expired","expired_at":"2026-09-01T00:00:00Z"}}}"""
            val refused = ErrorParser.parse(403, body, null)
            assertIs<TaldroError.PlanRefused>(refused, "the parser's half")
            val io = FakeIo(fail = { id, _ -> if (id == "itm-a") refused else null })
            val end = loop(io).run { _, _ -> }
            assertEquals(LoopEnd.Stopped(StopReason.NO_ACCESS, tally(0)), end)
            assertEquals(listOf("itm-a"), io.attempts, "never retried")
        }

    @Test
    fun aNotFoundForTheInventoryStopsTheRunAndOneForAnItemCostsOnlyThatItem() =
        runTest {
            val gone = TaldroError.NotFound("inventory", 404, "gone", null)
            val stopped = loop(FakeIo(fail = { id, _ -> if (id == "itm-a") gone else null })).run { _, _ -> }
            assertEquals(LoopEnd.Stopped(StopReason.INVENTORY_GONE, tally(0)), stopped)

            val one = TaldroError.NotFound("item", 404, "gone", null)
            val finished = loop(FakeIo(fail = { id, _ -> if (id == "itm-a") one else null })).run { _, _ -> }
            assertEquals(LoopEnd.Finished(tally(1, PhotoReason.GONE to 1L)), finished)
        }

    @Test
    fun aListingTheInventoryRefusesStopsTheRunBeforeAPhotographIsRead() =
        runTest {
            val io = FakeIo(listing = TaldroError.NotFound("inventory", 404, "gone", null))
            assertEquals(LoopEnd.Stopped(StopReason.INVENTORY_GONE, tally(0)), loop(io).run { _, _ -> })
            assertEquals(emptyList<String>(), io.attempts)
        }

    @Test
    fun whyEachPhotographThatDidNotArriveDidNot() =
        runTest {
            val unsupported = TaldroError.UnsupportedMedia(415, "webp", null)
            val live = listOf("itm-a", "itm-b")
            val io = FakeIo(live = live, fail = { id, _ -> if (id == "itm-a") unsupported else null })
            val end = loop(io).run { _, _ -> }
            assertEquals(LoopEnd.Finished(tally(0, PhotoReason.UNSUPPORTED to 1L, PhotoReason.GONE to 1L)), end)
        }

    @Test
    fun aPhotographTheFileDoesNotCarryIsUnreadableAndNeverSent() =
        runTest {
            val io = FakeIo()
            val end = loop(io, fixtureEntries().drop(1).filter { it.first != "images/arc-d.png" }).run { _, _ -> }
            assertEquals(listOf("itm-a"), io.sent)
            assertEquals(LoopEnd.Finished(tally(1, PhotoReason.UNREADABLE to 1L)), end)
        }

    @Test
    fun aPhotographOverTheCapIsTooLargeAndNeverSent() =
        runTest {
            val io = FakeIo()
            val big = ByteArray(MAX_PHOTO_BYTES + 1)
            val entries = listOf("images/arc-a.png" to big, "images/arc-c.png" to PNG, "images/arc-d.png" to PNG)
            val end = loop(io, entries).run { _, _ -> }
            assertEquals(listOf("itm-d"), io.sent)
            assertEquals(LoopEnd.Finished(tally(1, PhotoReason.TOO_LARGE to 1L)), end)
        }
}
