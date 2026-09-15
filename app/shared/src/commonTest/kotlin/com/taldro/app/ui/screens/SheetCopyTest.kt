package com.taldro.app.ui.screens

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.LookupMatch
import com.taldro.app.fake.FakeClock
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.index.IndexEntry
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Redesign 4.1, item 2. `resolve.variant` printed `Resolution::simpleName`, so the person who scanned a tag of
 * something they had thrown away read the word "TrashedHere". These are the words it reads now, and the
 * `ExtendedColors` role each one wears.
 */
class SheetCopyTest {
    private val clock = FakeClock()
    private val server = FakeTaldroServer(clock = clock)
    private val owner = server.addUser("owner@example.com")
    private val home = server.addInventory("Home", owner)
    private val shed = server.addInventory("Shed", owner)
    private val drill = server.addItem(home.id, "Drill", tags = listOf("t-drill"))
    private val foreign = server.addItem(shed.id, "Drill", tags = listOf("t-drill"))
    private val tag = ScannedTag("t-drill", ScanSource.NFC, clock.now())

    private fun resolved(r: Resolution) = ScanState.Resolved(tag, r)

    private fun match(inventory: InventorySummary) = LookupMatch(inventory = inventory, item = foreign)

    private val error = TaldroError.Server(status = 500, message = "internal", requestId = "r1")

    @Test
    fun everyVariantSaysWhatItIsInEnglish() {
        val here = resolved(Resolution.Here(tag.value, drill, home, emptyList()))
        assertEquals("In this inventory", sheetStateLabel(here))
        assertEquals("In the trash", sheetStateLabel(resolved(Resolution.TrashedHere(tag.value, drill, home))))
        assertEquals(
            "In another inventory",
            sheetStateLabel(resolved(Resolution.Elsewhere(tag.value, match(shed)))),
        )
        assertEquals(
            "Found in 2 inventories",
            sheetStateLabel(resolved(Resolution.Several(tag.value, listOf(match(shed), match(home))))),
        )
        assertEquals("This tag is not used yet", sheetStateLabel(resolved(Resolution.Unknown(tag.value))))
        assertEquals("Could not read that tag", sheetStateLabel(ScanState.Failed(tag, error, guess = null)))
    }

    /** Not one of them is a Kotlin class name any more — which is the whole point of the change. */
    @Test
    fun noLabelIsAClassName() {
        val names = listOf("Here", "TrashedHere", "Elsewhere", "Several", "Unknown", "Failed")
        val labels =
            listOf(
                Resolution.Here(tag.value, drill, home, emptyList()),
                Resolution.TrashedHere(tag.value, drill, home),
                Resolution.Elsewhere(tag.value, match(shed)),
                Resolution.Several(tag.value, listOf(match(shed))),
                Resolution.Unknown(tag.value),
                Resolution.Failed(tag.value, error, guess = null),
            ).map { sheetStateLabel(resolved(it))!! }
        labels.forEach { label -> assertTrue(label !in names, "resolve.variant still renders a class name: $label") }
    }

    /** A provisional sheet is an unconfirmed `Here` and says the same thing; the hairline says it is not settled. */
    @Test
    fun aProvisionalSheetReadsAsALiveHitAndAnEmptyStateHasNoLabel() {
        val guess = IndexEntry(drill.id, drill.name, null, null, 0, drill.tags, drill.updatedAt)
        assertEquals("In this inventory", sheetStateLabel(ScanState.Provisional(1, tag, guess, silent = false)))
        assertNull(sheetStateLabel(ScanState.Idle), "the caller renders 'Reading…' for a state with nothing to say")
    }

    @Test
    fun eachVariantWearsItsExtendedColorsRole() {
        val here = resolved(Resolution.Here(tag.value, drill, home, emptyList()))
        assertEquals(SheetRole.LIVE, sheetStateRole(here))
        assertEquals(
            SheetRole.TRASHED,
            sheetStateRole(resolved(Resolution.TrashedHere(tag.value, drill, home))),
        )
        assertEquals(SheetRole.UNKNOWN, sheetStateRole(resolved(Resolution.Unknown(tag.value))))
        assertEquals(SheetRole.REFUSED, sheetStateRole(ScanState.Failed(tag, error, guess = null)))
        assertEquals(
            SheetRole.REFUSED,
            sheetStateRole(resolved(Resolution.Failed(tag.value, error, guess = null))),
        )
    }

    /**
     * 4.3: the place block never composes a blank line. A trashed hit gets the sentence the owner's decision
     * left it with — redesign 10 withdrew the former location, so there is nothing else true to say.
     */
    @Test
    fun theNotRecordedLineIsWordsAndTheTrashedOneSaysWhy() {
        assertEquals(
            "Where it was is no longer recorded.",
            notRecordedCopy(resolved(Resolution.TrashedHere(tag.value, drill, home))),
        )
        assertEquals("Location not recorded", notRecordedCopy(ScanState.Failed(tag, error, guess = null)))
        assertTrue(notRecordedCopy(ScanState.Idle).isNotBlank())
    }

    /**
     * Spec 5.9, and the bug e2e flow 06 caught: `Create` releases the scan waiting behind the sheet, and the
     * released scan is reduced against the context the sheet is reporting AT THAT MOMENT. While a sent name
     * still counted as unsaved input, that scan hit `resolved × Scanned{dirty}` and queued itself straight
     * back up, so `scan.queuedChip` never cleared. A name in flight is not unsaved.
     */
    @Test
    fun aNameThatHasBeenSentIsNoLongerUnsavedInput() {
        fun dirty(
            name: String,
            number: String = "",
            seeded: String = "",
            sent: Boolean = false,
        ) = sheetFieldDirty(name, number, seeded, sent)

        assertTrue(dirty("drill"), "typed and not yet sent is the whole point of waiting")
        assertFalse(dirty("drill", sent = true), "sent: the create carries it, so let the scan through")
        assertFalse(dirty(""), "an empty field was never dirty")
        assertFalse(dirty("   "), "and neither is whitespace the API would refuse")

        // The NUMBER box is input too. Mutation: drop `number != seededNumber` from `sheetFieldDirty` and a
        // scan landing while a number is half typed replaces the sheet and throws it away in silence.
        assertTrue(dirty(name = "", number = "000-042"), "a typed number is unsaved input as much as a name is")
        assertFalse(dirty(name = "", number = "000-042", sent = true), "the create is carrying it")
        // A TRASHED hit pre-fills the box with the trashed item's own number. Mutation: compare against "" and
        // every scan queues behind a sheet nobody has typed into.
        assertFalse(
            dirty(name = "", number = "000-042", seeded = "000-042"),
            "the pre-filled number is not something the reader typed",
        )
        assertTrue(
            dirty(name = "", number = "000-043", seeded = "000-042"),
            "but changing it is",
        )
    }
}
