package com.taldro.app.ui.text

import com.taldro.app.net.FieldError
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCopy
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
            "That file is larger than this server accepts for an import. The limit is 100 MB.",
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
        assertEquals("Imported Home: 12 items, 3 photos.", ImportCopy.done("Home", 12, 3))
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
}
