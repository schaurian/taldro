package com.taldro.app.ui.text

import com.taldro.app.net.FieldError
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCopy
import com.taldro.app.repo.ExportProblem
import com.taldro.app.repo.PhotoReason
import com.taldro.app.repo.PhotoTally
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImportCopyTest {
    /**
     * The web says these words too, from `ui/web/src/routes/inventories/importCopy.ts`. The import plan's
     * "Exact copy" table is what the two are diffed on, and this test is what stops this side moving
     * without the diff being run.
     */
    @Test
    fun everyStringIsTheOneTheWebShows() {
        assertEquals("Import", ImportCopy.TITLE)
        assertEquals("Import an inventory", ImportCopy.ACTION)
        assertEquals(
            "Restore a zip made by Export inventory, from this server or another one. " +
                "It becomes a new inventory that only you are in.",
            ImportCopy.HELPER,
        )
        assertEquals("Other members are not brought across; you become the owner.", ImportCopy.MEMBERS_NOTE)
        assertEquals("Choose a file", ImportCopy.PICK)
        assertEquals("Importing…", ImportCopy.BUSY)
        assertEquals(
            "Reading the file and building the inventory. This can take a few minutes.",
            ImportCopy.WORKING,
        )
        assertEquals("No file chosen.", ImportCopy.CANCELLED)
        assertEquals("Nothing was created — an import is all or nothing.", ImportCopy.NOTHING_KEPT)
        assertEquals(
            "The items in that file come to more than this server takes in one import (12 MB).",
            ImportCopy.TOO_LARGE,
        )
        assertEquals("That file is not a zip archive.", ImportCopy.NOT_A_ZIP)
        assertEquals("That zip is not a taldro export.", ImportCopy.NOT_AN_EXPORT)
        assertEquals(
            "That export was made by a newer version of taldro than this server runs.",
            ImportCopy.TOO_NEW,
        )
        assertEquals("Another import is running on this server. Try again in a moment.", ImportCopy.SERVER_BUSY)
        assertEquals(
            "That export has more items than this server allows in one inventory.",
            ImportCopy.TOO_MANY_ITEMS,
        )
        assertEquals("The import did not finish.", ImportCopy.FAILED)
        assertEquals("That export file is damaged: a: b", ImportCopy.damaged("a: b"))
    }

    @Test
    fun everyFailureHasItsOwnSentenceAndAllOfThemPromiseNothingWasKept() {
        val cases =
            listOf(
                TaldroError.PayloadTooLarge(413, "x", null) to ImportCopy.TOO_LARGE,
                TaldroError.UnsupportedMedia(415, "x", null) to ImportCopy.NOT_A_ZIP,
                TaldroError.Validation(listOf(FieldError("format", "x")), 422, "x", null) to ImportCopy.NOT_AN_EXPORT,
                TaldroError.Validation(listOf(FieldError("version", "x")), 422, "x", null) to ImportCopy.TOO_NEW,
                TaldroError.Server(503, "x", null) to ImportCopy.SERVER_BUSY,
                TaldroError.Forbidden(403, "x", null, reason = "plan_item_limit") to ImportCopy.TOO_MANY_ITEMS,
                // The OTHER 403 this route can answer. It is not a sentence about the archive.
                TaldroError.Forbidden(403, "x", null, reason = "token_read_only") to ImportCopy.FAILED,
                TaldroError.Server(500, "x", null) to ImportCopy.FAILED,
                TaldroError.Network(RuntimeException("offline")) to ImportCopy.FAILED,
            )
        for ((error, sentence) in cases) {
            val out = ImportCopy.failure(error)
            assertTrue(out.startsWith(sentence), "got $out")
            assertTrue(out.endsWith(ImportCopy.NOTHING_KEPT), "every failure says nothing was kept: $out")
        }
        assertEquals(
            "You can import once a minute. Try again in 42 seconds. ${ImportCopy.NOTHING_KEPT}",
            ImportCopy.failure(TaldroError.RateLimited(42, 429, "x", null)),
        )
        assertEquals(
            "You can import once a minute. Try again shortly. ${ImportCopy.NOTHING_KEPT}",
            ImportCopy.failure(TaldroError.RateLimited(null, 429, "x", null)),
        )
        // The singular is the web's, character for character: a cooldown counts down to exactly one.
        assertEquals(
            "You can import once a minute. Try again in 1 second. ${ImportCopy.NOTHING_KEPT}",
            ImportCopy.failure(TaldroError.RateLimited(1, 429, "x", null)),
        )
    }

    @Test
    fun a422ThatNamesAnEntryShowsTheEntry() {
        val err = TaldroError.Validation(listOf(FieldError("images/018f.jpg", "cannot be read")), 422, "x", null)
        assertTrue(
            ImportCopy.failure(err).startsWith("That export file is damaged: images/018f.jpg: cannot be read"),
            "the entry a person has to go and look at is the one detail worth showing",
        )
    }

    /**
     * An archive past the plan's item limit says what it would add against what the plan allows -- and, as every
     * import failure, that nothing was created. The server's own cap is unchanged.
     * Mutation: drop the `PlanRefused` arm of `failure` -> the plan refusal reads "The import did not finish."
     */
    @Test
    fun anArchivePastThePlansLimitSaysWhatItWouldAdd() {
        val refused =
            TaldroError.PlanRefused(
                PlanRefusal(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 1500, adding = 600),
                403,
                "api words",
                "r1",
            )
        assertEquals(
            PlanCopy.itemsImportRefused(600, 2000, 1500) + " " + ImportCopy.NOTHING_KEPT,
            ImportCopy.failure(refused),
        )
        assertEquals(
            ImportCopy.TOO_MANY_ITEMS + " " + ImportCopy.NOTHING_KEPT,
            ImportCopy.failure(TaldroError.Forbidden(403, "x", "r", reason = "plan_item_limit")),
        )
    }

    private fun tally(
        expected: Long,
        arrived: Long,
        vararg missed: Pair<PhotoReason, Long>,
    ) = PhotoTally(expected, arrived, PhotoReason.entries.associateWith { r -> missed.toMap()[r] ?: 0L })

    @Test
    fun whatAnImportMadeIsOneSentenceSingularAtOne() {
        assertEquals("Imported Home: 1 item.", ImportCopy.done("Home", 1, tally(0, 0)))
        assertEquals("Imported Home: 12 items, 0 of 1 photo.", ImportCopy.done("Home", 12, tally(1, 0)))
        assertEquals("Imported Home: 3 items, 2 of 2 photos.", ImportCopy.done("Home", 3, tally(2, 2)))
    }

    @Test
    fun everyReasonHasItsOneAndItsMany() {
        val lines =
            mapOf(
                PhotoReason.TRASHED to
                    (
                        "1 photo belongs to an item in the trash and was not brought across." to
                            "2 photos belong to items in the trash and were not brought across."
                    ),
                PhotoReason.TOO_LARGE to
                    ("1 photo is larger than this server accepts." to "2 photos are larger than this server accepts."),
                PhotoReason.UNSUPPORTED to
                    (
                        "1 photo is in a format this server does not store." to
                            "2 photos are in a format this server does not store."
                    ),
                PhotoReason.UNREADABLE to
                    ("1 photo could not be read from the file." to "2 photos could not be read from the file."),
                PhotoReason.GONE to
                    (
                        "1 photo was not uploaded because its item was deleted in the meantime." to
                            "2 photos were not uploaded because their items were deleted in the meantime."
                    ),
            )
        for ((reason, words) in lines) {
            assertEquals(words.first, ImportCopy.missed(reason, 1))
            assertEquals(words.second, ImportCopy.missed(reason, 2))
        }
    }

    @Test
    fun theSummaryNamesOnlyTheReasonsThatHappenedInTheWebsOrder() {
        assertEquals(
            "Imported Home: 3 items, 1 of 2 photos. 2 photos belong to items in the trash and were not brought " +
                "across. 1 photo was not uploaded because its item was deleted in the meantime.",
            ImportCopy.summary("Home", 3, tally(2, 1, PhotoReason.GONE to 1L, PhotoReason.TRASHED to 2L)),
        )
        assertEquals("Imported Home: 3 items, 2 of 2 photos.", ImportCopy.summary("Home", 3, tally(2, 2)))
    }

    @Test
    fun thePhotoLinesAreTheWebsLines() {
        assertEquals("Leaving pauses the upload; you can continue later with the same file.", ImportCopy.STAY)
        assertEquals("Continue uploading photos", ImportCopy.CONTINUE)
        assertEquals("Stop uploading photos", ImportCopy.FORGET)
        assertEquals("Uploading photos: 12 of 340.", ImportCopy.uploading(12, 340))
        assertEquals(
            "The photo upload paused at 12 of 340: the connection dropped or the server was busy.",
            ImportCopy.paused(12, 340),
        )
        assertEquals(
            "Photos for Home are not all uploaded yet. Choose the file it was imported from to continue.",
            ImportCopy.pending("Home"),
        )
        assertEquals("That is not the file Home was imported from.", ImportCopy.wrongFile("Home"))
        assertEquals("The photo upload stopped: you can no longer change Home.", ImportCopy.stoppedNoAccess("Home"))
        assertEquals(
            "The photo upload stopped: Home is gone, or you are no longer a member of it.",
            ImportCopy.stoppedGone("Home"),
        )
    }

    @Test
    fun aRefusalBeforeTheRequestIsTheSentenceTheServerWouldSay() {
        assertEquals("${ImportCopy.NOT_A_ZIP} ${ImportCopy.NOTHING_KEPT}", ImportCopy.refusal(ExportProblem.NOT_A_ZIP))
        assertEquals(
            "${ImportCopy.NOT_AN_EXPORT} ${ImportCopy.NOTHING_KEPT}",
            ImportCopy.refusal(ExportProblem.NOT_AN_EXPORT),
        )
        assertEquals("${ImportCopy.TOO_NEW} ${ImportCopy.NOTHING_KEPT}", ImportCopy.refusal(ExportProblem.TOO_NEW))
        assertEquals("${ImportCopy.TOO_LARGE} ${ImportCopy.NOTHING_KEPT}", ImportCopy.refusal(ExportProblem.TOO_LARGE))
    }
}
