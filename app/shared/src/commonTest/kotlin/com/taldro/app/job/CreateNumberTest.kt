package com.taldro.app.job

import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.scan.Resolution
import com.taldro.app.tape.RowStatus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a create puts in `number` and what it puts in `tags` — and, above all, that no string is ever in both.
 *
 * Tags and numbers share one namespace (API section 9) and a request carrying one string in both places is a
 * 422 "must not also be a tag". On a TRASHED hit the two overlapped by construction: the sheet pre-fills the
 * number box with the trashed item's own number and the controller put every tag it held into `tags`.
 */
class CreateNumberTest {
    private class Ctx(
        val g: TestGraph,
        val s: Seeded,
    ) {
        val inv get() = s.inventory.id

        fun controller(
            name: String,
            number: String? = null,
        ) = CreateController(
            name,
            parentId = null,
            items = g.items,
            index = g.index,
            active = g.active,
            number = number,
        )

        fun body() =
            g.server.requests
                .last { it.method == "POST" }
                .body!!
                .jsonObject

        fun sentNumber(): String? = body()["number"]?.jsonPrimitive?.content

        fun sentTags(): List<String> = body()["tags"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    }

    private suspend fun TestScope.ctx(): Ctx {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@example.com")
        val s = g.server.seedInventory(owner)
        g.signedIn(owner, s.inventory.id)
        g.server.clearRequests()
        return Ctx(g, s)
    }

    /**
     * Mutation: drop `number` from `tagsFor`'s `taken` set — the scanned string goes into `tags` AND into
     * `number`, and the create is a guaranteed 422 on every trashed hit the sheet pre-filled.
     */
    @Test
    fun aTrashedHitClaimsTheNumberAndSendsItsOtherTagsAsTags() =
        runTest {
            val c = ctx()
            val live = c.g.server.addItem(c.inv, "old drill", tags = listOf("nfc-1"), number = "000-042")
            c.g.server.trashItem(c.inv, live.id)
            val trashed = c.g.server.item(c.inv, live.id)!!
            c.g.server.clearRequests()

            val out =
                c
                    .controller("new drill", number = "000-042")
                    .onResolution(Resolution.TrashedHere("nfc-1", trashed, c.g.active.current.value!!))

            assertEquals(RowStatus.Done, out.status)
            assertEquals("000-042", c.sentNumber())
            assertEquals(listOf("nfc-1"), c.sentTags(), "the number is not also a tag")
        }

    /** The same create reached by SCANNING the number itself rather than the tag: still exactly one of each. */
    @Test
    fun scanningTheTrashedItemsNumberSendsItAsTheNumberOnly() =
        runTest {
            val c = ctx()
            val live = c.g.server.addItem(c.inv, "old drill", tags = listOf("nfc-1"), number = "000-042")
            c.g.server.trashItem(c.inv, live.id)
            val trashed = c.g.server.item(c.inv, live.id)!!
            c.g.server.clearRequests()

            val out =
                c
                    .controller("new drill", number = "000-042")
                    .onResolution(Resolution.TrashedHere("000-042", trashed, c.g.active.current.value!!))

            assertEquals(RowStatus.Done, out.status)
            assertEquals("000-042", c.sentNumber())
            assertEquals(listOf("nfc-1"), c.sentTags())
        }

    /**
     * The owner cleared the box. Mutation: drop the trashed item's OWN number from `taken` — the printed
     * number label becomes a TAG on the new item while the counter hands that item a different number, so the
     * thing carries two strings and neither is the one on the label.
     */
    @Test
    fun clearingTheBoxLeavesTheNumberAbsentAndNeverTurnsItIntoATag() =
        runTest {
            val c = ctx()
            val live = c.g.server.addItem(c.inv, "old drill", tags = listOf("nfc-1"), number = "000-042")
            c.g.server.trashItem(c.inv, live.id)
            val trashed = c.g.server.item(c.inv, live.id)!!
            c.g.server.clearRequests()

            val out =
                c
                    .controller("new drill", number = null)
                    .onResolution(Resolution.TrashedHere("000-042", trashed, c.g.active.current.value!!))

            assertEquals(RowStatus.Done, out.status)
            assertTrue("number" !in c.body().keys, "absent, so the inventory's counter decides")
            assertEquals(listOf("nfc-1"), c.sentTags(), "000-042 is not smuggled in as a tag")
        }

    /**
     * The OTHER half of the filter, isolated. In the two cases above the trashed item's own number and the
     * number being claimed are the same string, so either half alone would have kept it out of `tags`; here
     * they differ. The trashed item wears `000-042` as a TAG and `000-999` as its number, and the person
     * claims `000-042` — the string on the label in their hand — as the new item's number.
     *
     * Mutation: drop `number` from `tagsFor`'s `taken` set. `000-042` then goes out as the number AND as a
     * tag, which is a 422 "must not also be a tag" every time, and the create simply does not happen.
     */
    @Test
    fun theNumberBeingClaimedNeverAlsoTravelsAsATag() =
        runTest {
            val c = ctx()
            val live =
                c.g.server.addItem(
                    c.inv,
                    "old drill",
                    tags = listOf("nfc-1", "000-042"),
                    number = "000-999",
                )
            c.g.server.trashItem(c.inv, live.id)
            val trashed = c.g.server.item(c.inv, live.id)!!
            c.g.server.clearRequests()

            val out =
                c
                    .controller("new drill", number = "000-042")
                    .onResolution(Resolution.TrashedHere("000-042", trashed, c.g.active.current.value!!))

            assertEquals(RowStatus.Done, out.status)
            assertEquals("000-042", c.sentNumber())
            assertEquals(listOf("nfc-1"), c.sentTags(), "the claimed number is out, and so is the old number")
        }

    /** An ordinary new tag is unaffected: the scanned string is the tag, and a typed number is the number. */
    @Test
    fun anUnknownTagStillBecomesTheItemsTag() =
        runTest {
            val c = ctx()

            val out = c.controller("drill", number = "SN-9").onResolution(Resolution.Unknown("e2e-fresh"))

            assertEquals(RowStatus.Done, out.status)
            assertEquals("SN-9", c.sentNumber())
            assertEquals(listOf("e2e-fresh"), c.sentTags())
        }

    /**
     * 409 `numbers_exhausted` is an answer with two ways out, not a fault: it must reach the sheet's banner as
     * a refusal. Mutation: map it to `failedOutcome` again and the sheet offers **Retry** on a request that
     * cannot ever succeed.
     */
    @Test
    fun anExhaustedCounterIsARefusalTheSheetCanExplain() =
        runTest {
            val c = ctx()
            c.g.server.setNumbering(c.inv, numbering = "auto", nextNumber = 1_000_000)

            val out = c.controller("drill").onResolution(Resolution.Unknown("e2e-exhausted"))

            assertEquals(RowStatus.Refused(RefusalReason.NumbersExhausted), out.status)
        }
}
